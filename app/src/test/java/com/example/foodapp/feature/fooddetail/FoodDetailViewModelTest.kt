package com.example.foodapp.feature.fooddetail

import androidx.lifecycle.SavedStateHandle
import com.example.foodapp.R
import com.example.foodapp.core.navigation.Screen
import com.example.foodapp.core.ui.StoreSettingsUiState
import com.example.foodapp.core.ui.UiState
import com.example.foodapp.data.mapper.SchemaMappingException
import com.example.foodapp.domain.model.CartOwner
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.FoodVerificationResult
import com.example.foodapp.domain.model.MenuSyncState
import com.example.foodapp.domain.model.UnverifiedReason
import com.example.foodapp.domain.repository.CartRepository
import com.example.foodapp.domain.usecase.CalculateCartTotalUseCase
import com.example.foodapp.domain.usecase.ObserveActiveGuestCartUseCase
import com.example.foodapp.testutil.FakeCartRepository
import com.example.foodapp.testutil.FakeFoodRepository
import com.example.foodapp.testutil.MainDispatcherRule
import com.example.foodapp.testutil.TestMenuFixtures
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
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

    private fun TestScope.createDetailViewModel(
        foodRepository: FakeFoodRepository,
        savedStateHandle: SavedStateHandle,
        cartRepository: CartRepository = FakeCartRepository(),
        observeActiveGuestCartUseCase: ObserveActiveGuestCartUseCase? = null,
    ): FoodDetailViewModel {
        val observer =
            observeActiveGuestCartUseCase
                ?: ObserveActiveGuestCartUseCase(
                    cartRepository = cartRepository,
                    calculateCartTotalUseCase = CalculateCartTotalUseCase(),
                    applicationScope = backgroundScope,
                    stopTimeoutMillis = 0L,
                )
        return FoodDetailViewModel(
            foodRepository = foodRepository,
            cartRepository = cartRepository,
            observeActiveGuestCartUseCase = observer,
            savedStateHandle = savedStateHandle,
        )
    }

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
                createDetailViewModel(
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
                createDetailViewModel(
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
                createDetailViewModel(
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
            createDetailViewModel(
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
                createDetailViewModel(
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
                createDetailViewModel(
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
                    FoodDetailViewModel.KEY_DRAFT_OWNER_KEY to
                        FoodDetailViewModel.OWNER_NONE_MARKER,
                    FoodDetailViewModel.KEY_DRAFT_FOOD_ID to "food_001",
                )
            )
        val viewModel = createDetailViewModel(FakeFoodRepository(), savedState)
        runCurrent()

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
            createDetailViewModel(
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
                createDetailViewModel(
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
                createDetailViewModel(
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

            val cartRepo = FakeCartRepository()
            val vm =
                createDetailViewModel(
                    foodRepository = repository,
                    savedStateHandle =
                        SavedStateHandle(mapOf(Screen.Detail.ARG_FOOD_ID to "food_001")),
                    cartRepository = cartRepo,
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

            vm.requestAddToCart()
            runCurrent()
            assertEquals(0, cartRepo.addItemCallCount)
            assertEquals(0, repository.verifyFoodCallCount)
            assertEquals(
                AddToCartNotice.Resource(R.string.detail_cart_blocked_unverified),
                vm.addToCartNotice.value,
            )

            // Also blocked during Syncing
            repository.emitMenuSyncState(MenuSyncState.Syncing)
            runCurrent()
            assertFalse(vm.canAddCurrentFoodToCart())
            vm.requestAddToCart()
            runCurrent()
            assertEquals(0, cartRepo.addItemCallCount)

            // When connection recovers to Verified, previously blocked taps MUST NOT auto-replay
            repository.emitMenuSyncState(MenuSyncState.Verified(2L))
            runCurrent()
            assertEquals(0, cartRepo.addItemCallCount)
            assertTrue(vm.canAddCurrentFoodToCart())

            // Explicit tap after recovery adds exactly once to Room
            vm.requestAddToCart()
            runCurrent()
            assertEquals(1, cartRepo.addItemCallCount)
            assertEquals(1, repository.verifyFoodCallCount)
            val owner = cartRepo.getActiveGuestOwner()!!
            assertEquals(1, cartRepo.getCartSnapshot(owner).single().quantity)

            detailJob.cancel()
            syncJob.cancel()
        }

    @Test
    fun p201_addToCart_blocksOutOfStockAndPriceChange_andDeduplicatesRapidTaps() = runTest {
        val repository = FakeFoodRepository()
        val cartRepo = FakeCartRepository()
        val cat = TestMenuFixtures.category()
        val food = TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L, isAvailable = true)
        repository.emitCategories(DataStreamState.Success(listOf(cat)))
        repository.emitFoods(DataStreamState.Success(listOf(food)))
        repository.emitStoreSettings(DataStreamState.Success(TestMenuFixtures.storeSettings()))
        repository.emitMenuSyncState(MenuSyncState.Verified(1L))

        val vm =
            createDetailViewModel(
                foodRepository = repository,
                savedStateHandle = SavedStateHandle(mapOf(Screen.Detail.ARG_FOOD_ID to "food_001")),
                cartRepository = cartRepo,
            )
        val detailJob =
            launch(UnconfinedTestDispatcher(testScheduler)) { vm.foodDetailState.collect {} }
        val syncJob =
            launch(UnconfinedTestDispatcher(testScheduler)) { vm.menuSyncState.collect {} }
        val receivedEvents = mutableListOf<FoodDetailEvent>()
        val eventJob =
            launch(UnconfinedTestDispatcher(testScheduler)) {
                vm.events.collect { receivedEvents.add(it) }
            }
        runCurrent()
        vm.incrementQuantity() // qty = 2

        // 1. Live verify discovers price changed 89_000 -> 95_000: updates UI & blocks first tap
        val repriced = food.copy(priceVnd = 95_000L)
        repository.onVerifyFoodForCart = {
            repository.emitFoods(DataStreamState.Success(listOf(repriced)))
            FoodVerificationResult.Orderable(repriced)
        }
        vm.requestAddToCart()
        runCurrent()
        assertEquals(0, cartRepo.addItemCallCount)
        assertEquals(0, receivedEvents.size)
        assertEquals(
            AddToCartNotice.LivePriceChanged(oldPriceVnd = 89_000L, newPriceVnd = 95_000L),
            vm.addToCartNotice.value,
        )
        assertEquals(95_000L, (vm.foodDetailState.value as FoodDetailUiState.Success).food.priceVnd)

        // 2. Rapid triple-tap while live verify is suspended -> ONLY 1 verify call & 1 Room write
        val gate = CompletableDeferred<FoodVerificationResult>()
        repository.onVerifyFoodForCart = { gate.await() }
        vm.requestAddToCart()
        vm.requestAddToCart()
        vm.requestAddToCart()
        runCurrent()
        assertTrue(vm.isVerifyingAddToCart.value)
        assertEquals(2, repository.verifyFoodCallCount) // 1 from step 1 + 1 from step 2

        gate.complete(FoodVerificationResult.Orderable(repriced))
        runCurrent()
        assertFalse(vm.isVerifyingAddToCart.value)
        assertEquals(1, cartRepo.addItemCallCount)
        assertEquals(1, receivedEvents.size)
        val owner = cartRepo.getActiveGuestOwner()!!
        val saved = cartRepo.getCartSnapshot(owner).single()
        assertEquals(95_000L, saved.unitPriceVnd)
        assertEquals(2, saved.quantity)

        // 3. Live verify discovers item is now out of stock -> blocks write & keeps cart unchanged
        repository.onVerifyFoodForCart = {
            val oos = repriced.copy(isAvailable = false)
            repository.emitFoods(DataStreamState.Success(listOf(oos)))
            FoodVerificationResult.OutOfStock(oos)
        }
        vm.requestAddToCart()
        runCurrent()
        assertEquals(1, cartRepo.addItemCallCount)
        assertEquals(2, cartRepo.getCartSnapshot(owner).single().quantity)
        assertEquals(
            AddToCartNotice.Resource(R.string.toast_item_unavailable),
            vm.addToCartNotice.value,
        )

        detailJob.cancel()
        syncJob.cancel()
        eventJob.cancel()
    }

    @Test
    fun p201_storeSettingsSchemaError_keepsCartPreparationEnabledAndRetryPreservesFoodAndQuantity() =
        runTest {
            val repository = FakeFoodRepository()
            val cartRepo = FakeCartRepository()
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
                createDetailViewModel(
                    foodRepository = repository,
                    savedStateHandle =
                        SavedStateHandle(mapOf(Screen.Detail.ARG_FOOD_ID to "food_001")),
                    cartRepository = cartRepo,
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
            vm.requestAddToCart()
            runCurrent()
            assertEquals(1, cartRepo.addItemCallCount)

            detailJob.cancel()
            settingsJob.cancel()
        }

    @Test
    fun p301_dualCategoryAndFoodsError_singleRetryCallsRetryMenuSyncOnce_blocksCartUntilBothRecover_andPreservesQuantity2() =
        runTest {
            val repository = FakeFoodRepository()
            val cartRepo = FakeCartRepository()
            val cat = TestMenuFixtures.category(id = "cat_001", name = "Pizza")
            val food =
                TestMenuFixtures.food(id = "food_001", categoryId = "cat_001", priceVnd = 89_000L)
            repository.emitCategories(DataStreamState.Success(listOf(cat)))
            repository.emitFoods(DataStreamState.Success(listOf(food)))
            repository.emitStoreSettings(DataStreamState.Success(TestMenuFixtures.storeSettings()))
            repository.emitMenuSyncState(MenuSyncState.Verified(1L))

            val vm =
                createDetailViewModel(
                    foodRepository = repository,
                    savedStateHandle =
                        SavedStateHandle(mapOf(Screen.Detail.ARG_FOOD_ID to "food_001")),
                    cartRepository = cartRepo,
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
            vm.requestAddToCart()
            runCurrent()
            assertEquals(0, cartRepo.addItemCallCount)

            // Single retry tap while both streams are in Error -> MUST call retryMenuSync() ONCE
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
            assertEquals(0, cartRepo.addItemCallCount)

            detailJob.cancel()
            recJob.cancel()
            syncJob.cancel()
        }

    @Test
    fun task41_notePersistsInSavedState_resetsOnFoodSwitch_andMergesTrimmedNotesInRoom() = runTest {
        val repository = FakeFoodRepository()
        val cartRepo = FakeCartRepository()
        val cat = TestMenuFixtures.category()
        val pizza = TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L)
        val burger = TestMenuFixtures.food(id = "food_002", priceVnd = 75_000L)
        repository.emitCategories(DataStreamState.Success(listOf(cat)))
        repository.emitFoods(DataStreamState.Success(listOf(pizza, burger)))
        repository.emitStoreSettings(DataStreamState.Success(TestMenuFixtures.storeSettings()))
        repository.emitMenuSyncState(MenuSyncState.Verified(1L))

        val savedState =
            SavedStateHandle(
                mapOf(
                    Screen.Detail.ARG_FOOD_ID to "food_001",
                    FoodDetailViewModel.KEY_QUANTITY to 2,
                    FoodDetailViewModel.KEY_NOTE to "Ít cay",
                    FoodDetailViewModel.KEY_DRAFT_OWNER_KEY to
                        FoodDetailViewModel.OWNER_NONE_MARKER,
                    FoodDetailViewModel.KEY_DRAFT_FOOD_ID to "food_001",
                )
            )
        val vm = createDetailViewModel(repository, savedState, cartRepo)
        val detailJob =
            launch(UnconfinedTestDispatcher(testScheduler)) { vm.foodDetailState.collect {} }
        val badgeJob =
            launch(UnconfinedTestDispatcher(testScheduler)) { vm.cartBadgeCount.collect {} }
        runCurrent()

        assertEquals(2, vm.quantity.value)
        assertEquals("Ít cay", vm.note.value)

        // First intentional add -> 2 items with note "Ít cay"
        vm.requestAddToCart()
        runCurrent()
        assertEquals(2, vm.cartBadgeCount.value)

        // Second intentional add after completion with surrounding spaces -> merges to 4
        vm.updateNote("  Ít cay  ")
        vm.requestAddToCart()
        runCurrent()
        assertEquals(4, vm.cartBadgeCount.value)
        val owner = cartRepo.getActiveGuestOwner()!!
        val lines = cartRepo.getCartSnapshot(owner)
        assertEquals(1, lines.size)
        assertEquals(4, lines.single().quantity)
        assertEquals("Ít cay", lines.single().note)

        // Switching to a recommended dish resets BOTH quantity and note
        vm.selectFoodId("food_002")
        runCurrent()
        assertEquals(1, vm.quantity.value)
        assertEquals("", vm.note.value)
        assertEquals("", savedState.get<String>(FoodDetailViewModel.KEY_NOTE))

        detailJob.cancel()
        badgeJob.cancel()
    }

    @Test
    fun task41_existingCartLinePriceConflict_requiresExplicitConfirmation_andSessionSwitchDuringVerifyAborts() =
        runTest {
            val repository = FakeFoodRepository()
            val cartRepo = FakeCartRepository()
            val cat = TestMenuFixtures.category()
            val pizzaOld = TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L)
            val pizzaNew = pizzaOld.copy(priceVnd = 95_000L)
            repository.emitCategories(DataStreamState.Success(listOf(cat)))
            repository.emitFoods(DataStreamState.Success(listOf(pizzaNew)))
            repository.emitStoreSettings(DataStreamState.Success(TestMenuFixtures.storeSettings()))
            repository.emitMenuSyncState(MenuSyncState.Verified(1L))

            val g1 = cartRepo.setActiveGuestDirect("detail_g1")
            cartRepo.seedItem(g1, pizzaOld, quantity = 1, note = "Ít cay")

            val vm =
                createDetailViewModel(
                    foodRepository = repository,
                    savedStateHandle =
                        SavedStateHandle(
                            mapOf(
                                Screen.Detail.ARG_FOOD_ID to "food_001",
                                FoodDetailViewModel.KEY_NOTE to "Ít cay",
                                FoodDetailViewModel.KEY_DRAFT_OWNER_KEY to g1.storageKey,
                                FoodDetailViewModel.KEY_DRAFT_FOOD_ID to "food_001",
                            )
                        ),
                    cartRepository = cartRepo,
                )
            val detailJob =
                launch(UnconfinedTestDispatcher(testScheduler)) { vm.foodDetailState.collect {} }
            val badgeJob =
                launch(UnconfinedTestDispatcher(testScheduler)) { vm.cartBadgeCount.collect {} }
            runCurrent()

            // First tap detects existing Room cart line has old price 89k vs live 95k -> prompts
            // confirmation without silently overwriting
            vm.requestAddToCart()
            runCurrent()
            assertEquals(
                AddToCartNotice.CartLinePriceConflict(
                    storedPriceVnd = 89_000L,
                    newPriceVnd = 95_000L,
                ),
                vm.addToCartNotice.value,
            )
            assertEquals(1, cartRepo.getCartSnapshot(g1).single().quantity)
            assertEquals(89_000L, cartRepo.getCartSnapshot(g1).single().unitPriceVnd)

            // Second explicit tap confirms new price 95k -> merges & updates to qty 2 at 95k
            vm.requestAddToCart()
            runCurrent()
            val updated = cartRepo.getCartSnapshot(g1).single()
            assertEquals(2, updated.quantity)
            assertEquals(95_000L, updated.unitPriceVnd)
            assertEquals(2, vm.cartBadgeCount.value)

            // Now rotate guest session mid-verify -> MUST abort and NEVER write to new guest g2!
            val verifyGate = CompletableDeferred<FoodVerificationResult>()
            repository.onVerifyFoodForCart = { verifyGate.await() }
            vm.requestAddToCart()
            runCurrent()
            val g2 = cartRepo.setActiveGuestDirect("detail_g2")
            verifyGate.complete(FoodVerificationResult.Orderable(pizzaNew))
            runCurrent()

            // Under Task 4.1.2 P2-02, owner rotation immediately cancels the old owner's in-flight
            // add, clears notices/drafts so Guest g1's notice never leaks to Guest g2, and never
            // writes to g2.
            assertNull(vm.addToCartNotice.value)
            assertEquals("", vm.note.value)
            assertEquals(1, vm.quantity.value)
            assertTrue(cartRepo.getCartSnapshot(g2).isEmpty())
            assertEquals(0, vm.cartBadgeCount.value)

            detailJob.cancel()
            badgeJob.cancel()
        }

    @Test
    fun p202_requestAddToCart_lostVerificationDuringOwnerReadOrCreateOrBackground_abortsWithoutWritingAndAllowsRetry() =
        runTest(mainDispatcherRule.testDispatcher) {
            val pizza = TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L)
            val foodRepo =
                FakeFoodRepository().apply {
                    emitCategories(DataStreamState.Success(listOf(TestMenuFixtures.category())))
                    emitFoods(DataStreamState.Success(listOf(pizza)))
                    emitStoreSettings(DataStreamState.Success(TestMenuFixtures.storeSettings()))
                    emitMenuSyncState(MenuSyncState.Verified(1L))
                }
            val backingCart = FakeCartRepository()
            val guestA = backingCart.setActiveGuestDirect("a")

            var reads = 0
            val gatedCart =
                object : CartRepository by backingCart {
                    override suspend fun getActiveGuestOwner(): CartOwner.Guest? {
                        if (++reads == 2) {
                            foodRepo.emitMenuSyncState(
                                MenuSyncState.Unverified(UnverifiedReason.DISCONNECTED)
                            )
                            foodRepo.emitFoods(
                                DataStreamState.Success(listOf(pizza.copy(isAvailable = false)))
                            )
                            delay(10L)
                        }
                        return backingCart.getActiveGuestOwner()
                    }
                }

            val observer =
                ObserveActiveGuestCartUseCase(
                    cartRepository = gatedCart,
                    calculateCartTotalUseCase = CalculateCartTotalUseCase(),
                    applicationScope = backgroundScope,
                    stopTimeoutMillis = 0L,
                )
            val vm =
                FoodDetailViewModel(
                    foodRepository = foodRepo,
                    cartRepository = gatedCart,
                    observeActiveGuestCartUseCase = observer,
                    savedStateHandle =
                        SavedStateHandle(mapOf(Screen.Detail.ARG_FOOD_ID to pizza.id)),
                )
            val events = mutableListOf<FoodDetailEvent>()
            val detailJob =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.foodDetailState.collect {}
                }
            val syncJob =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.menuSyncState.collect {}
                }
            val eventJob =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.events.collect { events.add(it) }
                }
            runCurrent()
            vm.updateNote("Ít cay")
            vm.incrementQuantity() // qty = 2

            // Trigger add -> verify returns Orderable, then during 2nd owner read network drops +
            // OOS
            vm.requestAddToCart()
            advanceTimeBy(20L)
            runCurrent()

            assertEquals(2, reads)
            assertTrue(backingCart.getCartSnapshot(guestA).isEmpty())
            assertTrue(events.isEmpty())
            assertEquals(2, vm.quantity.value)
            assertEquals("Ít cay", vm.note.value)
            assertEquals(
                AddToCartNotice.Resource(R.string.detail_cart_blocked_unverified),
                vm.addToCartNotice.value,
            )

            // Reconnect & restore availability: must NOT auto-replay previous failed tap!
            foodRepo.emitFoods(DataStreamState.Success(listOf(pizza)))
            foodRepo.emitMenuSyncState(MenuSyncState.Verified(2L))
            runCurrent()
            assertTrue(backingCart.getCartSnapshot(guestA).isEmpty())

            // Verify itself advancing syncGeneration (2 -> 3) MUST still succeed when valid
            foodRepo.onVerifyFoodForCart = {
                foodRepo.emitMenuSyncState(MenuSyncState.Verified(3L))
                FoodVerificationResult.Orderable(pizza, verifiedSyncGeneration = 3L)
            }
            vm.requestAddToCart()
            runCurrent()
            assertEquals(2, backingCart.getCartSnapshot(guestA).single().quantity)
            assertEquals(1, events.size)

            // Also verify case where initially NO guest owner exists and app backgrounds right
            // before atomic first-guest creation/insert commits -> WriteAborted AND no orphan guest
            val freshCart =
                FakeCartRepository().apply {
                    onAddFirstGuestItemHook = { foodRepo.onAppBackgrounded() }
                }
            val freshObserver =
                ObserveActiveGuestCartUseCase(
                    cartRepository = freshCart,
                    calculateCartTotalUseCase = CalculateCartTotalUseCase(),
                    applicationScope = backgroundScope,
                    stopTimeoutMillis = 0L,
                )
            val freshVm =
                FoodDetailViewModel(
                    foodRepository = foodRepo,
                    cartRepository = freshCart,
                    observeActiveGuestCartUseCase = freshObserver,
                    savedStateHandle =
                        SavedStateHandle(mapOf(Screen.Detail.ARG_FOOD_ID to pizza.id)),
                )
            val freshJob =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    freshVm.foodDetailState.collect {}
                }
            val freshSyncJob =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    freshVm.menuSyncState.collect {}
                }
            runCurrent()
            freshVm.requestAddToCart()
            runCurrent()
            assertNull(freshCart.getActiveGuestOwner())
            assertEquals(
                AddToCartNotice.Resource(R.string.detail_cart_blocked_unverified),
                freshVm.addToCartNotice.value,
            )

            detailJob.cancel()
            syncJob.cancel()
            eventJob.cancel()
            freshJob.cancel()
            freshSyncJob.cancel()
        }

    @Test
    fun p203_detailCartBadgeCount_afterTimeoutAndOwnerSwitch_neverReplaysOldGuestBadge() =
        runTest(mainDispatcherRule.testDispatcher) {
            val pizza = TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L)
            val foodRepo =
                FakeFoodRepository().apply {
                    emitCategories(DataStreamState.Success(listOf(TestMenuFixtures.category())))
                    emitFoods(DataStreamState.Success(listOf(pizza)))
                    emitStoreSettings(DataStreamState.Success(TestMenuFixtures.storeSettings()))
                }
            val cartRepo = FakeCartRepository()
            val guestA = cartRepo.setActiveGuestDirect("detail_badge_a")
            cartRepo.seedItem(guestA, pizza, quantity = 5)

            val vm =
                createDetailViewModel(
                    foodRepository = foodRepo,
                    savedStateHandle =
                        SavedStateHandle(mapOf(Screen.Detail.ARG_FOOD_ID to pizza.id)),
                    cartRepository = cartRepo,
                )
            val j1 =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.cartBadgeCount.collect {}
                }
            runCurrent()
            assertEquals(5, vm.cartBadgeCount.value)

            j1.cancel()
            runCurrent()
            advanceTimeBy(15_000L)
            runCurrent()

            val guestB = cartRepo.setActiveGuestDirect("detail_badge_b")
            cartRepo.seedItem(guestB, pizza, quantity = 1)
            runCurrent()

            assertEquals(0, vm.cartBadgeCount.first())
            val emissions = mutableListOf<Int>()
            val j2 =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.cartBadgeCount.collect { emissions.add(it) }
                }
            runCurrent()
            assertFalse(emissions.contains(5))
            assertEquals(1, vm.cartBadgeCount.value)
            j2.cancel()
        }

    @Test
    fun task412_p201_guestAppearsWhileQueuedForFirstOwner_rejectsStaleAddAndPreservesGuestB() =
        runTest(mainDispatcherRule.testDispatcher) {
            val pizza = TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L)
            val foodRepo =
                FakeFoodRepository().apply {
                    emitCategories(DataStreamState.Success(listOf(TestMenuFixtures.category())))
                    emitFoods(DataStreamState.Success(listOf(pizza)))
                    emitStoreSettings(DataStreamState.Success(TestMenuFixtures.storeSettings()))
                    emitMenuSyncState(MenuSyncState.Verified(1L))
                }
            val cartRepo = FakeCartRepository()
            val reachedAtomicCreate = CompletableDeferred<Unit>()
            val proceedAtomicCreate = CompletableDeferred<Unit>()
            cartRepo.onAddFirstGuestItemHook = {
                reachedAtomicCreate.complete(Unit)
                proceedAtomicCreate.await()
            }

            val vm =
                createDetailViewModel(
                    foodRepository = foodRepo,
                    savedStateHandle =
                        SavedStateHandle(mapOf(Screen.Detail.ARG_FOOD_ID to pizza.id)),
                    cartRepository = cartRepo,
                )
            val events = mutableListOf<FoodDetailEvent>()
            val jDetail =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.foodDetailState.collect {}
                }
            val jSync =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.menuSyncState.collect {}
                }
            val jBadge =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.cartBadgeCount.collect {}
                }
            val jEvents =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.events.collect { events.add(it) }
                }
            runCurrent()
            assertTrue(vm.canAddCurrentFoodToCart())

            vm.updateNote("ORIGINAL_REQUEST")
            vm.requestAddToCart()
            runCurrent()
            assertTrue(reachedAtomicCreate.isCompleted)
            assertNull(cartRepo.getActiveGuestOwner())

            // Guest B appears concurrently while requestAddToCart is queued before first-owner
            // commit
            val guestB = cartRepo.setActiveGuestDirect("new_session")
            cartRepo.seedItem(guestB, pizza, quantity = 2, note = "OTHER")
            runCurrent()

            proceedAtomicCreate.complete(Unit)
            runCurrent()

            val rowsB = cartRepo.getCartSnapshot(guestB)
            assertEquals(listOf("OTHER" to 2), rowsB.map { it.note to it.quantity })
            assertTrue(events.isEmpty())
            assertEquals(2, vm.cartBadgeCount.value)
            assertEquals("", vm.note.value)
            assertEquals(1, vm.quantity.value)
            assertEquals(0, cartRepo.startNewGuestSessionCount)

            // Also verify Guest B appearing during Firebase verify aborts before reaching Room
            val cartRepo2 = FakeCartRepository()
            val verifyGate = CompletableDeferred<FoodVerificationResult>()
            foodRepo.onVerifyFoodForCart = { verifyGate.await() }
            val vm2 =
                createDetailViewModel(
                    foodRepository = foodRepo,
                    savedStateHandle =
                        SavedStateHandle(mapOf(Screen.Detail.ARG_FOOD_ID to pizza.id)),
                    cartRepository = cartRepo2,
                )
            val jDetail2 =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm2.foodDetailState.collect {}
                }
            val jSync2 =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm2.menuSyncState.collect {}
                }
            runCurrent()
            vm2.updateNote("BEFORE_VERIFY_B")
            vm2.requestAddToCart()
            runCurrent()
            val guestB2 = cartRepo2.setActiveGuestDirect("during_verify_b")
            cartRepo2.seedItem(guestB2, pizza, quantity = 2, note = "OTHER_2")
            runCurrent()
            verifyGate.complete(
                FoodVerificationResult.Orderable(
                    pizza,
                    1L,
                    foodRepo.verificationEpoch,
                    foodRepo.foodMutationEpoch(pizza.id),
                )
            )
            runCurrent()
            assertEquals(
                listOf("OTHER_2" to 2),
                cartRepo2.getCartSnapshot(guestB2).map { it.note to it.quantity },
            )
            assertEquals(0, cartRepo2.addItemCallCount)

            jDetail.cancel()
            jSync.cancel()
            jBadge.cancel()
            jEvents.cancel()
            jDetail2.cancel()
            jSync2.cancel()
        }

    @Test
    fun task412_p202_detailDraftResetsOnOwnerSwitch_withoutBadgeCollector_andNeverResurrectsFromSavedState() =
        runTest(mainDispatcherRule.testDispatcher) {
            val pizza = TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L)
            val foodRepo =
                FakeFoodRepository().apply {
                    emitCategories(DataStreamState.Success(listOf(TestMenuFixtures.category())))
                    emitFoods(DataStreamState.Success(listOf(pizza)))
                    emitStoreSettings(DataStreamState.Success(TestMenuFixtures.storeSettings()))
                    emitMenuSyncState(MenuSyncState.Verified(1L))
                }
            val cartRepo = FakeCartRepository()
            val guestA = cartRepo.setActiveGuestDirect("guest_a")
            cartRepo.seedItem(guestA, pizza, quantity = 2, note = "A")

            val savedState = SavedStateHandle(mapOf(Screen.Detail.ARG_FOOD_ID to pizza.id))
            // Notice: intentionally DO NOT collect cartBadgeCount (simulating Detail on back stack
            // or background)
            val vm = createDetailViewModel(foodRepo, savedState, cartRepo)
            val jDetail =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.foodDetailState.collect {}
                }
            val jSync =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.menuSyncState.collect {}
                }
            runCurrent()

            vm.updateNote("PRIVATE_A")
            vm.incrementQuantity()
            assertEquals("PRIVATE_A", vm.note.value)
            assertEquals(2, vm.quantity.value)
            assertEquals(
                guestA.storageKey,
                savedState.get<String>(FoodDetailViewModel.KEY_DRAFT_OWNER_KEY),
            )

            // 1. Switch A -> B while badge is NOT collected -> draft & SavedStateHandle must reset
            val guestB = cartRepo.setActiveGuestDirect("guest_b")
            cartRepo.seedItem(guestB, pizza, quantity = 1, note = "B")
            runCurrent()
            assertEquals("", vm.note.value)
            assertEquals(1, vm.quantity.value)
            assertEquals("", savedState.get<String>(FoodDetailViewModel.KEY_NOTE))
            assertEquals(1, savedState.get<Int>(FoodDetailViewModel.KEY_QUANTITY))
            assertEquals(
                guestB.storageKey,
                savedState.get<String>(FoodDetailViewModel.KEY_DRAFT_OWNER_KEY),
            )

            // B taps Add -> B gets "" x 1 only, NEVER PRIVATE_A x 2
            vm.requestAddToCart()
            runCurrent()
            val rowsB = cartRepo.getCartSnapshot(guestB)
            assertFalse(rowsB.any { it.note == "PRIVATE_A" })
            assertEquals(listOf("B" to 1, "" to 1), rowsB.map { it.note to it.quantity })

            // 2. Switch B -> no session (null) -> C resets draft
            vm.updateNote("PRIVATE_B")
            vm.incrementQuantity()
            cartRepo.endGuestSession(guestB, clearItems = true)
            runCurrent()
            assertEquals("", vm.note.value)
            assertEquals(1, vm.quantity.value)
            val guestC = cartRepo.setActiveGuestDirect("guest_c")
            runCurrent()
            assertEquals("", vm.note.value)
            assertEquals(1, vm.quantity.value)
            assertEquals(
                guestC.storageKey,
                savedState.get<String>(FoodDetailViewModel.KEY_DRAFT_OWNER_KEY),
            )

            // 3. Process-death recreate from stale SavedStateHandle belonging to A while C is
            // active
            //    -> hidden before owner resolves AND permanently discarded after owner resolves!
            val staleSavedStateFromA =
                SavedStateHandle(
                    mapOf(
                        Screen.Detail.ARG_FOOD_ID to pizza.id,
                        FoodDetailViewModel.KEY_NOTE to "PRIVATE_A_SAVED",
                        FoodDetailViewModel.KEY_QUANTITY to 4,
                        FoodDetailViewModel.KEY_DRAFT_OWNER_KEY to guestA.storageKey,
                        FoodDetailViewModel.KEY_DRAFT_FOOD_ID to pizza.id,
                    )
                )
            val recreatedForC = createDetailViewModel(foodRepo, staleSavedStateFromA, cartRepo)
            // Before owner even resolves (Loading): MUST NOT expose A's draft!
            assertEquals("", recreatedForC.note.value)
            assertEquals(1, recreatedForC.quantity.value)
            runCurrent()
            assertEquals("", recreatedForC.note.value)
            assertEquals(1, recreatedForC.quantity.value)
            assertEquals("", staleSavedStateFromA.get<String>(FoodDetailViewModel.KEY_NOTE))
            assertEquals(1, staleSavedStateFromA.get<Int>(FoodDetailViewModel.KEY_QUANTITY))
            assertEquals(
                guestC.storageKey,
                staleSavedStateFromA.get<String>(FoodDetailViewModel.KEY_DRAFT_OWNER_KEY),
            )

            // 4. Process-death / rotation recreate for SAME active owner C -> preserves C's draft!
            val validSavedStateForC =
                SavedStateHandle(
                    mapOf(
                        Screen.Detail.ARG_FOOD_ID to pizza.id,
                        FoodDetailViewModel.KEY_NOTE to "C_DRAFT",
                        FoodDetailViewModel.KEY_QUANTITY to 3,
                        FoodDetailViewModel.KEY_DRAFT_OWNER_KEY to guestC.storageKey,
                        FoodDetailViewModel.KEY_DRAFT_FOOD_ID to pizza.id,
                    )
                )
            val recreatedSameOwner = createDetailViewModel(foodRepo, validSavedStateForC, cartRepo)
            runCurrent()
            assertEquals("C_DRAFT", recreatedSameOwner.note.value)
            assertEquals(3, recreatedSameOwner.quantity.value)

            // 5. Guest with NO owner yet types note & creates first cart -> draft preserved &
            // committed!
            val freshCart = FakeCartRepository()
            val freshSavedState = SavedStateHandle(mapOf(Screen.Detail.ARG_FOOD_ID to pizza.id))
            val freshVm = createDetailViewModel(foodRepo, freshSavedState, freshCart)
            val jFreshDetail =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    freshVm.foodDetailState.collect {}
                }
            val jFreshSync =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    freshVm.menuSyncState.collect {}
                }
            runCurrent()
            freshVm.updateNote("FIRST_CART_NOTE")
            freshVm.incrementQuantity()
            freshVm.requestAddToCart()
            runCurrent()
            val createdOwner = freshCart.getActiveGuestOwner()!!
            assertEquals(
                listOf("FIRST_CART_NOTE" to 2),
                freshCart.getCartSnapshot(createdOwner).map { it.note to it.quantity },
            )
            assertEquals(
                createdOwner.storageKey,
                freshSavedState.get<String>(FoodDetailViewModel.KEY_DRAFT_OWNER_KEY),
            )

            jDetail.cancel()
            jSync.cancel()
            jFreshDetail.cancel()
            jFreshSync.cancel()
        }

    @Test
    fun task412_p203_addToCart_abortsAfterFullReconnectOosBounceOrPriceBounce_andAllowsFreshRetry() =
        runTest(mainDispatcherRule.testDispatcher) {
            val pizza = TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L)
            val foodRepo =
                FakeFoodRepository().apply {
                    emitCategories(DataStreamState.Success(listOf(TestMenuFixtures.category())))
                    emitFoods(DataStreamState.Success(listOf(pizza)))
                    emitStoreSettings(DataStreamState.Success(TestMenuFixtures.storeSettings()))
                    emitMenuSyncState(MenuSyncState.Verified(1L))
                }
            val cartRepo = FakeCartRepository()
            val guestA = cartRepo.setActiveGuestDirect("guest_reconnect")
            val vm =
                createDetailViewModel(
                    foodRepository = foodRepo,
                    savedStateHandle =
                        SavedStateHandle(mapOf(Screen.Detail.ARG_FOOD_ID to pizza.id)),
                    cartRepository = cartRepo,
                )
            val events = mutableListOf<FoodDetailEvent>()
            val jDetail =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.foodDetailState.collect {}
                }
            val jSync =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.menuSyncState.collect {}
                }
            val jEvents =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.events.collect { events.add(it) }
                }
            runCurrent()

            // 1. Background + Disconnect -> Foreground + Reconnect with NEW generation & SAME price
            var gen = 1L
            cartRepo.onAddItemHook = {
                foodRepo.onAppBackgrounded()
                foodRepo.emitMenuSyncState(MenuSyncState.Unverified(UnverifiedReason.DISCONNECTED))
                kotlinx.coroutines.yield()
                foodRepo.onAppForegrounded()
                foodRepo.emitMenuSyncState(MenuSyncState.Verified(++gen))
                kotlinx.coroutines.yield()
            }
            vm.updateNote("prior_reconnect")
            vm.requestAddToCart()
            runCurrent()
            assertTrue(cartRepo.getCartSnapshot(guestA).isEmpty())
            assertTrue(events.isEmpty())

            // 2. OOS -> Available bounce while queued (still foreground & Verified)
            cartRepo.onAddItemHook = {
                foodRepo.emitFoods(DataStreamState.Success(listOf(pizza.copy(isAvailable = false))))
                foodRepo.emitFoods(DataStreamState.Success(listOf(pizza.copy(isAvailable = true))))
            }
            vm.updateNote("prior_oos_bounce")
            vm.requestAddToCart()
            runCurrent()
            assertTrue(cartRepo.getCartSnapshot(guestA).isEmpty())
            assertTrue(events.isEmpty())

            // 3. Price 89k -> 97k -> 89k bounce while queued
            cartRepo.onAddItemHook = {
                foodRepo.emitFoods(DataStreamState.Success(listOf(pizza.copy(priceVnd = 97_000L))))
                foodRepo.emitFoods(DataStreamState.Success(listOf(pizza.copy(priceVnd = 89_000L))))
            }
            vm.updateNote("prior_price_bounce")
            vm.requestAddToCart()
            runCurrent()
            assertTrue(cartRepo.getCartSnapshot(guestA).isEmpty())
            assertTrue(events.isEmpty())

            // 4. Fresh explicit user tap after recovery succeeds cleanly ONCE
            cartRepo.onAddItemHook = null
            vm.updateNote("fresh_tap")
            vm.requestAddToCart()
            runCurrent()
            assertEquals(
                listOf("fresh_tap" to 1),
                cartRepo.getCartSnapshot(guestA).map { it.note to it.quantity },
            )
            assertEquals(1, events.size)

            jDetail.cancel()
            jSync.cancel()
            jEvents.cancel()
        }

    @Test
    fun task412_p301_detailCartBadgeCount_beforeAtAndAfterTimeoutWithoutRunCurrent_neverReplaysOldGuest() =
        runTest(mainDispatcherRule.testDispatcher) {
            val pizza = TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L)
            val foodRepo =
                FakeFoodRepository().apply {
                    emitCategories(DataStreamState.Success(listOf(TestMenuFixtures.category())))
                    emitFoods(DataStreamState.Success(listOf(pizza)))
                    emitStoreSettings(DataStreamState.Success(TestMenuFixtures.storeSettings()))
                }
            val cartRepo = FakeCartRepository()
            val guestA = cartRepo.setActiveGuestDirect("detail_301_a")
            cartRepo.seedItem(guestA, pizza, quantity = 5)
            val sharedObserver =
                ObserveActiveGuestCartUseCase(
                    cartRepository = cartRepo,
                    calculateCartTotalUseCase = CalculateCartTotalUseCase(),
                    applicationScope = backgroundScope,
                    stopTimeoutMillis = 5_000L,
                )
            val vm =
                FoodDetailViewModel(
                    foodRepository = foodRepo,
                    cartRepository = cartRepo,
                    observeActiveGuestCartUseCase = sharedObserver,
                    savedStateHandle =
                        SavedStateHandle(mapOf(Screen.Detail.ARG_FOOD_ID to pizza.id)),
                )

            val j1 =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.cartBadgeCount.collect {}
                }
            runCurrent()
            assertEquals(5, vm.cartBadgeCount.value)

            // Stop for 1s (< 5s), switch A -> B, call first() IMMEDIATELY without runCurrent()
            j1.cancel()
            advanceTimeBy(1_000L)
            val guestB = cartRepo.setActiveGuestDirect("detail_301_b")
            cartRepo.seedItem(guestB, pizza, quantity = 1)
            val firstBadge = vm.cartBadgeCount.first()
            assertEquals(0, firstBadge)

            val emissions = mutableListOf<Int>()
            val j2 =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.cartBadgeCount.collect { emissions.add(it) }
                }
            runCurrent()
            assertFalse(emissions.contains(5))
            assertEquals(1, vm.cartBadgeCount.value)
            j2.cancel()
        }

    @Test
    fun task413_p201_delayedOwnerEditBeforeConfirmation_scrubsStaleSavedDraftBothDirectionsAndHandlesMalformedMarkers() =
        runTest(mainDispatcherRule.testDispatcher) {
            val pizza = TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L)
            val foodRepo =
                FakeFoodRepository().apply {
                    emitCategories(DataStreamState.Success(listOf(TestMenuFixtures.category())))
                    emitFoods(DataStreamState.Success(listOf(pizza)))
                    emitStoreSettings(DataStreamState.Success(TestMenuFixtures.storeSettings()))
                    emitMenuSyncState(MenuSyncState.Verified(1L))
                }

            fun snapshotHandle(h: SavedStateHandle): SavedStateHandle =
                SavedStateHandle(h.keys().associateWith { h.get<Any>(it) })

            // 1. Direction A: Guest A saves PRIVATE_A, active switches to B, trusted shared
            //    observer already confirms B while a separate repo flow is delayed -> handle drops
            //    PRIVATE_A immediately AND B's valid edit (note="", qty=2, owner=B) is preserved!
            val cartRepo = FakeCartRepository()
            val sharedObserver =
                ObserveActiveGuestCartUseCase(
                    cartRepository = cartRepo,
                    calculateCartTotalUseCase = CalculateCartTotalUseCase(),
                    applicationScope = backgroundScope,
                    stopTimeoutMillis = 0L,
                )
            val guestA = cartRepo.setActiveGuestDirect("p201_a")
            val handleA = SavedStateHandle(mapOf(Screen.Detail.ARG_FOOD_ID to pizza.id))
            val vmA = createDetailViewModel(foodRepo, handleA, cartRepo, sharedObserver)
            runCurrent()
            vmA.updateNote("PRIVATE_A")
            assertEquals(
                guestA.storageKey,
                handleA.get<String>(FoodDetailViewModel.KEY_DRAFT_OWNER_KEY),
            )
            val restoredHandle1 = snapshotHandle(handleA)

            val guestB = cartRepo.setActiveGuestDirect("p201_b")
            val ownerGate1 = CompletableDeferred<Unit>()
            val delayedRepo1 =
                object : CartRepository by cartRepo {
                    override fun observeActiveGuestOwner() =
                        kotlinx.coroutines.flow.flow {
                            ownerGate1.await()
                            cartRepo.observeActiveGuestOwner().collect { emit(it) }
                        }
                }
            val vmB1 =
                createDetailViewModel(foodRepo, restoredHandle1, delayedRepo1, sharedObserver)
            // Before runCurrent (Pending): UI never exposes A's saved note
            assertEquals("", vmB1.note.value)
            assertEquals(1, vmB1.quantity.value)
            runCurrent()

            // Trusted shared observer already confirmed B while delayedRepo1 is still gated ->
            // B's valid increment is preserved and PRIVATE_A is scrubbed!
            vmB1.incrementQuantity()
            assertEquals("", vmB1.note.value)
            assertEquals(2, vmB1.quantity.value)
            assertEquals("", restoredHandle1.get<String>(FoodDetailViewModel.KEY_NOTE))
            assertEquals(2, restoredHandle1.get<Int>(FoodDetailViewModel.KEY_QUANTITY))
            assertEquals(
                guestB.storageKey,
                restoredHandle1.get<String>(FoodDetailViewModel.KEY_DRAFT_OWNER_KEY),
            )

            // Release delayedRepo1 -> state remains (B, food_001, qty=2, note="")
            ownerGate1.complete(Unit)
            runCurrent()
            assertEquals("", vmB1.note.value)
            assertEquals(2, vmB1.quantity.value)
            assertEquals("", restoredHandle1.get<String>(FoodDetailViewModel.KEY_NOTE))
            assertEquals(2, restoredHandle1.get<Int>(FoodDetailViewModel.KEY_QUANTITY))
            assertEquals(
                guestB.storageKey,
                restoredHandle1.get<String>(FoodDetailViewModel.KEY_DRAFT_OWNER_KEY),
            )

            // Recreate ViewModel from handle snapshot -> B keeps qty=2, note="" and writes ("", 2)
            val vmB1Recreated =
                createDetailViewModel(
                    foodRepo,
                    snapshotHandle(restoredHandle1),
                    cartRepo,
                    sharedObserver,
                )
            val jDetailB1 =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vmB1Recreated.foodDetailState.collect {}
                }
            val jSyncB1 =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vmB1Recreated.menuSyncState.collect {}
                }
            runCurrent()
            assertEquals("", vmB1Recreated.note.value)
            assertEquals(2, vmB1Recreated.quantity.value)
            vmB1Recreated.requestAddToCart()
            runCurrent()
            assertEquals(
                listOf("" to 2),
                cartRepo.getCartSnapshot(guestB).map { it.note to it.quantity },
            )
            jDetailB1.cancel()
            jSyncB1.cancel()

            // 2. Reverse direction: A had qty=5 and PRIVATE_A_BIG; trusted observer confirms B
            //    while delayedRepo2 is gated -> B edits note ("B_NOTE") -> qty stays 1 (never 5)!
            val handleBigA =
                SavedStateHandle(
                    mapOf(
                        Screen.Detail.ARG_FOOD_ID to pizza.id,
                        FoodDetailViewModel.KEY_QUANTITY to 5,
                        FoodDetailViewModel.KEY_NOTE to "PRIVATE_A_BIG",
                        FoodDetailViewModel.KEY_DRAFT_OWNER_KEY to guestA.storageKey,
                        FoodDetailViewModel.KEY_DRAFT_FOOD_ID to pizza.id,
                    )
                )
            val ownerGate2 = CompletableDeferred<Unit>()
            val delayedRepo2 =
                object : CartRepository by cartRepo {
                    override fun observeActiveGuestOwner() =
                        kotlinx.coroutines.flow.flow {
                            ownerGate2.await()
                            cartRepo.observeActiveGuestOwner().collect { emit(it) }
                        }
                }
            val vmB2 = createDetailViewModel(foodRepo, handleBigA, delayedRepo2, sharedObserver)
            assertEquals("", vmB2.note.value)
            assertEquals(1, vmB2.quantity.value)
            runCurrent()
            vmB2.updateNote("B_NOTE")
            assertEquals("B_NOTE", vmB2.note.value)
            assertEquals(1, vmB2.quantity.value)
            assertEquals(1, handleBigA.get<Int>(FoodDetailViewModel.KEY_QUANTITY))
            assertEquals("B_NOTE", handleBigA.get<String>(FoodDetailViewModel.KEY_NOTE))
            ownerGate2.complete(Unit)
            runCurrent()
            val vmB2Recreated =
                createDetailViewModel(
                    foodRepo,
                    snapshotHandle(handleBigA),
                    cartRepo,
                    sharedObserver,
                )
            runCurrent()
            assertEquals("B_NOTE", vmB2Recreated.note.value)
            assertEquals(1, vmB2Recreated.quantity.value)

            // 3. No-op updateNote("") or decrementQuantity() at 1 before owner resolves ALSO scrubs
            //    stale PRIVATE_A from handle!
            val handleNoOp =
                SavedStateHandle(
                    mapOf(
                        Screen.Detail.ARG_FOOD_ID to pizza.id,
                        FoodDetailViewModel.KEY_QUANTITY to 4,
                        FoodDetailViewModel.KEY_NOTE to "PRIVATE_A_NOOP",
                        FoodDetailViewModel.KEY_DRAFT_OWNER_KEY to guestA.storageKey,
                        FoodDetailViewModel.KEY_DRAFT_FOOD_ID to pizza.id,
                    )
                )
            val ownerGate3 = CompletableDeferred<Unit>()
            val delayedRepo3 =
                object : CartRepository by cartRepo {
                    override fun observeActiveGuestOwner() =
                        kotlinx.coroutines.flow.flow {
                            ownerGate3.await()
                            cartRepo.observeActiveGuestOwner().collect { emit(it) }
                        }
                }
            val vmNoOp = createDetailViewModel(foodRepo, handleNoOp, delayedRepo3)
            vmNoOp.updateNote("")
            ownerGate3.complete(Unit)
            runCurrent()
            assertEquals("", handleNoOp.get<String>(FoodDetailViewModel.KEY_NOTE))
            assertEquals(1, handleNoOp.get<Int>(FoodDetailViewModel.KEY_QUANTITY))

            // 4. Missing owner marker OR wrong/missing foodId -> scrubbed immediately, never
            //    stamped onto active guest B!
            val handleMissingMarker =
                SavedStateHandle(
                    mapOf(
                        Screen.Detail.ARG_FOOD_ID to pizza.id,
                        FoodDetailViewModel.KEY_QUANTITY to 6,
                        FoodDetailViewModel.KEY_NOTE to "UNOWNED_LEAK",
                        FoodDetailViewModel.KEY_DRAFT_FOOD_ID to pizza.id,
                    )
                )
            val vmMissingMarker = createDetailViewModel(foodRepo, handleMissingMarker, cartRepo)
            runCurrent()
            assertEquals("", vmMissingMarker.note.value)
            assertEquals(1, vmMissingMarker.quantity.value)
            assertEquals("", handleMissingMarker.get<String>(FoodDetailViewModel.KEY_NOTE))
            assertEquals(1, handleMissingMarker.get<Int>(FoodDetailViewModel.KEY_QUANTITY))

            val handleWrongFood =
                SavedStateHandle(
                    mapOf(
                        Screen.Detail.ARG_FOOD_ID to pizza.id,
                        FoodDetailViewModel.KEY_QUANTITY to 6,
                        FoodDetailViewModel.KEY_NOTE to "OTHER_DISH_NOTE",
                        FoodDetailViewModel.KEY_DRAFT_OWNER_KEY to guestB.storageKey,
                        FoodDetailViewModel.KEY_DRAFT_FOOD_ID to "food_999",
                    )
                )
            val vmWrongFood = createDetailViewModel(foodRepo, handleWrongFood, cartRepo)
            runCurrent()
            assertEquals("", vmWrongFood.note.value)
            assertEquals(1, vmWrongFood.quantity.value)
            assertEquals("", handleWrongFood.get<String>(FoodDetailViewModel.KEY_NOTE))
            assertEquals(1, handleWrongFood.get<Int>(FoodDetailViewModel.KEY_QUANTITY))
            assertEquals(
                pizza.id,
                handleWrongFood.get<String>(FoodDetailViewModel.KEY_DRAFT_FOOD_ID),
            )

            // 5. Missing foodId marker -> scrubbed immediately, never restored even for same owner!
            val handleMissingFoodId =
                SavedStateHandle(
                    mapOf(
                        Screen.Detail.ARG_FOOD_ID to pizza.id,
                        FoodDetailViewModel.KEY_QUANTITY to 4,
                        FoodDetailViewModel.KEY_NOTE to "NO_FOOD_MARKER",
                        FoodDetailViewModel.KEY_DRAFT_OWNER_KEY to guestB.storageKey,
                    )
                )
            val vmMissingFood = createDetailViewModel(foodRepo, handleMissingFoodId, cartRepo)
            runCurrent()
            assertEquals("", vmMissingFood.note.value)
            assertEquals(1, vmMissingFood.quantity.value)
            assertEquals("", handleMissingFoodId.get<String>(FoodDetailViewModel.KEY_NOTE))
            assertEquals(1, handleMissingFoodId.get<Int>(FoodDetailViewModel.KEY_QUANTITY))
        }

    @Test
    fun task413_p202_addToCart_backgroundReconnectOrFoodBounceBeforeVerify_abortsWithoutVerifyAndAllowsFreshRetry() =
        runTest(mainDispatcherRule.testDispatcher) {
            val pizza = TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L)
            val foodRepo =
                FakeFoodRepository().apply {
                    emitCategories(DataStreamState.Success(listOf(TestMenuFixtures.category())))
                    emitFoods(DataStreamState.Success(listOf(pizza)))
                    emitStoreSettings(DataStreamState.Success(TestMenuFixtures.storeSettings()))
                    emitMenuSyncState(MenuSyncState.Verified(1L))
                }
            val cartRepo = FakeCartRepository()
            val guestA = cartRepo.setActiveGuestDirect("p202_detail_a")

            var gateActive = false
            var reachedOwnerRead = CompletableDeferred<Unit>()
            var proceedOwnerRead = CompletableDeferred<Unit>()
            val gatedCartRepo =
                object : CartRepository by cartRepo {
                    override suspend fun getActiveGuestOwner(): CartOwner.Guest? {
                        if (gateActive) {
                            reachedOwnerRead.complete(Unit)
                            proceedOwnerRead.await()
                        }
                        return cartRepo.getActiveGuestOwner()
                    }
                }
            val vm =
                createDetailViewModel(
                    foodRepository = foodRepo,
                    savedStateHandle =
                        SavedStateHandle(mapOf(Screen.Detail.ARG_FOOD_ID to pizza.id)),
                    cartRepository = gatedCartRepo,
                )
            val events = mutableListOf<FoodDetailEvent>()
            val jDetail =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.foodDetailState.collect {}
                }
            val jSync =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.menuSyncState.collect {}
                }
            val jEvents =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.events.collect { events.add(it) }
                }
            runCurrent()

            // 1. Background + Disconnect -> Foreground + Verified(++gen) while paused BEFORE verify
            gateActive = true
            vm.updateNote("PRE_VERIFY_RECONNECT")
            vm.requestAddToCart()
            runCurrent()
            assertTrue(reachedOwnerRead.isCompleted)
            assertEquals(0, foodRepo.verifyFoodCallCount)

            foodRepo.onAppBackgrounded()
            foodRepo.emitMenuSyncState(MenuSyncState.Unverified(UnverifiedReason.DISCONNECTED))
            runCurrent()
            foodRepo.onAppForegrounded()
            foodRepo.emitMenuSyncState(MenuSyncState.Verified(2L))
            runCurrent()

            proceedOwnerRead.complete(Unit)
            runCurrent()

            assertFalse(vm.isVerifyingAddToCart.value)
            assertEquals(0, foodRepo.verifyFoodCallCount)
            assertTrue(cartRepo.getCartSnapshot(guestA).isEmpty())
            assertTrue(events.isEmpty())
            assertEquals(
                AddToCartNotice.Resource(R.string.detail_cart_blocked_unverified),
                vm.addToCartNotice.value,
            )

            // 2. OOS -> Available bounce while paused BEFORE verify -> also rejected with 0 verify!
            reachedOwnerRead = CompletableDeferred()
            proceedOwnerRead = CompletableDeferred()
            vm.updateNote("PRE_VERIFY_OOS_BOUNCE")
            vm.requestAddToCart()
            runCurrent()
            assertTrue(reachedOwnerRead.isCompleted)

            foodRepo.emitFoods(DataStreamState.Success(listOf(pizza.copy(isAvailable = false))))
            foodRepo.emitFoods(DataStreamState.Success(listOf(pizza.copy(isAvailable = true))))
            runCurrent()
            proceedOwnerRead.complete(Unit)
            runCurrent()

            assertFalse(vm.isVerifyingAddToCart.value)
            assertEquals(0, foodRepo.verifyFoodCallCount)
            assertTrue(cartRepo.getCartSnapshot(guestA).isEmpty())
            assertTrue(events.isEmpty())

            // 3. Explicit fresh tap by user after recovery succeeds cleanly ONCE!
            gateActive = false
            vm.updateNote("FRESH_AFTER_PRE_VERIFY_ABORT")
            vm.requestAddToCart()
            runCurrent()
            assertFalse(vm.isVerifyingAddToCart.value)
            assertEquals(1, foodRepo.verifyFoodCallCount)
            assertEquals(
                listOf("FRESH_AFTER_PRE_VERIFY_ABORT" to 1),
                cartRepo.getCartSnapshot(guestA).map { it.note to it.quantity },
            )
            assertEquals(1, events.size)

            jDetail.cancel()
            jSync.cancel()
            jEvents.cancel()
        }

    @Test
    fun task414_delayedFirstOwnerObservation_unconfirmedEarlyEditNeverWrittenToNextGuest_andFreshBEditSucceeds() =
        runTest(mainDispatcherRule.testDispatcher) {
            val pizza = TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L)
            val foodRepo =
                FakeFoodRepository().apply {
                    emitCategories(DataStreamState.Success(listOf(TestMenuFixtures.category())))
                    emitFoods(DataStreamState.Success(listOf(pizza)))
                    emitStoreSettings(DataStreamState.Success(TestMenuFixtures.storeSettings()))
                    emitMenuSyncState(MenuSyncState.Verified(1L))
                }
            val backingCart = FakeCartRepository()
            val guestA = backingCart.setActiveGuestDirect("t414_delay_a")
            backingCart.seedItem(guestA, pizza, quantity = 2, note = "A")

            val releaseOwner = CompletableDeferred<Unit>()
            var subscriptions = 0
            val delayedCart =
                object : CartRepository by backingCart {
                    override fun observeActiveGuestOwner() =
                        kotlinx.coroutines.flow.flow {
                            if (++subscriptions == 1) {
                                releaseOwner.await()
                            }
                            backingCart.observeActiveGuestOwner().collect { emit(it) }
                        }
                }
            val handle = SavedStateHandle(mapOf(Screen.Detail.ARG_FOOD_ID to pizza.id))
            val vm = createDetailViewModel(foodRepo, handle, delayedCart)
            val events = mutableListOf<FoodDetailEvent>()
            val jDetail =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.foodDetailState.collect {}
                }
            val jSync =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.menuSyncState.collect {}
                }
            val jBadge =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.cartBadgeCount.collect {}
                }
            val jEvents =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.events.collect { events.add(it) }
                }
            runCurrent()

            // Unified owner state is Pending while first observation is blocked: badge=0, single
            // Room subscription only, editing & add blocked.
            assertEquals(1, subscriptions)
            assertEquals(0, vm.cartBadgeCount.value)
            assertFalse(vm.isCartSessionError.value)
            assertFalse(vm.isDraftSessionReady.value)
            assertFalse(vm.canAddCurrentFoodToCart())

            // Early live edit while owner is still Pending -> strictly rejected so private input
            // never enters UI state, ViewModel state, or SavedStateHandle!
            vm.updateNote("PRIVATE_A_LIVE")
            vm.incrementQuantity()
            assertEquals("", vm.note.value)
            assertEquals(1, vm.quantity.value)
            assertEquals("", handle.get<String>(FoodDetailViewModel.KEY_NOTE))
            assertEquals(1, handle.get<Int>(FoodDetailViewModel.KEY_QUANTITY))
            assertNull(handle.get<String>(FoodDetailViewModel.KEY_DRAFT_OWNER_KEY))

            vm.requestAddToCart()
            runCurrent()
            assertTrue(events.isEmpty())
            assertEquals(
                listOf("A" to 2),
                backingCart.getCartSnapshot(guestA).map { it.note to it.quantity },
            )
            assertEquals("", vm.note.value)
            assertEquals(1, vm.quantity.value)

            // Re-attempt early edit right before guest switches A -> B, then release gate
            vm.updateNote("PRIVATE_A_LIVE")
            vm.incrementQuantity()
            val guestB = backingCart.setActiveGuestDirect("t414_delay_b")
            backingCart.seedItem(guestB, pizza, quantity = 1, note = "B")
            releaseOwner.complete(Unit)
            runCurrent()

            // First confirmed owner is B -> clean default draft confirmed for B (zero A leak!)
            assertEquals(1, subscriptions)
            assertEquals(1, vm.cartBadgeCount.value)
            assertTrue(vm.isDraftSessionReady.value)
            assertTrue(vm.canAddCurrentFoodToCart())
            assertEquals("", vm.note.value)
            assertEquals(1, vm.quantity.value)
            assertEquals("", handle.get<String>(FoodDetailViewModel.KEY_NOTE))
            assertEquals(1, handle.get<Int>(FoodDetailViewModel.KEY_QUANTITY))
            assertEquals(
                guestB.storageKey,
                handle.get<String>(FoodDetailViewModel.KEY_DRAFT_OWNER_KEY),
            )
            assertEquals(
                listOf("B" to 1),
                backingCart.getCartSnapshot(guestB).map { it.note to it.quantity },
            )

            // B submits clean default draft -> B gets ("", 1) only (zero PRIVATE_A_LIVE / qty=2!)
            vm.requestAddToCart()
            runCurrent()
            assertEquals(
                listOf("B" to 1, "" to 1),
                backingCart.getCartSnapshot(guestB).map { it.note to it.quantity },
            )
            assertEquals(1, events.size)

            // B then enters own note and adds cleanly once
            vm.updateNote("B_FRESH_NOTE")
            vm.requestAddToCart()
            runCurrent()
            assertEquals(
                listOf("B" to 1, "" to 1, "B_FRESH_NOTE" to 1),
                backingCart.getCartSnapshot(guestB).map { it.note to it.quantity },
            )
            assertEquals(2, events.size)

            jDetail.cancel()
            jSync.cancel()
            jBadge.cancel()
            jEvents.cancel()
        }

    @Test
    fun task414_failedFirstOwnerObservation_blocksUnverifiedWrite_recoversOnRetryWithoutMultiplyingListeners_andNeverSwallowsCancellation() =
        runTest(mainDispatcherRule.testDispatcher) {
            val pizza = TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L)
            val foodRepo =
                FakeFoodRepository().apply {
                    emitCategories(DataStreamState.Success(listOf(TestMenuFixtures.category())))
                    emitFoods(DataStreamState.Success(listOf(pizza)))
                    emitStoreSettings(DataStreamState.Success(TestMenuFixtures.storeSettings()))
                    emitMenuSyncState(MenuSyncState.Verified(1L))
                }
            val backingCart = FakeCartRepository()
            val guestA = backingCart.setActiveGuestDirect("t414_err_a")
            backingCart.seedItem(guestA, pizza, quantity = 2, note = "A")

            var subscriptions = 0
            var startNewSessionCalls = 0
            val transientCart =
                object : CartRepository by backingCart {
                    override fun observeActiveGuestOwner() =
                        kotlinx.coroutines.flow.flow {
                            if (++subscriptions == 1) {
                                error("Simulated transient failure on first observation")
                            }
                            backingCart.observeActiveGuestOwner().collect { emit(it) }
                        }

                    override suspend fun startNewGuestSession(clearPreviousItems: Boolean) =
                        backingCart.startNewGuestSession(clearPreviousItems).also {
                            startNewSessionCalls++
                        }
                }
            val sharedObserver =
                ObserveActiveGuestCartUseCase(
                    cartRepository = transientCart,
                    calculateCartTotalUseCase = CalculateCartTotalUseCase(),
                    applicationScope = backgroundScope,
                    stopTimeoutMillis = 0L,
                )
            val handle = SavedStateHandle(mapOf(Screen.Detail.ARG_FOOD_ID to pizza.id))
            val vm = createDetailViewModel(foodRepo, handle, transientCart, sharedObserver)
            val events = mutableListOf<FoodDetailEvent>()
            val secondCollectorBadges = mutableListOf<Int>()
            val jDetail =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.foodDetailState.collect {}
                }
            val jSync =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.menuSyncState.collect {}
                }
            val jBadge =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.cartBadgeCount.collect {}
                }
            val jSecondCollector =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    sharedObserver.observeCartStateVerifiedOnStart().collect {
                        secondCollectorBadges.add(it.badgeQuantity)
                    }
                }
            val jEvents =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.events.collect { events.add(it) }
                }
            runCurrent()

            // First observation failed -> unified ReadError across Detail & secondary collector,
            // badge=0, single Room subscription, NEVER calls startNewGuestSession().
            assertEquals(1, subscriptions)
            assertEquals(0, startNewSessionCalls)
            assertTrue(vm.isCartSessionError.value)
            assertEquals(0, vm.cartBadgeCount.value)
            assertEquals(0, secondCollectorBadges.last())

            // Early edit while in ReadError is strictly rejected AND cannot be written to Room!
            assertFalse(vm.isDraftSessionReady.value)
            assertFalse(vm.canAddCurrentFoodToCart())
            vm.updateNote("PRIVATE_A_ERROR")
            vm.incrementQuantity()
            assertEquals("", vm.note.value)
            assertEquals(1, vm.quantity.value)
            assertEquals("", handle.get<String>(FoodDetailViewModel.KEY_NOTE))
            assertEquals(1, handle.get<Int>(FoodDetailViewModel.KEY_QUANTITY))
            assertNull(handle.get<String>(FoodDetailViewModel.KEY_DRAFT_OWNER_KEY))
            vm.requestAddToCart()
            runCurrent()
            assertEquals(
                AddToCartNotice.Resource(R.string.detail_cart_storage_error),
                vm.addToCartNotice.value,
            )
            assertTrue(events.isEmpty())
            assertEquals(
                listOf("A" to 2),
                backingCart.getCartSnapshot(guestA).map { it.note to it.quantity },
            )

            // Switch Room A -> B while still in ReadError; retry on Detail recovers BOTH Detail and
            // secondary collector with exactly 1 new subscription (no multiplication!).
            val guestB = backingCart.setActiveGuestDirect("t414_err_b")
            backingCart.seedItem(guestB, pizza, quantity = 1, note = "B")
            vm.retryCartSession()
            runCurrent()

            assertEquals(2, subscriptions)
            assertEquals(0, startNewSessionCalls)
            assertFalse(vm.isCartSessionError.value)
            assertEquals(1, vm.cartBadgeCount.value)
            assertEquals(1, secondCollectorBadges.last())
            assertEquals("", vm.note.value)
            assertEquals(1, vm.quantity.value)
            assertEquals(
                guestB.storageKey,
                handle.get<String>(FoodDetailViewModel.KEY_DRAFT_OWNER_KEY),
            )

            // B writes fresh note -> succeeds cleanly once, zero PRIVATE_A_ERROR!
            vm.updateNote("B_AFTER_RETRY")
            vm.requestAddToCart()
            runCurrent()
            assertEquals(
                listOf("B" to 1, "B_AFTER_RETRY" to 1),
                backingCart.getCartSnapshot(guestB).map { it.note to it.quantity },
            )
            assertEquals(1, events.size)
            assertEquals(2, subscriptions)

            jDetail.cancel()
            jSync.cancel()
            jBadge.cancel()
            jSecondCollector.cancel()
            jEvents.cancel()

            // Verify external CancellationException on observeActiveGuestOwner is NOT swallowed as
            // ReadError.
            val cancelGate = CompletableDeferred<Unit>()
            val cancellingCart =
                object : CartRepository by backingCart {
                    override fun observeActiveGuestOwner() =
                        kotlinx.coroutines.flow.flow<CartOwner.Guest?> { cancelGate.await() }
                }
            val cancelObserver =
                ObserveActiveGuestCartUseCase(
                    cartRepository = cancellingCart,
                    calculateCartTotalUseCase = CalculateCartTotalUseCase(),
                    applicationScope = backgroundScope,
                    stopTimeoutMillis = 0L,
                )
            val observedStates =
                mutableListOf<com.example.foodapp.domain.usecase.ActiveGuestCartState>()
            val jCancel =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    cancelObserver.observeCartStateVerifiedOnStart().collect {
                        observedStates.add(it)
                    }
                }
            runCurrent()
            jCancel.cancel()
            runCurrent()
            assertTrue(
                observedStates.none {
                    it is com.example.foodapp.domain.usecase.ActiveGuestCartState.ReadError
                }
            )
        }

    @Test
    fun task414_sameBadgeGuestSwitch_andANullB_andLateSameOwnerEmission_andMidWriteSwitch() =
        runTest(mainDispatcherRule.testDispatcher) {
            val pizza = TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L)
            val foodRepo =
                FakeFoodRepository().apply {
                    emitCategories(DataStreamState.Success(listOf(TestMenuFixtures.category())))
                    emitFoods(DataStreamState.Success(listOf(pizza)))
                    emitStoreSettings(DataStreamState.Success(TestMenuFixtures.storeSettings()))
                    emitMenuSyncState(MenuSyncState.Verified(1L))
                }
            val cartRepo = FakeCartRepository()
            val guestA = cartRepo.setActiveGuestDirect("t414_same_a")
            cartRepo.seedItem(guestA, pizza, quantity = 2, note = "A_ITEM")

            val handle = SavedStateHandle(mapOf(Screen.Detail.ARG_FOOD_ID to pizza.id))
            val vm = createDetailViewModel(foodRepo, handle, cartRepo)
            val jDetail =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.foodDetailState.collect {}
                }
            val jSync =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.menuSyncState.collect {}
                }
            val jBadge =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.cartBadgeCount.collect {}
                }
            runCurrent()
            assertEquals(2, vm.cartBadgeCount.value)

            // 1. Same owner A receives late re-emission (via retry) -> preserves A's valid draft!
            vm.updateNote("PRIVATE_A_SAME_BADGE")
            vm.incrementQuantity()
            assertEquals("PRIVATE_A_SAME_BADGE", vm.note.value)
            assertEquals(2, vm.quantity.value)
            vm.retryCartSession()
            runCurrent()
            assertEquals("PRIVATE_A_SAME_BADGE", vm.note.value)
            assertEquals(2, vm.quantity.value)

            // 2. Switch A -> B where B ALSO has badge == 2 (identical badge count!) -> MUST reset!
            val guestB = cartRepo.setActiveGuestDirect("t414_same_b")
            cartRepo.seedItem(guestB, pizza, quantity = 2, note = "B_ITEM")
            runCurrent()
            assertEquals(2, vm.cartBadgeCount.value)
            assertEquals("", vm.note.value)
            assertEquals(1, vm.quantity.value)
            assertEquals("", handle.get<String>(FoodDetailViewModel.KEY_NOTE))
            assertEquals(1, handle.get<Int>(FoodDetailViewModel.KEY_QUANTITY))
            assertEquals(
                guestB.storageKey,
                handle.get<String>(FoodDetailViewModel.KEY_DRAFT_OWNER_KEY),
            )

            // B adds cleanly without leaking A
            vm.requestAddToCart()
            runCurrent()
            assertEquals(
                listOf("B_ITEM" to 2, "" to 1),
                cartRepo.getCartSnapshot(guestB).map { it.note to it.quantity },
            )

            // 3. B -> null (no guest) -> atomic first guest creation works when Confirmed(null)!
            vm.updateNote("B_PRIVATE_BEFORE_NULL")
            vm.incrementQuantity()
            cartRepo.endGuestSession(guestB, clearItems = true)
            runCurrent()
            assertEquals(0, vm.cartBadgeCount.value)
            assertEquals("", vm.note.value)
            assertEquals(1, vm.quantity.value)
            assertEquals(
                FoodDetailViewModel.OWNER_NONE_MARKER,
                handle.get<String>(FoodDetailViewModel.KEY_DRAFT_OWNER_KEY),
            )

            vm.updateNote("FIRST_GUEST_VALID")
            vm.requestAddToCart()
            runCurrent()
            val createdGuest = cartRepo.getActiveGuestOwner()!!
            assertEquals(
                listOf("FIRST_GUEST_VALID" to 1),
                cartRepo.getCartSnapshot(createdGuest).map { it.note to it.quantity },
            )
            assertEquals(
                createdGuest.storageKey,
                handle.get<String>(FoodDetailViewModel.KEY_DRAFT_OWNER_KEY),
            )

            // 4. Rotation / recreation preserves createdGuest's draft, while switching to C mid-add
            //    aborts without writing to C!
            val verifyGate = CompletableDeferred<FoodVerificationResult>()
            foodRepo.onVerifyFoodForCart = { verifyGate.await() }
            vm.updateNote("MID_WRITE_STALE")
            vm.requestAddToCart()
            runCurrent()
            val guestC = cartRepo.setActiveGuestDirect("t414_same_c")
            verifyGate.complete(FoodVerificationResult.Orderable(pizza))
            runCurrent()
            assertTrue(cartRepo.getCartSnapshot(guestC).isEmpty())
            assertEquals("", vm.note.value)
            assertEquals(1, vm.quantity.value)

            jDetail.cancel()
            jSync.cancel()
            jBadge.cancel()
        }

    @Test
    fun task415_oneTimeInitialOwnerReadDelay_unifiedSingleVerificationNeverExposesBadgeOrDraft_andBRecoversCleanly() =
        runTest(mainDispatcherRule.testDispatcher) {
            val pizza = TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L)
            val foodRepo =
                FakeFoodRepository().apply {
                    emitCategories(DataStreamState.Success(listOf(TestMenuFixtures.category())))
                    emitFoods(DataStreamState.Success(listOf(pizza)))
                    emitStoreSettings(DataStreamState.Success(TestMenuFixtures.storeSettings()))
                    emitMenuSyncState(MenuSyncState.Verified(1L))
                }
            val backingCart = FakeCartRepository()
            val guestA = backingCart.setActiveGuestDirect("t415_read_delay_a")
            backingCart.seedItem(guestA, pizza, quantity = 2, note = "A")

            val hitFirstRead = CompletableDeferred<Unit>()
            val releaseFirstRead = CompletableDeferred<Unit>()
            var reads = 0
            var subscriptions = 0
            val gatedCart =
                object : CartRepository by backingCart {
                    override fun observeActiveGuestOwner() =
                        kotlinx.coroutines.flow.flow {
                            subscriptions++
                            backingCart.observeActiveGuestOwner().collect { emit(it) }
                        }

                    override suspend fun getActiveGuestOwner(): CartOwner.Guest? {
                        if (++reads == 1) {
                            hitFirstRead.complete(Unit)
                            releaseFirstRead.await()
                        }
                        return backingCart.getActiveGuestOwner()
                    }
                }
            val handle = SavedStateHandle(mapOf(Screen.Detail.ARG_FOOD_ID to pizza.id))
            val vm = createDetailViewModel(foodRepo, handle, gatedCart)
            val badgeHistory = mutableListOf<Int>()
            val events = mutableListOf<FoodDetailEvent>()
            val jDetail =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.foodDetailState.collect {}
                }
            val jSync =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.menuSyncState.collect {}
                }
            val jBadge =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.cartBadgeCount.collect { badgeHistory.add(it) }
                }
            val jEvents =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.events.collect { events.add(it) }
                }
            runCurrent()

            // Exactly 1 owner verification read and 1 Room listener (NO split verification!)
            assertTrue(hitFirstRead.isCompleted)
            assertEquals(1, reads)
            assertEquals(1, subscriptions)
            assertEquals(0, vm.cartBadgeCount.value)
            assertFalse(vm.isCartSessionError.value)
            assertFalse(vm.isDraftSessionReady.value)
            assertFalse(vm.canAddCurrentFoodToCart())

            // Direct edits & add while first owner read is delayed are rejected cleanly
            vm.updateNote("PRIVATE_A_READ")
            vm.incrementQuantity()
            assertEquals("", vm.note.value)
            assertEquals(1, vm.quantity.value)
            assertEquals("", handle.get<String>(FoodDetailViewModel.KEY_NOTE))
            assertEquals(1, handle.get<Int>(FoodDetailViewModel.KEY_QUANTITY))
            assertNull(handle.get<String>(FoodDetailViewModel.KEY_DRAFT_OWNER_KEY))

            // Switch A -> B while first read is STILL delayed: badge stays 0, note empty, qty 1
            val guestB = backingCart.setActiveGuestDirect("t415_read_delay_b")
            backingCart.seedItem(guestB, pizza, quantity = 1, note = "B")
            runCurrent()
            assertEquals(1, reads)
            assertEquals(1, subscriptions)
            assertEquals(0, vm.cartBadgeCount.value)
            assertEquals("", vm.note.value)
            assertEquals(1, vm.quantity.value)
            assertFalse(badgeHistory.contains(2))

            vm.requestAddToCart()
            runCurrent()
            assertTrue(events.isEmpty())
            assertEquals(
                listOf("B" to 1),
                backingCart.getCartSnapshot(guestB).map { it.note to it.quantity },
            )

            // Release first read -> transitions cleanly to Confirmed(B), badge=1, editable
            releaseFirstRead.complete(Unit)
            runCurrent()
            assertEquals(1, subscriptions)
            assertEquals(1, vm.cartBadgeCount.value)
            assertTrue(vm.isDraftSessionReady.value)
            assertTrue(vm.canAddCurrentFoodToCart())
            assertEquals("", vm.note.value)
            assertEquals(1, vm.quantity.value)
            assertEquals(
                guestB.storageKey,
                handle.get<String>(FoodDetailViewModel.KEY_DRAFT_OWNER_KEY),
            )

            // B edits and adds cleanly once
            vm.updateNote("B_VALID")
            vm.requestAddToCart()
            runCurrent()
            assertEquals(
                listOf("B" to 1, "B_VALID" to 1),
                backingCart.getCartSnapshot(guestB).map { it.note to it.quantity },
            )
            assertEquals(1, events.size)

            jDetail.cancel()
            jSync.cancel()
            jBadge.cancel()
            jEvents.cancel()
        }

    @Test
    fun task415_oneTimeInitialOwnerReadError_unifiedReadErrorNoSplitReads_recoversOnRetryAndDistinguishesConfirmedNull() =
        runTest(mainDispatcherRule.testDispatcher) {
            val pizza = TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L)
            val foodRepo =
                FakeFoodRepository().apply {
                    emitCategories(DataStreamState.Success(listOf(TestMenuFixtures.category())))
                    emitFoods(DataStreamState.Success(listOf(pizza)))
                    emitStoreSettings(DataStreamState.Success(TestMenuFixtures.storeSettings()))
                    emitMenuSyncState(MenuSyncState.Verified(1L))
                }
            val backingCart = FakeCartRepository()
            val guestA = backingCart.setActiveGuestDirect("t415_read_err_a")
            backingCart.seedItem(guestA, pizza, quantity = 2, note = "A")

            var reads = 0
            var subscriptions = 0
            var startNewSessionCalls = 0
            val transientCart =
                object : CartRepository by backingCart {
                    override fun observeActiveGuestOwner() =
                        kotlinx.coroutines.flow.flow {
                            subscriptions++
                            backingCart.observeActiveGuestOwner().collect { emit(it) }
                        }

                    override suspend fun getActiveGuestOwner(): CartOwner.Guest? {
                        if (++reads == 1) {
                            error("one transient owner read failure")
                        }
                        return backingCart.getActiveGuestOwner()
                    }

                    override suspend fun startNewGuestSession(clearPreviousItems: Boolean) =
                        backingCart.startNewGuestSession(clearPreviousItems).also {
                            startNewSessionCalls++
                        }
                }
            val handle = SavedStateHandle(mapOf(Screen.Detail.ARG_FOOD_ID to pizza.id))
            val vm = createDetailViewModel(foodRepo, handle, transientCart)
            val events = mutableListOf<FoodDetailEvent>()
            val jDetail =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.foodDetailState.collect {}
                }
            val jSync =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.menuSyncState.collect {}
                }
            val jBadge =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.cartBadgeCount.collect {}
                }
            val jEvents =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.events.collect { events.add(it) }
                }
            runCurrent()

            // Single failed verification puts BOTH draft & badge into unified ReadError (badge=0!)
            assertEquals(1, reads)
            assertEquals(1, subscriptions)
            assertEquals(0, startNewSessionCalls)
            assertTrue(vm.isCartSessionError.value)
            assertFalse(vm.isDraftSessionReady.value)
            assertFalse(vm.canAddCurrentFoodToCart())
            assertEquals(0, vm.cartBadgeCount.value)

            vm.updateNote("PRIVATE_A_READ_ERR")
            vm.incrementQuantity()
            assertEquals("", vm.note.value)
            assertEquals(1, vm.quantity.value)
            assertNull(handle.get<String>(FoodDetailViewModel.KEY_DRAFT_OWNER_KEY))

            // Switch A -> B while still in ReadError: badge remains 0, no draft visible, add
            // blocked
            val guestB = backingCart.setActiveGuestDirect("t415_read_err_b")
            backingCart.seedItem(guestB, pizza, quantity = 1, note = "B")
            runCurrent()
            assertEquals(1, reads)
            assertEquals(0, vm.cartBadgeCount.value)
            assertEquals("", vm.note.value)
            assertEquals(1, vm.quantity.value)

            vm.requestAddToCart()
            runCurrent()
            assertEquals(
                AddToCartNotice.Resource(R.string.detail_cart_storage_error),
                vm.addToCartNotice.value,
            )
            assertTrue(events.isEmpty())
            assertEquals(
                listOf("B" to 1),
                backingCart.getCartSnapshot(guestB).map { it.note to it.quantity },
            )

            // Retry recovers B cleanly with exactly 2 reads & 2 subscriptions (no auto-write!)
            vm.retryCartSession()
            runCurrent()
            assertEquals(2, reads)
            assertEquals(2, subscriptions)
            assertEquals(0, startNewSessionCalls)
            assertFalse(vm.isCartSessionError.value)
            assertTrue(vm.isDraftSessionReady.value)
            assertTrue(vm.canAddCurrentFoodToCart())
            assertEquals(1, vm.cartBadgeCount.value)
            assertEquals("", vm.note.value)
            assertEquals(1, vm.quantity.value)
            assertTrue(events.isEmpty())
            assertEquals(
                listOf("B" to 1),
                backingCart.getCartSnapshot(guestB).map { it.note to it.quantity },
            )

            // B adds B_VALID cleanly once
            vm.updateNote("B_VALID")
            vm.requestAddToCart()
            runCurrent()
            assertEquals(
                listOf("B" to 1, "B_VALID" to 1),
                backingCart.getCartSnapshot(guestB).map { it.note to it.quantity },
            )
            assertEquals(1, events.size)

            // Verify Confirmed(null) is distinct from Pending: ending session keeps editing enabled
            // and allows atomic first-guest creation!
            backingCart.endGuestSession(guestB, clearItems = true)
            runCurrent()
            assertFalse(vm.isCartSessionError.value)
            assertTrue(vm.isDraftSessionReady.value)
            assertTrue(vm.canAddCurrentFoodToCart())
            assertEquals(0, vm.cartBadgeCount.value)
            assertEquals("", vm.note.value)
            assertEquals(1, vm.quantity.value)
            assertEquals(
                FoodDetailViewModel.OWNER_NONE_MARKER,
                handle.get<String>(FoodDetailViewModel.KEY_DRAFT_OWNER_KEY),
            )

            vm.updateNote("NEW_FIRST_GUEST")
            vm.incrementQuantity()
            assertEquals("NEW_FIRST_GUEST", vm.note.value)
            assertEquals(2, vm.quantity.value)
            vm.requestAddToCart()
            runCurrent()
            val created = backingCart.getActiveGuestOwner()!!
            assertEquals(
                listOf("NEW_FIRST_GUEST" to 2),
                backingCart.getCartSnapshot(created).map { it.note to it.quantity },
            )
            assertEquals(2, vm.cartBadgeCount.value)
            assertEquals(2, events.size)

            jDetail.cancel()
            jSync.cancel()
            jBadge.cancel()
            jEvents.cancel()
        }

    @Test
    fun task415_backgroundForegroundResumeAndProcessDeath_hidesDraftDuringReverify_restoresSameOwner_dropsSwitchedOwner() =
        runTest(mainDispatcherRule.testDispatcher) {
            val pizza = TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L)
            val foodRepo =
                FakeFoodRepository().apply {
                    emitCategories(DataStreamState.Success(listOf(TestMenuFixtures.category())))
                    emitFoods(DataStreamState.Success(listOf(pizza)))
                    emitStoreSettings(DataStreamState.Success(TestMenuFixtures.storeSettings()))
                    emitMenuSyncState(MenuSyncState.Verified(1L))
                }
            val backingCart = FakeCartRepository()
            val guestA = backingCart.setActiveGuestDirect("t415_bg_a")
            backingCart.seedItem(guestA, pizza, quantity = 2, note = "A")

            var delayNextRead = false
            var failNextRead = false
            var readGate = CompletableDeferred<Unit>()
            val controlledCart =
                object : CartRepository by backingCart {
                    override suspend fun getActiveGuestOwner(): CartOwner.Guest? {
                        if (failNextRead) {
                            failNextRead = false
                            error("Transient read failure on resume")
                        }
                        if (delayNextRead) {
                            delayNextRead = false
                            readGate.await()
                        }
                        return backingCart.getActiveGuestOwner()
                    }
                }
            val sharedObserver =
                ObserveActiveGuestCartUseCase(
                    cartRepository = controlledCart,
                    calculateCartTotalUseCase = CalculateCartTotalUseCase(),
                    applicationScope = backgroundScope,
                    stopTimeoutMillis = 5_000L,
                )
            val handle = SavedStateHandle(mapOf(Screen.Detail.ARG_FOOD_ID to pizza.id))
            val vm = createDetailViewModel(foodRepo, handle, controlledCart, sharedObserver)
            val jDetail =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.foodDetailState.collect {}
                }
            val jSync =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.menuSyncState.collect {}
                }
            val jBadge1 =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.cartBadgeCount.collect {}
                }
            runCurrent()
            assertEquals(2, vm.cartBadgeCount.value)
            assertTrue(vm.isDraftSessionReady.value)

            // Guest A enters private draft
            vm.updateNote("PRIVATE_A_BG")
            vm.incrementQuantity()
            assertEquals("PRIVATE_A_BG", vm.note.value)
            assertEquals(2, vm.quantity.value)

            // 1. Background -> Foreground with SAME Guest A and delayed resume read:
            //    Draft is hidden while Pending, then restored intact once A is confirmed!
            jBadge1.cancel()
            assertEquals(0, vm.cartBadgeCount.value)
            assertEquals("", vm.note.value)
            assertEquals(1, vm.quantity.value)
            assertFalse(vm.isDraftSessionReady.value)

            delayNextRead = true
            readGate = CompletableDeferred()
            val jBadge2 =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.cartBadgeCount.collect {}
                }
            runCurrent()
            assertEquals(0, vm.cartBadgeCount.value)
            assertEquals("", vm.note.value)
            assertEquals(1, vm.quantity.value)
            assertFalse(vm.isDraftSessionReady.value)

            readGate.complete(Unit)
            runCurrent()
            assertEquals(2, vm.cartBadgeCount.value)
            assertTrue(vm.isDraftSessionReady.value)
            assertEquals("PRIVATE_A_BG", vm.note.value)
            assertEquals(2, vm.quantity.value)

            // Snapshot SavedStateHandle for process-death test below
            val processDeathSnapshotA =
                SavedStateHandle(handle.keys().associateWith { handle.get<Any>(it) })

            // 2. Background -> Switch A -> B with EQUAL BADGE (2 == 2) -> Resume with delayed read:
            //    ZERO frames expose PRIVATE_A_BG or qty=2; once B confirms, SavedStateHandle
            // scrubbed!
            jBadge2.cancel()
            val guestB = backingCart.setActiveGuestDirect("t415_bg_b")
            backingCart.seedItem(guestB, pizza, quantity = 2, note = "B_SAME_BADGE")
            delayNextRead = true
            readGate = CompletableDeferred()
            val seenNotesOnResume = mutableListOf<String>()
            val jNoteTrace =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.note.collect { seenNotesOnResume.add(it) }
                }
            val jBadge3 =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.cartBadgeCount.collect {}
                }
            runCurrent()
            assertEquals(0, vm.cartBadgeCount.value)
            assertEquals("", vm.note.value)
            assertEquals(1, vm.quantity.value)
            assertFalse(vm.isDraftSessionReady.value)

            readGate.complete(Unit)
            runCurrent()
            assertEquals(2, vm.cartBadgeCount.value)
            assertTrue(vm.isDraftSessionReady.value)
            assertEquals("", vm.note.value)
            assertEquals(1, vm.quantity.value)
            assertEquals("", handle.get<String>(FoodDetailViewModel.KEY_NOTE))
            assertEquals(1, handle.get<Int>(FoodDetailViewModel.KEY_QUANTITY))
            assertEquals(
                guestB.storageKey,
                handle.get<String>(FoodDetailViewModel.KEY_DRAFT_OWNER_KEY),
            )
            assertTrue(seenNotesOnResume.none { it.contains("PRIVATE_A") })

            // 3. Process death restore when B is active and first read fails -> scrubbed
            // immediately!
            failNextRead = true
            val recreatedHandle =
                SavedStateHandle(
                    processDeathSnapshotA.keys().associateWith {
                        processDeathSnapshotA.get<Any>(it)
                    }
                )
            val recreatedVm =
                createDetailViewModel(foodRepo, recreatedHandle, controlledCart, sharedObserver)
            val jRecBadge =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    recreatedVm.cartBadgeCount.collect {}
                }
            runCurrent()
            assertTrue(recreatedVm.isCartSessionError.value)
            assertFalse(recreatedVm.isDraftSessionReady.value)
            assertEquals("", recreatedVm.note.value)
            assertEquals(1, recreatedVm.quantity.value)
            assertEquals("", recreatedHandle.get<String>(FoodDetailViewModel.KEY_NOTE))
            assertEquals(1, recreatedHandle.get<Int>(FoodDetailViewModel.KEY_QUANTITY))
            assertNull(recreatedHandle.get<String>(FoodDetailViewModel.KEY_DRAFT_OWNER_KEY))

            recreatedVm.retryCartSession()
            runCurrent()
            assertFalse(recreatedVm.isCartSessionError.value)
            assertTrue(recreatedVm.isDraftSessionReady.value)
            assertEquals(2, recreatedVm.cartBadgeCount.value)
            assertEquals("", recreatedVm.note.value)
            assertEquals(1, recreatedVm.quantity.value)

            jDetail.cancel()
            jSync.cancel()
            jNoteTrace.cancel()
            jBadge3.cancel()
            jRecBadge.cancel()
        }
}
