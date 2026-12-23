package com.example.foodapp.testutil

import com.example.foodapp.domain.model.AdminWriteResult
import com.example.foodapp.domain.model.SessionWriteGuard
import com.example.foodapp.domain.model.ValidatedCategoryPayload
import com.example.foodapp.domain.model.ValidatedFoodPayload
import com.example.foodapp.domain.model.ValidatedStoreSettingsPayload
import com.example.foodapp.domain.repository.AdminCatalogRepository

class FakeAdminCatalogRepository : AdminCatalogRepository {
    val savedCategories = mutableListOf<ValidatedCategoryPayload>()
    val savedFoods = mutableListOf<ValidatedFoodPayload>()
    val flagUpdates = mutableListOf<FlagUpdateCall>()
    val savedStoreSettings = mutableListOf<ValidatedStoreSettingsPayload>()

    data class FlagUpdateCall(
        val foodId: String,
        val isActive: Boolean?,
        val isAvailable: Boolean?,
        val isFeatured: Boolean?,
    )

    var onBeforeSaveCategory: (suspend (ValidatedCategoryPayload) -> Unit)? = null
    var onBeforeSaveFood: (suspend (ValidatedFoodPayload) -> Unit)? = null
    var onBeforeUpdateFoodFlags: (suspend (FlagUpdateCall) -> Unit)? = null
    var onBeforeSaveStoreSettings: (suspend (ValidatedStoreSettingsPayload) -> Unit)? = null

    var nextCategoryResult: AdminWriteResult<String>? = null
    var nextFoodResult: AdminWriteResult<String>? = null
    var nextFlagsResult: AdminWriteResult<Unit>? = null
    var nextStoreSettingsResult: AdminWriteResult<Unit>? = null

    var isOnline: Boolean = true

    override suspend fun saveCategory(
        payload: ValidatedCategoryPayload,
        sessionWriteGuard: SessionWriteGuard,
    ): AdminWriteResult<String> {
        if (!sessionWriteGuard.isWriteStillAuthorized()) return AdminWriteResult.Unauthorized
        if (!isOnline) return AdminWriteResult.NetworkError
        onBeforeSaveCategory?.invoke(payload)
        if (!sessionWriteGuard.isWriteStillAuthorized()) return AdminWriteResult.Unauthorized
        nextCategoryResult?.let {
            nextCategoryResult = null
            return it
        }
        savedCategories += payload
        return AdminWriteResult.Success(payload.id)
    }

    override suspend fun saveFood(
        payload: ValidatedFoodPayload,
        sessionWriteGuard: SessionWriteGuard,
    ): AdminWriteResult<String> {
        if (!sessionWriteGuard.isWriteStillAuthorized()) return AdminWriteResult.Unauthorized
        if (!isOnline) return AdminWriteResult.NetworkError
        onBeforeSaveFood?.invoke(payload)
        if (!sessionWriteGuard.isWriteStillAuthorized()) return AdminWriteResult.Unauthorized
        nextFoodResult?.let {
            nextFoodResult = null
            return it
        }
        savedFoods += payload
        return AdminWriteResult.Success(payload.id)
    }

    override suspend fun updateFoodFlags(
        foodId: String,
        isActive: Boolean?,
        isAvailable: Boolean?,
        isFeatured: Boolean?,
        sessionWriteGuard: SessionWriteGuard,
    ): AdminWriteResult<Unit> {
        if (!sessionWriteGuard.isWriteStillAuthorized()) return AdminWriteResult.Unauthorized
        if (!isOnline) return AdminWriteResult.NetworkError
        val call = FlagUpdateCall(foodId, isActive, isAvailable, isFeatured)
        onBeforeUpdateFoodFlags?.invoke(call)
        if (!sessionWriteGuard.isWriteStillAuthorized()) return AdminWriteResult.Unauthorized
        nextFlagsResult?.let {
            nextFlagsResult = null
            return it
        }
        flagUpdates += call
        return AdminWriteResult.Success(Unit)
    }

    override suspend fun saveStoreSettings(
        payload: ValidatedStoreSettingsPayload,
        sessionWriteGuard: SessionWriteGuard,
    ): AdminWriteResult<Unit> {
        if (!sessionWriteGuard.isWriteStillAuthorized()) return AdminWriteResult.Unauthorized
        if (!isOnline) return AdminWriteResult.NetworkError
        onBeforeSaveStoreSettings?.invoke(payload)
        if (!sessionWriteGuard.isWriteStillAuthorized()) return AdminWriteResult.Unauthorized
        nextStoreSettingsResult?.let {
            nextStoreSettingsResult = null
            return it
        }
        savedStoreSettings += payload
        return AdminWriteResult.Success(Unit)
    }
}
