package com.example.foodapp.core.ui.motion

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onVisibilityChanged

/**
 * Optional [SharedTransitionScope] provided once at the customer navigation root.
 *
 * Screens resolve this CompositionLocal once at the screen level and pass it down to lazy items so
 * individual cards never query CompositionLocals during scrolling.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
val LocalSharedTransitionScope = compositionLocalOf<SharedTransitionScope?> { null }

/** Optional destination [AnimatedVisibilityScope] provided by `NavHost` composable entries. */
val LocalNavAnimatedVisibilityScope = compositionLocalOf<AnimatedVisibilityScope?> { null }

/** Stable shared-element key for a food image identified strictly by [foodId]. */
fun foodSharedImageKey(foodId: String): String = "food_image_$foodId"

@OptIn(ExperimentalSharedTransitionApi::class)
private val FoodSharedImageBoundsTransform = BoundsTransform { _, _ ->
    tween(
        durationMillis = FoodAppMotionDurations.SHARED_IMAGE_MS,
        easing = FoodAppMotionEasings.Standard,
    )
}

/**
 * Attaches a shared-element transition to a food image by [foodId] when:
 * - Motion is enabled (`MotionPolicy.FULL`)
 * - Both [sharedTransitionScope] and [animatedVisibilityScope] are available
 * - [foodId] and [imagePath] are non-blank (otherwise falls back cleanly to NavHost fade)
 *
 * When [deferUntilVisible] is `true` (used inside `LazyColumn` / `LazyVerticalGrid` / `LazyRow`),
 * defers attaching `Modifier.sharedElement` until the item enters the visible viewport via
 * [Modifier.onVisibilityChanged] so pre-fetched offscreen cards incur zero shared-element overhead.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.foodAppSharedFoodImage(
    foodId: String,
    imagePath: String,
    sharedTransitionScope: SharedTransitionScope?,
    animatedVisibilityScope: AnimatedVisibilityScope?,
    motionConfig: FoodAppMotionConfig,
    deferUntilVisible: Boolean = false,
): Modifier {
    if (
        !motionConfig.isMotionEnabled ||
            sharedTransitionScope == null ||
            animatedVisibilityScope == null ||
            foodId.isBlank() ||
            imagePath.isBlank()
    ) {
        return this
    }

    if (deferUntilVisible) {
        var isVisibleInViewport by remember(foodId) { mutableStateOf(false) }
        val visibilityModifier =
            Modifier.onVisibilityChanged(minFractionVisible = 0.001f) { visible ->
                isVisibleInViewport = visible
            }
        if (!isVisibleInViewport) {
            return this.then(visibilityModifier)
        }
        return with(sharedTransitionScope) {
            this@foodAppSharedFoodImage.then(visibilityModifier)
                .sharedElement(
                    sharedContentState =
                        rememberSharedContentState(key = foodSharedImageKey(foodId)),
                    animatedVisibilityScope = animatedVisibilityScope,
                    boundsTransform = FoodSharedImageBoundsTransform,
                )
        }
    }

    return with(sharedTransitionScope) {
        this@foodAppSharedFoodImage.sharedElement(
            sharedContentState = rememberSharedContentState(key = foodSharedImageKey(foodId)),
            animatedVisibilityScope = animatedVisibilityScope,
            boundsTransform = FoodSharedImageBoundsTransform,
        )
    }
}
