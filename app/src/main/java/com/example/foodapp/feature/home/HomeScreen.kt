package com.example.foodapp.feature.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items as lazyRowItems
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Scaffold
import androidx.compose.material.Text
import androidx.compose.material.rememberScaffoldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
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
import com.example.foodapp.core.ui.components.FoodAsyncImage
import com.example.foodapp.core.ui.components.LoadingStateView
import com.example.foodapp.core.ui.components.MenuSyncBanner
import com.example.foodapp.core.ui.theme.FoodAppTheme
import com.example.foodapp.domain.model.BestSellingFoodItem
import com.example.foodapp.domain.model.Category
import com.example.foodapp.domain.model.Food
import com.example.foodapp.domain.model.MenuSyncState
import com.example.foodapp.domain.model.StoreSettings

@Composable
fun HomeRoute(
    onOpenItems: (id: String, title: String) -> Unit,
    onOpenDetail: (foodId: String) -> Unit,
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
    val scaffoldState = rememberScaffoldState()
    val resources = LocalResources.current

    LaunchedEffect(viewModel, resources) {
        viewModel.events.collect { event ->
            when (event) {
                HomeEvent.RequireLoginForFavorite -> onRequireLoginForFavorite()
                is HomeEvent.Message -> {
                    scaffoldState.snackbarHostState.currentSnackbarData?.dismiss()
                    scaffoldState.snackbarHostState.showSnackbar(
                        message = resources.getString(event.messageResId)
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
        onOpenItems = onOpenItems,
        onOpenDetail = onOpenDetail,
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
        scaffoldState = scaffoldState,
    )
}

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
    scaffoldState: androidx.compose.material.ScaffoldState = rememberScaffoldState(),
) {
    Scaffold(
        bottomBar = {
            MyBottomBar(
                cartBadgeCount = cartBadgeCount,
                onOpenCart = onOpenCart,
                onOpenFavorites = onOpenFavorites,
                onOpenOrders = onOpenOrders,
                onOpenProfile = onOpenProfile,
            )
        },
        scaffoldState = scaffoldState,
    ) { paddingValues ->
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier =
                Modifier.fillMaxSize()
                    .background(colorResource(R.color.black2))
                    .padding(paddingValues),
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
                )
            }
            if (
                menuSyncState !is MenuSyncState.Verified &&
                    (categoriesState is UiState.Success || featuredFoodsState is UiState.Success)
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
            item(key = "categories", span = { GridItemSpan(2) }, contentType = "categories") {
                CategorySection(
                    categoriesState = categoriesState,
                    onCategoryClick = { category -> onOpenItems(category.id, category.name) },
                    onRetry = onRetryCategories,
                )
            }
            if (bestSellingFoods.isNotEmpty()) {
                item(
                    key = "best_selling_section",
                    span = { GridItemSpan(2) },
                    contentType = "best_selling_section",
                ) {
                    HomeBestSellingSection(items = bestSellingFoods, onOpenDetail = onOpenDetail)
                }
            }
            item(key = "foods_header", span = { GridItemSpan(2) }, contentType = "section_header") {
                Text(
                    text = stringResource(R.string.home_featured_title),
                    color = colorResource(R.color.white),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 16.dp, top = 16.dp),
                )
            }

            when (featuredFoodsState) {
                is UiState.Loading -> {
                    item(
                        key = "featured_foods_loading",
                        span = { GridItemSpan(2) },
                        contentType = "loading_state",
                    ) {
                        LoadingStateView(modifier = Modifier.fillMaxWidth().height(200.dp))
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
                            message = stringResource(featuredFoodsState.messageResId),
                            onRetry = onRetryFeaturedFoods,
                            modifier = Modifier.fillMaxWidth().height(180.dp),
                        )
                    }
                }

                is UiState.Success -> {
                    items(
                        items = featuredFoodsState.data,
                        key = { food -> food.id },
                        contentType = { "food_grid_item" },
                    ) { food ->
                        FoodItemCardGrid(
                            item = food,
                            onClick = { onOpenDetail(food.id) },
                            isFavorite = food.id in favoriteFoodIds,
                            isFavoriteBusy = food.id in busyFavoriteFoodIds,
                            onToggleFavorite =
                                onToggleFavorite?.let { toggle -> { toggle(food.id) } },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeBestSellingSection(
    items: List<BestSellingFoodItem>,
    onOpenDetail: (String) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("home_best_selling_section"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(R.string.home_best_selling_title),
            color = colorResource(R.color.white),
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = 16.dp),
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
                Column(
                    modifier =
                        Modifier.width(156.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(colorResource(R.color.black3))
                            .testTag("home_best_selling_card_${food.id}")
                            .clickable { onOpenDetail(food.id) }
                            .padding(bottom = 8.dp)
                ) {
                    Box(modifier = Modifier.fillMaxWidth().height(98.dp)) {
                        FoodAsyncImage(
                            imagePath = food.imagePath,
                            contentDescription = food.name,
                            contentScale = ContentScale.Crop,
                            modifier =
                                Modifier.fillMaxWidth()
                                    .height(98.dp)
                                    .clip(RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp)),
                        )
                        Text(
                            text = stringResource(R.string.food_sold_count_badge, entry.soldCount),
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier =
                                Modifier.align(Alignment.TopStart)
                                    .padding(6.dp)
                                    .background(
                                        colorResource(R.color.green),
                                        RoundedCornerShape(50.dp),
                                    )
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
                        text = VndFormatter.format(food.priceVnd),
                        color = colorResource(R.color.orange),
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
