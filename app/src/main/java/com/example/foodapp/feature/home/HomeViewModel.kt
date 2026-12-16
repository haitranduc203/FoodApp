package com.example.foodapp.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.foodapp.R
import com.example.foodapp.core.ui.StoreSettingsUiState
import com.example.foodapp.core.ui.UiState
import com.example.foodapp.core.ui.toStoreSettingsUiState
import com.example.foodapp.domain.model.Category
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.Food
import com.example.foodapp.domain.model.MenuFilters
import com.example.foodapp.domain.model.MenuSyncState
import com.example.foodapp.domain.repository.FoodRepository
import com.example.foodapp.domain.usecase.ObserveActiveGuestCartUseCase
import com.example.foodapp.domain.usecase.stateInResettingOnStop
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

@HiltViewModel
class HomeViewModel
@Inject
constructor(
    private val foodRepository: FoodRepository,
    observeActiveGuestCartUseCase: ObserveActiveGuestCartUseCase,
) : ViewModel() {

    val cartBadgeCount: StateFlow<Int> =
        observeActiveGuestCartUseCase
            .observeCartStateVerifiedOnStart()
            .map { it.badgeQuantity }
            .stateInResettingOnStop(
                scope = viewModelScope,
                stopTimeoutMillis = STOP_TIMEOUT_MILLIS,
                initialValue = 0,
            )

    val storeSettingsState: StateFlow<StoreSettingsUiState> =
        foodRepository.storeSettingsState
            .toStoreSettingsUiState { foodRepository.lastKnownStoreSettings?.isAcceptingOrders }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = StoreSettingsUiState.Loading,
            )

    val menuSyncState: StateFlow<MenuSyncState> =
        foodRepository.menuSyncState.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = foodRepository.menuSyncState.value,
        )

    val categoriesState: StateFlow<UiState<List<Category>>> =
        foodRepository.categoriesState
            .map { state ->
                when (state) {
                    is DataStreamState.Loading -> UiState.Loading
                    is DataStreamState.Error -> UiState.Error(R.string.error_load_categories)
                    is DataStreamState.Success -> {
                        if (state.data.isEmpty()) UiState.Empty else UiState.Success(state.data)
                    }
                }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = UiState.Loading,
            )

    val featuredFoodsState: StateFlow<UiState<List<Food>>> =
        combine(foodRepository.categoriesState, foodRepository.foodsState) {
                categoriesStream,
                foodsStream ->
                when {
                    foodsStream is DataStreamState.Error ||
                        categoriesStream is DataStreamState.Error -> {
                        UiState.Error(R.string.error_load_foods)
                    }

                    foodsStream is DataStreamState.Loading ||
                        categoriesStream is DataStreamState.Loading -> {
                        UiState.Loading
                    }

                    foodsStream is DataStreamState.Success &&
                        categoriesStream is DataStreamState.Success -> {
                        val featured =
                            MenuFilters.featuredFoods(
                                foods = foodsStream.data,
                                categories = categoriesStream.data,
                            )
                        if (featured.isEmpty()) UiState.Empty else UiState.Success(featured)
                    }

                    else -> UiState.Loading
                }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = UiState.Loading,
            )

    fun retryCategories() {
        foodRepository.retryCategories()
    }

    fun retryFeaturedFoods() {
        val foodsFailed = foodRepository.foodsState.value is DataStreamState.Error
        val categoriesFailed = foodRepository.categoriesState.value is DataStreamState.Error
        when {
            foodsFailed && categoriesFailed -> foodRepository.retryMenuSync()
            foodsFailed -> foodRepository.retryFoods()
            categoriesFailed -> foodRepository.retryCategories()
            else -> foodRepository.retryFoods()
        }
    }

    fun retryStoreSettings() {
        foodRepository.retryStoreSettings()
    }

    fun retryMenuSync() {
        foodRepository.retryMenuSync()
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
