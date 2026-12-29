package com.example.foodapp.feature.favorite

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.foodapp.R
import com.example.foodapp.core.ui.VndFormatter
import com.example.foodapp.core.ui.components.EmptyStateView
import com.example.foodapp.core.ui.components.ErrorStateView
import com.example.foodapp.core.ui.components.FoodAppAnimatedSnackbarHost
import com.example.foodapp.core.ui.components.FoodAppBanner
import com.example.foodapp.core.ui.components.FoodAppScreenHeader
import com.example.foodapp.core.ui.components.FoodAsyncImage
import com.example.foodapp.core.ui.components.LoadingStateView
import com.example.foodapp.core.ui.components.pressScaleLayer
import com.example.foodapp.core.ui.components.rememberPressScaleState
import com.example.foodapp.core.ui.motion.FoodAppMotionConfig
import com.example.foodapp.core.ui.motion.FoodAppMotionDurations
import com.example.foodapp.core.ui.motion.FoodAppMotionSprings
import com.example.foodapp.core.ui.motion.LocalFoodAppMotion
import com.example.foodapp.core.ui.motion.LocalNavAnimatedVisibilityScope
import com.example.foodapp.core.ui.motion.LocalSharedTransitionScope
import com.example.foodapp.core.ui.motion.MotionSessionKey
import com.example.foodapp.core.ui.motion.MotionTransitionPlan
import com.example.foodapp.core.ui.motion.foodAppSharedFoodImage
import com.example.foodapp.core.ui.motion.resolveSessionTransitionPlan

@Composable
fun FavoritesRoute(
    onBackClick: () -> Unit,
    onOpenDetail: (foodId: String) -> Unit,
    onExploreMenu: () -> Unit,
    viewModel: FavoritesViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current

    LaunchedEffect(viewModel, resources) {
        viewModel.events.collect { event ->
            when (event) {
                is FavoritesEvent.Message -> {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(
                        message = resources.getString(event.messageResId),
                        duration = SnackbarDuration.Short,
                    )
                }
            }
        }
    }

    FavoritesScreen(
        uiState = uiState,
        snackbarHostState = snackbarHostState,
        onBackClick = onBackClick,
        onOpenDetail = onOpenDetail,
        onExploreMenu = onExploreMenu,
        onRemoveFavorite = viewModel::removeFavorite,
        onRetry = viewModel::retry,
    )
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun FavoritesScreen(
    uiState: FavoritesUiState,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    onBackClick: () -> Unit,
    onOpenDetail: (String) -> Unit,
    onExploreMenu: () -> Unit,
    onRemoveFavorite: (String) -> Unit,
    onRetry: () -> Unit,
) {
    val motionConfig = LocalFoodAppMotion.current
    val sharedTransitionScope = LocalSharedTransitionScope.current
    val animatedVisibilityScope = LocalNavAnimatedVisibilityScope.current
    val currentSessionKey =
        (uiState as? FavoritesUiState.Content)?.sessionKey ?: DEFAULT_FAVORITES_SESSION_KEY
    val previousSessionHolder = remember { arrayOf<MotionSessionKey?>(currentSessionKey) }
    val transitionPlan =
        resolveSessionTransitionPlan(
            previousSession = previousSessionHolder[0],
            currentSession = currentSessionKey,
            motionConfig = motionConfig,
        )
    SideEffect { previousSessionHolder[0] = currentSessionKey }

    val allowListAnimations = transitionPlan == MotionTransitionPlan.ANIMATE
    val itemFadeSpec =
        remember(motionConfig, allowListAnimations) {
            if (allowListAnimations) {
                motionConfig.tweenSpec<Float>(durationMillis = FoodAppMotionDurations.SELECTION_MS)
            } else {
                null
            }
        }
    val itemPlacementSpec =
        remember(motionConfig, allowListAnimations) {
            if (allowListAnimations) {
                motionConfig.springSpec<IntOffset>(FoodAppMotionSprings.Spatial)
            } else {
                null
            }
        }

    Scaffold(
        containerColor = colorResource(R.color.black2),
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal),
        snackbarHost = {
            FoodAppAnimatedSnackbarHost(hostState = snackbarHostState, motionConfig = motionConfig)
        },
        topBar = {
            FoodAppScreenHeader(
                title = stringResource(R.string.favorites_title),
                onBackClick = onBackClick,
            )
        },
    ) { innerPadding ->
        when (uiState) {
            FavoritesUiState.Loading -> {
                LoadingStateView(
                    modifier =
                        Modifier.fillMaxSize().padding(innerPadding).testTag("favorites_loading")
                )
            }

            is FavoritesUiState.Error -> {
                ErrorStateView(
                    message = stringResource(uiState.messageResId),
                    onRetry = onRetry,
                    modifier =
                        Modifier.fillMaxSize().padding(innerPadding).testTag("favorites_error"),
                )
            }

            FavoritesUiState.Empty -> {
                Column(
                    modifier =
                        Modifier.fillMaxSize()
                            .padding(innerPadding)
                            .padding(24.dp)
                            .testTag("favorites_empty"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    EmptyStateView(message = stringResource(R.string.favorites_empty))
                    Spacer(modifier = Modifier.height(16.dp))
                    Button(
                        onClick = onExploreMenu,
                        colors =
                            ButtonDefaults.buttonColors(
                                containerColor = colorResource(R.color.green),
                                contentColor = Color.White,
                            ),
                        shape = RoundedCornerShape(24.dp),
                        modifier = Modifier.testTag("favorites_explore_button"),
                    ) {
                        Text(
                            text = stringResource(R.string.favorites_explore_menu),
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }

            is FavoritesUiState.Content -> {
                // Keyed by sessionKey so account switches discard prior-account favorite cards in
                // 0ms without playing exit animations on old-account data (TC30).
                key(currentSessionKey) {
                    LazyColumn(
                        modifier =
                            Modifier.fillMaxSize()
                                .padding(innerPadding)
                                .navigationBarsPadding()
                                .testTag("favorites_list"),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (!uiState.isOnline) {
                            item(key = "offline_banner", contentType = "offline_banner") {
                                FoodAppBanner(
                                    message = stringResource(R.string.favorites_offline_banner),
                                    isError = true,
                                    modifier = Modifier.testTag("favorites_offline_banner"),
                                )
                            }
                        }

                        items(
                            items = uiState.activeItems,
                            key = { "fav_${it.food.id}" },
                            contentType = { "favorite_active_card" },
                        ) { item ->
                            FavoriteActiveFoodCard(
                                item = item,
                                isBusy = item.food.id in uiState.busyFoodIds,
                                motionConfig = motionConfig,
                                sharedTransitionScope = sharedTransitionScope,
                                animatedVisibilityScope = animatedVisibilityScope,
                                onClick = { onOpenDetail(item.food.id) },
                                onRemove = { onRemoveFavorite(item.food.id) },
                                modifier =
                                    Modifier.animateItem(
                                        fadeInSpec = itemFadeSpec,
                                        placementSpec = itemPlacementSpec,
                                        fadeOutSpec = itemFadeSpec,
                                    ),
                            )
                        }

                        if (uiState.unavailableItems.isNotEmpty()) {
                            item(key = "unavailable_header", contentType = "unavailable_header") {
                                Text(
                                    text = stringResource(R.string.favorites_unavailable_section),
                                    color = colorResource(R.color.orange),
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(top = 6.dp),
                                )
                            }
                            items(
                                items = uiState.unavailableItems,
                                key = { "unavail_${it.foodId}" },
                                contentType = { "favorite_unavailable_card" },
                            ) { unavailable ->
                                FavoriteUnavailableCard(
                                    item = unavailable,
                                    isBusy = unavailable.foodId in uiState.busyFoodIds,
                                    motionConfig = motionConfig,
                                    onRemove = { onRemoveFavorite(unavailable.foodId) },
                                    modifier =
                                        Modifier.animateItem(
                                            fadeInSpec = itemFadeSpec,
                                            placementSpec = itemPlacementSpec,
                                            fadeOutSpec = itemFadeSpec,
                                        ),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private val DEFAULT_FAVORITES_SESSION_KEY = MotionSessionKey(ownerKey = "", sessionGeneration = 0L)

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun FavoriteActiveFoodCard(
    item: FavoriteFoodItem,
    isBusy: Boolean,
    motionConfig: FoodAppMotionConfig,
    sharedTransitionScope: SharedTransitionScope? = null,
    animatedVisibilityScope: AnimatedVisibilityScope? = null,
    onClick: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val food = item.food
    val removeCd = stringResource(R.string.cd_favorite_remove)
    val cardInteraction = remember { MutableInteractionSource() }
    val cardPressScale =
        rememberPressScaleState(
            interactionSource = cardInteraction,
            motionConfig = motionConfig,
            pressedScale = 0.98f,
        )
    val removeInteraction = remember { MutableInteractionSource() }
    val removePressScale =
        rememberPressScaleState(
            interactionSource = removeInteraction,
            motionConfig = motionConfig,
            pressedScale = 0.86f,
        )
    val busyScale =
        animateFloatAsState(
            targetValue = if (isBusy && motionConfig.isMotionEnabled) 0.96f else 1f,
            animationSpec =
                motionConfig.tweenSpec(durationMillis = FoodAppMotionDurations.PRESS_FEEDBACK_MS),
            label = "fav_busy_scale_${food.id}",
        )
    val busyAlpha =
        animateFloatAsState(
            targetValue = if (isBusy) 0.62f else 1f,
            animationSpec =
                motionConfig.tweenSpec(durationMillis = FoodAppMotionDurations.PRESS_FEEDBACK_MS),
            label = "fav_busy_alpha_${food.id}",
        )

    Surface(
        color = colorResource(R.color.black3),
        shape = RoundedCornerShape(14.dp),
        modifier =
            modifier
                .fillMaxWidth()
                .graphicsLayer {
                    val s = cardPressScale.value * busyScale.value
                    scaleX = s
                    scaleY = s
                    alpha = busyAlpha.value
                }
                .testTag("favorite_card_${food.id}")
                .clickable(
                    interactionSource = cardInteraction,
                    indication = LocalIndication.current,
                    onClick = onClick,
                ),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            FoodAsyncImage(
                imagePath = food.imagePath,
                contentDescription = food.name,
                contentScale = ContentScale.Crop,
                modifier =
                    Modifier.size(84.dp)
                        .foodAppSharedFoodImage(
                            foodId = food.id,
                            imagePath = food.imagePath,
                            sharedTransitionScope = sharedTransitionScope,
                            animatedVisibilityScope = animatedVisibilityScope,
                            motionConfig = motionConfig,
                            deferUntilVisible = true,
                        )
                        .clip(RoundedCornerShape(10.dp)),
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = food.name,
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = VndFormatter.format(food.priceVnd),
                        color = colorResource(R.color.green),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    if (!food.isAvailable) {
                        Text(
                            text = stringResource(R.string.label_out_of_stock),
                            color = Color.Black,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier =
                                Modifier.background(
                                        colorResource(R.color.orange),
                                        RoundedCornerShape(50.dp),
                                    )
                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
            }

            Box(
                contentAlignment = Alignment.Center,
                modifier =
                    Modifier.size(48.dp)
                        .pressScaleLayer(removePressScale)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.08f))
                        .semantics(mergeDescendants = true) { contentDescription = removeCd }
                        .testTag("favorite_remove_btn_${food.id}")
                        .clickable(
                            interactionSource = removeInteraction,
                            indication = null,
                            enabled = !isBusy,
                            role = Role.Button,
                            onClick = onRemove,
                        ),
            ) {
                Icon(
                    imageVector = Icons.Filled.Favorite,
                    contentDescription = null,
                    tint = Color(0xFFFF5252),
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}

@Composable
private fun FavoriteUnavailableCard(
    item: UnavailableFavoriteItem,
    isBusy: Boolean,
    motionConfig: FoodAppMotionConfig,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val busyAlpha =
        animateFloatAsState(
            targetValue = if (isBusy) 0.6f else 1f,
            animationSpec =
                motionConfig.tweenSpec(durationMillis = FoodAppMotionDurations.PRESS_FEEDBACK_MS),
            label = "fav_unavail_alpha_${item.foodId}",
        )
    Surface(
        color = colorResource(R.color.black3).copy(alpha = 0.7f),
        shape = RoundedCornerShape(14.dp),
        modifier =
            modifier
                .fillMaxWidth()
                .graphicsLayer { alpha = busyAlpha.value }
                .testTag("favorite_unavailable_card_${item.foodId}"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = item.foodId,
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(R.string.favorites_unavailable_item_note),
                    color = Color.White.copy(alpha = 0.72f),
                    fontSize = 12.sp,
                )
            }
            TextButton(
                onClick = onRemove,
                enabled = !isBusy,
                modifier = Modifier.testTag("favorite_remove_unavailable_btn_${item.foodId}"),
            ) {
                Icon(
                    imageVector = Icons.Filled.Delete,
                    contentDescription = null,
                    tint = colorResource(R.color.orange),
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = stringResource(R.string.favorites_action_remove),
                    color = colorResource(R.color.orange),
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 4.dp),
                )
            }
        }
    }
}
