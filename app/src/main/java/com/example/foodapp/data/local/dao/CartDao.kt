package com.example.foodapp.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.example.foodapp.data.local.entity.CartEntity
import com.example.foodapp.data.local.entity.GuestCartMergeEntity
import com.example.foodapp.data.local.entity.GuestSessionEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface CartDao {

    @Query("SELECT * FROM cart_items WHERE owner_key = :ownerKey ORDER BY created_at ASC, id ASC")
    fun observeByOwner(ownerKey: String): Flow<List<CartEntity>>

    @Query(
        """
        SELECT c.* FROM cart_items c
        INNER JOIN guest_sessions s ON c.owner_key = 'guest:' || s.session_id
        WHERE s.session_id = :sessionId AND s.state = 'ACTIVE'
        ORDER BY c.created_at ASC, c.id ASC
        """
    )
    fun observeActiveGuestItems(sessionId: String): Flow<List<CartEntity>>

    @Query("SELECT * FROM cart_items WHERE owner_key = :ownerKey ORDER BY created_at ASC, id ASC")
    suspend fun getByOwner(ownerKey: String): List<CartEntity>

    @Query(
        """
        SELECT c.* FROM cart_items c
        INNER JOIN guest_sessions s ON c.owner_key = 'guest:' || s.session_id
        WHERE s.session_id = :sessionId AND s.state IN ('ACTIVE', 'PENDING_MERGE')
        ORDER BY c.created_at ASC, c.id ASC
        """
    )
    suspend fun getActiveOrPendingGuestItems(sessionId: String): List<CartEntity>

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

    @Query("SELECT * FROM guest_sessions WHERE active_slot = 1 AND state = 'ACTIVE' LIMIT 1")
    fun observeActiveGuestSession(): Flow<GuestSessionEntity?>

    @Query("SELECT * FROM guest_sessions WHERE active_slot = 1 AND state = 'ACTIVE' LIMIT 1")
    suspend fun findActiveGuestSession(): GuestSessionEntity?

    @Query("SELECT * FROM guest_sessions WHERE session_id = :sessionId LIMIT 1")
    suspend fun findGuestSession(sessionId: String): GuestSessionEntity?

    @Query(
        """
        SELECT * FROM guest_sessions
        WHERE state = 'PENDING_MERGE' AND pending_target_owner_key = :targetOwnerKey
        ORDER BY created_at ASC, session_id ASC
        """
    )
    suspend fun findPendingGuestSessionsForOwner(targetOwnerKey: String): List<GuestSessionEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertGuestSession(entity: GuestSessionEntity)

    @Query(
        """
        UPDATE guest_sessions
        SET state = 'PENDING_MERGE', active_slot = NULL, pending_target_owner_key = :targetOwnerKey
        WHERE session_id = :sessionId
          AND (state = 'ACTIVE' OR (state = 'PENDING_MERGE' AND pending_target_owner_key = :targetOwnerKey))
        """
    )
    suspend fun markGuestSessionPendingMerge(sessionId: String, targetOwnerKey: String): Int

    @Query(
        """
        UPDATE guest_sessions
        SET state = 'ENDED', active_slot = NULL, pending_target_owner_key = NULL, ended_at = :endedAt
        WHERE session_id = :sessionId AND state = 'ACTIVE'
        """
    )
    suspend fun markGuestSessionEnded(sessionId: String, endedAt: Long): Int

    @Query(
        """
        UPDATE guest_sessions
        SET state = 'ENDED', active_slot = NULL, pending_target_owner_key = NULL, ended_at = :endedAt
        WHERE session_id = :sessionId AND state = 'PENDING_MERGE' AND pending_target_owner_key = :targetOwnerKey
        """
    )
    suspend fun markPendingGuestSessionEndedForOwner(
        sessionId: String,
        targetOwnerKey: String,
        endedAt: Long,
    ): Int

    @Query(
        """
        UPDATE guest_sessions
        SET state = 'MERGED', active_slot = NULL, pending_target_owner_key = NULL, ended_at = :endedAt
        WHERE session_id = :sessionId
          AND (state = 'ACTIVE' OR (state = 'PENDING_MERGE' AND pending_target_owner_key = :targetOwnerKey))
        """
    )
    suspend fun markGuestSessionMerged(
        sessionId: String,
        targetOwnerKey: String,
        endedAt: Long,
    ): Int
}
