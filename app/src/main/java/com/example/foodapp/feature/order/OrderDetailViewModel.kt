package com.example.foodapp.feature.order

import androidx.annotation.StringRes
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.foodapp.R
import com.example.foodapp.core.navigation.Screen
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.Order
import com.example.foodapp.domain.model.OrderRefundState
import com.example.foodapp.domain.model.OrderRefundStatus
import com.example.foodapp.domain.model.OrderStatus
import com.example.foodapp.domain.model.OrderTransitionResult
import com.example.foodapp.domain.model.OrderTransitionRules
import com.example.foodapp.domain.model.PaymentMethod
import com.example.foodapp.domain.model.PaymentStatus
import com.example.foodapp.domain.model.ReorderCommitSummary
import com.example.foodapp.domain.model.ReorderExecutionResult
import com.example.foodapp.domain.model.ReorderPreviewResult
import com.example.foodapp.domain.model.UserRole
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.repository.FoodRepository
import com.example.foodapp.domain.repository.OrderRepository
import com.example.foodapp.domain.session.UserSessionManager
import com.example.foodapp.domain.usecase.BuildReorderPreviewUseCase
import com.example.foodapp.domain.usecase.ConfirmReorderUseCase
import com.example.foodapp.domain.usecase.SandboxGateway
import com.example.foodapp.domain.usecase.SandboxRefundOutcome
import com.example.foodapp.domain.usecase.UpdateOrderStatusUseCase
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

sealed interface OrderDetailReorderEvent {
    data class NavigateToCart(val summary: ReorderCommitSummary) : OrderDetailReorderEvent

    data class ShowMessage(@get:StringRes @param:StringRes val messageResId: Int) :
        OrderDetailReorderEvent
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class OrderDetailViewModel
private constructor(
    savedStateHandle: SavedStateHandle,
    private val userSessionManager: UserSessionManager,
    private val orderRepository: OrderRepository,
    private val foodRepository: FoodRepository?,
    private val updateOrderStatusUseCase: UpdateOrderStatusUseCase,
    private val buildReorderPreviewUseCase: BuildReorderPreviewUseCase?,
    private val confirmReorderUseCase: ConfirmReorderUseCase?,
    private val isSandboxGatewayEnabled: Boolean,
    private val sandboxRefundExecutor:
        suspend (
            orderId: String, action: String, reason: String, expectedAdminUid: String,
        ) -> SandboxRefundOutcome,
    @Suppress("UNUSED_PARAMETER") unused: Unit,
) : ViewModel() {

    @Inject
    constructor(
        savedStateHandle: SavedStateHandle,
        userSessionManager: UserSessionManager,
        orderRepository: OrderRepository,
        foodRepository: FoodRepository,
        updateOrderStatusUseCase: UpdateOrderStatusUseCase,
        buildReorderPreviewUseCase: BuildReorderPreviewUseCase,
        confirmReorderUseCase: ConfirmReorderUseCase,
    ) : this(
        savedStateHandle = savedStateHandle,
        userSessionManager = userSessionManager,
        orderRepository = orderRepository,
        foodRepository = foodRepository,
        updateOrderStatusUseCase = updateOrderStatusUseCase,
        buildReorderPreviewUseCase = buildReorderPreviewUseCase,
        confirmReorderUseCase = confirmReorderUseCase,
        isSandboxGatewayEnabled = SandboxGateway.enabled,
        sandboxRefundExecutor = SandboxGateway::requestRefund,
        unused = Unit,
    )

    internal constructor(
        savedStateHandle: SavedStateHandle,
        userSessionManager: UserSessionManager,
        orderRepository: OrderRepository,
        isSandboxGatewayEnabled: Boolean = SandboxGateway.enabled,
        sandboxRefundExecutor:
            suspend (
                orderId: String, action: String, reason: String, expectedAdminUid: String,
            ) -> SandboxRefundOutcome =
            SandboxGateway::requestRefund,
    ) : this(
        savedStateHandle = savedStateHandle,
        userSessionManager = userSessionManager,
        orderRepository = orderRepository,
        foodRepository = null,
        updateOrderStatusUseCase = UpdateOrderStatusUseCase(orderRepository, userSessionManager),
        buildReorderPreviewUseCase = null,
        confirmReorderUseCase = null,
        isSandboxGatewayEnabled = isSandboxGatewayEnabled,
        sandboxRefundExecutor = sandboxRefundExecutor,
        unused = Unit,
    )

    internal constructor(
        savedStateHandle: SavedStateHandle,
        userSessionManager: UserSessionManager,
        orderRepository: OrderRepository,
        foodRepository: FoodRepository,
        updateOrderStatusUseCase: UpdateOrderStatusUseCase,
    ) : this(
        savedStateHandle = savedStateHandle,
        userSessionManager = userSessionManager,
        orderRepository = orderRepository,
        foodRepository = foodRepository,
        updateOrderStatusUseCase = updateOrderStatusUseCase,
        buildReorderPreviewUseCase = null,
        confirmReorderUseCase = null,
        isSandboxGatewayEnabled = SandboxGateway.enabled,
        sandboxRefundExecutor = SandboxGateway::requestRefund,
        unused = Unit,
    )

    val orderId: String =
        savedStateHandle.get<String>(Screen.OrderDetail.ARG_ORDER_ID).orEmpty().trim()
    private val retryTrigger = MutableStateFlow(0L)
    private val refundRetryTrigger = MutableStateFlow(0L)
    private val actionOverlay = MutableStateFlow(ActionOverlay())
    private val _reorderUiState = MutableStateFlow<ReorderUiState>(ReorderUiState.Idle)
    val reorderUiState: StateFlow<ReorderUiState> = _reorderUiState.asStateFlow()
    private val _reorderEvents = Channel<OrderDetailReorderEvent>(Channel.BUFFERED)
    val reorderEvents: Flow<OrderDetailReorderEvent> = _reorderEvents.receiveAsFlow()

    private val authorizedViewerFlow =
        combine(userSessionManager.sessionState, userSessionManager.sessionGenerationFlow) {
                session,
                generation ->
                when (session) {
                    is UserSessionState.Customer ->
                        ViewerIdentity(
                            uid = session.user.uid,
                            isAdmin = false,
                            sessionGeneration = generation,
                        )
                    is UserSessionState.Admin ->
                        ViewerIdentity(
                            uid = session.user.uid,
                            isAdmin = true,
                            sessionGeneration = generation,
                        )
                    else -> null
                }
            }
            .distinctUntilChanged()

    private val storePhoneFlow =
        (foodRepository?.storeSettingsState ?: flowOf(DataStreamState.Success(null)))
            .map { state -> ((state as? DataStreamState.Success)?.data?.phone).orEmpty().trim() }
            .distinctUntilChanged()

    val uiState: StateFlow<OrderDetailUiState> =
        combine(authorizedViewerFlow, retryTrigger) { viewer, _ -> viewer }
            .flatMapLatest { viewer ->
                actionOverlay.value = ActionOverlay()
                _reorderUiState.value = ReorderUiState.Idle
                if (orderId.isEmpty()) {
                    flowOf(OrderDetailUiState.NotFound)
                } else if (viewer == null) {
                    flowOf(OrderDetailUiState.Error(R.string.order_detail_permission_error))
                } else {
                    val refundFlow =
                        refundRetryTrigger.flatMapLatest {
                            orderRepository.observeOrderRefund(orderId)
                        }
                    combine(
                        orderRepository.observeOrder(orderId),
                        refundFlow,
                        storePhoneFlow,
                        actionOverlay,
                    ) { stream, refundState, storePhone, overlay ->
                        mapStreamState(stream, refundState, viewer, storePhone, overlay)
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

    fun retryOrderRefund() {
        refundRetryTrigger.update { it + 1L }
    }

    fun clearFeedback() {
        actionOverlay.update { it.copy(feedbackMessageResId = null, isFeedbackError = false) }
    }

    fun requestReorder() {
        val previewUseCase = buildReorderPreviewUseCase ?: return
        if (_reorderUiState.value !is ReorderUiState.Idle) return
        val content = uiState.value as? OrderDetailUiState.Content ?: return
        if (content.viewerRole != UserRole.CUSTOMER) return
        val customer = userSessionManager.sessionState.value as? UserSessionState.Customer ?: return
        val expectedUid = customer.user.uid
        val expectedGen = userSessionManager.currentSessionGeneration
        if (expectedUid != content.viewerUid || expectedGen != content.sessionGeneration) return

        val order = content.order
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
                    _reorderEvents.send(
                        OrderDetailReorderEvent.ShowMessage(R.string.reorder_error_unauthorized)
                    )
                }
                ReorderPreviewResult.MenuUnverified -> {
                    _reorderUiState.value = ReorderUiState.Idle
                    _reorderEvents.send(
                        OrderDetailReorderEvent.ShowMessage(R.string.reorder_error_unverified)
                    )
                }
                is ReorderPreviewResult.StorageError -> {
                    _reorderUiState.value = ReorderUiState.Idle
                    _reorderEvents.send(
                        OrderDetailReorderEvent.ShowMessage(R.string.reorder_error_storage)
                    )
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
                    _reorderEvents.send(OrderDetailReorderEvent.NavigateToCart(result.summary))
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
                    _reorderEvents.send(
                        OrderDetailReorderEvent.ShowMessage(R.string.reorder_error_unauthorized)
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

    fun performTransition(targetStatus: OrderStatus, reason: String = "") {
        val currentContent = uiState.value as? OrderDetailUiState.Content ?: return
        performTransition(
            expectedOrderId = currentContent.order.orderId,
            expectedFromStatus = currentContent.order.status,
            targetStatus = targetStatus,
            reason = reason,
            expectedViewerUid = currentContent.viewerUid,
            expectedViewerRole = currentContent.viewerRole,
            expectedSessionGeneration = currentContent.sessionGeneration,
        )
    }

    fun performTransition(
        expectedOrderId: String,
        expectedFromStatus: OrderStatus,
        targetStatus: OrderStatus,
        reason: String = "",
        expectedViewerUid: String,
        expectedViewerRole: UserRole,
        expectedSessionGeneration: Long,
    ) {
        // CRITICAL (P2-02): Verify authoritative UserSessionManager state directly rather than
        // relying solely on WhileSubscribed uiState.value, which can be stale after >5s background.
        val liveGen = userSessionManager.currentSessionGeneration
        val liveSession = userSessionManager.sessionState.value
        val (liveUid, liveRole) =
            when (liveSession) {
                is UserSessionState.Customer -> liveSession.user.uid to UserRole.CUSTOMER
                is UserSessionState.Admin -> liveSession.user.uid to UserRole.ADMIN
                else -> return
            }
        if (
            liveGen != expectedSessionGeneration ||
                liveUid != expectedViewerUid ||
                liveRole != expectedViewerRole
        ) {
            return
        }

        val currentContent = uiState.value as? OrderDetailUiState.Content ?: return
        if (currentContent.isTransitioning) return
        if (
            currentContent.order.orderId != expectedOrderId ||
                currentContent.order.status != expectedFromStatus ||
                currentContent.viewerUid != expectedViewerUid ||
                currentContent.viewerRole != expectedViewerRole ||
                currentContent.sessionGeneration != expectedSessionGeneration ||
                targetStatus !in currentContent.allowedActions
        ) {
            actionOverlay.value =
                ActionOverlay(
                    isTransitioning = false,
                    feedbackMessageResId = R.string.order_transition_conflict,
                    isFeedbackError = true,
                )
            return
        }

        actionOverlay.value =
            ActionOverlay(
                isTransitioning = true,
                feedbackMessageResId = null,
                isFeedbackError = false,
            )
        viewModelScope.launch {
            val result =
                updateOrderStatusUseCase(
                    orderId = expectedOrderId,
                    expectedFromStatus = expectedFromStatus,
                    targetStatus = targetStatus,
                    rawReason = reason,
                    expectedActorUid = expectedViewerUid,
                    expectedActorRole = expectedViewerRole,
                    expectedSessionGeneration = expectedSessionGeneration,
                )
            if (userSessionManager.currentSessionGeneration != expectedSessionGeneration) {
                return@launch
            }
            val (msgRes, isErr) =
                when (result) {
                    is OrderTransitionResult.Success -> R.string.order_transition_success to false
                    is OrderTransitionResult.Conflict -> R.string.order_transition_conflict to true
                    is OrderTransitionResult.ValidationError -> result.messageResId to true
                    OrderTransitionResult.Unauthorized ->
                        R.string.order_transition_unauthorized to true
                    OrderTransitionResult.Offline -> R.string.order_transition_offline to true
                    is OrderTransitionResult.InvalidTransition,
                    is OrderTransitionResult.Failure -> R.string.order_transition_failed to true
                }
            actionOverlay.value =
                ActionOverlay(
                    isTransitioning = false,
                    feedbackMessageResId = msgRes,
                    isFeedbackError = isErr,
                )
        }
    }

    fun requestSandboxRefund(queryOnly: Boolean = false) {
        if (!isSandboxGatewayEnabled) return
        val liveGen = userSessionManager.currentSessionGeneration
        val liveSession = userSessionManager.sessionState.value as? UserSessionState.Admin ?: return
        val currentContent = uiState.value as? OrderDetailUiState.Content ?: return
        if (currentContent.isRefundBusy || currentContent.isTransitioning) return
        if (
            currentContent.viewerRole != UserRole.ADMIN ||
                currentContent.viewerUid != liveSession.user.uid ||
                currentContent.sessionGeneration != liveGen
        ) {
            return
        }
        val order = currentContent.order
        if (
            order.paymentMethod != PaymentMethod.ZALOPAY ||
                order.paymentStatus != PaymentStatus.PAID ||
                !isNegativeTerminalOrderStatus(order.status)
        ) {
            return
        }
        // Fail-closed: never allow Admin refund initiation/retry while refund status is Loading,
        // Error, in-flight (REQUESTING/VERIFICATION_REQUIRED/PROCESSING), or REFUNDED; and never
        // allow query-refund while REQUESTING so an active claim cannot be disrupted in-flight.
        val refundState = currentContent.refundState
        val isAllowedForState =
            if (queryOnly) {
                refundState is OrderRefundState.Loaded &&
                    refundState.info.status in
                        setOf(
                            OrderRefundStatus.VERIFICATION_REQUIRED,
                            OrderRefundStatus.PROCESSING,
                            OrderRefundStatus.FAILED,
                        )
            } else {
                refundState is OrderRefundState.NotRequested ||
                    (refundState is OrderRefundState.Loaded &&
                        refundState.info.status == OrderRefundStatus.FAILED)
            }
        if (!isAllowedForState) return

        val action = if (queryOnly) "query-refund" else "refund"
        val reason = order.statusHistory.lastOrNull { it.status == order.status }?.reason.orEmpty()
        actionOverlay.update {
            it.copy(isRefundBusy = true, feedbackMessageResId = null, isFeedbackError = false)
        }
        viewModelScope.launch {
            val result = sandboxRefundExecutor(order.orderId, action, reason, liveSession.user.uid)
            if (userSessionManager.currentSessionGeneration != liveGen) return@launch
            val (msgRes, isErr) =
                when (result.status) {
                    OrderRefundStatus.REFUNDED -> R.string.zlp_refund_feedback_refunded to false
                    OrderRefundStatus.PROCESSING -> R.string.zlp_refund_feedback_processing to false
                    OrderRefundStatus.REQUESTING -> R.string.zlp_refund_feedback_requesting to false
                    OrderRefundStatus.VERIFICATION_REQUIRED ->
                        R.string.zlp_refund_feedback_verification_required to true
                    OrderRefundStatus.FAILED,
                    null -> R.string.zlp_refund_feedback_failed to true
                }
            actionOverlay.update {
                it.copy(
                    isRefundBusy = false,
                    feedbackMessageResId = msgRes,
                    isFeedbackError = isErr,
                )
            }
        }
    }

    private fun mapStreamState(
        stream: DataStreamState<Order?>,
        refundState: OrderRefundState,
        viewer: ViewerIdentity,
        storePhone: String,
        overlay: ActionOverlay,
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
                    else -> {
                        val role = if (viewer.isAdmin) UserRole.ADMIN else UserRole.CUSTOMER
                        OrderDetailUiState.Content(
                            order = order,
                            viewerRole = role,
                            allowedActions =
                                OrderTransitionRules.allowedNextStatuses(order.status, role),
                            storePhone = storePhone,
                            isTransitioning = overlay.isTransitioning,
                            feedbackMessageResId = overlay.feedbackMessageResId,
                            isFeedbackError = overlay.isFeedbackError,
                            viewerUid = viewer.uid,
                            sessionGeneration = viewer.sessionGeneration,
                            refundState = refundState,
                            isRefundBusy = overlay.isRefundBusy,
                        )
                    }
                }
            }
        }

    private data class ViewerIdentity(
        val uid: String,
        val isAdmin: Boolean,
        val sessionGeneration: Long,
    )

    private data class ActionOverlay(
        val isTransitioning: Boolean = false,
        val isRefundBusy: Boolean = false,
        @get:StringRes @param:StringRes val feedbackMessageResId: Int? = null,
        val isFeedbackError: Boolean = false,
    )

    companion object {
        private const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
