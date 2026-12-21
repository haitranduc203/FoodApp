package com.example.foodapp.feature.order

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.foodapp.R
import com.example.foodapp.core.navigation.Screen
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.Order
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

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class OrderDetailViewModel
@Inject
constructor(
    savedStateHandle: SavedStateHandle,
    private val userSessionManager: UserSessionManager,
    private val orderRepository: OrderRepository,
) : ViewModel() {

    val orderId: String =
        savedStateHandle.get<String>(Screen.OrderDetail.ARG_ORDER_ID).orEmpty().trim()
    private val retryTrigger = MutableStateFlow(0L)

    private val authorizedViewerFlow =
        userSessionManager.sessionState
            .map { session ->
                when (session) {
                    is UserSessionState.Customer ->
                        ViewerIdentity(session.user.uid, isAdmin = false)
                    is UserSessionState.Admin -> ViewerIdentity(session.user.uid, isAdmin = true)
                    else -> null
                }
            }
            .distinctUntilChanged()

    val uiState: StateFlow<OrderDetailUiState> =
        combine(authorizedViewerFlow, retryTrigger) { viewer, _ -> viewer }
            .flatMapLatest { viewer ->
                if (orderId.isEmpty()) {
                    flowOf(OrderDetailUiState.NotFound)
                } else if (viewer == null) {
                    flowOf(OrderDetailUiState.Error(R.string.order_detail_permission_error))
                } else {
                    orderRepository.observeOrder(orderId).map { stream ->
                        mapStreamState(stream, viewer)
                    }
                }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = OrderDetailUiState.Loading,
            )

    fun retry() {
        retryTrigger.update { it + 1L }
    }

    private fun mapStreamState(
        stream: DataStreamState<Order?>,
        viewer: ViewerIdentity,
    ): OrderDetailUiState =
        when (stream) {
            is DataStreamState.Loading -> OrderDetailUiState.Loading
            is DataStreamState.Error -> {
                val msg = stream.cause.message.orEmpty().lowercase()
                val resId =
                    if (msg.contains("permission") || msg.contains("denied")) {
                        R.string.order_detail_permission_error
                    } else {
                        R.string.order_detail_load_error
                    }
                OrderDetailUiState.Error(resId)
            }

            is DataStreamState.Success -> {
                val order = stream.data
                when {
                    order == null -> OrderDetailUiState.NotFound
                    !viewer.isAdmin && order.userId != viewer.uid ->
                        OrderDetailUiState.Error(R.string.order_detail_permission_error)
                    else -> OrderDetailUiState.Content(order)
                }
            }
        }

    private data class ViewerIdentity(val uid: String, val isAdmin: Boolean)

    companion object {
        private const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
