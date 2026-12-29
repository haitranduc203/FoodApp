package com.example.foodapp.core.ui.motion

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.DurationBasedAnimationSpec
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlin.math.roundToInt

/**
 * Shared duration tokens aligned with the Task 11 specification in `foodapp-development-plan.md`.
 *
 * Guidelines for Task 11.1–11.5 consumers:
 * - Defer alpha/scale/rotation reads to Draw phase via `Modifier.graphicsLayer { ... }`.
 * - Defer animated offsets to Layout phase via `Modifier.offset { IntOffset(...) }`.
 * - Resolve `LocalFoodAppMotion.current` once in the parent screen/container and pass
 *   `FoodAppMotionConfig` down to lazy list items rather than reading CompositionLocals per item.
 * - Never delay Room, Firebase, or navigation mutations waiting for an animation to finish.
 */
object FoodAppMotionDurations {
    const val PRESS_FEEDBACK_MIN_MS: Int = 80
    const val PRESS_FEEDBACK_MS: Int = 120
    const val PRESS_FEEDBACK_MAX_MS: Int = 150

    const val SELECTION_MIN_MS: Int = 150
    const val SELECTION_MS: Int = 200
    const val SELECTION_MAX_MS: Int = 250

    const val CONTENT_TRANSITION_MIN_MS: Int = 200
    const val CONTENT_TRANSITION_MS: Int = 250
    const val CONTENT_TRANSITION_MAX_MS: Int = 300

    const val NAVIGATION_MIN_MS: Int = 250
    const val NAVIGATION_MS: Int = 300
    const val NAVIGATION_MAX_MS: Int = 350

    const val SHARED_IMAGE_MIN_MS: Int = 300
    const val SHARED_IMAGE_MS: Int = 360
    const val SHARED_IMAGE_MAX_MS: Int = 450

    const val FLY_TO_CART_MIN_MS: Int = 400
    const val FLY_TO_CART_MS: Int = 480
    const val FLY_TO_CART_MAX_MS: Int = 600

    const val SUCCESS_FEEDBACK_MIN_MS: Int = 800
    const val SUCCESS_FEEDBACK_MS: Int = 900
    const val SUCCESS_FEEDBACK_MAX_MS: Int = 1_200
}

/** Shared easing curves aligned with Material 3 motion semantics. */
object FoodAppMotionEasings {
    val Standard: Easing = FastOutSlowInEasing
    val EmphasizedDecelerate: Easing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1.0f)
    val EmphasizedAccelerate: Easing = CubicBezierEasing(0.3f, 0.0f, 0.8f, 0.15f)
    val Enter: Easing = LinearOutSlowInEasing
    val Exit: Easing = FastOutLinearInEasing
    val Linear: Easing = LinearEasing
}

/** Spring physics parameters consumed through [FoodAppMotionConfig.springSpec]. */
data class FoodAppSpringPreset(val dampingRatio: Float, val stiffness: Float) {
    init {
        require(dampingRatio > 0f && dampingRatio.isFinite()) {
            "dampingRatio must be positive and finite"
        }
        require(stiffness > 0f && stiffness.isFinite()) { "stiffness must be positive and finite" }
    }
}

object FoodAppMotionSprings {
    val ResponsivePress: FoodAppSpringPreset =
        FoodAppSpringPreset(dampingRatio = 0.85f, stiffness = 700f)
    val Selection: FoodAppSpringPreset = FoodAppSpringPreset(dampingRatio = 0.82f, stiffness = 500f)
    val Spatial: FoodAppSpringPreset = FoodAppSpringPreset(dampingRatio = 0.85f, stiffness = 380f)
    val SubtleBounce: FoodAppSpringPreset =
        FoodAppSpringPreset(dampingRatio = 0.68f, stiffness = 450f)
}

enum class MotionPolicy {
    FULL,
    REDUCED,
    OFF,
}

/**
 * Immutable motion configuration provided via [LocalFoodAppMotion].
 *
 * All properties are primitives so the Compose compiler infers stability automatically under Strong
 * Skipping Mode.
 */
data class FoodAppMotionConfig(
    val animatorDurationScale: Float = DEFAULT_ANIMATOR_DURATION_SCALE,
    val reduceMotionPreferred: Boolean = false,
) {
    val sanitizedAnimatorScale: Float
        get() = sanitizeAnimatorScale(animatorDurationScale)

    val policy: MotionPolicy
        get() =
            when {
                sanitizedAnimatorScale <= 0f -> MotionPolicy.OFF
                reduceMotionPreferred -> MotionPolicy.REDUCED
                else -> MotionPolicy.FULL
            }

    val isMotionEnabled: Boolean
        get() = policy == MotionPolicy.FULL

    /**
     * Returns `0` when motion is disabled or [baseDurationMillis] is non-positive so callers can
     * immediately snap to the final visual state.
     */
    fun effectiveDurationMillis(baseDurationMillis: Int): Int {
        if (!isMotionEnabled || baseDurationMillis <= 0) return 0
        return baseDurationMillis
    }

    /**
     * Scales [baseDurationMillis] by [sanitizedAnimatorScale] for manual timeline calculations
     * outside Compose's built-in `MotionDurationScale`.
     */
    fun scaledDurationMillis(baseDurationMillis: Int): Int {
        if (!isMotionEnabled || baseDurationMillis <= 0) return 0
        return (baseDurationMillis * sanitizedAnimatorScale).roundToInt().coerceAtLeast(1)
    }

    /**
     * Returns a `snap(0)` spec when motion is disabled so animations jump directly to the end state
     * with zero delay, and a `tween` spec otherwise.
     */
    fun <T> tweenSpec(
        durationMillis: Int,
        delayMillis: Int = 0,
        easing: Easing = FoodAppMotionEasings.Standard,
    ): DurationBasedAnimationSpec<T> {
        val effectiveDuration = effectiveDurationMillis(durationMillis)
        if (effectiveDuration <= 0) return snap(delayMillis = 0)
        return tween(
            durationMillis = effectiveDuration,
            delayMillis = delayMillis.coerceAtLeast(0),
            easing = easing,
        )
    }

    /**
     * Returns a `snap(0)` spec when motion is disabled, and a `spring` spec matching [preset]
     * otherwise.
     */
    fun <T> springSpec(
        preset: FoodAppSpringPreset = FoodAppMotionSprings.Selection,
        visibilityThreshold: T? = null,
    ): FiniteAnimationSpec<T> {
        if (!isMotionEnabled) return snap(delayMillis = 0)
        return spring(
            dampingRatio = preset.dampingRatio,
            stiffness = preset.stiffness,
            visibilityThreshold = visibilityThreshold,
        )
    }

    /** Overload allowing custom spring parameters while preserving reduced-motion snapping. */
    fun <T> springSpec(
        dampingRatio: Float,
        stiffness: Float,
        visibilityThreshold: T? = null,
    ): FiniteAnimationSpec<T> {
        require(dampingRatio > 0f && dampingRatio.isFinite()) {
            "dampingRatio must be positive and finite"
        }
        require(stiffness > 0f && stiffness.isFinite()) { "stiffness must be positive and finite" }
        if (!isMotionEnabled) return snap(delayMillis = 0)
        return spring(
            dampingRatio = dampingRatio,
            stiffness = stiffness,
            visibilityThreshold = visibilityThreshold,
        )
    }

    fun fadeEnter(
        durationMillis: Int = FoodAppMotionDurations.CONTENT_TRANSITION_MS,
        easing: Easing = FoodAppMotionEasings.EmphasizedDecelerate,
    ): EnterTransition {
        if (!isMotionEnabled || durationMillis <= 0) return EnterTransition.None
        return fadeIn(animationSpec = tweenSpec(durationMillis = durationMillis, easing = easing))
    }

    fun fadeExit(
        durationMillis: Int = FoodAppMotionDurations.CONTENT_TRANSITION_MS,
        easing: Easing = FoodAppMotionEasings.EmphasizedAccelerate,
    ): ExitTransition {
        if (!isMotionEnabled || durationMillis <= 0) return ExitTransition.None
        return fadeOut(animationSpec = tweenSpec(durationMillis = durationMillis, easing = easing))
    }

    companion object {
        const val DEFAULT_ANIMATOR_DURATION_SCALE: Float = 1f

        val Default: FoodAppMotionConfig = FoodAppMotionConfig()
        val Reduced: FoodAppMotionConfig =
            FoodAppMotionConfig(
                animatorDurationScale = DEFAULT_ANIMATOR_DURATION_SCALE,
                reduceMotionPreferred = true,
            )
        val Disabled: FoodAppMotionConfig =
            FoodAppMotionConfig(animatorDurationScale = 0f, reduceMotionPreferred = false)

        fun sanitizeAnimatorScale(rawScale: Float): Float {
            if (rawScale.isNaN() || rawScale.isInfinite()) {
                return DEFAULT_ANIMATOR_DURATION_SCALE
            }
            return rawScale.coerceAtLeast(0f)
        }
    }
}

object SystemMotionSettings {
    /**
     * Reads Android's `Settings.Global.ANIMATOR_DURATION_SCALE` safely across API 24–37. Falls back
     * to `1f` when the setting is unavailable (e.g., Compose Preview environments).
     */
    fun readAnimatorDurationScale(context: Context): Float {
        val raw =
            runCatching {
                    Settings.Global.getFloat(
                        context.contentResolver,
                        Settings.Global.ANIMATOR_DURATION_SCALE,
                        FoodAppMotionConfig.DEFAULT_ANIMATOR_DURATION_SCALE,
                    )
                }
                .getOrDefault(FoodAppMotionConfig.DEFAULT_ANIMATOR_DURATION_SCALE)
        return FoodAppMotionConfig.sanitizeAnimatorScale(raw)
    }
}

val LocalFoodAppMotion = compositionLocalOf { FoodAppMotionConfig.Default }

/**
 * Observes `Settings.Global.ANIMATOR_DURATION_SCALE` in real time and exposes a
 * [FoodAppMotionConfig]. Pass [overrideConfig] in tests or previews to inject deterministic motion
 * policies without mutating system settings.
 */
@Composable
fun rememberFoodAppMotionConfig(
    overrideConfig: FoodAppMotionConfig? = null,
    reduceMotionPreferred: Boolean = false,
): FoodAppMotionConfig {
    if (overrideConfig != null) {
        return overrideConfig
    }
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var animatorScale by
        remember(context) {
            mutableFloatStateOf(SystemMotionSettings.readAnimatorDurationScale(context))
        }

    DisposableEffect(context, lifecycleOwner) {
        val refreshScale = {
            animatorScale = SystemMotionSettings.readAnimatorDurationScale(context)
        }
        val contentObserver =
            object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) {
                    refreshScale()
                }
            }
        val registeredObserver =
            runCatching {
                    val uri = Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE)
                    if (uri != null) {
                        context.contentResolver.registerContentObserver(uri, false, contentObserver)
                        true
                    } else {
                        false
                    }
                }
                .getOrDefault(false)

        val lifecycleObserver = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshScale()
            }
        }
        lifecycleOwner.lifecycle.addObserver(lifecycleObserver)

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(lifecycleObserver)
            if (registeredObserver) {
                runCatching { context.contentResolver.unregisterContentObserver(contentObserver) }
            }
        }
    }

    return remember(animatorScale, reduceMotionPreferred) {
        FoodAppMotionConfig(
            animatorDurationScale = animatorScale,
            reduceMotionPreferred = reduceMotionPreferred,
        )
    }
}
