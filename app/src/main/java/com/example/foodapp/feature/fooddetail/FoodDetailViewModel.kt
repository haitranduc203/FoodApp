package com.example.foodapp.feature.fooddetail

import androidx.annotation.StringRes
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.foodapp.R
import com.example.foodapp.core.navigation.Screen
import com.example.foodapp.core.ui.StoreSettingsUiState
import com.example.foodapp.core.ui.UiState
import com.example.foodapp.core.ui.toStoreSettingsUiState
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.Food
import com.example.foodapp.domain.model.FoodVerificationResult
import com.example.foodapp.domain.model.MenuFilters
import com.example.foodapp.domain.model.MenuSyncState
import com.example.foodapp.domain.repository.FoodRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface FoodDetailUiState {
    data object Loading : FoodDetailUiState

    data class Success(val food: Food) : FoodDetailUiState

    data object Unavailable : FoodDetailUiState

    data class Error(@get:StringRes @param:StringRes val messageResId: Int) : FoodDetailUiState
}

@HiltViewModel
class FoodDetailViewModel
@Inject
constructor(
    private val foodRepository: FoodRepository,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val _foodId =
        MutableStateFlow(savedStateHandle.get<String>(Screen.Detail.ARG_FOOD_ID)?.trim().orEmpty())
    val foodId: StateFlow<String> = _foodId.asStateFlow()

    private val _quantity =
        MutableStateFlow(
            (savedStateHandle.get<Int>(KEY_QUANTITY) ?: MIN_QUANTITY).coerceIn(
                MIN_QUANTITY,
                MAX_QUANTITY,
            )
        )
    val quantity: StateFlow<Int> = _quantity.asStateFlow()

    private val _isVerifyingAddToCart = MutableStateFlow(false)
    val isVerifyingAddToCart: StateFlow<Boolean> = _isVerifyingAddToCart.asStateFlow()

    private val _addToCartNoticeResId = MutableStateFlow<Int?>(null)
    val addToCartNoticeResId: StateFlow<Int?> = _addToCartNoticeResId.asStateFlow()

    val menuSyncState: StateFlow<MenuSyncState> =
        foodRepository.menuSyncState.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = foodRepository.menuSyncState.value,
        )

    val storeSettingsState: StateFlow<StoreSettingsUiState> =
        foodRepository.storeSettingsState
            .toStoreSettingsUiState { foodRepository.lastKnownStoreSettings?.isAcceptingOrders }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = StoreSettingsUiState.Loading,
            )

    val foodDetailState: StateFlow<FoodDetailUiState> =
        combine(
                _foodId,
                foodRepository.categoriesState,
                foodRepository.foodsState,
                menuSyncState,
            ) { currentFoodId, categoriesStream, foodsStream, _ ->
                when {
                    currentFoodId.isBlank() -> FoodDetailUiState.Unavailable

                    foodsStream is DataStreamState.Error ||
                        categoriesStream is DataStreamState.Error -> {
                        FoodDetailUiState.Error(R.string.error_load_food_detail)
                    }

                    foodsStream is DataStreamState.Loading ||
                        categoriesStream is DataStreamState.Loading -> {
                        FoodDetailUiState.Loading
                    }

                    foodsStream is DataStreamState.Success &&
                        categoriesStream is DataStreamState.Success -> {
                        val food =
                            MenuFilters.findVisibleFoodById(
                                foods = foodsStream.data,
                                categories = categoriesStream.data,
                                foodId = currentFoodId,
                            )
                        if (food == null) {
                            FoodDetailUiState.Unavailable
                        } else {
                            FoodDetailUiState.Success(food = food)
                        }
                    }

                    else -> FoodDetailUiState.Loading
                }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue =
                    if (_foodId.value.isBlank()) {
                        FoodDetailUiState.Unavailable
                    } else {
                        FoodDetailUiState.Loading
                    },
            )

    val recommendedFoodsState: StateFlow<UiState<List<Food>>> =
        combine(_foodId, foodRepository.categoriesState, foodRepository.foodsState) {
                currentFoodId,
                categoriesStream,
                foodsStream ->
                when {
                    foodsStream is DataStreamState.Error ||
                        categoriesStream is DataStreamState.Error -> {
                        UiState.Error(R.string.error_load_recommended_foods)
                    }

                    foodsStream is DataStreamState.Loading ||
                        categoriesStream is DataStreamState.Loading -> {
                        UiState.Loading
                    }

                    foodsStream is DataStreamState.Success &&
                        categoriesStream is DataStreamState.Success -> {
                        val currentFood =
                            MenuFilters.findVisibleFoodById(
                                foods = foodsStream.data,
                                categories = categoriesStream.data,
                                foodId = currentFoodId,
                            )
                        val recommended =
                            MenuFilters.recommendedFoodsFor(
                                foods = foodsStream.data,
                                categories = categoriesStream.data,
                                currentFoodId = currentFoodId,
                                currentCategoryId = currentFood?.categoryId,
                            )
                        if (recommended.isEmpty()) UiState.Empty else UiState.Success(recommended)
                    }

                    else -> UiState.Loading
                }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = UiState.Loading,
            )

    fun selectFoodId(nextFoodId: String) {
        val cleanId = nextFoodId.trim()
        if (cleanId.isBlank() || cleanId == _foodId.value) return
        _foodId.value = cleanId
        savedStateHandle[Screen.Detail.ARG_FOOD_ID] = cleanId
        _addToCartNoticeResId.value = null
        setQuantity(MIN_QUANTITY)
    }

    fun incrementQuantity() {
        val currentFood = (foodDetailState.value as? FoodDetailUiState.Success)?.food
        if (currentFood != null && !currentFood.canBeOrdered) return
        _addToCartNoticeResId.value = null
        setQuantity((_quantity.value + 1).coerceAtMost(MAX_QUANTITY))
    }

    fun decrementQuantity() {
        val currentFood = (foodDetailState.value as? FoodDetailUiState.Success)?.food
        if (currentFood != null && !currentFood.canBeOrdered) return
        _addToCartNoticeResId.value = null
        setQuantity((_quantity.value - 1).coerceAtLeast(MIN_QUANTITY))
    }

    fun currentOrderableFood(): Food? {
        if (menuSyncState.value !is MenuSyncState.Verified) return null
        if (_isVerifyingAddToCart.value) return null
        val currentState = foodDetailState.value as? FoodDetailUiState.Success ?: return null
        if (!currentState.food.canBeOrdered || _quantity.value < MIN_QUANTITY) return null
        return currentState.food
    }

    fun canAddCurrentFoodToCart(): Boolean = currentOrderableFood() != null

    /**
     * Verifies the currently displayed food item against the live RTDB server right before writing
     * to the cart.
     * - Deduplicates rapid taps while verification is in progress.
     * - Blocks immediately if menu sync is not currently verified (never queues or replays blocked
     *   taps once connectivity recovers).
     * - If the live price changed relative to what the user saw, updates UI state and requires an
     *   explicit second tap instead of silently writing the new or old price.
     */
    fun requestAddToCart(persistToCart: (Food, Int) -> Boolean, onAdded: () -> Unit = {}) {
        if (!_isVerifyingAddToCart.compareAndSet(false, true)) return

        val syncSnapshot = menuSyncState.value
        val displayedFood = (foodDetailState.value as? FoodDetailUiState.Success)?.food
        val requestedQuantity = _quantity.value

        if (syncSnapshot !is MenuSyncState.Verified) {
            _addToCartNoticeResId.value = R.string.detail_cart_blocked_unverified
            _isVerifyingAddToCart.value = false
            return
        }
        if (
            displayedFood == null || !displayedFood.canBeOrdered || requestedQuantity < MIN_QUANTITY
        ) {
            _addToCartNoticeResId.value = R.string.toast_item_unavailable
            _isVerifyingAddToCart.value = false
            return
        }

        _addToCartNoticeResId.value = null
        viewModelScope.launch {
            try {
                when (val result = foodRepository.verifyOrderableFoodForCart(displayedFood.id)) {
                    is FoodVerificationResult.Orderable -> {
                        if (_foodId.value != displayedFood.id) return@launch
                        if (result.food.priceVnd != displayedFood.priceVnd) {
                            _addToCartNoticeResId.value = R.string.detail_price_changed_notice
                            return@launch
                        }
                        if (!result.food.canBeOrdered) {
                            _addToCartNoticeResId.value = R.string.toast_item_unavailable
                            return@launch
                        }
                        val added = persistToCart(result.food, requestedQuantity)
                        if (added) {
                            _addToCartNoticeResId.value = null
                            onAdded()
                        }
                    }

                    is FoodVerificationResult.OutOfStock -> {
                        _addToCartNoticeResId.value = R.string.toast_item_unavailable
                    }

                    is FoodVerificationResult.Unavailable -> {
                        _addToCartNoticeResId.value = R.string.detail_food_unavailable
                    }

                    is FoodVerificationResult.Unverified -> {
                        _addToCartNoticeResId.value = R.string.detail_cart_blocked_unverified
                    }
                }
            } finally {
                _isVerifyingAddToCart.value = false
            }
        }
    }

    fun retryFoodDetail() {
        retryUpstreamStreams()
    }

    fun retryRecommendedFoods() {
        retryUpstreamStreams()
    }

    fun retryMenuSync() {
        _addToCartNoticeResId.value = null
        foodRepository.retryMenuSync()
    }

    fun retryStoreSettings() {
        foodRepository.retryStoreSettings()
    }

    private fun retryUpstreamStreams() {
        _addToCartNoticeResId.value = null
        val foodsFailed = foodRepository.foodsState.value is DataStreamState.Error
        val categoriesFailed = foodRepository.categoriesState.value is DataStreamState.Error
        when {
            foodsFailed && categoriesFailed -> foodRepository.retryMenuSync()
            foodsFailed -> foodRepository.retryFoods()
            categoriesFailed -> foodRepository.retryCategories()
            else -> foodRepository.retryMenuSync()
        }
    }

    private fun setQuantity(value: Int) {
        val clamped = value.coerceIn(MIN_QUANTITY, MAX_QUANTITY)
        _quantity.value = clamped
        savedStateHandle[KEY_QUANTITY] = clamped
    }

    internal companion object {
        const val KEY_QUANTITY = "food_detail_quantity"
        const val MIN_QUANTITY = 1
        const val MAX_QUANTITY = 99
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
