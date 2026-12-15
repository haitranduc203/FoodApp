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
    data class Orderable(val food: Food) : FoodVerificationResult

    data class OutOfStock(val food: Food) : FoodVerificationResult

    data object Unavailable : FoodVerificationResult

    data class Unverified(val reason: UnverifiedReason) : FoodVerificationResult
}
