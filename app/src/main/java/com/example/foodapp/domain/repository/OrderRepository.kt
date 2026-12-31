package com.example.foodapp.domain.repository

import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.NotificationReadKey
import com.example.foodapp.domain.model.Order
import com.example.foodapp.domain.model.OrderCreateTransactionResult
import com.example.foodapp.domain.model.OrderRefundState
import com.example.foodapp.domain.model.OrderTransitionRequest
import com.example.foodapp.domain.model.OrderTransitionResult
import com.example.foodapp.domain.model.PendingCheckout
import com.example.foodapp.domain.model.PendingCheckoutFinalizeResult
import com.example.foodapp.domain.model.PendingCheckoutPrepareResult
import com.example.foodapp.domain.model.PendingCheckoutState
import com.example.foodapp.domain.model.PendingCheckoutStorageResult
import com.example.foodapp.domain.model.ServerCancellationTombstoneResult
import com.example.foodapp.domain.model.ServerOrderLookupResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

interface OrderRepository {
    /** Observes the single active (non-terminal) [PendingCheckout] for [uid], or `null` if none. */
    fun observeActivePendingCheckout(uid: String): Flow<PendingCheckout?>

    /**
     * Reads the active [PendingCheckout] for [uid], surfacing Room failures via
     * [PendingCheckoutStorageResult].
     */
    suspend fun getActivePendingCheckout(
        uid: String
    ): PendingCheckoutStorageResult<PendingCheckout?>

    /** Reads any [PendingCheckout] by [orderId] scoped strictly to [uid]. */
    suspend fun getPendingCheckoutById(
        uid: String,
        orderId: String,
    ): PendingCheckoutStorageResult<PendingCheckout?>

    /**
     * Reads the most recent [PendingCheckout] created for a stable checkout confirmation
     * [requestId] scoped strictly to [uid] (active or terminal), supporting durable idempotency
     * across duplicate calls, retries, and process death.
     */
    suspend fun getPendingCheckoutByRequestId(
        uid: String,
        requestId: String,
    ): PendingCheckoutStorageResult<PendingCheckout?>

    /**
     * Atomically inserts [pendingCheckout] (`active_slot = 1`) if no active checkout currently
     * exists for [pendingCheckout.uid]. If one already exists, returns
     * [PendingCheckoutPrepareResult.ExistingActive] without creating a duplicate `orderId`.
     */
    suspend fun preparePendingCheckout(
        pendingCheckout: PendingCheckout
    ): PendingCheckoutPrepareResult

    /**
     * Atomically replaces the confirmed snapshot/totals/items of an existing active
     * [PendingCheckout] while preserving the **exact same `orderId`** (used after server
     * `ConfirmedNotFound` + customer reconfirmation of updated live prices/fees).
     */
    suspend fun updatePendingCheckoutSnapshot(
        pendingCheckout: PendingCheckout
    ): PendingCheckoutStorageResult<PendingCheckout>

    /** Updates the lifecycle state and optional last error code of an active [PendingCheckout]. */
    suspend fun updatePendingCheckoutState(
        uid: String,
        orderId: String,
        newState: PendingCheckoutState,
        lastErrorCode: String? = null,
    ): PendingCheckoutStorageResult<Unit>

    /**
     * Atomically marks [PendingCheckout] as `CANCELLED` (`active_slot = NULL`) ONLY when it belongs
     * to [uid] and is not already `COMPLETED` or `CONFIRMED_PENDING_LOCAL_CLEANUP`. Callers MUST
     * only invoke this after authoritative server confirmation
     * ([ServerOrderLookupResult.ConfirmedNotFound]).
     */
    suspend fun cancelUncreatedPendingCheckout(
        uid: String,
        orderId: String,
    ): PendingCheckoutStorageResult<Boolean>

    /**
     * Executes a single atomic Room SQLite transaction that:
     * 1. Verifies the [PendingCheckout] exists for [uid] and is not already `COMPLETED`.
     * 2. Deducts the exact ordered quantity from each matching `cart_items` row (`id`, `owner_key`,
     *    `food_id`, `normalized_note`), deleting rows whose remaining quantity reaches `<= 0` while
     *    preserving any extra quantity or items added after submission.
     * 3. Transitions `pending_checkouts` to `COMPLETED` with `active_slot = NULL` and
     *    `completed_at`.
     */
    suspend fun completePendingCheckoutAndDeductCart(
        uid: String,
        orderId: String,
    ): PendingCheckoutFinalizeResult

    /**
     * Executes an atomic Firebase RTDB `runTransaction(..., fireLocalEvents = false)` at
     * `Orders/{pending.orderId}` creating the order ONLY when `currentData.value == null`. Verifies
     * ownership & content match if the transaction aborts because the node already exists.
     */
    suspend fun submitOrderTransaction(
        pendingCheckout: PendingCheckout
    ): OrderCreateTransactionResult

    /**
     * Authoritatively queries Firebase RTDB server for `Orders/{pending.orderId}`. Never reports
     * [ServerOrderLookupResult.ConfirmedNotFound] on cache-only, offline, timeout, or permission
     * error responses.
     */
    suspend fun verifyOrderOnServer(pendingCheckout: PendingCheckout): ServerOrderLookupResult

    /**
     * Atomically writes a create-only server tombstone at
     * `OrderCancellations/{pending.uid}/{pending.orderId}` guarded by Firebase Security Rules
     * (`!Orders/{orderId}.exists()`), permanently preventing any delayed/in-flight
     * `submitOrderTransaction` for the same `orderId` from committing after cancellation.
     */
    suspend fun writeCancellationTombstone(
        pendingCheckout: PendingCheckout
    ): ServerCancellationTombstoneResult

    /** Observes `Orders/{orderId}` in real time for [OrderDetailScreen]. */
    fun observeOrder(orderId: String): Flow<DataStreamState<Order?>>

    /**
     * Observes server-verified refund status at `OrderRefunds/{orderId}` (read-only for owner &
     * Admin; strictly written by trusted backend after ZaloPay refund/query_refund API calls).
     */
    fun observeOrderRefund(orderId: String): Flow<OrderRefundState> =
        flowOf(OrderRefundState.NotRequested)

    /**
     * Observes all orders owned by [uid] via `Orders.orderByChild("userId").equalTo(uid)`, sorted
     * newest-first (`createdAt DESC`).
     */
    fun observeCustomerOrders(uid: String): Flow<DataStreamState<List<Order>>>

    /**
     * Observes the entire `Orders` queue in real time for verified `ADMIN` accounts, sorted
     * newest-first (`createdAt DESC`). Implementations share a single `/Orders` listener across
     * concurrent Admin collectors.
     */
    fun observeAllOrders(): Flow<DataStreamState<List<Order>>>

    /** Forces re-subscription of the shared `/Orders` stream after a transient error or retry. */
    fun retryAllOrders() {}

    /**
     * Executes an atomic multi-path `updateChildren` PATCH on `Orders/{request.orderId}` to
     * transition `status`, append the single deterministic `statusHistory/{eventId}` entry (with
     * `fromStatus` verified atomically by Firebase Security Rules against the live `status`), and
     * (for `COMPLETED`) atomically mark `paymentStatus = PAID`, `paidAt`, and `completedAt`,
     * without overwriting the immutable `items/` subtree.
     */
    suspend fun transitionOrderStatus(request: OrderTransitionRequest): OrderTransitionResult

    /** Observes `NotificationReads/{uid}` as a set of `(orderId, eventId)` read markers. */
    fun observeNotificationReads(uid: String): Flow<DataStreamState<Set<NotificationReadKey>>>

    /** Persists `NotificationReads/{uid}/{orderId}/{eventId} = true`. */
    suspend fun markNotificationRead(uid: String, orderId: String, eventId: String): Result<Unit>

    /**
     * Batch-marks multiple `(orderId, eventId)` entries as `true` under `NotificationReads/{uid}`.
     */
    suspend fun markAllNotificationsRead(uid: String, keys: List<NotificationReadKey>): Result<Unit>
}
