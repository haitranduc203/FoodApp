package com.example.foodapp.feature.fooddetail

import androidx.lifecycle.SavedStateHandle
import com.example.foodapp.R
import com.example.foodapp.core.navigation.Screen
import com.example.foodapp.core.ui.StoreSettingsUiState
import com.example.foodapp.core.ui.UiState
import com.example.foodapp.data.mapper.SchemaMappingException
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.FoodVerificationResult
import com.example.foodapp.domain.model.MenuSyncState
import com.example.foodapp.domain.model.UnverifiedReason
import com.example.foodapp.testutil.FakeFoodRepository
import com.example.foodapp.testutil.MainDispatcherRule
import com.example.foodapp.testutil.TestMenuFixtures
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FoodDetailViewModelTest {

    @get:Rule val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun savedStateHandleFoodId_loadsFoodAndStoreSettings_andExcludesCurrentAndHiddenFromRecommendations() =
        runTest {
            val categories = listOf(TestMenuFixtures.category(id = "cat_001", name = "Pizza"))
            val margherita =
                TestMenuFixtures.food(
                    id = "food_001",
                    categoryId = "cat_001",
                    isActive = true,
                    isAvailable = true,
                )
            val pepperoni =
                TestMenuFixtures.food(
                    id = "food_002",
                    categoryId = "cat_001",
                    isActive = true,
                    isAvailable = true,
                )
            val outOfStock =
                TestMenuFixtures.food(
                    id = "food_014",
                    categoryId = "cat_001",
                    isActive = true,
                    isAvailable = false,
                )
            val hidden =
                TestMenuFixtures.food(
                    id = "food_027",
                    categoryId = "cat_001",
                    isActive = false,
                    isAvailable = false,
                )
            val settings = TestMenuFixtures.storeSettings()

            val repository =
                FakeFoodRepository().apply {
                    emitCategories(DataStreamState.Success(categories))
                    emitFoods(
                        DataStreamState.Success(listOf(margherita, pepperoni, outOfStock, hidden))
                    )
                    emitStoreSettings(DataStreamState.Success(settings))
                }
            val viewModel =
                FoodDetailViewModel(
                    foodRepository = repository,
                    savedStateHandle =
                        SavedStateHandle(mapOf(Screen.Detail.ARG_FOOD_ID to "food_001")),
                )

            val job1 =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    viewModel.foodDetailState.collect {}
                }
            val job2 =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    viewModel.recommendedFoodsState.collect {}
                }
            val job3 =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    viewModel.storeSettingsState.collect {}
                }
            advanceUntilIdle()

            assertEquals(FoodDetailUiState.Success(margherita), viewModel.foodDetailState.value)
            assertEquals(StoreSettingsUiState.Success(settings), viewModel.storeSettingsState.value)
            assertEquals(UiState.Success(listOf(pepperoni)), viewModel.recommendedFoodsState.value)
            assertTrue(viewModel.canAddCurrentFoodToCart())

            job1.cancel()
            job2.cancel()
            job3.cancel()
        }

    @Test
    fun directOpenOfHiddenFoodAndLiveHideOrOutOfStockUpdate_updatesUiStateAndBlocksOrder() =
        runTest {
            val categories = listOf(TestMenuFixtures.category(id = "cat_001", name = "Pizza"))
            val margherita =
                TestMenuFixtures.food(
                    id = "food_001",
                    categoryId = "cat_001",
                    isActive = true,
                    isAvailable = true,
                )
            val hiddenFood =
                TestMenuFixtures.food(
                    id = "food_027",
                    categoryId = "cat_001",
                    isActive = false,
                    isAvailable = false,
                )

            val repository =
                FakeFoodRepository().apply {
                    emitCategories(DataStreamState.Success(categories))
                    emitFoods(DataStreamState.Success(listOf(margherita, hiddenFood)))
                    emitStoreSettings(DataStreamState.Success(TestMenuFixtures.storeSettings()))
                }

            val hiddenVm =
                FoodDetailViewModel(
                    foodRepository = repository,
                    savedStateHandle =
                        SavedStateHandle(mapOf(Screen.Detail.ARG_FOOD_ID to "food_027")),
                )
            val hiddenJob =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    hiddenVm.foodDetailState.collect {}
                }
            advanceUntilIdle()
            assertEquals(FoodDetailUiState.Unavailable, hiddenVm.foodDetailState.value)
            assertFalse(hiddenVm.canAddCurrentFoodToCart())
            hiddenJob.cancel()

            val vm =
                FoodDetailViewModel(
                    foodRepository = repository,
                    savedStateHandle =
                        SavedStateHandle(mapOf(Screen.Detail.ARG_FOOD_ID to "food_001")),
                )
            val job =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.foodDetailState.collect {}
                }
            advanceUntilIdle()
            assertTrue(vm.canAddCurrentFoodToCart())

            repository.emitFoods(
                DataStreamState.Success(listOf(margherita.copy(isAvailable = false)))
            )
            advanceUntilIdle()
            val outOfStockState = vm.foodDetailState.value as FoodDetailUiState.Success
            assertFalse(outOfStockState.food.isAvailable)
            assertFalse(vm.canAddCurrentFoodToCart())
            assertNull(vm.currentOrderableFood())
            vm.incrementQuantity()
            assertEquals(1, vm.quantity.value)

            repository.emitFoods(DataStreamState.Success(listOf(margherita.copy(isActive = false))))
            advanceUntilIdle()
            assertEquals(FoodDetailUiState.Unavailable, vm.foodDetailState.value)
            assertFalse(vm.canAddCurrentFoodToCart())

            job.cancel()
        }

    @Test
    fun p201_foodBecomingInvalidRemovesItFromVisibleStateBlocksAddAndRecoversLive() = runTest {
        val categories = listOf(TestMenuFixtures.category(id = "cat_001", name = "Pizza"))
        val margherita =
            TestMenuFixtures.food(id = "food_001", categoryId = "cat_001", priceVnd = 89_000L)
        val pepperoni =
            TestMenuFixtures.food(id = "food_002", categoryId = "cat_001", priceVnd = 99_000L)
        val repository =
            FakeFoodRepository().apply {
                emitCategories(DataStreamState.Success(categories))
                emitFoods(DataStreamState.Success(listOf(margherita, pepperoni)))
            }
        val vm =
            FoodDetailViewModel(
                foodRepository = repository,
                savedStateHandle = SavedStateHandle(mapOf(Screen.Detail.ARG_FOOD_ID to "food_001")),
            )
        val job =
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                vm.foodDetailState.collect {}
            }
        advanceUntilIdle()

        assertEquals(89_000L, vm.currentOrderableFood()?.priceVnd)

        // Repository skips food_001 because priceVnd changed to 81234.75 -> Unavailable, blocks add
        repository.emitFoods(DataStreamState.Success(listOf(pepperoni)))
        advanceUntilIdle()
        assertEquals(FoodDetailUiState.Unavailable, vm.foodDetailState.value)
        assertNull(vm.currentOrderableFood())
        assertFalse(vm.canAddCurrentFoodToCart())

        // Restoring priceVnd = 89000 recovers automatically
        repository.emitFoods(DataStreamState.Success(listOf(margherita, pepperoni)))
        advanceUntilIdle()
        assertEquals(FoodDetailUiState.Success(margherita), vm.foodDetailState.value)
        assertEquals(89_000L, vm.currentOrderableFood()?.priceVnd)
        assertTrue(vm.canAddCurrentFoodToCart())

        job.cancel()
    }

    @Test
    fun p302_storeSettingsError_preservesFoodQuantityAndStalePausedAndRetriesOnlyStoreSettings() =
        runTest {
            val categories = listOf(TestMenuFixtures.category(id = "cat_001", name = "Pizza"))
            val margherita = TestMenuFixtures.food(id = "food_001", categoryId = "cat_001")
            val pausedSettings = TestMenuFixtures.storeSettings(isAcceptingOrders = false)
            val openSettings = TestMenuFixtures.storeSettings(isAcceptingOrders = true)

            val repository =
                FakeFoodRepository().apply {
                    emitCategories(DataStreamState.Success(categories))
                    emitFoods(DataStreamState.Success(listOf(margherita)))
                    emitStoreSettings(DataStreamState.Success(pausedSettings))
                    onRetryStoreSettings = {
                        emitStoreSettings(DataStreamState.Loading)
                        emitStoreSettings(DataStreamState.Success(pausedSettings))
                    }
                }
            val vm =
                FoodDetailViewModel(
                    foodRepository = repository,
                    savedStateHandle =
                        SavedStateHandle(mapOf(Screen.Detail.ARG_FOOD_ID to "food_001")),
                )
            val j1 =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.foodDetailState.collect {}
                }
            val j2 =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.storeSettingsState.collect {}
                }
            advanceUntilIdle()

            vm.incrementQuantity()
            vm.incrementQuantity()
            assertEquals(3, vm.quantity.value)
            assertEquals(StoreSettingsUiState.Success(pausedSettings), vm.storeSettingsState.value)

            // StoreSettings becomes invalid -> food & quantity stay intact, cart preparation
            // allowed, Error keeps stale paused
            repository.emitStoreSettings(
                DataStreamState.Error(SchemaMappingException("shippingFeeVnd=oops"))
            )
            advanceUntilIdle()

            assertEquals(FoodDetailUiState.Success(margherita), vm.foodDetailState.value)
            assertEquals(3, vm.quantity.value)
            assertTrue(vm.canAddCurrentFoodToCart())
            assertEquals(
                StoreSettingsUiState.Error(
                    messageResId = R.string.error_load_store_settings,
                    lastKnownAcceptingOrders = false,
                ),
                vm.storeSettingsState.value,
            )

            // Standalone retry calls ONLY retryStoreSettings(), never reloads Foods/Category or
            // resets quantity/foodId
            vm.retryStoreSettings()
            advanceUntilIdle()
            assertEquals(1, repository.storeSettingsRetryCount)
            assertEquals(0, repository.foodsRetryCount)
            assertEquals(0, repository.categoriesRetryCount)
            assertEquals("food_001", vm.foodId.value)
            assertEquals(3, vm.quantity.value)
            assertEquals(StoreSettingsUiState.Success(pausedSettings), vm.storeSettingsState.value)

            // Reopen to true
            repository.emitStoreSettings(DataStreamState.Success(openSettings))
            advanceUntilIdle()
            assertEquals(StoreSettingsUiState.Success(openSettings), vm.storeSettingsState.value)

            // Opening a fresh Detail ViewModel AFTER error following paused status still retains
            // lastKnownAcceptingOrders=false
            repository.emitStoreSettings(DataStreamState.Success(pausedSettings))
            repository.emitStoreSettings(
                DataStreamState.Error(SchemaMappingException("shippingFeeVnd=oops"))
            )
            val freshVm =
                FoodDetailViewModel(
                    foodRepository = repository,
                    savedStateHandle =
                        SavedStateHandle(mapOf(Screen.Detail.ARG_FOOD_ID to "food_001")),
                )
            val j3 =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    freshVm.storeSettingsState.collect {}
                }
            advanceUntilIdle()
            assertEquals(
                StoreSettingsUiState.Error(
                    messageResId = R.string.error_load_store_settings,
                    lastKnownAcceptingOrders = false,
                ),
                freshVm.storeSettingsState.value,
            )

            j1.cancel()
            j2.cancel()
            j3.cancel()
        }

    @Test
    fun quantity_restoresFromSavedStateHandleClampsAtOneAndResetsOnFoodSwitch() = runTest {
        val savedState =
            SavedStateHandle(
                mapOf(
                    Screen.Detail.ARG_FOOD_ID to "food_001",
                    FoodDetailViewModel.KEY_QUANTITY to 3,
                )
            )
        val viewModel = FoodDetailViewModel(FakeFoodRepository(), savedState)

        assertEquals(3, viewModel.quantity.value)

        viewModel.selectFoodId("food_001")
        assertEquals(3, viewModel.quantity.value)

        viewModel.selectFoodId("food_002")
        assertEquals("food_002", viewModel.foodId.value)
        assertEquals(1, viewModel.quantity.value)
        assertEquals("food_002", savedState.get<String>(Screen.Detail.ARG_FOOD_ID))
        assertEquals(1, savedState.get<Int>(FoodDetailViewModel.KEY_QUANTITY))

        viewModel.decrementQuantity()
        assertEquals(1, viewModel.quantity.value)
        viewModel.incrementQuantity()
        viewModel.incrementQuantity()
        assertEquals(3, viewModel.quantity.value)
        assertEquals(3, savedState.get<Int>(FoodDetailViewModel.KEY_QUANTITY))
    }

    @Test
    fun errorState_recoversOnRetryAndHidesTechnicalMessage() = runTest {
        val categories = listOf(TestMenuFixtures.category(id = "cat_001", name = "Pizza"))
        val margherita = TestMenuFixtures.food(id = "food_001", categoryId = "cat_001")
        val pepperoni = TestMenuFixtures.food(id = "food_002", categoryId = "cat_001")
        val repository =
            FakeFoodRepository().apply {
                emitCategories(DataStreamState.Success(categories))
                emitFoods(
                    DataStreamState.Error(IllegalStateException("Permission denied at /Foods"))
                )
                onRetryFoods = { emitFoods(DataStreamState.Success(listOf(margherita, pepperoni))) }
            }
        val viewModel =
            FoodDetailViewModel(
                foodRepository = repository,
                savedStateHandle = SavedStateHandle(mapOf(Screen.Detail.ARG_FOOD_ID to "food_001")),
            )

        val job1 =
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                viewModel.foodDetailState.collect {}
            }
        val job2 =
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                viewModel.recommendedFoodsState.collect {}
            }
        advanceUntilIdle()

        assertEquals(
            FoodDetailUiState.Error(R.string.error_load_food_detail),
            viewModel.foodDetailState.value,
        )
        assertEquals(
            UiState.Error(R.string.error_load_recommended_foods),
            viewModel.recommendedFoodsState.value,
        )

        viewModel.retryFoodDetail()
        advanceUntilIdle()

        assertEquals(1, repository.foodsRetryCount)
        assertEquals(0, repository.storeSettingsRetryCount)
        assertTrue(viewModel.foodDetailState.value is FoodDetailUiState.Success)
        assertEquals(UiState.Success(listOf(pepperoni)), viewModel.recommendedFoodsState.value)

        job1.cancel()
        job2.cancel()
    }

    @Test
    fun p301_sameFoodDetailViewModel_resubscribeAfter5sTimeout_preservesPausedWarningQuantityAndFood() =
        runTest {
            val categories = listOf(TestMenuFixtures.category(id = "cat_001", name = "Pizza"))
            val margherita = TestMenuFixtures.food(id = "food_001", categoryId = "cat_001")
            val openSettings = TestMenuFixtures.storeSettings(isAcceptingOrders = true)
            val pausedSettings = TestMenuFixtures.storeSettings(isAcceptingOrders = false)
            val repository =
                FakeFoodRepository().apply {
                    emitCategories(DataStreamState.Success(categories))
                    emitFoods(DataStreamState.Success(listOf(margherita)))
                    emitStoreSettings(DataStreamState.Success(openSettings))
                }
            val vm =
                FoodDetailViewModel(
                    foodRepository = repository,
                    savedStateHandle =
                        SavedStateHandle(mapOf(Screen.Detail.ARG_FOOD_ID to "food_001")),
                )

            val jFood1 =
                launch(UnconfinedTestDispatcher(testScheduler)) { vm.foodDetailState.collect {} }
            val jSettings1 =
                launch(UnconfinedTestDispatcher(testScheduler)) { vm.storeSettingsState.collect {} }
            runCurrent()
            vm.incrementQuantity()
            assertEquals(2, vm.quantity.value)
            assertEquals(StoreSettingsUiState.Success(openSettings), vm.storeSettingsState.value)

            // Stop collectors >5000ms (background with same PID); store pauses -> errors while
            // stopped
            jFood1.cancel()
            jSettings1.cancel()
            advanceTimeBy(5_001L)
            runCurrent()
            repository.emitStoreSettings(DataStreamState.Success(pausedSettings))
            repository.emitStoreSettings(
                DataStreamState.Error(SchemaMappingException("shippingFeeVnd=oops"))
            )

            // Resubscribe SAME FoodDetailViewModel -> preserves paused warning, food, quantity=2,
            // cart allowed
            val jFood2 =
                launch(UnconfinedTestDispatcher(testScheduler)) { vm.foodDetailState.collect {} }
            val jSettings2 =
                launch(UnconfinedTestDispatcher(testScheduler)) { vm.storeSettingsState.collect {} }
            runCurrent()
            assertEquals(FoodDetailUiState.Success(margherita), vm.foodDetailState.value)
            assertEquals(2, vm.quantity.value)
            assertTrue(vm.canAddCurrentFoodToCart())
            assertEquals(
                StoreSettingsUiState.Error(
                    messageResId = R.string.error_load_store_settings,
                    lastKnownAcceptingOrders = false,
                ),
                vm.storeSettingsState.value,
            )

            // Stop >5000ms while error ALREADY existed, then resubscribe again
            jFood2.cancel()
            jSettings2.cancel()
            advanceTimeBy(5_001L)
            runCurrent()

            val jFood3 =
                launch(UnconfinedTestDispatcher(testScheduler)) { vm.foodDetailState.collect {} }
            val jSettings3 =
                launch(UnconfinedTestDispatcher(testScheduler)) { vm.storeSettingsState.collect {} }
            runCurrent()
            assertEquals(
                StoreSettingsUiState.Error(
                    messageResId = R.string.error_load_store_settings,
                    lastKnownAcceptingOrders = false,
                ),
                vm.storeSettingsState.value,
            )
            assertEquals(2, vm.quantity.value)

            vm.retryStoreSettings()
            runCurrent()
            assertEquals(1, repository.storeSettingsRetryCount)
            assertEquals(0, repository.foodsRetryCount)
            assertEquals(0, repository.categoriesRetryCount)
            assertEquals(2, vm.quantity.value)

            jFood3.cancel()
            jSettings3.cancel()
        }

    @Test
    fun p301_sameFoodDetailViewModel_resubscribeAfter5sTimeout_clearsStalePausedWhenReopenedOrEmptied() =
        runTest {
            val pausedSettings = TestMenuFixtures.storeSettings(isAcceptingOrders = false)
            val openSettings = TestMenuFixtures.storeSettings(isAcceptingOrders = true)
            val repository =
                FakeFoodRepository().apply {
                    emitCategories(DataStreamState.Success(listOf(TestMenuFixtures.category())))
                    emitFoods(DataStreamState.Success(listOf(TestMenuFixtures.food())))
                    emitStoreSettings(DataStreamState.Success(pausedSettings))
                }
            val vm =
                FoodDetailViewModel(
                    foodRepository = repository,
                    savedStateHandle =
                        SavedStateHandle(mapOf(Screen.Detail.ARG_FOOD_ID to "food_001")),
                )

            val j1 =
                launch(UnconfinedTestDispatcher(testScheduler)) { vm.storeSettingsState.collect {} }
            runCurrent()
            repository.emitStoreSettings(
                DataStreamState.Error(SchemaMappingException("shippingFeeVnd=oops"))
            )
            runCurrent()
            assertEquals(
                StoreSettingsUiState.Error(
                    messageResId = R.string.error_load_store_settings,
                    lastKnownAcceptingOrders = false,
                ),
                vm.storeSettingsState.value,
            )

            // Stop >5000ms -> store reopens (true) then errors -> must NOT display stale paused
            // warning
            j1.cancel()
            advanceTimeBy(5_001L)
            runCurrent()
            repository.emitStoreSettings(DataStreamState.Success(openSettings))
            repository.emitStoreSettings(
                DataStreamState.Error(SchemaMappingException("shippingFeeVnd=bad"))
            )

            val j2 =
                launch(UnconfinedTestDispatcher(testScheduler)) { vm.storeSettingsState.collect {} }
            runCurrent()
            assertEquals(
                StoreSettingsUiState.Error(
                    messageResId = R.string.error_load_store_settings,
                    lastKnownAcceptingOrders = true,
                ),
                vm.storeSettingsState.value,
            )

            // Stop >5000ms -> StoreSettings becomes Empty (null) then errors ->
            // lastKnownAcceptingOrders=null
            j2.cancel()
            advanceTimeBy(5_001L)
            runCurrent()
            repository.emitStoreSettings(DataStreamState.Success(null))
            repository.emitStoreSettings(
                DataStreamState.Error(SchemaMappingException("shippingFeeVnd=bad"))
            )

            val j3 =
                launch(UnconfinedTestDispatcher(testScheduler)) { vm.storeSettingsState.collect {} }
            runCurrent()
            assertEquals(
                StoreSettingsUiState.Error(
                    messageResId = R.string.error_load_store_settings,
                    lastKnownAcceptingOrders = null,
                ),
                vm.storeSettingsState.value,
            )

            j3.cancel()
        }

    @Test
    fun p201_addToCartBlockedWhileUnverifiedOrSyncing_andNeverAutoReplayedAfterRecovery() =
        runTest {
            val repository = FakeFoodRepository()
            val cat = TestMenuFixtures.category()
            val food =
                TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L, isAvailable = true)
            repository.emitCategories(DataStreamState.Success(listOf(cat)))
            repository.emitFoods(DataStreamState.Success(listOf(food)))
            repository.emitStoreSettings(DataStreamState.Success(TestMenuFixtures.storeSettings()))
            repository.emitMenuSyncState(MenuSyncState.Unverified(UnverifiedReason.DISCONNECTED))

            val vm =
                FoodDetailViewModel(
                    foodRepository = repository,
                    savedStateHandle =
                        SavedStateHandle(mapOf(Screen.Detail.ARG_FOOD_ID to "food_001")),
                )
            val detailJob =
                launch(UnconfinedTestDispatcher(testScheduler)) { vm.foodDetailState.collect {} }
            val syncJob =
                launch(UnconfinedTestDispatcher(testScheduler)) { vm.menuSyncState.collect {} }
            runCurrent()

            // Menu stays viewable, yet ordering is strictly blocked in both canAdd and requestAdd
            assertTrue(vm.foodDetailState.value is FoodDetailUiState.Success)
            assertFalse(vm.canAddCurrentFoodToCart())
            assertNull(vm.currentOrderableFood())

            var persistCalls = 0
            vm.requestAddToCart(
                persistToCart = { _, _ ->
                    persistCalls++
                    true
                }
            )
            runCurrent()
            assertEquals(0, persistCalls)
            assertEquals(0, repository.verifyFoodCallCount)
            assertEquals(R.string.detail_cart_blocked_unverified, vm.addToCartNoticeResId.value)

            // Also blocked during Syncing
            repository.emitMenuSyncState(MenuSyncState.Syncing)
            runCurrent()
            assertFalse(vm.canAddCurrentFoodToCart())
            vm.requestAddToCart(
                persistToCart = { _, _ ->
                    persistCalls++
                    true
                }
            )
            runCurrent()
            assertEquals(0, persistCalls)

            // When connection recovers to Verified, previously blocked taps MUST NOT auto-replay
            repository.emitMenuSyncState(MenuSyncState.Verified(2L))
            runCurrent()
            assertEquals(0, persistCalls)
            assertTrue(vm.canAddCurrentFoodToCart())

            // Explicit tap after recovery adds exactly once
            vm.requestAddToCart(
                persistToCart = { _, _ ->
                    persistCalls++
                    true
                }
            )
            runCurrent()
            assertEquals(1, persistCalls)
            assertEquals(1, repository.verifyFoodCallCount)

            detailJob.cancel()
            syncJob.cancel()
        }

    @Test
    fun p201_addToCart_blocksOutOfStockAndPriceChange_andDeduplicatesRapidTaps() = runTest {
        val repository = FakeFoodRepository()
        val cat = TestMenuFixtures.category()
        val food = TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L, isAvailable = true)
        repository.emitCategories(DataStreamState.Success(listOf(cat)))
        repository.emitFoods(DataStreamState.Success(listOf(food)))
        repository.emitStoreSettings(DataStreamState.Success(TestMenuFixtures.storeSettings()))
        repository.emitMenuSyncState(MenuSyncState.Verified(1L))

        val vm =
            FoodDetailViewModel(
                foodRepository = repository,
                savedStateHandle = SavedStateHandle(mapOf(Screen.Detail.ARG_FOOD_ID to "food_001")),
            )
        val detailJob =
            launch(UnconfinedTestDispatcher(testScheduler)) { vm.foodDetailState.collect {} }
        val syncJob =
            launch(UnconfinedTestDispatcher(testScheduler)) { vm.menuSyncState.collect {} }
        runCurrent()
        vm.incrementQuantity() // qty = 2

        // 1. Live verify discovers price changed 89_000 -> 95_000: updates UI & blocks first tap
        val repriced = food.copy(priceVnd = 95_000L)
        repository.onVerifyFoodForCart = {
            repository.emitFoods(DataStreamState.Success(listOf(repriced)))
            FoodVerificationResult.Orderable(repriced)
        }
        val persisted = mutableListOf<Pair<Long, Int>>()
        vm.requestAddToCart(
            persistToCart = { verifiedFood, qty ->
                persisted.add(verifiedFood.priceVnd to qty)
                true
            }
        )
        runCurrent()
        assertEquals(0, persisted.size)
        assertEquals(R.string.detail_price_changed_notice, vm.addToCartNoticeResId.value)
        assertEquals(95_000L, (vm.foodDetailState.value as FoodDetailUiState.Success).food.priceVnd)

        // 2. Rapid triple-tap while live verify is suspended -> ONLY 1 verify call & 1 cart write
        val gate = CompletableDeferred<FoodVerificationResult>()
        repository.onVerifyFoodForCart = { gate.await() }
        vm.requestAddToCart(
            persistToCart = { verifiedFood, qty ->
                persisted.add(verifiedFood.priceVnd to qty)
                true
            }
        )
        vm.requestAddToCart(
            persistToCart = { verifiedFood, qty ->
                persisted.add(verifiedFood.priceVnd to qty)
                true
            }
        )
        vm.requestAddToCart(
            persistToCart = { verifiedFood, qty ->
                persisted.add(verifiedFood.priceVnd to qty)
                true
            }
        )
        runCurrent()
        assertTrue(vm.isVerifyingAddToCart.value)
        assertEquals(2, repository.verifyFoodCallCount) // 1 from step 1 + 1 from step 2

        gate.complete(FoodVerificationResult.Orderable(repriced))
        runCurrent()
        assertFalse(vm.isVerifyingAddToCart.value)
        assertEquals(listOf(95_000L to 2), persisted)

        // 3. Live verify discovers item is now out of stock -> blocks write & keeps persisted
        // unchanged
        repository.onVerifyFoodForCart = {
            val oos = repriced.copy(isAvailable = false)
            repository.emitFoods(DataStreamState.Success(listOf(oos)))
            FoodVerificationResult.OutOfStock(oos)
        }
        vm.requestAddToCart(
            persistToCart = { verifiedFood, qty ->
                persisted.add(verifiedFood.priceVnd to qty)
                true
            }
        )
        runCurrent()
        assertEquals(listOf(95_000L to 2), persisted)
        assertEquals(R.string.toast_item_unavailable, vm.addToCartNoticeResId.value)

        detailJob.cancel()
        syncJob.cancel()
    }

    @Test
    fun p201_storeSettingsSchemaError_keepsCartPreparationEnabledAndRetryPreservesFoodAndQuantity() =
        runTest {
            val repository = FakeFoodRepository()
            val cat = TestMenuFixtures.category()
            val food = TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L)
            repository.emitCategories(DataStreamState.Success(listOf(cat)))
            repository.emitFoods(DataStreamState.Success(listOf(food)))
            repository.emitStoreSettings(
                DataStreamState.Success(TestMenuFixtures.storeSettings(isAcceptingOrders = false))
            )
            repository.emitStoreSettings(
                DataStreamState.Error(SchemaMappingException("shippingFeeVnd=oops"))
            )
            repository.emitMenuSyncState(MenuSyncState.Verified(1L))

            val vm =
                FoodDetailViewModel(
                    foodRepository = repository,
                    savedStateHandle =
                        SavedStateHandle(mapOf(Screen.Detail.ARG_FOOD_ID to "food_001")),
                )
            val detailJob =
                launch(UnconfinedTestDispatcher(testScheduler)) { vm.foodDetailState.collect {} }
            val settingsJob =
                launch(UnconfinedTestDispatcher(testScheduler)) { vm.storeSettingsState.collect {} }
            runCurrent()
            vm.incrementQuantity() // qty = 2

            // Retry StoreSettings alone must NOT wipe food, quantity, or lastKnown paused warning
            vm.retryStoreSettings()
            runCurrent()
            assertEquals(1, repository.storeSettingsRetryCount)
            assertEquals(0, repository.menuSyncRetryCount)
            assertEquals(2, vm.quantity.value)
            assertEquals(
                false,
                (vm.storeSettingsState.value as StoreSettingsUiState.Error).lastKnownAcceptingOrders,
            )

            // Preparing cart is STILL allowed when only StoreSettings has schema error & menu is
            // Verified
            var addedCount = 0
            vm.requestAddToCart(
                persistToCart = { _, _ ->
                    addedCount++
                    true
                }
            )
            runCurrent()
            assertEquals(1, addedCount)

            detailJob.cancel()
            settingsJob.cancel()
        }

    @Test
    fun p301_dualCategoryAndFoodsError_singleRetryCallsRetryMenuSyncOnce_blocksCartUntilBothRecover_andPreservesQuantity2() =
        runTest {
            val repository = FakeFoodRepository()
            val cat = TestMenuFixtures.category(id = "cat_001", name = "Pizza")
            val food =
                TestMenuFixtures.food(id = "food_001", categoryId = "cat_001", priceVnd = 89_000L)
            repository.emitCategories(DataStreamState.Success(listOf(cat)))
            repository.emitFoods(DataStreamState.Success(listOf(food)))
            repository.emitStoreSettings(DataStreamState.Success(TestMenuFixtures.storeSettings()))
            repository.emitMenuSyncState(MenuSyncState.Verified(1L))

            val vm =
                FoodDetailViewModel(
                    foodRepository = repository,
                    savedStateHandle =
                        SavedStateHandle(mapOf(Screen.Detail.ARG_FOOD_ID to "food_001")),
                )
            val detailJob =
                launch(UnconfinedTestDispatcher(testScheduler)) { vm.foodDetailState.collect {} }
            val recJob =
                launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.recommendedFoodsState.collect {}
                }
            val syncJob =
                launch(UnconfinedTestDispatcher(testScheduler)) { vm.menuSyncState.collect {} }
            runCurrent()

            vm.incrementQuantity() // qty = 2
            assertEquals(2, vm.quantity.value)

            // Both Category and Foods fail simultaneously
            repository.emitCategories(
                DataStreamState.Error(SchemaMappingException("Category=false"))
            )
            repository.emitFoods(
                DataStreamState.Error(SchemaMappingException("Foods=invalid schema"))
            )
            repository.emitMenuSyncState(
                MenuSyncState.Unverified(UnverifiedReason.VERIFICATION_FAILED)
            )
            runCurrent()

            assertEquals(
                FoodDetailUiState.Error(R.string.error_load_food_detail),
                vm.foodDetailState.value,
            )
            assertFalse(vm.canAddCurrentFoodToCart())
            var persistedCount = 0
            vm.requestAddToCart(
                persistToCart = { _, _ ->
                    persistedCount++
                    true
                }
            )
            runCurrent()
            assertEquals(0, persistedCount)

            // Single retry tap while both streams are in Error -> MUST call retryMenuSync() ONCE
            // (0 split calls to retryCategories / retryFoods!)
            vm.retryFoodDetail()
            runCurrent()
            assertEquals(1, repository.menuSyncRetryCount)
            assertEquals(0, repository.categoriesRetryCount)
            assertEquals(0, repository.foodsRetryCount)
            assertEquals(0, repository.storeSettingsRetryCount)

            // Subsequent server recovery (Category first, then Foods) without any second retry tap
            repository.emitCategories(DataStreamState.Success(listOf(cat)))
            runCurrent()
            assertEquals(
                FoodDetailUiState.Error(R.string.error_load_food_detail),
                vm.foodDetailState.value,
            )
            assertFalse(vm.canAddCurrentFoodToCart())

            repository.emitFoods(DataStreamState.Success(listOf(food)))
            repository.emitMenuSyncState(MenuSyncState.Verified(2L))
            runCurrent()

            assertEquals(FoodDetailUiState.Success(food), vm.foodDetailState.value)
            assertEquals("food_001", vm.foodId.value)
            assertEquals(2, vm.quantity.value)
            assertTrue(vm.canAddCurrentFoodToCart())
            assertEquals(0, persistedCount)

            detailJob.cancel()
            recJob.cancel()
            syncJob.cancel()
        }
}
