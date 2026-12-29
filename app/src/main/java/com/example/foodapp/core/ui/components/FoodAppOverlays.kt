package com.example.foodapp.core.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import com.example.foodapp.R
import com.example.foodapp.core.ui.VndFormatter
import com.example.foodapp.core.ui.motion.FoodAppMotionConfig
import com.example.foodapp.core.ui.motion.FoodAppMotionDurations
import com.example.foodapp.core.ui.motion.FoodAppMotionEasings
import com.example.foodapp.core.ui.motion.FoodAppMotionSprings
import com.example.foodapp.core.ui.motion.LocalFoodAppMotion
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private const val SHIMMER_CYCLE_MS = 1_100

/**
 * Returns a press-scale [State] whose `.value` MUST be read inside [pressScaleLayer] /
 * [Modifier.graphicsLayer] so frames skip Composition and Layout entirely (Draw-phase deferral).
 *
 * Allocates an [Animatable] lazily ONLY when the user actually presses the target. Keying on both
 * [interactionSource] and [FoodAppMotionConfig.isMotionEnabled] guarantees that switching from
 * `FULL` to `REDUCED`/`OFF`, swapping [interactionSource], or disposing while pressed immediately
 * cancels any active press animation and snaps scale back to `1f`.
 */
@Composable
fun rememberPressScaleState(
    interactionSource: InteractionSource,
    motionConfig: FoodAppMotionConfig,
    pressedScale: Float = 0.97f,
): State<Float> {
    val scaleState = remember { mutableFloatStateOf(1f) }
    val motionEnabled = motionConfig.isMotionEnabled
    val latestMotionConfig by rememberUpdatedState(motionConfig)
    val latestPressedScale by rememberUpdatedState(pressedScale)

    LaunchedEffect(interactionSource, motionEnabled) {
        if (!motionEnabled) {
            scaleState.floatValue = 1f
            return@LaunchedEffect
        }
        var animatable: Animatable<Float, AnimationVector1D>? = null
        var animJob: Job? = null
        var pressCount = 0
        try {
            interactionSource.interactions.collect { interaction ->
                val wasPressed = pressCount > 0
                when (interaction) {
                    is PressInteraction.Press -> pressCount++
                    is PressInteraction.Release,
                    is PressInteraction.Cancel -> pressCount = (pressCount - 1).coerceAtLeast(0)
                }
                val isPressed = pressCount > 0
                if (isPressed == wasPressed) return@collect
                val cfg = latestMotionConfig
                val target = if (isPressed && cfg.isMotionEnabled) latestPressedScale else 1f
                animJob?.cancel()
                if (!cfg.isMotionEnabled) {
                    animatable?.snapTo(1f)
                    scaleState.floatValue = 1f
                } else {
                    val anim =
                        animatable ?: Animatable(scaleState.floatValue).also { animatable = it }
                    animJob = launch {
                        anim.animateTo(
                            targetValue = target,
                            animationSpec = cfg.springSpec(FoodAppMotionSprings.ResponsivePress),
                        ) {
                            scaleState.floatValue = value
                        }
                    }
                }
            }
        } finally {
            animJob?.cancel()
            scaleState.floatValue = 1f
        }
    }
    return scaleState
}

fun Modifier.pressScaleLayer(scaleState: State<Float>): Modifier =
    this.graphicsLayer {
        val scale = scaleState.value
        scaleX = scale
        scaleY = scale
    }

/**
 * Zero-idle-overhead press scale modifier built on [Modifier.Node] + [DrawModifierNode] for hot
 * scrolling surfaces (`LazyVerticalGrid`, `LazyRow`, category grids).
 * - Allocates NO `LaunchedEffect`, NO `MutableState`, and NO `graphicsLayer` RenderNode while
 *   scrolling at rest (`scale == 1f`).
 * - Lazily allocates an [Animatable] ONLY when a `PressInteraction.Press` arrives.
 * - Immediately cancels running animations and resets `scale` to `1f` when motion switches from
 *   `FULL` to `REDUCED`/`OFF`, when [interactionSource] changes, or when detached.
 */
fun Modifier.foodAppPressScale(
    interactionSource: InteractionSource,
    motionConfig: FoodAppMotionConfig,
    pressedScale: Float = 0.97f,
): Modifier = this then FoodAppPressScaleElement(interactionSource, motionConfig, pressedScale)

private data class FoodAppPressScaleElement(
    val interactionSource: InteractionSource,
    val motionConfig: FoodAppMotionConfig,
    val pressedScale: Float,
) : ModifierNodeElement<FoodAppPressScaleNode>() {
    override fun create(): FoodAppPressScaleNode =
        FoodAppPressScaleNode(interactionSource, motionConfig, pressedScale)

    override fun update(node: FoodAppPressScaleNode) {
        node.updateParams(interactionSource, motionConfig, pressedScale)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "foodAppPressScale"
        properties["pressedScale"] = pressedScale
        properties["motionEnabled"] = motionConfig.isMotionEnabled
    }
}

private class FoodAppPressScaleNode(
    private var interactionSource: InteractionSource,
    private var motionConfig: FoodAppMotionConfig,
    private var pressedScale: Float,
) : Modifier.Node(), DrawModifierNode {
    private var currentScale: Float = 1f
    private var animatable: Animatable<Float, AnimationVector1D>? = null
    private var collectJob: Job? = null
    private var animJob: Job? = null

    override fun onAttach() {
        restartCollection()
    }

    override fun onDetach() {
        stopAndReset()
    }

    fun updateParams(
        newSource: InteractionSource,
        newConfig: FoodAppMotionConfig,
        newPressedScale: Float,
    ) {
        val sourceChanged = interactionSource !== newSource
        val wasEnabled = motionConfig.isMotionEnabled
        val isEnabled = newConfig.isMotionEnabled
        interactionSource = newSource
        motionConfig = newConfig
        pressedScale = newPressedScale

        if (!isEnabled) {
            stopAndReset()
        } else if (sourceChanged || !wasEnabled) {
            if (isAttached) {
                restartCollection()
            }
        }
    }

    private fun stopAndReset() {
        collectJob?.cancel()
        collectJob = null
        animJob?.cancel()
        animJob = null
        if (currentScale != 1f) {
            currentScale = 1f
            if (isAttached) invalidateDraw()
        }
        animatable = null
    }

    private fun restartCollection() {
        stopAndReset()
        if (!motionConfig.isMotionEnabled || !isAttached) return
        val source = interactionSource
        collectJob =
            coroutineScope.launch {
                var pressCount = 0
                try {
                    source.interactions.collect { interaction ->
                        val wasPressed = pressCount > 0
                        when (interaction) {
                            is PressInteraction.Press -> pressCount++
                            is PressInteraction.Release,
                            is PressInteraction.Cancel ->
                                pressCount = (pressCount - 1).coerceAtLeast(0)
                        }
                        val isPressed = pressCount > 0
                        if (isPressed == wasPressed) return@collect
                        val cfg = motionConfig
                        animJob?.cancel()
                        if (!cfg.isMotionEnabled) {
                            currentScale = 1f
                            animatable = null
                            invalidateDraw()
                        } else {
                            val target = if (isPressed) pressedScale else 1f
                            val anim =
                                animatable ?: Animatable(currentScale).also { animatable = it }
                            animJob = launch {
                                anim.animateTo(
                                    targetValue = target,
                                    animationSpec =
                                        cfg.springSpec(FoodAppMotionSprings.ResponsivePress),
                                ) {
                                    if (currentScale != value) {
                                        currentScale = value
                                        invalidateDraw()
                                    }
                                }
                            }
                        }
                    }
                } finally {
                    animJob?.cancel()
                    animJob = null
                    if (currentScale != 1f) {
                        currentScale = 1f
                        if (isAttached) invalidateDraw()
                    }
                }
            }
    }

    override fun ContentDrawScope.draw() {
        val s = currentScale
        if (s == 1f) {
            drawContent()
        } else {
            scale(scaleX = s, scaleY = s) { this@draw.drawContent() }
        }
    }
}

/**
 * Zero-idle-overhead favorite toggle bounce modifier built on [Modifier.Node] + [DrawModifierNode].
 *
 * Avoids launching a coroutine on initial composition during `LazyVerticalGrid` scrolling; animates
 * ONLY when [isFavorite] actually changes while attached and motion is enabled.
 */
fun Modifier.foodAppFavoriteBounce(
    itemId: String,
    isFavorite: Boolean,
    motionConfig: FoodAppMotionConfig,
): Modifier = this then FoodAppFavoriteBounceElement(itemId, isFavorite, motionConfig)

private data class FoodAppFavoriteBounceElement(
    val itemId: String,
    val isFavorite: Boolean,
    val motionConfig: FoodAppMotionConfig,
) : ModifierNodeElement<FoodAppFavoriteBounceNode>() {
    override fun create(): FoodAppFavoriteBounceNode =
        FoodAppFavoriteBounceNode(itemId, isFavorite, motionConfig)

    override fun update(node: FoodAppFavoriteBounceNode) {
        node.updateState(itemId, isFavorite, motionConfig)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "foodAppFavoriteBounce"
        properties["itemId"] = itemId
        properties["isFavorite"] = isFavorite
    }
}

private class FoodAppFavoriteBounceNode(
    private var itemId: String,
    private var isFavorite: Boolean,
    private var motionConfig: FoodAppMotionConfig,
) : Modifier.Node(), DrawModifierNode {
    private var currentScale: Float = targetScaleFor(isFavorite)
    private var animJob: Job? = null

    private fun targetScaleFor(favorite: Boolean): Float = if (favorite) 1.12f else 1f

    private fun snapToTarget() {
        animJob?.cancel()
        animJob = null
        val target = targetScaleFor(isFavorite)
        if (currentScale != target) {
            currentScale = target
            if (isAttached) invalidateDraw()
        }
    }

    override fun onAttach() {
        // Always enter attached state at the exact resting scale for the current favorite state;
        // never replay a bounce or carry over a mid-flight scale after detach/reuse.
        snapToTarget()
    }

    override fun onDetach() {
        snapToTarget()
    }

    override fun onReset() {
        snapToTarget()
    }

    fun updateState(newItemId: String, newIsFavorite: Boolean, newConfig: FoodAppMotionConfig) {
        val sameItem = itemId == newItemId
        val toggled = sameItem && isFavorite != newIsFavorite
        itemId = newItemId
        isFavorite = newIsFavorite
        motionConfig = newConfig
        val target = targetScaleFor(newIsFavorite)

        if (!toggled || !newConfig.isMotionEnabled || !isAttached) {
            snapToTarget()
            return
        }

        animJob?.cancel()
        val launchedJob =
            coroutineScope.launch {
                try {
                    val anim = Animatable(if (newIsFavorite) 0.86f else 1.08f)
                    currentScale = anim.value
                    invalidateDraw()
                    anim.animateTo(
                        targetValue = target,
                        animationSpec = newConfig.springSpec(FoodAppMotionSprings.SubtleBounce),
                    ) {
                        if (currentScale != value) {
                            currentScale = value
                            invalidateDraw()
                        }
                    }
                } finally {
                    val settledTarget = targetScaleFor(isFavorite)
                    if (currentScale != settledTarget) {
                        currentScale = settledTarget
                        if (isAttached) invalidateDraw()
                    }
                }
            }
        animJob = launchedJob
    }

    override fun ContentDrawScope.draw() {
        val s = currentScale
        if (s == 1f) {
            drawContent()
        } else {
            scale(scaleX = s, scaleY = s) { this@draw.drawContent() }
        }
    }
}

/**
 * Zero-idle-overhead animated selection surface (background fill + optional border) built on
 * [Modifier.Node] + [DrawModifierNode].
 * - Allocates NO `Animatable` and NO coroutine on initial composition or while scrolling when
 *   [isSelected] does not change.
 * - Animates smoothly over [FoodAppMotionDurations.SELECTION_MS] ONLY when [isSelected] changes for
 *   the same [itemKey] while attached and motion is enabled.
 * - Snaps immediately to the final colors on `onAttach`, `onDetach`, `onReset`, item reuse, or when
 *   motion is `REDUCED`/`OFF`.
 */
fun Modifier.foodAppAnimatedSelectionSurface(
    itemKey: String,
    isSelected: Boolean,
    selectedFillColor: Color,
    unselectedFillColor: Color,
    selectedBorderColor: Color,
    unselectedBorderColor: Color = Color.Transparent,
    cornerRadius: Dp = 13.dp,
    borderWidth: Dp = 1.dp,
    motionConfig: FoodAppMotionConfig = FoodAppMotionConfig.Default,
): Modifier =
    this then
        FoodAppAnimatedSelectionSurfaceElement(
            itemKey = itemKey,
            isSelected = isSelected,
            selectedFillColor = selectedFillColor,
            unselectedFillColor = unselectedFillColor,
            selectedBorderColor = selectedBorderColor,
            unselectedBorderColor = unselectedBorderColor,
            cornerRadius = cornerRadius,
            borderWidth = borderWidth,
            motionConfig = motionConfig,
        )

private data class FoodAppAnimatedSelectionSurfaceElement(
    val itemKey: String,
    val isSelected: Boolean,
    val selectedFillColor: Color,
    val unselectedFillColor: Color,
    val selectedBorderColor: Color,
    val unselectedBorderColor: Color,
    val cornerRadius: Dp,
    val borderWidth: Dp,
    val motionConfig: FoodAppMotionConfig,
) : ModifierNodeElement<FoodAppAnimatedSelectionSurfaceNode>() {
    override fun create(): FoodAppAnimatedSelectionSurfaceNode =
        FoodAppAnimatedSelectionSurfaceNode(
            itemKey = itemKey,
            isSelected = isSelected,
            selectedFillColor = selectedFillColor,
            unselectedFillColor = unselectedFillColor,
            selectedBorderColor = selectedBorderColor,
            unselectedBorderColor = unselectedBorderColor,
            cornerRadius = cornerRadius,
            borderWidth = borderWidth,
            motionConfig = motionConfig,
        )

    override fun update(node: FoodAppAnimatedSelectionSurfaceNode) {
        node.updateState(
            newItemKey = itemKey,
            newIsSelected = isSelected,
            newSelectedFillColor = selectedFillColor,
            newUnselectedFillColor = unselectedFillColor,
            newSelectedBorderColor = selectedBorderColor,
            newUnselectedBorderColor = unselectedBorderColor,
            newCornerRadius = cornerRadius,
            newBorderWidth = borderWidth,
            newMotionConfig = motionConfig,
        )
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "foodAppAnimatedSelectionSurface"
        properties["itemKey"] = itemKey
        properties["isSelected"] = isSelected
    }
}

private class FoodAppAnimatedSelectionSurfaceNode(
    private var itemKey: String,
    private var isSelected: Boolean,
    private var selectedFillColor: Color,
    private var unselectedFillColor: Color,
    private var selectedBorderColor: Color,
    private var unselectedBorderColor: Color,
    private var cornerRadius: Dp,
    private var borderWidth: Dp,
    private var motionConfig: FoodAppMotionConfig,
) : Modifier.Node(), DrawModifierNode {
    private var progress: Float = if (isSelected) 1f else 0f
    private var animJob: Job? = null

    private fun targetProgress(): Float = if (isSelected) 1f else 0f

    private fun snapToTarget() {
        animJob?.cancel()
        animJob = null
        val target = targetProgress()
        if (progress != target) {
            progress = target
            if (isAttached) invalidateDraw()
        }
    }

    override fun onAttach() {
        snapToTarget()
    }

    override fun onDetach() {
        snapToTarget()
    }

    override fun onReset() {
        snapToTarget()
    }

    fun updateState(
        newItemKey: String,
        newIsSelected: Boolean,
        newSelectedFillColor: Color,
        newUnselectedFillColor: Color,
        newSelectedBorderColor: Color,
        newUnselectedBorderColor: Color,
        newCornerRadius: Dp,
        newBorderWidth: Dp,
        newMotionConfig: FoodAppMotionConfig,
    ) {
        val sameItem = itemKey == newItemKey
        val selectionChanged = sameItem && isSelected != newIsSelected
        val visualPropsChanged =
            selectedFillColor != newSelectedFillColor ||
                unselectedFillColor != newUnselectedFillColor ||
                selectedBorderColor != newSelectedBorderColor ||
                unselectedBorderColor != newUnselectedBorderColor ||
                cornerRadius != newCornerRadius ||
                borderWidth != newBorderWidth

        itemKey = newItemKey
        isSelected = newIsSelected
        selectedFillColor = newSelectedFillColor
        unselectedFillColor = newUnselectedFillColor
        selectedBorderColor = newSelectedBorderColor
        unselectedBorderColor = newUnselectedBorderColor
        cornerRadius = newCornerRadius
        borderWidth = newBorderWidth
        motionConfig = newMotionConfig

        if (!selectionChanged || !newMotionConfig.isMotionEnabled || !isAttached) {
            snapToTarget()
            if (visualPropsChanged && isAttached) invalidateDraw()
            return
        }

        val target = targetProgress()
        animJob?.cancel()
        animJob =
            coroutineScope.launch {
                try {
                    val anim = Animatable(progress)
                    anim.animateTo(
                        targetValue = target,
                        animationSpec =
                            newMotionConfig.tweenSpec(
                                durationMillis = FoodAppMotionDurations.SELECTION_MS,
                                easing = FoodAppMotionEasings.Standard,
                            ),
                    ) {
                        if (progress != value) {
                            progress = value
                            invalidateDraw()
                        }
                    }
                } finally {
                    val settled = targetProgress()
                    if (progress != settled) {
                        progress = settled
                        if (isAttached) invalidateDraw()
                    }
                }
            }
    }

    override fun ContentDrawScope.draw() {
        val p = progress.coerceIn(0f, 1f)
        val radiusPx = cornerRadius.toPx()
        val corner = CornerRadius(radiusPx, radiusPx)
        val fill = lerp(unselectedFillColor, selectedFillColor, p)
        drawRoundRect(color = fill, cornerRadius = corner)

        val border = lerp(unselectedBorderColor, selectedBorderColor, p)
        val strokePx = borderWidth.toPx()
        if (border.alpha > 0.005f && strokePx > 0f) {
            val halfStroke = strokePx / 2f
            drawRoundRect(
                color = border,
                topLeft = Offset(halfStroke, halfStroke),
                size = Size(size.width - strokePx, size.height - strokePx),
                cornerRadius = CornerRadius((radiusPx - halfStroke).coerceAtLeast(0f)),
                style = Stroke(width = strokePx),
            )
        }
        drawContent()
    }
}

/**
 * Direction-aware animated integer counter text for quantity steppers.
 * - Rapid taps immediately retarget to the latest integer without queuing stale values.
 * - Renders plain `Text` with 0ms transition when motion is `REDUCED`/`OFF`.
 */
@Composable
fun FoodAppAnimatedCountText(
    count: Int,
    color: Color,
    fontSize: TextUnit,
    fontWeight: FontWeight = FontWeight.Bold,
    textAlign: TextAlign = TextAlign.Center,
    motionConfig: FoodAppMotionConfig = LocalFoodAppMotion.current,
    modifier: Modifier = Modifier,
) {
    if (!motionConfig.isMotionEnabled) {
        androidx.compose.material3.Text(
            text = count.toString(),
            color = color,
            fontSize = fontSize,
            fontWeight = fontWeight,
            textAlign = textAlign,
            maxLines = 1,
            modifier = modifier,
        )
        return
    }
    AnimatedContent(
        targetState = count,
        transitionSpec = {
            val increasing = targetState > initialState
            val enterSlide =
                slideInVertically(
                    tween(
                        durationMillis = FoodAppMotionDurations.SELECTION_MIN_MS,
                        easing = FoodAppMotionEasings.EmphasizedDecelerate,
                    )
                ) { height ->
                    if (increasing) height / 2 else -height / 2
                } +
                    fadeIn(
                        tween(
                            durationMillis = FoodAppMotionDurations.SELECTION_MIN_MS,
                            easing = FoodAppMotionEasings.EmphasizedDecelerate,
                        )
                    )
            val exitSlide =
                slideOutVertically(
                    tween(
                        durationMillis = FoodAppMotionDurations.PRESS_FEEDBACK_MS,
                        easing = FoodAppMotionEasings.EmphasizedAccelerate,
                    )
                ) { height ->
                    if (increasing) -height / 2 else height / 2
                } +
                    fadeOut(
                        tween(
                            durationMillis = FoodAppMotionDurations.PRESS_FEEDBACK_MS,
                            easing = FoodAppMotionEasings.EmphasizedAccelerate,
                        )
                    )
            enterSlide togetherWith exitSlide
        },
        contentKey = { it },
        label = "foodapp_animated_count",
        modifier = modifier,
    ) { targetCount ->
        androidx.compose.material3.Text(
            text = targetCount.toString(),
            color = color,
            fontSize = fontSize,
            fontWeight = fontWeight,
            textAlign = textAlign,
            maxLines = 1,
        )
    }
}

/**
 * Smooth animated VNĐ currency text for unit prices, line subtotals, and cart totals.
 * - Uses exact `Long` VNĐ formatting (zero floating-point rounding drift).
 * - Rapid updates immediately transition to the latest formatted value; snaps instantaneously when
 *   motion is `REDUCED`/`OFF`.
 */
@Composable
fun FoodAppAnimatedVndText(
    amountVnd: Long,
    color: Color,
    fontSize: TextUnit,
    fontWeight: FontWeight = FontWeight.Bold,
    textAlign: TextAlign? = null,
    maxLines: Int = 1,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    prefix: String = "",
    motionConfig: FoodAppMotionConfig = LocalFoodAppMotion.current,
    modifier: Modifier = Modifier,
) {
    val formatted =
        remember(amountVnd, prefix) {
            if (prefix.isEmpty()) {
                VndFormatter.format(amountVnd)
            } else {
                "$prefix${VndFormatter.format(amountVnd)}"
            }
        }
    if (!motionConfig.isMotionEnabled) {
        androidx.compose.material3.Text(
            text = formatted,
            color = color,
            fontSize = fontSize,
            fontWeight = fontWeight,
            textAlign = textAlign,
            maxLines = maxLines,
            overflow = overflow,
            modifier = modifier,
        )
        return
    }
    AnimatedContent(
        targetState = amountVnd,
        transitionSpec = {
            val increasing = targetState > initialState
            (fadeIn(
                tween(
                    durationMillis = FoodAppMotionDurations.SELECTION_MIN_MS,
                    easing = FoodAppMotionEasings.EmphasizedDecelerate,
                )
            ) +
                slideInVertically(
                    tween(
                        durationMillis = FoodAppMotionDurations.SELECTION_MIN_MS,
                        easing = FoodAppMotionEasings.EmphasizedDecelerate,
                    )
                ) { height ->
                    if (increasing) height / 3 else -height / 3
                }) togetherWith
                (fadeOut(
                    tween(
                        durationMillis = FoodAppMotionDurations.PRESS_FEEDBACK_MS,
                        easing = FoodAppMotionEasings.EmphasizedAccelerate,
                    )
                ) +
                    slideOutVertically(
                        tween(
                            durationMillis = FoodAppMotionDurations.PRESS_FEEDBACK_MS,
                            easing = FoodAppMotionEasings.EmphasizedAccelerate,
                        )
                    ) { height ->
                        if (increasing) -height / 3 else height / 3
                    })
        },
        contentKey = { it },
        label = "foodapp_animated_vnd",
        modifier = modifier,
    ) { targetVnd ->
        val text =
            remember(targetVnd, prefix) {
                if (prefix.isEmpty()) {
                    VndFormatter.format(targetVnd)
                } else {
                    "$prefix${VndFormatter.format(targetVnd)}"
                }
            }
        androidx.compose.material3.Text(
            text = text,
            color = color,
            fontSize = fontSize,
            fontWeight = fontWeight,
            textAlign = textAlign,
            maxLines = maxLines,
            overflow = overflow,
        )
    }
}

/**
 * Hoists a single shimmer progress [State] (`0f..1f`) for an entire skeleton section.
 *
 * When [FoodAppMotionConfig.isMotionEnabled] is `false` (`ANIMATOR_DURATION_SCALE == 0f` or reduced
 * motion), NO [rememberInfiniteTransition] is created, avoiding background frame ticks entirely.
 */
@Composable
fun rememberShimmerProgress(motionConfig: FoodAppMotionConfig): State<Float> {
    if (!motionConfig.isMotionEnabled) {
        return remember { mutableFloatStateOf(0f) }
    }
    val transition = rememberInfiniteTransition(label = "foodapp_skeleton_shimmer")
    return transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec =
            infiniteRepeatable(
                animation = tween(durationMillis = SHIMMER_CYCLE_MS, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
        label = "shimmer_phase",
    )
}

/**
 * Zero-allocation-per-frame shimmer surface: caches [Path], [CornerRadius], and [Brush] in
 * [drawWithCache] and reads [progressState] strictly inside `onDrawBehind`.
 */
fun Modifier.foodAppShimmer(
    progressState: State<Float>,
    motionEnabled: Boolean,
    cornerRadius: Dp = 14.dp,
    baseColor: Color = Color(0xFF303030),
    highlightAlpha: Float = 0.11f,
): Modifier =
    this.drawWithCache {
        val radiusPx = cornerRadius.toPx()
        val corner = CornerRadius(radiusPx, radiusPx)
        val bandWidth = (size.width * 0.65f).coerceAtLeast(96f)
        val clip =
            Path().apply {
                addRoundRect(
                    RoundRect(
                        left = 0f,
                        top = 0f,
                        right = size.width,
                        bottom = size.height,
                        cornerRadius = corner,
                    )
                )
            }
        val highlightBrush =
            Brush.linearGradient(
                colors =
                    listOf(
                        Color.Transparent,
                        Color.White.copy(alpha = highlightAlpha),
                        Color.Transparent,
                    ),
                start = Offset.Zero,
                end = Offset(x = bandWidth, y = size.height * 0.35f),
            )

        onDrawBehind {
            drawRoundRect(color = baseColor, cornerRadius = corner)
            if (motionEnabled && size.width > 0f && size.height > 0f) {
                val progress = progressState.value
                val sweepDistance = size.width + bandWidth
                val offsetX = progress * sweepDistance - bandWidth
                clipPath(clip) {
                    translate(left = offsetX, top = 0f) {
                        drawRect(brush = highlightBrush, size = Size(bandWidth, size.height))
                    }
                }
            }
        }
    }

/**
 * Consistent modal dialog card container with Draw-phase entrance (`scale 0.94f -> 1f` + `alpha 0f
 * -> 1f` over `200 ms`, snapping immediately to `1f` when motion is disabled).
 */
@Composable
fun FoodAppDialogSurface(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(16.dp),
    containerColor: Color = colorResource(R.color.black3),
    motionConfig: FoodAppMotionConfig = LocalFoodAppMotion.current,
    content: @Composable () -> Unit,
) {
    var entered by remember { mutableStateOf(!motionConfig.isMotionEnabled) }
    LaunchedEffect(motionConfig.isMotionEnabled) { entered = true }

    val progress =
        animateFloatAsState(
            targetValue = if (entered || !motionConfig.isMotionEnabled) 1f else 0f,
            animationSpec =
                motionConfig.tweenSpec(
                    durationMillis = FoodAppMotionDurations.SELECTION_MS,
                    easing = FoodAppMotionEasings.EmphasizedDecelerate,
                ),
            label = "dialog_entrance",
        )

    Surface(
        color = containerColor,
        shape = shape,
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
        modifier =
            modifier.graphicsLayer {
                val p = progress.value
                val scale = 0.94f + 0.06f * p
                scaleX = scale
                scaleY = scale
                alpha = p.coerceIn(0f, 1f)
            },
        content = content,
    )
}

/**
 * Consistent animated [SnackbarHost] across Customer and Admin screens: subtle vertical slide +
 * fade when motion is enabled, immediate cut when reduced/off.
 */
@Composable
fun FoodAppAnimatedSnackbarHost(
    hostState: SnackbarHostState,
    modifier: Modifier = Modifier,
    motionConfig: FoodAppMotionConfig = LocalFoodAppMotion.current,
) {
    val containerColor = colorResource(R.color.black3)
    val actionColor = colorResource(R.color.green)
    SnackbarHost(hostState = hostState, modifier = modifier) { data ->
        AnimatedContent(
            targetState = data,
            transitionSpec = {
                if (!motionConfig.isMotionEnabled) {
                    EnterTransition.None togetherWith ExitTransition.None
                } else {
                    (fadeIn(
                        tween(
                            durationMillis = FoodAppMotionDurations.SELECTION_MS,
                            easing = FoodAppMotionEasings.EmphasizedDecelerate,
                        )
                    ) +
                        slideInVertically(
                            tween(
                                durationMillis = FoodAppMotionDurations.SELECTION_MS,
                                easing = FoodAppMotionEasings.EmphasizedDecelerate,
                            )
                        ) { fullHeight ->
                            fullHeight / 3
                        }) togetherWith
                        (fadeOut(
                            tween(
                                durationMillis = FoodAppMotionDurations.PRESS_FEEDBACK_MS,
                                easing = FoodAppMotionEasings.EmphasizedAccelerate,
                            )
                        ) +
                            slideOutVertically(
                                tween(
                                    durationMillis = FoodAppMotionDurations.PRESS_FEEDBACK_MS,
                                    easing = FoodAppMotionEasings.EmphasizedAccelerate,
                                )
                            ) { fullHeight ->
                                fullHeight / 4
                            })
                }
            },
            label = "foodapp_snackbar",
        ) { snackbarData ->
            Snackbar(
                snackbarData = snackbarData,
                shape = RoundedCornerShape(12.dp),
                containerColor = containerColor,
                contentColor = Color.White,
                actionColor = actionColor,
            )
        }
    }
}
