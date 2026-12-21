package com.example.foodapp.domain.model

enum class PendingCheckoutState {
    /** Persisted to Room before the first Firebase submission attempt. */
    PREPARED,

    /** Actively submitting `Orders/{orderId}` via Firebase RTDB `runTransaction`. */
    SUBMITTING,

    /**
     * Previous submission ended inconclusively (network loss, timeout, permission error, token
     * expiration, coroutine cancellation, or process death). Must be verified against the server
     * before deciding to finalize locally or re-submit with the same `orderId`.
     */
    VERIFICATION_REQUIRED,

    /**
     * Server has already confirmed a matching `Orders/{orderId}` record, but the local Room
     * transaction to deduct ordered quantities and close the pending checkout failed. Retrying MUST
     * only re-run Room finalization and MUST NEVER re-submit to Firebase.
     */
    CONFIRMED_PENDING_LOCAL_CLEANUP,

    /** Terminal: server confirmed and Room cart quantities deducted atomically once. */
    COMPLETED,

    /**
     * Terminal: explicitly cancelled by customer ONLY after authoritative server confirmation that
     * `Orders/{orderId}` does not exist.
     */
    CANCELLED;

    val isActive: Boolean
        get() = this != COMPLETED && this != CANCELLED

    companion object {
        fun fromStorageValue(raw: String): PendingCheckoutState =
            entries.firstOrNull { it.name == raw } ?: VERIFICATION_REQUIRED
    }
}

data class PendingCheckoutItem(
    val lineIndex: Int,
    val cartItemId: Long,
    val foodId: String,
    val foodName: String,
    val imagePath: String,
    val unitPriceVnd: Long,
    val quantity: Int,
    val normalizedNote: String,
    val lineTotalVnd: Long,
)

data class PendingCheckout(
    val orderId: String,
    val uid: String,
    val ownerKey: String,
    val requestId: String = "",
    val state: PendingCheckoutState,
    val deliveryAddress: DeliveryAddressSnapshot,
    val orderNote: String,
    val paymentMethod: PaymentMethod,
    val subtotalVnd: Long,
    val shippingFeeVnd: Long,
    val totalAmountVnd: Long,
    val freeShippingThresholdVnd: Long,
    val minimumOrderVnd: Long,
    val contentFingerprint: String,
    val items: List<PendingCheckoutItem>,
    val createdAt: Long,
    val updatedAt: Long,
    val completedAt: Long? = null,
    val lastErrorCode: String? = null,
)

enum class OrderErrorCode {
    NETWORK_OR_OFFLINE,
    TIMEOUT,
    PERMISSION_DENIED,
    UNAUTHENTICATED,
    INVALID_DATA,
    ORDER_CONFLICT_MISMATCH,
    STORAGE_ERROR,
    UNKNOWN,
}

sealed interface OrderCreateTransactionResult {
    data class Created(val order: Order) : OrderCreateTransactionResult

    data class AlreadyExistsMatched(val order: Order) : OrderCreateTransactionResult

    data class AlreadyExistsMismatched(val existingOrderId: String) : OrderCreateTransactionResult

    data class Uncertain(val code: OrderErrorCode, val detail: String? = null) :
        OrderCreateTransactionResult
}

sealed interface ServerOrderLookupResult {
    /** Server authoritatively confirmed `Orders/{orderId}` exists and matches [PendingCheckout]. */
    data class ConfirmedMatch(val order: Order) : ServerOrderLookupResult

    /**
     * Server authoritatively confirmed `Orders/{orderId}` does NOT exist (only emitted when
     * `.info/connected == true` and live server read succeeded with `exists == false`).
     */
    data object ConfirmedNotFound : ServerOrderLookupResult

    /** Server returned an existing order at `Orders/{orderId}` that does not match this request. */
    data class ConflictMismatch(val existingOrderId: String) : ServerOrderLookupResult

    /**
     * Lookup could not be authoritatively verified from the server (offline/cache-only, timeout,
     * permission denied, unauthenticated, or schema error). Never treated as NotFound.
     */
    data class Uncertain(val code: OrderErrorCode, val detail: String? = null) :
        ServerOrderLookupResult
}

sealed interface ServerCancellationTombstoneResult {
    /**
     * Server atomically accepted `OrderCancellations/{uid}/{orderId}` (or it already existed),
     * permanently preventing any delayed `Orders/{orderId}` write from ever committing.
     */
    data object CreatedOrAlreadyExists : ServerCancellationTombstoneResult

    /**
     * Server rejected the tombstone write (HTTP 401/403), which happens when `Orders/{orderId}`
     * already committed on the server (race won by delayed submit) or caller lacks permission.
     * Caller MUST re-run authoritative `verifyOrderOnServer` before deciding next state.
     */
    data object RejectedOrderMayExist : ServerCancellationTombstoneResult

    /**
     * Tombstone could not be persisted on the server (offline, timeout, 5xx, auth token error).
     * Caller MUST keep pending checkout active and MUST NOT report cancellation success.
     */
    data class Error(val code: OrderErrorCode, val detail: String? = null) :
        ServerCancellationTombstoneResult
}

sealed interface PendingCheckoutPrepareResult {
    data class Created(val pendingCheckout: PendingCheckout) : PendingCheckoutPrepareResult

    data class ExistingActive(val pendingCheckout: PendingCheckout) : PendingCheckoutPrepareResult

    data class AlreadyCompletedForRequest(val orderId: String) : PendingCheckoutPrepareResult

    data class StorageError(val cause: Throwable) : PendingCheckoutPrepareResult
}

sealed interface PendingCheckoutFinalizeResult {
    data class Completed(val orderId: String, val deductedLineCount: Int) :
        PendingCheckoutFinalizeResult

    data class AlreadyCompleted(val orderId: String) : PendingCheckoutFinalizeResult

    data class NotFoundOrWrongOwner(val orderId: String) : PendingCheckoutFinalizeResult

    data class StorageError(val cause: Throwable) : PendingCheckoutFinalizeResult
}

sealed interface PendingCheckoutStorageResult<out T> {
    data class Success<T>(val value: T) : PendingCheckoutStorageResult<T>

    data class StorageError(val cause: Throwable) : PendingCheckoutStorageResult<Nothing>
}
