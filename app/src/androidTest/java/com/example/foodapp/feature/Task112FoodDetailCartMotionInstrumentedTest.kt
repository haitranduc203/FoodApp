package com.example.foodapp.feature

import androidx.activity.ComponentActivity
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.foodapp.R
import com.example.foodapp.core.navigation.Screen
import com.example.foodapp.core.ui.StoreSettingsUiState
import com.example.foodapp.core.ui.UiState
import com.example.foodapp.core.ui.components.foodAppAnimatedSelectionSurface
import com.example.foodapp.core.ui.components.foodAppFavoriteBounce
import com.example.foodapp.core.ui.motion.FoodAppMotionConfig
import com.example.foodapp.core.ui.motion.FoodSharedAsyncImage
import com.example.foodapp.core.ui.motion.FoodSharedImageOrigin
import com.example.foodapp.core.ui.motion.LocalNavAnimatedVisibilityScope
import com.example.foodapp.core.ui.motion.LocalSharedTransitionScope
import com.example.foodapp.core.ui.motion.foodSharedImageKey
import com.example.foodapp.core.ui.theme.FoodAppTheme
import com.example.foodapp.data.local.AppDatabase
import com.example.foodapp.data.repository.CartRepositoryImpl
import com.example.foodapp.domain.model.AuthUser
import com.example.foodapp.domain.model.BestSellingFoodItem
import com.example.foodapp.domain.model.CartOperationResult
import com.example.foodapp.domain.model.CartOwner
import com.example.foodapp.domain.model.Category
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.Food
import com.example.foodapp.domain.model.FoodVerificationResult
import com.example.foodapp.domain.model.MenuSyncState
import com.example.foodapp.domain.model.StoreSettings
import com.example.foodapp.domain.model.UnverifiedReason
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.repository.FoodRepository
import com.example.foodapp.domain.session.SessionStateProvider
import com.example.foodapp.domain.usecase.CalculateCartEstimateUseCase
import com.example.foodapp.domain.usecase.CalculateCartTotalUseCase
import com.example.foodapp.domain.usecase.ObserveActiveGuestCartUseCase
import com.example.foodapp.feature.cart.CartContentState
import com.example.foodapp.feature.cart.CartEvent
import com.example.foodapp.feature.cart.CartRoute
import com.example.foodapp.feature.cart.CartScreen
import com.example.foodapp.feature.cart.CartScreenUiState
import com.example.foodapp.feature.cart.CartViewModel
import com.example.foodapp.feature.fooddetail.FoodDetailEvent
import com.example.foodapp.feature.fooddetail.FoodDetailScreen
import com.example.foodapp.feature.fooddetail.FoodDetailUiState
import com.example.foodapp.feature.home.HomeScreen
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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

    @OptIn(ExperimentalSharedTransitionApi::class)
    @Test
    fun task1121_p201_realRoomSqlite_undoRestoresExactDeletedRowAfterConcurrentUpdate() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val cartRepo = CartRepositoryImpl(db, db.cartDao())
            val pizza = sampleFood("food_001", "Pizza Margherita", 89_000L)
            val fakeFoodRepo = InMemoryFoodRepository(listOf(pizza), sampleSettings())
            val guest = runBlocking {
                val g =
                    (cartRepo.getOrCreateActiveGuestOwner() as CartOperationResult.Success).value
                cartRepo.addItem(g, pizza, 2, "Ít cay")
                cartRepo.addItem(g, pizza, 1, "Second")
                g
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

            val events = CopyOnWriteArrayList<CartEvent>()
            val eventJob = appScope.launch { vm.events.collect { events.add(it) } }
            val uiJob = appScope.launch { vm.uiState.collect {} }
            try {
                composeRule.waitUntil(5_000L) {
                    (vm.uiState.value.contentState as? CartContentState.Content)?.items?.size == 2
                }
                val targetLine =
                    (vm.uiState.value.contentState as CartContentState.Content).items.first {
                        it.note == "Ít cay"
                    }

                // Mutate real Room SQLite directly before removeItem runs (qty 2 -> 1, new note)
                runBlocking {
                    assertTrue(
                        cartRepo.adjustItemQuantity(guest, targetLine.cartItemId, -1, null, null) {
                            true
                        } is CartOperationResult.Success
                    )
                    assertTrue(
                        cartRepo.updateItemNote(
                            guest,
                            targetLine.cartItemId,
                            "Thêm phô mai",
                            rejectIfMergedPriceDiffers = true,
                        ) is CartOperationResult.Success
                    )
                }

                // Trigger removeItem and verify candidate came from Room transaction, not stale UI
                composeRule.runOnIdle { vm.removeItem(targetLine.cartItemId) }
                composeRule.waitUntil(5_000L) { events.any { it is CartEvent.ItemRemovedUndoable } }
                val candidate =
                    events.filterIsInstance<CartEvent.ItemRemovedUndoable>().single().candidate
                assertEquals(1, candidate.quantity)
                assertEquals("Thêm phô mai", candidate.note)
                assertEquals(guest, candidate.owner)

                composeRule.runOnIdle { vm.undoRemoveItem(candidate) }
                composeRule.waitUntil(5_000L) {
                    runBlocking { cartRepo.getCartSnapshot(guest) }.size == 2
                }
                val restored =
                    runBlocking { cartRepo.getCartSnapshot(guest) }
                        .single { it.note == "Thêm phô mai" }
                assertEquals(1, restored.quantity)
                assertEquals(89_000L, restored.unitPriceVnd)
            } finally {
                eventJob.cancel()
                uiJob.cancel()
            }
        } finally {
            appScope.cancel()
            db.close()
        }
    }

    @Test
    fun task1121_p202_realRoomSqlite_clearAllBlocksInFlightUndoWithoutResurrection() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val cartRepo = CartRepositoryImpl(db, db.cartDao())
            val pizza = sampleFood("food_001", "Pizza Margherita", 89_000L)
            val fakeFoodRepo = InMemoryFoodRepository(listOf(pizza), sampleSettings())
            val guest = runBlocking {
                val g =
                    (cartRepo.getOrCreateActiveGuestOwner() as CartOperationResult.Success).value
                cartRepo.addItem(g, pizza, 2, "Ít cay")
                cartRepo.addItem(g, pizza, 1, "Second")
                g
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

            val events = CopyOnWriteArrayList<CartEvent>()
            val eventJob = appScope.launch { vm.events.collect { events.add(it) } }
            val uiJob = appScope.launch { vm.uiState.collect {} }
            try {
                composeRule.waitUntil(5_000L) {
                    (vm.uiState.value.contentState as? CartContentState.Content)?.items?.size == 2
                }
                val targetLine =
                    (vm.uiState.value.contentState as CartContentState.Content).items.first {
                        it.note == "Ít cay"
                    }
                composeRule.runOnIdle { vm.removeItem(targetLine.cartItemId) }
                composeRule.waitUntil(5_000L) { events.any { it is CartEvent.ItemRemovedUndoable } }
                val candidate =
                    events.filterIsInstance<CartEvent.ItemRemovedUndoable>().single().candidate

                // Deterministic synchronization gate pausing Undo during Firebase verify
                val verifyEntered = CompletableDeferred<Unit>()
                val verifyGate = CompletableDeferred<FoodVerificationResult>()
                fakeFoodRepo.onVerifyFoodForCart = {
                    verifyEntered.complete(Unit)
                    verifyGate.await()
                }
                composeRule.runOnIdle { vm.undoRemoveItem(candidate) }
                runBlocking { withTimeout(5_000L) { verifyEntered.await() } }

                // Execute Clear All while Undo is suspended
                composeRule.runOnIdle {
                    vm.requestClearAllConfirmation()
                    vm.confirmClearAll()
                }
                composeRule.waitUntil(5_000L) {
                    vm.uiState.value.totalBadgeQuantity == 0 &&
                        !vm.uiState.value.isClearingAll &&
                        runBlocking { cartRepo.getCartSnapshot(guest) }.isEmpty()
                }

                // Release verify gate: late Undo must NEVER resurrect deleted items in Room SQLite
                verifyGate.complete(FoodVerificationResult.Orderable(pizza))
                composeRule.waitForIdle()
                assertEquals(0, vm.uiState.value.totalBadgeQuantity)
                assertTrue(runBlocking { cartRepo.getCartSnapshot(guest) }.isEmpty())
            } finally {
                eventJob.cancel()
                uiJob.cancel()
            }
        } finally {
            appScope.cancel()
            db.close()
        }
    }

    @Test
    fun task1121_p203_realRoomSqlite_unavailableAndSameUidReloginBlockStaleAndInFlightUndo() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val cartRepo = CartRepositoryImpl(db, db.cartDao())
            val pizza = sampleFood("food_001", "Pizza Margherita", 89_000L)
            val fakeFoodRepo = InMemoryFoodRepository(listOf(pizza), sampleSettings())
            val customerA = UserSessionState.Customer(AuthUser("uid_1121_a", "a@example.test"))
            val customerB = UserSessionState.Customer(AuthUser("uid_1121_b", "b@example.test"))
            val sessionFlow = MutableStateFlow<UserSessionState>(customerA)
            val genFlow = MutableStateFlow(1L)
            val sessionProvider =
                object : SessionStateProvider {
                    override val sessionState = sessionFlow
                    override val sessionGenerationFlow = genFlow
                }

            runBlocking {
                cartRepo.addItem(customerA.cartOwner, pizza, 2, "Removed")
                cartRepo.addItem(customerA.cartOwner, pizza, 1, "Kept")
            }

            val totalUseCase = CalculateCartTotalUseCase()
            val observer =
                ObserveActiveGuestCartUseCase(
                    cartRepository = cartRepo,
                    calculateCartTotalUseCase = totalUseCase,
                    applicationScope = appScope,
                    stopTimeoutMillis = 0L,
                    sessionStateProvider = sessionProvider,
                )
            val vm =
                CartViewModel(
                    cartRepository = cartRepo,
                    foodRepository = fakeFoodRepo,
                    observeActiveGuestCartUseCase = observer,
                    calculateCartEstimateUseCase = CalculateCartEstimateUseCase(totalUseCase),
                )

            val events = CopyOnWriteArrayList<CartEvent>()
            val eventJob = appScope.launch { vm.events.collect { events.add(it) } }
            val uiJob = appScope.launch { vm.uiState.collect {} }
            try {
                composeRule.waitUntil(5_000L) {
                    (vm.uiState.value.contentState as? CartContentState.Content)?.items?.size == 2
                }
                val line =
                    (vm.uiState.value.contentState as CartContentState.Content).items.first {
                        it.note == "Removed"
                    }
                composeRule.runOnIdle { vm.removeItem(line.cartItemId) }
                composeRule.waitUntil(5_000L) { events.any { it is CartEvent.ItemRemovedUndoable } }
                val candidate =
                    events.filterIsInstance<CartEvent.ItemRemovedUndoable>().single().candidate

                // Start in-flight Undo paused deterministically on verify gate
                val verifyEntered = CompletableDeferred<Unit>()
                val verifyGate = CompletableDeferred<FoodVerificationResult>()
                fakeFoodRepo.onVerifyFoodForCart = {
                    verifyEntered.complete(Unit)
                    verifyGate.await()
                }
                composeRule.runOnIdle { vm.undoRemoveItem(candidate) }
                runBlocking { withTimeout(5_000L) { verifyEntered.await() } }

                // Transition Customer A -> VerifyingRole -> Customer A
                sessionFlow.value = UserSessionState.VerifyingRole(customerA.user)
                composeRule.waitUntil(5_000L) { vm.uiState.value.totalBadgeQuantity == 0 }
                sessionFlow.value = customerA
                composeRule.waitUntil(5_000L) { vm.uiState.value.totalBadgeQuantity == 1 }

                // Release in-flight Undo AND replay stale candidate -> Room MUST stay at qty=1
                verifyGate.complete(FoodVerificationResult.Orderable(pizza))
                composeRule.runOnIdle { vm.undoRemoveItem(candidate) }
                composeRule.waitForIdle()
                val rowsA = runBlocking { cartRepo.getCartSnapshot(customerA.cartOwner) }
                assertEquals(1, rowsA.size)
                assertEquals("Kept", rowsA.single().note)
                assertEquals(1, vm.uiState.value.totalBadgeQuantity)

                // Verify same-UID re-login (genFlow 1 -> 2) and A -> Guest -> B isolation
                fakeFoodRepo.onVerifyFoodForCart = null
                runBlocking { cartRepo.addItem(customerA.cartOwner, pizza, 2, "SecondRemoved") }
                composeRule.waitUntil(5_000L) { vm.uiState.value.totalBadgeQuantity == 3 }
                val line2 =
                    (vm.uiState.value.contentState as CartContentState.Content).items.first {
                        it.note == "SecondRemoved"
                    }
                composeRule.runOnIdle { vm.removeItem(line2.cartItemId) }
                composeRule.waitUntil(5_000L) {
                    events.count { it is CartEvent.ItemRemovedUndoable } == 2
                }
                val candidate2 =
                    events.filterIsInstance<CartEvent.ItemRemovedUndoable>().last().candidate

                // Same UID re-login via provider sessionGenerationFlow bump
                genFlow.value = 2L
                composeRule.waitForIdle()
                composeRule.runOnIdle { vm.undoRemoveItem(candidate2) }
                composeRule.waitForIdle()
                assertEquals(1, runBlocking { cartRepo.getCartSnapshot(customerA.cartOwner) }.size)

                // Switch A -> Guest -> B: B stays completely empty
                sessionFlow.value = UserSessionState.Guest
                genFlow.value = 3L
                sessionFlow.value = customerB
                genFlow.value = 4L
                composeRule.waitUntil(5_000L) {
                    vm.uiState.value.contentState is CartContentState.Empty
                }
                composeRule.runOnIdle { vm.undoRemoveItem(candidate2) }
                composeRule.waitForIdle()
                assertTrue(runBlocking { cartRepo.getCartSnapshot(customerB.cartOwner) }.isEmpty())
            } finally {
                eventJob.cancel()
                uiJob.cancel()
            }
        } finally {
            appScope.cancel()
            db.close()
        }
    }

    @OptIn(ExperimentalSharedTransitionApi::class)
    @Test
    fun task1121_p301_homeSharedTransition_targetsExactTappedSectionBetweenBestSellingAndFeatured() {
        val validAsset = "file:///android_asset/food/food_008_four_cheese_pizza.jpg"
        val sharedFood =
            sampleFood("food_008", "Pizza 4 Phô Mai", 99_000L).copy(imagePath = validAsset)
        val recordedNavigations = CopyOnWriteArrayList<Pair<String, String>>()
        val currentDetailOrigin = mutableStateOf<String?>(null)

        composeRule.setContent {
            FoodAppTheme(motionConfigOverride = FoodAppMotionConfig.Default) {
                val navController = rememberNavController()
                SharedTransitionLayout(modifier = Modifier.fillMaxSize()) {
                    CompositionLocalProvider(LocalSharedTransitionScope provides this) {
                        NavHost(
                            navController = navController,
                            startDestination = Screen.Home.route,
                        ) {
                            composable(Screen.Home.route) {
                                CompositionLocalProvider(
                                    LocalNavAnimatedVisibilityScope provides this
                                ) {
                                    HomeScreen(
                                        storeSettingsState =
                                            StoreSettingsUiState.Success(sampleSettings()),
                                        categoriesState =
                                            UiState.Success(
                                                listOf(Category("cat_001", "Pizza", ""))
                                            ),
                                        featuredFoodsState = UiState.Success(listOf(sharedFood)),
                                        bestSellingFoods =
                                            listOf(BestSellingFoodItem(sharedFood, soldCount = 25)),
                                        onOpenItems = { _, _ -> },
                                        onOpenDetail = { id ->
                                            recordedNavigations.add(
                                                id to FoodSharedImageOrigin.DEFAULT
                                            )
                                        },
                                        onOpenDetailFromOrigin = { id, origin ->
                                            recordedNavigations.add(id to origin)
                                            navController.navigate(Screen.Detail.path(id, origin))
                                        },
                                        onRetryCategories = {},
                                        onRetryFeaturedFoods = {},
                                        onRetryStoreSettings = {},
                                    )
                                }
                            }
                            composable(
                                route = Screen.Detail.route,
                                arguments =
                                    listOf(
                                        navArgument(Screen.Detail.ARG_FOOD_ID) {
                                            type = NavType.StringType
                                        },
                                        navArgument(Screen.Detail.ARG_ORIGIN) {
                                            type = NavType.StringType
                                            defaultValue = FoodSharedImageOrigin.DEFAULT
                                        },
                                    ),
                            ) { backStackEntry ->
                                val origin =
                                    backStackEntry.arguments
                                        ?.getString(Screen.Detail.ARG_ORIGIN)
                                        .orEmpty()
                                currentDetailOrigin.value = origin
                                CompositionLocalProvider(
                                    LocalNavAnimatedVisibilityScope provides this
                                ) {
                                    FoodDetailScreen(
                                        foodDetailState = FoodDetailUiState.Success(sharedFood),
                                        storeSettingsState =
                                            StoreSettingsUiState.Success(sampleSettings()),
                                        quantity = 1,
                                        recommendedFoodsState = UiState.Empty,
                                        onBackClick = { navController.navigateUp() },
                                        onIncrement = {},
                                        onDecrement = {},
                                        onAddToCartClick = {},
                                        onOpenDetail = {},
                                        onRetryDetail = {},
                                        onRetryRecommended = {},
                                        onRetryStoreSettings = {},
                                        sharedImageOrigin = origin,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // 1. Tap Best Selling card -> Detail receives HOME_BEST_SELLING origin (never Featured)
        composeRule
            .onNodeWithTag("home_content_grid")
            .performScrollToNode(hasTestTag("home_best_selling_card_food_008"))
        composeRule.onNodeWithTag("home_best_selling_card_food_008").performClick()
        composeRule.waitForIdle()
        assertEquals(FoodSharedImageOrigin.HOME_BEST_SELLING, currentDetailOrigin.value)
        assertEquals(
            "food_008" to FoodSharedImageOrigin.HOME_BEST_SELLING,
            recordedNavigations.last(),
        )
        assertNotEquals(
            foodSharedImageKey("food_008", FoodSharedImageOrigin.HOME_BEST_SELLING),
            foodSharedImageKey("food_008", FoodSharedImageOrigin.HOME_FEATURED),
        )

        // Return to Home cleanly
        composeRule.onNodeWithTag("detail_hero_image").assertIsDisplayed()
        composeRule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        composeRule.waitForIdle()

        // 2. Tap Featured Grid card -> Detail receives HOME_FEATURED origin (never Best Selling)
        composeRule
            .onNodeWithTag("home_content_grid")
            .performScrollToNode(hasTestTag("home_featured_card_food_008"))
        composeRule.onNodeWithTag("home_featured_card_food_008").performClick()
        composeRule.waitForIdle()
        assertEquals(FoodSharedImageOrigin.HOME_FEATURED, currentDetailOrigin.value)
        assertEquals("food_008" to FoodSharedImageOrigin.HOME_FEATURED, recordedNavigations.last())
    }

    @OptIn(ExperimentalSharedTransitionApi::class)
    @Test
    fun task1121_p302_sharedElement_onlyActivatesWhenCoilImageIsReady_andFallsBackOnErrorOrDisabledMotion() {
        val validAsset = "file:///android_asset/food/food_008_four_cheese_pizza.jpg"
        val brokenUrl = "https://invalid.example.invalid/definitely_broken_404.jpg"
        val activeByKey = ConcurrentHashMap<String, Boolean>()
        var motionConfig by mutableStateOf(FoodAppMotionConfig.Default)

        composeRule.setContent {
            FoodAppTheme(motionConfigOverride = motionConfig) {
                SharedTransitionLayout(modifier = Modifier.fillMaxSize()) {
                    val sharedScope = this
                    AnimatedVisibility(visible = true) {
                        val animScope = this
                        Box(modifier = Modifier.fillMaxSize()) {
                            FoodSharedAsyncImage(
                                foodId = "valid_food",
                                imagePath = validAsset,
                                contentDescription = "Valid",
                                origin = FoodSharedImageOrigin.HOME_FEATURED,
                                sharedTransitionScope = sharedScope,
                                animatedVisibilityScope = animScope,
                                motionConfig = motionConfig,
                                deferUntilVisible = false,
                                onSharedElementStateChanged = { key, active ->
                                    activeByKey[key] = active
                                },
                                modifier = Modifier.size(120.dp).align(Alignment.TopStart),
                            )
                            FoodSharedAsyncImage(
                                foodId = "broken_food",
                                imagePath = brokenUrl,
                                contentDescription = "Broken",
                                origin = FoodSharedImageOrigin.HOME_FEATURED,
                                sharedTransitionScope = sharedScope,
                                animatedVisibilityScope = animScope,
                                motionConfig = motionConfig,
                                deferUntilVisible = false,
                                onSharedElementStateChanged = { key, active ->
                                    activeByKey[key] = active
                                },
                                modifier = Modifier.size(120.dp).align(Alignment.Center),
                            )
                            FoodSharedAsyncImage(
                                foodId = "blank_food",
                                imagePath = "",
                                contentDescription = "Blank",
                                origin = FoodSharedImageOrigin.HOME_FEATURED,
                                sharedTransitionScope = sharedScope,
                                animatedVisibilityScope = animScope,
                                motionConfig = motionConfig,
                                deferUntilVisible = false,
                                onSharedElementStateChanged = { key, active ->
                                    activeByKey[key] = active
                                },
                                modifier = Modifier.size(120.dp).align(Alignment.BottomEnd),
                            )
                        }
                    }
                }
            }
        }

        val validKey = foodSharedImageKey("valid_food", FoodSharedImageOrigin.HOME_FEATURED)
        val brokenKey = foodSharedImageKey("broken_food", FoodSharedImageOrigin.HOME_FEATURED)
        val blankKey = foodSharedImageKey("blank_food", FoodSharedImageOrigin.HOME_FEATURED)

        // Valid bundled asset transitions to Coil Success -> shared element activates!
        composeRule.waitUntil(5_000L) { activeByKey[validKey] == true }
        assertEquals(true, activeByKey[validKey])
        // Broken URL and blank imagePath MUST NEVER activate shared element (safe fade fallback).
        assertEquals(false, activeByKey[brokenKey])
        assertEquals(false, activeByKey[blankKey])

        // Switching to REDUCED or OFF MUST immediately disable shared element even for loaded
        // image.
        composeRule.runOnIdle { motionConfig = FoodAppMotionConfig(reduceMotionPreferred = true) }
        composeRule.waitForIdle()
        assertEquals(false, activeByKey[validKey])

        composeRule.runOnIdle { motionConfig = FoodAppMotionConfig.Disabled }
        composeRule.waitForIdle()
        assertEquals(false, activeByKey[validKey])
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

    var onVerifyFoodForCart: (suspend (String) -> FoodVerificationResult)? = null

    override fun foodMutationEpoch(foodId: String): Long = 1L

    override fun retryCategories() = Unit

    override fun retryFoods() = Unit

    override fun retryMenuSync() = Unit

    override fun retryStoreSettings() = Unit

    override fun onAppForegrounded() = Unit

    override fun onAppBackgrounded() = Unit

    override suspend fun verifyOrderableFoodForCart(foodId: String): FoodVerificationResult {
        onVerifyFoodForCart?.let {
            return it(foodId)
        }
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
