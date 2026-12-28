package com.example.foodapp.feature.admin

import androidx.annotation.StringRes
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.foodapp.R
import com.example.foodapp.domain.model.AdminAnalyticsEngine
import com.example.foodapp.domain.model.AdminAnalyticsSnapshot
import com.example.foodapp.domain.model.AnalyticsTimeRange
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.Food
import com.example.foodapp.domain.model.Order
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.repository.FoodRepository
import com.example.foodapp.domain.repository.OrderRepository
import com.example.foodapp.domain.session.UserSessionManager
import com.example.foodapp.domain.session.sessionScopedStateIn
import com.example.foodapp.domain.usecase.BestSellingSyncCoordinator
import com.example.foodapp.domain.usecase.BestSellingSyncTrigger
import com.example.foodapp.domain.usecase.BestSellingSyncUiState
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface AdminAnalyticsUiState {
    data object Loading : AdminAnalyticsUiState

    data object Unauthorized : AdminAnalyticsUiState

    data class Error(@param:StringRes val messageResId: Int) : AdminAnalyticsUiState

    data class Content(
        val adminUid: String,
        val sessionGeneration: Long,
        val snapshot: AdminAnalyticsSnapshot,
        val selectedDayIndex: Int,
        val isOnline: Boolean,
        val syncState: BestSellingSyncUiState,
    ) : AdminAnalyticsUiState
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class AdminAnalyticsViewModel
internal constructor(
    private val savedStateHandle: SavedStateHandle,
    private val userSessionManager: UserSessionManager,
    private val orderRepository: OrderRepository,
    private val foodRepository: FoodRepository,
    private val bestSellingSyncCoordinator: BestSellingSyncCoordinator,
    private val computationDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val clockMillis: () -> Long = System::currentTimeMillis,
) : ViewModel() {

    @Inject
    constructor(
        savedStateHandle: SavedStateHandle,
        userSessionManager: UserSessionManager,
        orderRepository: OrderRepository,
        foodRepository: FoodRepository,
        bestSellingSyncCoordinator: BestSellingSyncCoordinator,
    ) : this(
        savedStateHandle = savedStateHandle,
        userSessionManager = userSessionManager,
        orderRepository = orderRepository,
        foodRepository = foodRepository,
        bestSellingSyncCoordinator = bestSellingSyncCoordinator,
        computationDispatcher = Dispatchers.Default,
        clockMillis = System::currentTimeMillis,
    )

    private val _selectedRange = MutableStateFlow(AnalyticsTimeRange.LAST_7_DAYS)
    private val _selectedDayIndex = MutableStateFlow(DEFAULT_TODAY_DAY_INDEX)
    private val retryTrigger = MutableStateFlow(0L)

    private var boundAdminKey: Pair<String, Long>? = null

    init {
        viewModelScope.launch {
            combine(userSessionManager.sessionState, userSessionManager.sessionGenerationFlow) {
                    session,
                    gen ->
                    (session as? UserSessionState.Admin)?.user?.uid to gen
                }
                .collect { (adminUid, gen) ->
                    if (adminUid == null) {
                        clearPersistedRange()
                        _selectedRange.value = AnalyticsTimeRange.LAST_7_DAYS
                        _selectedDayIndex.value = DEFAULT_TODAY_DAY_INDEX
                        boundAdminKey = null
                    } else {
                        val key = adminUid to gen
                        val savedOwner = savedStateHandle.get<String>(KEY_OWNER_UID)
                        if (boundAdminKey == null && savedOwner == adminUid) {
                            val restoredRange =
                                savedStateHandle.get<String>(KEY_RANGE)?.let { raw ->
                                    runCatching { AnalyticsTimeRange.valueOf(raw) }.getOrNull()
                                } ?: AnalyticsTimeRange.LAST_7_DAYS
                            _selectedRange.value = restoredRange
                        } else if (boundAdminKey != null && boundAdminKey != key) {
                            clearPersistedRange()
                            _selectedRange.value = AnalyticsTimeRange.LAST_7_DAYS
                            _selectedDayIndex.value = DEFAULT_TODAY_DAY_INDEX
                        }
                        boundAdminKey = key
                    }
                }
        }
    }

    val uiState: StateFlow<AdminAnalyticsUiState> =
        userSessionManager.sessionScopedStateIn(
            scope = viewModelScope,
            stopTimeoutMillis = STOP_TIMEOUT_MILLIS,
            resolveOwnerKey = { (it as? UserSessionState.Admin)?.user?.uid },
            safeValueFor = { session ->
                if (session is UserSessionState.Admin) AdminAnalyticsUiState.Loading
                else AdminAnalyticsUiState.Unauthorized
            },
            sourceForOwner = { adminUid ->
                val sessionGen = userSessionManager.currentSessionGeneration
                val dayBoundaryTicks =
                    observeVietnamDayBoundaryTicks(
                        serverTimeOffsetMillis = foodRepository.serverTimeOffsetMillis,
                        isAppInForeground = foodRepository.isAppInForeground,
                        clockRefreshEpoch = foodRepository.clockRefreshEpoch,
                        clockMillis = clockMillis,
                    )
                retryTrigger.flatMapLatest {
                    combine(
                            orderRepository.observeAllOrders(),
                            foodRepository.foodsState,
                            _selectedRange,
                            _selectedDayIndex,
                            foodRepository.isRtdbConnected,
                            foodRepository.serverTimeOffsetMillis,
                            bestSellingSyncCoordinator.syncState,
                            dayBoundaryTicks,
                        ) { values ->
                            @Suppress("UNCHECKED_CAST")
                            val ordersStream = values[0] as DataStreamState<List<Order>>
                            @Suppress("UNCHECKED_CAST")
                            val foodsStream = values[1] as DataStreamState<List<Food>>
                            val selectedRange = values[2] as AnalyticsTimeRange
                            val selectedDayIdx = values[3] as Int
                            val isOnline = values[4] as Boolean
                            val serverTimeOffset = values[5] as Long?
                            val syncState = values[6] as BestSellingSyncUiState
                            val dayStartMillis = values[7] as Long

                            when (ordersStream) {
                                is DataStreamState.Loading -> AdminAnalyticsUiState.Loading
                                is DataStreamState.Error -> {
                                    val msg = ordersStream.cause.message.orEmpty().lowercase()
                                    val resId =
                                        if (msg.contains("permission") || msg.contains("admin")) {
                                            R.string.order_detail_permission_error
                                        } else {
                                            R.string.admin_analytics_load_error
                                        }
                                    AdminAnalyticsUiState.Error(resId)
                                }
                                is DataStreamState.Success -> {
                                    val foods =
                                        (foodsStream as? DataStreamState.Success)?.data.orEmpty()
                                    val estimatedNow =
                                        maxOf(
                                            clockMillis() + (serverTimeOffset ?: 0L),
                                            dayStartMillis,
                                        )
                                    val snapshot =
                                        AdminAnalyticsEngine.computeAnalytics(
                                            orders = ordersStream.data,
                                            foods = foods,
                                            selectedRange = selectedRange,
                                            nowMillis = estimatedNow,
                                        )
                                    val safeDayIdx =
                                        selectedDayIdx.coerceIn(
                                            0,
                                            (snapshot.last7DaysRevenue.size - 1).coerceAtLeast(0),
                                        )
                                    AdminAnalyticsUiState.Content(
                                        adminUid = adminUid,
                                        sessionGeneration = sessionGen,
                                        snapshot = snapshot,
                                        selectedDayIndex = safeDayIdx,
                                        isOnline = isOnline,
                                        syncState = syncState,
                                    )
                                }
                            }
                        }
                        .flowOn(computationDispatcher)
                }
            },
        )

    fun selectRange(range: AnalyticsTimeRange) {
        val admin = userSessionManager.sessionState.value as? UserSessionState.Admin ?: return
        _selectedRange.value = range
        savedStateHandle[KEY_OWNER_UID] = admin.user.uid
        savedStateHandle[KEY_RANGE] = range.name
    }

    fun selectChartDay(dayIndex: Int) {
        if (dayIndex in 0..DEFAULT_TODAY_DAY_INDEX) {
            _selectedDayIndex.value = dayIndex
        }
    }

    fun onAnalyticsEntered() {
        val admin = userSessionManager.sessionState.value as? UserSessionState.Admin ?: return
        val gen = userSessionManager.currentSessionGeneration
        bestSellingSyncCoordinator.requestBackgroundSync(
            expectedAdminUid = admin.user.uid,
            expectedSessionGeneration = gen,
            trigger = BestSellingSyncTrigger.ADMIN_AREA_ENTERED,
        )
    }

    fun triggerManualBestSellingSync() {
        val admin = userSessionManager.sessionState.value as? UserSessionState.Admin ?: return
        val gen = userSessionManager.currentSessionGeneration
        viewModelScope.launch {
            bestSellingSyncCoordinator.syncNow(
                expectedAdminUid = admin.user.uid,
                expectedSessionGeneration = gen,
                trigger = BestSellingSyncTrigger.MANUAL_REFRESH,
            )
        }
    }

    fun retry() {
        orderRepository.retryAllOrders()
        foodRepository.retryMenuSync()
        retryTrigger.update { it + 1L }
        triggerManualBestSellingSync()
    }

    private fun clearPersistedRange() {
        savedStateHandle.remove<String>(KEY_OWNER_UID)
        savedStateHandle.remove<String>(KEY_RANGE)
    }

    companion object {
        private const val STOP_TIMEOUT_MILLIS = 5_000L
        private const val DEFAULT_TODAY_DAY_INDEX = 6
        private const val KEY_OWNER_UID = "admin_analytics_owner_uid"
        private const val KEY_RANGE = "admin_analytics_selected_range"
    }
}
