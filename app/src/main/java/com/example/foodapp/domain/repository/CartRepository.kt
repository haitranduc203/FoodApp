package com.example.foodapp.domain.repository

import com.example.foodapp.domain.model.CartItem
import com.example.foodapp.domain.model.CartMergeResult
import com.example.foodapp.domain.model.CartOperationResult
import com.example.foodapp.domain.model.CartOwner
import com.example.foodapp.domain.model.Food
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

    suspend fun removeItem(owner: CartOwner, cartItemId: Long): CartOperationResult<Unit>

    suspend fun clearCart(owner: CartOwner): CartOperationResult<Int>

    suspend fun mergeGuestCartToAccount(
        guestSessionId: String,
        targetOwner: CartOwner.Account,
    ): CartMergeResult
}
