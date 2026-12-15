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
    ): CartOperationResult<CartItem>

    suspend fun updateItemQuantity(
        owner: CartOwner,
        cartItemId: Long,
        newQuantity: Int,
    ): CartOperationResult<CartItem>

    suspend fun updateItemNote(
        owner: CartOwner,
        cartItemId: Long,
        newNote: String?,
    ): CartOperationResult<CartItem>

    suspend fun removeItem(owner: CartOwner, cartItemId: Long): CartOperationResult<Unit>

    suspend fun clearCart(owner: CartOwner): CartOperationResult<Int>

    suspend fun mergeGuestCartToAccount(
        guestSessionId: String,
        targetOwner: CartOwner.Account,
    ): CartMergeResult
}
