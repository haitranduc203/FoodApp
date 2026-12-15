package com.example.foodapp.feature.itemlist

import androidx.lifecycle.SavedStateHandle
import com.example.foodapp.R
import com.example.foodapp.core.navigation.Screen
import com.example.foodapp.core.ui.UiState
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.testutil.FakeFoodRepository
import com.example.foodapp.testutil.MainDispatcherRule
import com.example.foodapp.testutil.TestMenuFixtures
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ItemListViewModelTest {

    @get:Rule val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun savedStateHandleCategoryId_filtersVisibleIncludingOutOfStockExcludingHiddenAndResolvesLiveTitle() =
        runTest {
            val repository = FakeFoodRepository()
            val viewModel =
                ItemListViewModel(
                    foodRepository = repository,
                    savedStateHandle = SavedStateHandle(mapOf(Screen.Items.ARG_ID to "cat_001")),
                )

            val job1 =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    viewModel.uiState.collect {}
                }
            val job2 =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    viewModel.categoryTitle.collect {}
                }
            advanceUntilIdle()
            assertEquals(UiState.Loading, viewModel.uiState.value)

            val categories =
                listOf(
                    TestMenuFixtures.category(id = "cat_001", name = "Pizza"),
                    TestMenuFixtures.category(id = "cat_002", name = "Burger"),
                )
            val availablePizza =
                TestMenuFixtures.food(
                    id = "food_001",
                    categoryId = "cat_001",
                    isActive = true,
                    isAvailable = true,
                )
            val outOfStockPizza =
                TestMenuFixtures.food(
                    id = "food_002",
                    categoryId = "cat_001",
                    isActive = true,
                    isAvailable = false,
                )
            val hiddenPizza =
                TestMenuFixtures.food(
                    id = "food_027",
                    categoryId = "cat_001",
                    isActive = false,
                    isAvailable = false,
                )
            val burger =
                TestMenuFixtures.food(
                    id = "food_009",
                    categoryId = "cat_002",
                    isActive = true,
                    isAvailable = true,
                )

            repository.emitCategories(DataStreamState.Success(categories))
            repository.emitFoods(
                DataStreamState.Success(
                    listOf(availablePizza, outOfStockPizza, hiddenPizza, burger)
                )
            )
            advanceUntilIdle()

            assertEquals("Pizza", viewModel.categoryTitle.value)
            assertEquals(
                UiState.Success(listOf(availablePizza, outOfStockPizza)),
                viewModel.uiState.value,
            )

            job1.cancel()
            job2.cancel()
        }

    @Test
    fun rapidCategorySwitch_immediatelyFiltersTargetCategoryWithoutStaleOverwrite() = runTest {
        val categories =
            listOf(
                TestMenuFixtures.category(id = "cat_001", name = "Pizza"),
                TestMenuFixtures.category(id = "cat_002", name = "Burger"),
            )
        val pizza = TestMenuFixtures.food(id = "food_001", categoryId = "cat_001")
        val burger =
            TestMenuFixtures.food(id = "food_009", categoryId = "cat_002", name = "Burger bò")
        val repository =
            FakeFoodRepository().apply {
                emitCategories(DataStreamState.Success(categories))
                emitFoods(DataStreamState.Success(listOf(pizza, burger)))
            }
        val viewModel =
            ItemListViewModel(
                foodRepository = repository,
                savedStateHandle = SavedStateHandle(mapOf(Screen.Items.ARG_ID to "cat_001")),
            )

        val job =
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                viewModel.uiState.collect {}
            }
        advanceUntilIdle()
        assertEquals(UiState.Success(listOf(pizza)), viewModel.uiState.value)

        viewModel.loadCategory("cat_002")
        advanceUntilIdle()
        assertEquals(UiState.Success(listOf(burger)), viewModel.uiState.value)

        viewModel.loadCategory("cat_009")
        advanceUntilIdle()
        assertEquals(UiState.Empty, viewModel.uiState.value)

        job.cancel()
    }

    @Test
    fun errorState_staysStableOnRepeatedLoadCategoryAndRetriesOncePerRetryCall() = runTest {
        val expected =
            listOf(
                TestMenuFixtures.food(id = "food_017", categoryId = "cat_003", name = "Gà rán giòn")
            )
        var failCount = 0
        val repository =
            FakeFoodRepository().apply {
                emitCategories(
                    DataStreamState.Success(
                        listOf(TestMenuFixtures.category(id = "cat_003", name = "Gà rán & Cánh gà"))
                    )
                )
                emitFoods(
                    DataStreamState.Error(
                        IllegalStateException("Firebase Database error: Permission denied")
                    )
                )
                onRetryFoods = {
                    failCount++
                    if (failCount >= 2) {
                        emitFoods(DataStreamState.Success(expected))
                    } else {
                        emitFoods(DataStreamState.Error(IllegalStateException("Still denied")))
                    }
                }
            }
        val viewModel =
            ItemListViewModel(
                foodRepository = repository,
                savedStateHandle = SavedStateHandle(mapOf(Screen.Items.ARG_ID to "cat_003")),
            )

        val job =
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                viewModel.uiState.collect {}
            }
        advanceUntilIdle()

        assertEquals(UiState.Error(R.string.error_load_foods), viewModel.uiState.value)
        assertEquals(0, repository.foodsRetryCount)

        // Repeated loadCategory for the same id must NOT auto-retry
        viewModel.loadCategory("cat_003")
        viewModel.loadCategory("cat_003")
        advanceUntilIdle()
        assertEquals(0, repository.foodsRetryCount)
        assertEquals(UiState.Error(R.string.error_load_foods), viewModel.uiState.value)

        // First Retry -> 1 attempt (still error)
        viewModel.retry()
        advanceUntilIdle()
        assertEquals(1, repository.foodsRetryCount)
        assertEquals(UiState.Error(R.string.error_load_foods), viewModel.uiState.value)

        // Second Retry -> recovers cleanly
        viewModel.retry()
        advanceUntilIdle()
        assertEquals(2, repository.foodsRetryCount)
        assertEquals(UiState.Success(expected), viewModel.uiState.value)
        job.cancel()
    }

    @Test
    fun p301_dualCategoryAndFoodsError_singleRetryCallsRetryMenuSyncOnce_andCategoryOnlyErrorCallsRetryCategories() =
        runTest {
            val cat = TestMenuFixtures.category(id = "cat_001", name = "Pizza")
            val pizza = TestMenuFixtures.food(id = "food_001", categoryId = "cat_001")
            val repository =
                FakeFoodRepository().apply {
                    emitCategories(DataStreamState.Error(IllegalStateException("Category=false")))
                    emitFoods(DataStreamState.Error(IllegalStateException("Foods=invalid schema")))
                }
            val viewModel =
                ItemListViewModel(
                    foodRepository = repository,
                    savedStateHandle = SavedStateHandle(mapOf(Screen.Items.ARG_ID to "cat_001")),
                )

            val job =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    viewModel.uiState.collect {}
                }
            advanceUntilIdle()
            assertEquals(UiState.Error(R.string.error_load_foods), viewModel.uiState.value)

            // Both failed -> single retry() must invoke retryMenuSync() ONCE (not split calls)
            viewModel.retry()
            advanceUntilIdle()
            assertEquals(1, repository.menuSyncRetryCount)
            assertEquals(0, repository.categoriesRetryCount)
            assertEquals(0, repository.foodsRetryCount)

            // Foods recovers first, then Category recovers -> UI returns to Success without 2nd tap
            repository.emitFoods(DataStreamState.Success(listOf(pizza)))
            advanceUntilIdle()
            assertEquals(UiState.Error(R.string.error_load_foods), viewModel.uiState.value)

            repository.emitCategories(DataStreamState.Success(listOf(cat)))
            advanceUntilIdle()
            assertEquals(UiState.Success(listOf(pizza)), viewModel.uiState.value)

            // Category-only failure -> retry() calls retryCategories() once
            repository.emitCategories(DataStreamState.Error(IllegalStateException("Category only")))
            advanceUntilIdle()
            viewModel.retry()
            advanceUntilIdle()
            assertEquals(1, repository.menuSyncRetryCount)
            assertEquals(1, repository.categoriesRetryCount)
            assertEquals(0, repository.foodsRetryCount)

            job.cancel()
        }
}
