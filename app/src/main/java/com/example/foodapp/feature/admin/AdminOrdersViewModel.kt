package com.example.foodapp.feature.admin

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.foodapp.R
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.Order
import com.example.foodapp.domain.model.OrderStatus
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.repository.OrderRepository
import com.example.foodapp.domain.session.UserSessionManager
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class AdminOrderFilter {
    ALL,
    PENDING,
    CONFIRMED,
    PREPARING,
    DELIVERING,
    COMPLETED,
    ENDED_OTHER,
}

sealed interface AdminOrdersUiState {
    data object Loading : AdminOrdersUiState

    data class Error(@StringRes val messageResId: Int) : AdminOrdersUiState

    data class Content(
        val allOrders: List<Order>,
        val filteredOrders: List<Order>,
        val countsByFilter: Map<AdminOrderFilter, Int>,
        val selectedFilter: AdminOrderFilter,
        val searchQuery: String,
    ) : AdminOrdersUiState
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class AdminOrdersViewModel
@Inject
constructor(
    private val userSessionManager: UserSessionManager,
    private val orderRepository: OrderRepository,
) : ViewModel() {

    private val selectedFilter = MutableStateFlow(AdminOrderFilter.ALL)
    private val searchQuery = MutableStateFlow("")
    private val retryTrigger = MutableStateFlow(0L)

    private val adminUidFlow =
        userSessionManager.sessionState
            .map { session -> (session as? UserSessionState.Admin)?.user?.uid }
            .distinctUntilChanged()

    init {
        var lastIdentity: Pair<String?, Long> =
            ((userSessionManager.sessionState.value as? UserSessionState.Admin)?.user?.uid) to
                userSessionManager.currentSessionGeneration
        viewModelScope.launch {
            combine(userSessionManager.sessionState, userSessionManager.sessionGenerationFlow) {
                    session,
                    gen ->
                    ((session as? UserSessionState.Admin)?.user?.uid) to gen
                }
                .distinctUntilChanged()
                .collect { identity ->
                    if (identity != lastIdentity) {
                        lastIdentity = identity
                        selectedFilter.value = AdminOrderFilter.ALL
                        searchQuery.value = ""
                    }
                }
        }
    }

    private val ordersStream =
        combine(adminUidFlow, userSessionManager.sessionGenerationFlow, retryTrigger) {
                adminUid,
                _,
                _ ->
                adminUid
            }
            .flatMapLatest { adminUid ->
                if (adminUid == null) {
                    flowOf(DataStreamState.Error(SecurityException("Admin role required")))
                } else {
                    orderRepository.observeAllOrders()
                }
            }

    val uiState: StateFlow<AdminOrdersUiState> =
        combine(ordersStream, selectedFilter, searchQuery) { stream, filter, query ->
                when (stream) {
                    is DataStreamState.Loading -> AdminOrdersUiState.Loading
                    is DataStreamState.Error -> {
                        val msg = stream.cause.message.orEmpty().lowercase()
                        val resId =
                            if (msg.contains("permission") || msg.contains("admin")) {
                                R.string.order_detail_permission_error
                            } else {
                                R.string.admin_orders_load_error
                            }
                        AdminOrdersUiState.Error(resId)
                    }
                    is DataStreamState.Success -> {
                        val all = stream.data
                        val counts = buildCounts(all)
                        AdminOrdersUiState.Content(
                            allOrders = all,
                            filteredOrders = filterAndSearch(all, filter, query),
                            countsByFilter = counts,
                            selectedFilter = filter,
                            searchQuery = query,
                        )
                    }
                }
            }
            .stateIn(
                scope = viewModelScope,
                started =
                    SharingStarted.WhileSubscribed(
                        stopTimeoutMillis = STOP_TIMEOUT_MILLIS,
                        replayExpirationMillis = 0L,
                    ),
                initialValue = AdminOrdersUiState.Loading,
            )

    fun selectFilter(filter: AdminOrderFilter) {
        selectedFilter.value = filter
    }

    fun onSearchQueryChanged(query: String) {
        searchQuery.value = query
    }

    fun retry() {
        orderRepository.retryAllOrders()
        retryTrigger.update { it + 1L }
    }

    companion object {
        private const val STOP_TIMEOUT_MILLIS = 5_000L

        internal fun buildCounts(orders: List<Order>): Map<AdminOrderFilter, Int> =
            mapOf(
                AdminOrderFilter.ALL to orders.size,
                AdminOrderFilter.PENDING to orders.count { it.status == OrderStatus.PENDING },
                AdminOrderFilter.CONFIRMED to orders.count { it.status == OrderStatus.CONFIRMED },
                AdminOrderFilter.PREPARING to orders.count { it.status == OrderStatus.PREPARING },
                AdminOrderFilter.DELIVERING to orders.count { it.status == OrderStatus.DELIVERING },
                AdminOrderFilter.COMPLETED to orders.count { it.status == OrderStatus.COMPLETED },
                AdminOrderFilter.ENDED_OTHER to
                    orders.count {
                        it.status == OrderStatus.CANCELLED ||
                            it.status == OrderStatus.REJECTED ||
                            it.status == OrderStatus.DELIVERY_FAILED
                    },
            )

        internal fun filterAndSearch(
            orders: List<Order>,
            filter: AdminOrderFilter,
            query: String,
        ): List<Order> {
            val byStatus =
                when (filter) {
                    AdminOrderFilter.ALL -> orders
                    AdminOrderFilter.PENDING -> orders.filter { it.status == OrderStatus.PENDING }
                    AdminOrderFilter.CONFIRMED ->
                        orders.filter { it.status == OrderStatus.CONFIRMED }
                    AdminOrderFilter.PREPARING ->
                        orders.filter { it.status == OrderStatus.PREPARING }
                    AdminOrderFilter.DELIVERING ->
                        orders.filter { it.status == OrderStatus.DELIVERING }
                    AdminOrderFilter.COMPLETED ->
                        orders.filter { it.status == OrderStatus.COMPLETED }
                    AdminOrderFilter.ENDED_OTHER ->
                        orders.filter {
                            it.status == OrderStatus.CANCELLED ||
                                it.status == OrderStatus.REJECTED ||
                                it.status == OrderStatus.DELIVERY_FAILED
                        }
                }
            val cleanQuery = query.trim().lowercase(Locale.ROOT)
            if (cleanQuery.isEmpty()) return byStatus
            return byStatus.filter { order ->
                order.orderId.lowercase(Locale.ROOT).contains(cleanQuery) ||
                    order.deliveryAddress.phone.lowercase(Locale.ROOT).contains(cleanQuery)
            }
        }
    }
}
