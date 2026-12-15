package com.example.foodapp.domain.model

enum class CartFoodInvalidReason {
    INVALID_ID,
    BLANK_NAME,
    INVALID_PRICE,
    INACTIVE,
    OUT_OF_STOCK,
    NOT_ORDERABLE,
}

sealed interface CartOperationResult<out T> {
    data class Success<T>(val value: T) : CartOperationResult<T>

    data object NotFound : CartOperationResult<Nothing>

    data class InvalidFood(val reason: CartFoodInvalidReason) : CartOperationResult<Nothing>

    data class InvalidQuantity(val requestedQuantity: Int) : CartOperationResult<Nothing>

    data class QuantityLimitExceeded(
        val currentQuantity: Int,
        val requestedQuantity: Int,
        val maxQuantity: Int = CartRules.MAX_LINE_QUANTITY,
    ) : CartOperationResult<Nothing>

    data class InvalidInput(val detail: String) : CartOperationResult<Nothing>

    data class StorageError(val cause: Throwable) : CartOperationResult<Nothing>
}

sealed interface CartMergeResult {
    data class Merged(
        val guestSessionId: String,
        val targetOwner: CartOwner.Account,
        val mergedLineCount: Int,
        val mergedTotalQuantity: Int,
    ) : CartMergeResult

    data class AlreadyMerged(
        val guestSessionId: String,
        val targetOwner: CartOwner.Account,
        val mergedLineCount: Int,
        val mergedTotalQuantity: Int,
    ) : CartMergeResult

    /**
     * Returned when a stale retry attempts to merge an already-consumed [guestSessionId] into a
     * different account than [mergedIntoOwner]. Leaves both carts untouched.
     */
    data class SessionConflict(val guestSessionId: String, val mergedIntoOwner: CartOwner.Account) :
        CartMergeResult

    data class QuantityLimitExceeded(
        val foodId: String,
        val normalizedNote: String,
        val existingAccountQuantity: Int,
        val guestQuantity: Int,
        val maxQuantity: Int = CartRules.MAX_LINE_QUANTITY,
    ) : CartMergeResult

    data class InvalidInput(val detail: String) : CartMergeResult

    data class StorageError(val cause: Throwable) : CartMergeResult
}
