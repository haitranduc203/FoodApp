package com.example.foodapp.data.repository

import com.example.foodapp.BuildConfig
import com.example.foodapp.domain.model.OrderErrorCode
import com.example.foodapp.domain.model.ServerCancellationTombstoneResult
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.FirebaseDatabase
import java.io.IOException
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * Endpoint configuration for authoritative server-only RTDB REST reads.
 * - Release builds provide HTTPS production endpoint with `namespace = null`.
 * - Debug builds provide the configured local RTDB Emulator endpoint with its `demo-*` namespace.
 */
data class OrderServerRestConfig(val baseUrl: String, val namespace: String? = null)

sealed interface ServerOrderFetchResult {
    data class Found(val rawMap: Map<String, Any?>) : ServerOrderFetchResult

    data object NotFound : ServerOrderFetchResult

    data class Error(val code: OrderErrorCode, val detail: String? = null) : ServerOrderFetchResult
}

sealed interface ServerAllOrdersRawFetchResult {
    data class Found(val rawMap: Map<String, Any?>) : ServerAllOrdersRawFetchResult

    data object Empty : ServerAllOrdersRawFetchResult

    data class Error(val code: OrderErrorCode, val detail: String? = null) :
        ServerAllOrdersRawFetchResult
}

/**
 * Performs a server-authoritative, cache-bypassing read of `Orders/{orderId}` directly from
 * Firebase Realtime Database over HTTP(S). Unlike `DatabaseReference.get()`, this interface NEVER
 * falls back to Firebase SDK local memory or disk cache.
 */
interface OrderServerReader {
    suspend fun fetchOrderFromServer(
        orderId: String,
        expectedUid: String,
        timeoutMillis: Long,
    ): ServerOrderFetchResult

    suspend fun fetchAllOrdersFromServer(
        expectedUid: String,
        timeoutMillis: Long,
    ): ServerAllOrdersRawFetchResult =
        ServerAllOrdersRawFetchResult.Error(
            code = OrderErrorCode.UNKNOWN,
            detail = "Full /Orders server fetch not supported by this OrderServerReader",
        )

    suspend fun writeCancellationTombstone(
        orderId: String,
        expectedUid: String,
        cancelledAtMillis: Long,
        timeoutMillis: Long,
    ): ServerCancellationTombstoneResult =
        ServerCancellationTombstoneResult.Error(
            code = OrderErrorCode.UNKNOWN,
            detail = "Cancellation tombstone not supported by this OrderServerReader",
        )
}

class RtdbRestOrderServerReader
internal constructor(
    private val restConfigProvider: () -> OrderServerRestConfig,
    private val authTokenProvider: suspend (expectedUid: String) -> AuthTokenFetchResult,
    private val requireHttps: Boolean = !BuildConfig.DEBUG,
    private val connectionFactory: (URL) -> HttpURLConnection = { url ->
        url.openConnection() as HttpURLConnection
    },
) : OrderServerReader {

    constructor(
        firebaseDatabase: FirebaseDatabase,
        firebaseAuth: FirebaseAuth = FirebaseAuth.getInstance(firebaseDatabase.app),
        restConfig: OrderServerRestConfig? = null,
    ) : this(
        restConfigProvider = { restConfig ?: resolveConfigFromDatabase(firebaseDatabase) },
        authTokenProvider = { expectedUid -> fetchFreshIdToken(firebaseAuth, expectedUid) },
    )

    override suspend fun fetchOrderFromServer(
        orderId: String,
        expectedUid: String,
        timeoutMillis: Long,
    ): ServerOrderFetchResult {
        val cleanOrderId = orderId.trim()
        val cleanUid = expectedUid.trim()
        if (cleanOrderId.isEmpty() || cleanUid.isEmpty()) {
            return ServerOrderFetchResult.Error(
                code = OrderErrorCode.INVALID_DATA,
                detail = "Blank orderId or expectedUid for server lookup",
            )
        }

        val tokenResult =
            try {
                withTimeout(timeoutMillis) { authTokenProvider(cleanUid) }
            } catch (e: TimeoutCancellationException) {
                return ServerOrderFetchResult.Error(
                    code = OrderErrorCode.TIMEOUT,
                    detail = "Timed out fetching auth token for server order lookup",
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return ServerOrderFetchResult.Error(
                    code = FirebaseOrderRepositoryImpl.classifyThrowable(e),
                    detail = e.message,
                )
            }

        val idToken =
            when (tokenResult) {
                is AuthTokenFetchResult.Token -> tokenResult.value
                is AuthTokenFetchResult.Failure ->
                    return ServerOrderFetchResult.Error(
                        code = tokenResult.code,
                        detail = tokenResult.detail,
                    )
            }

        val config = restConfigProvider()
        val requestUrl =
            buildOrderUrl(config = config, orderId = cleanOrderId, idToken = idToken)
                ?: return ServerOrderFetchResult.Error(
                    code = OrderErrorCode.INVALID_DATA,
                    detail = "Invalid RTDB REST endpoint configuration",
                )

        if (requireHttps && !requestUrl.protocol.equals("https", ignoreCase = true)) {
            return ServerOrderFetchResult.Error(
                code = OrderErrorCode.INVALID_DATA,
                detail = "Refusing non-HTTPS server order lookup in release mode",
            )
        }

        return try {
            withTimeout(timeoutMillis) {
                withContext(Dispatchers.IO) {
                    executeHttpGet(url = requestUrl, timeoutMillis = timeoutMillis)
                }
            }
        } catch (e: TimeoutCancellationException) {
            ServerOrderFetchResult.Error(
                code = OrderErrorCode.TIMEOUT,
                detail = "Server order lookup timed out",
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: SocketTimeoutException) {
            ServerOrderFetchResult.Error(
                code = OrderErrorCode.TIMEOUT,
                detail = e.message ?: "Socket timed out during server order lookup",
            )
        } catch (e: IOException) {
            ServerOrderFetchResult.Error(
                code = OrderErrorCode.NETWORK_OR_OFFLINE,
                detail = e.message ?: "Network I/O error during server order lookup",
            )
        } catch (e: Exception) {
            ServerOrderFetchResult.Error(
                code = FirebaseOrderRepositoryImpl.classifyThrowable(e),
                detail = e.message,
            )
        }
    }

    override suspend fun fetchAllOrdersFromServer(
        expectedUid: String,
        timeoutMillis: Long,
    ): ServerAllOrdersRawFetchResult {
        val cleanUid = expectedUid.trim()
        if (cleanUid.isEmpty()) {
            return ServerAllOrdersRawFetchResult.Error(
                code = OrderErrorCode.UNAUTHENTICATED,
                detail = "Blank expectedUid for server all-orders lookup",
            )
        }

        val tokenResult =
            try {
                withTimeout(timeoutMillis) { authTokenProvider(cleanUid) }
            } catch (e: TimeoutCancellationException) {
                return ServerAllOrdersRawFetchResult.Error(
                    code = OrderErrorCode.TIMEOUT,
                    detail = "Timed out fetching auth token for server all-orders lookup",
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return ServerAllOrdersRawFetchResult.Error(
                    code = FirebaseOrderRepositoryImpl.classifyThrowable(e),
                    detail = e.message,
                )
            }

        val idToken =
            when (tokenResult) {
                is AuthTokenFetchResult.Token -> tokenResult.value
                is AuthTokenFetchResult.Failure ->
                    return ServerAllOrdersRawFetchResult.Error(
                        code = tokenResult.code,
                        detail = tokenResult.detail,
                    )
            }

        val config = restConfigProvider()
        val requestUrl =
            buildAllOrdersUrl(config = config, idToken = idToken)
                ?: return ServerAllOrdersRawFetchResult.Error(
                    code = OrderErrorCode.INVALID_DATA,
                    detail = "Invalid RTDB REST endpoint configuration for /Orders",
                )

        if (requireHttps && !requestUrl.protocol.equals("https", ignoreCase = true)) {
            return ServerAllOrdersRawFetchResult.Error(
                code = OrderErrorCode.INVALID_DATA,
                detail = "Refusing non-HTTPS server /Orders lookup in release mode",
            )
        }

        val fetch =
            try {
                withTimeout(timeoutMillis) {
                    withContext(Dispatchers.IO) {
                        executeHttpGet(url = requestUrl, timeoutMillis = timeoutMillis)
                    }
                }
            } catch (e: TimeoutCancellationException) {
                return ServerAllOrdersRawFetchResult.Error(
                    code = OrderErrorCode.TIMEOUT,
                    detail = "Server /Orders lookup timed out",
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: SocketTimeoutException) {
                return ServerAllOrdersRawFetchResult.Error(
                    code = OrderErrorCode.TIMEOUT,
                    detail = e.message ?: "Socket timed out during server /Orders lookup",
                )
            } catch (e: IOException) {
                return ServerAllOrdersRawFetchResult.Error(
                    code = OrderErrorCode.NETWORK_OR_OFFLINE,
                    detail = e.message ?: "Network I/O error during server /Orders lookup",
                )
            } catch (e: Exception) {
                return ServerAllOrdersRawFetchResult.Error(
                    code = FirebaseOrderRepositoryImpl.classifyThrowable(e),
                    detail = e.message,
                )
            }

        return when (fetch) {
            is ServerOrderFetchResult.Found -> ServerAllOrdersRawFetchResult.Found(fetch.rawMap)
            ServerOrderFetchResult.NotFound -> ServerAllOrdersRawFetchResult.Empty
            is ServerOrderFetchResult.Error ->
                ServerAllOrdersRawFetchResult.Error(code = fetch.code, detail = fetch.detail)
        }
    }

    override suspend fun writeCancellationTombstone(
        orderId: String,
        expectedUid: String,
        cancelledAtMillis: Long,
        timeoutMillis: Long,
    ): ServerCancellationTombstoneResult {
        val cleanOrderId = orderId.trim()
        val cleanUid = expectedUid.trim()
        if (cleanOrderId.isEmpty() || cleanUid.isEmpty() || cancelledAtMillis <= 0L) {
            return ServerCancellationTombstoneResult.Error(
                code = OrderErrorCode.INVALID_DATA,
                detail = "Invalid cancellation tombstone parameters",
            )
        }

        val tokenResult =
            try {
                withTimeout(timeoutMillis) { authTokenProvider(cleanUid) }
            } catch (e: TimeoutCancellationException) {
                return ServerCancellationTombstoneResult.Error(
                    code = OrderErrorCode.TIMEOUT,
                    detail = "Timed out fetching auth token for cancellation tombstone",
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return ServerCancellationTombstoneResult.Error(
                    code = FirebaseOrderRepositoryImpl.classifyThrowable(e),
                    detail = e.message,
                )
            }

        val idToken =
            when (tokenResult) {
                is AuthTokenFetchResult.Token -> tokenResult.value
                is AuthTokenFetchResult.Failure ->
                    return ServerCancellationTombstoneResult.Error(
                        code = tokenResult.code,
                        detail = tokenResult.detail,
                    )
            }

        val config = restConfigProvider()
        val requestUrl =
            buildCancellationTombstoneUrl(
                config = config,
                uid = cleanUid,
                orderId = cleanOrderId,
                idToken = idToken,
            )
                ?: return ServerCancellationTombstoneResult.Error(
                    code = OrderErrorCode.INVALID_DATA,
                    detail = "Invalid RTDB REST endpoint for cancellation tombstone",
                )

        if (requireHttps && !requestUrl.protocol.equals("https", ignoreCase = true)) {
            return ServerCancellationTombstoneResult.Error(
                code = OrderErrorCode.INVALID_DATA,
                detail = "Refusing non-HTTPS cancellation tombstone in release mode",
            )
        }

        val payloadJson =
            """{"orderId":"${escapeJson(cleanOrderId)}","userId":"${escapeJson(cleanUid)}","cancelledAt":$cancelledAtMillis}"""

        val putResult =
            try {
                withTimeout(timeoutMillis) {
                    withContext(Dispatchers.IO) {
                        executeHttpPutTombstone(
                            url = requestUrl,
                            bodyJson = payloadJson,
                            timeoutMillis = timeoutMillis,
                        )
                    }
                }
            } catch (e: TimeoutCancellationException) {
                ServerCancellationTombstoneResult.Error(
                    code = OrderErrorCode.TIMEOUT,
                    detail = "Cancellation tombstone write timed out",
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: SocketTimeoutException) {
                ServerCancellationTombstoneResult.Error(
                    code = OrderErrorCode.TIMEOUT,
                    detail = e.message ?: "Socket timed out during cancellation tombstone write",
                )
            } catch (e: IOException) {
                ServerCancellationTombstoneResult.Error(
                    code = OrderErrorCode.NETWORK_OR_OFFLINE,
                    detail = e.message ?: "Network I/O error during cancellation tombstone write",
                )
            } catch (e: Exception) {
                ServerCancellationTombstoneResult.Error(
                    code = FirebaseOrderRepositoryImpl.classifyThrowable(e),
                    detail = e.message,
                )
            }

        if (putResult !is ServerCancellationTombstoneResult.RejectedOrderMayExist) {
            return putResult
        }

        // HTTP 401/403 could mean either: (a) Orders/{orderId} already committed on server, OR
        // (b) our own tombstone already exists from an earlier attempt (create-only rule rejects
        // overwrite). Distinguish safely with a cache-bypassing GET on the tombstone path,
        // translating internal timeouts/I/O failures to Error while preserving caller cancellation.
        val existingTombstone =
            try {
                withTimeout(timeoutMillis) {
                    withContext(Dispatchers.IO) {
                        executeHttpGet(url = requestUrl, timeoutMillis = timeoutMillis)
                    }
                }
            } catch (e: TimeoutCancellationException) {
                return ServerCancellationTombstoneResult.Error(
                    code = OrderErrorCode.TIMEOUT,
                    detail = "Cancellation tombstone verification GET timed out",
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: SocketTimeoutException) {
                return ServerCancellationTombstoneResult.Error(
                    code = OrderErrorCode.TIMEOUT,
                    detail = e.message ?: "Socket timed out verifying cancellation tombstone",
                )
            } catch (e: IOException) {
                return ServerCancellationTombstoneResult.Error(
                    code = OrderErrorCode.NETWORK_OR_OFFLINE,
                    detail = e.message ?: "Network I/O error verifying cancellation tombstone",
                )
            } catch (e: Exception) {
                return ServerCancellationTombstoneResult.Error(
                    code = FirebaseOrderRepositoryImpl.classifyThrowable(e),
                    detail = e.message,
                )
            }

        return when (existingTombstone) {
            is ServerOrderFetchResult.Found ->
                if (
                    existingTombstone.rawMap["orderId"] == cleanOrderId &&
                        existingTombstone.rawMap["userId"] == cleanUid
                ) {
                    ServerCancellationTombstoneResult.CreatedOrAlreadyExists
                } else {
                    ServerCancellationTombstoneResult.RejectedOrderMayExist
                }
            ServerOrderFetchResult.NotFound ->
                ServerCancellationTombstoneResult.RejectedOrderMayExist
            is ServerOrderFetchResult.Error ->
                ServerCancellationTombstoneResult.Error(
                    code = existingTombstone.code,
                    detail = existingTombstone.detail,
                )
        }
    }

    private suspend fun executeHttpPutTombstone(
        url: URL,
        bodyJson: String,
        timeoutMillis: Long,
    ): ServerCancellationTombstoneResult = suspendCancellableCoroutine { cont ->
        val conn = connectionFactory(url)
        cont.invokeOnCancellation { runCatching { conn.disconnect() } }
        try {
            val timeoutInt = timeoutMillis.coerceIn(1_000L, 30_000L).toInt()
            conn.requestMethod = "PUT"
            conn.doOutput = true
            conn.useCaches = false
            conn.defaultUseCaches = false
            conn.instanceFollowRedirects = false
            conn.connectTimeout = timeoutInt
            conn.readTimeout = timeoutInt
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            conn.setRequestProperty("Accept", "application/json")
            conn.setRequestProperty("Cache-Control", "no-cache, no-store")
            conn.setRequestProperty("Pragma", "no-cache")

            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(bodyJson) }
            val statusCode = conn.responseCode
            val body =
                (if (statusCode in 200..299) conn.inputStream else conn.errorStream)
                    ?.bufferedReader(Charsets.UTF_8)
                    ?.use { it.readText() }
                    .orEmpty()

            val result = parseTombstonePutResponse(statusCode = statusCode, body = body)
            if (cont.isActive) cont.resume(result)
        } catch (e: Exception) {
            if (cont.isActive) cont.resumeWithException(e)
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    private suspend fun executeHttpGet(url: URL, timeoutMillis: Long): ServerOrderFetchResult =
        suspendCancellableCoroutine { cont ->
            val conn = connectionFactory(url)
            cont.invokeOnCancellation { runCatching { conn.disconnect() } }
            try {
                val timeoutInt = timeoutMillis.coerceIn(1_000L, 30_000L).toInt()
                conn.requestMethod = "GET"
                conn.useCaches = false
                conn.defaultUseCaches = false
                conn.instanceFollowRedirects = false
                conn.connectTimeout = timeoutInt
                conn.readTimeout = timeoutInt
                conn.setRequestProperty("Accept", "application/json")
                conn.setRequestProperty("Cache-Control", "no-cache, no-store")
                conn.setRequestProperty("Pragma", "no-cache")

                val statusCode = conn.responseCode
                val body =
                    (if (statusCode in 200..299) conn.inputStream else conn.errorStream)
                        ?.bufferedReader(Charsets.UTF_8)
                        ?.use { it.readText() }
                        .orEmpty()

                val parsedResult = parseHttpResponse(statusCode = statusCode, body = body)
                if (cont.isActive) cont.resume(parsedResult)
            } catch (e: Exception) {
                if (cont.isActive) cont.resumeWithException(e)
            } finally {
                runCatching { conn.disconnect() }
            }
        }

    internal sealed interface AuthTokenFetchResult {
        data class Token(val value: String) : AuthTokenFetchResult

        data class Failure(val code: OrderErrorCode, val detail: String? = null) :
            AuthTokenFetchResult
    }

    companion object {
        internal fun parseHttpResponse(statusCode: Int, body: String): ServerOrderFetchResult {
            val trimmed = body.trim()
            return when (statusCode) {
                HttpURLConnection.HTTP_OK -> {
                    if (trimmed == "null") {
                        ServerOrderFetchResult.NotFound
                    } else {
                        val parsed = StrictJsonParser.parseOrNull(trimmed)
                        @Suppress("UNCHECKED_CAST") val map = parsed as? Map<String, Any?>
                        if (map != null) {
                            ServerOrderFetchResult.Found(map)
                        } else {
                            ServerOrderFetchResult.Error(
                                code = OrderErrorCode.INVALID_DATA,
                                detail = "Unexpected non-object JSON payload from server",
                            )
                        }
                    }
                }

                HttpURLConnection.HTTP_UNAUTHORIZED,
                HttpURLConnection.HTTP_FORBIDDEN -> {
                    val lower = trimmed.lowercase()
                    val code =
                        if (
                            lower.contains("auth token") ||
                                lower.contains("expired") ||
                                lower.contains("invalid token") ||
                                lower.contains("invalid auth")
                        ) {
                            OrderErrorCode.UNAUTHENTICATED
                        } else {
                            OrderErrorCode.PERMISSION_DENIED
                        }
                    ServerOrderFetchResult.Error(
                        code = code,
                        detail = "HTTP $statusCode during server order lookup",
                    )
                }

                in 500..599,
                429 ->
                    ServerOrderFetchResult.Error(
                        code = OrderErrorCode.NETWORK_OR_OFFLINE,
                        detail = "Transient server HTTP $statusCode",
                    )

                else ->
                    ServerOrderFetchResult.Error(
                        code = OrderErrorCode.UNKNOWN,
                        detail = "Unexpected HTTP $statusCode during server order lookup",
                    )
            }
        }

        internal fun buildAllOrdersUrl(config: OrderServerRestConfig, idToken: String): URL? {
            val cleanBase = config.baseUrl.trim().trimEnd('/')
            if (cleanBase.isEmpty()) return null
            val encodedToken = URLEncoder.encode(idToken, "UTF-8")
            val query = buildString {
                val ns = config.namespace?.trim().orEmpty()
                if (ns.isNotEmpty()) {
                    append("ns=").append(URLEncoder.encode(ns, "UTF-8")).append('&')
                }
                append("auth=").append(encodedToken)
            }
            return runCatching {
                    URL("$cleanBase/${FirebaseOrderRepositoryImpl.NODE_ORDERS}.json?$query")
                }
                .getOrNull()
        }

        internal fun buildOrderUrl(
            config: OrderServerRestConfig,
            orderId: String,
            idToken: String,
        ): URL? {
            val cleanBase = config.baseUrl.trim().trimEnd('/')
            if (cleanBase.isEmpty()) return null
            val encodedOrderId = URLEncoder.encode(orderId, "UTF-8")
            val encodedToken = URLEncoder.encode(idToken, "UTF-8")
            val query = buildString {
                val ns = config.namespace?.trim().orEmpty()
                if (ns.isNotEmpty()) {
                    append("ns=").append(URLEncoder.encode(ns, "UTF-8")).append('&')
                }
                append("auth=").append(encodedToken)
            }
            return runCatching {
                    URL(
                        "$cleanBase/${FirebaseOrderRepositoryImpl.NODE_ORDERS}/$encodedOrderId.json?$query"
                    )
                }
                .getOrNull()
        }

        internal fun buildCancellationTombstoneUrl(
            config: OrderServerRestConfig,
            uid: String,
            orderId: String,
            idToken: String,
        ): URL? {
            val cleanBase = config.baseUrl.trim().trimEnd('/')
            if (cleanBase.isEmpty()) return null
            val encodedUid = URLEncoder.encode(uid, "UTF-8")
            val encodedOrderId = URLEncoder.encode(orderId, "UTF-8")
            val encodedToken = URLEncoder.encode(idToken, "UTF-8")
            val query = buildString {
                val ns = config.namespace?.trim().orEmpty()
                if (ns.isNotEmpty()) {
                    append("ns=").append(URLEncoder.encode(ns, "UTF-8")).append('&')
                }
                append("auth=").append(encodedToken)
            }
            return runCatching {
                    URL(
                        "$cleanBase/${FirebaseOrderRepositoryImpl.NODE_ORDER_CANCELLATIONS}/$encodedUid/$encodedOrderId.json?$query"
                    )
                }
                .getOrNull()
        }

        internal fun parseTombstonePutResponse(
            statusCode: Int,
            body: String,
        ): ServerCancellationTombstoneResult {
            val trimmed = body.trim()
            return when (statusCode) {
                HttpURLConnection.HTTP_OK ->
                    ServerCancellationTombstoneResult.CreatedOrAlreadyExists
                HttpURLConnection.HTTP_UNAUTHORIZED,
                HttpURLConnection.HTTP_FORBIDDEN -> {
                    val lower = trimmed.lowercase()
                    if (
                        lower.contains("auth token") ||
                            lower.contains("expired") ||
                            lower.contains("invalid token") ||
                            lower.contains("invalid auth")
                    ) {
                        ServerCancellationTombstoneResult.Error(
                            code = OrderErrorCode.UNAUTHENTICATED,
                            detail = "HTTP $statusCode during cancellation tombstone write",
                        )
                    } else {
                        ServerCancellationTombstoneResult.RejectedOrderMayExist
                    }
                }
                in 500..599,
                429 ->
                    ServerCancellationTombstoneResult.Error(
                        code = OrderErrorCode.NETWORK_OR_OFFLINE,
                        detail = "Transient server HTTP $statusCode during cancellation tombstone",
                    )
                else ->
                    ServerCancellationTombstoneResult.Error(
                        code = OrderErrorCode.UNKNOWN,
                        detail = "Unexpected HTTP $statusCode during cancellation tombstone",
                    )
            }
        }

        private fun escapeJson(raw: String): String =
            raw.replace("\\", "\\\\").replace("\"", "\\\"")

        internal fun resolveConfigFromDatabase(
            firebaseDatabase: FirebaseDatabase
        ): OrderServerRestConfig {
            val refUrl = firebaseDatabase.reference.toString().trim()
            val parsedRef = runCatching { URI(refUrl) }.getOrNull()
            if (parsedRef != null && parsedRef.scheme.equals("https", ignoreCase = true)) {
                val base = buildBaseOrigin(parsedRef)
                return OrderServerRestConfig(baseUrl = base, namespace = null)
            }
            if (parsedRef != null && parsedRef.scheme.equals("http", ignoreCase = true)) {
                val base = buildBaseOrigin(parsedRef)
                val nsFromQuery =
                    parsedRef.rawQuery
                        ?.split('&')
                        ?.firstOrNull { it.startsWith("ns=") }
                        ?.removePrefix("ns=")
                        ?.takeIf { it.isNotBlank() }
                val nsFromBuildConfig =
                    runCatching { URI(BuildConfig.FIREBASE_DATABASE_URL).host }
                        .getOrNull()
                        ?.substringBefore('.')
                        ?.takeIf { it.isNotBlank() }
                return OrderServerRestConfig(
                    baseUrl = base,
                    namespace = nsFromQuery ?: nsFromBuildConfig,
                )
            }
            return OrderServerRestConfig(
                baseUrl = BuildConfig.FIREBASE_DATABASE_URL.trim().trimEnd('/'),
                namespace = null,
            )
        }

        private fun buildBaseOrigin(uri: URI): String {
            val portPart = if (uri.port > 0) ":${uri.port}" else ""
            return "${uri.scheme}://${uri.host}$portPart"
        }

        private suspend fun fetchFreshIdToken(
            firebaseAuth: FirebaseAuth,
            expectedUid: String,
        ): AuthTokenFetchResult {
            val user = firebaseAuth.currentUser
            if (user == null || user.uid != expectedUid) {
                return AuthTokenFetchResult.Failure(
                    code = OrderErrorCode.UNAUTHENTICATED,
                    detail = "Authenticated user mismatch while obtaining ID token",
                )
            }
            return try {
                val token =
                    suspendCancellableCoroutine<String?> { cont ->
                        user
                            .getIdToken(false)
                            .addOnSuccessListener { result ->
                                if (cont.isActive) cont.resume(result.token)
                            }
                            .addOnFailureListener { exc ->
                                if (cont.isActive) cont.resumeWithException(exc)
                            }
                    }
                if (token.isNullOrBlank()) {
                    AuthTokenFetchResult.Failure(
                        code = OrderErrorCode.UNAUTHENTICATED,
                        detail = "Empty ID token returned by FirebaseAuth",
                    )
                } else {
                    AuthTokenFetchResult.Token(token)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AuthTokenFetchResult.Failure(
                    code = FirebaseOrderRepositoryImpl.classifyThrowable(e),
                    detail = e.message,
                )
            }
        }
    }
}

/**
 * Lightweight, strict RFC 8259 JSON parser in pure Kotlin (preserves exact [Long] integers without
 * Android `org.json` dependency so RTDB REST response parsing is deterministically unit-testable on
 * JVM as well as Android).
 */
internal object StrictJsonParser {

    fun parseOrNull(text: String): Any? =
        runCatching {
                val cursor = Cursor(text)
                val value = cursor.parseValue()
                cursor.skipWhitespace()
                if (!cursor.isAtEnd()) return null
                value
            }
            .getOrNull()

    private class Cursor(private val s: String) {
        private var pos: Int = 0

        fun isAtEnd(): Boolean = pos >= s.length

        fun skipWhitespace() {
            while (pos < s.length && s[pos].isWhitespace()) pos++
        }

        fun parseValue(): Any? {
            skipWhitespace()
            if (isAtEnd()) throw IllegalArgumentException("Unexpected end of JSON")
            return when (s[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> parseLiteral("true", true)
                'f' -> parseLiteral("false", false)
                'n' -> parseLiteral("null", null)
                '-',
                in '0'..'9' -> parseNumber()
                else -> throw IllegalArgumentException("Unexpected char '${s[pos]}' at $pos")
            }
        }

        private fun parseObject(): Map<String, Any?> {
            expect('{')
            skipWhitespace()
            val map = LinkedHashMap<String, Any?>()
            if (!isAtEnd() && s[pos] == '}') {
                pos++
                return map
            }
            while (true) {
                skipWhitespace()
                val key = parseString()
                skipWhitespace()
                expect(':')
                val value = parseValue()
                map[key] = value
                skipWhitespace()
                if (isAtEnd()) throw IllegalArgumentException("Unterminated object")
                when (s[pos]) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return map
                    }
                    else -> throw IllegalArgumentException("Expected ',' or '}' at $pos")
                }
            }
        }

        private fun parseArray(): List<Any?> {
            expect('[')
            skipWhitespace()
            val list = ArrayList<Any?>()
            if (!isAtEnd() && s[pos] == ']') {
                pos++
                return list
            }
            while (true) {
                list.add(parseValue())
                skipWhitespace()
                if (isAtEnd()) throw IllegalArgumentException("Unterminated array")
                when (s[pos]) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return list
                    }
                    else -> throw IllegalArgumentException("Expected ',' or ']' at $pos")
                }
            }
        }

        private fun parseString(): String {
            expect('"')
            val sb = StringBuilder()
            while (!isAtEnd()) {
                val c = s[pos++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (isAtEnd()) throw IllegalArgumentException("Unterminated escape")
                        when (val esc = s[pos++]) {
                            '"',
                            '\\',
                            '/' -> sb.append(esc)
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > s.length) {
                                    throw IllegalArgumentException("Short unicode escape")
                                }
                                val hex = s.substring(pos, pos + 4)
                                sb.append(hex.toInt(16).toChar())
                                pos += 4
                            }
                            else -> throw IllegalArgumentException("Invalid escape '\\$esc'")
                        }
                    }
                    else -> sb.append(c)
                }
            }
            throw IllegalArgumentException("Unterminated string")
        }

        private fun parseNumber(): Number {
            val start = pos
            if (!isAtEnd() && s[pos] == '-') pos++
            var hasDigits = false
            while (!isAtEnd() && s[pos] in '0'..'9') {
                hasDigits = true
                pos++
            }
            if (!hasDigits) throw IllegalArgumentException("Invalid number at $start")
            var isFloating = false
            if (!isAtEnd() && s[pos] == '.') {
                isFloating = true
                pos++
                var fracDigits = false
                while (!isAtEnd() && s[pos] in '0'..'9') {
                    fracDigits = true
                    pos++
                }
                if (!fracDigits) throw IllegalArgumentException("Invalid fraction at $start")
            }
            if (!isAtEnd() && (s[pos] == 'e' || s[pos] == 'E')) {
                isFloating = true
                pos++
                if (!isAtEnd() && (s[pos] == '+' || s[pos] == '-')) pos++
                var expDigits = false
                while (!isAtEnd() && s[pos] in '0'..'9') {
                    expDigits = true
                    pos++
                }
                if (!expDigits) throw IllegalArgumentException("Invalid exponent at $start")
            }
            val token = s.substring(start, pos)
            return if (isFloating) token.toDouble() else token.toLong()
        }

        private fun <T> parseLiteral(expected: String, result: T): T {
            if (!s.regionMatches(pos, expected, 0, expected.length)) {
                throw IllegalArgumentException("Expected '$expected' at $pos")
            }
            pos += expected.length
            return result
        }

        private fun expect(ch: Char) {
            if (isAtEnd() || s[pos] != ch) {
                throw IllegalArgumentException("Expected '$ch' at $pos")
            }
            pos++
        }
    }
}
