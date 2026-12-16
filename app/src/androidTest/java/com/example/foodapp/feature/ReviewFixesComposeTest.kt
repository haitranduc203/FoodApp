package com.example.foodapp.feature

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.foodapp.R
import com.example.foodapp.core.navigation.Screen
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
import com.example.foodapp.domain.usecase.CalculateCartTotalUseCase
import com.example.foodapp.domain.usecase.ObserveActiveGuestCartUseCase
import com.example.foodapp.feature.fooddetail.FoodDetailRoute
import com.example.foodapp.feature.fooddetail.FoodDetailViewModel
import com.example.foodapp.feature.home.HomeRoute
import com.example.foodapp.feature.home.HomeViewModel
import com.example.foodapp.feature.itemlist.ItemListRoute
import com.example.foodapp.feature.itemlist.ItemListViewModel
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReviewFixesComposeTest {

    @get:Rule val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var testRoomDb: AppDatabase
    private lateinit var testCartRepo: CartRepositoryImpl
    private lateinit var testCartScope: CoroutineScope
    private lateinit var testCartObserver: ObserveActiveGuestCartUseCase

    @Before
    fun setUpRoomCart() {
        testRoomDb =
            Room.inMemoryDatabaseBuilder(composeTestRule.activity, AppDatabase::class.java).build()
        testCartRepo = CartRepositoryImpl(testRoomDb, testRoomDb.cartDao())
        testCartScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        testCartObserver =
            ObserveActiveGuestCartUseCase(testCartRepo, CalculateCartTotalUseCase(), testCartScope)
    }

    @After
    fun tearDownRoomCart() {
        testCartScope.cancel()
        testRoomDb.close()
    }

    private class FakeComposeFoodRepository : FoodRepository {
        val categories = MutableStateFlow<DataStreamState<List<Category>>>(DataStreamState.Loading)
        val foods = MutableStateFlow<DataStreamState<List<Food>>>(DataStreamState.Loading)
        val settings =
            MutableStateFlow<DataStreamState<StoreSettings?>>(DataStreamState.Success(null))
        val menuSync = MutableStateFlow<MenuSyncState>(MenuSyncState.Verified(1L))

        override val categoriesState: StateFlow<DataStreamState<List<Category>>> =
            categories.asStateFlow()
        override val foodsState: StateFlow<DataStreamState<List<Food>>> = foods.asStateFlow()
        override val storeSettingsState: StateFlow<DataStreamState<StoreSettings?>> =
            settings.asStateFlow()
        override val menuSyncState: StateFlow<MenuSyncState> = menuSync.asStateFlow()

        val categoriesRetries = AtomicInteger(0)
        val foodsRetries = AtomicInteger(0)
        val storeSettingsRetries = AtomicInteger(0)
        val menuSyncRetries = AtomicInteger(0)
        val verifyCalls = AtomicInteger(0)
        var onRetryCategories: (() -> Unit)? = null
        var onRetryFoods: (() -> Unit)? = null
        var onRetryStoreSettings: (() -> Unit)? = null
        var onRetryMenuSync: (() -> Unit)? = null
        var onVerifyFood: (suspend (String) -> FoodVerificationResult)? = null

        override val lastKnownStoreSettings: StoreSettings?
            get() = _lastKnownStoreSettings

        private var _lastKnownStoreSettings: StoreSettings? = null

        fun emitStoreSettings(state: DataStreamState<StoreSettings?>) {
            if (state is DataStreamState.Success) {
                _lastKnownStoreSettings = state.data
            }
            settings.value = state
        }

        override fun retryCategories() {
            categoriesRetries.incrementAndGet()
            onRetryCategories?.invoke()
        }

        override fun retryFoods() {
            foodsRetries.incrementAndGet()
            onRetryFoods?.invoke()
        }

        override fun retryStoreSettings() {
            storeSettingsRetries.incrementAndGet()
            onRetryStoreSettings?.invoke()
        }

        override fun retryMenuSync() {
            menuSyncRetries.incrementAndGet()
            onRetryMenuSync?.invoke()
        }

        override suspend fun verifyOrderableFoodForCart(foodId: String): FoodVerificationResult {
            verifyCalls.incrementAndGet()
            onVerifyFood?.let {
                return it(foodId)
            }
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
            val allFoods =
                (foods.value as? DataStreamState.Success)?.data
                    ?: return FoodVerificationResult.Unverified(
                        UnverifiedReason.VERIFICATION_FAILED
                    )
            val found =
                MenuFilters.findVisibleFoodById(allFoods, cats, foodId.trim())
                    ?: return FoodVerificationResult.Unavailable
            if (!found.isAvailable) return FoodVerificationResult.OutOfStock(found)
            if (!found.canBeOrdered) return FoodVerificationResult.Unavailable
            return FoodVerificationResult.Orderable(found)
        }
    }

    private fun sampleStoreSettings(isAcceptingOrders: Boolean = true) =
        StoreSettings(
            storeName = "Love Food Kitchen",
            address = "125 Nguyễn Thị Minh Khai, Quận 1",
            phone = "0901234567",
            isAcceptingOrders = isAcceptingOrders,
            openingTime = "08:00",
            closingTime = "22:00",
            timezone = "Asia/Ho_Chi_Minh",
            shippingFeeVnd = 15_000L,
            freeShippingThresholdVnd = 150_000L,
            minimumOrderVnd = 30_000L,
            estimatedPreparationMinutes = 20,
            updatedAt = 1_797_210_000_000L,
        )

    private fun sampleCategory(id: String = "cat_001", name: String = "Pizza") =
        Category(id = id, name = name, imagePath = "file:///android_asset/category/cat1.png")

    private fun sampleFood(
        id: String = "food_001",
        categoryId: String = "cat_001",
        name: String = "Pizza phô mai Margherita",
        priceVnd: Long = 89_000L,
        isActive: Boolean = true,
        isAvailable: Boolean = true,
        isFeatured: Boolean = true,
    ) =
        Food(
            id = id,
            categoryId = categoryId,
            name = name,
            description = "Đế bánh mỏng giòn phủ phô mai mozzarella.",
            priceVnd = priceVnd,
            imagePath = "file:///android_asset/food/margherita.jpg",
            rating = 4.5,
            preparationTimeMinutes = 15,
            calories = 550,
            isActive = isActive,
            isAvailable = isAvailable,
            isFeatured = isFeatured,
            createdAt = 1_794_704_400_000L,
            updatedAt = 1_797_159_600_000L,
        )

    @Test
    fun itemListRoute_errorState_doesNotAutoRetryOnRecomposition_andHidesTechnicalMessage() {
        val technicalError = "Firebase Database error: Permission denied at /Foods"
        val repository =
            FakeComposeFoodRepository().apply {
                categories.value =
                    DataStreamState.Success(listOf(sampleCategory("cat_003", "Gà rán & Cánh gà")))
                foods.value = DataStreamState.Error(IllegalStateException(technicalError))
                onRetryFoods = {
                    foods.value =
                        DataStreamState.Success(
                            listOf(
                                sampleFood(
                                    id = "food_017",
                                    categoryId = "cat_003",
                                    name = "Gà rán giòn truyền thống",
                                    priceVnd = 59_000L,
                                ),
                                sampleFood(
                                    id = "food_020",
                                    categoryId = "cat_003",
                                    name = "Cánh gà sốt mật ong",
                                    priceVnd = 69_000L,
                                    isAvailable = false,
                                ),
                            )
                        )
                }
            }
        val viewModel =
            ItemListViewModel(
                foodRepository = repository,
                savedStateHandle = SavedStateHandle(mapOf(Screen.Items.ARG_ID to "cat_003")),
            )
        var titleState by mutableStateOf("Gà rán (0)")

        composeTestRule.setContent {
            FoodAppTheme {
                ItemListRoute(
                    fallbackTitle = titleState,
                    onBackClick = {},
                    onOpenDetail = {},
                    viewModel = viewModel,
                )
            }
        }

        val expectedError = composeTestRule.activity.getString(R.string.error_load_foods)
        val retryLabel = composeTestRule.activity.getString(R.string.action_retry)
        val outOfStockLabel = composeTestRule.activity.getString(R.string.label_out_of_stock)

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText(expectedError).assertIsDisplayed()
        composeTestRule.onNodeWithText(technicalError, substring = true).assertDoesNotExist()
        assertEquals(0, repository.foodsRetries.get())

        // Trigger multiple real Compose recompositions while ItemListRoute is in Error state
        composeTestRule.runOnIdle { titleState = "Gà rán (1)" }
        composeTestRule.waitForIdle()
        composeTestRule.runOnIdle { titleState = "Gà rán (2)" }
        composeTestRule.waitForIdle()
        assertEquals(0, repository.foodsRetries.get())
        composeTestRule.onNodeWithText(expectedError).assertIsDisplayed()

        // Click Retry once -> recovers and renders both VNĐ price and out-of-stock badge
        composeTestRule.onNodeWithText(retryLabel).performClick()
        composeTestRule.waitForIdle()

        assertEquals(1, repository.foodsRetries.get())
        composeTestRule.onNodeWithText("Gà rán giòn truyền thống").assertIsDisplayed()
        composeTestRule.onNodeWithText("59.000 \u20AB").assertIsDisplayed()
        composeTestRule.onNodeWithText("Cánh gà sốt mật ong").assertIsDisplayed()
        composeTestRule.onNodeWithText(outOfStockLabel).assertIsDisplayed()
    }

    @Test
    fun homeRoute_errorStates_displayVietnameseResourcesAndRetryIndependently() {
        val categoryTechnicalError = "Firebase Database error: Permission denied at /Category"
        val foodsTechnicalError = "ClassMapper: No setter/field for Price"
        val repository =
            FakeComposeFoodRepository().apply {
                categories.value =
                    DataStreamState.Error(IllegalStateException(categoryTechnicalError))
                foods.value = DataStreamState.Error(RuntimeException(foodsTechnicalError))
                onRetryCategories = {
                    categories.value =
                        DataStreamState.Success(listOf(sampleCategory("cat_001", "Pizza")))
                }
                onRetryFoods = {
                    foods.value =
                        DataStreamState.Success(
                            listOf(
                                sampleFood(
                                    id = "food_001",
                                    categoryId = "cat_001",
                                    isFeatured = true,
                                )
                            )
                        )
                }
            }
        val viewModel = HomeViewModel(repository, testCartObserver)

        composeTestRule.setContent {
            FoodAppTheme {
                HomeRoute(onOpenItems = { _, _ -> }, onOpenDetail = {}, viewModel = viewModel)
            }
        }

        val categoryErrorText = composeTestRule.activity.getString(R.string.error_load_categories)
        val foodErrorText = composeTestRule.activity.getString(R.string.error_load_foods)
        val retryLabel = composeTestRule.activity.getString(R.string.action_retry)

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText(categoryErrorText).assertIsDisplayed()
        composeTestRule.onNodeWithText(foodErrorText).assertIsDisplayed()
        composeTestRule.onNodeWithText("Permission denied", substring = true).assertDoesNotExist()
        composeTestRule.onNodeWithText("ClassMapper", substring = true).assertDoesNotExist()

        // Retry categories only
        composeTestRule.onAllNodesWithText(retryLabel)[0].performClick()
        composeTestRule.waitForIdle()
        assertEquals(1, repository.categoriesRetries.get())
        assertEquals(0, repository.foodsRetries.get())
        composeTestRule.onNodeWithText("Pizza").assertIsDisplayed()
        composeTestRule.onNodeWithText(foodErrorText).assertIsDisplayed()

        // Retry featured foods
        composeTestRule.onNodeWithText(retryLabel).performClick()
        composeTestRule.waitForIdle()
        assertEquals(1, repository.foodsRetries.get())
        composeTestRule.onNodeWithText("Pizza phô mai Margherita").assertIsDisplayed()
        composeTestRule.onNodeWithText("89.000 \u20AB").assertIsDisplayed()
    }

    @Test
    fun foodDetailRoute_handlesLiveOutOfStockAndHiddenTransitionsAndRetry() {
        val repository =
            FakeComposeFoodRepository().apply {
                categories.value =
                    DataStreamState.Success(listOf(sampleCategory("cat_001", "Pizza")))
                foods.value =
                    DataStreamState.Error(IllegalStateException("Permission denied at /Foods"))
                onRetryFoods = {
                    foods.value =
                        DataStreamState.Success(
                            listOf(
                                sampleFood(
                                    id = "food_001",
                                    name = "Pizza phô mai Margherita",
                                    isActive = true,
                                    isAvailable = false,
                                ),
                                sampleFood(
                                    id = "food_002",
                                    name = "Pizza xúc xích Pepperoni",
                                    isActive = true,
                                    isAvailable = true,
                                ),
                            )
                        )
                }
            }
        val viewModel =
            FoodDetailViewModel(
                foodRepository = repository,
                cartRepository = testCartRepo,
                observeActiveGuestCartUseCase = testCartObserver,
                savedStateHandle = SavedStateHandle(mapOf(Screen.Detail.ARG_FOOD_ID to "food_001")),
            )

        composeTestRule.setContent {
            FoodAppTheme {
                FoodDetailRoute(
                    onBackClick = {},
                    onOpenDetail = {},
                    onOpenCart = {},
                    viewModel = viewModel,
                )
            }
        }

        val detailError = composeTestRule.activity.getString(R.string.error_load_food_detail)
        val retryLabel = composeTestRule.activity.getString(R.string.action_retry)
        val outOfStockCta = composeTestRule.activity.getString(R.string.action_out_of_stock)
        val unavailableMsg = composeTestRule.activity.getString(R.string.detail_food_unavailable)

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText(detailError).assertIsDisplayed()
        composeTestRule.onNodeWithText("Permission denied", substring = true).assertDoesNotExist()

        composeTestRule.onNodeWithText(retryLabel).performClick()
        composeTestRule.waitForIdle()

        // Out-of-stock food shows disabled CTA and blocks add-to-cart in Room
        composeTestRule.onNodeWithText("Pizza phô mai Margherita").assertIsDisplayed()
        composeTestRule.onNodeWithText(outOfStockCta).assertIsDisplayed()
        composeTestRule.onNodeWithText(outOfStockCta).performClick()
        composeTestRule.waitForIdle()
        assertEquals(null, runBlocking { testCartRepo.getActiveGuestOwner() })

        // Live transition to isActive = false immediately transitions to Unavailable state
        composeTestRule.runOnIdle {
            repository.foods.value =
                DataStreamState.Success(
                    listOf(sampleFood(id = "food_001", isActive = false, isAvailable = false))
                )
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText(unavailableMsg).assertIsDisplayed()
    }

    @Test
    fun legacyCartUpgrade_ignoresOldCartListAndV2PreservesOtherPrefsAndSavesNewVndCartInRoom() {
        val prefsName = "test_legacy_cart_upgrade_prefs"
        val prefs = composeTestRule.activity.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        try {
            val legacyUsdJson = """[{"Id":1,"Title":"Margherita","Price":10.99,"numberInCart":2}]"""
            val legacyV2Json =
                """[{"foodId":"food_001","foodName":"Old","unitPriceVnd":89000,"quantity":5}]"""
            prefs
                .edit()
                .putString("CartList", legacyUsdJson)
                .putString("CartList_v2", legacyV2Json)
                .putString("unrelated_user_setting", "must_remain_intact")
                .commit()

            // Fresh Room cart MUST start empty regardless of legacy CartList / CartList_v2 keys
            runBlocking {
                assertEquals(null, testCartRepo.getActiveGuestOwner())
                val guest =
                    (testCartRepo.getOrCreateActiveGuestOwner() as CartOperationResult.Success)
                        .value
                assertTrue(testCartRepo.getCartSnapshot(guest).isEmpty())

                // Adding a VNĐ dish writes strictly into Room, never touching SharedPreferences
                val added =
                    testCartRepo.addItem(
                        owner = guest,
                        food = sampleFood(id = "food_001", priceVnd = 89_000L),
                        quantity = 2,
                        note = "Ít cay",
                    )
                assertTrue(added is CartOperationResult.Success)

                val persisted = testCartRepo.getCartSnapshot(guest)
                assertEquals(1, persisted.size)
                assertEquals("food_001", persisted.single().foodId)
                assertEquals(89_000L, persisted.single().unitPriceVnd)
                assertEquals(2, persisted.single().quantity)
                assertEquals("Ít cay", persisted.single().note)
                assertEquals(178_000L, persisted.single().lineTotalVnd)
            }

            // Neither legacy keys nor unrelated preferences were wiped or overwritten
            assertEquals(legacyUsdJson, prefs.getString("CartList", null))
            assertEquals(legacyV2Json, prefs.getString("CartList_v2", null))
            assertEquals("must_remain_intact", prefs.getString("unrelated_user_setting", null))
        } finally {
            prefs.edit().clear().commit()
        }
    }

    @Test
    fun p302_homeRoute_storeSettingsErrorPreservesStalePausedAndRetriesIndependentlyWithoutAutoRetry() {
        val paused = sampleStoreSettings(isAcceptingOrders = false)
        val open = sampleStoreSettings(isAcceptingOrders = true)
        val repository =
            FakeComposeFoodRepository().apply {
                categories.value =
                    DataStreamState.Success(listOf(sampleCategory("cat_001", "Pizza")))
                foods.value =
                    DataStreamState.Success(
                        listOf(
                            sampleFood(id = "food_001", categoryId = "cat_001", isFeatured = true)
                        )
                    )
                emitStoreSettings(DataStreamState.Loading)
                onRetryStoreSettings = { emitStoreSettings(DataStreamState.Success(paused)) }
            }
        val viewModel = HomeViewModel(repository, testCartObserver)
        var recomposeTick by mutableStateOf(0)

        composeTestRule.setContent {
            val unusedTick = recomposeTick
            FoodAppTheme {
                HomeRoute(
                    onOpenItems = { _, _ -> unusedTick.hashCode() },
                    onOpenDetail = {},
                    viewModel = viewModel,
                )
            }
        }

        val loadingMsg = composeTestRule.activity.getString(R.string.store_settings_loading)
        val pausedMsg = composeTestRule.activity.getString(R.string.home_store_paused)
        val settingsErrorMsg =
            composeTestRule.activity.getString(R.string.error_load_store_settings)
        val stalePausedMsg =
            composeTestRule.activity.getString(R.string.store_settings_stale_paused_notice)
        val retryLabel = composeTestRule.activity.getString(R.string.action_retry)

        // 1. Loading state is distinct from Empty/Error
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText(loadingMsg).assertIsDisplayed()
        composeTestRule.onNodeWithText("Pizza phô mai Margherita").assertIsDisplayed()

        // 2. Success (isAcceptingOrders = false)
        composeTestRule.runOnIdle { repository.emitStoreSettings(DataStreamState.Success(paused)) }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText(pausedMsg).assertIsDisplayed()

        // 3. Error after paused -> keeps menu, shows Vietnamese error + stale paused warning +
        // Retry, hides unverified fees & accepting status
        composeTestRule.runOnIdle {
            repository.emitStoreSettings(
                DataStreamState.Error(IllegalStateException("shippingFeeVnd = oops"))
            )
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText(settingsErrorMsg).assertIsDisplayed()
        composeTestRule.onNodeWithText(stalePausedMsg).assertIsDisplayed()
        composeTestRule.onNodeWithText(retryLabel).assertIsDisplayed()
        composeTestRule.onNodeWithText("Pizza phô mai Margherita").assertIsDisplayed()
        composeTestRule.onNodeWithText("Đang nhận đơn", substring = true).assertDoesNotExist()
        composeTestRule.onNodeWithText("15.000 \u20AB", substring = true).assertDoesNotExist()
        composeTestRule.onNodeWithText("oops", substring = true).assertDoesNotExist()

        // Multiple recompositions must NOT auto-retry StoreSettings
        composeTestRule.runOnIdle { recomposeTick = 1 }
        composeTestRule.waitForIdle()
        composeTestRule.runOnIdle { recomposeTick = 2 }
        composeTestRule.waitForIdle()
        assertEquals(0, repository.storeSettingsRetries.get())

        // 4. Independent Retry calls ONLY retryStoreSettings() -> recovers to false
        composeTestRule.onNodeWithText(retryLabel).performClick()
        composeTestRule.waitForIdle()
        assertEquals(1, repository.storeSettingsRetries.get())
        assertEquals(0, repository.categoriesRetries.get())
        assertEquals(0, repository.foodsRetries.get())
        composeTestRule.onNodeWithText(pausedMsg).assertIsDisplayed()

        // 5. Transitions cleanly false -> true
        composeTestRule.runOnIdle { repository.emitStoreSettings(DataStreamState.Success(open)) }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Đang nhận đơn • 08:00 - 22:00").assertIsDisplayed()
        composeTestRule
            .onNodeWithText("Phí giao 15.000 \u20AB • Miễn phí từ 150.000 \u20AB")
            .assertIsDisplayed()
    }

    @Test
    fun p302_foodDetailRoute_storeSettingsErrorPreservesFoodQuantityStalePausedAndRetriesIndependently() {
        val paused = sampleStoreSettings(isAcceptingOrders = false)
        val open = sampleStoreSettings(isAcceptingOrders = true)
        val repository =
            FakeComposeFoodRepository().apply {
                categories.value =
                    DataStreamState.Success(listOf(sampleCategory("cat_001", "Pizza")))
                foods.value =
                    DataStreamState.Success(
                        listOf(
                            sampleFood(
                                id = "food_001",
                                categoryId = "cat_001",
                                name = "Pizza phô mai Margherita",
                                priceVnd = 89_000L,
                            )
                        )
                    )
                emitStoreSettings(DataStreamState.Success(paused))
                onRetryStoreSettings = { emitStoreSettings(DataStreamState.Success(paused)) }
            }
        val viewModel =
            FoodDetailViewModel(
                foodRepository = repository,
                cartRepository = testCartRepo,
                observeActiveGuestCartUseCase = testCartObserver,
                savedStateHandle = SavedStateHandle(mapOf(Screen.Detail.ARG_FOOD_ID to "food_001")),
            )
        var recomposeTick by mutableStateOf(0)

        composeTestRule.setContent {
            val unusedTick = recomposeTick
            FoodAppTheme {
                FoodDetailRoute(
                    onBackClick = { unusedTick.hashCode() },
                    onOpenDetail = {},
                    onOpenCart = {},
                    viewModel = viewModel,
                )
            }
        }

        val detailPausedMsg =
            composeTestRule.activity.getString(R.string.detail_store_paused_notice)
        val settingsErrorMsg =
            composeTestRule.activity.getString(R.string.error_load_store_settings)
        val stalePausedMsg =
            composeTestRule.activity.getString(R.string.store_settings_stale_paused_notice)
        val retryLabel = composeTestRule.activity.getString(R.string.action_retry)

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText(detailPausedMsg).assertIsDisplayed()

        // Increase quantity to 3 before StoreSettings fails
        composeTestRule.runOnIdle {
            viewModel.incrementQuantity()
            viewModel.incrementQuantity()
        }
        composeTestRule.waitForIdle()
        assertEquals(3, viewModel.quantity.value)

        // StoreSettings fails -> Detail keeps food, quantity=3, cart CTA, shows error + stale
        // paused + Retry, hides unverified shipping promo
        composeTestRule.runOnIdle {
            repository.emitStoreSettings(
                DataStreamState.Error(IllegalStateException("shippingFeeVnd = oops"))
            )
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Pizza phô mai Margherita").assertIsDisplayed()
        composeTestRule.onNodeWithText(settingsErrorMsg).assertIsDisplayed()
        composeTestRule.onNodeWithText(stalePausedMsg).assertIsDisplayed()
        composeTestRule.onNodeWithText(retryLabel).assertIsDisplayed()
        composeTestRule
            .onNodeWithText("Miễn phí giao hàng cho đơn từ", substring = true)
            .assertDoesNotExist()
        composeTestRule.onNodeWithText("oops", substring = true).assertDoesNotExist()

        // Recomposition must NOT auto-retry
        composeTestRule.runOnIdle { recomposeTick = 1 }
        composeTestRule.waitForIdle()
        assertEquals(0, repository.storeSettingsRetries.get())

        // Retry only StoreSettings -> preserves quantity=3 and food, recovers to paused (false)
        composeTestRule.onNodeWithText(retryLabel).performClick()
        composeTestRule.waitForIdle()
        assertEquals(1, repository.storeSettingsRetries.get())
        assertEquals(0, repository.foodsRetries.get())
        assertEquals(0, repository.categoriesRetries.get())
        assertEquals(3, viewModel.quantity.value)
        composeTestRule.onNodeWithText(detailPausedMsg).assertIsDisplayed()

        // Transition false -> true restores verified free-shipping threshold
        composeTestRule.runOnIdle { repository.emitStoreSettings(DataStreamState.Success(open)) }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText(detailPausedMsg).assertDoesNotExist()
        composeTestRule
            .onNodeWithText("Miễn phí giao hàng cho đơn từ 150.000 \u20AB")
            .assertIsDisplayed()
    }

    @Test
    fun p301_navigationBackToHomeAfterWhileSubscribedStop_preservesStalePausedAndClearsWhenReopened() {
        val open = sampleStoreSettings(isAcceptingOrders = true)
        val paused = sampleStoreSettings(isAcceptingOrders = false)
        val repository =
            FakeComposeFoodRepository().apply {
                categories.value =
                    DataStreamState.Success(listOf(sampleCategory("cat_001", "Pizza")))
                foods.value =
                    DataStreamState.Success(
                        listOf(
                            sampleFood(
                                id = "food_001",
                                categoryId = "cat_001",
                                name = "Pizza phô mai Margherita",
                                priceVnd = 89_000L,
                                isFeatured = true,
                            )
                        )
                    )
                emitStoreSettings(DataStreamState.Success(open))
                onRetryStoreSettings = { emitStoreSettings(DataStreamState.Success(paused)) }
            }
        val homeVm = HomeViewModel(repository, testCartObserver)
        val detailVm =
            FoodDetailViewModel(
                foodRepository = repository,
                cartRepository = testCartRepo,
                observeActiveGuestCartUseCase = testCartObserver,
                savedStateHandle = SavedStateHandle(mapOf(Screen.Detail.ARG_FOOD_ID to "food_001")),
            )
        var showDetail by mutableStateOf(false)

        composeTestRule.setContent {
            FoodAppTheme {
                if (!showDetail) {
                    HomeRoute(
                        onOpenItems = { _, _ -> },
                        onOpenDetail = { showDetail = true },
                        viewModel = homeVm,
                    )
                } else {
                    FoodDetailRoute(
                        onBackClick = { showDetail = false },
                        onOpenDetail = {},
                        onOpenCart = {},
                        viewModel = detailVm,
                    )
                }
            }
        }

        val settingsErrorMsg =
            composeTestRule.activity.getString(R.string.error_load_store_settings)
        val stalePausedMsg =
            composeTestRule.activity.getString(R.string.store_settings_stale_paused_notice)
        val retryLabel = composeTestRule.activity.getString(R.string.action_retry)

        // 1. Start on Home while store is open (true)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Đang nhận đơn • 08:00 - 22:00").assertIsDisplayed()

        // 2. Navigate to Detail (Home leaves composition!) and wait >5s so HomeViewModel stops
        // upstream
        composeTestRule.runOnIdle { showDetail = true }
        composeTestRule.waitForIdle()
        Thread.sleep(5_300L)

        // 3. While on Detail, store pauses (false) then StoreSettings errors ("oops")
        composeTestRule.runOnIdle { repository.emitStoreSettings(DataStreamState.Success(paused)) }
        composeTestRule.waitForIdle()
        composeTestRule.runOnIdle {
            repository.emitStoreSettings(
                DataStreamState.Error(IllegalStateException("shippingFeeVnd = oops"))
            )
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText(stalePausedMsg).assertIsDisplayed()
        composeTestRule.onNodeWithText(settingsErrorMsg).assertIsDisplayed()

        // 4. Return to Home (SAME HomeViewModel instance!) -> MUST preserve stale paused warning
        composeTestRule.runOnIdle { showDetail = false }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText(stalePausedMsg).assertIsDisplayed()
        composeTestRule.onNodeWithText(settingsErrorMsg).assertIsDisplayed()
        composeTestRule.onNodeWithText(retryLabel).assertIsDisplayed()
        composeTestRule.onNodeWithText("Đang nhận đơn", substring = true).assertDoesNotExist()
        composeTestRule.onNodeWithText("15.000 \u20AB", substring = true).assertDoesNotExist()

        // Independent Retry calls ONLY retryStoreSettings()
        composeTestRule.onNodeWithText(retryLabel).performClick()
        composeTestRule.waitForIdle()
        assertEquals(1, repository.storeSettingsRetries.get())
        assertEquals(0, repository.categoriesRetries.get())
        assertEquals(0, repository.foodsRetries.get())

        // 5. Reverse case: leave Home >5s while paused, reopen to true then error -> Home must NOT
        // show stale paused
        composeTestRule.runOnIdle { showDetail = true }
        composeTestRule.waitForIdle()
        Thread.sleep(5_300L)
        composeTestRule.runOnIdle { repository.emitStoreSettings(DataStreamState.Success(open)) }
        composeTestRule.waitForIdle()
        composeTestRule.runOnIdle {
            repository.emitStoreSettings(
                DataStreamState.Error(IllegalStateException("shippingFeeVnd = bad"))
            )
        }
        composeTestRule.waitForIdle()
        composeTestRule.runOnIdle { showDetail = false }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText(settingsErrorMsg).assertIsDisplayed()
        composeTestRule.onNodeWithText(stalePausedMsg).assertDoesNotExist()
        composeTestRule.onNodeWithText("Đang nhận đơn", substring = true).assertDoesNotExist()
    }

    @Test
    fun p201_foodDetailRoute_blocksStaleUnverifiedAndOutOfStockCartWrites_andPreservesExistingCart() {
        val context = composeTestRule.activity

        val food001 = sampleFood(id = "food_001", priceVnd = 89_000L, isAvailable = true)
        val food002 =
            sampleFood(
                id = "food_002",
                name = "Pizza xúc xích Pepperoni",
                priceVnd = 99_000L,
                isAvailable = true,
            )
        val repository =
            FakeComposeFoodRepository().apply {
                categories.value = DataStreamState.Success(listOf(sampleCategory()))
                foods.value = DataStreamState.Success(listOf(food001, food002))
                emitStoreSettings(DataStreamState.Success(sampleStoreSettings()))
                menuSync.value = MenuSyncState.Unverified(UnverifiedReason.DISCONNECTED)
            }
        val viewModel =
            FoodDetailViewModel(
                foodRepository = repository,
                cartRepository = testCartRepo,
                observeActiveGuestCartUseCase = testCartObserver,
                savedStateHandle = SavedStateHandle(mapOf(Screen.Detail.ARG_FOOD_ID to "food_001")),
            )

        // Pre-populate Room cart with food_002 (existing Room cart must NEVER be mutated)
        val guest = runBlocking {
            val g =
                (testCartRepo.getOrCreateActiveGuestOwner() as CartOperationResult.Success).value
            assertTrue(testCartRepo.addItem(g, food002, 1) is CartOperationResult.Success)
            g
        }
        val initialCart = runBlocking { testCartRepo.getCartSnapshot(guest) }

        composeTestRule.setContent {
            FoodAppTheme {
                FoodDetailRoute(
                    onBackClick = {},
                    onOpenDetail = {},
                    onOpenCart = {},
                    viewModel = viewModel,
                )
            }
        }
        composeTestRule.waitForIdle()

        val disconnectedBanner = context.getString(R.string.menu_sync_disconnected)
        val syncingBanner = context.getString(R.string.menu_sync_syncing)
        val blockedBtn = context.getString(R.string.action_cannot_add_unverified)
        val syncingBtn = context.getString(R.string.action_syncing_menu)
        val addBtn = context.getString(R.string.action_add_to_cart)
        val retryBtn = context.getString(R.string.action_retry)

        // 1. Disconnected: old food remains visible, banner + Retry shown, add blocked
        composeTestRule.onNodeWithText("Pizza phô mai Margherita").assertIsDisplayed()
        composeTestRule.onNodeWithText(disconnectedBanner).assertIsDisplayed()
        composeTestRule.onNodeWithText(blockedBtn).assertIsDisplayed()
        composeTestRule.onNodeWithText(addBtn).assertDoesNotExist()
        composeTestRule.runOnIdle { viewModel.requestAddToCart() }
        composeTestRule.waitForIdle()
        assertEquals(initialCart, runBlocking { testCartRepo.getCartSnapshot(guest) })

        // 2. Syncing: syncing banner shown, add blocked
        composeTestRule.runOnIdle { repository.menuSync.value = MenuSyncState.Syncing }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText(syncingBanner).assertIsDisplayed()
        composeTestRule.onNodeWithText(syncingBtn).assertIsDisplayed()
        assertEquals(initialCart, runBlocking { testCartRepo.getCartSnapshot(guest) })

        // 3. Verified again, but live verify discovers out-of-stock -> UI updates, Room untouched
        composeTestRule.runOnIdle {
            repository.menuSync.value = MenuSyncState.Verified(2L)
            repository.onVerifyFood = {
                val oos = food001.copy(isAvailable = false)
                repository.foods.value = DataStreamState.Success(listOf(oos, food002))
                FoodVerificationResult.OutOfStock(oos)
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText(addBtn).assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
        assertEquals(initialCart, runBlocking { testCartRepo.getCartSnapshot(guest) })
        composeTestRule
            .onNodeWithText(context.getString(R.string.action_out_of_stock))
            .assertIsDisplayed()

        // 4. Restored valid -> single tap adds food_001 to Room while preserving food_002
        composeTestRule.runOnIdle {
            repository.onVerifyFood = null
            repository.foods.value = DataStreamState.Success(listOf(food001, food002))
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("+").performClick() // qty = 2
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText(addBtn).performClick()
        composeTestRule.waitUntil(5_000L) {
            runBlocking { testCartRepo.getCartSnapshot(guest).size == 2 }
        }

        val finalCart = runBlocking { testCartRepo.getCartSnapshot(guest) }
        assertEquals(2, finalCart.size)
        val food002Line = finalCart.first { it.foodId == "food_002" }
        val food001Line = finalCart.first { it.foodId == "food_001" }
        assertEquals(1, food002Line.quantity)
        assertEquals(89_000L, food001Line.unitPriceVnd)
        assertEquals(2, food001Line.quantity)

        // 5. Retry button on disconnected banner triggers retryMenuSync()
        composeTestRule.runOnIdle {
            repository.menuSync.value = MenuSyncState.Unverified(UnverifiedReason.DISCONNECTED)
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText(retryBtn).performClick()
        composeTestRule.waitForIdle()
        assertEquals(1, repository.menuSyncRetries.get())
    }

    @Test
    fun p201_foodDetailRoute_storeSettingsSchemaErrorStillAllowsAddToCartWhenMenuVerified() {
        val context = composeTestRule.activity
        val food001 = sampleFood(id = "food_001", priceVnd = 89_000L, isAvailable = true)
        val repository =
            FakeComposeFoodRepository().apply {
                categories.value = DataStreamState.Success(listOf(sampleCategory()))
                foods.value = DataStreamState.Success(listOf(food001))
                emitStoreSettings(
                    DataStreamState.Success(sampleStoreSettings(isAcceptingOrders = false))
                )
                emitStoreSettings(
                    DataStreamState.Error(IllegalStateException("shippingFeeVnd=oops"))
                )
                menuSync.value = MenuSyncState.Verified(1L)
            }
        val viewModel =
            FoodDetailViewModel(
                foodRepository = repository,
                cartRepository = testCartRepo,
                observeActiveGuestCartUseCase = testCartObserver,
                savedStateHandle = SavedStateHandle(mapOf(Screen.Detail.ARG_FOOD_ID to "food_001")),
            )

        composeTestRule.setContent {
            FoodAppTheme {
                FoodDetailRoute(
                    onBackClick = {},
                    onOpenDetail = {},
                    onOpenCart = {},
                    viewModel = viewModel,
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule
            .onNodeWithText(context.getString(R.string.store_settings_stale_paused_notice))
            .assertIsDisplayed()
        composeTestRule
            .onNodeWithText(context.getString(R.string.error_load_store_settings))
            .assertIsDisplayed()
        composeTestRule.onNodeWithText("+").performClick() // qty = 2
        composeTestRule.waitForIdle()

        // Retry StoreSettings preserves quantity and stale paused warning
        composeTestRule.onNodeWithText(context.getString(R.string.action_retry)).performClick()
        composeTestRule.waitForIdle()
        assertEquals(1, repository.storeSettingsRetries.get())
        assertEquals(0, repository.menuSyncRetries.get())
        assertEquals(2, viewModel.quantity.value)

        // Add to cart writes to Room while menu is Verified even though StoreSettings errored
        composeTestRule
            .onNodeWithText(context.getString(R.string.action_add_to_cart))
            .assertIsDisplayed()
            .performClick()
        composeTestRule.waitUntil(5_000L) {
            runBlocking {
                val g = testCartRepo.getActiveGuestOwner()
                g != null && testCartRepo.getCartSnapshot(g).isNotEmpty()
            }
        }

        val cartItems = runBlocking {
            val g = testCartRepo.getActiveGuestOwner()!!
            testCartRepo.getCartSnapshot(g)
        }
        assertEquals(1, cartItems.size)
        assertEquals("food_001", cartItems[0].foodId)
        assertEquals(89_000L, cartItems[0].unitPriceVnd)
        assertEquals(2, cartItems[0].quantity)
    }

    @Test
    fun p301_detailItemListAndHomeRoutes_dualCategoryAndFoodsError_singleRetryTapRecoversPreservingQuantity2Total178kAndCart() {
        val context = composeTestRule.activity

        val pizzaCat = sampleCategory("cat_001", "Pizza")
        val food001 = sampleFood(id = "food_001", priceVnd = 89_000L, isAvailable = true)
        val food002 =
            sampleFood(
                id = "food_002",
                name = "Pizza xúc xích Pepperoni",
                priceVnd = 119_000L,
                isAvailable = true,
            )

        val repository =
            FakeComposeFoodRepository().apply {
                categories.value = DataStreamState.Success(listOf(pizzaCat))
                foods.value = DataStreamState.Success(listOf(food001, food002))
                emitStoreSettings(DataStreamState.Success(sampleStoreSettings()))
                menuSync.value = MenuSyncState.Verified(1L)
            }

        val detailVm =
            FoodDetailViewModel(
                foodRepository = repository,
                cartRepository = testCartRepo,
                observeActiveGuestCartUseCase = testCartObserver,
                savedStateHandle = SavedStateHandle(mapOf(Screen.Detail.ARG_FOOD_ID to "food_001")),
            )
        val itemListVm =
            ItemListViewModel(
                foodRepository = repository,
                savedStateHandle = SavedStateHandle(mapOf(Screen.Items.ARG_ID to "cat_001")),
            )
        val homeVm = HomeViewModel(repository, testCartObserver)

        val guest = runBlocking {
            val g =
                (testCartRepo.getOrCreateActiveGuestOwner() as CartOperationResult.Success).value
            assertTrue(testCartRepo.addItem(g, food002, 1) is CartOperationResult.Success)
            g
        }
        val initialCart = runBlocking { testCartRepo.getCartSnapshot(guest) }
        var currentScreen by mutableStateOf("detail")

        composeTestRule.setContent {
            FoodAppTheme {
                when (currentScreen) {
                    "detail" ->
                        FoodDetailRoute(
                            onBackClick = {},
                            onOpenDetail = {},
                            onOpenCart = {},
                            viewModel = detailVm,
                        )
                    "itemlist" ->
                        ItemListRoute(
                            fallbackTitle = "Pizza",
                            onBackClick = {},
                            onOpenDetail = {},
                            viewModel = itemListVm,
                        )
                    else ->
                        HomeRoute(onOpenItems = { _, _ -> }, onOpenDetail = {}, viewModel = homeVm)
                }
            }
        }
        composeTestRule.waitForIdle()

        val retryLabel = context.getString(R.string.action_retry)

        // 1. FoodDetailRoute: set qty = 2 (total 178.000 ₫), corrupt BOTH Category & Foods
        composeTestRule.onNodeWithText("+").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("178.000 \u20AB").assertIsDisplayed()

        composeTestRule.runOnIdle {
            repository.categories.value =
                DataStreamState.Error(IllegalStateException("Category=false"))
            repository.foods.value =
                DataStreamState.Error(IllegalStateException("Foods=invalid schema"))
            repository.menuSync.value =
                MenuSyncState.Unverified(UnverifiedReason.VERIFICATION_FAILED)
        }
        composeTestRule.waitForIdle()
        composeTestRule
            .onNodeWithText(context.getString(R.string.error_load_food_detail))
            .assertIsDisplayed()

        // Single Retry tap WHILE data is still invalid -> calls retryMenuSync() ONCE
        composeTestRule.onNodeWithText(retryLabel).performClick()
        composeTestRule.waitForIdle()
        assertEquals(1, repository.menuSyncRetries.get())
        assertEquals(0, repository.categoriesRetries.get())
        assertEquals(0, repository.foodsRetries.get())
        assertEquals(initialCart, runBlocking { testCartRepo.getCartSnapshot(guest) })

        // Server restores Category then Foods without a second tap
        composeTestRule.runOnIdle {
            repository.categories.value = DataStreamState.Success(listOf(pizzaCat))
        }
        composeTestRule.waitForIdle()
        composeTestRule
            .onNodeWithText(context.getString(R.string.error_load_food_detail))
            .assertIsDisplayed()

        composeTestRule.runOnIdle {
            repository.foods.value = DataStreamState.Success(listOf(food001, food002))
            repository.menuSync.value = MenuSyncState.Verified(2L)
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Pizza phô mai Margherita").assertIsDisplayed()
        composeTestRule.onNodeWithText("178.000 \u20AB").assertIsDisplayed()
        assertEquals(2, detailVm.quantity.value)
        assertEquals(initialCart, runBlocking { testCartRepo.getCartSnapshot(guest) })

        // 2. ItemListRoute: corrupt BOTH -> single Retry tap calls retryMenuSync() ONCE
        composeTestRule.runOnIdle {
            currentScreen = "itemlist"
            repository.categories.value =
                DataStreamState.Error(IllegalStateException("Category=false"))
            repository.foods.value =
                DataStreamState.Error(IllegalStateException("Foods=invalid schema"))
            repository.menuSync.value =
                MenuSyncState.Unverified(UnverifiedReason.VERIFICATION_FAILED)
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText(retryLabel).performClick()
        composeTestRule.waitForIdle()
        assertEquals(2, repository.menuSyncRetries.get())
        assertEquals(0, repository.categoriesRetries.get())
        assertEquals(0, repository.foodsRetries.get())

        composeTestRule.runOnIdle {
            repository.foods.value = DataStreamState.Success(listOf(food001, food002))
            repository.categories.value = DataStreamState.Success(listOf(pizzaCat))
            repository.menuSync.value = MenuSyncState.Verified(3L)
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Pizza phô mai Margherita").assertIsDisplayed()

        // 3. HomeRoute: corrupt BOTH -> single Retry tap on FeaturedFoods calls retryMenuSync()
        composeTestRule.runOnIdle {
            currentScreen = "home"
            repository.categories.value =
                DataStreamState.Error(IllegalStateException("Category=false"))
            repository.foods.value =
                DataStreamState.Error(IllegalStateException("Foods=invalid schema"))
            repository.menuSync.value =
                MenuSyncState.Unverified(UnverifiedReason.VERIFICATION_FAILED)
        }
        composeTestRule.waitForIdle()
        composeTestRule.onAllNodesWithText(retryLabel)[1].performClick()
        composeTestRule.waitForIdle()
        assertEquals(3, repository.menuSyncRetries.get())

        composeTestRule.runOnIdle {
            repository.categories.value = DataStreamState.Success(listOf(pizzaCat))
            repository.foods.value = DataStreamState.Success(listOf(food001, food002))
            repository.menuSync.value = MenuSyncState.Verified(4L)
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Pizza").assertIsDisplayed()
        composeTestRule.onNodeWithText("Pizza phô mai Margherita").assertIsDisplayed()
    }
}
