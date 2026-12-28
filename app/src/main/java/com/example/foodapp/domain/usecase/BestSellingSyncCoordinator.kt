package com.example.foodapp.domain.usecase

import com.example.foodapp.di.ApplicationScope
import com.example.foodapp.domain.model.AdminAnalyticsEngine
import com.example.foodapp.domain.model.OrderErrorCode
import com.example.foodapp.domain.model.SessionWriteGuard
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.repository.AuthRepository
import com.example.foodapp.domain.repository.BestSellingWriteResult
import com.example.foodapp.domain.repository.FoodRepository
import com.example.foodapp.domain.repository.ServerAllOrdersFetchResult
import com.example.foodapp.domain.repository.StatisticsRepository
import com.example.foodapp.domain.session.UserSessionManager
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class BestSellingSyncTrigger {
    ORDER_COMPLETED,
    ADMIN_AREA_ENTERED,
    APP_FOREGROUNDED,
    RTDB_RECONNECTED,
    MANUAL_REFRESH,
}

sealed interface BestSellingSyncResult {
    data class Synced(val foodCount: Int, val clearedTable: Boolean, val completedAtMillis: Long) :
        BestSellingSyncResult

    data object Unauthorized : BestSellingSyncResult

    data object Offline : BestSellingSyncResult

    data class SkippedMalformedData(val malformedOrderCount: Int) : BestSellingSyncResult

    data class Failed(val code: OrderErrorCode, val detail: String? = null) : BestSellingSyncResult
}

sealed interface BestSellingSyncUiState {
    data object Idle : BestSellingSyncUiState

    data object Syncing : BestSellingSyncUiState

    data class Synced(val foodCount: Int, val clearedTable: Boolean, val syncedAtMillis: Long) :
        BestSellingSyncUiState

    data object OfflinePending : BestSellingSyncUiState

    data class Error(val isMalformedData: Boolean = false) : BestSellingSyncUiState
}

/**
 * Coordinates authoritative, serialized recalculation and full-table replacement of
 * `PublicStats/BestSelling`.
 *
 * Concurrency & integrity guarantees:
 * 1. **Single-flight serialized coalescing:** All sync requests acquire [syncMutex] and bump
 *    [requestedVersion]. If a newer request arrives while an older server fetch is in flight, the
 *    older snapshot is discarded without writing and immediately re-fetched inside the lock,
 *    preventing stale calculations from ever overwriting newer totals.
 * 2. **Server-authoritative source:** Always reads `/Orders` directly from the RTDB server
 *    (bypassing SDK cache). On offline/timeout/HTTP error or any malformed order node
 *    (`malformedCount > 0`), preserves the previous `PublicStats/BestSelling` table untouched.
 *    Clears the table (`setValue(null)`) ONLY when the server confirms 0 malformed nodes and 0
 *    revenue-eligible (`COMPLETED + PAID`) orders.
 * 3. **Strict session & role isolation:** Verifies `ADMIN` role, UID, `sessionGeneration`, and
 *    `authRepository.currentUser?.uid` before, during, and synchronously at write dispatch via
 *    [SessionWriteGuard].
 */
@Singleton
class BestSellingSyncCoordinator
internal constructor(
    private val statisticsRepository: StatisticsRepository,
    private val userSessionManager: UserSessionManager,
    private val authRepository: AuthRepository,
    private val foodRepository: FoodRepository,
    private val applicationScope: CoroutineScope,
    private val computationDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
) {
    @Inject
    constructor(
        statisticsRepository: StatisticsRepository,
        userSessionManager: UserSessionManager,
        authRepository: AuthRepository,
        foodRepository: FoodRepository,
        @ApplicationScope applicationScope: CoroutineScope,
    ) : this(
        statisticsRepository = statisticsRepository,
        userSessionManager = userSessionManager,
        authRepository = authRepository,
        foodRepository = foodRepository,
        applicationScope = applicationScope,
        computationDispatcher = Dispatchers.Default,
    )

    private val syncMutex = Mutex()
    private val requestedVersion = AtomicLong(0L)
    private val lastSyncedVersion = AtomicLong(0L)
    private val lifecycleStarted = AtomicBoolean(false)

    private val _syncState = MutableStateFlow<BestSellingSyncUiState>(BestSellingSyncUiState.Idle)
    val syncState: StateFlow<BestSellingSyncUiState> = _syncState.asStateFlow()

    /**
     * Starts observing verified `ADMIN` sessions and RTDB reconnect transitions (`false -> true`)
     * so `PublicStats/BestSelling` automatically catches up on admin entry and reconnect.
     * Idempotent.
     */
    fun startLifecycleObserver() {
        if (!lifecycleStarted.compareAndSet(false, true)) return
        applicationScope.launch {
            var previousConnected: Boolean? = null
            var previousAdminKey: Pair<String, Long>? = null
            combine(
                    userSessionManager.sessionState,
                    userSessionManager.sessionGenerationFlow,
                    foodRepository.isRtdbConnected,
                ) { session, gen, connected ->
                    Triple(session, gen, connected)
                }
                .distinctUntilChanged()
                .collect { (session, gen, connected) ->
                    val admin = session as? UserSessionState.Admin
                    if (admin == null) {
                        previousAdminKey = null
                        previousConnected = connected
                        _syncState.value = BestSellingSyncUiState.Idle
                        return@collect
                    }
                    val adminKey = admin.user.uid to gen
                    val isNewAdminSession = adminKey != previousAdminKey
                    val justReconnected = previousConnected == false && connected
                    previousAdminKey = adminKey
                    previousConnected = connected

                    if (!connected) {
                        _syncState.value = BestSellingSyncUiState.OfflinePending
                        return@collect
                    }
                    if (isNewAdminSession || justReconnected) {
                        val trigger =
                            if (justReconnected) BestSellingSyncTrigger.RTDB_RECONNECTED
                            else BestSellingSyncTrigger.ADMIN_AREA_ENTERED
                        applicationScope.launch {
                            syncNow(
                                expectedAdminUid = admin.user.uid,
                                expectedSessionGeneration = gen,
                                trigger = trigger,
                            )
                        }
                    }
                }
        }
    }

    /** Called when the app returns to foreground from background (`FoodApplication`). */
    fun onAppForegrounded() {
        val admin = userSessionManager.sessionState.value as? UserSessionState.Admin ?: return
        val gen = userSessionManager.currentSessionGeneration
        if (!foodRepository.isRtdbConnected.value) {
            _syncState.value = BestSellingSyncUiState.OfflinePending
            return
        }
        applicationScope.launch {
            syncNow(
                expectedAdminUid = admin.user.uid,
                expectedSessionGeneration = gen,
                trigger = BestSellingSyncTrigger.APP_FOREGROUNDED,
            )
        }
    }

    /** Triggers a background sync for the currently active Admin session (fire-and-forget). */
    fun requestBackgroundSync(
        expectedAdminUid: String,
        expectedSessionGeneration: Long,
        trigger: BestSellingSyncTrigger,
    ) {
        applicationScope.launch {
            syncNow(
                expectedAdminUid = expectedAdminUid,
                expectedSessionGeneration = expectedSessionGeneration,
                trigger = trigger,
            )
        }
    }

    /**
     * Executes (or coalesces into) a server-authoritative recalculation and full-table replacement
     * of `PublicStats/BestSelling`. Safe under concurrent triggers, rapid sequential completions,
     * offline/reconnect, logout, and Admin role revocation.
     */
    suspend fun syncNow(
        expectedAdminUid: String,
        expectedSessionGeneration: Long,
        trigger: BestSellingSyncTrigger,
    ): BestSellingSyncResult {
        val cleanUid = expectedAdminUid.trim()
        if (cleanUid.isEmpty()) return BestSellingSyncResult.Unauthorized
        val guard = buildAdminWriteGuard(cleanUid, expectedSessionGeneration)
        if (!guard.isWriteStillAuthorized()) return BestSellingSyncResult.Unauthorized

        if (!foodRepository.isRtdbConnected.value) {
            if (guard.isWriteStillAuthorized()) {
                _syncState.value = BestSellingSyncUiState.OfflinePending
            }
            return BestSellingSyncResult.Offline
        }

        val callerVersion = requestedVersion.incrementAndGet()

        return syncMutex.withLock {
            if (!guard.isWriteStillAuthorized()) {
                return@withLock BestSellingSyncResult.Unauthorized
            }
            if (
                lastSyncedVersion.get() >= callerVersion &&
                    trigger != BestSellingSyncTrigger.MANUAL_REFRESH
            ) {
                val currentUi = _syncState.value
                if (currentUi is BestSellingSyncUiState.Synced) {
                    return@withLock BestSellingSyncResult.Synced(
                        foodCount = currentUi.foodCount,
                        clearedTable = currentUi.clearedTable,
                        completedAtMillis = currentUi.syncedAtMillis,
                    )
                }
            }

            var latestResult: BestSellingSyncResult =
                BestSellingSyncResult.Failed(OrderErrorCode.UNKNOWN, "No sync iteration executed")

            while (true) {
                val runVersion = requestedVersion.get()
                if (!guard.isWriteStillAuthorized()) {
                    return@withLock BestSellingSyncResult.Unauthorized
                }
                if (!foodRepository.isRtdbConnected.value) {
                    if (guard.isWriteStillAuthorized()) {
                        _syncState.value = BestSellingSyncUiState.OfflinePending
                    }
                    return@withLock BestSellingSyncResult.Offline
                }

                _syncState.value = BestSellingSyncUiState.Syncing

                val fetchResult =
                    try {
                        statisticsRepository.fetchAllOrdersFromServer(expectedAdminUid = cleanUid)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        ServerAllOrdersFetchResult.Error(
                            code = OrderErrorCode.UNKNOWN,
                            detail = e.message,
                        )
                    }

                if (!guard.isWriteStillAuthorized()) {
                    return@withLock BestSellingSyncResult.Unauthorized
                }

                // Anti-stale guard: if another sync was requested while fetch was in flight
                // (e.g., another order just completed), discard this potentially stale snapshot
                // and immediately re-fetch before writing!
                if (requestedVersion.get() > runVersion) {
                    continue
                }

                when (fetchResult) {
                    is ServerAllOrdersFetchResult.Error -> {
                        latestResult =
                            when (fetchResult.code) {
                                OrderErrorCode.PERMISSION_DENIED,
                                OrderErrorCode.UNAUTHENTICATED -> {
                                    BestSellingSyncResult.Unauthorized
                                }
                                OrderErrorCode.NETWORK_OR_OFFLINE -> {
                                    if (guard.isWriteStillAuthorized()) {
                                        _syncState.value = BestSellingSyncUiState.OfflinePending
                                    }
                                    BestSellingSyncResult.Offline
                                }
                                else -> {
                                    if (guard.isWriteStillAuthorized()) {
                                        _syncState.value =
                                            BestSellingSyncUiState.Error(isMalformedData = false)
                                    }
                                    BestSellingSyncResult.Failed(
                                        code = fetchResult.code,
                                        detail = fetchResult.detail,
                                    )
                                }
                            }
                        return@withLock latestResult
                    }

                    is ServerAllOrdersFetchResult.Success -> {
                        val evaluation =
                            withContext(computationDispatcher) {
                                AdminAnalyticsEngine.evaluatePublicBestSelling(fetchResult.orders)
                            }
                        val totalMalformedCount =
                            fetchResult.malformedCount + evaluation.invalidOrderCount
                        if (totalMalformedCount > 0) {
                            // Preserve previous PublicStats/BestSelling when server has any
                            // unreadable, corrupted, inconsistent, or missing-timestamp order
                            // records (even when mixed with valid orders).
                            if (guard.isWriteStillAuthorized()) {
                                _syncState.value =
                                    BestSellingSyncUiState.Error(isMalformedData = true)
                            }
                            return@withLock BestSellingSyncResult.SkippedMalformedData(
                                malformedOrderCount = totalMalformedCount
                            )
                        }

                        val fullBestSellingMap = evaluation.bestSellingMap

                        if (!guard.isWriteStillAuthorized()) {
                            return@withLock BestSellingSyncResult.Unauthorized
                        }
                        if (requestedVersion.get() > runVersion) {
                            continue
                        }

                        val writeResult =
                            statisticsRepository.replaceBestSellingStats(
                                bestSellingCounts = fullBestSellingMap,
                                expectedAdminUid = cleanUid,
                                sessionWriteGuard = guard,
                            )

                        when (writeResult) {
                            is BestSellingWriteResult.Success -> {
                                lastSyncedVersion.set(runVersion)
                                val now = clockMillis()
                                if (guard.isWriteStillAuthorized()) {
                                    _syncState.value =
                                        BestSellingSyncUiState.Synced(
                                            foodCount = writeResult.writtenFoodCount,
                                            clearedTable = writeResult.clearedTable,
                                            syncedAtMillis = now,
                                        )
                                }
                                latestResult =
                                    BestSellingSyncResult.Synced(
                                        foodCount = writeResult.writtenFoodCount,
                                        clearedTable = writeResult.clearedTable,
                                        completedAtMillis = now,
                                    )
                                // If yet another request arrived while writing, loop once more so
                                // the newer state is guaranteed to be reflected on the server.
                                if (
                                    requestedVersion.get() > runVersion &&
                                        guard.isWriteStillAuthorized()
                                ) {
                                    continue
                                }
                                return@withLock latestResult
                            }
                            BestSellingWriteResult.Unauthorized -> {
                                return@withLock BestSellingSyncResult.Unauthorized
                            }
                            BestSellingWriteResult.Offline -> {
                                if (guard.isWriteStillAuthorized()) {
                                    _syncState.value = BestSellingSyncUiState.OfflinePending
                                }
                                return@withLock BestSellingSyncResult.Offline
                            }
                            is BestSellingWriteResult.Failure -> {
                                if (guard.isWriteStillAuthorized()) {
                                    _syncState.value =
                                        BestSellingSyncUiState.Error(isMalformedData = false)
                                }
                                return@withLock BestSellingSyncResult.Failed(
                                    code = writeResult.code,
                                    detail = writeResult.detail,
                                )
                            }
                        }
                    }
                }
            }
            @Suppress("UNREACHABLE_CODE") latestResult
        }
    }

    private fun buildAdminWriteGuard(
        expectedAdminUid: String,
        expectedSessionGeneration: Long,
    ): SessionWriteGuard = SessionWriteGuard {
        val currentGen = userSessionManager.currentSessionGeneration
        val currentSession = userSessionManager.sessionState.value
        val currentAuthUid = authRepository.currentUser()?.uid?.trim()
        currentGen == expectedSessionGeneration &&
            currentSession is UserSessionState.Admin &&
            currentSession.user.uid == expectedAdminUid &&
            currentAuthUid == expectedAdminUid
    }
}
