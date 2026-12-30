package com.example.foodapp.feature.order

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.foodapp.R
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.Order
import com.example.foodapp.domain.model.OrderStatus
import com.example.foodapp.domain.model.ReorderCommitSummary
import com.example.foodapp.domain.model.ReorderExecutionResult
import com.example.foodapp.domain.model.ReorderPreviewResult
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.repository.OrderRepository
import com.example.foodapp.domain.session.UserSessionManager
import com.example.foodapp.domain.usecase.BuildReorderPreviewUseCase
import com.example.foodapp.domain.usecase.ConfirmReorderUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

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

sealed interface CustomerOrdersEvent {
    data class NavigateToCart(val summary: ReorderCommitSummary) : CustomerOrdersEvent

    data class ShowMessage(@get:StringRes @param:StringRes val messageResId: Int) :
        CustomerOrdersEvent
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class CustomerOrdersViewModel
private constructor(
    private val userSessionManager: UserSessionManager,
    private val orderRepository: OrderRepository,
    private val buildReorderPreviewUseCase: BuildReorderPreviewUseCase?,
    private val confirmReorderUseCase: ConfirmReorderUseCase?,
    @Suppress("UNUSED_PARAMETER") unused: Unit,
) : ViewModel() {

    @Inject
    constructor(
        userSessionManager: UserSessionManager,
        orderRepository: OrderRepository,
        buildReorderPreviewUseCase: BuildReorderPreviewUseCase,
        confirmReorderUseCase: ConfirmReorderUseCase,
    ) : this(
        userSessionManager = userSessionManager,
        orderRepository = orderRepository,
        buildReorderPreviewUseCase = buildReorderPreviewUseCase,
        confirmReorderUseCase = confirmReorderUseCase,
        unused = Unit,
    )

    internal constructor(
        userSessionManager: UserSessionManager,
        orderRepository: OrderRepository,
    ) : this(
        userSessionManager = userSessionManager,
        orderRepository = orderRepository,
        buildReorderPreviewUseCase = null,
        confirmReorderUseCase = null,
        unused = Unit,
    )

    private val selectedFilter = MutableStateFlow(CustomerOrderFilter.ALL)
    private val retryTrigger = MutableStateFlow(0L)

    private val _reorderUiState = MutableStateFlow<ReorderUiState>(ReorderUiState.Idle)
    val reorderUiState: StateFlow<ReorderUiState> = _reorderUiState.asStateFlow()

    private val _events = Channel<CustomerOrdersEvent>(Channel.BUFFERED)
    val events: Flow<CustomerOrdersEvent> = _events.receiveAsFlow()

    private val customerUidFlow =
        userSessionManager.sessionState
            .map { session -> (session as? UserSessionState.Customer)?.user?.uid }
            .distinctUntilChanged()

    init {
        var lastIdentity: Pair<String?, Long> =
            ((userSessionManager.sessionState.value as? UserSessionState.Customer)?.user?.uid) to
                userSessionManager.currentSessionGeneration
        viewModelScope.launch {
            combine(userSessionManager.sessionState, userSessionManager.sessionGenerationFlow) {
                    session,
                    gen ->
                    ((session as? UserSessionState.Customer)?.user?.uid) to gen
                }
                .distinctUntilChanged()
                .collect { identity ->
                    if (identity != lastIdentity) {
                        lastIdentity = identity
                        selectedFilter.value = CustomerOrderFilter.ALL
                        _reorderUiState.value = ReorderUiState.Idle
                    }
                }
        }
    }

    private val ordersStream =
        combine(customerUidFlow, userSessionManager.sessionGenerationFlow, retryTrigger) { uid, _, _
                ->
                uid
            }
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
                started =
                    SharingStarted.WhileSubscribed(
                        stopTimeoutMillis = STOP_TIMEOUT_MILLIS,
                        replayExpirationMillis = 0L,
                    ),
                initialValue = CustomerOrdersUiState.Loading,
            )

    fun selectFilter(filter: CustomerOrderFilter) {
        selectedFilter.value = filter
    }

    fun retry() {
        retryTrigger.update { it + 1L }
    }

    fun requestReorder(order: Order) {
        val previewUseCase = buildReorderPreviewUseCase ?: return
        if (_reorderUiState.value !is ReorderUiState.Idle) return
        val customer = userSessionManager.sessionState.value as? UserSessionState.Customer ?: return
        val expectedUid = customer.user.uid
        val expectedGen = userSessionManager.currentSessionGeneration

        _reorderUiState.value = ReorderUiState.Loading(order.orderId)
        viewModelScope.launch {
            val result =
                previewUseCase(
                    order = order,
                    expectedUid = expectedUid,
                    expectedSessionGeneration = expectedGen,
                )
            if (userSessionManager.currentSessionGeneration != expectedGen) {
                _reorderUiState.value = ReorderUiState.Idle
                return@launch
            }
            when (result) {
                is ReorderPreviewResult.Ready -> {
                    _reorderUiState.value =
                        ReorderUiState.Preview(order = order, preview = result.preview)
                }
                ReorderPreviewResult.Unauthorized -> {
                    _reorderUiState.value = ReorderUiState.Idle
                    _events.send(
                        CustomerOrdersEvent.ShowMessage(R.string.reorder_error_unauthorized)
                    )
                }
                ReorderPreviewResult.MenuUnverified -> {
                    _reorderUiState.value = ReorderUiState.Idle
                    _events.send(CustomerOrdersEvent.ShowMessage(R.string.reorder_error_unverified))
                }
                is ReorderPreviewResult.StorageError -> {
                    _reorderUiState.value = ReorderUiState.Idle
                    _events.send(CustomerOrdersEvent.ShowMessage(R.string.reorder_error_storage))
                }
            }
        }
    }

    fun confirmReorder() {
        val confirmUseCase = confirmReorderUseCase ?: return
        val current = _reorderUiState.value as? ReorderUiState.Preview ?: return
        if (current.isConfirming || !current.preview.canConfirm) return

        val expectedGen = current.preview.sessionGeneration
        _reorderUiState.value = current.copy(isConfirming = true, noticeResId = null)

        viewModelScope.launch {
            val result = confirmUseCase(order = current.order, preview = current.preview)
            if (userSessionManager.currentSessionGeneration != expectedGen) {
                _reorderUiState.value = ReorderUiState.Idle
                return@launch
            }
            when (result) {
                is ReorderExecutionResult.Success -> {
                    _reorderUiState.value = ReorderUiState.Idle
                    _events.send(CustomerOrdersEvent.NavigateToCart(result.summary))
                }
                is ReorderExecutionResult.MenuChangedNeedsReview -> {
                    _reorderUiState.value =
                        ReorderUiState.Preview(
                            order = current.order,
                            preview = result.refreshedPreview,
                            isConfirming = false,
                            noticeResId = R.string.reorder_notice_menu_changed,
                        )
                }
                ReorderExecutionResult.AlreadyInProgress -> {
                    _reorderUiState.value = current.copy(isConfirming = false)
                }
                ReorderExecutionResult.PendingCheckoutBlocked -> {
                    _reorderUiState.value =
                        current.copy(
                            isConfirming = false,
                            noticeResId = R.string.reorder_dialog_pending_checkout_blocked,
                        )
                }
                ReorderExecutionResult.NoAddableItems -> {
                    _reorderUiState.value =
                        current.copy(
                            isConfirming = false,
                            noticeResId = R.string.reorder_dialog_no_addable_items,
                        )
                }
                ReorderExecutionResult.MenuUnverified -> {
                    _reorderUiState.value =
                        current.copy(
                            isConfirming = false,
                            noticeResId = R.string.reorder_error_unverified,
                        )
                }
                ReorderExecutionResult.Unauthorized -> {
                    _reorderUiState.value = ReorderUiState.Idle
                    _events.send(
                        CustomerOrdersEvent.ShowMessage(R.string.reorder_error_unauthorized)
                    )
                }
                is ReorderExecutionResult.QuantityLimitExceeded,
                is ReorderExecutionResult.StorageError -> {
                    _reorderUiState.value =
                        current.copy(
                            isConfirming = false,
                            noticeResId = R.string.reorder_error_storage,
                        )
                }
            }
        }
    }

    fun dismissReorderDialog() {
        val current = _reorderUiState.value
        if (current is ReorderUiState.Preview && current.isConfirming) return
        _reorderUiState.value = ReorderUiState.Idle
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
