package com.example.foodapp.domain.repository

import com.example.foodapp.domain.model.AdminWriteResult
import com.example.foodapp.domain.model.SessionWriteGuard
import com.example.foodapp.domain.model.ValidatedCategoryPayload
import com.example.foodapp.domain.model.ValidatedFoodPayload
import com.example.foodapp.domain.model.ValidatedStoreSettingsPayload

/**
 * Admin-only write operations for `Category`, `Foods`, and `StoreSettings`.
 *
 * Read streams MUST reuse the single shared realtime listeners in [FoodRepository] to avoid
 * duplicating Firebase listeners. Every write enforces [SessionWriteGuard] immediately before
 * dispatching to the Firebase SDK and relies on Firebase Security Rules for server-side
 * authorization and schema validation.
 */
interface AdminCatalogRepository {
    suspend fun saveCategory(
        payload: ValidatedCategoryPayload,
        sessionWriteGuard: SessionWriteGuard,
    ): AdminWriteResult<String>

    suspend fun saveFood(
        payload: ValidatedFoodPayload,
        sessionWriteGuard: SessionWriteGuard,
    ): AdminWriteResult<String>

    suspend fun updateFoodFlags(
        foodId: String,
        isActive: Boolean? = null,
        isAvailable: Boolean? = null,
        isFeatured: Boolean? = null,
        sessionWriteGuard: SessionWriteGuard,
    ): AdminWriteResult<Unit>

    suspend fun saveStoreSettings(
        payload: ValidatedStoreSettingsPayload,
        sessionWriteGuard: SessionWriteGuard,
    ): AdminWriteResult<Unit>
}
