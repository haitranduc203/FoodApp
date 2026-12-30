package com.example.foodapp.domain.repository

import com.example.foodapp.domain.model.CartItem
import com.example.foodapp.domain.model.CartMergeResult
import com.example.foodapp.domain.model.CartOperationResult
import com.example.foodapp.domain.model.CartOwner
import com.example.foodapp.domain.model.Food
import com.example.foodapp.domain.model.ReorderCartAddition
import com.example.foodapp.domain.model.ReorderCommitSummary
import kotlinx.coroutines.flow.Flow

interface CartRepository {
    fun observeActiveGuestOwner(): Flow<CartOwner.Guest?>

    suspend fun getActiveGuestOwner(): CartOwner.Guest?

    suspend fun getOrCreateActiveGuestOwner(): CartOperationResult<CartOwner.Guest>

    suspend fun endGuestSession(
        guestOwner: CartOwner.Guest,
        clearItems: Boolean = true,
    ): CartOperationResult<Unit>

    suspend fun startNewGuestSession(
        clearPreviousItems: Boolean = true
    ): CartOperationResult<CartOwner.Guest>

    /**
     * Returns all guest sessions currently parked in `PENDING_MERGE` state bound exclusively to
     * [targetOwner], ordered oldest-first.
     */
    suspend fun getPendingGuestOwnersForAccount(
        targetOwner: CartOwner.Account
    ): CartOperationResult<List<CartOwner.Guest>>

    /**
     * Atomically detaches the current `ACTIVE` guest session (if it contains items) into
     * `PENDING_MERGE` bound durably to [targetOwner] so it cannot be viewed, merged, or discarded
     * by Guest or any other account. Optionally creates a fresh empty `ACTIVE` guest session in the
     * same transaction (e.g., on sign-out).
     */
    suspend fun parkActiveGuestSessionForAccount(
        targetOwner: CartOwner.Account,
        startFreshGuest: Boolean = false,
    ): CartOperationResult<CartOwner.Guest?>

    /**
     * Atomically deletes items and marks `ENDED` a `PENDING_MERGE` guest session ONLY when its
     * persisted `pending_target_owner_key` matches [targetOwner]. Rejects any other account without
     * modifying rows.
     */
    suspend fun discardPendingGuestSessionForAccount(
        guestSessionId: String,
        targetOwner: CartOwner.Account,
    ): CartOperationResult<Unit>

    /**
     * Session-guarded variant of [discardPendingGuestSessionForAccount] that enforces a
     * non-suspending [isWriteStillValid] check before and inside the storage transaction so an
     * in-flight account switch or sign-out aborts and rolls back atomically with
     * [CartOperationResult.WriteAborted].
     */
    suspend fun discardPendingGuestSessionForAccount(
        guestSessionId: String,
        targetOwner: CartOwner.Account,
        isWriteStillValid: () -> Boolean,
    ): CartOperationResult<Unit> {
        if (!isWriteStillValid()) return CartOperationResult.WriteAborted
        return discardPendingGuestSessionForAccount(
            guestSessionId = guestSessionId,
            targetOwner = targetOwner,
        )
    }

    fun observeCart(owner: CartOwner): Flow<List<CartItem>>

    suspend fun getCartSnapshot(owner: CartOwner): List<CartItem>

    suspend fun addItem(
        owner: CartOwner,
        food: Food,
        quantity: Int,
        note: String? = null,
        rejectIfExistingPriceDiffers: Boolean = false,
        isWriteStillValid: () -> Boolean = { true },
    ): CartOperationResult<CartItem>

    /**
     * Atomically creates the first active guest session and inserts [food] inside a single Room
     * transaction ONLY when no active guest session exists at commit time. If another active guest
     * session already exists, returns [CartOperationResult.SessionInactive] without modifying that
     * session or creating an orphan session.
     */
    suspend fun addItemToNewFirstGuestIfNone(
        food: Food,
        quantity: Int,
        note: String? = null,
        isWriteStillValid: () -> Boolean = { true },
    ): CartOperationResult<CartItem>

    suspend fun updateItemQuantity(
        owner: CartOwner,
        cartItemId: Long,
        newQuantity: Int,
    ): CartOperationResult<CartItem>

    /**
     * Atomically adjusts an existing cart line's quantity by [delta] relative to the current Room
     * row inside a single transaction, optionally enforcing [expectedFoodId],
     * [expectedUnitPriceVnd], and a final non-suspending [isWriteStillValid] pre-commit guard.
     */
    suspend fun adjustItemQuantity(
        owner: CartOwner,
        cartItemId: Long,
        delta: Int,
        expectedFoodId: String? = null,
        expectedUnitPriceVnd: Long? = null,
        isWriteStillValid: () -> Boolean = { true },
    ): CartOperationResult<CartItem>

    suspend fun updateItemNote(
        owner: CartOwner,
        cartItemId: Long,
        newNote: String?,
        rejectIfMergedPriceDiffers: Boolean = false,
    ): CartOperationResult<CartItem>

    /**
     * Conditionally updates a cart line's stored price/display snapshot in place inside a single
     * Room transaction after re-verifying [verifiedFood] against live Firebase data. Preserves line
     * ID, owner, quantity, normalized note, and `createdAt`. Returns [PriceChangedConflict] if the
     * row's stored `unitPriceVnd` no longer equals [expectedCurrentUnitPriceVnd].
     */
    suspend fun updateItemPriceSnapshot(
        owner: CartOwner,
        cartItemId: Long,
        expectedCurrentUnitPriceVnd: Long,
        verifiedFood: Food,
        isWriteStillValid: () -> Boolean = { true },
    ): CartOperationResult<CartItem>

    /**
     * Atomically reads and deletes the cart item identified by [cartItemId] for [owner] inside a
     * single Room transaction, returning the exact deleted [CartItem] snapshot so callers (e.g.
     * Undo) never rely on potentially stale UI state.
     */
    suspend fun removeItem(owner: CartOwner, cartItemId: Long): CartOperationResult<CartItem>

    suspend fun clearCart(owner: CartOwner): CartOperationResult<Int>

    suspend fun mergeGuestCartToAccount(
        guestSessionId: String,
        targetOwner: CartOwner.Account,
        rejectOnPriceConflict: Boolean = false,
    ): CartMergeResult

    /**
     * Atomically claims ownership of an `ACTIVE` guest session for [targetOwner] and merges it into
     * [targetOwner]'s cart inside a single transaction. If a validation conflict occurs
     * (`PriceChangedConflict`, `QuantityLimitExceeded`, or `InvalidInput`) while the session is
     * `ACTIVE`, commits the session into `PENDING_MERGE` bound durably to [targetOwner] (detaching
     * `active_slot`) without mutating any `cart_items` or inserting a merge receipt.
     */
    suspend fun claimAndMergeGuestCartToAccount(
        guestSessionId: String,
        targetOwner: CartOwner.Account,
        rejectOnPriceConflict: Boolean = false,
    ): CartMergeResult =
        mergeGuestCartToAccount(
            guestSessionId = guestSessionId,
            targetOwner = targetOwner,
            rejectOnPriceConflict = rejectOnPriceConflict,
        )

    /**
     * Atomically merges all reorder items into [owner]'s Room cart inside a single transaction,
     * preserving existing cart lines and rolling back completely if any line fails validation or
     * [isWriteStillValid] returns false.
     */
    suspend fun addReorderItemsAtomic(
        owner: CartOwner.Account,
        items: List<ReorderCartAddition>,
        isWriteStillValid: () -> Boolean = { true },
    ): CartOperationResult<ReorderCommitSummary> =
        CartOperationResult.InvalidInput("Reorder atomic commit not implemented")
}
