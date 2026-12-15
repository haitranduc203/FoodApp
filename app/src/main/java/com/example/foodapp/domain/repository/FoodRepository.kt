package com.example.foodapp.domain.repository

import com.example.foodapp.domain.model.Category
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.Food
import com.example.foodapp.domain.model.FoodVerificationResult
import com.example.foodapp.domain.model.MenuSyncState
import com.example.foodapp.domain.model.StoreSettings
import com.example.foodapp.domain.model.UnverifiedReason
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

interface FoodRepository {
    val categoriesState: StateFlow<DataStreamState<List<Category>>>
    val foodsState: StateFlow<DataStreamState<List<Food>>>
    val storeSettingsState: StateFlow<DataStreamState<StoreSettings?>>

    val menuSyncState: StateFlow<MenuSyncState>
        get() = MutableStateFlow(MenuSyncState.Verified(0L))

    val lastKnownStoreSettings: StoreSettings?
        get() = null

    fun retryCategories()

    fun retryFoods()

    fun retryStoreSettings()

    fun retryMenuSync() {
        retryCategories()
        retryFoods()
    }

    fun onAppBackgrounded() {}

    fun onAppForegrounded() {}

    suspend fun verifyOrderableFoodForCart(foodId: String): FoodVerificationResult =
        FoodVerificationResult.Unverified(UnverifiedReason.VERIFICATION_FAILED)
}
