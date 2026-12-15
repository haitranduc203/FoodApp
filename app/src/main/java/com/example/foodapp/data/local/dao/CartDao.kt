package com.example.foodapp.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.example.foodapp.data.local.entity.CartEntity
import com.example.foodapp.data.local.entity.GuestCartMergeEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface CartDao {

    @Query("SELECT * FROM cart_items WHERE owner_key = :ownerKey ORDER BY created_at ASC, id ASC")
    fun observeByOwner(ownerKey: String): Flow<List<CartEntity>>

    @Query("SELECT * FROM cart_items WHERE owner_key = :ownerKey ORDER BY created_at ASC, id ASC")
    suspend fun getByOwner(ownerKey: String): List<CartEntity>

    @Query("SELECT * FROM cart_items WHERE id = :id AND owner_key = :ownerKey LIMIT 1")
    suspend fun findByIdAndOwner(id: Long, ownerKey: String): CartEntity?

    @Query(
        "SELECT * FROM cart_items WHERE owner_key = :ownerKey AND food_id = :foodId AND normalized_note = :normalizedNote LIMIT 1"
    )
    suspend fun findByOwnerFoodAndNote(
        ownerKey: String,
        foodId: String,
        normalizedNote: String,
    ): CartEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insert(entity: CartEntity): Long

    @Update suspend fun update(entity: CartEntity): Int

    @Query("DELETE FROM cart_items WHERE id = :id AND owner_key = :ownerKey")
    suspend fun deleteByIdAndOwner(id: Long, ownerKey: String): Int

    @Query("DELETE FROM cart_items WHERE owner_key = :ownerKey")
    suspend fun deleteAllByOwner(ownerKey: String): Int

    @Query("SELECT * FROM guest_cart_merges WHERE guest_session_id = :guestSessionId LIMIT 1")
    suspend fun findGuestMergeReceipt(guestSessionId: String): GuestCartMergeEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertGuestMergeReceipt(entity: GuestCartMergeEntity)
}
