package com.example.foodapp.feature.order

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.foodapp.R
import com.example.foodapp.core.ui.VndFormatter
import com.example.foodapp.core.ui.components.EmptyStateView
import com.example.foodapp.core.ui.components.ErrorStateView
import com.example.foodapp.core.ui.components.FoodAppPrimaryButton
import com.example.foodapp.core.ui.components.FoodAppScreenHeader
import com.example.foodapp.core.ui.components.LoadingStateView
import com.example.foodapp.core.ui.components.foodAppPressScale
import com.example.foodapp.core.ui.motion.FoodAppMotionConfig
import com.example.foodapp.core.ui.motion.FoodAppMotionDurations
import com.example.foodapp.core.ui.motion.FoodAppMotionEasings
import com.example.foodapp.core.ui.motion.LocalFoodAppMotion
import com.example.foodapp.core.ui.motion.MotionPolicy
import com.example.foodapp.core.ui.motion.MotionSessionKey
import com.example.foodapp.core.ui.motion.OneShotMotionDecision
import com.example.foodapp.core.ui.motion.OneShotMotionHandle
import com.example.foodapp.core.ui.motion.rememberOneShotMotionState
import com.example.foodapp.domain.model.Order
import com.example.foodapp.domain.model.OrderStatus
import com.example.foodapp.domain.model.PaymentStatus
import com.example.foodapp.domain.model.UserRole
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

val OrderSuccessCelebrationPhaseSemanticKey =
    SemanticsPropertyKey<String>("OrderSuccessCelebrationPhase")

var SemanticsPropertyReceiver.orderSuccessCelebrationPhase by
    OrderSuccessCelebrationPhaseSemanticKey

enum class OrderSuccessPaymentNoticeKind {
    ACTIVE_PAID,
    ACTIVE_COD_UNPAID,
    CANCELLED_UNPAID,
    REJECTED_UNPAID,
    DELIVERY_FAILED_UNPAID,
    NEGATIVE_TERMINAL_PAID,
}

internal fun resolveOrderSuccessPaymentNoticeKind(order: Order): OrderSuccessPaymentNoticeKind =
    if (isNegativeTerminalOrderStatus(order.status)) {
        if (order.paymentStatus == PaymentStatus.PAID) {
            OrderSuccessPaymentNoticeKind.NEGATIVE_TERMINAL_PAID
        } else {
            when (order.status) {
                OrderStatus.CANCELLED -> OrderSuccessPaymentNoticeKind.CANCELLED_UNPAID
                OrderStatus.REJECTED -> OrderSuccessPaymentNoticeKind.REJECTED_UNPAID
                else -> OrderSuccessPaymentNoticeKind.DELIVERY_FAILED_UNPAID
            }
        }
    } else if (order.paymentStatus == PaymentStatus.PAID) {
        OrderSuccessPaymentNoticeKind.ACTIVE_PAID
    } else {
        OrderSuccessPaymentNoticeKind.ACTIVE_COD_UNPAID
    }

internal fun isNegativeTerminalOrderStatus(status: OrderStatus): Boolean =
    status == OrderStatus.CANCELLED ||
        status == OrderStatus.REJECTED ||
        status == OrderStatus.DELIVERY_FAILED

/**
 * Pure gate ensuring the Order Success celebration runs ONLY when:
 * 1. The order was genuinely confirmed on the server (`orderId.isNotBlank() && createdAt > 0L`),
 * 2. The authenticated viewer is the owning Customer (`viewerRole == CUSTOMER && userId == uid`),
 * 3. The order has not already transitioned to a negative terminal state (`CANCELLED`, `REJECTED`,
 *    `DELIVERY_FAILED`).
 */
internal fun shouldPlayOrderSuccessCelebration(
    order: Order,
    viewerUid: String,
    viewerRole: UserRole,
): Boolean =
    viewerRole == UserRole.CUSTOMER &&
        viewerUid.isNotBlank() &&
        order.orderId.isNotBlank() &&
        order.createdAt > 0L &&
        order.userId == viewerUid &&
        !isNegativeTerminalOrderStatus(order.status)

/**
 * Route for Order Success reusing [OrderDetailViewModel] so it shares the exact single Firebase
 * listener (`observeOrder(orderId)`) and strict session isolation without creating duplicate
 * listeners.
 */
@Composable
fun OrderSuccessRoute(
    onTrackOrder: (String) -> Unit,
    onContinueShopping: () -> Unit,
    viewModel: OrderDetailViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    OrderSuccessScreen(
        uiState = uiState,
        onRetry = viewModel::retry,
        onTrackOrder = onTrackOrder,
        onContinueShopping = onContinueShopping,
    )
}

@Composable
fun OrderSuccessScreen(
    uiState: OrderDetailUiState,
    onRetry: () -> Unit,
    onTrackOrder: (String) -> Unit,
    onContinueShopping: () -> Unit,
    motionConfig: FoodAppMotionConfig = LocalFoodAppMotion.current,
) {
    // Hoist one-shot celebration state OUTSIDE the `when (uiState)` Content branch so transient
    // Loading/Error/retry/reconnect emissions NEVER dispose `rememberSaveable` or replay confetti
    // for an already-celebrated `(owner, orderId)`.
    val currentContent = uiState as? OrderDetailUiState.Content
    val currentOwnerKey =
        currentContent?.viewerUid?.trim()?.takeIf { it.isNotEmpty() }?.let { "user:$it" }
    var lastConfirmedOwnerKey by rememberSaveable { mutableStateOf<String?>(null) }
    val effectiveOwnerKey = currentOwnerKey ?: lastConfirmedOwnerKey
    SideEffect {
        if (currentOwnerKey != null && currentOwnerKey != lastConfirmedOwnerKey) {
            lastConfirmedOwnerKey = currentOwnerKey
        }
    }
    val canCelebrateCurrent =
        currentContent != null &&
            shouldPlayOrderSuccessCelebration(
                order = currentContent.order,
                viewerUid = currentContent.viewerUid,
                viewerRole = currentContent.viewerRole,
            )
    val oneShot =
        rememberOneShotMotionState(
            eventKey =
                if (canCelebrateCurrent) "order_success:${currentContent.order.orderId}" else null,
            motionConfig = motionConfig,
            sessionKey =
                effectiveOwnerKey?.let { MotionSessionKey(ownerKey = it, sessionGeneration = 0L) },
        )

    Scaffold(
        containerColor = colorResource(R.color.black2),
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal),
        topBar = {
            FoodAppScreenHeader(
                title = stringResource(R.string.order_success_screen_title),
                onBackClick = onContinueShopping,
            )
        },
    ) { innerPadding ->
        when (uiState) {
            OrderDetailUiState.Loading -> {
                LoadingStateView(
                    modifier =
                        Modifier.fillMaxSize()
                            .padding(innerPadding)
                            .testTag("order_success_loading")
                )
            }

            OrderDetailUiState.NotFound -> {
                Column(
                    modifier =
                        Modifier.fillMaxSize()
                            .padding(innerPadding)
                            .padding(24.dp)
                            .testTag("order_success_not_found"),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    EmptyStateView(message = stringResource(R.string.order_detail_not_found))
                    Spacer(modifier = Modifier.height(16.dp))
                    FoodAppPrimaryButton(
                        text = stringResource(R.string.order_success_action_continue),
                        onClick = onContinueShopping,
                    )
                }
            }

            is OrderDetailUiState.Error -> {
                ErrorStateView(
                    message = stringResource(uiState.messageResId),
                    onRetry = onRetry,
                    modifier =
                        Modifier.fillMaxSize().padding(innerPadding).testTag("order_success_error"),
                )
            }

            is OrderDetailUiState.Content -> {
                OrderSuccessContent(
                    content = uiState,
                    oneShot = oneShot,
                    motionConfig = motionConfig,
                    onTrackOrder = { onTrackOrder(uiState.order.orderId) },
                    onContinueShopping = onContinueShopping,
                    modifier =
                        Modifier.fillMaxSize()
                            .padding(innerPadding)
                            .navigationBarsPadding()
                            .testTag("order_success_content"),
                )
            }
        }
    }
}

@Composable
private fun OrderSuccessContent(
    content: OrderDetailUiState.Content,
    oneShot: OneShotMotionHandle,
    motionConfig: FoodAppMotionConfig,
    onTrackOrder: () -> Unit,
    onContinueShopping: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val order = content.order
    val canCelebrate =
        shouldPlayOrderSuccessCelebration(
            order = order,
            viewerUid = content.viewerUid,
            viewerRole = content.viewerRole,
        )
    val shouldAnimateNow = canCelebrate && oneShot.decision == OneShotMotionDecision.PLAY_ONCE
    val shouldShowConfetti = shouldAnimateNow && motionConfig.policy == MotionPolicy.FULL

    val checkProgress = remember(order.orderId, canCelebrate) { Animatable(1f) }
    val cardEnterProgress = remember(order.orderId, canCelebrate) { Animatable(1f) }
    val confettiProgress = remember(order.orderId, canCelebrate) { Animatable(1f) }
    var confettiActive by remember(order.orderId, canCelebrate) { mutableStateOf(false) }
    var celebrationPhase by
        remember(order.orderId, canCelebrate) {
            mutableStateOf(
                when {
                    !canCelebrate -> "non_active"
                    shouldAnimateNow -> "playing"
                    else -> "settled"
                }
            )
        }

    LaunchedEffect(order.orderId, shouldAnimateNow, shouldShowConfetti) {
        if (!canCelebrate) {
            celebrationPhase = "non_active"
            confettiActive = false
            checkProgress.snapTo(1f)
            cardEnterProgress.snapTo(1f)
            confettiProgress.snapTo(1f)
            return@LaunchedEffect
        }
        if (shouldAnimateNow) {
            celebrationPhase = "playing"
            confettiActive = shouldShowConfetti
            checkProgress.snapTo(0f)
            cardEnterProgress.snapTo(0f)
            confettiProgress.snapTo(0f)
            try {
                // Animate card settle & checkmark concurrently; never block user clicks.
                cardEnterProgress.snapTo(0.86f)
                checkProgress.animateTo(
                    targetValue = 1f,
                    animationSpec =
                        motionConfig.tweenSpec(
                            durationMillis = FoodAppMotionDurations.SUCCESS_FEEDBACK_MS,
                            easing = FoodAppMotionEasings.EmphasizedDecelerate,
                        ),
                )
                cardEnterProgress.animateTo(
                    targetValue = 1f,
                    animationSpec =
                        motionConfig.tweenSpec(
                            durationMillis = FoodAppMotionDurations.CONTENT_TRANSITION_MS,
                            easing = FoodAppMotionEasings.EmphasizedDecelerate,
                        ),
                )
                if (shouldShowConfetti) {
                    confettiProgress.animateTo(
                        targetValue = 1f,
                        animationSpec =
                            motionConfig.tweenSpec(
                                durationMillis = FoodAppMotionDurations.SUCCESS_FEEDBACK_MIN_MS,
                                easing = FoodAppMotionEasings.Linear,
                            ),
                    )
                }
            } finally {
                checkProgress.snapTo(1f)
                cardEnterProgress.snapTo(1f)
                confettiProgress.snapTo(1f)
                confettiActive = false
                celebrationPhase = "completed"
                oneShot.markCompleted()
            }
        } else {
            confettiActive = false
            checkProgress.snapTo(1f)
            cardEnterProgress.snapTo(1f)
            confettiProgress.snapTo(1f)
            celebrationPhase = "settled"
        }
    }

    val greenColor = colorResource(R.color.green)
    val orangeColor = colorResource(R.color.orange)
    val surfaceColor = colorResource(R.color.black3)
    val negativeColor = Color(0xFFE57373)

    val paymentMethodLabel = stringResource(orderPaymentMethodLabelRes(order.paymentMethod))
    val paymentStatusRes = orderPaymentStatusLabelRes(order.paymentMethod, order.paymentStatus)
    val paymentStatusColor =
        if (order.paymentStatus == PaymentStatus.PAID) greenColor else orangeColor
    val noticeKind = resolveOrderSuccessPaymentNoticeKind(order)
    val noticeAccentColor =
        when (noticeKind) {
            OrderSuccessPaymentNoticeKind.ACTIVE_PAID -> greenColor
            OrderSuccessPaymentNoticeKind.ACTIVE_COD_UNPAID -> orangeColor
            OrderSuccessPaymentNoticeKind.CANCELLED_UNPAID,
            OrderSuccessPaymentNoticeKind.REJECTED_UNPAID,
            OrderSuccessPaymentNoticeKind.DELIVERY_FAILED_UNPAID,
            OrderSuccessPaymentNoticeKind.NEGATIVE_TERMINAL_PAID -> negativeColor
        }
    val (statusBg, statusFg) = orderStatusBadgeColors(order.status)
    val formattedTotal =
        remember(order.totalAmountVnd) { VndFormatter.format(order.totalAmountVnd) }
    val continueInteraction = remember { MutableInteractionSource() }

    Box(modifier = modifier) {
        if (confettiActive) {
            OrderSuccessConfettiOverlay(
                progressProvider = { confettiProgress.value },
                greenColor = greenColor,
                orangeColor = orangeColor,
                modifier = Modifier.fillMaxSize().testTag("order_success_confetti"),
            )
        }

        Column(
            modifier =
                Modifier.fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Spacer(modifier = Modifier.height(4.dp))

            if (canCelebrate) {
                Surface(
                    color = greenColor.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(50.dp),
                    border = BorderStroke(1.dp, greenColor.copy(alpha = 0.55f)),
                ) {
                    Text(
                        text = stringResource(R.string.order_success_brand_badge),
                        color = greenColor,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                    )
                }

                OrderSuccessCheckmark(
                    progressProvider = { checkProgress.value },
                    circleColor = greenColor,
                    accentColor = orangeColor,
                    phaseStateDescription = celebrationPhase,
                    modifier = Modifier.size(104.dp).testTag("order_success_checkmark"),
                )
            } else {
                Surface(
                    color = negativeColor.copy(alpha = 0.18f),
                    shape = RoundedCornerShape(50.dp),
                    border = BorderStroke(1.dp, negativeColor),
                ) {
                    Text(
                        text = stringResource(orderStatusLabelRes(order.status)),
                        color = negativeColor,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier =
                    Modifier.graphicsLayer {
                        val p = cardEnterProgress.value.coerceIn(0f, 1f)
                        alpha = (0.35f + 0.65f * p).coerceIn(0f, 1f)
                        val s = 0.96f + 0.04f * p
                        scaleX = s
                        scaleY = s
                    },
            ) {
                Text(
                    text =
                        stringResource(
                            if (canCelebrate) {
                                R.string.order_success_title
                            } else {
                                R.string.order_success_non_active_title
                            }
                        ),
                    color = Color.White,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.ExtraBold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.testTag("order_success_title"),
                )
                Text(
                    text =
                        stringResource(
                            if (canCelebrate) {
                                R.string.order_success_subtitle
                            } else {
                                R.string.order_success_non_active_subtitle
                            }
                        ),
                    color = Color.White.copy(alpha = 0.78f),
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                )
            }

            Surface(
                color = surfaceColor,
                shape = RoundedCornerShape(16.dp),
                border =
                    BorderStroke(
                        1.dp,
                        if (canCelebrate) greenColor.copy(alpha = 0.35f) else negativeColor,
                    ),
                modifier = Modifier.fillMaxWidth().testTag("order_success_summary_card"),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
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
                        Text(
                            text = stringResource(orderStatusLabelRes(order.status)),
                            color = statusFg,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier =
                                Modifier.background(statusBg, RoundedCornerShape(50.dp))
                                    .padding(horizontal = 10.dp, vertical = 4.dp)
                                    .testTag("order_success_status_badge"),
                        )
                    }
                    Text(
                        text = order.orderId,
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.testTag("order_success_order_id"),
                    )
                    HorizontalDivider(color = Color.White.copy(alpha = 0.12f))
                    OrderSuccessMetaRow(
                        label = stringResource(R.string.checkout_summary_total),
                        value = formattedTotal,
                        valueColor = greenColor,
                        bold = true,
                        valueTestTag = "order_success_total",
                    )
                    OrderSuccessMetaRow(
                        label = stringResource(R.string.order_detail_payment_method),
                        value = paymentMethodLabel,
                        valueTestTag = "order_success_payment_method",
                    )
                    OrderSuccessMetaRow(
                        label = stringResource(R.string.order_detail_payment_status),
                        value = stringResource(paymentStatusRes),
                        valueColor = paymentStatusColor,
                        bold = true,
                        valueTestTag = "order_success_payment_status",
                    )

                    Surface(
                        color = noticeAccentColor.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, noticeAccentColor.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth().testTag("order_success_payment_notice"),
                    ) {
                        Text(
                            text =
                                when (noticeKind) {
                                    OrderSuccessPaymentNoticeKind.ACTIVE_PAID ->
                                        stringResource(R.string.order_success_paid_notice)
                                    OrderSuccessPaymentNoticeKind.ACTIVE_COD_UNPAID ->
                                        stringResource(
                                            R.string.order_success_cod_unpaid_notice,
                                            formattedTotal,
                                        )
                                    OrderSuccessPaymentNoticeKind.CANCELLED_UNPAID ->
                                        stringResource(
                                            R.string.order_success_cancelled_unpaid_notice
                                        )
                                    OrderSuccessPaymentNoticeKind.REJECTED_UNPAID ->
                                        stringResource(
                                            R.string.order_success_rejected_unpaid_notice
                                        )
                                    OrderSuccessPaymentNoticeKind.DELIVERY_FAILED_UNPAID ->
                                        stringResource(
                                            R.string.order_success_delivery_failed_unpaid_notice
                                        )
                                    OrderSuccessPaymentNoticeKind.NEGATIVE_TERMINAL_PAID ->
                                        stringResource(R.string.order_success_negative_paid_notice)
                                },
                            color = Color.White.copy(alpha = 0.92f),
                            fontSize = 12.sp,
                            modifier = Modifier.padding(10.dp),
                        )
                    }
                }
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                FoodAppPrimaryButton(
                    text = stringResource(R.string.order_success_action_track),
                    onClick = onTrackOrder,
                    modifier = Modifier.testTag("order_success_track_order_button"),
                )
                OutlinedButton(
                    onClick = onContinueShopping,
                    interactionSource = continueInteraction,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, orangeColor),
                    modifier =
                        Modifier.fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .foodAppPressScale(
                                interactionSource = continueInteraction,
                                motionConfig = motionConfig,
                            )
                            .testTag("order_success_continue_shopping_button"),
                ) {
                    Text(
                        text = stringResource(R.string.order_success_action_continue),
                        color = orangeColor,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

@Composable
private fun OrderSuccessMetaRow(
    label: String,
    value: String,
    valueColor: Color = Color.White,
    bold: Boolean = false,
    valueTestTag: String? = null,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val valueModifier = if (valueTestTag != null) Modifier.testTag(valueTestTag) else Modifier
        if (maxWidth < 240.dp) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(text = label, color = Color.White.copy(alpha = 0.76f), fontSize = 13.sp)
                Text(
                    text = value,
                    color = valueColor,
                    fontSize = if (bold) 15.sp else 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = valueModifier,
                )
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Text(
                    text = label,
                    color = Color.White.copy(alpha = 0.76f),
                    fontSize = 13.sp,
                    modifier = Modifier.weight(0.44f),
                )
                Text(
                    text = value,
                    color = valueColor,
                    fontSize = if (bold) 15.sp else 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.End,
                    modifier = valueModifier.weight(0.56f),
                )
            }
        }
    }
}

/**
 * Draw-phase Canvas/Path animated checkmark with zero per-frame allocations (`drawWithCache` +
 * cached `PathMeasure` + `Path.rewind()`).
 */
@Composable
internal fun OrderSuccessCheckmark(
    progressProvider: () -> Float,
    circleColor: Color,
    accentColor: Color,
    phaseStateDescription: String,
    modifier: Modifier = Modifier,
) {
    val cd = stringResource(R.string.order_success_checkmark_cd)
    val accessibleState =
        if (phaseStateDescription == "playing") {
            stringResource(R.string.order_success_checkmark_state_playing)
        } else {
            stringResource(R.string.order_success_checkmark_state_settled)
        }
    Box(
        modifier =
            modifier
                .semantics {
                    contentDescription = cd
                    stateDescription = accessibleState
                    orderSuccessCelebrationPhase = phaseStateDescription
                }
                .drawWithCache {
                    val strokePx = (size.minDimension * 0.085f).coerceAtLeast(4f)
                    val ringStroke = Stroke(width = strokePx, cap = StrokeCap.Round)
                    val checkStroke =
                        Stroke(
                            width = strokePx * 1.05f,
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round,
                        )
                    val checkPath =
                        Path().apply {
                            moveTo(size.width * 0.29f, size.height * 0.52f)
                            lineTo(size.width * 0.44f, size.height * 0.67f)
                            lineTo(size.width * 0.72f, size.height * 0.36f)
                        }
                    val pathMeasure = PathMeasure().apply { setPath(checkPath, false) }
                    val checkLength = pathMeasure.length
                    val animatedCheckPath = Path()
                    val center = Offset(size.width / 2f, size.height / 2f)
                    val radius = (size.minDimension - strokePx * 2f) / 2f

                    onDrawBehind {
                        val p = progressProvider().coerceIn(0f, 1f)
                        val circleP = (p / 0.42f).coerceIn(0f, 1f)
                        val checkP = ((p - 0.32f) / 0.54f).coerceIn(0f, 1f)
                        val settleScale =
                            when {
                                p < 0.80f -> 0.86f + 0.18f * circleP
                                else -> {
                                    val t = ((p - 0.80f) / 0.20f).coerceIn(0f, 1f)
                                    1.04f - 0.04f * t
                                }
                            }
                        val scaledRadius = radius * settleScale

                        // Subtle outer glow halo
                        drawCircle(
                            color = circleColor.copy(alpha = 0.16f * circleP),
                            radius = scaledRadius * 1.12f,
                            center = center,
                        )
                        // Filled badge interior
                        drawCircle(
                            color = circleColor.copy(alpha = 0.22f * circleP),
                            radius = scaledRadius,
                            center = center,
                        )
                        // Animated ring arc
                        drawArc(
                            color = circleColor,
                            startAngle = -90f,
                            sweepAngle = 360f * circleP,
                            useCenter = false,
                            topLeft = Offset(center.x - scaledRadius, center.y - scaledRadius),
                            size = Size(scaledRadius * 2f, scaledRadius * 2f),
                            style = ringStroke,
                        )
                        // Warm brand highlight dot at top-right once ring finishes
                        if (circleP >= 0.95f) {
                            drawCircle(
                                color = accentColor.copy(alpha = checkP),
                                radius = strokePx * 0.48f,
                                center =
                                    Offset(
                                        x = center.x + scaledRadius * 0.76f,
                                        y = center.y - scaledRadius * 0.68f,
                                    ),
                            )
                        }
                        // Animated checkmark path segment (zero allocations via Path.rewind)
                        if (checkP > 0.005f && checkLength > 0f) {
                            animatedCheckPath.rewind()
                            pathMeasure.getSegment(
                                startDistance = 0f,
                                stopDistance = checkLength * checkP,
                                destination = animatedCheckPath,
                                startWithMoveTo = true,
                            )
                            drawPath(
                                path = animatedCheckPath,
                                color = Color.White,
                                style = checkStroke,
                            )
                        }
                    }
                }
    )
}

private const val CONFETTI_COUNT = 24

/**
 * Lightweight, finite, zero-allocation-per-frame confetti burst using primitive arrays inside
 * `Modifier.drawWithCache`. Plays ONCE for `FULL` motion only, then unmounts cleanly.
 */
@Composable
private fun OrderSuccessConfettiOverlay(
    progressProvider: () -> Float,
    greenColor: Color,
    orangeColor: Color,
    modifier: Modifier = Modifier,
) {
    val goldColor = Color(0xFFFFD54F)
    val warmWhite = Color(0xFFF5F5F5)

    Box(
        modifier =
            modifier.drawWithCache {
                val angles = FloatArray(CONFETTI_COUNT)
                val speeds = FloatArray(CONFETTI_COUNT)
                val sizes = FloatArray(CONFETTI_COUNT)
                val spins = FloatArray(CONFETTI_COUNT)
                val colorIndices = IntArray(CONFETTI_COUNT)
                val palette = arrayOf(greenColor, orangeColor, goldColor, warmWhite)
                val originX = size.width * 0.5f
                val originY = size.height * 0.22f
                val maxRadius = size.minDimension * 0.46f

                for (i in 0 until CONFETTI_COUNT) {
                    val spread = (i.toFloat() / CONFETTI_COUNT.toFloat()) * 2f * PI.toFloat()
                    angles[i] = spread
                    speeds[i] = 0.55f + ((i * 37) % 10) * 0.055f
                    sizes[i] = 5f + ((i * 19) % 5) * 1.4f
                    spins[i] = if (i % 2 == 0) 240f else -240f
                    colorIndices[i] = i % palette.size
                }

                onDrawBehind {
                    val p = progressProvider().coerceIn(0f, 1f)
                    if (p >= 0.995f) return@onDrawBehind
                    val alpha = (1f - ((p - 0.55f) / 0.45f).coerceIn(0f, 1f)) * 0.9f
                    if (alpha <= 0.01f) return@onDrawBehind

                    val gravityDrop = p * p * maxRadius * 0.55f
                    for (i in 0 until CONFETTI_COUNT) {
                        val dist = p * speeds[i] * maxRadius
                        val x = originX + cos(angles[i]) * dist
                        val y = originY + sin(angles[i]) * dist * 0.65f + gravityDrop
                        val particleSize = sizes[i]
                        val color = palette[colorIndices[i]].copy(alpha = alpha)
                        rotate(degrees = spins[i] * p, pivot = Offset(x, y)) {
                            drawRect(
                                color = color,
                                topLeft = Offset(x - particleSize / 2f, y - particleSize * 0.35f),
                                size = Size(particleSize, particleSize * 0.7f),
                            )
                        }
                    }
                }
            }
    )
}
