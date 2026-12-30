package com.example.foodapp.domain.usecase

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.net.toUri
import com.example.foodapp.BuildConfig
import com.example.foodapp.data.mapper.OrderSnapshotMapper
import com.example.foodapp.domain.model.OrderRefundStatus
import com.example.foodapp.domain.model.PendingCheckout
import com.google.firebase.auth.FirebaseAuth
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

data class SandboxRefundOutcome(
    val status: OrderRefundStatus?,
    val mRefundId: String = "",
    val refundId: String = "",
    val message: String = "",
    val errorCode: String? = null,
)

enum class SandboxLaunchResult {
    OPENED_ZALOPAY_SANDBOX_APP,
    OPENED_WEB_FALLBACK,
    NO_HANDLER_FOUND,
}

internal object SandboxGateway {
    const val enabled = true
    const val ZALOPAY_SANDBOX_PACKAGE = "vn.com.vng.zalopay.sb1"
    const val RETURN_DEEP_LINK = "foodapp://zalopay/return"

    private suspend fun fetchFreshIdToken(expectedUid: String): String? {
        val auth = FirebaseAuth.getInstance()
        val user = auth.currentUser?.takeIf { it.uid == expectedUid } ?: return null
        return suspendCancellableCoroutine { cont ->
            user.getIdToken(false).addOnCompleteListener { task ->
                if (cont.isActive) {
                    cont.resume(if (task.isSuccessful) task.result.token else null)
                }
            }
        }
    }

    private fun validatedSandboxEndpoint(action: String): URL {
        val host = BuildConfig.FIREBASE_EMULATOR_HOST
        require(host == "10.0.2.2" || host == "localhost" || host == "127.0.0.1")
        return URL("http://$host:8787/$action")
    }

    private fun validateZaloPayUrlOrNull(raw: String?): String? {
        val clean = raw?.trim()?.takeIf { it.isNotEmpty() && it != "null" } ?: return null
        val uri = URI(clean)
        require(
            uri.scheme == "https" &&
                uri.host != null &&
                uri.host.endsWith(".zalopay.vn") &&
                uri.userInfo == null
        )
        return clean
    }

    suspend fun request(pending: PendingCheckout, action: String): CheckoutSubmitOutcome.Online {
        val unknown = CheckoutSubmitOutcome.Online("UNKNOWN")
        return try {
            withTimeoutOrNull(22_000L) {
                val token = fetchFreshIdToken(pending.uid) ?: return@withTimeoutOrNull unknown
                withContext(Dispatchers.IO) {
                    val auth = FirebaseAuth.getInstance()
                    val connection =
                        validatedSandboxEndpoint(action).openConnection() as HttpURLConnection
                    try {
                        connection.connectTimeout = 3_500
                        connection.readTimeout = 16_000
                        connection.instanceFollowRedirects = false
                        connection.requestMethod = "POST"
                        connection.doOutput = true
                        connection.setRequestProperty("Authorization", "Bearer $token")
                        connection.setRequestProperty("Content-Type", "application/json")
                        check(auth.currentUser?.uid == pending.uid)
                        connection.outputStream.use {
                            it.write(
                                JSONObject(OrderSnapshotMapper.toCreatePayloadMap(pending, 0L))
                                    .toString()
                                    .toByteArray()
                            )
                        }
                        val input =
                            if (connection.responseCode == 200) connection.inputStream
                            else connection.errorStream
                        val result = JSONObject(input.bufferedReader().use { it.readText() })
                        val url = validateZaloPayUrlOrNull(result.optString("url"))
                        val zpTransToken =
                            result.optString("zpTransToken").trim().takeIf {
                                it.isNotEmpty() && it != "null"
                            }
                        val expiresAt =
                            if (result.has("expiresAt") && !result.isNull("expiresAt")) {
                                result.optLong("expiresAt", 0L).takeIf { it > 0L }
                            } else {
                                null
                            }
                        val message =
                            result.optString("message").trim().takeIf {
                                it.isNotEmpty() && it != "null"
                            }
                        CheckoutSubmitOutcome.Online(
                            state = result.getString("state"),
                            url = url,
                            zpTransToken = zpTransToken,
                            expiresAtMillis = expiresAt,
                            detailMessage = message,
                        )
                    } finally {
                        connection.disconnect()
                    }
                }
            } ?: unknown
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            unknown
        }
    }

    suspend fun requestRefund(
        orderId: String,
        action: String,
        reason: String,
        expectedAdminUid: String,
    ): SandboxRefundOutcome {
        val fallback = SandboxRefundOutcome(status = null, errorCode = "UNKNOWN")
        return try {
            withTimeoutOrNull(22_000L) {
                val token = fetchFreshIdToken(expectedAdminUid) ?: return@withTimeoutOrNull fallback
                withContext(Dispatchers.IO) {
                    val auth = FirebaseAuth.getInstance()
                    val connection =
                        validatedSandboxEndpoint(action).openConnection() as HttpURLConnection
                    try {
                        connection.connectTimeout = 3_500
                        connection.readTimeout = 16_000
                        connection.instanceFollowRedirects = false
                        connection.requestMethod = "POST"
                        connection.doOutput = true
                        connection.setRequestProperty("Authorization", "Bearer $token")
                        connection.setRequestProperty("Content-Type", "application/json")
                        check(auth.currentUser?.uid == expectedAdminUid)
                        val body =
                            JSONObject().apply {
                                put("orderId", orderId)
                                if (reason.isNotBlank()) put("reason", reason.take(200))
                            }
                        connection.outputStream.use { it.write(body.toString().toByteArray()) }
                        val input =
                            if (connection.responseCode == 200) connection.inputStream
                            else connection.errorStream
                        val result = JSONObject(input.bufferedReader().use { it.readText() })
                        val parsedStatus =
                            OrderRefundStatus.fromWireValue(result.optString("status"))
                        SandboxRefundOutcome(
                            status = parsedStatus,
                            mRefundId = result.optString("mRefundId"),
                            refundId = result.optString("refundId"),
                            message = result.optString("message"),
                            errorCode =
                                if (parsedStatus == null) result.optString("code", "UNKNOWN")
                                else null,
                        )
                    } finally {
                        connection.disconnect()
                    }
                }
            } ?: fallback
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            fallback
        }
    }

    fun isZaloPaySandboxInstalled(context: Context): Boolean =
        runCatching {
                context.packageManager.getLaunchIntentForPackage(ZALOPAY_SANDBOX_PACKAGE) != null
            }
            .getOrDefault(false)

    /**
     * Opens the ZaloPay Sandbox payment flow:
     * 1. Prefers the official validated `https://<host>.zalopay.vn/openinapp?order=...` `order_url`
     *    returned by ZaloPay `/v2/create`, which opens ZaloPay Gateway with exact order amount, "Mở
     *    ứng dụng Zalopay" handoff into `vn.com.vng.zalopay.sb1`, QR, and Sandbox cards.
     * 2. Falls back to targeting `vn.com.vng.zalopay.sb1` directly via `zalopay.api.v2://pay` if no
     *    HTTPS handler is available.
     */
    fun openPayment(context: Context, url: String?, zpTransToken: String?): SandboxLaunchResult {
        val webResult = openWebFallback(context, url)
        if (webResult != SandboxLaunchResult.NO_HANDLER_FOUND) {
            return webResult
        }
        if (!zpTransToken.isNullOrBlank() && isZaloPaySandboxInstalled(context)) {
            val deepLinkUri =
                Uri.Builder()
                    .scheme("zalopay.api.v2")
                    .authority("pay")
                    .appendQueryParameter("zp_trans_token", zpTransToken)
                    .appendQueryParameter("app_callback", RETURN_DEEP_LINK)
                    .build()
            val appIntent =
                Intent(Intent.ACTION_VIEW, deepLinkUri).apply {
                    setPackage(ZALOPAY_SANDBOX_PACKAGE)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            if (appIntent.resolveActivity(context.packageManager) != null) {
                try {
                    context.startActivity(appIntent)
                    return SandboxLaunchResult.OPENED_ZALOPAY_SANDBOX_APP
                } catch (_: ActivityNotFoundException) {
                    return SandboxLaunchResult.NO_HANDLER_FOUND
                }
            }
        }
        return SandboxLaunchResult.NO_HANDLER_FOUND
    }

    fun openWebFallback(context: Context, url: String?): SandboxLaunchResult {
        val safeUrl =
            runCatching { validateZaloPayUrlOrNull(url) }.getOrNull()
                ?: return SandboxLaunchResult.NO_HANDLER_FOUND
        return try {
            val webIntent =
                Intent(Intent.ACTION_VIEW, safeUrl.toUri()).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            context.startActivity(webIntent)
            SandboxLaunchResult.OPENED_WEB_FALLBACK
        } catch (_: ActivityNotFoundException) {
            SandboxLaunchResult.NO_HANDLER_FOUND
        }
    }
}
