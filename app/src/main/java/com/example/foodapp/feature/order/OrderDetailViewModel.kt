package com.example.foodapp.feature.order

import androidx.annotation.StringRes
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.foodapp.R
import com.example.foodapp.core.navigation.Screen
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.Order
import com.example.foodapp.domain.model.OrderStatus
import com.example.foodapp.domain.model.OrderTransitionResult
import com.example.foodapp.domain.model.OrderTransitionRules
import com.example.foodapp.domain.model.UserRole
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.repository.FoodRepository
import com.example.foodapp.domain.repository.OrderRepository
import com.example.foodapp.domain.session.UserSessionManager
import com.example.foodapp.domain.usecase.UpdateOrderStatusUseCase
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
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class OrderDetailViewModel
private constructor(
    savedStateHandle: SavedStateHandle,
    private val userSessionManager: UserSessionManager,
    private val orderRepository: OrderRepository,
    private val foodRepository: FoodRepository?,
    private val updateOrderStatusUseCase: UpdateOrderStatusUseCase,
    @Suppress("UNUSED_PARAMETER") unused: Unit,
) : ViewModel() {

    @Inject
    constructor(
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
        unused = Unit,
    )

    internal constructor(
        savedStateHandle: SavedStateHandle,
        userSessionManager: UserSessionManager,
        orderRepository: OrderRepository,
    ) : this(
        savedStateHandle = savedStateHandle,
        userSessionManager = userSessionManager,
        orderRepository = orderRepository,
        foodRepository = null,
        updateOrderStatusUseCase = UpdateOrderStatusUseCase(orderRepository, userSessionManager),
        unused = Unit,
    )

    val orderId: String =
        savedStateHandle.get<String>(Screen.OrderDetail.ARG_ORDER_ID).orEmpty().trim()
    private val retryTrigger = MutableStateFlow(0L)
    private val actionOverlay = MutableStateFlow(ActionOverlay())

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
                if (orderId.isEmpty()) {
                    flowOf(OrderDetailUiState.NotFound)
                } else if (viewer == null) {
                    flowOf(OrderDetailUiState.Error(R.string.order_detail_permission_error))
                } else {
                    combine(orderRepository.observeOrder(orderId), storePhoneFlow, actionOverlay) {
                        stream,
                        storePhone,
                        overlay ->
                        mapStreamState(stream, viewer, storePhone, overlay)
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

    fun clearFeedback() {
        actionOverlay.update { it.copy(feedbackMessageResId = null, isFeedbackError = false) }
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

    private fun mapStreamState(
        stream: DataStreamState<Order?>,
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
        @StringRes val feedbackMessageResId: Int? = null,
        val isFeedbackError: Boolean = false,
    )

    companion object {
        private const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
