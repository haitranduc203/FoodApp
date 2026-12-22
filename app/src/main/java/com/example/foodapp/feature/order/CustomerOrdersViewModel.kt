package com.example.foodapp.feature.order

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

enum class CustomerOrderFilter {
    ALL,
    IN_PROGRESS,
    COMPLETED,
    ENDED_OTHER,
}

sealed interface CustomerOrdersUiState {
    data object Loading : CustomerOrdersUiState

    data class Error(@StringRes val messageResId: Int) : CustomerOrdersUiState

    data class Content(
        val allOrders: List<Order>,
        val filteredOrders: List<Order>,
        val selectedFilter: CustomerOrderFilter,
    ) : CustomerOrdersUiState
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class CustomerOrdersViewModel
@Inject
constructor(
    private val userSessionManager: UserSessionManager,
    private val orderRepository: OrderRepository,
) : ViewModel() {

    private val selectedFilter = MutableStateFlow(CustomerOrderFilter.ALL)
    private val retryTrigger = MutableStateFlow(0L)

    private val customerUidFlow =
        userSessionManager.sessionState
            .map { session -> (session as? UserSessionState.Customer)?.user?.uid }
            .distinctUntilChanged()

    private val ordersStream =
        combine(customerUidFlow, retryTrigger) { uid, _ -> uid }
            .flatMapLatest { uid ->
                if (uid == null) {
                    flowOf(DataStreamState.Success(emptyList()))
                } else {
                    orderRepository.observeCustomerOrders(uid)
                }
            }

    val uiState: StateFlow<CustomerOrdersUiState> =
        combine(ordersStream, selectedFilter) { stream, filter ->
                when (stream) {
                    is DataStreamState.Loading -> CustomerOrdersUiState.Loading
                    is DataStreamState.Error ->
                        CustomerOrdersUiState.Error(R.string.orders_load_error)
                    is DataStreamState.Success -> {
                        val all = stream.data
                        CustomerOrdersUiState.Content(
                            allOrders = all,
                            filteredOrders = filterOrders(all, filter),
                            selectedFilter = filter,
                        )
                    }
                }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = CustomerOrdersUiState.Loading,
            )

    fun selectFilter(filter: CustomerOrderFilter) {
        selectedFilter.value = filter
    }

    fun retry() {
        retryTrigger.update { it + 1L }
    }

    companion object {
        private const val STOP_TIMEOUT_MILLIS = 5_000L

        internal fun filterOrders(orders: List<Order>, filter: CustomerOrderFilter): List<Order> =
            when (filter) {
                CustomerOrderFilter.ALL -> orders
                CustomerOrderFilter.IN_PROGRESS ->
                    orders.filter {
                        it.status == OrderStatus.PENDING ||
                            it.status == OrderStatus.CONFIRMED ||
                            it.status == OrderStatus.PREPARING ||
                            it.status == OrderStatus.DELIVERING
                    }
                CustomerOrderFilter.COMPLETED ->
                    orders.filter { it.status == OrderStatus.COMPLETED }
                CustomerOrderFilter.ENDED_OTHER ->
                    orders.filter {
                        it.status == OrderStatus.CANCELLED ||
                            it.status == OrderStatus.REJECTED ||
                            it.status == OrderStatus.DELIVERY_FAILED
                    }
            }
    }
}
