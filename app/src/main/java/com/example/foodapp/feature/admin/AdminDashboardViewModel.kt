package com.example.foodapp.feature.admin

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.foodapp.R
import com.example.foodapp.domain.model.AdminAnalyticsEngine
import com.example.foodapp.domain.model.AdminDashboardSnapshot
import com.example.foodapp.domain.model.DataStreamState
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

sealed interface AdminDashboardUiState {
    data object Loading : AdminDashboardUiState

    data object Unauthorized : AdminDashboardUiState

    data class Error(@param:StringRes val messageResId: Int) : AdminDashboardUiState

    data class Content(
        val adminUid: String,
        val sessionGeneration: Long,
        val snapshot: AdminDashboardSnapshot,
        val isOnline: Boolean,
        val syncState: BestSellingSyncUiState,
    ) : AdminDashboardUiState
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class AdminDashboardViewModel
internal constructor(
    private val userSessionManager: UserSessionManager,
    private val orderRepository: OrderRepository,
    private val foodRepository: FoodRepository,
    private val bestSellingSyncCoordinator: BestSellingSyncCoordinator,
    private val computationDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val clockMillis: () -> Long = System::currentTimeMillis,
) : ViewModel() {

    @Inject
    constructor(
        userSessionManager: UserSessionManager,
        orderRepository: OrderRepository,
        foodRepository: FoodRepository,
        bestSellingSyncCoordinator: BestSellingSyncCoordinator,
    ) : this(
        userSessionManager = userSessionManager,
        orderRepository = orderRepository,
        foodRepository = foodRepository,
        bestSellingSyncCoordinator = bestSellingSyncCoordinator,
        computationDispatcher = Dispatchers.Default,
        clockMillis = System::currentTimeMillis,
    )

    private val retryTrigger = MutableStateFlow(0L)

    val uiState: StateFlow<AdminDashboardUiState> =
        userSessionManager.sessionScopedStateIn(
            scope = viewModelScope,
            stopTimeoutMillis = STOP_TIMEOUT_MILLIS,
            resolveOwnerKey = { (it as? UserSessionState.Admin)?.user?.uid },
            safeValueFor = { session ->
                if (session is UserSessionState.Admin) AdminDashboardUiState.Loading
                else AdminDashboardUiState.Unauthorized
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
                            foodRepository.categoriesState,
                            foodRepository.isRtdbConnected,
                            foodRepository.serverTimeOffsetMillis,
                            bestSellingSyncCoordinator.syncState,
                            dayBoundaryTicks,
                        ) { values ->
                            @Suppress("UNCHECKED_CAST")
                            val ordersStream =
                                values[0]
                                    as DataStreamState<List<com.example.foodapp.domain.model.Order>>
                            @Suppress("UNCHECKED_CAST")
                            val foodsStream =
                                values[1]
                                    as DataStreamState<List<com.example.foodapp.domain.model.Food>>
                            @Suppress("UNCHECKED_CAST")
                            val categoriesStream =
                                values[2]
                                    as
                                    DataStreamState<List<com.example.foodapp.domain.model.Category>>
                            val isOnline = values[3] as Boolean
                            val serverTimeOffset = values[4] as Long?
                            val syncState = values[5] as BestSellingSyncUiState
                            val dayStartMillis = values[6] as Long

                            when (ordersStream) {
                                is DataStreamState.Loading -> AdminDashboardUiState.Loading
                                is DataStreamState.Error -> {
                                    val msg = ordersStream.cause.message.orEmpty().lowercase()
                                    val resId =
                                        if (msg.contains("permission") || msg.contains("admin")) {
                                            R.string.order_detail_permission_error
                                        } else {
                                            R.string.admin_dashboard_load_error
                                        }
                                    AdminDashboardUiState.Error(resId)
                                }
                                is DataStreamState.Success -> {
                                    val foods =
                                        (foodsStream as? DataStreamState.Success)?.data.orEmpty()
                                    val categories =
                                        (categoriesStream as? DataStreamState.Success)
                                            ?.data
                                            .orEmpty()
                                    val estimatedNow =
                                        maxOf(
                                            clockMillis() + (serverTimeOffset ?: 0L),
                                            dayStartMillis,
                                        )
                                    val snapshot =
                                        AdminAnalyticsEngine.computeDashboard(
                                            orders = ordersStream.data,
                                            foods = foods,
                                            categories = categories,
                                            nowMillis = estimatedNow,
                                        )
                                    AdminDashboardUiState.Content(
                                        adminUid = adminUid,
                                        sessionGeneration = sessionGen,
                                        snapshot = snapshot,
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

    fun onDashboardEntered() {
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

    companion object {
        private const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
