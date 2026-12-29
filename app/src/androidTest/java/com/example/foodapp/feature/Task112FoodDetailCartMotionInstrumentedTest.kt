package com.example.foodapp.feature

import androidx.activity.ComponentActivity
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReusableContentHost
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.foodapp.R
import com.example.foodapp.core.ui.StoreSettingsUiState
import com.example.foodapp.core.ui.UiState
import com.example.foodapp.core.ui.components.foodAppAnimatedSelectionSurface
import com.example.foodapp.core.ui.components.foodAppFavoriteBounce
import com.example.foodapp.core.ui.motion.FoodAppMotionConfig
import com.example.foodapp.core.ui.theme.FoodAppTheme
import com.example.foodapp.data.local.AppDatabase
import com.example.foodapp.data.repository.CartRepositoryImpl
import com.example.foodapp.domain.model.CartOperationResult
import com.example.foodapp.domain.model.CartOwner
import com.example.foodapp.domain.model.Category
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.Food
import com.example.foodapp.domain.model.FoodVerificationResult
import com.example.foodapp.domain.model.MenuSyncState
import com.example.foodapp.domain.model.StoreSettings
import com.example.foodapp.domain.model.UnverifiedReason
import com.example.foodapp.domain.repository.FoodRepository
import com.example.foodapp.domain.usecase.CalculateCartEstimateUseCase
import com.example.foodapp.domain.usecase.CalculateCartTotalUseCase
import com.example.foodapp.domain.usecase.ObserveActiveGuestCartUseCase
import com.example.foodapp.feature.cart.CartContentState
import com.example.foodapp.feature.cart.CartRoute
import com.example.foodapp.feature.cart.CartScreen
import com.example.foodapp.feature.cart.CartScreenUiState
import com.example.foodapp.feature.cart.CartViewModel
import com.example.foodapp.feature.fooddetail.FoodDetailEvent
import com.example.foodapp.feature.fooddetail.FoodDetailScreen
import com.example.foodapp.feature.fooddetail.FoodDetailUiState
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Task112FoodDetailCartMotionInstrumentedTest {

    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun sampleSettings(
        shippingFeeVnd: Long = 15_000L,
        freeShippingThresholdVnd: Long = 150_000L,
    ) =
        StoreSettings(
            storeName = "Love Food Kitchen",
            address = "125 Nguyễn Thị Minh Khai, Quận 1",
            phone = "0901234567",
            isAcceptingOrders = true,
            openingTime = "08:00",
            closingTime = "22:00",
            timezone = "Asia/Ho_Chi_Minh",
            shippingFeeVnd = shippingFeeVnd,
            freeShippingThresholdVnd = freeShippingThresholdVnd,
            minimumOrderVnd = 30_000L,
            estimatedPreparationMinutes = 20,
            updatedAt = 1_797_210_000_000L,
        )

    private fun sampleFood(
        id: String = "food_001",
        name: String = "Pizza phô mai Margherita",
        priceVnd: Long = 89_000L,
        imagePath: String = "file:///android_asset/food/margherita.jpg",
        isAvailable: Boolean = true,
    ) =
        Food(
            id = id,
            categoryId = "cat_001",
            name = name,
            description = "Đế bánh mỏng giòn cùng phô mai tươi.",
            priceVnd = priceVnd,
            imagePath = imagePath,
            rating = 4.8,
            preparationTimeMinutes = 15,
            calories = 520,
            isActive = true,
            isAvailable = isAvailable,
            isFeatured = true,
            createdAt = 1L,
            updatedAt = 1L,
        )

    private fun countNonWhiteWidth(tag: String): Int {
        val bitmap = composeRule.onNodeWithTag(tag).captureToImage().asAndroidBitmap()
        val y = bitmap.height / 2
        var minX = bitmap.width
        var maxX = -1
        for (x in 0 until bitmap.width) {
            val px = bitmap.getPixel(x, y)
            if (px != android.graphics.Color.WHITE) {
                if (x < minX) minX = x
                if (x > maxX) maxX = x
            }
        }
        return if (maxX >= minX) (maxX - minX + 1) else 0
    }

    @Test
    fun p301_favoriteBounceNode_detachReuseItemChangeAndDisabledMotion_neverStuckMidScale() {
        var active by mutableStateOf(true)
        var itemId by mutableStateOf("food_001")
        var favorite by mutableStateOf(false)
        var motionConfig by mutableStateOf(FoodAppMotionConfig.Default)

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(200.dp).background(Color.White).testTag("fav_canvas"),
            ) {
                ReusableContentHost(active = active) {
                    Box(
                        modifier =
                            Modifier.size(100.dp)
                                .foodAppFavoriteBounce(
                                    itemId = itemId,
                                    isFavorite = favorite,
                                    motionConfig = motionConfig,
                                )
                                .background(Color.Red)
                    )
                }
            }
        }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()
        val baseWidth = countNonWhiteWidth("fav_canvas")
        assertTrue("Expected non-zero base width, got $baseWidth", baseWidth > 0)

        // Start favorite bounce, capture mid-flight shrink, then detach/re-attach the SAME node
        composeRule.runOnIdle { favorite = true }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()
        val midWidth = countNonWhiteWidth("fav_canvas")
        assertTrue(
            "Expected bounce start scale < 1f ($midWidth < $baseWidth)",
            midWidth < baseWidth,
        )

        composeRule.runOnIdle { active = false }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()
        composeRule.runOnIdle { active = true }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()

        val afterReuseWidth = countNonWhiteWidth("fav_canvas")
        val expectedFavoriteWidth = baseWidth * 1.12f
        assertTrue(
            "After detach+reattach, scale must snap to 1.12x ($expectedFavoriteWidth), got $afterReuseWidth",
            abs(afterReuseWidth - expectedFavoriteWidth) <= 6f,
        )

        // Advance clock -> must stay stably at 1.12x (no replay!)
        composeRule.mainClock.advanceTimeBy(400L)
        composeRule.waitForIdle()
        val settledWidth = countNonWhiteWidth("fav_canvas")
        assertTrue(
            "Expected settled favorite width near $expectedFavoriteWidth, got $settledWidth",
            abs(settledWidth - expectedFavoriteWidth) <= 6f,
        )

        // Reusing node for a different item with favorite=false snaps cleanly to 1.0x without
        // bounce
        composeRule.runOnIdle {
            itemId = "food_002"
            favorite = false
        }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()
        val differentItemWidth = countNonWhiteWidth("fav_canvas")
        assertTrue(
            "Different item reuse must snap to 1.0x ($baseWidth), got $differentItemWidth",
            abs(differentItemWidth - baseWidth) <= 4,
        )

        // Disabled motion snaps immediately to 1.12x on toggle
        composeRule.runOnIdle {
            motionConfig = FoodAppMotionConfig.Disabled
            favorite = true
        }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()
        val disabledWidth = countNonWhiteWidth("fav_canvas")
        assertTrue(
            "Disabled motion must snap immediately to 1.12x ($expectedFavoriteWidth), got $disabledWidth",
            abs(disabledWidth - expectedFavoriteWidth) <= 6f,
        )
    }

    @Test
    fun p302_categorySelectionSurface_animatesColorSmoothlyAtFull_andSnapsAtReducedOrOff() {
        val unselectedColor = Color(0xFF202020)
        val selectedColor = Color(0xFF00C853)
        var selected by mutableStateOf(false)
        var motionConfig by mutableStateOf(FoodAppMotionConfig.Default)

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            Box(
                modifier =
                    Modifier.size(120.dp)
                        .foodAppAnimatedSelectionSurface(
                            itemKey = "cat_001",
                            isSelected = selected,
                            selectedFillColor = selectedColor,
                            unselectedFillColor = unselectedColor,
                            selectedBorderColor = selectedColor,
                            unselectedBorderColor = Color.Transparent,
                            cornerRadius = 0.dp,
                            borderWidth = 0.dp,
                            motionConfig = motionConfig,
                        )
                        .testTag("cat_surface")
            )
        }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()
        val centerUnselected =
            composeRule.onNodeWithTag("cat_surface").captureToImage().asAndroidBitmap().let { bmp ->
                bmp.getPixel(bmp.width / 2, bmp.height / 2)
            }
        assertEquals(unselectedColor.toArgb(), centerUnselected)

        // Toggle selection at FULL motion -> mid-transition pixel must be strictly interpolated
        composeRule.runOnIdle { selected = true }
        composeRule.mainClock.advanceTimeBy(80L)
        composeRule.waitForIdle()
        val centerMid =
            composeRule.onNodeWithTag("cat_surface").captureToImage().asAndroidBitmap().let { bmp ->
                bmp.getPixel(bmp.width / 2, bmp.height / 2)
            }
        assertNotEquals(
            "Expected animated mid-color != unselected",
            unselectedColor.toArgb(),
            centerMid,
        )
        assertNotEquals(
            "Expected animated mid-color != final selected",
            selectedColor.toArgb(),
            centerMid,
        )

        // Settle -> reaches exact selectedColor
        composeRule.mainClock.advanceTimeBy(300L)
        composeRule.waitForIdle()
        val centerSelected =
            composeRule.onNodeWithTag("cat_surface").captureToImage().asAndroidBitmap().let { bmp ->
                bmp.getPixel(bmp.width / 2, bmp.height / 2)
            }
        assertEquals(selectedColor.toArgb(), centerSelected)

        // Reduced / OFF motion -> snaps immediately in a single frame
        composeRule.runOnIdle {
            motionConfig = FoodAppMotionConfig.Disabled
            selected = false
        }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()
        val centerSnapped =
            composeRule.onNodeWithTag("cat_surface").captureToImage().asAndroidBitmap().let { bmp ->
                bmp.getPixel(bmp.width / 2, bmp.height / 2)
            }
        assertEquals(unselectedColor.toArgb(), centerSnapped)
    }

    @Test
    fun foodDetail_quantityPriceTotals_flyToCartOneShot_andReducedMotionFallback() {
        val restorationTester = StateRestorationTester(composeRule)
        val food = sampleFood(priceVnd = 89_000L)
        var qty by mutableIntStateOf(1)
        var badge by mutableIntStateOf(0)
        var addedEvent by mutableStateOf<FoodDetailEvent.AddedToCart?>(null)
        var motionConfig by mutableStateOf(FoodAppMotionConfig.Default)

        composeRule.mainClock.autoAdvance = false
        restorationTester.setContent {
            FoodAppTheme(motionConfigOverride = motionConfig) {
                FoodDetailScreen(
                    foodDetailState = FoodDetailUiState.Success(food),
                    storeSettingsState = StoreSettingsUiState.Success(sampleSettings()),
                    quantity = qty,
                    recommendedFoodsState = UiState.Empty,
                    onBackClick = {},
                    onIncrement = { qty++ },
                    onDecrement = { if (qty > 1) qty-- },
                    onAddToCartClick = {
                        badge += qty
                        addedEvent =
                            FoodDetailEvent.AddedToCart(
                                foodName = food.name,
                                quantity = qty,
                                eventId = 101L,
                                foodId = food.id,
                                imagePath = food.imagePath,
                            )
                    },
                    onOpenDetail = {},
                    onRetryDetail = {},
                    onRetryRecommended = {},
                    onRetryStoreSettings = {},
                    cartBadgeCount = badge,
                    addedToCartEvent = addedEvent,
                )
            }
        }
        composeRule.mainClock.advanceTimeBy(100L)
        composeRule.waitForIdle()

        // Rapid taps update quantity and footer total accurately
        composeRule.onNodeWithTag("detail_increment_button").performClick()
        composeRule.onNodeWithTag("detail_increment_button").performClick()
        composeRule.mainClock.advanceTimeBy(300L)
        composeRule.waitForIdle()
        assertEquals(3, qty)
        composeRule.onNodeWithTag("detail_quantity_value").assertIsDisplayed()
        composeRule.onNodeWithText("267.000 ₫").assertIsDisplayed()

        // Before Room commit event, no fly-to-cart token exists
        composeRule.onNodeWithTag("detail_fly_to_cart_token").assertDoesNotExist()

        // Commit add-to-cart -> fly-to-cart token appears while flying, then completes cleanly
        composeRule.onNodeWithTag("detail_add_to_cart_bar").performClick()
        composeRule.mainClock.advanceTimeBy(64L)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("detail_fly_to_cart_token").assertIsDisplayed()

        composeRule.mainClock.advanceTimeBy(500L)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("detail_fly_to_cart_token").assertDoesNotExist()

        // State restoration with same eventId MUST NOT replay fly-to-cart
        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.mainClock.advanceTimeBy(64L)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("detail_fly_to_cart_token").assertDoesNotExist()

        // With motion disabled (0x), even a brand-new eventId MUST NOT render fly-to-cart token
        composeRule.runOnIdle {
            motionConfig = FoodAppMotionConfig.Disabled
            addedEvent =
                FoodDetailEvent.AddedToCart(
                    foodName = food.name,
                    quantity = 1,
                    eventId = 202L,
                    foodId = food.id,
                    imagePath = food.imagePath,
                )
        }
        composeRule.mainClock.advanceTimeBy(64L)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("detail_fly_to_cart_token").assertDoesNotExist()
    }

    @OptIn(ExperimentalSharedTransitionApi::class)
    @Test
    fun cartRealRoom_swipeAndAccessibleDelete_undoRestores_andBlocksCrossAccountAndUnverified() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db =
            Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
                .allowMainThreadQueries()
                .build()
        val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        try {
            val cartRepo = CartRepositoryImpl(db, db.cartDao())
            val pizza = sampleFood(id = "food_001", name = "Pizza Margherita", priceVnd = 89_000L)
            val burger = sampleFood(id = "food_002", name = "Burger Bò", priceVnd = 65_000L)
            val fakeFoodRepo = InMemoryFoodRepository(listOf(pizza, burger), sampleSettings())

            val ownerA = CartOwner.Account("uid_a")
            val ownerB = CartOwner.Account("uid_b")
            runBlocking {
                cartRepo.addItem(ownerA, pizza, 1, "Ít cay")
                cartRepo.addItem(ownerA, burger, 1, "")
                cartRepo.addItem(ownerB, burger, 2, "B_ONLY")
            }

            val totalUseCase = CalculateCartTotalUseCase()
            val observer =
                ObserveActiveGuestCartUseCase(
                    cartRepository = cartRepo,
                    calculateCartTotalUseCase = totalUseCase,
                    applicationScope = appScope,
                    stopTimeoutMillis = 0L,
                )
            val vm =
                CartViewModel(
                    cartRepository = cartRepo,
                    foodRepository = fakeFoodRepo,
                    observeActiveGuestCartUseCase = observer,
                    calculateCartEstimateUseCase = CalculateCartEstimateUseCase(totalUseCase),
                )

            // Seed guest session via CartRepositoryImpl active guest for full Room flow
            val guestA = runBlocking {
                val g =
                    (cartRepo.getOrCreateActiveGuestOwner() as CartOperationResult.Success).value
                cartRepo.addItem(g, pizza, 1, "Ít cay")
                cartRepo.addItem(g, burger, 1, "")
                g
            }

            composeRule.setContent {
                FoodAppTheme(motionConfigOverride = FoodAppMotionConfig.Default) {
                    // Wrap inside SharedTransitionLayout (LookaheadScope) to prove swipe-to-delete
                    // never crashes with DraggableAnchorsNodeV2 NaN inside Lookahead!
                    SharedTransitionLayout {
                        CartRoute(onBackClick = {}, onBackToMenu = {}, viewModel = vm)
                    }
                }
            }
            composeRule.waitForIdle()

            // Verified subtotal = 89k + 65k = 154k >= 150k -> Free shipping progress bar is
            // displayed!
            composeRule.onNodeWithTag("cart_free_shipping_progress").assertIsDisplayed()

            val initialItems = (vm.uiState.value.contentState as CartContentState.Content).items
            val pizzaLine = initialItems.first { it.foodId == pizza.id }
            val burgerLine = initialItems.first { it.foodId == burger.id }

            // Explicit Delete button meets >= 48dp accessibility touch target
            composeRule
                .onNodeWithTag("cart_remove_${pizzaLine.cartItemId}")
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)

            // Swipe-to-delete removes pizza from Room and shows Undo snackbar
            composeRule.onNodeWithTag("cart_swipe_item_${pizzaLine.cartItemId}").performTouchInput {
                swipeLeft()
            }
            composeRule.waitForIdle()
            val afterSwipeRows = runBlocking { cartRepo.getCartSnapshot(guestA) }
            assertEquals(1, afterSwipeRows.size)
            assertEquals(burger.id, afterSwipeRows.single().foodId)

            // Tap Undo -> restores pizza back into Room SQLite!
            val undoLabel = composeRule.activity.getString(R.string.cart_action_undo)
            composeRule.onNodeWithText(undoLabel).assertIsDisplayed().performClick()
            composeRule.waitForIdle()
            val afterUndoRows = runBlocking { cartRepo.getCartSnapshot(guestA) }
            assertEquals(2, afterUndoRows.size)
            assertTrue(afterUndoRows.any { it.foodId == pizza.id && it.note == "Ít cay" })

            // Unverified StoreSettings MUST hide the free-shipping progress bar immediately
            fakeFoodRepo.storeSettingsFlow.value = DataStreamState.Loading
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("cart_free_shipping_progress").assertDoesNotExist()
            fakeFoodRepo.storeSettingsFlow.value = DataStreamState.Success(sampleSettings())
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("cart_free_shipping_progress").assertIsDisplayed()

            // Remove burger, then switch guest session A -> B -> Undo snackbar dismisses & never
            // writes to B
            composeRule.onNodeWithTag("cart_remove_${burgerLine.cartItemId}").performClick()
            composeRule.waitForIdle()
            val guestB = runBlocking {
                (cartRepo.startNewGuestSession() as CartOperationResult.Success).value
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("cart_empty_illustration").assertIsDisplayed()
            assertTrue(runBlocking { cartRepo.getCartSnapshot(guestB) }.isEmpty())
            assertFalse(
                runBlocking { cartRepo.getCartSnapshot(guestB) }.any { it.foodId == burger.id }
            )
        } finally {
            appScope.cancel()
            db.close()
        }
    }

    @Test
    fun cartEmptyIllustration_rendersCleanlyAtFont15xAndDisabledMotion() {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = 1.5f)
            ) {
                FoodAppTheme(motionConfigOverride = FoodAppMotionConfig.Disabled) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        CartScreen(
                            uiState =
                                CartScreenUiState(
                                    contentState = CartContentState.Empty,
                                    storeSettingsState =
                                        StoreSettingsUiState.Success(sampleSettings()),
                                ),
                            onBackClick = {},
                            onBackToMenu = {},
                            onIncrementQuantity = {},
                            onDecrementQuantity = {},
                            onRemoveItem = {},
                            onEditNoteClick = {},
                            onDraftNoteChange = {},
                            onSaveNote = {},
                            onConfirmUpdatePrice = {},
                            onRequestClearAll = {},
                            onConfirmClearAll = {},
                            onDismissDialog = {},
                            onDismissMessage = {},
                            onRetryCartRead = {},
                            onRetryMenuSync = {},
                            onRetryStoreSettings = {},
                            snackbarHostState = remember { SnackbarHostState() },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("cart_empty_illustration").assertIsDisplayed()
        composeRule
            .onNodeWithText(composeRule.activity.getString(R.string.cart_action_back_to_menu))
            .assertIsDisplayed()
    }
}

private class InMemoryFoodRepository(initialFoods: List<Food>, initialSettings: StoreSettings) :
    FoodRepository {
    val categoriesFlow =
        MutableStateFlow<DataStreamState<List<Category>>>(
            DataStreamState.Success(listOf(Category("cat_001", "Pizza", "")))
        )
    val foodsFlow =
        MutableStateFlow<DataStreamState<List<Food>>>(DataStreamState.Success(initialFoods))
    val storeSettingsFlow =
        MutableStateFlow<DataStreamState<StoreSettings?>>(DataStreamState.Success(initialSettings))
    val menuSyncFlow = MutableStateFlow<MenuSyncState>(MenuSyncState.Verified(1L))
    val invalidFoodIdsFlow = MutableStateFlow<Set<String>>(emptySet())

    override val categoriesState: StateFlow<DataStreamState<List<Category>>> = categoriesFlow
    override val foodsState: StateFlow<DataStreamState<List<Food>>> = foodsFlow
    override val storeSettingsState: StateFlow<DataStreamState<StoreSettings?>> = storeSettingsFlow
    override val menuSyncState: StateFlow<MenuSyncState> = menuSyncFlow
    override val invalidFoodIds: StateFlow<Set<String>> = invalidFoodIdsFlow
    override val lastKnownStoreSettings: StoreSettings?
        get() = (storeSettingsFlow.value as? DataStreamState.Success)?.data

    override val verificationEpoch: Long = 1L

    override fun foodMutationEpoch(foodId: String): Long = 1L

    override fun retryCategories() = Unit

    override fun retryFoods() = Unit

    override fun retryMenuSync() = Unit

    override fun retryStoreSettings() = Unit

    override fun onAppForegrounded() = Unit

    override fun onAppBackgrounded() = Unit

    override suspend fun verifyOrderableFoodForCart(foodId: String): FoodVerificationResult {
        val sync =
            menuSyncFlow.value as? MenuSyncState.Verified
                ?: return FoodVerificationResult.Unverified(UnverifiedReason.DISCONNECTED)
        val foods = (foodsFlow.value as? DataStreamState.Success)?.data ?: emptyList()
        val food =
            foods.firstOrNull { it.id == foodId } ?: return FoodVerificationResult.Unavailable
        if (!food.canBeOrdered) return FoodVerificationResult.OutOfStock(food)
        return FoodVerificationResult.Orderable(
            food = food,
            verifiedSyncGeneration = sync.syncGeneration,
            verificationEpoch = verificationEpoch,
            foodMutationEpoch = foodMutationEpoch(foodId),
        )
    }
}
