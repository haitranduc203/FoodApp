package com.example.foodapp.feature.fooddetail

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.constraintlayout.compose.ConstraintLayout
import com.example.foodapp.R
import com.example.foodapp.core.ui.components.CartBadgeBox
import com.example.foodapp.core.ui.components.FoodAsyncImage
import com.example.foodapp.core.ui.components.foodAppFavoriteBounce
import com.example.foodapp.core.ui.components.foodAppPressScale
import com.example.foodapp.core.ui.motion.FoodAppMotionConfig
import com.example.foodapp.core.ui.motion.FoodAppMotionDurations
import com.example.foodapp.core.ui.motion.FoodAppMotionSprings
import com.example.foodapp.core.ui.motion.LocalFoodAppMotion
import com.example.foodapp.core.ui.motion.foodAppSharedFoodImage
import com.example.foodapp.domain.model.Food

private val HeroImageShape = RoundedCornerShape(bottomStart = 30.dp, bottomEnd = 30.dp)
private val FavoriteActiveTint = Color(0xFFFF5252)

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun HeaderSection(
    item: Food,
    onBackClick: () -> Unit = {},
    cartBadgeCount: Int = 0,
    onOpenCart: () -> Unit = {},
    isFavorite: Boolean = false,
    isFavoriteBusy: Boolean = false,
    onFavoriteClick: () -> Unit = {},
    scrollOffsetProvider: () -> Int = { 0 },
    motionConfig: FoodAppMotionConfig = LocalFoodAppMotion.current,
    sharedTransitionScope: SharedTransitionScope? = null,
    animatedVisibilityScope: AnimatedVisibilityScope? = null,
    onHeroBoundsPlaced: ((Rect) -> Unit)? = null,
    onCartBoundsPlaced: ((Rect, Boolean) -> Unit)? = null,
) {
    ConstraintLayout(modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
        val (back, favBtn, cartBtn, mainImage, arc) = createRefs()
        Box(
            modifier =
                Modifier.fillMaxWidth()
                    .height(380.dp)
                    .clip(HeroImageShape)
                    .onPlaced { coords ->
                        if (coords.isAttached) {
                            onHeroBoundsPlaced?.invoke(coords.boundsInRoot())
                        }
                    }
                    .testTag("detail_hero_image")
                    .constrainAs(mainImage) {
                        top.linkTo(parent.top)
                        start.linkTo(parent.start)
                        end.linkTo(parent.end)
                    }
        ) {
            FoodAsyncImage(
                imagePath = item.imagePath,
                contentDescription = item.name,
                contentScale = ContentScale.Crop,
                modifier =
                    Modifier.fillMaxSize()
                        .foodAppSharedFoodImage(
                            foodId = item.id,
                            imagePath = item.imagePath,
                            sharedTransitionScope = sharedTransitionScope,
                            animatedVisibilityScope = animatedVisibilityScope,
                            motionConfig = motionConfig,
                            deferUntilVisible = false,
                        )
                        .graphicsLayer {
                            if (motionConfig.isMotionEnabled) {
                                val dy = scrollOffsetProvider().coerceIn(0, 600)
                                translationY = dy * 0.25f
                            }
                        },
            )
        }

        BackButton(
            onClick = onBackClick,
            motionConfig = motionConfig,
            modifier =
                Modifier.constrainAs(back) {
                    top.linkTo(parent.top)
                    start.linkTo(parent.start)
                },
        )
        DetailFavoriteButton(
            foodId = item.id,
            isFavorite = isFavorite,
            isFavoriteBusy = isFavoriteBusy,
            motionConfig = motionConfig,
            onClick = onFavoriteClick,
            modifier =
                Modifier.constrainAs(favBtn) {
                    top.linkTo(parent.top)
                    end.linkTo(cartBtn.start)
                },
        )
        DetailCartButton(
            cartBadgeCount = cartBadgeCount,
            motionConfig = motionConfig,
            onClick = onOpenCart,
            onCartBoundsPlaced = onCartBoundsPlaced,
            modifier =
                Modifier.constrainAs(cartBtn) {
                    top.linkTo(parent.top)
                    end.linkTo(parent.end)
                },
        )

        Image(
            painter = painterResource(R.drawable.arc),
            contentDescription = null,
            modifier =
                Modifier.constrainAs(arc) {
                    bottom.linkTo(parent.bottom)
                    start.linkTo(parent.start)
                    end.linkTo(parent.end)
                },
        )
    }
}

@Composable
private fun BackButton(
    onClick: () -> Unit,
    motionConfig: FoodAppMotionConfig,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val backCd = stringResource(R.string.cd_back)
    Box(
        contentAlignment = Alignment.Center,
        modifier =
            modifier
                .padding(start = 16.dp, top = 48.dp)
                .size(48.dp)
                .foodAppPressScale(
                    interactionSource = interactionSource,
                    motionConfig = motionConfig,
                    pressedScale = 0.90f,
                )
                .semantics(mergeDescendants = true) { contentDescription = backCd }
                .clickable(
                    interactionSource = interactionSource,
                    indication = LocalIndication.current,
                    role = Role.Button,
                    onClick = onClick,
                ),
    ) {
        Image(painter = painterResource(R.drawable.back), contentDescription = null)
    }
}

@Composable
private fun DetailFavoriteButton(
    foodId: String,
    isFavorite: Boolean,
    isFavoriteBusy: Boolean,
    motionConfig: FoodAppMotionConfig,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val description =
        stringResource(if (isFavorite) R.string.cd_favorite_remove else R.string.cd_favorite_add)
    val interactionSource = remember { MutableInteractionSource() }
    val iconTint by
        animateColorAsState(
            targetValue = if (isFavorite) FavoriteActiveTint else Color.White,
            animationSpec =
                motionConfig.tweenSpec(durationMillis = FoodAppMotionDurations.SELECTION_MS),
            label = "detail_fav_tint",
        )
    Box(
        contentAlignment = Alignment.Center,
        modifier =
            modifier
                .padding(end = 6.dp, top = 48.dp)
                .size(48.dp)
                .foodAppPressScale(
                    interactionSource = interactionSource,
                    motionConfig = motionConfig,
                    pressedScale = 0.86f,
                )
                .semantics(mergeDescendants = true) { contentDescription = description }
                .testTag("detail_favorite_button")
                .clickable(
                    interactionSource = interactionSource,
                    indication = LocalIndication.current,
                    enabled = !isFavoriteBusy,
                    role = Role.Button,
                    onClick = onClick,
                ),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier =
                Modifier.size(40.dp)
                    .background(
                        color = colorResource(R.color.black3).copy(alpha = 0.88f),
                        shape = CircleShape,
                    ),
        ) {
            Icon(
                imageVector =
                    if (isFavorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                contentDescription = null,
                tint = iconTint,
                modifier =
                    Modifier.size(22.dp)
                        .foodAppFavoriteBounce(
                            itemId = foodId,
                            isFavorite = isFavorite,
                            motionConfig = motionConfig,
                        ),
            )
        }
    }
}

@Composable
private fun DetailCartButton(
    cartBadgeCount: Int,
    motionConfig: FoodAppMotionConfig,
    onClick: () -> Unit,
    onCartBoundsPlaced: ((Rect, Boolean) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val cartDescription =
        if (cartBadgeCount > 0) {
            stringResource(R.string.cd_cart_with_count, cartBadgeCount)
        } else {
            stringResource(R.string.cd_cart_empty)
        }
    val interactionSource = remember { MutableInteractionSource() }
    val badgePopScale = remember { Animatable(1f) }
    var lastObservedCount by remember { mutableIntStateOf(cartBadgeCount) }

    LaunchedEffect(cartBadgeCount, motionConfig.isMotionEnabled) {
        val increased = cartBadgeCount > lastObservedCount && lastObservedCount >= 0
        lastObservedCount = cartBadgeCount
        if (increased && motionConfig.isMotionEnabled) {
            try {
                badgePopScale.snapTo(1.22f)
                badgePopScale.animateTo(
                    targetValue = 1f,
                    animationSpec = motionConfig.springSpec(FoodAppMotionSprings.SubtleBounce),
                )
            } finally {
                if (badgePopScale.value != 1f) {
                    badgePopScale.snapTo(1f)
                }
            }
        } else if (badgePopScale.value != 1f) {
            badgePopScale.snapTo(1f)
        }
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier =
            modifier
                .padding(end = 16.dp, top = 48.dp)
                .size(48.dp)
                .onPlaced { coords ->
                    val rect = coords.boundsInRoot()
                    val visible = coords.isAttached && rect.width > 0f && rect.height > 0f
                    onCartBoundsPlaced?.invoke(rect, visible)
                }
                .foodAppPressScale(
                    interactionSource = interactionSource,
                    motionConfig = motionConfig,
                    pressedScale = 0.90f,
                )
                .graphicsLayer {
                    val s = badgePopScale.value
                    scaleX = s
                    scaleY = s
                }
                .semantics(mergeDescendants = true) { contentDescription = cartDescription }
                .testTag("detail_cart_button")
                .clickable(
                    interactionSource = interactionSource,
                    indication = LocalIndication.current,
                    role = Role.Button,
                    onClick = onClick,
                ),
    ) {
        CartBadgeBox(totalQuantity = cartBadgeCount) {
            Box(
                contentAlignment = Alignment.Center,
                modifier =
                    Modifier.size(40.dp)
                        .background(
                            color = colorResource(R.color.black3).copy(alpha = 0.88f),
                            shape = CircleShape,
                        ),
            ) {
                Image(
                    painter = painterResource(R.drawable.btn_2),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}
