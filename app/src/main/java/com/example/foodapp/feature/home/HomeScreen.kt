package com.example.foodapp.feature.home

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items as lazyRowItems
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.foodapp.R
import com.example.foodapp.core.ui.StoreSettingsUiState
import com.example.foodapp.core.ui.UiState
import com.example.foodapp.core.ui.VndFormatter
import com.example.foodapp.core.ui.components.EmptyStateView
import com.example.foodapp.core.ui.components.ErrorStateView
import com.example.foodapp.core.ui.components.FoodAppAnimatedSnackbarHost
import com.example.foodapp.core.ui.components.MenuSyncBanner
import com.example.foodapp.core.ui.components.foodAppPressScale
import com.example.foodapp.core.ui.components.foodAppShimmer
import com.example.foodapp.core.ui.components.rememberShimmerProgress
import com.example.foodapp.core.ui.motion.FoodAppMotionConfig
import com.example.foodapp.core.ui.motion.FoodAppMotionDurations
import com.example.foodapp.core.ui.motion.FoodAppMotionSprings
import com.example.foodapp.core.ui.motion.FoodSharedAsyncImage
import com.example.foodapp.core.ui.motion.FoodSharedImageOrigin
import com.example.foodapp.core.ui.motion.LocalFoodAppMotion
import com.example.foodapp.core.ui.motion.LocalNavAnimatedVisibilityScope
import com.example.foodapp.core.ui.motion.LocalSharedTransitionScope
import com.example.foodapp.core.ui.theme.FoodAppTheme
import com.example.foodapp.domain.model.BestSellingFoodItem
import com.example.foodapp.domain.model.Category
import com.example.foodapp.domain.model.Food
import com.example.foodapp.domain.model.MenuSyncState
import com.example.foodapp.domain.model.StoreSettings
import kotlin.math.abs
import kotlinx.coroutines.launch

@Composable
fun HomeRoute(
    onOpenItems: (id: String, title: String) -> Unit,
    onOpenDetail: (foodId: String) -> Unit,
    onOpenDetailFromOrigin: ((foodId: String, origin: String) -> Unit)? = null,
    selectedBottomTab: String = BOTTOM_NAV_HOME,
    onOpenSearch: () -> Unit = {},
    onOpenCart: () -> Unit = {},
    onOpenFavorites: () -> Unit = {},
    onOpenOrders: () -> Unit = {},
    onOpenProfile: () -> Unit = {},
    unreadNotificationCount: Int = 0,
    onOpenNotifications: () -> Unit = {},
    onRequireLoginForFavorite: () -> Unit = {},
    viewModel: HomeViewModel = hiltViewModel(),
) {
    val storeSettingsState by viewModel.storeSettingsState.collectAsStateWithLifecycle()
    val menuSyncState by viewModel.menuSyncState.collectAsStateWithLifecycle()
    val categoriesState by viewModel.categoriesState.collectAsStateWithLifecycle()
    val featuredFoodsState by viewModel.featuredFoodsState.collectAsStateWithLifecycle()
    val bestSellingFoods by viewModel.bestSellingFoodsState.collectAsStateWithLifecycle()
    val cartBadgeCount by viewModel.cartBadgeCount.collectAsStateWithLifecycle()
    val favoriteFoodIds by viewModel.favoriteFoodIds.collectAsStateWithLifecycle()
    val busyFavoriteFoodIds by viewModel.busyFavoriteFoodIds.collectAsStateWithLifecycle()
    val isRefreshing by viewModel.isRefreshing.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current

    LaunchedEffect(viewModel, resources) {
        viewModel.events.collect { event ->
            when (event) {
                HomeEvent.RequireLoginForFavorite -> onRequireLoginForFavorite()
                is HomeEvent.Message -> {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(
                        message = resources.getString(event.messageResId),
                        duration = SnackbarDuration.Short,
                    )
                }
            }
        }
    }

    HomeScreen(
        storeSettingsState = storeSettingsState,
        categoriesState = categoriesState,
        featuredFoodsState = featuredFoodsState,
        bestSellingFoods = bestSellingFoods,
        selectedBottomTab = selectedBottomTab,
        onOpenItems = onOpenItems,
        onOpenDetail = onOpenDetail,
        onOpenDetailFromOrigin = onOpenDetailFromOrigin,
        onOpenSearch = onOpenSearch,
        onOpenCart = onOpenCart,
        onOpenFavorites = onOpenFavorites,
        onOpenOrders = onOpenOrders,
        onOpenProfile = onOpenProfile,
        unreadNotificationCount = unreadNotificationCount,
        onOpenNotifications = onOpenNotifications,
        cartBadgeCount = cartBadgeCount,
        favoriteFoodIds = favoriteFoodIds,
        busyFavoriteFoodIds = busyFavoriteFoodIds,
        onToggleFavorite = viewModel::toggleFavorite,
        onRetryCategories = viewModel::retryCategories,
        onRetryFeaturedFoods = viewModel::retryFeaturedFoods,
        onRetryStoreSettings = viewModel::retryStoreSettings,
        menuSyncState = menuSyncState,
        onRetryMenuSync = viewModel::retryMenuSync,
        isRefreshing = isRefreshing,
        onRefreshHome = viewModel::refreshHome,
        snackbarHostState = snackbarHostState,
    )
}

/**
 * Pure refresh-cache state machine for Home lists (`categories` and `featuredFoods`).
 *
 * Keeps previously displayed valid content visible ONLY when transitioning directly from
 * [UiState.Success] into [UiState.Loading] (e.g., pull-to-refresh or realtime re-sync). Receiving
 * [UiState.Empty] or [UiState.Error] clears the cache immediately so subsequent [UiState.Loading]
 * transitions show a clean skeleton and NEVER resurrect removed/hidden items.
 */
internal class HomeRefreshCache<T> {
    private var lastSuccessData: List<T>? = null

    fun resolve(state: UiState<List<T>>): UiState<List<T>> =
        when (state) {
            is UiState.Success -> {
                lastSuccessData = state.data
                state
            }
            is UiState.Empty,
            is UiState.Error -> {
                lastSuccessData = null
                state
            }
            is UiState.Loading -> {
                val cached = lastSuccessData
                if (cached != null) UiState.Success(cached) else state
            }
        }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalSharedTransitionApi::class)
@Composable
fun HomeScreen(
    storeSettingsState: StoreSettingsUiState,
    categoriesState: UiState<List<Category>>,
    featuredFoodsState: UiState<List<Food>>,
    onOpenItems: (id: String, title: String) -> Unit,
    onOpenDetail: (foodId: String) -> Unit,
    onRetryCategories: () -> Unit,
    onRetryFeaturedFoods: () -> Unit,
    onRetryStoreSettings: () -> Unit,
    onOpenDetailFromOrigin: ((foodId: String, origin: String) -> Unit)? = null,
    selectedBottomTab: String = BOTTOM_NAV_HOME,
    onOpenSearch: () -> Unit = {},
    onOpenCart: () -> Unit = {},
    onOpenFavorites: () -> Unit = {},
    onOpenOrders: () -> Unit = {},
    onOpenProfile: () -> Unit = {},
    unreadNotificationCount: Int = 0,
    onOpenNotifications: () -> Unit = {},
    cartBadgeCount: Int = 0,
    favoriteFoodIds: Set<String> = emptySet(),
    busyFavoriteFoodIds: Set<String> = emptySet(),
    onToggleFavorite: ((String) -> Unit)? = null,
    menuSyncState: MenuSyncState = MenuSyncState.Verified(0L),
    onRetryMenuSync: () -> Unit = {},
    bestSellingFoods: List<BestSellingFoodItem> = emptyList(),
    isRefreshing: Boolean = false,
    onRefreshHome: () -> Unit = onRetryMenuSync,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
) {
    val motionConfig = LocalFoodAppMotion.current
    val sharedTransitionScope = LocalSharedTransitionScope.current
    val animatedVisibilityScope = LocalNavAnimatedVisibilityScope.current

    // Hoist frequently-used colors, painters, and strings once at screen level to avoid repeated
    // CompositionLocal / Resources lookups inside every LazyVerticalGrid / LazyRow item.
    val screenBgColor = colorResource(R.color.black2)
    val cardBgColor = colorResource(R.color.black3)
    val textColor = colorResource(R.color.white)
    val greenColor = colorResource(R.color.green)
    val orangeColor = colorResource(R.color.orange)
    val starPainter = painterResource(R.drawable.star)
    val timePainter = painterResource(R.drawable.time)
    val favAddCd = stringResource(R.string.cd_favorite_add)
    val favRemoveCd = stringResource(R.string.cd_favorite_remove)

    // Keep previously displayed content ONLY when refreshing directly from Success; Empty/Error
    // invalidates the cache immediately so removed items are never resurrected on subsequent
    // Loading.
    val categoriesCache = remember { HomeRefreshCache<Category>() }
    val featuredFoodsCache = remember { HomeRefreshCache<Food>() }
    val effectiveCategoriesState = categoriesCache.resolve(categoriesState)
    val effectiveFeaturedFoodsState = featuredFoodsCache.resolve(featuredFoodsState)

    val needsSkeleton =
        effectiveCategoriesState is UiState.Loading ||
            effectiveFeaturedFoodsState is UiState.Loading
    val shimmerProgress =
        if (needsSkeleton) {
            rememberShimmerProgress(motionConfig)
        } else {
            null
        }

    var selectedQuickCategoryId by rememberSaveable { mutableStateOf<String?>(null) }
    val availableCategories = (effectiveCategoriesState as? UiState.Success)?.data.orEmpty()
    val activeQuickCategoryId =
        selectedQuickCategoryId?.takeIf { id -> availableCategories.any { it.id == id } }

    val displayedFeaturedFoods =
        remember(effectiveFeaturedFoodsState, activeQuickCategoryId) {
            val allFoods = (effectiveFeaturedFoodsState as? UiState.Success)?.data.orEmpty()
            if (activeQuickCategoryId == null) {
                allFoods
            } else {
                allFoods.filter { it.categoryId == activeQuickCategoryId }
            }
        }

    val itemFadeSpec =
        remember(motionConfig) {
            if (motionConfig.isMotionEnabled) {
                motionConfig.tweenSpec<Float>(
                    durationMillis = FoodAppMotionDurations.CONTENT_TRANSITION_MS
                )
            } else {
                null
            }
        }
    val itemPlacementSpec =
        remember(motionConfig) {
            if (motionConfig.isMotionEnabled) {
                motionConfig.springSpec<IntOffset>(FoodAppMotionSprings.Spatial)
            } else {
                null
            }
        }

    Scaffold(
        containerColor = screenBgColor,
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal),
        snackbarHost = {
            FoodAppAnimatedSnackbarHost(hostState = snackbarHostState, motionConfig = motionConfig)
        },
        bottomBar = {
            MyBottomBar(
                cartBadgeCount = cartBadgeCount,
                selectedItemId = selectedBottomTab,
                onOpenCart = onOpenCart,
                onOpenFavorites = onOpenFavorites,
                onOpenOrders = onOpenOrders,
                onOpenProfile = onOpenProfile,
            )
        },
    ) { paddingValues ->
        PullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = onRefreshHome,
            modifier =
                Modifier.fillMaxSize()
                    .background(screenBgColor)
                    .padding(paddingValues)
                    .testTag("home_pull_refresh_box"),
        ) {
            val openDetailForOrigin: (String, String) -> Unit = { foodId, origin ->
                if (onOpenDetailFromOrigin != null) {
                    onOpenDetailFromOrigin(foodId, origin)
                } else {
                    onOpenDetail(foodId)
                }
            }

            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier.fillMaxSize().testTag("home_content_grid"),
                contentPadding = PaddingValues(8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item(key = "top_bar", span = { GridItemSpan(2) }, contentType = "top_bar") {
                    TopBar(
                        storeSettingsState = storeSettingsState,
                        onRetryStoreSettings = onRetryStoreSettings,
                        onOpenProfile = onOpenProfile,
                        unreadNotificationCount = unreadNotificationCount,
                        onOpenNotifications = onOpenNotifications,
                        onOpenSearch = onOpenSearch,
                        motionConfig = motionConfig,
                    )
                }
                if (
                    menuSyncState !is MenuSyncState.Verified &&
                        (effectiveCategoriesState is UiState.Success ||
                            effectiveFeaturedFoodsState is UiState.Success)
                ) {
                    item(
                        key = "menu_sync_banner",
                        span = { GridItemSpan(2) },
                        contentType = "menu_sync_banner",
                    ) {
                        MenuSyncBanner(
                            menuSyncState = menuSyncState,
                            onRetry = onRetryMenuSync,
                            modifier = Modifier.padding(horizontal = 8.dp),
                        )
                    }
                }
                item(
                    key = "promo_banner",
                    span = { GridItemSpan(2) },
                    contentType = "promo_banner",
                ) {
                    HomePromoBannerCarousel(
                        storeSettingsState = storeSettingsState,
                        greenColor = greenColor,
                        orangeColor = orangeColor,
                        motionConfig = motionConfig,
                    )
                }
                item(key = "categories", span = { GridItemSpan(2) }, contentType = "categories") {
                    CategorySection(
                        categoriesState = effectiveCategoriesState,
                        onCategoryClick = { category -> onOpenItems(category.id, category.name) },
                        onRetry = onRetryCategories,
                        highlightedCategoryId = activeQuickCategoryId,
                        motionConfig = motionConfig,
                        shimmerProgress = shimmerProgress,
                    )
                }
                if (bestSellingFoods.isNotEmpty()) {
                    item(
                        key = "best_selling_section",
                        span = { GridItemSpan(2) },
                        contentType = "best_selling_section",
                    ) {
                        HomeBestSellingSection(
                            items = bestSellingFoods,
                            cardBgColor = cardBgColor,
                            greenColor = greenColor,
                            orangeColor = orangeColor,
                            motionConfig = motionConfig,
                            sharedTransitionScope = sharedTransitionScope,
                            animatedVisibilityScope = animatedVisibilityScope,
                            onOpenDetail = { foodId ->
                                openDetailForOrigin(foodId, FoodSharedImageOrigin.HOME_BEST_SELLING)
                            },
                        )
                    }
                }
                item(
                    key = "foods_header",
                    span = { GridItemSpan(2) },
                    contentType = "section_header",
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.home_featured_title),
                            color = textColor,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(start = 8.dp),
                        )
                        if (
                            availableCategories.size > 1 &&
                                effectiveFeaturedFoodsState is UiState.Success
                        ) {
                            HomeQuickCategoryFilterRow(
                                categories = availableCategories,
                                selectedCategoryId = activeQuickCategoryId,
                                greenColor = greenColor,
                                baseColor = cardBgColor,
                                onSelectCategory = { selectedQuickCategoryId = it },
                            )
                        }
                    }
                }

                when (effectiveFeaturedFoodsState) {
                    is UiState.Loading -> {
                        item(
                            key = "featured_foods_loading",
                            span = { GridItemSpan(2) },
                            contentType = "loading_state",
                        ) {
                            val progress = shimmerProgress ?: rememberShimmerProgress(motionConfig)
                            HomeFoodsGridSkeleton(
                                shimmerProgress = progress,
                                motionEnabled = motionConfig.isMotionEnabled,
                            )
                        }
                    }

                    is UiState.Empty -> {
                        item(
                            key = "featured_foods_empty",
                            span = { GridItemSpan(2) },
                            contentType = "empty_state",
                        ) {
                            EmptyStateView(
                                message = stringResource(R.string.empty_featured_foods),
                                modifier = Modifier.fillMaxWidth().height(160.dp),
                            )
                        }
                    }

                    is UiState.Error -> {
                        item(
                            key = "featured_foods_error",
                            span = { GridItemSpan(2) },
                            contentType = "error_state",
                        ) {
                            ErrorStateView(
                                message = stringResource(effectiveFeaturedFoodsState.messageResId),
                                onRetry = onRetryFeaturedFoods,
                                modifier = Modifier.fillMaxWidth().height(180.dp),
                            )
                        }
                    }

                    is UiState.Success -> {
                        if (displayedFeaturedFoods.isEmpty()) {
                            item(
                                key = "featured_foods_filtered_empty",
                                span = { GridItemSpan(2) },
                                contentType = "empty_state",
                            ) {
                                EmptyStateView(
                                    message = stringResource(R.string.empty_category_foods),
                                    modifier = Modifier.fillMaxWidth().height(140.dp),
                                )
                            }
                        } else {
                            items(
                                items = displayedFeaturedFoods,
                                key = { food -> food.id },
                                contentType = { "food_grid_item" },
                            ) { food ->
                                FoodItemCardGrid(
                                    item = food,
                                    onClick = {
                                        openDetailForOrigin(
                                            food.id,
                                            FoodSharedImageOrigin.HOME_FEATURED,
                                        )
                                    },
                                    isFavorite = food.id in favoriteFoodIds,
                                    isFavoriteBusy = food.id in busyFavoriteFoodIds,
                                    motionConfig = motionConfig,
                                    cardBackgroundColor = cardBgColor,
                                    textColor = textColor,
                                    starPainter = starPainter,
                                    timePainter = timePainter,
                                    favAddCd = favAddCd,
                                    favRemoveCd = favRemoveCd,
                                    sharedTransitionScope = sharedTransitionScope,
                                    animatedVisibilityScope = animatedVisibilityScope,
                                    sharedImageOrigin = FoodSharedImageOrigin.HOME_FEATURED,
                                    onToggleFavorite =
                                        onToggleFavorite?.let { toggle -> { toggle(food.id) } },
                                    modifier =
                                        Modifier.testTag("home_featured_card_${food.id}")
                                            .animateItem(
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

private data class HomePromoSlide(val title: String, val subtitle: String, val accentColor: Color)

private val BannerCardShape = RoundedCornerShape(14.dp)
private val BestSellingCardShape = RoundedCornerShape(14.dp)
private val BestSellingImageShape = RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp)
private val BestSellingBadgeShape = RoundedCornerShape(50.dp)

@Composable
private fun HomePromoBannerCarousel(
    storeSettingsState: StoreSettingsUiState,
    greenColor: Color,
    orangeColor: Color,
    motionConfig: FoodAppMotionConfig,
    modifier: Modifier = Modifier,
) {
    val verifiedSettings = (storeSettingsState as? StoreSettingsUiState.Success)?.settings
    val firstSlideTitle =
        if (verifiedSettings != null && !verifiedSettings.isAcceptingOrders) {
            stringResource(R.string.home_banner_paused_title)
        } else {
            stringResource(R.string.home_banner_fast_delivery_title)
        }
    val firstSlideSubtitle =
        when {
            verifiedSettings == null ->
                stringResource(R.string.home_banner_fast_delivery_neutral_subtitle)
            !verifiedSettings.isAcceptingOrders ->
                stringResource(R.string.home_banner_paused_subtitle)
            else -> {
                val freeShipText =
                    remember(verifiedSettings.freeShippingThresholdVnd) {
                        VndFormatter.format(verifiedSettings.freeShippingThresholdVnd)
                    }
                stringResource(
                    R.string.home_banner_fast_delivery_subtitle,
                    verifiedSettings.estimatedPreparationMinutes,
                    freeShipText,
                )
            }
        }
    val firstSlideAccent =
        if (verifiedSettings != null && !verifiedSettings.isAcceptingOrders) {
            orangeColor
        } else {
            greenColor
        }

    val freshTitle = stringResource(R.string.home_banner_fresh_menu_title)
    val freshSubtitle = stringResource(R.string.home_banner_fresh_menu_subtitle)
    val codTitle = stringResource(R.string.home_banner_cod_safe_title)
    val codSubtitle = stringResource(R.string.home_banner_cod_safe_subtitle)

    val slides =
        remember(
            firstSlideTitle,
            firstSlideSubtitle,
            firstSlideAccent,
            freshTitle,
            freshSubtitle,
            codTitle,
            codSubtitle,
            greenColor,
            orangeColor,
        ) {
            listOf(
                HomePromoSlide(
                    title = firstSlideTitle,
                    subtitle = firstSlideSubtitle,
                    accentColor = firstSlideAccent,
                ),
                HomePromoSlide(
                    title = freshTitle,
                    subtitle = freshSubtitle,
                    accentColor = orangeColor,
                ),
                HomePromoSlide(title = codTitle, subtitle = codSubtitle, accentColor = greenColor),
            )
        }

    val pagerState = rememberPagerState(initialPage = 0, pageCount = { slides.size })
    val coroutineScope = rememberCoroutineScope()
    val inactiveDotColor = Color.White.copy(alpha = 0.3f)

    Column(
        modifier =
            modifier.fillMaxWidth().padding(horizontal = 8.dp).testTag("home_promo_banner_section"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        HorizontalPager(
            state = pagerState,
            pageSpacing = 10.dp,
            modifier = Modifier.fillMaxWidth().testTag("home_promo_banner_pager"),
        ) { page ->
            val slide = slides[page]
            val gradientBrush =
                remember(slide.accentColor) {
                    Brush.horizontalGradient(
                        colors = listOf(slide.accentColor.copy(alpha = 0.24f), Color(0xFF303030))
                    )
                }
            Surface(
                color = Color.Transparent,
                shape = BannerCardShape,
                border = BorderStroke(1.dp, slide.accentColor.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth().testTag("home_promo_banner_slide_$page"),
            ) {
                Column(
                    modifier =
                        Modifier.fillMaxWidth()
                            .background(gradientBrush)
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = slide.title,
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = slide.subtitle,
                        color = Color.White.copy(alpha = 0.82f),
                        fontSize = 12.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // Draw-phase dot indicators: reads pagerState.currentPageOffsetFraction inside drawBehind
        // so zero Animatable / animateDpAsState allocations occur on Home scroll or swipe.
        Row(
            modifier = Modifier.fillMaxWidth().testTag("home_promo_banner_indicators"),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            slides.indices.forEach { index ->
                val isCurrent = pagerState.currentPage == index
                val dotCd =
                    stringResource(R.string.home_banner_page_indicator_cd, index + 1, slides.size)
                Box(
                    modifier =
                        Modifier.width(28.dp)
                            .height(24.dp)
                            .semantics {
                                contentDescription = dotCd
                                selected = isCurrent
                            }
                            .testTag("home_banner_dot_$index")
                            .clickable(role = Role.Tab) {
                                coroutineScope.launch {
                                    if (motionConfig.isMotionEnabled) {
                                        pagerState.animateScrollToPage(index)
                                    } else {
                                        pagerState.scrollToPage(index)
                                    }
                                }
                            }
                            .drawBehind {
                                val rawFraction =
                                    if (motionConfig.isMotionEnabled) {
                                        val pagePos =
                                            pagerState.currentPage +
                                                pagerState.currentPageOffsetFraction
                                        (1f - abs(pagePos - index)).coerceIn(0f, 1f)
                                    } else {
                                        if (pagerState.currentPage == index) 1f else 0f
                                    }
                                val minW = 7.dp.toPx()
                                val maxW = 20.dp.toPx()
                                val pillW = minW + (maxW - minW) * rawFraction
                                val pillH = 6.dp.toPx()
                                val radius = pillH / 2f
                                drawRoundRect(
                                    color = lerp(inactiveDotColor, greenColor, rawFraction),
                                    topLeft =
                                        Offset(
                                            x = (size.width - pillW) / 2f,
                                            y = (size.height - pillH) / 2f,
                                        ),
                                    size = Size(pillW, pillH),
                                    cornerRadius = CornerRadius(radius, radius),
                                )
                            }
                )
            }
        }
    }
}

@Composable
private fun HomeQuickCategoryFilterRow(
    categories: List<Category>,
    selectedCategoryId: String?,
    greenColor: Color,
    baseColor: Color,
    onSelectCategory: (String?) -> Unit,
) {
    // Bounded small list (~10 category chips): standard horizontalScroll Row avoids nested
    // LazyRow SubcomposeLayout overhead inside LazyVerticalGrid (jetpack-compose-performance).
    Row(
        modifier =
            Modifier.fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp)
                .testTag("home_quick_category_row"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HomeQuickCategoryChip(
            label = stringResource(R.string.home_quick_filter_all),
            isSelected = selectedCategoryId == null,
            selectedColor = greenColor,
            unselectedColor = baseColor,
            onClick = { onSelectCategory(null) },
            modifier = Modifier.testTag("home_quick_cat_all"),
        )
        categories.forEach { category ->
            HomeQuickCategoryChip(
                label = category.name,
                isSelected = selectedCategoryId == category.id,
                selectedColor = greenColor,
                unselectedColor = baseColor,
                onClick = { onSelectCategory(category.id) },
                modifier = Modifier.testTag("home_quick_cat_${category.id}"),
            )
        }
    }
}

@Composable
private fun HomeQuickCategoryChip(
    label: String,
    isSelected: Boolean,
    selectedColor: Color,
    unselectedColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FilterChip(
        selected = isSelected,
        onClick = onClick,
        label = {
            Text(
                text = label,
                fontSize = 12.sp,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        colors =
            FilterChipDefaults.filterChipColors(
                containerColor = unselectedColor,
                labelColor = Color.White,
                selectedContainerColor = selectedColor,
                selectedLabelColor = Color.White,
            ),
        modifier = modifier,
    )
}

@Composable
private fun HomeFoodsGridSkeleton(
    shimmerProgress: State<Float>,
    motionEnabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val loadingCd = stringResource(R.string.home_skeleton_loading_cd)
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .semantics { contentDescription = loadingCd }
                .testTag("home_foods_skeleton"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        repeat(2) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                repeat(2) {
                    Box(
                        modifier =
                            Modifier.weight(1f)
                                .height(196.dp)
                                .foodAppShimmer(
                                    progressState = shimmerProgress,
                                    motionEnabled = motionEnabled,
                                    cornerRadius = 14.dp,
                                )
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun HomeBestSellingSection(
    items: List<BestSellingFoodItem>,
    cardBgColor: Color,
    greenColor: Color,
    orangeColor: Color,
    motionConfig: FoodAppMotionConfig,
    sharedTransitionScope: SharedTransitionScope? = null,
    animatedVisibilityScope: AnimatedVisibilityScope? = null,
    onOpenDetail: (String) -> Unit,
) {
    val itemFadeSpec =
        remember(motionConfig) {
            if (motionConfig.isMotionEnabled) {
                motionConfig.tweenSpec<Float>(
                    durationMillis = FoodAppMotionDurations.CONTENT_TRANSITION_MS
                )
            } else {
                null
            }
        }
    val itemPlacementSpec =
        remember(motionConfig) {
            if (motionConfig.isMotionEnabled) {
                motionConfig.springSpec<IntOffset>(FoodAppMotionSprings.Spatial)
            } else {
                null
            }
        }

    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("home_best_selling_section"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(R.string.home_best_selling_title),
            color = Color.White,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = 8.dp),
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth().testTag("home_best_selling_row"),
        ) {
            lazyRowItems(
                items = items,
                key = { "best_${it.food.id}" },
                contentType = { "best_selling_card" },
            ) { entry ->
                val food = entry.food
                val interactionSource = remember { MutableInteractionSource() }
                val formattedPrice = remember(food.priceVnd) { VndFormatter.format(food.priceVnd) }
                Column(
                    modifier =
                        Modifier.width(156.dp)
                            .animateItem(
                                fadeInSpec = itemFadeSpec,
                                placementSpec = itemPlacementSpec,
                                fadeOutSpec = itemFadeSpec,
                            )
                            .foodAppPressScale(
                                interactionSource = interactionSource,
                                motionConfig = motionConfig,
                                pressedScale = 0.96f,
                            )
                            .clip(BestSellingCardShape)
                            .background(cardBgColor)
                            .testTag("home_best_selling_card_${food.id}")
                            .clickable(
                                interactionSource = interactionSource,
                                indication = LocalIndication.current,
                                onClick = { onOpenDetail(food.id) },
                            )
                            .padding(bottom = 8.dp)
                ) {
                    Box(modifier = Modifier.fillMaxWidth().height(98.dp)) {
                        FoodSharedAsyncImage(
                            foodId = food.id,
                            imagePath = food.imagePath,
                            contentDescription = food.name,
                            contentScale = ContentScale.Crop,
                            origin = FoodSharedImageOrigin.HOME_BEST_SELLING,
                            sharedTransitionScope = sharedTransitionScope,
                            animatedVisibilityScope = animatedVisibilityScope,
                            motionConfig = motionConfig,
                            deferUntilVisible = true,
                            modifier = Modifier.fillMaxWidth().height(98.dp),
                            afterSharedModifier = Modifier.clip(BestSellingImageShape),
                        )
                        Text(
                            text = stringResource(R.string.food_sold_count_badge, entry.soldCount),
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier =
                                Modifier.align(Alignment.TopStart)
                                    .padding(6.dp)
                                    .background(greenColor, BestSellingBadgeShape)
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                                    .testTag("home_best_selling_sold_${food.id}"),
                        )
                    }
                    Text(
                        text = food.name,
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 6.dp, start = 8.dp, end = 8.dp),
                    )
                    Text(
                        text = formattedPrice,
                        color = orangeColor,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 3.dp, start = 8.dp, end = 8.dp),
                    )
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun HomeScreenPreview() {
    FoodAppTheme {
        HomeScreen(
            storeSettingsState =
                StoreSettingsUiState.Success(
                    StoreSettings(
                        storeName = "Love Food Kitchen",
                        address = "125 Nguyễn Thị Minh Khai, Quận 1",
                        phone = "0901234567",
                        isAcceptingOrders = true,
                        openingTime = "08:00",
                        closingTime = "22:00",
                        timezone = "Asia/Ho_Chi_Minh",
                        shippingFeeVnd = 15_000L,
                        freeShippingThresholdVnd = 150_000L,
                        minimumOrderVnd = 30_000L,
                        estimatedPreparationMinutes = 20,
                        updatedAt = 1_797_210_000_000L,
                    )
                ),
            categoriesState =
                UiState.Success(
                    listOf(
                        Category(
                            id = "cat_001",
                            name = "Pizza",
                            imagePath = "file:///android_asset/category/cat1.png",
                        ),
                        Category(
                            id = "cat_002",
                            name = "Burger",
                            imagePath = "file:///android_asset/category/cat2.png",
                        ),
                        Category(
                            id = "cat_003",
                            name = "Gà rán & Cánh gà",
                            imagePath = "file:///android_asset/category/cat3.png",
                        ),
                    )
                ),
            featuredFoodsState =
                UiState.Success(
                    listOf(
                        Food(
                            id = "food_001",
                            categoryId = "cat_001",
                            name = "Pizza phô mai Margherita",
                            description = "Pizza phô mai mozzarella thơm ngon.",
                            priceVnd = 89_000L,
                            imagePath = "file:///android_asset/food/margherita.jpg",
                            rating = 4.5,
                            preparationTimeMinutes = 15,
                            calories = 550,
                            isActive = true,
                            isAvailable = true,
                            isFeatured = true,
                            createdAt = 1_794_704_400_000L,
                            updatedAt = 1_797_159_600_000L,
                        )
                    )
                ),
            onOpenItems = { _, _ -> },
            onOpenDetail = {},
            onRetryCategories = {},
            onRetryFeaturedFoods = {},
            onRetryStoreSettings = {},
        )
    }
}
