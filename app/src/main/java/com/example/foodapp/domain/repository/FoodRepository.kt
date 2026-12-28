package com.example.foodapp.domain.repository

import com.example.foodapp.domain.model.Category
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.Food
import com.example.foodapp.domain.model.FoodVerificationResult
import com.example.foodapp.domain.model.LiveFoodWriteValidity
import com.example.foodapp.domain.model.MenuFilters
import com.example.foodapp.domain.model.MenuSyncState
import com.example.foodapp.domain.model.StoreSettings
import com.example.foodapp.domain.model.UnverifiedReason
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

interface FoodRepository {
    val categoriesState: StateFlow<DataStreamState<List<Category>>>
    val foodsState: StateFlow<DataStreamState<List<Food>>>
    val storeSettingsState: StateFlow<DataStreamState<StoreSettings?>>

    /**
     * Read-only shared stream of `PublicStats/BestSelling/{foodId}/soldCount` used for popularity
     * sorting in Search (Task 9). Defaults to an empty map in test fakes when stats are absent.
     */
    val bestSellingCountsState: StateFlow<DataStreamState<Map<String, Long>>>
        get() = MutableStateFlow(DataStreamState.Success(emptyMap()))

    val menuSyncState: StateFlow<MenuSyncState>
        get() = MutableStateFlow(MenuSyncState.Verified(0L))

    /**
     * Food keys skipped during strict schema parsing on the latest `/Foods` snapshot (e.g.,
     * fractional price `81234.75` or malformed fields), allowing the cart to distinguish corrupted
     * records from deleted/hidden items without creating extra Firebase listeners.
     */
    val invalidFoodIds: StateFlow<Set<String>>
        get() = MutableStateFlow(emptySet())

    val isAppInForeground: StateFlow<Boolean>
        get() = MutableStateFlow(true)

    /**
     * Monotonically increasing signal bumped on foreground resume and system time/date/timezone
     * changes (`ACTION_TIME_CHANGED`, `ACTION_DATE_CHANGED`, `ACTION_TIMEZONE_CHANGED`) so
     * calendar-day-bound screens (Admin Dashboard/Analytics) re-evaluate Vietnam day boundaries
     * without periodic polling.
     */
    val clockRefreshEpoch: StateFlow<Long>
        get() = MutableStateFlow(0L)

    /**
     * Live Firebase Realtime Database `.info/connected` state. Fakes default to `true` unless they
     * explicitly simulate offline behavior.
     */
    val isRtdbConnected: StateFlow<Boolean>
        get() = MutableStateFlow(true)

    /**
     * Live Firebase Realtime Database `.info/serverTimeOffset` offset in milliseconds, or `null`
     * when not yet verified from the server. Used with device clock to estimate server time for
     * store operating hours validation in `StoreSettings.timezone`.
     */
    val serverTimeOffsetMillis: StateFlow<Long?>
        get() = MutableStateFlow(0L)

    /**
     * Monotonically increasing counter incremented whenever menu verification continuity breaks
     * (app backgrounded, RTDB disconnected, sync entering Unverified/Error, or foreground/manual
     * resync). Any verification captured at an earlier epoch is permanently invalidated even if
     * connectivity later recovers with a newer sync generation.
     */
    val verificationEpoch: Long
        get() = 0L

    /**
     * Monotonically increasing per-food revision incremented whenever [foodId]'s orderable state
     * (visibility, availability, active flag, price, or schema validity) changes on a live
     * snapshot. Detects ABA transitions (e.g., OOS -> available or 89k -> 97k -> 89k).
     */
    fun foodMutationEpoch(foodId: String): Long = 0L

    fun isVerificationContinuityIntact(
        foodId: String,
        verifiedEpoch: Long?,
        verifiedFoodMutationEpoch: Long? = null,
    ): Boolean {
        if (verifiedEpoch != null && verificationEpoch != verifiedEpoch) {
            return false
        }
        if (
            verifiedFoodMutationEpoch != null &&
                foodMutationEpoch(foodId.trim()) != verifiedFoodMutationEpoch
        ) {
            return false
        }
        return true
    }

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

    fun onSystemTimeChanged() {}

    suspend fun verifyOrderableFoodForCart(foodId: String): FoodVerificationResult =
        FoodVerificationResult.Unverified(UnverifiedReason.VERIFICATION_FAILED)

    /**
     * Synchronously inspects the repository's live foreground, sync, schema, availability, and
     * price state right before committing a local Room cart mutation so stale verification results
     * that lost validity while awaiting owner reads or Room locks are rejected without writing.
     */
    fun validateLiveFoodForCartWrite(
        foodId: String,
        expectedPriceVnd: Long,
        verifiedSyncGeneration: Long? = null,
    ): LiveFoodWriteValidity {
        if (!isAppInForeground.value) return LiveFoodWriteValidity.Unverified
        val currentSync =
            menuSyncState.value as? MenuSyncState.Verified
                ?: return LiveFoodWriteValidity.Unverified
        if (verifiedSyncGeneration != null && currentSync.syncGeneration < verifiedSyncGeneration) {
            return LiveFoodWriteValidity.Unverified
        }
        val cleanFoodId = foodId.trim()
        if (cleanFoodId.isBlank()) return LiveFoodWriteValidity.Unavailable
        if (cleanFoodId in invalidFoodIds.value) return LiveFoodWriteValidity.Unavailable
        val categories =
            (categoriesState.value as? DataStreamState.Success)?.data
                ?: return LiveFoodWriteValidity.Unverified
        val foods =
            (foodsState.value as? DataStreamState.Success)?.data
                ?: return LiveFoodWriteValidity.Unverified
        val liveFood =
            MenuFilters.findVisibleFoodById(
                foods = foods,
                categories = categories,
                foodId = cleanFoodId,
            ) ?: return LiveFoodWriteValidity.Unavailable
        if (!liveFood.isAvailable) return LiveFoodWriteValidity.OutOfStock(liveFood)
        if (!liveFood.canBeOrdered) return LiveFoodWriteValidity.Unavailable
        if (liveFood.priceVnd != expectedPriceVnd) {
            return LiveFoodWriteValidity.PriceChanged(liveFood)
        }
        return LiveFoodWriteValidity.Valid(liveFood)
    }
}
