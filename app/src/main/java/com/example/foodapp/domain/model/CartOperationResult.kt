package com.example.foodapp.domain.model

enum class CartFoodInvalidReason {
    INVALID_ID,
    BLANK_NAME,
    INVALID_PRICE,
    INACTIVE,
    OUT_OF_STOCK,
    NOT_ORDERABLE,
}

enum class GuestSessionInactiveReason {
    NOT_FOUND,
    ENDED,
    MERGED,
    ALREADY_ACTIVE,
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

    /**
     * Returned when a conditional price update, duplicate-line add, or colliding note merge
     * encounters a stored unit price that differs from the expected/incoming price, preventing
     * silent price overwrites without explicit user confirmation.
     */
    data class PriceChangedConflict(
        val cartItemId: Long,
        val storedUnitPriceVnd: Long,
        val attemptedUnitPriceVnd: Long,
    ) : CartOperationResult<Nothing>

    /**
     * Returned when a caller references a guest session ID that does not exist, has already ended,
     * or has already been merged. Guarantees stale guest session handles cannot read, mutate, or
     * delete data belonging to a newer guest session.
     */
    data class SessionInactive(val guestSessionId: String, val reason: GuestSessionInactiveReason) :
        CartOperationResult<Nothing>

    data class InvalidInput(val detail: String) : CartOperationResult<Nothing>

    data object WriteAborted : CartOperationResult<Nothing>

    /**
     * Returned when an atomic account reorder mutation is blocked inside Room because an active
     * pending checkout exists for that account.
     */
    data object PendingCheckoutBlocked : CartOperationResult<Nothing>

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

    /**
     * Returned when [guestSessionId] is unknown or has already ended without being merged (for
     * example, a stale retry of a previously failed merge after the guest session ended or rotated
     * to a new session). Leaves all carts and receipts untouched.
     */
    data class SessionInactive(val guestSessionId: String, val reason: GuestSessionInactiveReason) :
        CartMergeResult

    data class QuantityLimitExceeded(
        val foodId: String,
        val normalizedNote: String,
        val existingAccountQuantity: Int,
        val guestQuantity: Int,
        val maxQuantity: Int = CartRules.MAX_LINE_QUANTITY,
    ) : CartMergeResult

    data class PriceChangedConflict(
        val foodId: String,
        val normalizedNote: String,
        val existingAccountUnitPriceVnd: Long,
        val guestUnitPriceVnd: Long,
    ) : CartMergeResult

    data class InvalidInput(val detail: String) : CartMergeResult

    data class StorageError(val cause: Throwable) : CartMergeResult
}
