package com.example.foodapp.core.ui.motion

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onVisibilityChanged
import androidx.compose.ui.platform.LocalContext
import com.example.foodapp.core.ui.components.FoodAsyncImage
import com.example.foodapp.core.ui.components.foodImageSharedCacheKey
import com.example.foodapp.core.ui.components.isFoodImageInMemoryCache
import com.example.foodapp.data.mapper.FoodMenuMapper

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

/**
 * Distinguishes the exact visual surface that originated a food detail navigation so two cards for
 * the same [foodId] (for example, Home "Bán chạy" and Home "Món nổi bật") never share or collide on
 * the same shared-element key, and both forward and return transitions target the exact tapped
 * card.
 */
object FoodSharedImageOrigin {
    const val DEFAULT: String = "default"
    const val HOME_BEST_SELLING: String = "home_best_selling"
    const val HOME_FEATURED: String = "home_featured"
    const val SEARCH: String = "search"
    const val FAVORITES: String = "favorites"
    const val ITEM_LIST: String = "item_list"
    const val DETAIL_RECOMMENDED: String = "detail_recommended"
}

/**
 * Stable shared-element key uniquely identifying a food image by both [origin] surface and
 * [foodId].
 */
fun foodSharedImageKey(foodId: String, origin: String = FoodSharedImageOrigin.DEFAULT): String {
    val safeOrigin = origin.trim().ifBlank { FoodSharedImageOrigin.DEFAULT }
    return "food_image_${safeOrigin}_$foodId"
}

/**
 * Pure gate determining whether a food image is eligible to attach `Modifier.sharedElement`.
 *
 * Requires:
 * - Motion enabled (`MotionPolicy.FULL`)
 * - Both shared transition scopes present
 * - Non-blank [foodId] and validated non-null [safeImageUri]
 * - Coil image actually ready ([isImageReady] == `true`, never Loading/Error/placeholder)
 * - If [deferUntilVisible] is `true`, item currently visible in the viewport
 */
fun shouldEnableFoodSharedElement(
    motionConfig: FoodAppMotionConfig,
    hasSharedScopes: Boolean,
    foodId: String,
    safeImageUri: String?,
    isImageReady: Boolean,
    deferUntilVisible: Boolean,
    isVisibleInViewport: Boolean,
): Boolean {
    if (!motionConfig.isMotionEnabled) return false
    if (!hasSharedScopes) return false
    if (foodId.isBlank() || safeImageUri.isNullOrBlank()) return false
    if (!isImageReady) return false
    if (deferUntilVisible && !isVisibleInViewport) return false
    return true
}

@OptIn(ExperimentalSharedTransitionApi::class)
private val FoodSharedImageBoundsTransform = BoundsTransform { _, _ ->
    tween(
        durationMillis = FoodAppMotionDurations.SHARED_IMAGE_MS,
        easing = FoodAppMotionEasings.Standard,
    )
}

/**
 * Leaf composable combining [FoodAsyncImage] with Coil load-state-gated and origin-scoped shared
 * element transitions.
 *
 * Isolates both viewport visibility (`Modifier.onVisibilityChanged`) and Coil readiness state
 * inside this small leaf scope so parent cards and lazy grids do not recompose when images finish
 * loading or enter/exit the viewport during Home scrolling.
 * - On source cards (`isDestination = false`), sets Coil `memoryCacheKey` to the normalized URI
 *   cache key and only attaches `Modifier.sharedElement` once Coil reports `State.Success` (or
 *   memory-cache hit) AND the card is visible in the viewport.
 * - On destination hero (`isDestination = true`), sets Coil `placeholderMemoryCacheKey` to the same
 *   URI cache key (per Android Shared Element + Coil guidance) so frame 0 renders the
 *   already-loaded source bitmap without flashing `ic_food_placeholder`, and disables
 *   `Modifier.sharedElement` immediately if the image is missing, uncached/loading, or fails
 *   (`State.Error`).
 * - When motion is `REDUCED`/`OFF`, scopes are missing, or the URI is invalid/blank, renders
 *   [FoodAsyncImage] directly with zero extra state or shared-element overhead.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun FoodSharedAsyncImage(
    foodId: String,
    imagePath: String?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    afterSharedModifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    origin: String = FoodSharedImageOrigin.DEFAULT,
    sharedTransitionScope: SharedTransitionScope? = null,
    animatedVisibilityScope: AnimatedVisibilityScope? = null,
    motionConfig: FoodAppMotionConfig = LocalFoodAppMotion.current,
    deferUntilVisible: Boolean = false,
    isDestination: Boolean = false,
    onSharedElementStateChanged: ((key: String, active: Boolean) -> Unit)? = null,
) {
    val safeUri = remember(imagePath) { FoodMenuMapper.normalizeSafeImagePath(imagePath) }
    val sharedKey =
        remember(foodId, origin) { foodSharedImageKey(foodId = foodId, origin = origin) }
    val cacheKey = remember(safeUri) { safeUri?.let(::foodImageSharedCacheKey) }
    val hasScopes = sharedTransitionScope != null && animatedVisibilityScope != null

    if (
        !motionConfig.isMotionEnabled ||
            !hasScopes ||
            foodId.isBlank() ||
            safeUri == null ||
            cacheKey == null
    ) {
        if (onSharedElementStateChanged != null) {
            SideEffect { onSharedElementStateChanged(sharedKey, false) }
        }
        FoodAsyncImage(
            imagePath = imagePath,
            contentDescription = contentDescription,
            contentScale = contentScale,
            modifier = modifier.then(afterSharedModifier),
        )
        return
    }

    val context = LocalContext.current
    var isImageReady by
        remember(sharedKey, safeUri) { mutableStateOf(isFoodImageInMemoryCache(context, cacheKey)) }
    var isVisibleInViewport by remember(sharedKey) { mutableStateOf(!deferUntilVisible) }

    val sharedActive =
        shouldEnableFoodSharedElement(
            motionConfig = motionConfig,
            hasSharedScopes = true,
            foodId = foodId,
            safeImageUri = safeUri,
            isImageReady = isImageReady,
            deferUntilVisible = deferUntilVisible,
            isVisibleInViewport = isVisibleInViewport,
        )

    if (onSharedElementStateChanged != null) {
        SideEffect { onSharedElementStateChanged(sharedKey, sharedActive) }
    }

    val visibilityModifier =
        if (deferUntilVisible) {
            Modifier.onVisibilityChanged(minFractionVisible = 0.001f) { visible ->
                isVisibleInViewport = visible
            }
        } else {
            Modifier
        }

    val sharedModifier =
        if (sharedActive) {
            with(sharedTransitionScope) {
                Modifier.sharedElement(
                    sharedContentState = rememberSharedContentState(key = sharedKey),
                    animatedVisibilityScope = animatedVisibilityScope,
                    boundsTransform = FoodSharedImageBoundsTransform,
                )
            }
        } else {
            Modifier
        }

    FoodAsyncImage(
        imagePath = imagePath,
        contentDescription = contentDescription,
        contentScale = contentScale,
        memoryCacheKey = if (!isDestination) cacheKey else null,
        placeholderMemoryCacheKey = if (isDestination) cacheKey else null,
        disableCrossfade = isDestination,
        onImageReadyChanged = { ready -> isImageReady = ready },
        modifier = modifier.then(visibilityModifier).then(sharedModifier).then(afterSharedModifier),
    )
}

/**
 * Low-level shared-element modifier guarded by an explicit [isImageReady] signal.
 *
 * Prefer [FoodSharedAsyncImage] whenever displaying a Coil image so readiness is tracked
 * automatically from Coil's `AsyncImage` state without recomposing parent cards.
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
    origin: String = FoodSharedImageOrigin.DEFAULT,
    isImageReady: Boolean = true,
): Modifier {
    val safeUri = remember(imagePath) { FoodMenuMapper.normalizeSafeImagePath(imagePath) }
    val hasScopes = sharedTransitionScope != null && animatedVisibilityScope != null
    if (
        !shouldEnableFoodSharedElement(
            motionConfig = motionConfig,
            hasSharedScopes = hasScopes,
            foodId = foodId,
            safeImageUri = safeUri,
            isImageReady = isImageReady,
            deferUntilVisible = false,
            isVisibleInViewport = true,
        )
    ) {
        return this
    }

    val sharedKey = foodSharedImageKey(foodId = foodId, origin = origin)
    if (deferUntilVisible) {
        var isVisibleInViewport by remember(sharedKey) { mutableStateOf(false) }
        val visibilityModifier =
            Modifier.onVisibilityChanged(minFractionVisible = 0.001f) { visible ->
                isVisibleInViewport = visible
            }
        if (!isVisibleInViewport) {
            return this.then(visibilityModifier)
        }
        return with(sharedTransitionScope!!) {
            this@foodAppSharedFoodImage.then(visibilityModifier)
                .sharedElement(
                    sharedContentState = rememberSharedContentState(key = sharedKey),
                    animatedVisibilityScope = animatedVisibilityScope!!,
                    boundsTransform = FoodSharedImageBoundsTransform,
                )
        }
    }

    return with(sharedTransitionScope!!) {
        this@foodAppSharedFoodImage.sharedElement(
            sharedContentState = rememberSharedContentState(key = sharedKey),
            animatedVisibilityScope = animatedVisibilityScope!!,
            boundsTransform = FoodSharedImageBoundsTransform,
        )
    }
}
