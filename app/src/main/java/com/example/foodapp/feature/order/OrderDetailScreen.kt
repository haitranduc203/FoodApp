package com.example.foodapp.feature.order

import android.content.Intent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.foodapp.R
import com.example.foodapp.core.ui.VndFormatter
import com.example.foodapp.core.ui.components.EmptyStateView
import com.example.foodapp.core.ui.components.ErrorStateView
import com.example.foodapp.core.ui.components.FoodAppAnimatedSnackbarHost
import com.example.foodapp.core.ui.components.FoodAppBanner
import com.example.foodapp.core.ui.components.FoodAppPrimaryButton
import com.example.foodapp.core.ui.components.FoodAppScreenHeader
import com.example.foodapp.core.ui.components.FoodAsyncImage
import com.example.foodapp.core.ui.components.LoadingStateView
import com.example.foodapp.core.ui.motion.FoodAppMotionConfig
import com.example.foodapp.core.ui.motion.FoodAppMotionDurations
import com.example.foodapp.core.ui.motion.LocalFoodAppMotion
import com.example.foodapp.core.ui.motion.MotionSessionKey
import com.example.foodapp.domain.model.OrderItem
import com.example.foodapp.domain.model.OrderRefundErrorKind
import com.example.foodapp.domain.model.OrderRefundState
import com.example.foodapp.domain.model.OrderRefundStatus
import com.example.foodapp.domain.model.OrderStatus
import com.example.foodapp.domain.model.OrderStatusEvent
import com.example.foodapp.domain.model.OrderTransitionRules
import com.example.foodapp.domain.model.PaymentMethod
import com.example.foodapp.domain.model.PaymentStatus
import com.example.foodapp.domain.model.UserRole
import com.example.foodapp.domain.usecase.SandboxGateway
import com.example.foodapp.feature.checkout.foodAppHorizontalShake
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Composable
fun OrderDetailRoute(
    onBackClick: () -> Unit,
    onBackToHome: () -> Unit,
    onNavigateToCart: () -> Unit = {},
    viewModel: OrderDetailViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val reorderUiState by viewModel.reorderUiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    val resources = LocalResources.current

    LaunchedEffect(viewModel, resources) {
        viewModel.reorderEvents.collect { event ->
            when (event) {
                is OrderDetailReorderEvent.NavigateToCart -> {
                    onNavigateToCart()
                }
                is OrderDetailReorderEvent.ShowMessage -> {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(
                        message = resources.getString(event.messageResId),
                        duration = SnackbarDuration.Short,
                    )
                }
            }
        }
    }

    OrderDetailScreen(
        uiState = uiState,
        reorderUiState = reorderUiState,
        snackbarHostState = snackbarHostState,
        onBackClick = onBackClick,
        onRetry = viewModel::retry,
        onBackToHome = onBackToHome,
        onConfirmTransition = viewModel::performTransition,
        onConfirmTransitionWithContext = viewModel::performTransition,
        onCallStore = { phone ->
            if (phone.isNotBlank()) {
                val dialIntent = Intent(Intent.ACTION_DIAL, "tel:$phone".toUri())
                runCatching { context.startActivity(dialIntent) }
            }
        },
        onRequestReorder = viewModel::requestReorder,
        onConfirmReorder = viewModel::confirmReorder,
        onDismissReorder = viewModel::dismissReorderDialog,
        onRequestRefund = { viewModel.requestSandboxRefund(queryOnly = false) },
        onQueryRefund = { viewModel.requestSandboxRefund(queryOnly = true) },
        onRetryRefund = viewModel::retryOrderRefund,
    )
}

@Composable
fun OrderDetailScreen(
    uiState: OrderDetailUiState,
    onBackClick: () -> Unit,
    onRetry: () -> Unit,
    onBackToHome: () -> Unit,
    onConfirmTransition: (OrderStatus, String) -> Unit = { _, _ -> },
    onCallStore: (String) -> Unit = {},
    onConfirmTransitionWithContext:
        ((
            expectedOrderId: String,
            expectedFromStatus: OrderStatus,
            targetStatus: OrderStatus,
            reason: String,
            expectedViewerUid: String,
            expectedViewerRole: UserRole,
            expectedSessionGeneration: Long,
        ) -> Unit)? =
        null,
    reorderUiState: ReorderUiState = ReorderUiState.Idle,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    onRequestReorder: (() -> Unit)? = null,
    onConfirmReorder: () -> Unit = {},
    onDismissReorder: () -> Unit = {},
    onRequestRefund: (() -> Unit)? = null,
    onQueryRefund: (() -> Unit)? = null,
    onRetryRefund: (() -> Unit)? = null,
) {
    val motionConfig = LocalFoodAppMotion.current
    Scaffold(
        containerColor = colorResource(R.color.black2),
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal),
        snackbarHost = {
            FoodAppAnimatedSnackbarHost(hostState = snackbarHostState, motionConfig = motionConfig)
        },
        topBar = {
            FoodAppScreenHeader(
                title = stringResource(R.string.order_detail_title),
                onBackClick = onBackClick,
            )
        },
    ) { innerPadding ->
        when (uiState) {
            OrderDetailUiState.Loading -> {
                LoadingStateView(
                    modifier =
                        Modifier.fillMaxSize().padding(innerPadding).testTag("order_detail_loading")
                )
            }

            OrderDetailUiState.NotFound -> {
                Column(
                    modifier =
                        Modifier.fillMaxSize()
                            .padding(innerPadding)
                            .padding(24.dp)
                            .testTag("order_detail_not_found"),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    EmptyStateView(message = stringResource(R.string.order_detail_not_found))
                    Spacer(modifier = Modifier.height(16.dp))
                    FoodAppPrimaryButton(
                        text = stringResource(R.string.order_detail_back_home),
                        onClick = onBackToHome,
                    )
                }
            }

            is OrderDetailUiState.Error -> {
                ErrorStateView(
                    message = stringResource(uiState.messageResId),
                    onRetry = onRetry,
                    modifier =
                        Modifier.fillMaxSize().padding(innerPadding).testTag("order_detail_error"),
                )
            }

            is OrderDetailUiState.Content -> {
                OrderDetailContent(
                    content = uiState,
                    snackbarHostState = snackbarHostState,
                    motionConfig = motionConfig,
                    onBackToHome = onBackToHome,
                    onConfirmTransition = onConfirmTransition,
                    onConfirmTransitionWithContext = onConfirmTransitionWithContext,
                    onCallStore = onCallStore,
                    isReorderLoading = reorderUiState is ReorderUiState.Loading,
                    onRequestReorder = onRequestReorder,
                    onRequestRefund = onRequestRefund,
                    onQueryRefund = onQueryRefund,
                    onRetryRefund = onRetryRefund,
                    modifier =
                        Modifier.fillMaxSize()
                            .padding(innerPadding)
                            .consumeWindowInsets(innerPadding)
                            .navigationBarsPadding(),
                )
            }
        }
    }

    if (reorderUiState is ReorderUiState.Preview) {
        ReorderPreviewDialog(
            state = reorderUiState,
            onConfirm = onConfirmReorder,
            onDismiss = onDismissReorder,
        )
    }
}

@Composable
private fun OrderDetailContent(
    content: OrderDetailUiState.Content,
    snackbarHostState: SnackbarHostState,
    motionConfig: FoodAppMotionConfig,
    onBackToHome: () -> Unit,
    onConfirmTransition: (OrderStatus, String) -> Unit,
    onConfirmTransitionWithContext:
        ((
            expectedOrderId: String,
            expectedFromStatus: OrderStatus,
            targetStatus: OrderStatus,
            reason: String,
            expectedViewerUid: String,
            expectedViewerRole: UserRole,
            expectedSessionGeneration: Long,
        ) -> Unit)?,
    onCallStore: (String) -> Unit,
    modifier: Modifier = Modifier,
    isReorderLoading: Boolean = false,
    onRequestReorder: (() -> Unit)? = null,
    onRequestRefund: (() -> Unit)? = null,
    onQueryRefund: (() -> Unit)? = null,
    onRetryRefund: (() -> Unit)? = null,
) {
    val order = content.order
    val resources = LocalResources.current
    val coroutineScope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val formattedCreatedAt = remember(order.createdAt) { formatVietnamDateTime(order.createdAt) }
    val formattedPaidAt = remember(order.paidAt) { order.paidAt?.let(::formatVietnamDateTime) }
    val formattedCompletedAt =
        remember(order.completedAt) { order.completedAt?.let(::formatVietnamDateTime) }
    val totalQuantity = remember(order.items) { order.items.sumOf { it.quantity } }
    val sessionKey =
        remember(content.viewerUid, content.viewerRole, content.sessionGeneration) {
            MotionSessionKey(
                ownerKey = "${content.viewerRole.name}:${content.viewerUid}",
                sessionGeneration = content.sessionGeneration,
            )
        }

    var pendingDialogOrderId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingDialogFromStatusName by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingDialogTargetName by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingDialogViewerUid by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingDialogViewerRoleName by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingDialogSessionGen by rememberSaveable { mutableStateOf<Long?>(null) }
    var dialogReason by rememberSaveable { mutableStateOf("") }
    var dialogReasonError by rememberSaveable { mutableStateOf(false) }
    var dialogReasonShakeCount by remember { mutableIntStateOf(0) }
    var activeSnackbarJob by remember { mutableStateOf<Job?>(null) }

    fun dismissTransitionDialog() {
        pendingDialogOrderId = null
        pendingDialogFromStatusName = null
        pendingDialogTargetName = null
        pendingDialogViewerUid = null
        pendingDialogViewerRoleName = null
        pendingDialogSessionGen = null
        dialogReason = ""
        dialogReasonError = false
    }

    fun showTransientSnackbar(message: String) {
        activeSnackbarJob?.cancel()
        snackbarHostState.currentSnackbarData?.dismiss()
        activeSnackbarJob =
            coroutineScope.launch {
                snackbarHostState.showSnackbar(message = message, duration = SnackbarDuration.Short)
            }
    }

    val pendingDialogTarget =
        pendingDialogTargetName?.let { name -> OrderStatus.entries.firstOrNull { it.name == name } }
    val pendingDialogFromStatus =
        pendingDialogFromStatusName?.let { name ->
            OrderStatus.entries.firstOrNull { it.name == name }
        }
    val isDialogContextValid =
        pendingDialogTarget != null &&
            pendingDialogFromStatus != null &&
            pendingDialogOrderId == order.orderId &&
            pendingDialogFromStatus == order.status &&
            pendingDialogViewerUid == content.viewerUid &&
            pendingDialogViewerRoleName == content.viewerRole.name &&
            pendingDialogSessionGen == content.sessionGeneration &&
            pendingDialogTarget in content.allowedActions

    // Automatically close confirmation dialog & clear draft reason whenever orderId, source
    // status, actor UID, role, session generation, or allowed actions change.
    LaunchedEffect(
        order.orderId,
        order.status,
        content.viewerUid,
        content.viewerRole,
        content.sessionGeneration,
        content.allowedActions,
    ) {
        if (pendingDialogTargetName != null && !isDialogContextValid) {
            val sameViewerOrder =
                pendingDialogOrderId == order.orderId &&
                    pendingDialogViewerUid == content.viewerUid &&
                    pendingDialogSessionGen == content.sessionGeneration
            dismissTransitionDialog()
            if (sameViewerOrder) {
                showTransientSnackbar(
                    resources.getString(R.string.order_tracking_dialog_invalidated_notice)
                )
            }
        }
    }

    // Surface feedback transitions smoothly in SnackbarHost without losing the accessible banner.
    LaunchedEffect(content.feedbackMessageResId, content.isFeedbackError) {
        val msgRes = content.feedbackMessageResId ?: return@LaunchedEffect
        showTransientSnackbar(resources.getString(msgRes))
    }

    val terminalReason =
        remember(order.status, order.statusHistory) {
            if (OrderTransitionRules.requiresReason(order.status)) {
                order.statusHistory.lastOrNull { it.status == order.status }?.reason.orEmpty()
            } else {
                ""
            }
        }

    LazyColumn(
        state = listState,
        modifier = modifier.testTag("order_detail_content"),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        content.feedbackMessageResId?.let { msgRes ->
            item(key = "order_feedback") {
                FoodAppBanner(
                    message = stringResource(msgRes),
                    isError = content.isFeedbackError,
                    modifier = Modifier.testTag("order_detail_feedback_banner"),
                )
            }
        }

        if (terminalReason.isNotBlank()) {
            item(key = "order_reason_banner") {
                Surface(
                    color = Color(0xFF3A1A1A),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().testTag("order_detail_reason_banner"),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text =
                                stringResource(
                                    R.string.order_detail_reason_banner_title,
                                    stringResource(orderStatusLabelRes(order.status)),
                                ),
                            color = colorResource(R.color.orange),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(text = terminalReason, color = Color.White, fontSize = 13.sp)
                    }
                }
            }
        }

        item(key = "order_header") {
            Surface(
                color = colorResource(R.color.black3),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.order_detail_order_code),
                            color = Color.White.copy(alpha = 0.72f),
                            fontSize = 12.sp,
                        )
                        OrderStatusPill(status = order.status, motionConfig = motionConfig)
                    }
                    Text(
                        text = order.orderId,
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.testTag("order_detail_order_id"),
                    )
                    DetailMetaRow(
                        label = stringResource(R.string.order_detail_created_at),
                        value = formattedCreatedAt,
                    )
                    DetailMetaRow(
                        label = stringResource(R.string.order_detail_payment_method),
                        value = stringResource(orderPaymentMethodLabelRes(order.paymentMethod)),
                    )
                    DetailMetaRow(
                        label = stringResource(R.string.order_detail_payment_status),
                        value =
                            stringResource(
                                orderPaymentStatusLabelRes(order.paymentMethod, order.paymentStatus)
                            ),
                        valueColor =
                            if (order.paymentStatus == PaymentStatus.PAID) {
                                colorResource(R.color.green)
                            } else {
                                colorResource(R.color.orange)
                            },
                    )
                    formattedPaidAt?.let { paidStr ->
                        DetailMetaRow(
                            label = stringResource(R.string.order_detail_paid_at),
                            value = paidStr,
                        )
                    }
                    formattedCompletedAt?.let { completedStr ->
                        DetailMetaRow(
                            label = stringResource(R.string.order_detail_completed_at),
                            value = completedStr,
                        )
                    }
                }
            }
        }

        val showRefundCard =
            order.paymentMethod == PaymentMethod.ZALOPAY &&
                order.paymentStatus == PaymentStatus.PAID &&
                (isNegativeTerminalOrderStatus(order.status) ||
                    content.refundState is OrderRefundState.Loaded ||
                    content.refundState is OrderRefundState.Error)
        if (showRefundCard) {
            item(key = "order_refund") {
                val canAdminActOnRefund =
                    content.viewerRole == UserRole.ADMIN &&
                        SandboxGateway.enabled &&
                        isNegativeTerminalOrderStatus(order.status) &&
                        (content.refundState is OrderRefundState.NotRequested ||
                            (content.refundState is OrderRefundState.Loaded &&
                                content.refundState.info.status != OrderRefundStatus.REFUNDED))
                OrderRefundCard(
                    refundState = content.refundState,
                    amountVnd = order.totalAmountVnd,
                    canAdminTriggerRefund = canAdminActOnRefund,
                    isBusy = content.isRefundBusy || content.isTransitioning,
                    onRequestRefund = onRequestRefund,
                    onQueryRefund = onQueryRefund,
                    onRetryRefund = onRetryRefund,
                )
            }
        }

        if (content.allowedActions.isNotEmpty()) {
            item(key = "order_actions") {
                Surface(
                    color = colorResource(R.color.black3),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().testTag("order_detail_actions_card"),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (content.viewerRole == UserRole.ADMIN) {
                            Text(
                                text = stringResource(R.string.order_detail_admin_actions_title),
                                color = Color.White,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        for (actionStatus in content.allowedActions) {
                            val isDestructive = OrderTransitionRules.requiresReason(actionStatus)
                            val labelRes =
                                when {
                                    content.viewerRole == UserRole.CUSTOMER &&
                                        actionStatus == OrderStatus.CANCELLED ->
                                        R.string.order_detail_cancel_button
                                    actionStatus == OrderStatus.CONFIRMED ->
                                        R.string.order_action_confirm
                                    actionStatus == OrderStatus.REJECTED ->
                                        R.string.order_action_reject
                                    actionStatus == OrderStatus.PREPARING ->
                                        R.string.order_action_prepare
                                    actionStatus == OrderStatus.DELIVERING ->
                                        R.string.order_action_deliver
                                    actionStatus == OrderStatus.COMPLETED ->
                                        if (
                                            order.paymentMethod ==
                                                com.example.foodapp.domain.model.PaymentMethod
                                                    .ZALOPAY
                                        )
                                            R.string.zlp_order_action_complete_cod
                                        else R.string.order_action_complete_cod
                                    actionStatus == OrderStatus.DELIVERY_FAILED ->
                                        R.string.order_action_delivery_failed
                                    else -> R.string.order_action_admin_cancel
                                }
                            FoodAppPrimaryButton(
                                text = stringResource(labelRes),
                                onClick = {
                                    pendingDialogOrderId = order.orderId
                                    pendingDialogFromStatusName = order.status.name
                                    pendingDialogTargetName = actionStatus.name
                                    pendingDialogViewerUid = content.viewerUid
                                    pendingDialogViewerRoleName = content.viewerRole.name
                                    pendingDialogSessionGen = content.sessionGeneration
                                    dialogReason = ""
                                    dialogReasonError = false
                                },
                                isLoading = content.isTransitioning,
                                enabled = !content.isTransitioning,
                                containerColor =
                                    if (isDestructive) {
                                        Color(0xFFD32F2F)
                                    } else {
                                        colorResource(R.color.green)
                                    },
                                contentColor = Color.White,
                                modifier = Modifier.testTag("order_action_${actionStatus.name}"),
                            )
                        }
                    }
                }
            }
        }

        if (content.viewerRole == UserRole.CUSTOMER && onRequestReorder != null) {
            item(key = "order_reorder") {
                FoodAppPrimaryButton(
                    text = stringResource(R.string.reorder_detail_button),
                    onClick = onRequestReorder,
                    isLoading = isReorderLoading,
                    enabled = !isReorderLoading && !content.isTransitioning,
                    containerColor = colorResource(R.color.orange),
                    contentColor = Color.Black,
                    modifier = Modifier.testTag("order_detail_reorder_button"),
                )
            }
        }

        if (content.viewerRole == UserRole.CUSTOMER && content.storePhone.isNotBlank()) {
            item(key = "order_call_store") {
                FoodAppPrimaryButton(
                    text = stringResource(R.string.order_detail_call_store, content.storePhone),
                    onClick = { onCallStore(content.storePhone) },
                    containerColor = colorResource(R.color.black3),
                    contentColor = colorResource(R.color.orange),
                    modifier = Modifier.testTag("order_detail_call_store_button"),
                )
            }
        }

        item(key = "order_timeline", contentType = "order_timeline") {
            Surface(
                color = colorResource(R.color.black3),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().testTag("order_detail_timeline"),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OrderTrackingStepperCard(
                        order = order,
                        sessionKey = sessionKey,
                        motionConfig = motionConfig,
                    )
                    HorizontalDivider(color = Color.White.copy(alpha = 0.12f))
                    Text(
                        text = stringResource(R.string.order_detail_section_timeline),
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    for (event in order.statusHistory) {
                        OrderTimelineEventRow(event = event)
                    }
                }
            }
        }

        item(key = "order_address") {
            Surface(
                color = colorResource(R.color.black3),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = stringResource(R.string.order_detail_section_address),
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text =
                            "${order.deliveryAddress.recipientName} • ${order.deliveryAddress.phone}",
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = order.deliveryAddress.addressLine,
                        color = Color.White.copy(alpha = 0.85f),
                        fontSize = 13.sp,
                    )
                    if (order.deliveryAddress.note.isNotBlank()) {
                        Text(
                            text = order.deliveryAddress.note,
                            color = Color.White.copy(alpha = 0.7f),
                            fontSize = 12.sp,
                        )
                    }
                }
            }
        }

        item(key = "order_items_header") {
            Text(
                text = stringResource(R.string.order_detail_section_items, totalQuantity),
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
            )
        }

        items(items = order.items, key = { it.lineKey }) { item ->
            OrderDetailItemCard(item = item)
        }

        if (order.note.isNotBlank()) {
            item(key = "order_note") {
                Surface(
                    color = colorResource(R.color.black3),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.order_detail_section_note),
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = order.note,
                            color = Color.White.copy(alpha = 0.88f),
                            fontSize = 13.sp,
                        )
                    }
                }
            }
        }

        item(key = "order_payment_summary") {
            Surface(
                color = colorResource(R.color.black3),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = stringResource(R.string.order_detail_section_payment),
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    DetailMetaRow(
                        label = stringResource(R.string.checkout_summary_subtotal),
                        value = VndFormatter.format(order.subtotalVnd),
                    )
                    DetailMetaRow(
                        label = stringResource(R.string.checkout_summary_shipping),
                        value =
                            if (order.shippingFeeVnd == 0L) {
                                stringResource(R.string.checkout_summary_shipping_free)
                            } else {
                                VndFormatter.format(order.shippingFeeVnd)
                            },
                        valueColor =
                            if (order.shippingFeeVnd == 0L) {
                                colorResource(R.color.green)
                            } else {
                                Color.White
                            },
                    )
                    HorizontalDivider(color = Color.White.copy(alpha = 0.14f))
                    DetailMetaRow(
                        label = stringResource(R.string.checkout_summary_total),
                        value = VndFormatter.format(order.totalAmountVnd),
                        bold = true,
                        valueColor = colorResource(R.color.green),
                    )
                }
            }
        }

        item(key = "back_home") {
            FoodAppPrimaryButton(
                text = stringResource(R.string.order_detail_back_home),
                onClick = onBackToHome,
                modifier = Modifier.testTag("order_detail_back_home_button"),
            )
        }
    }

    if (pendingDialogTarget != null && isDialogContextValid) {
        val requiresReason = OrderTransitionRules.requiresReason(pendingDialogTarget)
        val titleRes =
            when (pendingDialogTarget) {
                OrderStatus.CANCELLED -> R.string.order_dialog_cancel_title
                OrderStatus.REJECTED -> R.string.order_dialog_reject_title
                OrderStatus.DELIVERY_FAILED -> R.string.order_dialog_delivery_failed_title
                OrderStatus.COMPLETED ->
                    if (
                        order.paymentMethod ==
                            com.example.foodapp.domain.model.PaymentMethod.ZALOPAY
                    )
                        R.string.zlp_order_dialog_complete_cod_title
                    else R.string.order_dialog_complete_cod_title
                else -> R.string.order_dialog_confirm_title
            }
        val messageText =
            if (pendingDialogTarget == OrderStatus.COMPLETED) {
                stringResource(
                    if (
                        order.paymentMethod ==
                            com.example.foodapp.domain.model.PaymentMethod.ZALOPAY
                    )
                        R.string.zlp_order_dialog_complete_cod_message
                    else R.string.order_dialog_complete_cod_message,
                    VndFormatter.format(order.totalAmountVnd),
                )
            } else {
                stringResource(
                    R.string.order_dialog_confirm_message,
                    stringResource(orderStatusLabelRes(pendingDialogTarget)),
                )
            }
        AlertDialog(
            onDismissRequest = {
                if (!content.isTransitioning) {
                    dismissTransitionDialog()
                }
            },
            containerColor = colorResource(R.color.black3),
            titleContentColor = Color.White,
            textContentColor = Color.White,
            title = {
                Text(
                    text = stringResource(titleRes),
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = messageText,
                        color = Color.White.copy(alpha = 0.88f),
                        fontSize = 14.sp,
                    )
                    if (requiresReason) {
                        OutlinedTextField(
                            value = dialogReason,
                            onValueChange = {
                                if (it.length <= OrderTransitionRules.MAX_REASON_LENGTH) {
                                    dialogReason = it
                                    if (dialogReasonError && it.isNotBlank()) {
                                        dialogReasonError = false
                                    }
                                }
                            },
                            label = { Text(stringResource(R.string.order_dialog_reason_label)) },
                            placeholder = {
                                Text(stringResource(R.string.order_dialog_reason_hint))
                            },
                            isError = dialogReasonError,
                            supportingText =
                                if (dialogReasonError) {
                                    {
                                        Text(
                                            text =
                                                stringResource(
                                                    R.string.order_reason_required_error
                                                ),
                                            color = colorResource(R.color.orange),
                                        )
                                    }
                                } else {
                                    null
                                },
                            maxLines = 3,
                            colors =
                                OutlinedTextFieldDefaults.colors(
                                    focusedTextColor = Color.White,
                                    unfocusedTextColor = Color.White,
                                    focusedBorderColor = colorResource(R.color.orange),
                                    unfocusedBorderColor = Color.White.copy(alpha = 0.3f),
                                    focusedLabelColor = colorResource(R.color.orange),
                                    unfocusedLabelColor = Color.White.copy(alpha = 0.7f),
                                ),
                            modifier =
                                Modifier.fillMaxWidth()
                                    .foodAppHorizontalShake(
                                        triggerCount = dialogReasonShakeCount,
                                        motionConfig = motionConfig,
                                    )
                                    .testTag("order_reason_input"),
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val capturedOrderId = pendingDialogOrderId
                        val capturedFrom = pendingDialogFromStatus
                        val capturedTarget = pendingDialogTarget
                        val capturedUid = pendingDialogViewerUid
                        val capturedRoleName = pendingDialogViewerRoleName
                        val capturedGen = pendingDialogSessionGen
                        val stillValid =
                            capturedOrderId == order.orderId &&
                                capturedFrom == order.status &&
                                capturedUid == content.viewerUid &&
                                capturedRoleName == content.viewerRole.name &&
                                capturedGen == content.sessionGeneration &&
                                capturedTarget in content.allowedActions
                        if (!stillValid || capturedFrom == null || capturedGen == null) {
                            dismissTransitionDialog()
                            return@Button
                        }
                        val trimmed = OrderTransitionRules.normalizeReason(dialogReason)
                        if (requiresReason && trimmed.isEmpty()) {
                            dialogReasonError = true
                            dialogReasonShakeCount++
                            return@Button
                        }
                        dismissTransitionDialog()
                        if (onConfirmTransitionWithContext != null) {
                            onConfirmTransitionWithContext(
                                capturedOrderId,
                                capturedFrom,
                                capturedTarget,
                                trimmed,
                                capturedUid,
                                content.viewerRole,
                                capturedGen,
                            )
                        } else {
                            onConfirmTransition(capturedTarget, trimmed)
                        }
                    },
                    enabled = !content.isTransitioning,
                    colors =
                        ButtonDefaults.buttonColors(
                            containerColor =
                                if (requiresReason) Color(0xFFD32F2F)
                                else colorResource(R.color.green),
                            contentColor = Color.White,
                        ),
                    modifier = Modifier.testTag("order_dialog_confirm_button"),
                ) {
                    Text(
                        text = stringResource(R.string.order_dialog_confirm_button),
                        fontWeight = FontWeight.Bold,
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { dismissTransitionDialog() },
                    enabled = !content.isTransitioning,
                    modifier = Modifier.testTag("order_dialog_dismiss_button"),
                ) {
                    Text(text = stringResource(R.string.cart_dialog_cancel), color = Color.White)
                }
            },
        )
    }
}

@Composable
private fun OrderStatusPill(
    status: OrderStatus,
    motionConfig: FoodAppMotionConfig = LocalFoodAppMotion.current,
) {
    AnimatedContent(
        targetState = status,
        transitionSpec = {
            if (!motionConfig.isMotionEnabled) {
                EnterTransition.None togetherWith ExitTransition.None
            } else {
                fadeIn(
                    motionConfig.tweenSpec(durationMillis = FoodAppMotionDurations.SELECTION_MIN_MS)
                ) togetherWith
                    fadeOut(
                        motionConfig.tweenSpec(
                            durationMillis = FoodAppMotionDurations.PRESS_FEEDBACK_MS
                        )
                    )
            }
        },
        label = "order_detail_status_pill",
    ) { currentStatus ->
        val bgColor =
            when (currentStatus) {
                OrderStatus.PENDING -> colorResource(R.color.orange)
                OrderStatus.CONFIRMED,
                OrderStatus.PREPARING,
                OrderStatus.DELIVERING,
                OrderStatus.COMPLETED -> colorResource(R.color.green)
                OrderStatus.CANCELLED,
                OrderStatus.REJECTED,
                OrderStatus.DELIVERY_FAILED -> Color(0xFFE57373)
            }
        Text(
            text = stringResource(orderStatusLabelRes(currentStatus)),
            color = Color.Black,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            modifier =
                Modifier.background(bgColor, RoundedCornerShape(50.dp))
                    .padding(horizontal = 10.dp, vertical = 4.dp)
                    .testTag("order_detail_status_badge"),
        )
    }
}

@Composable
private fun OrderTimelineEventRow(event: OrderStatusEvent) {
    val formattedTime = remember(event.timestamp) { formatVietnamDateTime(event.timestamp) }
    val actorLabel =
        stringResource(
            if (event.actorRole == UserRole.ADMIN) {
                R.string.order_detail_actor_admin
            } else {
                R.string.order_detail_actor_customer
            }
        )
    Row(
        modifier = Modifier.fillMaxWidth().testTag("order_event_${event.eventId}"),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier =
                Modifier.padding(top = 5.dp)
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(colorResource(R.color.green))
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = stringResource(orderStatusLabelRes(event.status)),
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "$formattedTime • $actorLabel",
                color = Color.White.copy(alpha = 0.72f),
                fontSize = 12.sp,
            )
            if (event.reason.isNotBlank()) {
                Text(text = event.reason, color = colorResource(R.color.orange), fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun OrderDetailItemCard(item: OrderItem) {
    Surface(
        color = colorResource(R.color.black3),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth().testTag("order_detail_item_${item.lineKey}"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            FoodAsyncImage(
                imagePath = item.imagePath,
                contentDescription = item.foodName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(60.dp).clip(RoundedCornerShape(10.dp)),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = item.foodName,
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${VndFormatter.format(item.unitPriceVnd)} × ${item.quantity}",
                    color = Color.White.copy(alpha = 0.85f),
                    fontSize = 13.sp,
                )
                if (item.note.isNotBlank()) {
                    Text(
                        text = stringResource(R.string.order_detail_item_note, item.note),
                        color = Color.White.copy(alpha = 0.72f),
                        fontSize = 12.sp,
                    )
                }
            }
            Text(
                text = VndFormatter.format(item.lineTotalVnd),
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun DetailMetaRow(
    label: String,
    value: String,
    bold: Boolean = false,
    valueColor: Color = Color.White,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = if (bold) Color.White else Color.White.copy(alpha = 0.78f),
            fontSize = if (bold) 15.sp else 13.sp,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
            modifier = Modifier.weight(1f).padding(end = 8.dp),
        )
        Text(
            text = value,
            color = valueColor,
            fontSize = if (bold) 16.sp else 13.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

@Composable
private fun OrderRefundCard(
    refundState: OrderRefundState,
    amountVnd: Long,
    canAdminTriggerRefund: Boolean,
    isBusy: Boolean,
    onRequestRefund: (() -> Unit)?,
    onQueryRefund: (() -> Unit)?,
    onRetryRefund: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = colorResource(R.color.black3),
        shape = RoundedCornerShape(14.dp),
        modifier = modifier.fillMaxWidth().testTag("order_detail_refund_card"),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.zlp_refund_section_title),
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
            )
            when (refundState) {
                OrderRefundState.Loading -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.testTag("order_detail_refund_loading"),
                    ) {
                        androidx.compose.material3.CircularProgressIndicator(
                            color = colorResource(R.color.orange),
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = stringResource(R.string.zlp_refund_loading),
                            color = Color.White.copy(alpha = 0.85f),
                            fontSize = 13.sp,
                        )
                    }
                }

                is OrderRefundState.Error -> {
                    val errorRes =
                        when (refundState.kind) {
                            OrderRefundErrorKind.PERMISSION_DENIED ->
                                R.string.zlp_refund_error_permission
                            OrderRefundErrorKind.NETWORK_OR_OFFLINE ->
                                R.string.zlp_refund_error_network
                            OrderRefundErrorKind.MALFORMED_DATA ->
                                R.string.zlp_refund_error_malformed
                            OrderRefundErrorKind.UNKNOWN -> R.string.zlp_refund_error_generic
                        }
                    Text(
                        text = stringResource(errorRes),
                        color = Color(0xFFE57373),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.testTag("order_detail_refund_error"),
                    )
                    if (onRetryRefund != null) {
                        FoodAppPrimaryButton(
                            text = stringResource(R.string.zlp_refund_retry_load),
                            onClick = onRetryRefund,
                            enabled = !isBusy,
                            containerColor = colorResource(R.color.black2),
                            contentColor = colorResource(R.color.orange),
                            modifier = Modifier.testTag("order_refund_retry_button"),
                        )
                    }
                }

                OrderRefundState.NotRequested -> {
                    Text(
                        text = stringResource(R.string.zlp_refund_status_required),
                        color = colorResource(R.color.orange),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.testTag("order_detail_refund_status"),
                    )
                    DetailMetaRow(
                        label = stringResource(R.string.checkout_summary_total),
                        value = VndFormatter.format(amountVnd),
                        valueColor = colorResource(R.color.orange),
                    )
                    if (canAdminTriggerRefund && onRequestRefund != null) {
                        FoodAppPrimaryButton(
                            text = stringResource(R.string.zlp_refund_action_request),
                            onClick = onRequestRefund,
                            isLoading = isBusy,
                            enabled = !isBusy,
                            containerColor = colorResource(R.color.orange),
                            contentColor = Color.Black,
                            modifier = Modifier.testTag("order_refund_request_button"),
                        )
                    }
                }

                is OrderRefundState.Loaded -> {
                    val refundInfo = refundState.info
                    val statusTextRes =
                        when (refundInfo.status) {
                            OrderRefundStatus.REQUESTING -> R.string.zlp_refund_status_requesting
                            OrderRefundStatus.VERIFICATION_REQUIRED ->
                                R.string.zlp_refund_status_verification_required
                            OrderRefundStatus.REFUNDED -> R.string.zlp_refund_status_refunded
                            OrderRefundStatus.PROCESSING -> R.string.zlp_refund_status_processing
                            OrderRefundStatus.FAILED -> R.string.zlp_refund_status_failed
                        }
                    val statusColor =
                        when (refundInfo.status) {
                            OrderRefundStatus.REFUNDED -> colorResource(R.color.green)
                            OrderRefundStatus.REQUESTING,
                            OrderRefundStatus.PROCESSING -> colorResource(R.color.orange)
                            OrderRefundStatus.VERIFICATION_REQUIRED,
                            OrderRefundStatus.FAILED -> Color(0xFFE57373)
                        }
                    Text(
                        text = stringResource(statusTextRes),
                        color = statusColor,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.testTag("order_detail_refund_status"),
                    )
                    DetailMetaRow(
                        label = stringResource(R.string.checkout_summary_total),
                        value =
                            VndFormatter.format(
                                refundInfo.amountVnd.takeIf { it > 0L } ?: amountVnd
                            ),
                        valueColor = statusColor,
                    )
                    val code =
                        refundInfo.refundId.takeIf { it.isNotBlank() }
                            ?: refundInfo.mRefundId.takeIf { it.isNotBlank() }
                    if (code != null) {
                        DetailMetaRow(
                            label = stringResource(R.string.zlp_refund_code_label),
                            value = code,
                        )
                    }
                    if (refundInfo.message.isNotBlank()) {
                        Text(
                            text = refundInfo.message,
                            color = Color.White.copy(alpha = 0.78f),
                            fontSize = 12.sp,
                        )
                    }
                    if (canAdminTriggerRefund) {
                        when (refundInfo.status) {
                            OrderRefundStatus.REQUESTING -> {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier =
                                        Modifier.testTag("order_detail_refund_requesting_progress"),
                                ) {
                                    androidx.compose.material3.CircularProgressIndicator(
                                        color = colorResource(R.color.orange),
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Text(
                                        text =
                                            stringResource(
                                                R.string.zlp_refund_requesting_wait_hint
                                            ),
                                        color = Color.White.copy(alpha = 0.85f),
                                        fontSize = 12.sp,
                                    )
                                }
                            }
                            OrderRefundStatus.VERIFICATION_REQUIRED,
                            OrderRefundStatus.PROCESSING -> {
                                if (onQueryRefund != null) {
                                    FoodAppPrimaryButton(
                                        text = stringResource(R.string.zlp_refund_action_query),
                                        onClick = onQueryRefund,
                                        isLoading = isBusy,
                                        enabled = !isBusy,
                                        containerColor = colorResource(R.color.green),
                                        contentColor = Color.White,
                                        modifier = Modifier.testTag("order_refund_query_button"),
                                    )
                                }
                            }
                            OrderRefundStatus.FAILED -> {
                                if (onRequestRefund != null) {
                                    FoodAppPrimaryButton(
                                        text = stringResource(R.string.zlp_refund_action_retry),
                                        onClick = onRequestRefund,
                                        isLoading = isBusy,
                                        enabled = !isBusy,
                                        containerColor = colorResource(R.color.orange),
                                        contentColor = Color.Black,
                                        modifier = Modifier.testTag("order_refund_request_button"),
                                    )
                                }
                                if (onQueryRefund != null) {
                                    FoodAppPrimaryButton(
                                        text = stringResource(R.string.zlp_refund_action_query),
                                        onClick = onQueryRefund,
                                        isLoading = isBusy,
                                        enabled = !isBusy,
                                        containerColor = colorResource(R.color.black2),
                                        contentColor = Color.White,
                                        modifier = Modifier.testTag("order_refund_query_button"),
                                    )
                                }
                            }
                            OrderRefundStatus.REFUNDED -> Unit
                        }
                    }
                }
            }
        }
    }
}

internal fun formatVietnamDateTime(epochMillis: Long): String {
    val formatter = SimpleDateFormat("HH:mm dd/MM/yyyy", Locale.forLanguageTag("vi-VN"))
    formatter.timeZone = TimeZone.getTimeZone("Asia/Ho_Chi_Minh")
    return formatter.format(Date(epochMillis))
}
