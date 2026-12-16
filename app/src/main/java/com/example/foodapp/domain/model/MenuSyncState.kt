package com.example.foodapp.domain.model

sealed interface MenuSyncState {
    data object Syncing : MenuSyncState

    data class Verified(val syncGeneration: Long) : MenuSyncState

    data class Unverified(val reason: UnverifiedReason) : MenuSyncState
}

enum class UnverifiedReason {
    DISCONNECTED,
    SYNC_TIMEOUT,
    VERIFICATION_FAILED,
}

sealed interface FoodVerificationResult {
    data class Orderable(
        val food: Food,
        val verifiedSyncGeneration: Long? = null,
        val verificationEpoch: Long? = null,
        val foodMutationEpoch: Long? = null,
    ) : FoodVerificationResult

    data class OutOfStock(val food: Food) : FoodVerificationResult

    data object Unavailable : FoodVerificationResult

    data class Unverified(val reason: UnverifiedReason) : FoodVerificationResult
}

sealed interface LiveFoodWriteValidity {
    data class Valid(val food: Food) : LiveFoodWriteValidity

    data class PriceChanged(val food: Food) : LiveFoodWriteValidity

    data class OutOfStock(val food: Food) : LiveFoodWriteValidity

    data object Unavailable : LiveFoodWriteValidity

    data object Unverified : LiveFoodWriteValidity
}
