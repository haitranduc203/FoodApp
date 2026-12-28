package com.example.foodapp.feature

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.SavedStateHandle
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.foodapp.R
import com.example.foodapp.core.navigation.Screen
import com.example.foodapp.core.navigation.navigateToCartSingleTop
import com.example.foodapp.core.ui.theme.FoodAppTheme
import com.example.foodapp.data.local.AppDatabase
import com.example.foodapp.data.repository.CartRepositoryImpl
import com.example.foodapp.domain.model.CartOperationResult
import com.example.foodapp.domain.model.Category
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.Food
import com.example.foodapp.domain.model.FoodVerificationResult
import com.example.foodapp.domain.model.MenuFilters
import com.example.foodapp.domain.model.MenuSyncState
import com.example.foodapp.domain.model.StoreSettings
import com.example.foodapp.domain.model.UnverifiedReason
import com.example.foodapp.domain.repository.FoodRepository
import com.example.foodapp.domain.usecase.CalculateCartEstimateUseCase
import com.example.foodapp.domain.usecase.CalculateCartTotalUseCase
import com.example.foodapp.domain.usecase.ObserveActiveGuestCartUseCase
import com.example.foodapp.feature.cart.CartContentState
import com.example.foodapp.feature.cart.CartDialogState
import com.example.foodapp.feature.cart.CartRoute
import com.example.foodapp.feature.cart.CartViewModel
import com.example.foodapp.feature.fooddetail.FoodDetailRoute
import com.example.foodapp.feature.fooddetail.FoodDetailViewModel
import com.example.foodapp.feature.home.HomeRoute
import com.example.foodapp.feature.home.HomeViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CartScreenAndNavigationComposeTest {

    @get:Rule val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var roomDb: AppDatabase
    private lateinit var cartRepo: CartRepositoryImpl
    private lateinit var appScope: CoroutineScope
    private lateinit var cartObserver: ObserveActiveGuestCartUseCase
    private val totalUseCase = CalculateCartTotalUseCase()
    private val estimateUseCase = CalculateCartEstimateUseCase(totalUseCase)

    private class FakeCartFlowFoodRepository : FoodRepository {
        val categories = MutableStateFlow<DataStreamState<List<Category>>>(DataStreamState.Loading)
        val foods = MutableStateFlow<DataStreamState<List<Food>>>(DataStreamState.Loading)
        val settings =
            MutableStateFlow<DataStreamState<StoreSettings?>>(DataStreamState.Success(null))
        val menuSync = MutableStateFlow<MenuSyncState>(MenuSyncState.Verified(1L))
        val invalidIds = MutableStateFlow<Set<String>>(emptySet())

        override val categoriesState: StateFlow<DataStreamState<List<Category>>> =
            categories.asStateFlow()
        override val foodsState: StateFlow<DataStreamState<List<Food>>> = foods.asStateFlow()
        override val storeSettingsState: StateFlow<DataStreamState<StoreSettings?>> =
            settings.asStateFlow()
        override val menuSyncState: StateFlow<MenuSyncState> = menuSync.asStateFlow()
        override val invalidFoodIds: StateFlow<Set<String>> = invalidIds.asStateFlow()

        override fun retryCategories() {}

        override fun retryFoods() {}

        override fun retryStoreSettings() {}

        override suspend fun verifyOrderableFoodForCart(foodId: String): FoodVerificationResult {
            val currentSync = menuSync.value
            if (currentSync !is MenuSyncState.Verified) {
                val reason =
                    (currentSync as? MenuSyncState.Unverified)?.reason
                        ?: UnverifiedReason.DISCONNECTED
                return FoodVerificationResult.Unverified(reason)
            }
            val cats =
                (categories.value as? DataStreamState.Success)?.data
                    ?: return FoodVerificationResult.Unverified(
                        UnverifiedReason.VERIFICATION_FAILED
                    )
            val fds =
                (foods.value as? DataStreamState.Success)?.data
                    ?: return FoodVerificationResult.Unverified(
                        UnverifiedReason.VERIFICATION_FAILED
                    )
            val food =
                MenuFilters.findVisibleFoodById(fds, cats, foodId.trim())
                    ?: return FoodVerificationResult.Unavailable
            if (!food.isAvailable) return FoodVerificationResult.OutOfStock(food)
            return if (food.canBeOrdered) {
                FoodVerificationResult.Orderable(
                    food = food,
                    verifiedSyncGeneration = currentSync.syncGeneration,
                )
            } else {
                FoodVerificationResult.Unavailable
            }
        }
    }

    private fun sampleCategory(id: String = "cat_001", name: String = "Pizza") =
        Category(id = id, name = name, imagePath = "file:///android_asset/category/cat1.png")

    private fun sampleFood(
        id: String = "food_001",
        name: String = "Pizza phô mai Margherita",
        priceVnd: Long = 89_000L,
        isAvailable: Boolean = true,
        isActive: Boolean = true,
    ) =
        Food(
            id = id,
            categoryId = "cat_001",
            name = name,
            description = "Mô tả món ăn thử nghiệm Compose.",
            priceVnd = priceVnd,
            imagePath = "file:///android_asset/food/margherita.jpg",
            rating = 4.6,
            preparationTimeMinutes = 15,
            calories = 520,
            isActive = isActive,
            isAvailable = isAvailable,
            isFeatured = true,
            createdAt = 1_794_704_400_000L,
            updatedAt = 1_797_159_600_000L,
        )

    private fun sampleStoreSettings(
        isAcceptingOrders: Boolean = true,
        shippingFeeVnd: Long = 15_000L,
        freeShippingThresholdVnd: Long = 150_000L,
        minimumOrderVnd: Long = 30_000L,
    ) =
        StoreSettings(
            storeName = "Love Food Kitchen",
            address = "125 Nguyễn Thị Minh Khai, Quận 1",
            phone = "0901234567",
            isAcceptingOrders = isAcceptingOrders,
            openingTime = "08:00",
            closingTime = "22:00",
            timezone = "Asia/Ho_Chi_Minh",
            shippingFeeVnd = shippingFeeVnd,
            freeShippingThresholdVnd = freeShippingThresholdVnd,
            minimumOrderVnd = minimumOrderVnd,
            estimatedPreparationMinutes = 20,
            updatedAt = 1_797_210_000_000L,
        )

    @Before
    fun setUp() {
        roomDb =
            Room.inMemoryDatabaseBuilder(composeTestRule.activity, AppDatabase::class.java).build()
        cartRepo = CartRepositoryImpl(roomDb, roomDb.cartDao())
        appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        cartObserver = ObserveActiveGuestCartUseCase(cartRepo, totalUseCase, appScope)
    }

    @After
    fun tearDown() {
        appScope.cancel()
        roomDb.close()
    }

    @Test
    fun tc03_04_homeToDetailToCart_noteMergeLiveBadgeSingleTopAndBackStack() {
        val context = composeTestRule.activity
        val pizza = sampleFood(id = "food_001", priceVnd = 89_000L)
        val foodRepo =
            FakeCartFlowFoodRepository().apply {
                categories.value = DataStreamState.Success(listOf(sampleCategory()))
                foods.value = DataStreamState.Success(listOf(pizza))
                settings.value = DataStreamState.Success(sampleStoreSettings())
            }
        val homeVm = HomeViewModel(foodRepo, cartObserver)
        val detailVm =
            FoodDetailViewModel(
                foodRepository = foodRepo,
                cartRepository = cartRepo,
                observeActiveGuestCartUseCase = cartObserver,
                savedStateHandle = SavedStateHandle(mapOf(Screen.Detail.ARG_FOOD_ID to "food_001")),
            )
        val cartVm =
            CartViewModel(
                cartRepository = cartRepo,
                foodRepository = foodRepo,
                observeActiveGuestCartUseCase = cartObserver,
                calculateCartEstimateUseCase = estimateUseCase,
            )

        lateinit var navController: NavHostController
        composeTestRule.setContent {
            FoodAppTheme {
                navController = rememberNavController()
                NavHost(navController = navController, startDestination = Screen.Home.route) {
                    composable(Screen.Home.route) {
                        HomeRoute(
                            onOpenItems = { _, _ -> },
                            onOpenDetail = { navController.navigate(Screen.Detail.path(it)) },
                            onOpenCart = { navController.navigateToCartSingleTop() },
                            viewModel = homeVm,
                        )
                    }
                    composable(Screen.Detail.route) {
                        FoodDetailRoute(
                            onBackClick = { navController.navigateUp() },
                            onOpenDetail = {},
                            onOpenCart = { navController.navigateToCartSingleTop() },
                            viewModel = detailVm,
                        )
                    }
                    composable(Screen.Cart.route) {
                        CartRoute(
                            onBackClick = { navController.navigateUp() },
                            onBackToMenu = {
                                navController.popBackStack(Screen.Home.route, inclusive = false)
                            },
                            viewModel = cartVm,
                        )
                    }
                }
            }
        }
        composeTestRule.waitForIdle()

        // Rapid double-tap on Cart tab -> single Cart route (no duplicate backstack entries)
        composeTestRule.runOnUiThread {
            navController.navigateToCartSingleTop()
            navController.navigateToCartSingleTop()
        }
        composeTestRule.waitForIdle()
        composeTestRule
            .onNodeWithText(context.getString(R.string.cart_empty_title))
            .assertIsDisplayed()
        composeTestRule
            .onNodeWithText(context.getString(R.string.cart_action_back_to_menu))
            .performClick()
        composeTestRule.waitForIdle()
        assertEquals(Screen.Home.route, navController.currentDestination?.route)

        // Open Detail from Home and wait until draft session + Add button are genuinely ready
        composeTestRule.onNodeWithText("Pizza phô mai Margherita").performClick()
        composeTestRule.waitForIdle()
        assertEquals(Screen.Detail.route, navController.currentDestination?.route)
        composeTestRule.waitUntil(5_000L) {
            detailVm.isDraftSessionReady.value && detailVm.canAddCurrentFoodToCart()
        }

        // TC03-04: Add "  Ít cay  ", then "Ít cay", then "Không hành" -> 2 Room lines, badge 3
        val addBtn = context.getString(R.string.action_add_to_cart)
        fun addWithNoteAndAwaitTotal(noteInput: String, clearFirst: Boolean, expectedQty: Int) {
            val noteField = composeTestRule.onNodeWithTag("detail_note_input")
            noteField.performScrollTo().assertIsEnabled()
            if (clearFirst) {
                noteField.performTextClearance()
                composeTestRule.waitUntil(5_000L) { detailVm.note.value.isEmpty() }
            }
            noteField.performTextInput(noteInput)
            composeTestRule.waitUntil(5_000L) { detailVm.note.value == noteInput }
            composeTestRule.waitForIdle()
            dismissImeAndWaitHidden()
            composeTestRule.onNodeWithText(addBtn).assertIsEnabled().performClick()
            composeTestRule.waitUntil(5_000L) {
                runBlocking {
                    val g = cartRepo.getActiveGuestOwner()
                    g != null && cartRepo.getCartSnapshot(g).sumOf { it.quantity } == expectedQty
                }
            }
            composeTestRule.waitForIdle()
        }

        addWithNoteAndAwaitTotal(noteInput = "  Ít cay  ", clearFirst = false, expectedQty = 1)
        addWithNoteAndAwaitTotal(noteInput = "Ít cay", clearFirst = true, expectedQty = 2)
        addWithNoteAndAwaitTotal(noteInput = "Không hành", clearFirst = true, expectedQty = 3)

        // Badge on Detail top-right cart button shows exact count 3
        val badge3Cd = context.getString(R.string.cd_cart_with_count, 3)
        composeTestRule.waitUntil(5_000L) {
            runCatching {
                    composeTestRule.onNodeWithContentDescription(badge3Cd).fetchSemanticsNode()
                    true
                }
                .getOrDefault(false)
        }
        composeTestRule
            .onNodeWithContentDescription(badge3Cd)
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeTestRule.waitForIdle()
        assertEquals(Screen.Cart.route, navController.currentDestination?.route)

        // Cart displays 2 lines, subtotal 267.000 ₫, free shipping
        val linesBeforeMerge = runBlocking {
            cartRepo.getCartSnapshot(cartRepo.getActiveGuestOwner()!!)
        }
        assertEquals(2, linesBeforeMerge.size)
        composeTestRule.waitUntil(5_000L) {
            val content = cartVm.uiState.value.contentState as? CartContentState.Content
            content != null && content.items.size == 2
        }
        composeTestRule.waitForIdle()
        composeTestRule
            .onNodeWithTag("cart_items_list")
            .performScrollToNode(hasText("Ghi chú: Ít cay"))
        composeTestRule.onNodeWithText("Ghi chú: Ít cay").assertIsDisplayed()
        composeTestRule
            .onNodeWithTag("cart_items_list")
            .performScrollToNode(hasText("Ghi chú: Không hành"))
        composeTestRule.onNodeWithText("Ghi chú: Không hành").assertIsDisplayed()
        composeTestRule
            .onNodeWithText(context.getString(R.string.cart_summary_shipping_free))
            .assertIsDisplayed()

        // Edit note of second line ("Không hành") -> "Ít cay" -> merges into 1 line qty 3
        val secondLineId = linesBeforeMerge.first { it.note == "Không hành" }.id
        composeTestRule
            .onNodeWithTag("cart_items_list")
            .performScrollToNode(hasTestTag("cart_edit_note_$secondLineId"))
        composeTestRule.onNodeWithTag("cart_edit_note_$secondLineId").performClick()
        composeTestRule.waitUntil(5_000L) {
            cartVm.uiState.value.dialogState is CartDialogState.EditNote
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("cart_edit_note_input").performTextClearance()
        composeTestRule.waitUntil(5_000L) {
            (cartVm.uiState.value.dialogState as? CartDialogState.EditNote)?.draftNote == ""
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("cart_edit_note_input").performTextInput("Ít cay")
        composeTestRule.waitUntil(5_000L) {
            (cartVm.uiState.value.dialogState as? CartDialogState.EditNote)?.draftNote == "Ít cay"
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("cart_save_note_button").performClick()
        composeTestRule.waitUntil(5_000L) {
            runBlocking { cartRepo.getCartSnapshot(cartRepo.getActiveGuestOwner()!!).size == 1 }
        }
        val mergedLines = runBlocking { cartRepo.getCartSnapshot(cartRepo.getActiveGuestOwner()!!) }
        assertEquals(1, mergedLines.size)
        assertEquals(3, mergedLines.single().quantity)
        assertEquals("Ít cay", mergedLines.single().note)

        // Back from Cart returns to Detail, then Back to Home with synced badge count 3
        composeTestRule
            .onNodeWithContentDescription(context.getString(R.string.cd_back))
            .performClick()
        composeTestRule.waitForIdle()
        assertEquals(Screen.Detail.route, navController.currentDestination?.route)

        composeTestRule
            .onNodeWithContentDescription(context.getString(R.string.cd_back))
            .performClick()
        composeTestRule.waitForIdle()
        assertEquals(Screen.Home.route, navController.currentDestination?.route)
        composeTestRule.waitUntil(5_000L) {
            runCatching {
                    composeTestRule.onNodeWithContentDescription(badge3Cd).assertIsDisplayed()
                    true
                }
                .getOrDefault(false)
        }
        composeTestRule.onNodeWithContentDescription(badge3Cd).assertIsDisplayed()
    }

    @Test
    fun cartScreen_ownerSwitchClosesDialog_clearCancelConfirmPreservesSession_andLongListScrollsAboveSummary() {
        val context = composeTestRule.activity
        val foodsList =
            (1..12).map { idx ->
                sampleFood(
                    id = "food_${idx.toString().padStart(3, '0')}",
                    name = "Món số $idx phô mai đặc biệt",
                    priceVnd = 50_000L + idx * 1_000L,
                )
            }
        val foodRepo =
            FakeCartFlowFoodRepository().apply {
                categories.value = DataStreamState.Success(listOf(sampleCategory()))
                foods.value = DataStreamState.Success(foodsList)
                settings.value =
                    DataStreamState.Success(sampleStoreSettings(isAcceptingOrders = false))
            }

        val guest1 = runBlocking {
            val g = (cartRepo.getOrCreateActiveGuestOwner() as CartOperationResult.Success).value
            foodsList.forEach { food -> cartRepo.addItem(g, food, 1, "Ghi chú ${food.id}") }
            g
        }
        val firstLineId = runBlocking { cartRepo.getCartSnapshot(guest1).first().id }
        val lastLineId = runBlocking { cartRepo.getCartSnapshot(guest1).last().id }

        val cartVm =
            CartViewModel(
                cartRepository = cartRepo,
                foodRepository = foodRepo,
                observeActiveGuestCartUseCase = cartObserver,
                calculateCartEstimateUseCase = estimateUseCase,
            )

        composeTestRule.setContent {
            FoodAppTheme { CartRoute(onBackClick = {}, onBackToMenu = {}, viewModel = cartVm) }
        }
        composeTestRule.waitUntil(5_000L) {
            runCatching {
                    composeTestRule.onNodeWithTag("cart_line_$firstLineId").assertIsDisplayed()
                    true
                }
                .getOrDefault(false)
        }

        // Disabled future checkout button + paused store banner visible
        composeTestRule
            .onNodeWithTag("cart_checkout_disabled_button")
            .assertIsDisplayed()
            .assertIsNotEnabled()
        composeTestRule
            .onNodeWithText(context.getString(R.string.cart_store_paused_banner))
            .assertIsDisplayed()

        // Long list: scroll to 12th item -> must be reachable and NOT obscured by bottom summary
        composeTestRule
            .onNodeWithTag("cart_items_list")
            .performScrollToNode(hasTestTag("cart_line_$lastLineId"))
        composeTestRule.onNodeWithTag("cart_line_$lastLineId").assertIsDisplayed()

        // Scroll back to 1st item, open EditNote dialog, then switch guest session -> dialog closes
        composeTestRule
            .onNodeWithTag("cart_items_list")
            .performScrollToNode(hasTestTag("cart_line_$firstLineId"))
        composeTestRule.onNodeWithTag("cart_edit_note_$firstLineId").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("cart_edit_note_input").assertIsDisplayed()

        val guest2 = runBlocking {
            val g2 =
                (cartRepo.startNewGuestSession(clearPreviousItems = true)
                        as CartOperationResult.Success)
                    .value
            cartRepo.addItem(g2, foodsList[0], 2, "Phiên mới")
            g2
        }
        composeTestRule.waitUntil(5_000L) {
            runCatching {
                    composeTestRule.onNodeWithText("Ghi chú: Phiên mới").assertIsDisplayed()
                    true
                }
                .getOrDefault(false)
        }
        composeTestRule.onNodeWithTag("cart_edit_note_input").assertDoesNotExist()

        // Cancel Clear All keeps guest2 items, Confirm Clear All empties cart keeping guest2 active
        composeTestRule.onNodeWithTag("cart_clear_all_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("cart_cancel_clear_button").performClick()
        composeTestRule.waitForIdle()
        assertEquals(1, runBlocking { cartRepo.getCartSnapshot(guest2).size })

        composeTestRule.onNodeWithTag("cart_clear_all_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("cart_confirm_clear_button").performClick()
        composeTestRule.waitUntil(5_000L) {
            runBlocking { cartRepo.getCartSnapshot(guest2).isEmpty() }
        }
        assertEquals(guest2, runBlocking { cartRepo.getActiveGuestOwner() })
        composeTestRule
            .onNodeWithText(context.getString(R.string.cart_empty_title))
            .assertIsDisplayed()
    }

    @Test
    fun p301_constrainedLandscapeAndLargeFont_movesSummaryInline_allowsUpdatePriceStepNoteAndScrollToSummary() {
        val context = composeTestRule.activity
        val pizza89k = sampleFood(id = "food_001", priceVnd = 89_000L)
        val pizza97k = pizza89k.copy(priceVnd = 97_000L)
        val burger = sampleFood(id = "food_002", name = "Burger bò phô mai", priceVnd = 65_000L)
        val foodRepo =
            FakeCartFlowFoodRepository().apply {
                categories.value = DataStreamState.Success(listOf(sampleCategory()))
                foods.value = DataStreamState.Success(listOf(pizza97k, burger))
                settings.value =
                    DataStreamState.Success(sampleStoreSettings(isAcceptingOrders = false))
            }

        val guest = runBlocking {
            val g = (cartRepo.getOrCreateActiveGuestOwner() as CartOperationResult.Success).value
            cartRepo.addItem(g, pizza89k, 2, "Ít cay")
            cartRepo.addItem(g, burger, 1, "Không hành")
            g
        }
        val lines = runBlocking { cartRepo.getCartSnapshot(guest) }
        val pizzaLineId = lines.first { it.foodId == "food_001" }.id
        val burgerLineId = lines.first { it.foodId == "food_002" }.id

        val cartVm =
            CartViewModel(
                cartRepository = cartRepo,
                foodRepository = foodRepo,
                observeActiveGuestCartUseCase = cartObserver,
                calculateCartEstimateUseCase = estimateUseCase,
            )

        // Simulate constrained phone landscape viewport (400dp height) + 1.5x accessibility font
        composeTestRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.5f)
            ) {
                FoodAppTheme {
                    Box(modifier = Modifier.fillMaxWidth().height(400.dp)) {
                        CartRoute(onBackClick = {}, onBackToMenu = {}, viewModel = cartVm)
                    }
                }
            }
        }

        // Scroll inside cart list to pizza line -> Update Price button MUST be reachable and
        // clickable!
        composeTestRule.waitUntil(5_000L) {
            runCatching {
                    composeTestRule
                        .onNodeWithTag("cart_items_list")
                        .performScrollToNode(hasTestTag("cart_line_$pizzaLineId"))
                    true
                }
                .getOrDefault(false)
        }
        composeTestRule
            .onNodeWithTag("cart_update_price_$pizzaLineId")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeTestRule.waitUntil(5_000L) {
            runBlocking {
                cartRepo.getCartSnapshot(guest).first { it.id == pizzaLineId }.unitPriceVnd ==
                    97_000L
            }
        }

        // Increment (2 -> 3) then decrement (3 -> 2) in constrained landscape + font 1.5
        composeTestRule
            .onNodeWithTag("cart_inc_$pizzaLineId")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeTestRule.waitUntil(5_000L) {
            runBlocking {
                cartRepo.getCartSnapshot(guest).first { it.id == pizzaLineId }.quantity == 3
            }
        }
        composeTestRule
            .onNodeWithTag("cart_dec_$pizzaLineId")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeTestRule.waitUntil(5_000L) {
            runBlocking {
                cartRepo.getCartSnapshot(guest).first { it.id == pizzaLineId }.quantity == 2
            }
        }

        // Edit note in constrained landscape + font 1.5 -> Room updated
        composeTestRule
            .onNodeWithTag("cart_edit_note_$pizzaLineId")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("cart_edit_note_input").performTextClearance()
        composeTestRule.onNodeWithTag("cart_edit_note_input").performTextInput("Thêm sốt")
        composeTestRule.onNodeWithTag("cart_save_note_button").performClick()
        composeTestRule.waitUntil(5_000L) {
            runBlocking {
                cartRepo.getCartSnapshot(guest).first { it.id == pizzaLineId }.note == "Thêm sốt"
            }
        }

        // Scroll to last item AND then scroll to inline summary bar -> both fully accessible!
        composeTestRule
            .onNodeWithTag("cart_items_list")
            .performScrollToNode(hasTestTag("cart_line_$burgerLineId"))
        composeTestRule.onNodeWithTag("cart_line_$burgerLineId").assertIsDisplayed()

        composeTestRule
            .onNodeWithTag("cart_items_list")
            .performScrollToNode(hasTestTag("cart_summary_bar"))
        composeTestRule.onNodeWithTag("cart_summary_bar").assertIsDisplayed()
        composeTestRule
            .onNodeWithText(context.getString(R.string.cart_summary_shipping_free))
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun p203_realRoomAndCompose_ownerSwitchWhileOffCart_neverReplaysOldGuestDataAndUpdatesHomeBadge() {
        val context = composeTestRule.activity
        val pizza = sampleFood(id = "food_001", priceVnd = 89_000L)
        val foodRepo =
            FakeCartFlowFoodRepository().apply {
                categories.value = DataStreamState.Success(listOf(sampleCategory()))
                foods.value = DataStreamState.Success(listOf(pizza))
                settings.value = DataStreamState.Success(sampleStoreSettings())
            }

        val guestA = runBlocking {
            val g = (cartRepo.getOrCreateActiveGuestOwner() as CartOperationResult.Success).value
            cartRepo.addItem(g, pizza, 2, "OLD_PRIVATE")
            g
        }
        val lineAId = runBlocking { cartRepo.getCartSnapshot(guestA).single().id }

        val cartVm =
            CartViewModel(
                cartRepository = cartRepo,
                foodRepository = foodRepo,
                observeActiveGuestCartUseCase = cartObserver,
                calculateCartEstimateUseCase = estimateUseCase,
            )
        val homeVm =
            HomeViewModel(foodRepository = foodRepo, observeActiveGuestCartUseCase = cartObserver)

        var showCart by mutableStateOf(true)
        composeTestRule.setContent {
            FoodAppTheme {
                if (showCart) {
                    CartRoute(onBackClick = {}, onBackToMenu = {}, viewModel = cartVm)
                } else {
                    HomeRoute(
                        onOpenItems = { _, _ -> },
                        onOpenDetail = {},
                        onOpenCart = {},
                        viewModel = homeVm,
                    )
                }
            }
        }

        // Open EditNote dialog on guest A with OLD_PRIVATE
        composeTestRule.waitUntil(5_000L) {
            runCatching {
                    composeTestRule.onNodeWithTag("cart_edit_note_$lineAId").assertIsDisplayed()
                    true
                }
                .getOrDefault(false)
        }
        composeTestRule.onNodeWithTag("cart_edit_note_$lineAId").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("cart_edit_note_input").assertIsDisplayed()

        // Leave Cart -> Home, switch active guest in Room from A -> B with 1 item "NEW_GUEST_B"
        composeTestRule.runOnUiThread { showCart = false }
        composeTestRule.waitForIdle()

        runBlocking {
            val guestB =
                (cartRepo.startNewGuestSession(clearPreviousItems = true)
                        as CartOperationResult.Success)
                    .value
            cartRepo.addItem(guestB, pizza, 1, "NEW_GUEST_B")
        }

        // Home badge updates to 1 (never stuck at 2)
        val badge1Cd = context.getString(R.string.cd_cart_with_count, 1)
        composeTestRule.waitUntil(5_000L) {
            runCatching {
                    composeTestRule.onNodeWithContentDescription(badge1Cd).assertIsDisplayed()
                    true
                }
                .getOrDefault(false)
        }

        // Return to Cart -> OLD_PRIVATE note & dialog MUST NOT appear; only NEW_GUEST_B shown
        composeTestRule.runOnUiThread { showCart = true }
        composeTestRule.waitUntil(5_000L) {
            runCatching {
                    composeTestRule.onNodeWithText("Ghi chú: NEW_GUEST_B").assertIsDisplayed()
                    true
                }
                .getOrDefault(false)
        }
        assertEquals(
            0,
            composeTestRule
                .onAllNodesWithText("OLD_PRIVATE", substring = true)
                .fetchSemanticsNodes()
                .size,
        )
        composeTestRule.onNodeWithTag("cart_edit_note_input").assertDoesNotExist()
    }

    @Test
    fun task412_p202_realRoomCompose_detailDraftResetsOnOwnerSwitch_andBAddsWithoutLeakingGuestA() {
        val context = composeTestRule.activity
        val cat = sampleCategory()
        val pizza = sampleFood("food_001", priceVnd = 89_000L)
        val foodRepo =
            FakeCartFlowFoodRepository().apply {
                categories.value = DataStreamState.Success(listOf(cat))
                foods.value = DataStreamState.Success(listOf(pizza))
                settings.value = DataStreamState.Success(sampleStoreSettings())
            }

        runBlocking {
            val guestA =
                (cartRepo.getOrCreateActiveGuestOwner() as CartOperationResult.Success).value
            cartRepo.addItem(guestA, pizza, 2, "A")
        }

        val savedState = SavedStateHandle(mapOf(Screen.Detail.ARG_FOOD_ID to pizza.id))
        val detailVm =
            FoodDetailViewModel(
                foodRepository = foodRepo,
                cartRepository = cartRepo,
                observeActiveGuestCartUseCase = cartObserver,
                savedStateHandle = savedState,
            )

        composeTestRule.setContent {
            FoodAppTheme {
                FoodDetailRoute(
                    onBackClick = {},
                    onOpenDetail = {},
                    onOpenCart = {},
                    viewModel = detailVm,
                )
            }
        }

        // Wait for Guest A's initial Room session & badge (2) to settle before entering draft
        val badge2Cd = context.getString(R.string.cd_cart_with_count, 2)
        composeTestRule.waitUntil(5_000L) {
            detailVm.cartBadgeCount.value == 2 &&
                runCatching {
                        composeTestRule.onNodeWithContentDescription(badge2Cd).assertExists()
                        composeTestRule.onNodeWithTag("detail_note_input").assertIsDisplayed()
                        true
                    }
                    .getOrDefault(false)
        }
        val noteNode = composeTestRule.onNodeWithTag("detail_note_input")
        noteNode.performScrollTo()
        noteNode.performTextInput("PRIVATE_A")
        composeTestRule.waitUntil(5_000L) {
            detailVm.note.value == "PRIVATE_A" &&
                runCatching {
                        noteNode.assert(hasText("PRIVATE_A"))
                        true
                    }
                    .getOrDefault(false)
        }
        composeTestRule.waitForIdle()

        // Clear focus & close IME after Compose has committed the edited note, then wait for
        // WindowInsets.ime to settle hidden so the asynchronous system IME animation /
        // BringIntoView scroll cannot shift TitleNumberRow mid-click on API 36.
        dismissImeAndWaitHidden()
        assertEquals("PRIVATE_A", detailVm.note.value)
        noteNode.assert(hasText("PRIVATE_A"))

        val increaseNode =
            composeTestRule.onNodeWithContentDescription(
                context.getString(R.string.cd_increase_quantity)
            )
        increaseNode.performScrollTo()
        increaseNode.assertIsDisplayed()
        increaseNode.assertIsEnabled()
        increaseNode.performClick()
        composeTestRule.waitForIdle()
        assertEquals("PRIVATE_A", detailVm.note.value)
        assertEquals(2, detailVm.quantity.value)

        // Room switches active guest from A -> B with B x 1
        val guestB = runBlocking {
            val b =
                (cartRepo.startNewGuestSession(clearPreviousItems = true)
                        as CartOperationResult.Success)
                    .value
            cartRepo.addItem(b, pizza, 1, "B")
            b
        }

        // Detail UI resets note & qty and badge updates to 1
        val badge1Cd = context.getString(R.string.cd_cart_with_count, 1)
        composeTestRule.waitUntil(5_000L) {
            detailVm.note.value.isEmpty() &&
                detailVm.quantity.value == 1 &&
                detailVm.cartBadgeCount.value == 1 &&
                runCatching {
                        composeTestRule.onNodeWithContentDescription(badge1Cd).assertExists()
                        true
                    }
                    .getOrDefault(false)
        }
        assertEquals(
            0,
            composeTestRule
                .onAllNodesWithText("PRIVATE_A", substring = true)
                .fetchSemanticsNodes()
                .size,
        )

        // Guest B taps Add to Cart -> Room for B gets "" x 1 only (NEVER PRIVATE_A x 2!)
        composeTestRule
            .onNodeWithText(context.getString(R.string.action_add_to_cart))
            .performClick()
        composeTestRule.waitUntil(5_000L) {
            runBlocking { cartRepo.getCartSnapshot(guestB).size == 2 }
        }
        val rowsB = runBlocking { cartRepo.getCartSnapshot(guestB) }
        assertEquals(listOf("B" to 1, "" to 1), rowsB.map { it.note to it.quantity })
    }

    @Test
    fun task412_p301_realRoomCompose_cartResumeBefore5sTimeoutAfterOwnerSwitch_neverEmitsOrRendersGuestA() {
        val cat = sampleCategory()
        val pizza = sampleFood("food_001", priceVnd = 89_000L)
        val foodRepo =
            FakeCartFlowFoodRepository().apply {
                categories.value = DataStreamState.Success(listOf(cat))
                foods.value = DataStreamState.Success(listOf(pizza))
                settings.value = DataStreamState.Success(sampleStoreSettings())
            }

        val guestA = runBlocking {
            val a = (cartRepo.getOrCreateActiveGuestOwner() as CartOperationResult.Success).value
            cartRepo.addItem(a, pizza, 2, "PRIVATE_A")
            a
        }
        val lineAId = runBlocking { cartRepo.getCartSnapshot(guestA).single().id }

        val cartVm =
            CartViewModel(
                cartRepository = cartRepo,
                foodRepository = foodRepo,
                observeActiveGuestCartUseCase = cartObserver,
                calculateCartEstimateUseCase = estimateUseCase,
            )

        var showCart by mutableStateOf(true)
        composeTestRule.setContent {
            FoodAppTheme {
                if (showCart) {
                    CartRoute(onBackClick = {}, onBackToMenu = {}, viewModel = cartVm)
                }
            }
        }

        // Open EditNote dialog for Guest A
        composeTestRule.waitUntil(5_000L) {
            runCatching {
                    composeTestRule.onNodeWithTag("cart_edit_note_$lineAId").assertIsDisplayed()
                    true
                }
                .getOrDefault(false)
        }
        composeTestRule.onNodeWithTag("cart_edit_note_$lineAId").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("cart_edit_note_input").assertIsDisplayed()

        // Leave Cart (well BEFORE 5s timeout — 0 collectors on CartViewModel.uiState)
        composeTestRule.runOnUiThread { showCart = false }
        composeTestRule.waitForIdle()

        // Switch active guest in real Room A -> B with 1 item "GUEST_B_SAFE"
        runBlocking {
            val guestB =
                (cartRepo.startNewGuestSession(clearPreviousItems = true)
                        as CartOperationResult.Success)
                    .value
            cartRepo.addItem(guestB, pizza, 1, "GUEST_B_SAFE")
        }

        // Immediate state inspection before re-mounting Cart MUST NOT contain PRIVATE_A!
        val immediateFirst = runBlocking { cartVm.uiState.first() }
        assertEquals(0, immediateFirst.totalBadgeQuantity)
        assertEquals(
            com.example.foodapp.feature.cart.CartDialogState.None,
            immediateFirst.dialogState,
        )
        org.junit.Assert.assertFalse(immediateFirst.toString().contains("PRIVATE_A"))

        // Re-mount Cart immediately (< 5s timeout): UI settles to GUEST_B_SAFE with zero PRIVATE_A
        composeTestRule.runOnUiThread { showCart = true }
        composeTestRule.waitUntil(5_000L) {
            runCatching {
                    composeTestRule.onNodeWithText("Ghi chú: GUEST_B_SAFE").assertIsDisplayed()
                    true
                }
                .getOrDefault(false)
        }
        assertEquals(
            0,
            composeTestRule
                .onAllNodesWithText("PRIVATE_A", substring = true)
                .fetchSemanticsNodes()
                .size,
        )
        composeTestRule.onNodeWithTag("cart_edit_note_input").assertDoesNotExist()
    }

    @Test
    fun task413_p201_realRoomCompose_rotatedDraftWithDelayedOwner_preservesGuestBEditWithoutLeakingGuestA() {
        val context = composeTestRule.activity
        val pizza = sampleFood("food_001", priceVnd = 89_000L)
        val foodRepo =
            FakeCartFlowFoodRepository().apply {
                categories.value = DataStreamState.Success(listOf(sampleCategory()))
                foods.value = DataStreamState.Success(listOf(pizza))
                settings.value = DataStreamState.Success(sampleStoreSettings())
            }

        fun snapshotHandle(state: SavedStateHandle): SavedStateHandle =
            SavedStateHandle(state.keys().associateWith { state.get<Any>(it) })

        val guestA = runBlocking {
            (cartRepo.getOrCreateActiveGuestOwner() as CartOperationResult.Success).value
        }
        val handleA = SavedStateHandle(mapOf(Screen.Detail.ARG_FOOD_ID to pizza.id))
        val vmA = FoodDetailViewModel(foodRepo, cartRepo, cartObserver, handleA)
        composeTestRule.waitUntil(5_000L) {
            handleA.get<String>(FoodDetailViewModel.KEY_DRAFT_OWNER_KEY) == guestA.storageKey
        }
        val savedFromA =
            composeTestRule.runOnIdle {
                vmA.updateNote("PRIVATE_A")
                snapshotHandle(handleA)
            }

        // Switch Room active guest A -> B, then restore Detail with delayed first owner emission
        val guestB = runBlocking {
            (cartRepo.startNewGuestSession(clearPreviousItems = true)
                    as CartOperationResult.Success)
                .value
        }
        val ownerGate1 = kotlinx.coroutines.CompletableDeferred<Unit>()
        val delayedRepo1 =
            object : com.example.foodapp.domain.repository.CartRepository by cartRepo {
                override fun observeActiveGuestOwner() =
                    kotlinx.coroutines.flow.flow {
                        ownerGate1.await()
                        cartRepo.observeActiveGuestOwner().collect { emit(it) }
                    }
            }
        val firstB = FoodDetailViewModel(foodRepo, delayedRepo1, cartObserver, savedFromA)
        val currentVm = mutableStateOf(firstB)

        composeTestRule.setContent {
            FoodAppTheme {
                androidx.compose.runtime.key(currentVm.value) {
                    FoodDetailRoute(
                        onBackClick = {},
                        onOpenDetail = {},
                        onOpenCart = {},
                        viewModel = currentVm.value,
                    )
                }
            }
        }
        composeTestRule.waitUntil(5_000L) { firstB.canAddCurrentFoodToCart() }

        // Direction 1: B increments qty to 2 while owner emission is pending -> PRIVATE_A scrubbed
        val incNode =
            composeTestRule.onNodeWithContentDescription(
                context.getString(R.string.cd_increase_quantity)
            )
        incNode.performScrollTo()
        incNode.performClick()
        composeTestRule.waitForIdle()
        assertEquals(2, firstB.quantity.value)
        assertEquals("", firstB.note.value)
        assertEquals("", savedFromA.get<String>(FoodDetailViewModel.KEY_NOTE))

        ownerGate1.complete(Unit)
        composeTestRule.waitUntil(5_000L) {
            savedFromA.get<String>(FoodDetailViewModel.KEY_DRAFT_OWNER_KEY) == guestB.storageKey
        }
        assertEquals("", savedFromA.get<String>(FoodDetailViewModel.KEY_NOTE))
        assertEquals(2, savedFromA.get<Int>(FoodDetailViewModel.KEY_QUANTITY))

        // Recreate ViewModel from saved handle snapshot -> B adds ("" to 2) only!
        val secondB =
            composeTestRule.runOnIdle {
                FoodDetailViewModel(foodRepo, cartRepo, cartObserver, snapshotHandle(savedFromA))
                    .also { currentVm.value = it }
            }
        composeTestRule.waitUntil(5_000L) {
            secondB.canAddCurrentFoodToCart() && secondB.quantity.value == 2
        }
        assertEquals("", secondB.note.value)
        composeTestRule
            .onNodeWithText(context.getString(R.string.action_add_to_cart))
            .performClick()
        composeTestRule.waitUntil(5_000L) {
            runBlocking { cartRepo.getCartSnapshot(guestB).isNotEmpty() }
        }
        assertEquals(
            listOf("" to 2),
            runBlocking { cartRepo.getCartSnapshot(guestB).map { it.note to it.quantity } },
        )

        // Direction 2: A had qty=5 and PRIVATE_A_5 -> restored when B active, delayed owner,
        // B types "B_ONLY" -> qty stays 1, note is "B_ONLY" across recreation and Room write!
        val savedBigA =
            SavedStateHandle(
                mapOf(
                    Screen.Detail.ARG_FOOD_ID to pizza.id,
                    FoodDetailViewModel.KEY_QUANTITY to 5,
                    FoodDetailViewModel.KEY_NOTE to "PRIVATE_A_5",
                    FoodDetailViewModel.KEY_DRAFT_OWNER_KEY to guestA.storageKey,
                    FoodDetailViewModel.KEY_DRAFT_FOOD_ID to pizza.id,
                )
            )
        val ownerGate2 = kotlinx.coroutines.CompletableDeferred<Unit>()
        val delayedRepo2 =
            object : com.example.foodapp.domain.repository.CartRepository by cartRepo {
                override fun observeActiveGuestOwner() =
                    kotlinx.coroutines.flow.flow {
                        ownerGate2.await()
                        cartRepo.observeActiveGuestOwner().collect { emit(it) }
                    }
            }
        val thirdB =
            composeTestRule.runOnIdle {
                FoodDetailViewModel(foodRepo, delayedRepo2, cartObserver, savedBigA).also {
                    currentVm.value = it
                }
            }
        composeTestRule.waitUntil(5_000L) { thirdB.canAddCurrentFoodToCart() }
        val noteNodeB = composeTestRule.onNodeWithTag("detail_note_input")
        noteNodeB.performScrollTo()
        noteNodeB.performTextInput("B_ONLY")
        composeTestRule.waitUntil(5_000L) {
            thirdB.note.value == "B_ONLY" &&
                runCatching {
                        noteNodeB.assert(hasText("B_ONLY"))
                        true
                    }
                    .getOrDefault(false)
        }
        composeTestRule.waitForIdle()
        dismissImeAndWaitHidden()

        ownerGate2.complete(Unit)
        composeTestRule.waitUntil(5_000L) {
            savedBigA.get<String>(FoodDetailViewModel.KEY_DRAFT_OWNER_KEY) == guestB.storageKey
        }
        assertEquals(1, savedBigA.get<Int>(FoodDetailViewModel.KEY_QUANTITY))
        assertEquals("B_ONLY", savedBigA.get<String>(FoodDetailViewModel.KEY_NOTE))

        val fourthB =
            composeTestRule.runOnIdle {
                FoodDetailViewModel(foodRepo, cartRepo, cartObserver, snapshotHandle(savedBigA))
                    .also { currentVm.value = it }
            }
        composeTestRule.waitUntil(5_000L) {
            fourthB.canAddCurrentFoodToCart() && fourthB.note.value == "B_ONLY"
        }
        assertEquals(1, fourthB.quantity.value)
        composeTestRule
            .onNodeWithText(context.getString(R.string.action_add_to_cart))
            .performClick()
        composeTestRule.waitUntil(5_000L) {
            runBlocking { cartRepo.getCartSnapshot(guestB).size == 2 }
        }
        assertEquals(
            listOf("" to 2, "B_ONLY" to 1),
            runBlocking { cartRepo.getCartSnapshot(guestB).map { it.note to it.quantity } },
        )
    }

    @Test
    fun task413_p301_realRoomCompose_retryAfterInitialOwnerReadError_recoversCartBAndBadgeWithoutAutoRetry() {
        val context = composeTestRule.activity
        val pizza = sampleFood("food_001", priceVnd = 89_000L)
        val foodRepo =
            FakeCartFlowFoodRepository().apply {
                categories.value = DataStreamState.Success(listOf(sampleCategory()))
                foods.value = DataStreamState.Success(listOf(pizza))
                settings.value = DataStreamState.Success(sampleStoreSettings())
            }
        val guestB = runBlocking {
            val b = (cartRepo.getOrCreateActiveGuestOwner() as CartOperationResult.Success).value
            cartRepo.addItem(b, pizza, 2, "B_SAVED")
            b
        }

        val ownerReads = java.util.concurrent.atomic.AtomicInteger(0)
        val transientRepo =
            object : com.example.foodapp.domain.repository.CartRepository by cartRepo {
                override suspend fun getActiveGuestOwner():
                    com.example.foodapp.domain.model.CartOwner.Guest? {
                    if (ownerReads.incrementAndGet() == 1) {
                        throw IllegalStateException("Simulated initial owner read failure")
                    }
                    return cartRepo.getActiveGuestOwner()
                }
            }
        val transientObserver = ObserveActiveGuestCartUseCase(transientRepo, totalUseCase, appScope)
        val cartVm = CartViewModel(transientRepo, foodRepo, transientObserver, estimateUseCase)

        var recomposeTick by mutableStateOf(0)
        composeTestRule.setContent {
            FoodAppTheme {
                // Force a harmless parent read so we can trigger recomposition in ReadError state.
                androidx.compose.foundation.layout.Box(
                    modifier =
                        Modifier.fillMaxWidth().height(if (recomposeTick >= 0) 800.dp else 800.dp)
                ) {
                    CartRoute(onBackClick = {}, onBackToMenu = {}, viewModel = cartVm)
                }
            }
        }

        composeTestRule.waitUntil(5_000L) {
            cartVm.uiState.value.contentState is
                com.example.foodapp.feature.cart.CartContentState.ReadError
        }
        assertEquals(1, ownerReads.get())
        assertEquals(0, cartVm.uiState.value.totalBadgeQuantity)

        // Recomposition MUST NOT auto-retry getActiveGuestOwner()!
        composeTestRule.runOnUiThread { recomposeTick = 1 }
        composeTestRule.waitForIdle()
        assertEquals(1, ownerReads.get())

        // User taps Retry -> reads owner again, recovers Cart B (badge 2) on current screen!
        composeTestRule.onNodeWithText(context.getString(R.string.action_retry)).performClick()
        composeTestRule.waitUntil(5_000L) {
            cartVm.uiState.value.totalBadgeQuantity == 2 &&
                runCatching {
                        composeTestRule.onNodeWithText("Ghi chú: B_SAVED").assertIsDisplayed()
                        true
                    }
                    .getOrDefault(false)
        }
        assertEquals(2, ownerReads.get())

        // Subsequent live Room update continues flowing after retry recovery!
        runBlocking { cartRepo.addItem(guestB, pizza, 1, "B_LIVE_UPDATE") }
        composeTestRule.waitUntil(5_000L) {
            cartVm.uiState.value.totalBadgeQuantity == 3 &&
                runCatching {
                        composeTestRule.onNodeWithText("Ghi chú: B_LIVE_UPDATE").assertIsDisplayed()
                        true
                    }
                    .getOrDefault(false)
        }
    }

    @Test
    fun task414_realRoomCompose_delayedFirstOwnerAndSameBadgeSwitch_neverLeaksDraftToNextGuest() {
        val context = composeTestRule.activity
        val pizza = sampleFood("food_001", priceVnd = 89_000L)
        val foodRepo =
            FakeCartFlowFoodRepository().apply {
                categories.value = DataStreamState.Success(listOf(sampleCategory()))
                foods.value = DataStreamState.Success(listOf(pizza))
                settings.value = DataStreamState.Success(sampleStoreSettings())
            }
        val guestA = runBlocking {
            val a = (cartRepo.getOrCreateActiveGuestOwner() as CartOperationResult.Success).value
            cartRepo.addItem(a, pizza, 2, "A")
            a
        }

        val firstSubscribed = kotlinx.coroutines.CompletableDeferred<Unit>()
        val releaseOwner = kotlinx.coroutines.CompletableDeferred<Unit>()
        val subscriptions = java.util.concurrent.atomic.AtomicInteger(0)
        val delayedRepo =
            object : com.example.foodapp.domain.repository.CartRepository by cartRepo {
                override fun observeActiveGuestOwner() =
                    kotlinx.coroutines.flow.flow {
                        if (subscriptions.incrementAndGet() == 1) {
                            firstSubscribed.complete(Unit)
                            releaseOwner.await()
                        }
                        cartRepo.observeActiveGuestOwner().collect { emit(it) }
                    }
            }
        val state = SavedStateHandle(mapOf(Screen.Detail.ARG_FOOD_ID to pizza.id))
        val observer = ObserveActiveGuestCartUseCase(delayedRepo, totalUseCase, appScope)
        val vm = FoodDetailViewModel(foodRepo, delayedRepo, observer, state)

        composeTestRule.waitUntil(5_000L) { firstSubscribed.isCompleted }
        composeTestRule.setContent {
            FoodAppTheme {
                FoodDetailRoute(
                    onBackClick = {},
                    onOpenDetail = {},
                    onOpenCart = {},
                    viewModel = vm,
                )
            }
        }
        composeTestRule.waitUntil(5_000L) {
            vm.foodDetailState.value is
                com.example.foodapp.feature.fooddetail.FoodDetailUiState.Success
        }
        assertEquals(1, subscriptions.get())
        assertEquals(0, vm.cartBadgeCount.value)
        assertEquals(false, vm.isDraftSessionReady.value)
        assertEquals(false, vm.canAddCurrentFoodToCart())

        // Part 1: While first owner observation is pending, dish title/price remain visible while
        // sensitive draft controls (+ / note / Add) are disabled AND direct VM edits are rejected!
        composeTestRule.onNodeWithText(pizza.name).assertIsDisplayed()
        composeTestRule
            .onNodeWithContentDescription(context.getString(R.string.cd_increase_quantity))
            .performScrollTo()
            .assertIsNotEnabled()
        val noteNode = composeTestRule.onNodeWithTag("detail_note_input")
        noteNode.performScrollTo().assertIsNotEnabled()
        composeTestRule
            .onNodeWithText(context.getString(R.string.action_add_to_cart))
            .assertIsNotEnabled()

        composeTestRule.runOnIdle {
            vm.updateNote("PRIVATE_A_LIVE")
            vm.incrementQuantity()
            vm.requestAddToCart()
        }
        composeTestRule.waitForIdle()
        assertEquals("", vm.note.value)
        assertEquals(1, vm.quantity.value)
        assertEquals(
            0,
            composeTestRule
                .onAllNodesWithText("PRIVATE_A_LIVE", substring = true)
                .fetchSemanticsNodes()
                .size,
        )
        assertEquals(
            listOf("A" to 2),
            runBlocking { cartRepo.getCartSnapshot(guestA).map { it.note to it.quantity } },
        )

        // Switch Room A -> B (B x 1), then release owner gate
        val guestB = runBlocking {
            val b =
                (cartRepo.startNewGuestSession(clearPreviousItems = true)
                        as CartOperationResult.Success)
                    .value
            cartRepo.addItem(b, pizza, 1, "B")
            b
        }
        releaseOwner.complete(Unit)

        composeTestRule.waitUntil(5_000L) {
            vm.isDraftSessionReady.value &&
                vm.canAddCurrentFoodToCart() &&
                vm.cartBadgeCount.value == 1 &&
                vm.note.value.isEmpty() &&
                vm.quantity.value == 1 &&
                state.get<String>(FoodDetailViewModel.KEY_DRAFT_OWNER_KEY) == guestB.storageKey
        }
        assertEquals(1, subscriptions.get())
        noteNode.performScrollTo().assertIsEnabled()
        composeTestRule
            .onNodeWithText(context.getString(R.string.action_add_to_cart))
            .assertIsEnabled()
        assertEquals(
            0,
            composeTestRule
                .onAllNodesWithText("PRIVATE_A_LIVE", substring = true)
                .fetchSemanticsNodes()
                .size,
        )

        // B taps Add with clean default draft -> Room B gets ("", 1) only, NEVER PRIVATE_A_LIVE!
        composeTestRule
            .onNodeWithText(context.getString(R.string.action_add_to_cart))
            .performClick()
        composeTestRule.waitUntil(5_000L) {
            runBlocking { cartRepo.getCartSnapshot(guestB).size == 2 }
        }
        assertEquals(
            listOf("B" to 1, "" to 1),
            runBlocking { cartRepo.getCartSnapshot(guestB).map { it.note to it.quantity } },
        )

        // B enters own note -> succeeds once (badge becomes 3)
        noteNode.performScrollTo()
        noteNode.performTextInput("B_VALID_NOTE")
        composeTestRule.waitUntil(5_000L) {
            vm.note.value == "B_VALID_NOTE" &&
                runCatching {
                        noteNode.assert(hasText("B_VALID_NOTE"))
                        true
                    }
                    .getOrDefault(false)
        }
        composeTestRule.waitForIdle()
        dismissImeAndWaitHidden()
        composeTestRule
            .onNodeWithText(context.getString(R.string.action_add_to_cart))
            .performClick()
        composeTestRule.waitUntil(5_000L) {
            vm.cartBadgeCount.value == 3 &&
                runBlocking { cartRepo.getCartSnapshot(guestB).size == 3 }
        }

        // Part 2: Same-badge guest switch B (badge=3) -> C (badge=3)! B enters private draft,
        // Room switches to C with identical badge count 3 -> Detail MUST reset strictly by owner!
        composeTestRule
            .onNodeWithContentDescription(context.getString(R.string.cd_increase_quantity))
            .performScrollTo()
            .performClick()
        composeTestRule.waitUntil(5_000L) { vm.quantity.value == 2 }
        val guestC = runBlocking {
            val c =
                (cartRepo.startNewGuestSession(clearPreviousItems = true)
                        as CartOperationResult.Success)
                    .value
            cartRepo.addItem(c, pizza, 3, "C_SAME_BADGE")
            c
        }
        composeTestRule.waitUntil(5_000L) {
            vm.cartBadgeCount.value == 3 &&
                vm.note.value.isEmpty() &&
                vm.quantity.value == 1 &&
                state.get<String>(FoodDetailViewModel.KEY_DRAFT_OWNER_KEY) == guestC.storageKey
        }
        composeTestRule
            .onNodeWithText(context.getString(R.string.action_add_to_cart))
            .performClick()
        composeTestRule.waitUntil(5_000L) {
            runBlocking { cartRepo.getCartSnapshot(guestC).size == 2 }
        }
        assertEquals(
            listOf("C_SAME_BADGE" to 3, "" to 1),
            runBlocking { cartRepo.getCartSnapshot(guestC).map { it.note to it.quantity } },
        )
    }

    @Test
    fun task414_realRoomCompose_failedFirstObservation_blocksWriteAndRecoversOnDetailRetryWithoutMultiplyingListeners() {
        val context = composeTestRule.activity
        val pizza = sampleFood("food_001", priceVnd = 89_000L)
        val foodRepo =
            FakeCartFlowFoodRepository().apply {
                categories.value = DataStreamState.Success(listOf(sampleCategory()))
                foods.value = DataStreamState.Success(listOf(pizza))
                settings.value = DataStreamState.Success(sampleStoreSettings())
            }
        val guestA = runBlocking {
            val a = (cartRepo.getOrCreateActiveGuestOwner() as CartOperationResult.Success).value
            cartRepo.addItem(a, pizza, 2, "A")
            a
        }

        val subscriptions = java.util.concurrent.atomic.AtomicInteger(0)
        val startNewCalls = java.util.concurrent.atomic.AtomicInteger(0)
        val transientRepo =
            object : com.example.foodapp.domain.repository.CartRepository by cartRepo {
                override fun observeActiveGuestOwner() =
                    kotlinx.coroutines.flow.flow {
                        if (subscriptions.incrementAndGet() == 1) {
                            error("Simulated transient failure on first observation")
                        }
                        cartRepo.observeActiveGuestOwner().collect { emit(it) }
                    }

                override suspend fun startNewGuestSession(clearPreviousItems: Boolean) =
                    cartRepo.startNewGuestSession(clearPreviousItems).also {
                        startNewCalls.incrementAndGet()
                    }
            }
        val state = SavedStateHandle(mapOf(Screen.Detail.ARG_FOOD_ID to pizza.id))
        val observer = ObserveActiveGuestCartUseCase(transientRepo, totalUseCase, appScope)
        val vm = FoodDetailViewModel(foodRepo, transientRepo, observer, state)

        var recomposeTick by mutableStateOf(0)
        composeTestRule.setContent {
            FoodAppTheme {
                Box(
                    modifier =
                        Modifier.fillMaxWidth().height(if (recomposeTick >= 0) 800.dp else 800.dp)
                ) {
                    FoodDetailRoute(
                        onBackClick = {},
                        onOpenDetail = {},
                        onOpenCart = {},
                        viewModel = vm,
                    )
                }
            }
        }

        // First observation fails -> error banner visible, badge=0, controls disabled, dish still
        // viewable, single subscription, zero startNewGuestSession() calls.
        composeTestRule.waitUntil(5_000L) {
            vm.isCartSessionError.value &&
                !vm.isDraftSessionReady.value &&
                !vm.canAddCurrentFoodToCart() &&
                vm.foodDetailState.value is
                    com.example.foodapp.feature.fooddetail.FoodDetailUiState.Success &&
                runCatching {
                        composeTestRule
                            .onNodeWithTag("detail_retry_cart_session")
                            .assertIsDisplayed()
                        true
                    }
                    .getOrDefault(false)
        }
        assertEquals(1, subscriptions.get())
        assertEquals(0, startNewCalls.get())
        assertEquals(0, vm.cartBadgeCount.value)
        composeTestRule.onNodeWithText(pizza.name).assertIsDisplayed()

        // Recomposition MUST NOT auto-retry observation!
        composeTestRule.runOnUiThread { recomposeTick = 1 }
        composeTestRule.waitForIdle()
        assertEquals(1, subscriptions.get())

        // Controls are disabled while in ReadError AND direct ViewModel calls are rejected!
        val noteNode = composeTestRule.onNodeWithTag("detail_note_input")
        noteNode.performScrollTo().assertIsNotEnabled()
        composeTestRule
            .onNodeWithContentDescription(context.getString(R.string.cd_increase_quantity))
            .performScrollTo()
            .assertIsNotEnabled()
        composeTestRule
            .onNodeWithText(context.getString(R.string.action_add_to_cart))
            .assertIsNotEnabled()
        composeTestRule.runOnIdle {
            vm.updateNote("PRIVATE_A_ERROR")
            vm.incrementQuantity()
            vm.requestAddToCart()
        }
        composeTestRule.waitForIdle()
        assertEquals("", vm.note.value)
        assertEquals(1, vm.quantity.value)
        assertEquals(
            listOf("A" to 2),
            runBlocking { cartRepo.getCartSnapshot(guestA).map { it.note to it.quantity } },
        )

        // Room switches A -> B (B x 1). User taps Retry on Detail -> recovers B & badge=1 on
        // current screen, re-enables controls, exactly 2 total subscriptions!
        val guestB = runBlocking {
            val b =
                (cartRepo.startNewGuestSession(clearPreviousItems = true)
                        as CartOperationResult.Success)
                    .value
            cartRepo.addItem(b, pizza, 1, "B")
            b
        }
        composeTestRule.onNodeWithTag("detail_retry_cart_session").performScrollTo().performClick()
        composeTestRule.waitUntil(5_000L) {
            !vm.isCartSessionError.value &&
                vm.isDraftSessionReady.value &&
                vm.canAddCurrentFoodToCart() &&
                vm.cartBadgeCount.value == 1 &&
                vm.note.value.isEmpty() &&
                vm.quantity.value == 1 &&
                state.get<String>(FoodDetailViewModel.KEY_DRAFT_OWNER_KEY) == guestB.storageKey
        }
        assertEquals(2, subscriptions.get())
        assertEquals(0, startNewCalls.get())
        assertEquals(
            0,
            composeTestRule
                .onAllNodesWithText("PRIVATE_A_ERROR", substring = true)
                .fetchSemanticsNodes()
                .size,
        )

        // B enters own note and adds once -> Room B gets [("B", 1), ("B_RECOVERED", 1)]!
        noteNode.performScrollTo()
        noteNode.performTextInput("B_RECOVERED")
        composeTestRule.waitUntil(5_000L) {
            vm.note.value == "B_RECOVERED" &&
                runCatching {
                        noteNode.assert(hasText("B_RECOVERED"))
                        true
                    }
                    .getOrDefault(false)
        }
        composeTestRule.waitForIdle()
        dismissImeAndWaitHidden()
        composeTestRule
            .onNodeWithText(context.getString(R.string.action_add_to_cart))
            .performClick()
        composeTestRule.waitUntil(5_000L) {
            runBlocking { cartRepo.getCartSnapshot(guestB).size == 2 }
        }
        assertEquals(
            listOf("B" to 1, "B_RECOVERED" to 1),
            runBlocking { cartRepo.getCartSnapshot(guestB).map { it.note to it.quantity } },
        )
        assertEquals(2, subscriptions.get())
    }

    @Test
    fun task415_realRoomCompose_oneTimeInitialOwnerReadDelayAndError_neverSplitsBadgeAndDraft() {
        val context = composeTestRule.activity
        val pizza = sampleFood("food_001", priceVnd = 89_000L)
        val foodRepo =
            FakeCartFlowFoodRepository().apply {
                categories.value = DataStreamState.Success(listOf(sampleCategory()))
                foods.value = DataStreamState.Success(listOf(pizza))
                settings.value = DataStreamState.Success(sampleStoreSettings())
            }

        // Case 1: Live Room listener NOT blocked; ONLY 1st getActiveGuestOwner() read is delayed.
        val guestA1 = runBlocking {
            val a = (cartRepo.getOrCreateActiveGuestOwner() as CartOperationResult.Success).value
            cartRepo.addItem(a, pizza, 2, "A1")
            a
        }
        val firstReadHit1 = kotlinx.coroutines.CompletableDeferred<Unit>()
        val releaseRead1 = kotlinx.coroutines.CompletableDeferred<Unit>()
        val reads1 = java.util.concurrent.atomic.AtomicInteger(0)
        val subs1 = java.util.concurrent.atomic.AtomicInteger(0)
        val delayedReadRepo =
            object : com.example.foodapp.domain.repository.CartRepository by cartRepo {
                override fun observeActiveGuestOwner() =
                    kotlinx.coroutines.flow.flow {
                        subs1.incrementAndGet()
                        cartRepo.observeActiveGuestOwner().collect { emit(it) }
                    }

                override suspend fun getActiveGuestOwner():
                    com.example.foodapp.domain.model.CartOwner.Guest? {
                    if (reads1.incrementAndGet() == 1) {
                        firstReadHit1.complete(Unit)
                        releaseRead1.await()
                    }
                    return cartRepo.getActiveGuestOwner()
                }
            }
        val state1 = SavedStateHandle(mapOf(Screen.Detail.ARG_FOOD_ID to pizza.id))
        val observer1 = ObserveActiveGuestCartUseCase(delayedReadRepo, totalUseCase, appScope)
        val vm1 = FoodDetailViewModel(foodRepo, delayedReadRepo, observer1, state1)

        val currentVm = mutableStateOf(vm1)
        var recomposeTick by mutableStateOf(0)
        composeTestRule.setContent {
            FoodAppTheme {
                Box(
                    modifier =
                        Modifier.fillMaxWidth().height(if (recomposeTick >= 0) 800.dp else 800.dp)
                ) {
                    androidx.compose.runtime.key(currentVm.value) {
                        FoodDetailRoute(
                            onBackClick = {},
                            onOpenDetail = {},
                            onOpenCart = {},
                            viewModel = currentVm.value,
                        )
                    }
                }
            }
        }
        composeTestRule.waitUntil(5_000L) {
            firstReadHit1.isCompleted &&
                vm1.foodDetailState.value is
                    com.example.foodapp.feature.fooddetail.FoodDetailUiState.Success
        }
        // Single verification read (reads==1, NOT 2!), badge==0 (never leaks A's 2 or B's 1 early!)
        assertEquals(1, reads1.get())
        assertEquals(1, subs1.get())
        assertEquals(0, vm1.cartBadgeCount.value)
        assertEquals(false, vm1.isDraftSessionReady.value)
        assertEquals(false, vm1.isCartSessionError.value)
        composeTestRule.onNodeWithTag("detail_note_input").performScrollTo().assertIsNotEnabled()
        composeTestRule
            .onNodeWithContentDescription(context.getString(R.string.cd_increase_quantity))
            .performScrollTo()
            .assertIsNotEnabled()
        composeTestRule
            .onNodeWithText(context.getString(R.string.action_add_to_cart))
            .assertIsNotEnabled()

        composeTestRule.runOnIdle {
            vm1.updateNote("PRIVATE_A_DELAY")
            vm1.incrementQuantity()
        }
        val guestB1 = runBlocking {
            val b =
                (cartRepo.startNewGuestSession(clearPreviousItems = true)
                        as CartOperationResult.Success)
                    .value
            cartRepo.addItem(b, pizza, 1, "B1")
            b
        }
        composeTestRule.waitForIdle()
        assertEquals(1, reads1.get())
        assertEquals(0, vm1.cartBadgeCount.value)
        assertEquals("", vm1.note.value)
        assertEquals(1, vm1.quantity.value)
        assertEquals(
            0,
            composeTestRule
                .onAllNodesWithText("PRIVATE_A_DELAY", substring = true)
                .fetchSemanticsNodes()
                .size,
        )

        // Release read #1 -> B1 confirmed, controls enabled, B1 adds B_VALID once!
        releaseRead1.complete(Unit)
        composeTestRule.waitUntil(5_000L) {
            vm1.isDraftSessionReady.value &&
                vm1.cartBadgeCount.value == 1 &&
                state1.get<String>(FoodDetailViewModel.KEY_DRAFT_OWNER_KEY) == guestB1.storageKey
        }
        val note1 = composeTestRule.onNodeWithTag("detail_note_input")
        note1.performScrollTo().assertIsEnabled()
        note1.performTextInput("B1_VALID")
        composeTestRule.waitUntil(5_000L) { vm1.note.value == "B1_VALID" }
        composeTestRule.waitForIdle()
        dismissImeAndWaitHidden()
        composeTestRule
            .onNodeWithText(context.getString(R.string.action_add_to_cart))
            .performClick()
        composeTestRule.waitUntil(5_000L) {
            runBlocking { cartRepo.getCartSnapshot(guestB1).size == 2 }
        }
        assertEquals(
            listOf("B1" to 1, "B1_VALID" to 1),
            runBlocking { cartRepo.getCartSnapshot(guestB1).map { it.note to it.quantity } },
        )

        // Case 2: Live Room listener NOT blocked; ONLY 1st getActiveGuestOwner() throws once.
        val guestA2 = runBlocking {
            val a =
                (cartRepo.startNewGuestSession(clearPreviousItems = true)
                        as CartOperationResult.Success)
                    .value
            cartRepo.addItem(a, pizza, 2, "A2")
            a
        }
        val reads2 = java.util.concurrent.atomic.AtomicInteger(0)
        val subs2 = java.util.concurrent.atomic.AtomicInteger(0)
        val failOnceReadRepo =
            object : com.example.foodapp.domain.repository.CartRepository by cartRepo {
                override fun observeActiveGuestOwner() =
                    kotlinx.coroutines.flow.flow {
                        subs2.incrementAndGet()
                        cartRepo.observeActiveGuestOwner().collect { emit(it) }
                    }

                override suspend fun getActiveGuestOwner():
                    com.example.foodapp.domain.model.CartOwner.Guest? {
                    if (reads2.incrementAndGet() == 1) {
                        error("Simulated first getActiveGuestOwner failure")
                    }
                    return cartRepo.getActiveGuestOwner()
                }
            }
        val state2 = SavedStateHandle(mapOf(Screen.Detail.ARG_FOOD_ID to pizza.id))
        val observer2 = ObserveActiveGuestCartUseCase(failOnceReadRepo, totalUseCase, appScope)
        val vm2 =
            composeTestRule.runOnIdle {
                FoodDetailViewModel(foodRepo, failOnceReadRepo, observer2, state2).also {
                    currentVm.value = it
                }
            }
        composeTestRule.waitUntil(5_000L) {
            vm2.isCartSessionError.value &&
                !vm2.isDraftSessionReady.value &&
                runCatching {
                        composeTestRule
                            .onNodeWithTag("detail_retry_cart_session")
                            .assertIsDisplayed()
                        true
                    }
                    .getOrDefault(false)
        }
        assertEquals(1, reads2.get())
        assertEquals(1, subs2.get())
        assertEquals(0, vm2.cartBadgeCount.value)
        composeTestRule.runOnUiThread { recomposeTick = 1 }
        composeTestRule.waitForIdle()
        assertEquals(1, reads2.get())

        // Switch A2 -> B2 (equal badge = 2!) while in ReadError -> still unified badge=0, zero leak
        composeTestRule.runOnIdle {
            vm2.updateNote("PRIVATE_A_ERR")
            vm2.incrementQuantity()
            vm2.requestAddToCart()
        }
        composeTestRule.waitForIdle()
        assertEquals(
            listOf("A2" to 2),
            runBlocking { cartRepo.getCartSnapshot(guestA2).map { it.note to it.quantity } },
        )
        val guestB2 = runBlocking {
            val b =
                (cartRepo.startNewGuestSession(clearPreviousItems = true)
                        as CartOperationResult.Success)
                    .value
            cartRepo.addItem(b, pizza, 2, "B2_EQ")
            b
        }
        composeTestRule.waitForIdle()
        assertEquals(0, vm2.cartBadgeCount.value)
        assertEquals("", vm2.note.value)
        assertEquals(1, vm2.quantity.value)
        assertEquals(
            listOf("B2_EQ" to 2),
            runBlocking { cartRepo.getCartSnapshot(guestB2).map { it.note to it.quantity } },
        )

        // Tap Retry -> recovers B2 (badge=2), controls enabled, B2 adds B2_VALID cleanly once!
        composeTestRule.onNodeWithTag("detail_retry_cart_session").performScrollTo().performClick()
        composeTestRule.waitUntil(5_000L) {
            !vm2.isCartSessionError.value &&
                vm2.isDraftSessionReady.value &&
                vm2.cartBadgeCount.value == 2 &&
                state2.get<String>(FoodDetailViewModel.KEY_DRAFT_OWNER_KEY) == guestB2.storageKey
        }
        assertEquals(2, reads2.get())
        assertEquals(2, subs2.get())
        val note2 = composeTestRule.onNodeWithTag("detail_note_input")
        note2.performScrollTo().assertIsEnabled()
        note2.performTextInput("B2_VALID")
        composeTestRule.waitUntil(5_000L) { vm2.note.value == "B2_VALID" }
        composeTestRule.waitForIdle()
        dismissImeAndWaitHidden()
        composeTestRule
            .onNodeWithText(context.getString(R.string.action_add_to_cart))
            .performClick()
        composeTestRule.waitUntil(5_000L) {
            runBlocking { cartRepo.getCartSnapshot(guestB2).size == 2 }
        }
        assertEquals(
            listOf("B2_EQ" to 2, "B2_VALID" to 1),
            runBlocking { cartRepo.getCartSnapshot(guestB2).map { it.note to it.quantity } },
        )
    }

    @Test
    fun task415_realRoomCompose_confirmedNullFirstGuest_backgroundSwitchAndProcessDeathIsolation() {
        val context = composeTestRule.activity
        val pizza = sampleFood("food_001", priceVnd = 89_000L)
        val foodRepo =
            FakeCartFlowFoodRepository().apply {
                categories.value = DataStreamState.Success(listOf(sampleCategory()))
                foods.value = DataStreamState.Success(listOf(pizza))
                settings.value = DataStreamState.Success(sampleStoreSettings())
            }
        val state = SavedStateHandle(mapOf(Screen.Detail.ARG_FOOD_ID to pizza.id))
        val vm = FoodDetailViewModel(foodRepo, cartRepo, cartObserver, state)

        var showRoute by mutableStateOf(true)
        val currentVm = mutableStateOf(vm)
        composeTestRule.setContent {
            FoodAppTheme {
                if (showRoute) {
                    androidx.compose.runtime.key(currentVm.value) {
                        FoodDetailRoute(
                            onBackClick = {},
                            onOpenDetail = {},
                            onOpenCart = {},
                            viewModel = currentVm.value,
                        )
                    }
                }
            }
        }

        // 1. Confirmed(null) (no guest in Room yet) MUST NOT be treated as Pending:
        //    User can edit and atomically create the first guest session!
        composeTestRule.waitUntil(5_000L) {
            vm.isDraftSessionReady.value &&
                vm.canAddCurrentFoodToCart() &&
                state.get<String>(FoodDetailViewModel.KEY_DRAFT_OWNER_KEY) ==
                    FoodDetailViewModel.OWNER_NONE_MARKER
        }
        val noteNode = composeTestRule.onNodeWithTag("detail_note_input")
        noteNode.performScrollTo().assertIsEnabled()
        noteNode.performTextInput("FIRST_USER_NOTE")
        composeTestRule.waitUntil(5_000L) { vm.note.value == "FIRST_USER_NOTE" }
        composeTestRule.waitForIdle()
        dismissImeAndWaitHidden()
        composeTestRule
            .onNodeWithText(context.getString(R.string.action_add_to_cart))
            .performClick()
        composeTestRule.waitUntil(5_000L) { vm.cartBadgeCount.value == 1 }
        val guestA = runBlocking { cartRepo.getActiveGuestOwner()!! }
        assertEquals(
            listOf("FIRST_USER_NOTE" to 1),
            runBlocking { cartRepo.getCartSnapshot(guestA).map { it.note to it.quantity } },
        )

        // 2. Guest A prepares a private draft, then Detail leaves composition (background stop),
        //    Room switches A -> B with EQUAL badge (1 == 1), then Detail returns -> zero A leak!
        composeTestRule.runOnIdle {
            vm.updateNote("PRIVATE_A_LEAVE")
            vm.incrementQuantity()
        }
        composeTestRule.waitUntil(5_000L) {
            vm.note.value == "PRIVATE_A_LEAVE" && vm.quantity.value == 2
        }
        val savedBeforeDeath =
            composeTestRule.runOnIdle {
                SavedStateHandle(state.keys().associateWith { state.get<Any>(it) })
            }
        composeTestRule.runOnUiThread { showRoute = false }
        composeTestRule.waitForIdle()
        assertEquals(0, vm.cartBadgeCount.value)
        assertEquals("", vm.note.value)
        assertEquals(1, vm.quantity.value)

        val guestB = runBlocking {
            val b =
                (cartRepo.startNewGuestSession(clearPreviousItems = true)
                        as CartOperationResult.Success)
                    .value
            cartRepo.addItem(b, pizza, 1, "B_SAME_BADGE")
            b
        }
        composeTestRule.runOnUiThread { showRoute = true }
        composeTestRule.waitUntil(5_000L) {
            vm.isDraftSessionReady.value &&
                vm.cartBadgeCount.value == 1 &&
                state.get<String>(FoodDetailViewModel.KEY_DRAFT_OWNER_KEY) == guestB.storageKey
        }
        assertEquals("", vm.note.value)
        assertEquals(1, vm.quantity.value)
        assertEquals(
            0,
            composeTestRule
                .onAllNodesWithText("PRIVATE_A_LEAVE", substring = true)
                .fetchSemanticsNodes()
                .size,
        )

        // 3. Simulated process death restoring A's SavedStateHandle while Room is on B ->
        //    NEVER exposes PRIVATE_A_LEAVE and scrubs handle cleanly!
        val recreatedVm =
            composeTestRule.runOnIdle {
                FoodDetailViewModel(foodRepo, cartRepo, cartObserver, savedBeforeDeath).also {
                    currentVm.value = it
                }
            }
        composeTestRule.waitUntil(5_000L) {
            recreatedVm.isDraftSessionReady.value &&
                recreatedVm.cartBadgeCount.value == 1 &&
                savedBeforeDeath.get<String>(FoodDetailViewModel.KEY_DRAFT_OWNER_KEY) ==
                    guestB.storageKey
        }
        assertEquals("", recreatedVm.note.value)
        assertEquals(1, recreatedVm.quantity.value)
        assertEquals("", savedBeforeDeath.get<String>(FoodDetailViewModel.KEY_NOTE))
        assertEquals(1, savedBeforeDeath.get<Int>(FoodDetailViewModel.KEY_QUANTITY))
        assertEquals(
            0,
            composeTestRule
                .onAllNodesWithText("PRIVATE_A_LEAVE", substring = true)
                .fetchSemanticsNodes()
                .size,
        )
    }

    private fun dismissImeAndWaitHidden() {
        composeTestRule.runOnIdle {
            composeTestRule.activity.currentFocus?.clearFocus()
            WindowInsetsControllerCompat(
                    composeTestRule.activity.window,
                    composeTestRule.activity.window.decorView,
                )
                .hide(WindowInsetsCompat.Type.ime())
        }
        composeTestRule.waitUntil(5_000L) {
            val insets = ViewCompat.getRootWindowInsets(composeTestRule.activity.window.decorView)
            insets == null ||
                (!insets.isVisible(WindowInsetsCompat.Type.ime()) &&
                    insets.getInsets(WindowInsetsCompat.Type.ime()).bottom == 0)
        }
        composeTestRule.waitForIdle()
    }
}
