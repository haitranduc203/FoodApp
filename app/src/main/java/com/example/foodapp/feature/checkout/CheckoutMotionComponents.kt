package com.example.foodapp.feature.checkout

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.foodapp.R
import com.example.foodapp.core.ui.components.foodAppPressScale
import com.example.foodapp.core.ui.motion.FoodAppMotionConfig
import com.example.foodapp.core.ui.motion.FoodAppMotionDurations
import com.example.foodapp.core.ui.motion.FoodAppMotionEasings
import com.example.foodapp.core.ui.motion.LocalFoodAppMotion
import com.example.foodapp.domain.usecase.CheckoutBlockReason
import com.example.foodapp.domain.usecase.CheckoutQuote
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

val CheckoutSubmitVisualStateSemanticKey =
    SemanticsPropertyKey<CheckoutSubmitButtonVisualState>("CheckoutSubmitVisualState")

var SemanticsPropertyReceiver.checkoutSubmitVisualState by CheckoutSubmitVisualStateSemanticKey

/**
 * Pure visual state for the Checkout submit CTA derived strictly from real business state.
 *
 * Never fabricates a `SUCCESS` state before server confirmation; on server confirmation,
 * `CheckoutRoute` navigates immediately to `OrderSuccessScreen`.
 */
enum class CheckoutSubmitButtonVisualState {
    IDLE,
    PROCESSING,
    VERIFYING_PENDING,
    ERROR,
    BLOCKED,
}

enum class CheckoutValidationTarget(val listItemKey: String) {
    ORDER_NOTE("order_note"),
    ADDRESS("delivery_address"),
    QUOTE_CHANGED("quote_changed"),
    BLOCKING_REASONS("blocking_reasons"),
}

internal fun resolveCheckoutSubmitButtonState(
    uiState: CheckoutScreenUiState
): CheckoutSubmitButtonVisualState =
    when {
        uiState.activePendingCheckout != null -> CheckoutSubmitButtonVisualState.VERIFYING_PENDING
        uiState.isSubmitting -> CheckoutSubmitButtonVisualState.PROCESSING
        !uiState.canPlaceOrder -> CheckoutSubmitButtonVisualState.BLOCKED
        uiState.isFeedbackError && uiState.feedbackMessageResId != null ->
            CheckoutSubmitButtonVisualState.ERROR
        else -> CheckoutSubmitButtonVisualState.IDLE
    }

internal fun resolveCheckoutValidationScrollTarget(
    uiState: CheckoutScreenUiState
): CheckoutValidationTarget? =
    when {
        uiState.orderNoteErrorResId != null -> CheckoutValidationTarget.ORDER_NOTE
        uiState.addressState is CheckoutAddressState.Empty ||
            uiState.addressState is CheckoutAddressState.Error ||
            uiState.blockingReasons.any { it is CheckoutBlockReason.MissingOrInvalidAddress } ->
            CheckoutValidationTarget.ADDRESS
        uiState.quoteChangesRequiringConfirmation.isNotEmpty() ->
            CheckoutValidationTarget.QUOTE_CHANGED
        uiState.blockingReasons.isNotEmpty() -> CheckoutValidationTarget.BLOCKING_REASONS
        else -> null
    }

/**
 * Produces a stable signature representing actionable Checkout validation issues so shake &
 * auto-scroll fire ONLY when an error actually appears or changes, never on unrelated recomposes.
 */
internal fun resolveCheckoutValidationErrorSignature(uiState: CheckoutScreenUiState): String? {
    val target = resolveCheckoutValidationScrollTarget(uiState) ?: return null
    val detail =
        when (target) {
            CheckoutValidationTarget.ORDER_NOTE -> "note:${uiState.orderNoteErrorResId}"
            CheckoutValidationTarget.ADDRESS ->
                "addr:${uiState.addressState::class.simpleName}:${uiState.feedbackMessageResId}"
            CheckoutValidationTarget.QUOTE_CHANGED ->
                "quote:${uiState.quoteChangesRequiringConfirmation.size}:${uiState.activeQuote?.totalAmountVnd}"
            CheckoutValidationTarget.BLOCKING_REASONS ->
                "block:${uiState.blockingReasons.joinToString(",") { it::class.simpleName.orEmpty() }}"
        }
    return "${target.name}|$detail"
}

/**
 * Draw-phase horizontal shake feedback (`Modifier.Node` + `DrawModifierNode`) for validation
 * errors.
 * - Zero recompositions per frame: translates solely during `ContentDrawScope.draw()`.
 * - Fires ONLY when [triggerCount] strictly increases while attached and `FULL` motion is active.
 * - Immediately cancels and snaps offset to `0f` on `REDUCED`/`OFF`, `onDetach`, or `onReset`.
 */
fun Modifier.foodAppHorizontalShake(
    triggerCount: Int,
    motionConfig: FoodAppMotionConfig = FoodAppMotionConfig.Default,
    amplitudeDp: Dp = 6.dp,
): Modifier = this then FoodAppHorizontalShakeElement(triggerCount, motionConfig, amplitudeDp)

private data class FoodAppHorizontalShakeElement(
    val triggerCount: Int,
    val motionConfig: FoodAppMotionConfig,
    val amplitudeDp: Dp,
) : ModifierNodeElement<FoodAppHorizontalShakeNode>() {
    override fun create(): FoodAppHorizontalShakeNode =
        FoodAppHorizontalShakeNode(triggerCount, motionConfig, amplitudeDp)

    override fun update(node: FoodAppHorizontalShakeNode) {
        node.updateState(triggerCount, motionConfig, amplitudeDp)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "foodAppHorizontalShake"
        properties["triggerCount"] = triggerCount
        properties["amplitudeDp"] = amplitudeDp
    }
}

private class FoodAppHorizontalShakeNode(
    private var lastTriggerCount: Int,
    private var motionConfig: FoodAppMotionConfig,
    private var amplitudeDp: Dp,
) : Modifier.Node(), DrawModifierNode {
    private var currentOffsetFraction: Float = 0f
    private var animJob: Job? = null

    private fun resetOffset() {
        animJob?.cancel()
        animJob = null
        if (currentOffsetFraction != 0f) {
            currentOffsetFraction = 0f
            if (isAttached) invalidateDraw()
        }
    }

    override fun onAttach() {
        resetOffset()
    }

    override fun onDetach() {
        resetOffset()
    }

    override fun onReset() {
        resetOffset()
    }

    fun updateState(newTriggerCount: Int, newConfig: FoodAppMotionConfig, newAmplitudeDp: Dp) {
        val shouldShake = newTriggerCount > lastTriggerCount && newTriggerCount > 0
        lastTriggerCount = newTriggerCount
        motionConfig = newConfig
        amplitudeDp = newAmplitudeDp

        if (!newConfig.isMotionEnabled || !isAttached) {
            resetOffset()
            return
        }
        if (!shouldShake) return

        animJob?.cancel()
        animJob =
            coroutineScope.launch {
                try {
                    val anim = Animatable(0f)
                    anim.animateTo(
                        targetValue = 1f,
                        animationSpec =
                            newConfig.tweenSpec(
                                durationMillis = FoodAppMotionDurations.CONTENT_TRANSITION_MAX_MS,
                                easing = FoodAppMotionEasings.Linear,
                            ),
                    ) {
                        val dampedWave =
                            sin(value * 3f * PI.toFloat()) * (1f - value).coerceIn(0f, 1f)
                        if (currentOffsetFraction != dampedWave) {
                            currentOffsetFraction = dampedWave
                            invalidateDraw()
                        }
                    }
                } finally {
                    if (currentOffsetFraction != 0f) {
                        currentOffsetFraction = 0f
                        if (isAttached) invalidateDraw()
                    }
                }
            }
    }

    override fun ContentDrawScope.draw() {
        val fraction = currentOffsetFraction
        if (fraction == 0f) {
            drawContent()
        } else {
            val offsetPx = fraction * amplitudeDp.toPx()
            translate(left = offsetPx, top = 0f) { this@draw.drawContent() }
        }
    }
}

/**
 * Draw-phase free-shipping progress bar strictly bound to a verified [CheckoutQuote].
 *
 * Reads animated progress exclusively inside `onDrawBehind` (zero recomposition per frame) and
 * snaps instantly when `REDUCED`/`OFF`.
 */
@Composable
internal fun CheckoutFreeShippingProgressBar(
    quote: CheckoutQuote,
    modifier: Modifier = Modifier,
    motionConfig: FoodAppMotionConfig = LocalFoodAppMotion.current,
) {
    if (quote.freeShippingThresholdVnd <= 0L) return
    val rawFraction =
        if (quote.isFreeShippingApplied) {
            1f
        } else {
            (quote.subtotalVnd.toDouble() / quote.freeShippingThresholdVnd.toDouble())
                .toFloat()
                .coerceIn(0f, 1f)
        }
    val percent = (rawFraction * 100f).roundToInt().coerceIn(0, 100)
    val animatedProgress =
        animateFloatAsState(
            targetValue = rawFraction,
            animationSpec =
                motionConfig.tweenSpec(
                    durationMillis = FoodAppMotionDurations.CONTENT_TRANSITION_MS,
                    easing = FoodAppMotionEasings.EmphasizedDecelerate,
                ),
            label = "checkout_free_shipping_progress",
        )
    val trackColor = Color.White.copy(alpha = 0.14f)
    val progressColor = colorResource(R.color.orange)
    val achievedColor = colorResource(R.color.green)
    val accessibilityDesc =
        if (quote.isFreeShippingApplied) {
            stringResource(R.string.cart_free_shipping_achieved_cd)
        } else {
            stringResource(R.string.cart_free_shipping_progress_cd, percent)
        }

    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .height(6.dp)
                .semantics { contentDescription = accessibilityDesc }
                .drawWithCache {
                    val corner = CornerRadius(size.height / 2f, size.height / 2f)
                    onDrawBehind {
                        drawRoundRect(color = trackColor, cornerRadius = corner)
                        val p = animatedProgress.value.coerceIn(0f, 1f)
                        if (p > 0.005f) {
                            val barColor =
                                if (quote.isFreeShippingApplied) {
                                    achievedColor
                                } else {
                                    lerp(progressColor, achievedColor, (p * 0.35f).coerceIn(0f, 1f))
                                }
                            drawRoundRect(
                                color = barColor,
                                size = Size(width = size.width * p, height = size.height),
                                cornerRadius = corner,
                            )
                        }
                    }
                }
                .testTag("checkout_free_shipping_progress")
    )
}

/**
 * Animated Checkout submit button transitioning cleanly across real states (`IDLE` / `PROCESSING` /
 * `ERROR` / `BLOCKED`) without ever delaying business submission or fabricating a premature
 * `SUCCESS` state.
 */
@Composable
internal fun CheckoutOrderActionButton(
    uiState: CheckoutScreenUiState,
    onPlaceOrder: () -> Unit,
    modifier: Modifier = Modifier,
    motionConfig: FoodAppMotionConfig = LocalFoodAppMotion.current,
    idleActionLabel: String? = null,
) {
    val visualState = resolveCheckoutSubmitButtonState(uiState)
    val interactionSource = remember { MutableInteractionSource() }
    val greenColor = colorResource(R.color.green)
    val orangeColor = colorResource(R.color.orange)
    val containerColor =
        when (visualState) {
            CheckoutSubmitButtonVisualState.ERROR -> orangeColor
            CheckoutSubmitButtonVisualState.IDLE,
            CheckoutSubmitButtonVisualState.PROCESSING,
            CheckoutSubmitButtonVisualState.VERIFYING_PENDING,
            CheckoutSubmitButtonVisualState.BLOCKED -> greenColor
        }
    val contentColor =
        when (visualState) {
            CheckoutSubmitButtonVisualState.ERROR -> Color.Black
            else -> Color.White
        }
    val labelText =
        when {
            uiState.isSubmitting -> stringResource(R.string.checkout_action_submitting)
            idleActionLabel != null -> idleActionLabel
            visualState == CheckoutSubmitButtonVisualState.ERROR ->
                stringResource(R.string.checkout_action_retry_place_order)
            else -> stringResource(R.string.checkout_action_place_order)
        }
    val accessibleStateDesc =
        stringResource(
            when (visualState) {
                CheckoutSubmitButtonVisualState.IDLE -> R.string.checkout_submit_state_idle
                CheckoutSubmitButtonVisualState.PROCESSING ->
                    R.string.checkout_submit_state_processing
                CheckoutSubmitButtonVisualState.VERIFYING_PENDING ->
                    R.string.checkout_submit_state_verifying_pending
                CheckoutSubmitButtonVisualState.ERROR -> R.string.checkout_submit_state_error
                CheckoutSubmitButtonVisualState.BLOCKED -> R.string.checkout_submit_state_blocked
            }
        )

    Button(
        onClick = onPlaceOrder,
        enabled = uiState.canPlaceOrder,
        interactionSource = interactionSource,
        shape = RoundedCornerShape(14.dp),
        colors =
            ButtonDefaults.buttonColors(
                containerColor = containerColor,
                contentColor = contentColor,
                disabledContainerColor = containerColor.copy(alpha = 0.45f),
                disabledContentColor = contentColor.copy(alpha = 0.65f),
            ),
        modifier =
            modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 52.dp)
                .foodAppPressScale(
                    interactionSource = interactionSource,
                    motionConfig = motionConfig,
                )
                .semantics {
                    stateDescription = accessibleStateDesc
                    checkoutSubmitVisualState = visualState
                }
                .testTag("checkout_place_order_button"),
    ) {
        AnimatedContent(
            targetState = Triple(visualState, labelText, uiState.isSubmitting),
            transitionSpec = {
                if (!motionConfig.isMotionEnabled) {
                    EnterTransition.None togetherWith ExitTransition.None
                } else {
                    fadeIn(
                        motionConfig.tweenSpec(
                            durationMillis = FoodAppMotionDurations.SELECTION_MIN_MS,
                            easing = FoodAppMotionEasings.EmphasizedDecelerate,
                        )
                    ) togetherWith
                        fadeOut(
                            motionConfig.tweenSpec(
                                durationMillis = FoodAppMotionDurations.PRESS_FEEDBACK_MS,
                                easing = FoodAppMotionEasings.EmphasizedAccelerate,
                            )
                        )
                }
            },
            label = "checkout_submit_button_content",
        ) { (_, text, submitting) ->
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (submitting) {
                    CircularProgressIndicator(
                        color = contentColor,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Text(
                    text = text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
