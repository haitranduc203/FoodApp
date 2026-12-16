package com.example.foodapp.feature.home

import com.example.foodapp.R
import com.example.foodapp.core.ui.StoreSettingsUiState
import com.example.foodapp.core.ui.UiState
import com.example.foodapp.data.mapper.SchemaMappingException
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.usecase.CalculateCartTotalUseCase
import com.example.foodapp.domain.usecase.CartBadgeFormatter
import com.example.foodapp.domain.usecase.ObserveActiveGuestCartUseCase
import com.example.foodapp.testutil.FakeCartRepository
import com.example.foodapp.testutil.FakeFoodRepository
import com.example.foodapp.testutil.MainDispatcherRule
import com.example.foodapp.testutil.TestMenuFixtures
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest {

    @get:Rule val mainDispatcherRule = MainDispatcherRule()

    private fun TestScope.createHomeViewModel(
        foodRepository: FakeFoodRepository,
        cartRepository: FakeCartRepository = FakeCartRepository(),
    ): HomeViewModel {
        val observer =
            ObserveActiveGuestCartUseCase(
                cartRepository = cartRepository,
                calculateCartTotalUseCase = CalculateCartTotalUseCase(),
                applicationScope = backgroundScope,
                stopTimeoutMillis = 0L,
            )
        return HomeViewModel(foodRepository, observer)
    }

    @Test
    fun categoriesFeaturedFoodsAndStoreSettings_transitionFromLoadingToSuccessWithLocalFiltering() =
        runTest {
            val repository = FakeFoodRepository()
            val viewModel = createHomeViewModel(repository)

            val job1 =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    viewModel.categoriesState.collect {}
                }
            val job2 =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    viewModel.featuredFoodsState.collect {}
                }
            val job3 =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    viewModel.storeSettingsState.collect {}
                }
            advanceUntilIdle()

            assertEquals(UiState.Loading, viewModel.categoriesState.value)
            assertEquals(UiState.Loading, viewModel.featuredFoodsState.value)
            assertEquals(StoreSettingsUiState.Loading, viewModel.storeSettingsState.value)

            val categories =
                listOf(
                    TestMenuFixtures.category(id = "cat_001", name = "Pizza"),
                    TestMenuFixtures.category(id = "cat_002", name = "Burger"),
                )
            val featuredActive =
                TestMenuFixtures.food(
                    id = "food_001",
                    categoryId = "cat_001",
                    isActive = true,
                    isAvailable = true,
                    isFeatured = true,
                )
            val outOfStockFeatured =
                TestMenuFixtures.food(
                    id = "food_002",
                    categoryId = "cat_001",
                    isActive = true,
                    isAvailable = false,
                    isFeatured = true,
                )
            val hiddenFeatured =
                TestMenuFixtures.food(
                    id = "food_027",
                    categoryId = "cat_002",
                    isActive = false,
                    isAvailable = true,
                    isFeatured = true,
                )
            val nonFeatured =
                TestMenuFixtures.food(
                    id = "food_003",
                    categoryId = "cat_002",
                    isActive = true,
                    isAvailable = true,
                    isFeatured = false,
                )
            val settings = TestMenuFixtures.storeSettings()

            repository.emitCategories(DataStreamState.Success(categories))
            repository.emitFoods(
                DataStreamState.Success(
                    listOf(featuredActive, outOfStockFeatured, hiddenFeatured, nonFeatured)
                )
            )
            repository.emitStoreSettings(DataStreamState.Success(settings))
            advanceUntilIdle()

            assertEquals(UiState.Success(categories), viewModel.categoriesState.value)
            assertEquals(
                UiState.Success(listOf(featuredActive)),
                viewModel.featuredFoodsState.value,
            )
            assertEquals(StoreSettingsUiState.Success(settings), viewModel.storeSettingsState.value)

            job1.cancel()
            job2.cancel()
            job3.cancel()
        }

    @Test
    fun categoriesFeaturedFoodsAndStoreSettings_emitDistinctEmptyStates() = runTest {
        val repository =
            FakeFoodRepository().apply {
                emitCategories(DataStreamState.Success(emptyList()))
                emitFoods(DataStreamState.Success(emptyList()))
                emitStoreSettings(DataStreamState.Success(null))
            }
        val viewModel = createHomeViewModel(repository)

        val job1 =
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                viewModel.categoriesState.collect {}
            }
        val job2 =
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                viewModel.featuredFoodsState.collect {}
            }
        val job3 =
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                viewModel.storeSettingsState.collect {}
            }
        advanceUntilIdle()

        assertEquals(UiState.Empty, viewModel.categoriesState.value)
        assertEquals(UiState.Empty, viewModel.featuredFoodsState.value)
        assertEquals(StoreSettingsUiState.Empty, viewModel.storeSettingsState.value)
        job1.cancel()
        job2.cancel()
        job3.cancel()
    }

    @Test
    fun errorStates_useResourceMessagesAndRetryIndependently() = runTest {
        val expectedCategory = TestMenuFixtures.category(id = "cat_001", name = "Pizza")
        val expectedFood =
            TestMenuFixtures.food(id = "food_001", categoryId = "cat_001", isFeatured = true)
        val repository =
            FakeFoodRepository().apply {
                emitCategories(
                    DataStreamState.Error(IllegalStateException("Permission denied at /Category"))
                )
                emitFoods(
                    DataStreamState.Error(RuntimeException("ClassMapper: No setter for Price"))
                )
                emitStoreSettings(
                    DataStreamState.Error(SchemaMappingException("Invalid /StoreSettings"))
                )
                onRetryCategories = {
                    emitCategories(DataStreamState.Success(listOf(expectedCategory)))
                }
                onRetryFoods = { emitFoods(DataStreamState.Success(listOf(expectedFood))) }
            }
        val viewModel = createHomeViewModel(repository)

        val job1 =
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                viewModel.categoriesState.collect {}
            }
        val job2 =
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                viewModel.featuredFoodsState.collect {}
            }
        val job3 =
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                viewModel.storeSettingsState.collect {}
            }
        advanceUntilIdle()

        assertEquals(UiState.Error(R.string.error_load_categories), viewModel.categoriesState.value)
        assertEquals(UiState.Error(R.string.error_load_foods), viewModel.featuredFoodsState.value)
        assertEquals(
            StoreSettingsUiState.Error(
                messageResId = R.string.error_load_store_settings,
                lastKnownAcceptingOrders = null,
            ),
            viewModel.storeSettingsState.value,
        )

        viewModel.retryCategories()
        advanceUntilIdle()
        assertEquals(1, repository.categoriesRetryCount)
        assertEquals(0, repository.foodsRetryCount)
        assertEquals(0, repository.storeSettingsRetryCount)
        assertEquals(UiState.Success(listOf(expectedCategory)), viewModel.categoriesState.value)
        assertEquals(UiState.Error(R.string.error_load_foods), viewModel.featuredFoodsState.value)

        viewModel.retryFeaturedFoods()
        advanceUntilIdle()
        assertEquals(1, repository.foodsRetryCount)
        assertEquals(0, repository.storeSettingsRetryCount)
        assertEquals(UiState.Success(listOf(expectedFood)), viewModel.featuredFoodsState.value)

        job1.cancel()
        job2.cancel()
        job3.cancel()
    }

    @Test
    fun p302_storeSettingsFalseToErrorToFalseToTrue_keepsMenuVisiblePreservesStalePausedAndRetriesOnlyStoreSettings() =
        runTest {
            val categories = listOf(TestMenuFixtures.category(id = "cat_001", name = "Pizza"))
            val featured =
                listOf(
                    TestMenuFixtures.food(
                        id = "food_001",
                        categoryId = "cat_001",
                        isFeatured = true,
                    )
                )
            val pausedSettings = TestMenuFixtures.storeSettings(isAcceptingOrders = false)
            val openSettings = TestMenuFixtures.storeSettings(isAcceptingOrders = true)

            val repository =
                FakeFoodRepository().apply {
                    emitCategories(DataStreamState.Success(categories))
                    emitFoods(DataStreamState.Success(featured))
                    emitStoreSettings(DataStreamState.Success(pausedSettings))
                    onRetryStoreSettings = {
                        emitStoreSettings(DataStreamState.Loading)
                        emitStoreSettings(DataStreamState.Success(pausedSettings))
                    }
                }
            val viewModel = createHomeViewModel(repository)

            val job1 =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    viewModel.categoriesState.collect {}
                }
            val job2 =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    viewModel.featuredFoodsState.collect {}
                }
            val job3 =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    viewModel.storeSettingsState.collect {}
                }
            advanceUntilIdle()

            // Step 1: Store paused (false)
            assertEquals(
                StoreSettingsUiState.Success(pausedSettings),
                viewModel.storeSettingsState.value,
            )

            // Step 2: StoreSettings corrupts ("oops") -> Error preserving
            // lastKnownAcceptingOrders=false, menu stays Success
            repository.emitStoreSettings(
                DataStreamState.Error(SchemaMappingException("shippingFeeVnd=oops"))
            )
            advanceUntilIdle()

            assertEquals(
                StoreSettingsUiState.Error(
                    messageResId = R.string.error_load_store_settings,
                    lastKnownAcceptingOrders = false,
                ),
                viewModel.storeSettingsState.value,
            )
            assertEquals(UiState.Success(categories), viewModel.categoriesState.value)
            assertEquals(UiState.Success(featured), viewModel.featuredFoodsState.value)

            // Step 3: Independent retry calls ONLY retryStoreSettings() -> recovers to false
            viewModel.retryStoreSettings()
            advanceUntilIdle()

            assertEquals(1, repository.storeSettingsRetryCount)
            assertEquals(0, repository.categoriesRetryCount)
            assertEquals(0, repository.foodsRetryCount)
            assertEquals(
                StoreSettingsUiState.Success(pausedSettings),
                viewModel.storeSettingsState.value,
            )

            // Step 4: Live reopen -> transitions cleanly to true
            repository.emitStoreSettings(DataStreamState.Success(openSettings))
            advanceUntilIdle()
            assertEquals(
                StoreSettingsUiState.Success(openSettings),
                viewModel.storeSettingsState.value,
            )

            job1.cancel()
            job2.cancel()
            job3.cancel()
        }

    @Test
    fun p301_sameHomeViewModel_resubscribeAfter5sTimeout_reflectsPausedWarningFromStoppedAndPreExistingErrors() =
        runTest {
            val openSettings = TestMenuFixtures.storeSettings(isAcceptingOrders = true)
            val pausedSettings = TestMenuFixtures.storeSettings(isAcceptingOrders = false)
            val repository =
                FakeFoodRepository().apply {
                    emitStoreSettings(DataStreamState.Success(openSettings))
                }
            val viewModel = createHomeViewModel(repository)

            // 1. Start on Home while store is accepting orders (true)
            val job1 =
                launch(UnconfinedTestDispatcher(testScheduler)) {
                    viewModel.storeSettingsState.collect {}
                }
            runCurrent()
            assertEquals(
                StoreSettingsUiState.Success(openSettings),
                viewModel.storeSettingsState.value,
            )

            // 2. Leave Home for >5000ms so WhileSubscribed stops upstream collection
            job1.cancel()
            advanceTimeBy(5_001L)
            runCurrent()

            // 3. While Home is inactive, store pauses (false) then StoreSettings errors ("oops")
            repository.emitStoreSettings(DataStreamState.Success(pausedSettings))
            repository.emitStoreSettings(
                DataStreamState.Error(SchemaMappingException("shippingFeeVnd=oops"))
            )

            // 4. Return to Home (SAME HomeViewModel instance) -> must show stale paused warning
            val job2 =
                launch(UnconfinedTestDispatcher(testScheduler)) {
                    viewModel.storeSettingsState.collect {}
                }
            runCurrent()
            assertEquals(
                StoreSettingsUiState.Error(
                    messageResId = R.string.error_load_store_settings,
                    lastKnownAcceptingOrders = false,
                ),
                viewModel.storeSettingsState.value,
            )

            // 5. Background Home for >5000ms while error ALREADY existed, then foreground again
            job2.cancel()
            advanceTimeBy(5_001L)
            runCurrent()

            val job3 =
                launch(UnconfinedTestDispatcher(testScheduler)) {
                    viewModel.storeSettingsState.collect {}
                }
            runCurrent()
            assertEquals(
                StoreSettingsUiState.Error(
                    messageResId = R.string.error_load_store_settings,
                    lastKnownAcceptingOrders = false,
                ),
                viewModel.storeSettingsState.value,
            )

            // Independent retry calls ONLY retryStoreSettings()
            viewModel.retryStoreSettings()
            runCurrent()
            assertEquals(1, repository.storeSettingsRetryCount)
            assertEquals(0, repository.categoriesRetryCount)
            assertEquals(0, repository.foodsRetryCount)

            job3.cancel()
        }

    @Test
    fun p301_sameHomeViewModel_resubscribeAfter5sTimeout_clearsStalePausedWhenReopenedOrEmptiedWhileStopped() =
        runTest {
            val pausedSettings = TestMenuFixtures.storeSettings(isAcceptingOrders = false)
            val openSettings = TestMenuFixtures.storeSettings(isAcceptingOrders = true)
            val repository =
                FakeFoodRepository().apply {
                    emitStoreSettings(DataStreamState.Success(pausedSettings))
                }
            val viewModel = createHomeViewModel(repository)

            // Start on Home with paused -> error
            val job1 =
                launch(UnconfinedTestDispatcher(testScheduler)) {
                    viewModel.storeSettingsState.collect {}
                }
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
                viewModel.storeSettingsState.value,
            )

            // Leave Home >5000ms; while inactive, store fixes & reopens (true) then errors again
            job1.cancel()
            advanceTimeBy(5_001L)
            runCurrent()
            repository.emitStoreSettings(DataStreamState.Success(openSettings))
            repository.emitStoreSettings(
                DataStreamState.Error(SchemaMappingException("shippingFeeVnd=bad"))
            )

            val job2 =
                launch(UnconfinedTestDispatcher(testScheduler)) {
                    viewModel.storeSettingsState.collect {}
                }
            runCurrent()
            assertEquals(
                StoreSettingsUiState.Error(
                    messageResId = R.string.error_load_store_settings,
                    lastKnownAcceptingOrders = true,
                ),
                viewModel.storeSettingsState.value,
            )

            // Leave Home >5000ms again; while inactive, StoreSettings becomes Empty (null) then
            // errors
            job2.cancel()
            advanceTimeBy(5_001L)
            runCurrent()
            repository.emitStoreSettings(DataStreamState.Success(null))
            repository.emitStoreSettings(
                DataStreamState.Error(SchemaMappingException("shippingFeeVnd=bad"))
            )

            val job3 =
                launch(UnconfinedTestDispatcher(testScheduler)) {
                    viewModel.storeSettingsState.collect {}
                }
            runCurrent()
            assertEquals(
                StoreSettingsUiState.Error(
                    messageResId = R.string.error_load_store_settings,
                    lastKnownAcceptingOrders = null,
                ),
                viewModel.storeSettingsState.value,
            )

            job3.cancel()
        }

    @Test
    fun p301_dualCategoryAndFoodsError_retryFeaturedFoodsCallsRetryMenuSyncOnce_andRecoversBothSections() =
        runTest {
            val cat = TestMenuFixtures.category(id = "cat_001", name = "Pizza")
            val featured =
                TestMenuFixtures.food(id = "food_001", categoryId = "cat_001", isFeatured = true)
            val repository =
                FakeFoodRepository().apply {
                    emitCategories(DataStreamState.Error(SchemaMappingException("Category=false")))
                    emitFoods(DataStreamState.Error(SchemaMappingException("Foods=invalid schema")))
                    emitStoreSettings(DataStreamState.Success(TestMenuFixtures.storeSettings()))
                }
            val viewModel = createHomeViewModel(repository)

            val job1 =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    viewModel.categoriesState.collect {}
                }
            val job2 =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    viewModel.featuredFoodsState.collect {}
                }
            advanceUntilIdle()

            assertEquals(
                UiState.Error(R.string.error_load_categories),
                viewModel.categoriesState.value,
            )
            assertEquals(
                UiState.Error(R.string.error_load_foods),
                viewModel.featuredFoodsState.value,
            )

            // Single retry on FeaturedFoods while both streams are in Error -> retryMenuSync() once
            viewModel.retryFeaturedFoods()
            advanceUntilIdle()
            assertEquals(1, repository.menuSyncRetryCount)
            assertEquals(0, repository.categoriesRetryCount)
            assertEquals(0, repository.foodsRetryCount)
            assertEquals(0, repository.storeSettingsRetryCount)

            // Subsequent recovery of both streams restores both Home sections without a 2nd tap
            repository.emitCategories(DataStreamState.Success(listOf(cat)))
            repository.emitFoods(DataStreamState.Success(listOf(featured)))
            advanceUntilIdle()

            assertEquals(UiState.Success(listOf(cat)), viewModel.categoriesState.value)
            assertEquals(UiState.Success(listOf(featured)), viewModel.featuredFoodsState.value)

            job1.cancel()
            job2.cancel()
        }

    @Test
    fun cartBadgeCount_tracksTotalQuantityFromRoom_formatsOver99_andClearsOnOwnerSwitch() =
        runTest(mainDispatcherRule.testDispatcher) {
            val foodRepo = FakeFoodRepository()
            val cartRepo = FakeCartRepository()
            val viewModel = createHomeViewModel(foodRepo, cartRepo)

            val badgeJob =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    viewModel.cartBadgeCount.collect {}
                }
            runCurrent()
            assertEquals(0, viewModel.cartBadgeCount.value)
            assertEquals(null, CartBadgeFormatter.formatBadgeText(viewModel.cartBadgeCount.value))

            val g1 = cartRepo.setActiveGuestDirect("home_guest_1")
            val pizza = TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L)
            cartRepo.seedItem(g1, pizza, quantity = 50, note = "A")
            cartRepo.seedItem(g1, pizza, quantity = 55, note = "B")
            runCurrent()

            // Total quantity = 105 (not line count 2), badge text caps at "99+"
            assertEquals(105, viewModel.cartBadgeCount.value)
            assertEquals("99+", CartBadgeFormatter.formatBadgeText(viewModel.cartBadgeCount.value))

            // Switching guest session clears old owner's badge immediately
            val g2 = cartRepo.setActiveGuestDirect("home_guest_2")
            cartRepo.seedItem(g2, pizza, quantity = 2, note = "")
            runCurrent()
            assertEquals(2, viewModel.cartBadgeCount.value)
            assertEquals("2", CartBadgeFormatter.formatBadgeText(viewModel.cartBadgeCount.value))

            badgeJob.cancel()
        }

    @Test
    fun p203_homeCartBadgeCount_afterTimeoutAndOwnerSwitch_neverReplaysOldGuestBadge() =
        runTest(mainDispatcherRule.testDispatcher) {
            val foodRepo = FakeFoodRepository()
            val cartRepo = FakeCartRepository()
            val gA = cartRepo.setActiveGuestDirect("home_a")
            val pizza = TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L)
            cartRepo.seedItem(gA, pizza, quantity = 7)

            val viewModel = createHomeViewModel(foodRepo, cartRepo)
            val j1 =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    viewModel.cartBadgeCount.collect {}
                }
            runCurrent()
            assertEquals(7, viewModel.cartBadgeCount.value)

            j1.cancel()
            runCurrent()
            advanceTimeBy(15_000L)
            runCurrent()

            val gB = cartRepo.setActiveGuestDirect("home_b")
            cartRepo.seedItem(gB, pizza, quantity = 1)
            runCurrent()

            assertEquals(0, viewModel.cartBadgeCount.first())
            val emissions = mutableListOf<Int>()
            val j2 =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    viewModel.cartBadgeCount.collect { emissions.add(it) }
                }
            runCurrent()
            assertFalse(emissions.contains(7))
            assertEquals(1, viewModel.cartBadgeCount.value)
            j2.cancel()
        }

    @Test
    fun task412_p301_homeBadge_beforeTimeoutWithoutRunCurrent_neverReplaysOldGuestBadge() =
        runTest(mainDispatcherRule.testDispatcher) {
            val foodRepo = FakeFoodRepository()
            val cartRepo = FakeCartRepository()
            val gA = cartRepo.setActiveGuestDirect("home_301_a")
            val pizza = TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L)
            cartRepo.seedItem(gA, pizza, quantity = 7)

            val sharedObserver =
                ObserveActiveGuestCartUseCase(
                    cartRepository = cartRepo,
                    calculateCartTotalUseCase = CalculateCartTotalUseCase(),
                    applicationScope = backgroundScope,
                    stopTimeoutMillis = 5_000L,
                )
            val viewModel = HomeViewModel(foodRepo, sharedObserver)
            val j1 =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    viewModel.cartBadgeCount.collect {}
                }
            runCurrent()
            assertEquals(7, viewModel.cartBadgeCount.value)

            j1.cancel()
            advanceTimeBy(1_000L)
            val gB = cartRepo.setActiveGuestDirect("home_301_b")
            cartRepo.seedItem(gB, pizza, quantity = 1)
            // Call first() immediately WITHOUT runCurrent()
            assertEquals(0, viewModel.cartBadgeCount.first())

            val emissions = mutableListOf<Int>()
            val j2 =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    viewModel.cartBadgeCount.collect { emissions.add(it) }
                }
            runCurrent()
            assertFalse(emissions.contains(7))
            assertEquals(1, viewModel.cartBadgeCount.value)
            j2.cancel()
        }
}
