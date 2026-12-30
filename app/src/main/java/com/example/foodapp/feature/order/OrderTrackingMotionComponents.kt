package com.example.foodapp.feature.order

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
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
import com.example.foodapp.R
import com.example.foodapp.core.ui.motion.FoodAppMotionConfig
import com.example.foodapp.core.ui.motion.FoodAppMotionDurations
import com.example.foodapp.core.ui.motion.FoodAppMotionEasings
import com.example.foodapp.core.ui.motion.LocalFoodAppMotion
import com.example.foodapp.core.ui.motion.MotionSessionKey
import com.example.foodapp.domain.model.Order
import com.example.foodapp.domain.model.OrderStatus
import com.example.foodapp.domain.model.OrderTransitionRules
import kotlin.math.roundToInt

val OrderTrackingStatusSemanticKey = SemanticsPropertyKey<OrderStatus>("OrderTrackingStatus")
var SemanticsPropertyReceiver.orderTrackingStatus by OrderTrackingStatusSemanticKey

val OrderTrackingProgressPercentSemanticKey =
    SemanticsPropertyKey<Int>("OrderTrackingProgressPercent")
var SemanticsPropertyReceiver.orderTrackingProgressPercent by
    OrderTrackingProgressPercentSemanticKey

val OrderTrackingTransitionModeSemanticKey =
    SemanticsPropertyKey<OrderTimelineTransitionDecision>("OrderTrackingTransitionMode")
var SemanticsPropertyReceiver.orderTrackingTransitionMode by OrderTrackingTransitionModeSemanticKey

enum class OrderTrackingMilestone(val index: Int) {
    WAITING_CONFIRMATION(0),
    PREPARING(1),
    DELIVERING(2),
    COMPLETED(3),
}

enum class OrderTimelineTransitionDecision {
    SNAP_IMMEDIATELY,
    ANIMATE_STATUS_CHANGE,
}

data class OrderTrackingTimelineModel(
    val orderId: String,
    val status: OrderStatus,
    val activeMilestoneIndex: Int,
    val isWaitingStepConfirmed: Boolean,
    val progressFraction: Float,
    val isNegativeTerminal: Boolean,
    val terminalReason: String,
    val lastReachedHappyStatus: OrderStatus,
)

/**
 * Pure mapping from an actual Firebase [Order] snapshot to its visual tracking timeline state.
 *
 * Strictly driven by real server status and `statusHistory` — NEVER advances based on timers or
 * elapsed wall-clock time.
 */
internal fun resolveOrderTrackingTimeline(order: Order): OrderTrackingTimelineModel {
    val isNegative = isNegativeTerminalOrderStatus(order.status)
    val lastHappyStatus =
        if (!isNegative) {
            order.status
        } else {
            order.statusHistory
                .asReversed()
                .firstOrNull { !isNegativeTerminalOrderStatus(it.status) }
                ?.status ?: OrderStatus.PENDING
        }
    val progress = progressForHappyStatus(lastHappyStatus)
    val milestoneIndex = milestoneIndexForHappyStatus(lastHappyStatus)
    val isConfirmedOrBeyond = lastHappyStatus != OrderStatus.PENDING
    val reason =
        if (OrderTransitionRules.requiresReason(order.status)) {
            order.statusHistory.lastOrNull { it.status == order.status }?.reason.orEmpty()
        } else {
            ""
        }
    return OrderTrackingTimelineModel(
        orderId = order.orderId,
        status = order.status,
        activeMilestoneIndex = milestoneIndex,
        isWaitingStepConfirmed = isConfirmedOrBeyond,
        progressFraction = progress,
        isNegativeTerminal = isNegative,
        terminalReason = reason,
        lastReachedHappyStatus = lastHappyStatus,
    )
}

internal fun progressForHappyStatus(status: OrderStatus): Float =
    when (status) {
        OrderStatus.PENDING -> 0.0f
        OrderStatus.CONFIRMED -> 0.22f
        OrderStatus.PREPARING -> 0.50f
        OrderStatus.DELIVERING -> 0.78f
        OrderStatus.COMPLETED -> 1.0f
        OrderStatus.CANCELLED,
        OrderStatus.REJECTED,
        OrderStatus.DELIVERY_FAILED -> 0.0f
    }

internal fun milestoneIndexForHappyStatus(status: OrderStatus): Int =
    when (status) {
        OrderStatus.PENDING,
        OrderStatus.CONFIRMED -> OrderTrackingMilestone.WAITING_CONFIRMATION.index
        OrderStatus.PREPARING -> OrderTrackingMilestone.PREPARING.index
        OrderStatus.DELIVERING -> OrderTrackingMilestone.DELIVERING.index
        OrderStatus.COMPLETED -> OrderTrackingMilestone.COMPLETED.index
        OrderStatus.CANCELLED,
        OrderStatus.REJECTED,
        OrderStatus.DELIVERY_FAILED -> OrderTrackingMilestone.WAITING_CONFIRMATION.index
    }

/**
 * Pure guard guaranteeing the Order Tracking progress line animates ONLY when the real Firebase
 * status genuinely changes on the SAME order within the SAME session while motion is enabled.
 *
 * Initial load, duplicate Firebase emissions, reconnects re-delivering the same status, switching
 * orders, switching accounts/sessions, or `REDUCED`/`OFF` motion ALWAYS snap immediately.
 */
internal fun resolveOrderTimelineTransition(
    previousOrderId: String?,
    previousStatus: OrderStatus?,
    previousSessionKey: MotionSessionKey?,
    currentOrderId: String,
    currentStatus: OrderStatus,
    currentSessionKey: MotionSessionKey,
    motionConfig: FoodAppMotionConfig,
): OrderTimelineTransitionDecision {
    if (!motionConfig.isMotionEnabled) return OrderTimelineTransitionDecision.SNAP_IMMEDIATELY
    if (previousOrderId == null || previousStatus == null || previousSessionKey == null) {
        return OrderTimelineTransitionDecision.SNAP_IMMEDIATELY
    }
    if (previousOrderId != currentOrderId || !currentSessionKey.isSameSession(previousSessionKey)) {
        return OrderTimelineTransitionDecision.SNAP_IMMEDIATELY
    }
    return if (previousStatus != currentStatus) {
        OrderTimelineTransitionDecision.ANIMATE_STATUS_CHANGE
    } else {
        OrderTimelineTransitionDecision.SNAP_IMMEDIATELY
    }
}

@StringRes
private fun milestoneLabelRes(
    milestone: OrderTrackingMilestone,
    isWaitingStepConfirmed: Boolean,
): Int =
    when (milestone) {
        OrderTrackingMilestone.WAITING_CONFIRMATION ->
            if (isWaitingStepConfirmed) R.string.order_tracking_step_confirmed
            else R.string.order_tracking_step_pending
        OrderTrackingMilestone.PREPARING -> R.string.order_tracking_step_preparing
        OrderTrackingMilestone.DELIVERING -> R.string.order_tracking_step_delivering
        OrderTrackingMilestone.COMPLETED -> R.string.order_tracking_step_completed
    }

/**
 * Real-time animated order tracking visual stepper with Draw-phase progress track, custom vector
 * milestone icons (Clock, Preparing, Delivery, Completed), and dedicated negative-terminal branch
 * (`CANCELLED`, `REJECTED`, `DELIVERY_FAILED`).
 */
@Composable
internal fun OrderTrackingStepperCard(
    order: Order,
    sessionKey: MotionSessionKey,
    modifier: Modifier = Modifier,
    motionConfig: FoodAppMotionConfig = LocalFoodAppMotion.current,
) {
    val model =
        remember(order.orderId, order.status, order.statusHistory) {
            resolveOrderTrackingTimeline(order)
        }
    var lastOrderId by remember { mutableStateOf<String?>(null) }
    var lastStatus by remember { mutableStateOf<OrderStatus?>(null) }
    var lastSession by remember { mutableStateOf<MotionSessionKey?>(null) }
    val progressAnim = remember { Animatable(model.progressFraction) }
    var lastTransitionMode by remember {
        mutableStateOf(OrderTimelineTransitionDecision.SNAP_IMMEDIATELY)
    }

    LaunchedEffect(model.orderId, model.status, sessionKey, motionConfig.isMotionEnabled) {
        val decision =
            resolveOrderTimelineTransition(
                previousOrderId = lastOrderId,
                previousStatus = lastStatus,
                previousSessionKey = lastSession,
                currentOrderId = model.orderId,
                currentStatus = model.status,
                currentSessionKey = sessionKey,
                motionConfig = motionConfig,
            )
        lastOrderId = model.orderId
        lastStatus = model.status
        lastSession = sessionKey
        lastTransitionMode = decision
        if (decision == OrderTimelineTransitionDecision.ANIMATE_STATUS_CHANGE) {
            progressAnim.animateTo(
                targetValue = model.progressFraction,
                animationSpec =
                    motionConfig.tweenSpec(
                        durationMillis = FoodAppMotionDurations.NAVIGATION_MS,
                        easing = FoodAppMotionEasings.EmphasizedDecelerate,
                    ),
            )
        } else {
            progressAnim.snapTo(model.progressFraction)
        }
    }

    val greenColor = colorResource(R.color.green)
    val orangeColor = colorResource(R.color.orange)
    val blueColor = Color(0xFF42A5F5)
    val errorColor = Color(0xFFE57373)
    val trackBgColor = Color.White.copy(alpha = 0.16f)
    val activeAccentColor =
        when (model.status) {
            OrderStatus.PENDING -> orangeColor
            OrderStatus.CONFIRMED,
            OrderStatus.PREPARING,
            OrderStatus.DELIVERING -> blueColor
            OrderStatus.COMPLETED -> greenColor
            OrderStatus.CANCELLED,
            OrderStatus.REJECTED,
            OrderStatus.DELIVERY_FAILED -> errorColor
        }
    val progressPercent = (model.progressFraction * 100f).roundToInt().coerceIn(0, 100)
    val statusLabel = stringResource(orderStatusLabelRes(model.status))
    val progressCd =
        stringResource(R.string.order_tracking_progress_cd, statusLabel, progressPercent)
    val progressStateDesc =
        stringResource(R.string.order_tracking_progress_state_desc, statusLabel, progressPercent)

    Column(
        modifier = modifier.fillMaxWidth().testTag("order_tracking_stepper"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.order_tracking_stepper_title),
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
            )
            AnimatedContent(
                targetState = model.status,
                transitionSpec = {
                    if (!motionConfig.isMotionEnabled) {
                        EnterTransition.None togetherWith ExitTransition.None
                    } else {
                        fadeIn(
                            motionConfig.tweenSpec(
                                durationMillis = FoodAppMotionDurations.SELECTION_MIN_MS
                            )
                        ) togetherWith
                            fadeOut(
                                motionConfig.tweenSpec(
                                    durationMillis = FoodAppMotionDurations.PRESS_FEEDBACK_MS
                                )
                            )
                    }
                },
                label = "order_tracking_active_label",
            ) { currentStatus ->
                Text(
                    text = stringResource(orderStatusLabelRes(currentStatus)),
                    color = activeAccentColor,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.testTag("order_tracking_current_status_text"),
                )
            }
        }

        // Draw-phase horizontal progress track
        Box(
            modifier =
                Modifier.fillMaxWidth()
                    .height(8.dp)
                    .semantics {
                        contentDescription = progressCd
                        stateDescription = progressStateDesc
                        orderTrackingStatus = model.status
                        orderTrackingProgressPercent = progressPercent
                        orderTrackingTransitionMode = lastTransitionMode
                    }
                    .drawWithCache {
                        val corner = CornerRadius(size.height / 2f, size.height / 2f)
                        onDrawBehind {
                            drawRoundRect(color = trackBgColor, cornerRadius = corner)
                            val fraction = progressAnim.value.coerceIn(0f, 1f)
                            if (fraction > 0.005f) {
                                drawRoundRect(
                                    color = activeAccentColor,
                                    size = Size(size.width * fraction, size.height),
                                    cornerRadius = corner,
                                )
                            }
                        }
                    }
                    .testTag("order_tracking_progress_line")
        )

        // 4 visual milestone icons & labels (Clock -> Preparing -> Delivering -> Completed)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top,
        ) {
            for (milestone in OrderTrackingMilestone.entries) {
                val reached =
                    if (model.isNegativeTerminal) {
                        milestone.index <= model.activeMilestoneIndex
                    } else {
                        milestone.index <= model.activeMilestoneIndex
                    }
                val isCurrent =
                    !model.isNegativeTerminal && milestone.index == model.activeMilestoneIndex
                val nodeColor =
                    when {
                        model.isNegativeTerminal && reached -> errorColor
                        isCurrent -> activeAccentColor
                        reached -> greenColor
                        else -> Color.White.copy(alpha = 0.25f)
                    }
                val labelColor =
                    when {
                        model.isNegativeTerminal && reached -> errorColor
                        isCurrent -> Color.White
                        reached -> Color.White.copy(alpha = 0.88f)
                        else -> Color.White.copy(alpha = 0.50f)
                    }

                Column(
                    modifier =
                        Modifier.weight(1f)
                            .padding(horizontal = 2.dp)
                            .testTag("order_tracking_step_${milestone.name}"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    OrderMilestoneIconBadge(
                        milestone = milestone,
                        tint = nodeColor,
                        isHighlighted = isCurrent || (reached && !model.isNegativeTerminal),
                        modifier = Modifier.size(34.dp),
                    )
                    Text(
                        text =
                            stringResource(
                                milestoneLabelRes(milestone, model.isWaitingStepConfirmed)
                            ),
                        color = labelColor,
                        fontSize = 11.sp,
                        fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // Dedicated negative terminal branch card (CANCELLED / REJECTED / DELIVERY_FAILED)
        if (model.isNegativeTerminal) {
            Surface(
                color = errorColor.copy(alpha = 0.14f),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, errorColor),
                modifier = Modifier.fillMaxWidth().testTag("order_tracking_negative_branch"),
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    OrderNegativeStatusIcon(
                        status = model.status,
                        tint = errorColor,
                        modifier = Modifier.size(28.dp),
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Text(
                            text = statusLabel,
                            color = errorColor,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text =
                                stringResource(
                                    R.string.order_tracking_negative_stopped_at,
                                    stringResource(
                                        orderStatusLabelRes(model.lastReachedHappyStatus)
                                    ),
                                ),
                            color = Color.White.copy(alpha = 0.85f),
                            fontSize = 12.sp,
                        )
                        if (model.terminalReason.isNotBlank()) {
                            Text(
                                text = model.terminalReason,
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Crisp zero-dependency Draw-phase milestone icons (Clock, Preparing bowl/steam, Delivery bike,
 * Checkmark) cached in `drawWithCache` for 0 allocation per frame.
 */
@Composable
private fun OrderMilestoneIconBadge(
    milestone: OrderTrackingMilestone,
    tint: Color,
    isHighlighted: Boolean,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier =
            modifier.drawWithCache {
                val strokeWidth = (size.minDimension * 0.08f).coerceAtLeast(2.2f)
                val stroke =
                    Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
                val checkPath =
                    if (milestone == OrderTrackingMilestone.COMPLETED) {
                        Path().apply {
                            moveTo(size.width * 0.30f, size.height * 0.52f)
                            lineTo(size.width * 0.44f, size.height * 0.66f)
                            lineTo(size.width * 0.72f, size.height * 0.36f)
                        }
                    } else {
                        null
                    }
                val potPath =
                    if (milestone == OrderTrackingMilestone.PREPARING) {
                        Path().apply {
                            moveTo(size.width * 0.28f, size.height * 0.52f)
                            lineTo(size.width * 0.72f, size.height * 0.52f)
                            lineTo(size.width * 0.65f, size.height * 0.72f)
                            lineTo(size.width * 0.35f, size.height * 0.72f)
                            close()
                        }
                    } else {
                        null
                    }

                onDrawBehind {
                    val center = Offset(size.width / 2f, size.height / 2f)
                    val outerRadius = (size.minDimension - strokeWidth) / 2f
                    drawCircle(
                        color = tint.copy(alpha = if (isHighlighted) 0.22f else 0.08f),
                        radius = outerRadius,
                        center = center,
                    )
                    drawCircle(
                        color = tint,
                        radius = outerRadius,
                        center = center,
                        style = Stroke(width = strokeWidth * 0.85f),
                    )
                    when (milestone) {
                        OrderTrackingMilestone.WAITING_CONFIRMATION ->
                            drawClockIcon(center, tint, stroke)
                        OrderTrackingMilestone.PREPARING -> drawPreparingIcon(potPath, tint, stroke)
                        OrderTrackingMilestone.DELIVERING -> drawDeliveryIcon(tint, stroke)
                        OrderTrackingMilestone.COMPLETED -> {
                            checkPath?.let { drawPath(path = it, color = tint, style = stroke) }
                        }
                    }
                }
            }
    )
}

private fun DrawScope.drawClockIcon(center: Offset, tint: Color, stroke: Stroke) {
    drawLine(
        color = tint,
        start = center,
        end = Offset(center.x, size.height * 0.30f),
        strokeWidth = stroke.width,
        cap = StrokeCap.Round,
    )
    drawLine(
        color = tint,
        start = center,
        end = Offset(size.width * 0.66f, center.y + size.height * 0.08f),
        strokeWidth = stroke.width,
        cap = StrokeCap.Round,
    )
}

private fun DrawScope.drawPreparingIcon(potPath: Path?, tint: Color, stroke: Stroke) {
    // Steam wisps
    drawLine(
        color = tint,
        start = Offset(size.width * 0.42f, size.height * 0.30f),
        end = Offset(size.width * 0.42f, size.height * 0.42f),
        strokeWidth = stroke.width * 0.85f,
        cap = StrokeCap.Round,
    )
    drawLine(
        color = tint,
        start = Offset(size.width * 0.58f, size.height * 0.30f),
        end = Offset(size.width * 0.58f, size.height * 0.42f),
        strokeWidth = stroke.width * 0.85f,
        cap = StrokeCap.Round,
    )
    potPath?.let { drawPath(path = it, color = tint, style = stroke) }
}

private fun DrawScope.drawDeliveryIcon(tint: Color, stroke: Stroke) {
    val wheelR = size.minDimension * 0.11f
    val leftWheel = Offset(size.width * 0.34f, size.height * 0.66f)
    val rightWheel = Offset(size.width * 0.68f, size.height * 0.66f)
    drawCircle(color = tint, radius = wheelR, center = leftWheel, style = stroke)
    drawCircle(color = tint, radius = wheelR, center = rightWheel, style = stroke)
    // Cargo box & handlebars
    drawLine(
        color = tint,
        start = Offset(size.width * 0.28f, size.height * 0.48f),
        end = Offset(size.width * 0.62f, size.height * 0.48f),
        strokeWidth = stroke.width,
        cap = StrokeCap.Round,
    )
    drawLine(
        color = tint,
        start = Offset(size.width * 0.58f, size.height * 0.34f),
        end = Offset(size.width * 0.68f, size.height * 0.56f),
        strokeWidth = stroke.width,
        cap = StrokeCap.Round,
    )
}

@Composable
private fun OrderNegativeStatusIcon(
    status: OrderStatus,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier =
            modifier.drawWithCache {
                val strokeWidth = (size.minDimension * 0.10f).coerceAtLeast(2.2f)
                val stroke = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                onDrawBehind {
                    val center = Offset(size.width / 2f, size.height / 2f)
                    val r = (size.minDimension - strokeWidth) / 2f
                    drawCircle(color = tint.copy(alpha = 0.18f), radius = r, center = center)
                    drawCircle(color = tint, radius = r, center = center, style = stroke)
                    when (status) {
                        OrderStatus.DELIVERY_FAILED -> {
                            drawLine(
                                color = tint,
                                start = Offset(center.x, size.height * 0.28f),
                                end = Offset(center.x, size.height * 0.56f),
                                strokeWidth = strokeWidth,
                                cap = StrokeCap.Round,
                            )
                            drawCircle(
                                color = tint,
                                radius = strokeWidth * 0.6f,
                                center = Offset(center.x, size.height * 0.72f),
                            )
                        }
                        OrderStatus.REJECTED -> {
                            drawLine(
                                color = tint,
                                start = Offset(size.width * 0.30f, size.height * 0.70f),
                                end = Offset(size.width * 0.70f, size.height * 0.30f),
                                strokeWidth = strokeWidth,
                                cap = StrokeCap.Round,
                            )
                        }
                        else -> {
                            // CANCELLED: X mark
                            drawLine(
                                color = tint,
                                start = Offset(size.width * 0.32f, size.height * 0.32f),
                                end = Offset(size.width * 0.68f, size.height * 0.68f),
                                strokeWidth = strokeWidth,
                                cap = StrokeCap.Round,
                            )
                            drawLine(
                                color = tint,
                                start = Offset(size.width * 0.68f, size.height * 0.32f),
                                end = Offset(size.width * 0.32f, size.height * 0.68f),
                                strokeWidth = strokeWidth,
                                cap = StrokeCap.Round,
                            )
                        }
                    }
                }
            }
    )
}
