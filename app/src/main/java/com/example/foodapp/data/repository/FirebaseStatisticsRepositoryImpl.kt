package com.example.foodapp.data.repository

import com.example.foodapp.data.mapper.OrderSnapshotMapper
import com.example.foodapp.domain.model.AdminAnalyticsEngine
import com.example.foodapp.domain.model.Order
import com.example.foodapp.domain.model.OrderErrorCode
import com.example.foodapp.domain.model.SessionWriteGuard
import com.example.foodapp.domain.repository.AuthRepository
import com.example.foodapp.domain.repository.BestSellingWriteResult
import com.example.foodapp.domain.repository.FoodRepository
import com.example.foodapp.domain.repository.ServerAllOrdersFetchResult
import com.example.foodapp.domain.repository.StatisticsRepository
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import java.util.logging.Level
import java.util.logging.Logger
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout

@Singleton
class FirebaseStatisticsRepositoryImpl
internal constructor(
    private val firebaseDatabase: FirebaseDatabase,
    private val currentAuthUidProvider: () -> String?,
    private val isRtdbConnectedProvider: () -> Boolean,
    private val orderServerReader: OrderServerReader,
    private val rtdbTimeoutMillis: Long = DEFAULT_RTDB_TIMEOUT_MILLIS,
) : StatisticsRepository {

    @Inject
    constructor(
        firebaseDatabase: FirebaseDatabase,
        firebaseAuth: FirebaseAuth,
        orderServerRestConfig: OrderServerRestConfig,
        authRepository: AuthRepository,
        foodRepository: FoodRepository,
    ) : this(
        firebaseDatabase = firebaseDatabase,
        currentAuthUidProvider = { authRepository.currentUser()?.uid },
        isRtdbConnectedProvider = { foodRepository.isRtdbConnected.value },
        orderServerReader =
            RtdbRestOrderServerReader(
                firebaseDatabase = firebaseDatabase,
                firebaseAuth = firebaseAuth,
                restConfig = orderServerRestConfig,
            ),
    )

    override suspend fun fetchAllOrdersFromServer(
        expectedAdminUid: String
    ): ServerAllOrdersFetchResult {
        val cleanUid = expectedAdminUid.trim()
        if (cleanUid.isEmpty()) {
            return ServerAllOrdersFetchResult.Error(
                code = OrderErrorCode.UNAUTHENTICATED,
                detail = "Blank expectedAdminUid",
            )
        }
        val liveUidBefore = currentAuthUidProvider()?.trim()
        if (liveUidBefore.isNullOrEmpty() || liveUidBefore != cleanUid) {
            return ServerAllOrdersFetchResult.Error(
                code = OrderErrorCode.UNAUTHENTICATED,
                detail = "Auth UID mismatch before fetching server orders",
            )
        }
        if (!isRtdbConnectedProvider()) {
            return ServerAllOrdersFetchResult.Error(
                code = OrderErrorCode.NETWORK_OR_OFFLINE,
                detail = "RTDB disconnected; skipping server orders read",
            )
        }

        val rawResult =
            orderServerReader.fetchAllOrdersFromServer(
                expectedUid = cleanUid,
                timeoutMillis = rtdbTimeoutMillis,
            )

        val liveUidAfter = currentAuthUidProvider()?.trim()
        if (liveUidAfter.isNullOrEmpty() || liveUidAfter != cleanUid) {
            return ServerAllOrdersFetchResult.Error(
                code = OrderErrorCode.UNAUTHENTICATED,
                detail = "Auth UID changed while fetching server orders",
            )
        }

        return when (rawResult) {
            ServerAllOrdersRawFetchResult.Empty ->
                ServerAllOrdersFetchResult.Success(orders = emptyList(), malformedCount = 0)
            is ServerAllOrdersRawFetchResult.Found -> parseRawOrdersMap(rawResult.rawMap)
            is ServerAllOrdersRawFetchResult.Error ->
                ServerAllOrdersFetchResult.Error(code = rawResult.code, detail = rawResult.detail)
        }
    }

    override suspend fun replaceBestSellingStats(
        bestSellingCounts: Map<String, Long>,
        expectedAdminUid: String,
        sessionWriteGuard: SessionWriteGuard,
    ): BestSellingWriteResult {
        val cleanUid = expectedAdminUid.trim()
        if (cleanUid.isEmpty()) return BestSellingWriteResult.Unauthorized

        // Validate every outgoing entry before touching Firebase.
        val payloadMap = LinkedHashMap<String, Map<String, Long>>(bestSellingCounts.size)
        for ((rawKey, soldCount) in bestSellingCounts) {
            val foodId = rawKey.trim()
            if (!AdminAnalyticsEngine.isValidFirebaseFoodKey(foodId) || soldCount <= 0L) {
                return BestSellingWriteResult.Failure(
                    code = OrderErrorCode.INVALID_DATA,
                    detail = "Invalid PublicStats/BestSelling entry ($foodId -> $soldCount)",
                )
            }
            payloadMap[foodId] = mapOf(FIELD_SOLD_COUNT to soldCount)
        }

        val liveUidBefore = currentAuthUidProvider()?.trim()
        if (
            liveUidBefore.isNullOrEmpty() ||
                liveUidBefore != cleanUid ||
                !sessionWriteGuard.isWriteStillAuthorized()
        ) {
            return BestSellingWriteResult.Unauthorized
        }
        if (!isRtdbConnectedProvider()) {
            return BestSellingWriteResult.Offline
        }

        val ref = firebaseDatabase.getReference(NODE_PUBLIC_STATS_BEST_SELLING)
        val valueToWrite: Any? = if (payloadMap.isEmpty()) null else payloadMap

        return try {
            withTimeout(rtdbTimeoutMillis) {
                suspendCancellableCoroutine<Unit> { cont ->
                    // Final synchronous session & connectivity guard immediately before SDK write.
                    val liveUidNow = currentAuthUidProvider()?.trim()
                    if (
                        liveUidNow.isNullOrEmpty() ||
                            liveUidNow != cleanUid ||
                            !sessionWriteGuard.isWriteStillAuthorized()
                    ) {
                        cont.resumeWithException(StatsSessionAbortedBeforeWriteException())
                        return@suspendCancellableCoroutine
                    }
                    if (!isRtdbConnectedProvider()) {
                        cont.resumeWithException(StatsOfflineBeforeWriteException())
                        return@suspendCancellableCoroutine
                    }
                    ref.setValue(
                        valueToWrite,
                        DatabaseReference.CompletionListener { error, _ ->
                            if (!cont.isActive) return@CompletionListener
                            if (error != null) {
                                cont.resumeWithException(StatsRtdbErrorException(error))
                            } else {
                                cont.resume(Unit)
                            }
                        },
                    )
                }
            }
            BestSellingWriteResult.Success(
                writtenFoodCount = payloadMap.size,
                clearedTable = payloadMap.isEmpty(),
            )
        } catch (_: StatsSessionAbortedBeforeWriteException) {
            BestSellingWriteResult.Unauthorized
        } catch (_: StatsOfflineBeforeWriteException) {
            BestSellingWriteResult.Offline
        } catch (e: TimeoutCancellationException) {
            BestSellingWriteResult.Failure(code = OrderErrorCode.TIMEOUT, detail = e.message)
        } catch (e: CancellationException) {
            throw e
        } catch (e: StatsRtdbErrorException) {
            when (FirebaseOrderRepositoryImpl.mapDatabaseErrorCode(e.error.code)) {
                OrderErrorCode.PERMISSION_DENIED,
                OrderErrorCode.UNAUTHENTICATED -> BestSellingWriteResult.Unauthorized
                OrderErrorCode.NETWORK_OR_OFFLINE -> BestSellingWriteResult.Offline
                else ->
                    BestSellingWriteResult.Failure(
                        code = FirebaseOrderRepositoryImpl.mapDatabaseErrorCode(e.error.code),
                        detail = e.error.message,
                    )
            }
        } catch (e: Exception) {
            when (val code = FirebaseOrderRepositoryImpl.classifyThrowable(e)) {
                OrderErrorCode.PERMISSION_DENIED,
                OrderErrorCode.UNAUTHENTICATED -> BestSellingWriteResult.Unauthorized
                OrderErrorCode.NETWORK_OR_OFFLINE -> BestSellingWriteResult.Offline
                else -> BestSellingWriteResult.Failure(code = code, detail = e.message)
            }
        }
    }

    private fun parseRawOrdersMap(rawMap: Map<String, Any?>): ServerAllOrdersFetchResult {
        val orders = ArrayList<Order>(rawMap.size)
        var malformed = 0
        for ((key, value) in rawMap) {
            val cleanKey = key.trim()
            if (cleanKey.isEmpty()) {
                malformed++
                continue
            }
            val parsed =
                OrderSnapshotMapper.parseOrderMap(expectedOrderId = cleanKey, rawValue = value)
            if (parsed != null) {
                orders.add(parsed)
            } else {
                malformed++
                LOGGER.log(
                    Level.WARNING,
                    "Malformed order record at /Orders/$cleanKey during BestSelling server sync",
                )
            }
        }
        return ServerAllOrdersFetchResult.Success(orders = orders, malformedCount = malformed)
    }

    private class StatsSessionAbortedBeforeWriteException : RuntimeException()

    private class StatsOfflineBeforeWriteException : RuntimeException()

    private class StatsRtdbErrorException(val error: DatabaseError) :
        Exception(error.message, error.toException())

    companion object {
        const val NODE_PUBLIC_STATS_BEST_SELLING: String = "PublicStats/BestSelling"
        const val FIELD_SOLD_COUNT: String = "soldCount"
        const val DEFAULT_RTDB_TIMEOUT_MILLIS: Long = 10_000L
        private val LOGGER: Logger =
            Logger.getLogger(FirebaseStatisticsRepositoryImpl::class.java.simpleName)
    }
}
