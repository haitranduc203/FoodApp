package com.example.foodapp.feature

import androidx.activity.ComponentActivity
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.foodapp.R
import com.example.foodapp.core.navigation.SessionLoadingScreen
import com.example.foodapp.core.ui.StoreSettingsUiState
import com.example.foodapp.core.ui.UiState
import com.example.foodapp.core.ui.components.FoodAppAnimatedSnackbarHost
import com.example.foodapp.core.ui.components.FoodAppDialogSurface
import com.example.foodapp.core.ui.components.rememberPressScaleState
import com.example.foodapp.core.ui.motion.FoodAppMotionConfig
import com.example.foodapp.core.ui.motion.MotionSessionKey
import com.example.foodapp.core.ui.theme.FoodAppTheme
import com.example.foodapp.domain.model.Category
import com.example.foodapp.domain.model.Food
import com.example.foodapp.domain.model.FoodSortOption
import com.example.foodapp.domain.model.SearchFilterState
import com.example.foodapp.domain.model.StoreSettings
import com.example.foodapp.feature.admin.AdminBottomBar
import com.example.foodapp.feature.admin.AdminNavTab
import com.example.foodapp.feature.favorite.FavoriteFoodItem
import com.example.foodapp.feature.favorite.FavoritesScreen
import com.example.foodapp.feature.favorite.FavoritesUiState
import com.example.foodapp.feature.home.BOTTOM_NAV_CART
import com.example.foodapp.feature.home.BOTTOM_NAV_FAVORITE
import com.example.foodapp.feature.home.BOTTOM_NAV_HOME
import com.example.foodapp.feature.home.BOTTOM_NAV_ORDER
import com.example.foodapp.feature.home.BOTTOM_NAV_PROFILE
import com.example.foodapp.feature.home.HomeScreen
import com.example.foodapp.feature.home.MyBottomBar
import com.example.foodapp.feature.search.SearchResultsUiState
import com.example.foodapp.feature.search.SearchScreen
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Task111AnimationUiPolishInstrumentedTest {

    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun sampleSettings() =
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

    private fun sampleCategories() =
        listOf(
            Category("cat_001", "Pizza", "file:///android_asset/category/cat1.png"),
            Category("cat_002", "Burger", "file:///android_asset/category/cat2.png"),
        )

    private fun sampleFood(id: String, categoryId: String, name: String, priceVnd: Long) =
        Food(
            id = id,
            categoryId = categoryId,
            name = name,
            description = "Món ngon chuẩn vị.",
            priceVnd = priceVnd,
            imagePath = "file:///android_asset/food/margherita.jpg",
            rating = 4.7,
            preparationTimeMinutes = 15,
            calories = 520,
            isActive = true,
            isAvailable = true,
            isFeatured = true,
            createdAt = 1L,
            updatedAt = 1L,
        )

    @Test
    fun splashLoadingScreen_displaysBrandedLogoImmediatelyAndRespectsDisabledMotion() {
        var motionConfig by mutableStateOf(FoodAppMotionConfig.Default)

        composeRule.setContent {
            FoodAppTheme(motionConfigOverride = motionConfig) {
                SessionLoadingScreen(messageResId = R.string.session_initializing)
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("session_loading_screen").assertIsDisplayed()
        composeRule.onNodeWithTag("splash_brand_logo_container").assertIsDisplayed()
        composeRule
            .onNodeWithText(composeRule.activity.getString(R.string.app_name))
            .assertIsDisplayed()
        composeRule
            .onNodeWithText(composeRule.activity.getString(R.string.session_initializing))
            .assertIsDisplayed()

        composeRule.runOnIdle { motionConfig = FoodAppMotionConfig.Disabled }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("splash_brand_logo_container").assertIsDisplayed()
    }

    @Test
    fun homeScreen_initialSkeletonThenData_preservesContentOnRefresh_bannerAndQuickFilter() {
        val restorationTester = StateRestorationTester(composeRule)
        val foodPizza = sampleFood("food_001", "cat_001", "Pizza phô mai Margherita", 89_000L)
        val foodBurger = sampleFood("food_002", "cat_002", "Burger bò phô mai", 65_000L)

        var categoriesState by mutableStateOf<UiState<List<Category>>>(UiState.Loading)
        var featuredState by mutableStateOf<UiState<List<Food>>>(UiState.Loading)
        var isRefreshing by mutableStateOf(false)
        var motionConfig by mutableStateOf(FoodAppMotionConfig.Default)

        restorationTester.setContent {
            FoodAppTheme(motionConfigOverride = motionConfig) {
                HomeScreen(
                    storeSettingsState = StoreSettingsUiState.Success(sampleSettings()),
                    categoriesState = categoriesState,
                    featuredFoodsState = featuredState,
                    isRefreshing = isRefreshing,
                    onRefreshHome = { isRefreshing = true },
                    onOpenItems = { _, _ -> },
                    onOpenDetail = {},
                    onRetryCategories = {},
                    onRetryFeaturedFoods = {},
                    onRetryStoreSettings = {},
                )
            }
        }

        // 1. Initial load renders structured skeletons (no hang on waitForIdle)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_content_grid").performScrollToKey("categories")
        composeRule.onNodeWithTag("home_categories_skeleton").assertIsDisplayed()
        composeRule.onNodeWithTag("home_content_grid").performScrollToKey("featured_foods_loading")
        composeRule.onNodeWithTag("home_foods_skeleton").assertIsDisplayed()

        // 2. Data arrives -> skeletons replaced by real categories, banner & foods
        composeRule.runOnIdle {
            categoriesState = UiState.Success(sampleCategories())
            featuredState = UiState.Success(listOf(foodPizza, foodBurger))
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_categories_skeleton").assertDoesNotExist()
        composeRule.onNodeWithTag("home_foods_skeleton").assertDoesNotExist()

        // 3. Banner page indicator switches pages cleanly
        composeRule.onNodeWithTag("home_content_grid").performScrollToKey("promo_banner")
        composeRule.onNodeWithTag("home_banner_dot_1").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_banner_dot_1").assertIsSelected()

        // 4. Quick category filter narrows featured foods in-place and survives state restoration
        composeRule.onNodeWithTag("home_content_grid").performScrollToKey("foods_header")
        composeRule.onNodeWithTag("home_quick_cat_cat_002").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_content_grid").performScrollToKey("food_002")
        composeRule.onNodeWithText("Burger bò phô mai").assertIsDisplayed()
        composeRule.onNodeWithText("Pizza phô mai Margherita").assertDoesNotExist()

        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Burger bò phô mai").assertIsDisplayed()
        composeRule.onNodeWithText("Pizza phô mai Margherita").assertDoesNotExist()

        // 5. Refresh transition keeps already-loaded content visible instead of flashing skeleton
        composeRule.runOnIdle {
            isRefreshing = true
            categoriesState = UiState.Loading
            featuredState = UiState.Loading
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_foods_skeleton").assertDoesNotExist()
        composeRule.onNodeWithText("Burger bò phô mai").assertIsDisplayed()

        // 6. Reduced / OFF motion works cleanly when switching back to All
        composeRule.runOnIdle {
            isRefreshing = false
            motionConfig = FoodAppMotionConfig.Disabled
            categoriesState = UiState.Success(sampleCategories())
            featuredState = UiState.Success(listOf(foodPizza, foodBurger))
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_content_grid").performScrollToKey("foods_header")
        composeRule.onNodeWithTag("home_quick_cat_all").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_content_grid").performScrollToKey("food_001")
        composeRule.onNodeWithText("Pizza phô mai Margherita").assertIsDisplayed()
    }

    @Test
    fun bottomBars_customerAndAdmin_animateIndicatorAndPreventDuplicateTabCallbacksAtFont15x() {
        var customerTab by mutableStateOf(BOTTOM_NAV_HOME)
        var adminTab by mutableStateOf(AdminNavTab.DASHBOARD)
        var adminSelectCalls by mutableIntStateOf(0)
        var cartClicks by mutableIntStateOf(0)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = 1.5f)
            ) {
                FoodAppTheme(motionConfigOverride = FoodAppMotionConfig.Default) {
                    Column {
                        MyBottomBar(
                            cartBadgeCount = 3,
                            selectedItemId = customerTab,
                            onOpenHome = { customerTab = BOTTOM_NAV_HOME },
                            onOpenCart = {
                                cartClicks++
                                customerTab = BOTTOM_NAV_CART
                            },
                        )
                        AdminBottomBar(
                            selectedTab = adminTab,
                            onSelectTab = { next ->
                                adminSelectCalls++
                                adminTab = next
                            },
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_bottom_home_tab").assertIsSelected()
        composeRule.onNodeWithTag("home_bottom_cart_tab").performClick()
        composeRule.waitForIdle()
        assertEquals(1, cartClicks)
        composeRule.onNodeWithTag("home_bottom_cart_tab").assertIsSelected()

        // Tapping already-selected Admin tab must NOT fire duplicate navigation callback
        composeRule.onNodeWithTag("admin_bottom_tab_dashboard").assertIsSelected()
        composeRule.onNodeWithTag("admin_bottom_tab_dashboard").performClick()
        composeRule.waitForIdle()
        assertEquals(0, adminSelectCalls)

        composeRule.onNodeWithTag("admin_bottom_tab_analytics").performClick()
        composeRule.waitForIdle()
        assertEquals(1, adminSelectCalls)
        composeRule.onNodeWithTag("admin_bottom_tab_analytics").assertIsSelected()
    }

    @Test
    fun searchScreen_expandBarSortReorderAndSessionSwitchInstantCut() {
        val foodCheap = sampleFood("food_cheap", "cat_001", "Bánh mì giòn", 35_000L)
        val foodExpensive = sampleFood("food_expensive", "cat_001", "Pizza hải sản", 129_000L)

        var filterState by mutableStateOf(SearchFilterState())
        var history by mutableStateOf(listOf("Phở Bò A", "Pizza A"))
        var sessionKey by mutableStateOf("account:uid_a:1")
        var foods by mutableStateOf(listOf(foodExpensive, foodCheap))
        var removedHistoryItem: String? = null

        composeRule.setContent {
            FoodAppTheme(motionConfigOverride = FoodAppMotionConfig.Default) {
                SearchScreen(
                    filterState = filterState,
                    searchHistory = history,
                    historySessionKey = sessionKey,
                    categories = sampleCategories(),
                    resultsState = SearchResultsUiState.Success(foods),
                    onBackClick = {},
                    onQueryChange = { filterState = filterState.copy(query = it) },
                    onSubmitSearch = {},
                    onSelectHistory = { filterState = filterState.copy(query = it) },
                    onRemoveHistory = {
                        removedHistoryItem = it
                        history = history.filterNot { item -> item == it }
                    },
                    onClearHistory = { history = emptyList() },
                    onSelectCategory = { filterState = filterState.copy(categoryId = it) },
                    onSelectPriceRange = { filterState = filterState.copy(priceRange = it) },
                    onSelectAvailability = { filterState = filterState.copy(availability = it) },
                    onSelectSortOption = { sort ->
                        filterState = filterState.copy(sortOption = sort)
                        foods =
                            when (sort) {
                                FoodSortOption.PRICE_ASC -> listOf(foodCheap, foodExpensive)
                                FoodSortOption.PRICE_DESC -> listOf(foodExpensive, foodCheap)
                                FoodSortOption.POPULAR -> listOf(foodExpensive, foodCheap)
                            }
                    },
                    onResetFilters = { filterState = SearchFilterState() },
                    onRetryMenu = {},
                    onOpenDetail = {},
                    onToggleFavorite = {},
                )
            }
        }

        // Input works immediately on frame 1; clear button animates in & clears
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("search_query_input").performTextInput("pizza")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("search_clear_query_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals("", filterState.query)

        // Expanded remove touch target works reliably on history chip
        composeRule.onNodeWithTag("search_history_remove_Pizza A").performClick()
        composeRule.waitForIdle()
        assertEquals("Pizza A", removedHistoryItem)
        composeRule.onNodeWithTag("search_history_chip_Pizza A").assertDoesNotExist()

        // Sort reorder by stable key keeps both cards intact
        composeRule.onNodeWithTag("search_sort_PRICE_ASC").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("search_results_list").performScrollToKey("food_food_cheap")
        composeRule.onNodeWithTag("search_food_card_food_cheap").assertIsDisplayed()

        // Account switch -> INSTANT_CUT: A's history chip disappears immediately without lingering
        composeRule.mainClock.autoAdvance = false
        composeRule.runOnIdle {
            sessionKey = "account:uid_b:2"
            history = listOf("Bún Bò B")
            foods = listOf(foodCheap)
        }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithTag("search_history_chip_Phở Bò A").assertDoesNotExist()
        composeRule.onNodeWithTag("search_history_chip_Bún Bò B").assertIsDisplayed()
    }

    @Test
    fun favoritesScreen_collapsesOnRemoveAndCutsImmediatelyOnAccountSwitch() {
        val foodA = sampleFood("food_a", "cat_001", "Món Yêu Thích A", 75_000L)
        val foodB = sampleFood("food_b", "cat_002", "Món Yêu Thích B", 55_000L)
        val foodC = sampleFood("food_c", "cat_001", "Món Tài Khoản C", 95_000L)

        val sessionA = MotionSessionKey("uid_a", 1L)
        val sessionB = MotionSessionKey("uid_b", 2L)

        var uiState by
            mutableStateOf<FavoritesUiState>(
                FavoritesUiState.Content(
                    activeItems = listOf(FavoriteFoodItem(foodA, 2L), FavoriteFoodItem(foodB, 1L)),
                    unavailableItems = emptyList(),
                    isOnline = true,
                    busyFoodIds = emptySet(),
                    sessionKey = sessionA,
                )
            )
        var motionConfig by mutableStateOf(FoodAppMotionConfig.Default)

        composeRule.setContent {
            FoodAppTheme(motionConfigOverride = motionConfig) {
                FavoritesScreen(
                    uiState = uiState,
                    onBackClick = {},
                    onOpenDetail = {},
                    onExploreMenu = {},
                    onRemoveFavorite = { id ->
                        val current = uiState as? FavoritesUiState.Content ?: return@FavoritesScreen
                        val remaining = current.activeItems.filterNot { it.food.id == id }
                        uiState =
                            if (remaining.isEmpty()) FavoritesUiState.Empty
                            else current.copy(activeItems = remaining)
                    },
                    onRetry = {},
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("favorite_card_food_a").assertIsDisplayed()
        composeRule.onNodeWithTag("favorite_card_food_b").assertIsDisplayed()

        // Remove food_a within same session -> collapses cleanly, food_b stays interactive
        composeRule.onNodeWithTag("favorite_remove_btn_food_a").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("favorite_card_food_a").assertDoesNotExist()
        composeRule.onNodeWithTag("favorite_card_food_b").assertIsDisplayed()

        // Account switch A -> B MUST cut immediately on the very next frame (0ms exit retention)
        composeRule.mainClock.autoAdvance = false
        composeRule.runOnIdle {
            uiState =
                FavoritesUiState.Content(
                    activeItems = listOf(FavoriteFoodItem(foodC, 3L)),
                    unavailableItems = emptyList(),
                    isOnline = true,
                    busyFoodIds = emptySet(),
                    sessionKey = sessionB,
                )
        }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithTag("favorite_card_food_b").assertDoesNotExist()
        composeRule.onNodeWithTag("favorite_card_food_c").assertIsDisplayed()

        // Disabled motion (0x) transitions immediately to Empty state when last item removed
        composeRule.mainClock.autoAdvance = true
        composeRule.runOnIdle { motionConfig = FoodAppMotionConfig.Disabled }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("favorite_remove_btn_food_c").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("favorites_empty").assertIsDisplayed()
    }

    @Test
    fun overlays_dialogSurfaceAndSnackbarHost_stayInteractiveUnderDefaultAndDisabledMotion() {
        var motionConfig by mutableStateOf(FoodAppMotionConfig.Default)
        var dialogButtonClicked by mutableStateOf(false)

        composeRule.setContent {
            FoodAppTheme(motionConfigOverride = motionConfig) {
                val snackbarHostState = remember { SnackbarHostState() }
                val scope = rememberCoroutineScope()
                Column(modifier = Modifier.padding(16.dp)) {
                    FoodAppDialogSurface(modifier = Modifier.testTag("test_dialog_surface")) {
                        Button(
                            onClick = {
                                dialogButtonClicked = true
                                scope.launch {
                                    snackbarHostState.showSnackbar(
                                        message = "Đã lưu thay đổi",
                                        duration = SnackbarDuration.Short,
                                    )
                                }
                            },
                            modifier = Modifier.testTag("test_dialog_action_btn"),
                        ) {
                            Text("Xác nhận")
                        }
                    }
                    FoodAppAnimatedSnackbarHost(hostState = snackbarHostState)
                }
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("test_dialog_surface").assertIsDisplayed()
        composeRule.onNodeWithTag("test_dialog_action_btn").performClick()
        composeRule.waitForIdle()
        assertTrue(dialogButtonClicked)
        composeRule.onNodeWithText("Đã lưu thay đổi").assertIsDisplayed()

        composeRule.runOnIdle { motionConfig = FoodAppMotionConfig.Disabled }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("test_dialog_surface").assertIsDisplayed()
    }

    @Test
    fun p201_homePromoBanner_showsOnlyVerifiedSettingsAndNeutralOrPausedWhenUnavailable() {
        var settingsState by
            mutableStateOf<StoreSettingsUiState>(
                StoreSettingsUiState.Success(
                    sampleSettings()
                        .copy(
                            estimatedPreparationMinutes = 42,
                            freeShippingThresholdVnd = 320_000L,
                            isAcceptingOrders = true,
                        )
                )
            )

        composeRule.setContent {
            FoodAppTheme(motionConfigOverride = FoodAppMotionConfig.Disabled) {
                HomeScreen(
                    storeSettingsState = settingsState,
                    categoriesState = UiState.Success(sampleCategories()),
                    featuredFoodsState = UiState.Empty,
                    onOpenItems = { _, _ -> },
                    onOpenDetail = {},
                    onRetryCategories = {},
                    onRetryFeaturedFoods = {},
                    onRetryStoreSettings = {},
                )
            }
        }

        val grid = composeRule.onNodeWithTag("home_content_grid")
        grid.performScrollToKey("promo_banner")
        composeRule.onNodeWithText("42 phút", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Miễn phí giao từ 320.000", substring = true).assertIsDisplayed()

        // Realtime settings update -> banner updates immediately to verified numbers
        composeRule.runOnIdle {
            settingsState =
                StoreSettingsUiState.Success(
                    sampleSettings()
                        .copy(
                            estimatedPreparationMinutes = 25,
                            freeShippingThresholdVnd = 200_000L,
                            isAcceptingOrders = true,
                        )
                )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("25 phút", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Miễn phí giao từ 200.000", substring = true).assertIsDisplayed()

        // Store paused -> no fast-delivery promo claim, shows paused banner copy
        composeRule.runOnIdle {
            settingsState =
                StoreSettingsUiState.Success(sampleSettings().copy(isAcceptingOrders = false))
        }
        composeRule.waitForIdle()
        composeRule
            .onNodeWithText("Cửa hàng tạm ngừng nhận đơn", substring = true)
            .assertIsDisplayed()
        composeRule.onNodeWithText("20 phút", substring = true).assertDoesNotExist()

        // Error, Loading, Empty -> strictly neutral copy, never hardcoded 20 phút or 150.000 ₫
        for (unverified in
            listOf(
                StoreSettingsUiState.Error(R.string.error_load_store_settings),
                StoreSettingsUiState.Loading,
                StoreSettingsUiState.Empty,
            )) {
            composeRule.runOnIdle { settingsState = unverified }
            composeRule.waitForIdle()
            composeRule.onNodeWithText("20 phút", substring = true).assertDoesNotExist()
            composeRule.onNodeWithText("150.000", substring = true).assertDoesNotExist()
            composeRule
                .onNodeWithText("hiển thị khi đồng bộ cửa hàng", substring = true)
                .assertIsDisplayed()
        }

        // Reconnect with verified settings -> restores accurate quantitative promo
        composeRule.runOnIdle {
            settingsState =
                StoreSettingsUiState.Success(
                    sampleSettings()
                        .copy(
                            estimatedPreparationMinutes = 18,
                            freeShippingThresholdVnd = 120_000L,
                            isAcceptingOrders = true,
                        )
                )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("18 phút", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Miễn phí giao từ 120.000", substring = true).assertIsDisplayed()
    }

    @Test
    fun p202_homeRefreshCache_preservesSuccessOnDirectRefreshButClearsOnEmptyAndError() {
        var categoriesState by
            mutableStateOf<UiState<List<Category>>>(UiState.Success(sampleCategories()))
        var foodsState by
            mutableStateOf<UiState<List<Food>>>(
                UiState.Success(
                    listOf(sampleFood("food_001", "cat_001", "RemovedFood1111", 89_000L))
                )
            )

        composeRule.setContent {
            FoodAppTheme(motionConfigOverride = FoodAppMotionConfig.Disabled) {
                HomeScreen(
                    storeSettingsState = StoreSettingsUiState.Success(sampleSettings()),
                    categoriesState = categoriesState,
                    featuredFoodsState = foodsState,
                    onOpenItems = { _, _ -> },
                    onOpenDetail = {},
                    onRetryCategories = {},
                    onRetryFeaturedFoods = {},
                    onRetryStoreSettings = {},
                )
            }
        }

        val grid = composeRule.onNodeWithTag("home_content_grid")
        grid.performScrollToKey("food_001")
        composeRule.onNodeWithText("RemovedFood1111").assertIsDisplayed()

        // Direct Success -> Loading (valid refresh) keeps content visible without skeleton flash
        composeRule.runOnIdle { foodsState = UiState.Loading }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("RemovedFood1111").assertIsDisplayed()
        composeRule.onNodeWithTag("home_foods_skeleton").assertDoesNotExist()

        // Success -> Empty -> Loading MUST clear cache and show skeleton, never resurrect removed
        // food
        composeRule.runOnIdle { foodsState = UiState.Empty }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("RemovedFood1111").assertDoesNotExist()
        composeRule.runOnIdle { foodsState = UiState.Loading }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("RemovedFood1111").assertDoesNotExist()
        composeRule.onNodeWithTag("home_foods_skeleton").assertExists()

        // Categories: Success -> Error -> Loading MUST clear cache and show categories skeleton
        composeRule.runOnIdle { categoriesState = UiState.Error(R.string.error_load_categories) }
        composeRule.waitForIdle()
        composeRule.runOnIdle { categoriesState = UiState.Loading }
        composeRule.waitForIdle()
        grid.performScrollToKey("categories")
        composeRule.onNodeWithTag("home_categories_skeleton").assertExists()
        composeRule.onNodeWithTag("home_category_tile_cat_001").assertDoesNotExist()
    }

    @Test
    fun p301_pressScaleState_resetsImmediatelyOnReducedOffSourceSwapAndCancel() {
        var source by mutableStateOf(MutableInteractionSource())
        var cfg by mutableStateOf(FoodAppMotionConfig.Default)
        lateinit var scale: State<Float>

        composeRule.setContent { scale = rememberPressScaleState(source, cfg, 0.80f) }

        // 1. FULL -> REDUCED while pressed resets immediately to 1f
        val press1 = PressInteraction.Press(Offset.Zero)
        composeRule.runOnIdle { assertTrue(source.tryEmit(press1)) }
        composeRule.waitUntil(5_000L) { scale.value < 0.95f }
        composeRule.runOnIdle { cfg = FoodAppMotionConfig.Reduced }
        composeRule.waitForIdle()
        composeRule.runOnIdle { assertEquals(1f, scale.value, 0.001f) }

        // 2. FULL -> OFF while pressed resets immediately to 1f
        composeRule.runOnIdle { cfg = FoodAppMotionConfig.Default }
        composeRule.waitForIdle()
        val press2 = PressInteraction.Press(Offset.Zero)
        composeRule.runOnIdle { assertTrue(source.tryEmit(press2)) }
        composeRule.waitUntil(5_000L) { scale.value < 0.95f }
        composeRule.runOnIdle { cfg = FoodAppMotionConfig.Disabled }
        composeRule.waitForIdle()
        composeRule.runOnIdle { assertEquals(1f, scale.value, 0.001f) }

        // 3. Swapping InteractionSource while pressed resets immediately to 1f
        composeRule.runOnIdle { cfg = FoodAppMotionConfig.Default }
        composeRule.waitForIdle()
        val press3 = PressInteraction.Press(Offset.Zero)
        composeRule.runOnIdle { assertTrue(source.tryEmit(press3)) }
        composeRule.waitUntil(5_000L) { scale.value < 0.95f }
        composeRule.runOnIdle { source = MutableInteractionSource() }
        composeRule.waitForIdle()
        composeRule.runOnIdle { assertEquals(1f, scale.value, 0.001f) }

        // 4. PressInteraction.Cancel restores scale to 1f cleanly
        val press4 = PressInteraction.Press(Offset.Zero)
        composeRule.runOnIdle { assertTrue(source.tryEmit(press4)) }
        composeRule.waitUntil(5_000L) { scale.value < 0.95f }
        composeRule.runOnIdle { assertTrue(source.tryEmit(PressInteraction.Cancel(press4))) }
        composeRule.waitUntil(5_000L) { scale.value > 0.99f }
        composeRule.runOnIdle { assertEquals(1f, scale.value, 0.01f) }
    }

    @Test
    fun p302_myBottomBar_allTabsAreIdempotentAndHomeReflectsSelectedBottomTab() {
        var selectedTab by mutableStateOf(BOTTOM_NAV_HOME)
        var homeHits = 0
        var cartHits = 0
        var favHits = 0
        var orderHits = 0
        var profileHits = 0

        composeRule.setContent {
            FoodAppTheme(motionConfigOverride = FoodAppMotionConfig.Disabled) {
                HomeScreen(
                    storeSettingsState = StoreSettingsUiState.Success(sampleSettings()),
                    categoriesState = UiState.Success(sampleCategories()),
                    featuredFoodsState = UiState.Empty,
                    selectedBottomTab = selectedTab,
                    onOpenItems = { _, _ -> },
                    onOpenDetail = {},
                    onOpenCart = {
                        cartHits++
                        selectedTab = BOTTOM_NAV_CART
                    },
                    onOpenFavorites = {
                        favHits++
                        selectedTab = BOTTOM_NAV_FAVORITE
                    },
                    onOpenOrders = {
                        orderHits++
                        selectedTab = BOTTOM_NAV_ORDER
                    },
                    onOpenProfile = {
                        profileHits++
                        selectedTab = BOTTOM_NAV_PROFILE
                    },
                    onRetryCategories = {},
                    onRetryFeaturedFoods = {},
                    onRetryStoreSettings = {},
                )
            }
        }

        // Home is initially selected; tapping again is a no-op
        composeRule.onNodeWithTag("home_bottom_home_tab").assertIsSelected().performClick()
        assertEquals(0, homeHits)

        // Rapid double-tap each remaining tab: callback fires exactly once, indicator updates
        for (pair in
            listOf(
                "home_bottom_cart_tab" to { cartHits },
                "home_bottom_favorite_tab" to { favHits },
                "home_bottom_order_tab" to { orderHits },
                "home_bottom_profile_tab" to { profileHits },
            )) {
            val node = composeRule.onNodeWithTag(pair.first)
            node.performClick()
            node.assertIsSelected().performClick()
            composeRule.waitForIdle()
            assertEquals("Expected single invocation for ${pair.first}", 1, pair.second())
        }
    }
}
