package com.example.foodapp.testutil

import com.example.foodapp.domain.model.Category
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.Food
import com.example.foodapp.domain.model.FoodVerificationResult
import com.example.foodapp.domain.model.MenuFilters
import com.example.foodapp.domain.model.MenuSyncState
import com.example.foodapp.domain.model.StoreSettings
import com.example.foodapp.domain.model.UnverifiedReason
import com.example.foodapp.domain.repository.FoodRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class FakeFoodRepository : FoodRepository {

    private val _categoriesState =
        MutableStateFlow<DataStreamState<List<Category>>>(DataStreamState.Loading)
    override val categoriesState: StateFlow<DataStreamState<List<Category>>> =
        _categoriesState.asStateFlow()

    private val _foodsState = MutableStateFlow<DataStreamState<List<Food>>>(DataStreamState.Loading)
    override val foodsState: StateFlow<DataStreamState<List<Food>>> = _foodsState.asStateFlow()

    private val _storeSettingsState =
        MutableStateFlow<DataStreamState<StoreSettings?>>(DataStreamState.Loading)
    override val storeSettingsState: StateFlow<DataStreamState<StoreSettings?>> =
        _storeSettingsState.asStateFlow()

    private val _menuSyncState = MutableStateFlow<MenuSyncState>(MenuSyncState.Verified(1L))
    override val menuSyncState: StateFlow<MenuSyncState> = _menuSyncState.asStateFlow()

    private var _lastKnownStoreSettings: StoreSettings? = null
    override val lastKnownStoreSettings: StoreSettings?
        get() = _lastKnownStoreSettings

    var categoriesRetryCount: Int = 0
        private set

    var foodsRetryCount: Int = 0
        private set

    var storeSettingsRetryCount: Int = 0
        private set

    var menuSyncRetryCount: Int = 0
        private set

    var verifyFoodCallCount: Int = 0
        private set

    var onRetryCategories: (() -> Unit)? = null
    var onRetryFoods: (() -> Unit)? = null
    var onRetryStoreSettings: (() -> Unit)? = null
    var onRetryMenuSync: (() -> Unit)? = null
    var onVerifyFoodForCart: (suspend (String) -> FoodVerificationResult)? = null

    fun emitCategories(state: DataStreamState<List<Category>>) {
        _categoriesState.value = state
    }

    fun emitFoods(state: DataStreamState<List<Food>>) {
        _foodsState.value = state
    }

    fun emitMenuSyncState(state: MenuSyncState) {
        _menuSyncState.value = state
    }

    fun emitStoreSettings(state: DataStreamState<StoreSettings?>) {
        if (state is DataStreamState.Success) {
            _lastKnownStoreSettings = state.data
        }
        _storeSettingsState.value = state
    }

    override fun retryCategories() {
        categoriesRetryCount++
        onRetryCategories?.invoke()
    }

    override fun retryFoods() {
        foodsRetryCount++
        onRetryFoods?.invoke()
    }

    override fun retryStoreSettings() {
        storeSettingsRetryCount++
        onRetryStoreSettings?.invoke()
    }

    override fun retryMenuSync() {
        menuSyncRetryCount++
        onRetryMenuSync?.invoke()
    }

    override suspend fun verifyOrderableFoodForCart(foodId: String): FoodVerificationResult {
        verifyFoodCallCount++
        onVerifyFoodForCart?.let {
            return it(foodId)
        }
        val currentSync = _menuSyncState.value
        if (currentSync !is MenuSyncState.Verified) {
            val reason =
                (currentSync as? MenuSyncState.Unverified)?.reason ?: UnverifiedReason.DISCONNECTED
            return FoodVerificationResult.Unverified(reason)
        }
        val categories =
            (_categoriesState.value as? DataStreamState.Success)?.data
                ?: return FoodVerificationResult.Unverified(UnverifiedReason.VERIFICATION_FAILED)
        val foods =
            (_foodsState.value as? DataStreamState.Success)?.data
                ?: return FoodVerificationResult.Unverified(UnverifiedReason.VERIFICATION_FAILED)
        val food =
            MenuFilters.findVisibleFoodById(
                foods = foods,
                categories = categories,
                foodId = foodId.trim(),
            ) ?: return FoodVerificationResult.Unavailable
        if (!food.isAvailable) return FoodVerificationResult.OutOfStock(food)
        if (!food.canBeOrdered) return FoodVerificationResult.Unavailable
        return FoodVerificationResult.Orderable(food)
    }
}

object TestMenuFixtures {
    fun category(
        id: String = "cat_001",
        name: String = "Pizza",
        imagePath: String = "file:///android_asset/category/cat1.png",
    ): Category = Category(id = id, name = name, imagePath = imagePath)

    fun food(
        id: String = "food_001",
        categoryId: String = "cat_001",
        name: String = "Pizza phô mai Margherita",
        description: String = "Pizza phô mai mozzarella thơm ngon.",
        priceVnd: Long = 89_000L,
        imagePath: String = "file:///android_asset/food/margherita.jpg",
        rating: Double? = 4.5,
        preparationTimeMinutes: Int = 15,
        calories: Int? = 550,
        isActive: Boolean = true,
        isAvailable: Boolean = true,
        isFeatured: Boolean = true,
        createdAt: Long = 1_794_704_400_000L,
        updatedAt: Long = 1_797_159_600_000L,
    ): Food =
        Food(
            id = id,
            categoryId = categoryId,
            name = name,
            description = description,
            priceVnd = priceVnd,
            imagePath = imagePath,
            rating = rating,
            preparationTimeMinutes = preparationTimeMinutes,
            calories = calories,
            isActive = isActive,
            isAvailable = isAvailable,
            isFeatured = isFeatured,
            createdAt = createdAt,
            updatedAt = updatedAt,
        )

    fun storeSettings(
        storeName: String = "Love Food Kitchen",
        isAcceptingOrders: Boolean = true,
        shippingFeeVnd: Long = 15_000L,
        freeShippingThresholdVnd: Long = 150_000L,
        minimumOrderVnd: Long = 30_000L,
    ): StoreSettings =
        StoreSettings(
            storeName = storeName,
            address = "125 Nguyễn Thị Minh Khai, Quận 1, TP. Hồ Chí Minh",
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
}
