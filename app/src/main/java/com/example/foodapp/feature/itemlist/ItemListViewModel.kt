package com.example.foodapp.feature.itemlist

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.foodapp.R
import com.example.foodapp.core.navigation.Screen
import com.example.foodapp.core.ui.UiState
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.Food
import com.example.foodapp.domain.model.MenuFilters
import com.example.foodapp.domain.model.MenuSyncState
import com.example.foodapp.domain.repository.FoodRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

@HiltViewModel
class ItemListViewModel
@Inject
constructor(private val foodRepository: FoodRepository, savedStateHandle: SavedStateHandle) :
    ViewModel() {

    private val selectedCategoryId =
        MutableStateFlow(savedStateHandle.get<String>(Screen.Items.ARG_ID)?.trim().orEmpty())

    val menuSyncState: StateFlow<MenuSyncState> =
        foodRepository.menuSyncState.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = foodRepository.menuSyncState.value,
        )

    val categoryTitle: StateFlow<String?> =
        combine(selectedCategoryId, foodRepository.categoriesState) { categoryId, categoriesStream
                ->
                if (categoryId.isBlank()) return@combine null
                val categories =
                    (categoriesStream as? DataStreamState.Success)?.data ?: return@combine null
                categories.firstOrNull { it.id == categoryId }?.name
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = null,
            )

    val uiState: StateFlow<UiState<List<Food>>> =
        combine(selectedCategoryId, foodRepository.categoriesState, foodRepository.foodsState) {
                categoryId,
                categoriesStream,
                foodsStream ->
                when {
                    categoryId.isBlank() -> UiState.Empty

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
                        val items =
                            MenuFilters.foodsByCategory(
                                foods = foodsStream.data,
                                categories = categoriesStream.data,
                                categoryId = categoryId,
                            )
                        if (items.isEmpty()) UiState.Empty else UiState.Success(items)
                    }

                    else -> UiState.Loading
                }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = UiState.Loading,
            )

    fun loadCategory(categoryId: String) {
        val clean = categoryId.trim()
        if (clean.isBlank() || selectedCategoryId.value == clean) return
        selectedCategoryId.value = clean
    }

    fun retry() {
        val foodsFailed = foodRepository.foodsState.value is DataStreamState.Error
        val categoriesFailed = foodRepository.categoriesState.value is DataStreamState.Error
        when {
            foodsFailed && categoriesFailed -> foodRepository.retryMenuSync()
            foodsFailed -> foodRepository.retryFoods()
            categoriesFailed -> foodRepository.retryCategories()
            else -> foodRepository.retryMenuSync()
        }
    }

    fun retryMenuSync() {
        foodRepository.retryMenuSync()
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
