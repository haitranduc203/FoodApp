package com.example.foodapp.data.local.dao

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Relation
import androidx.room.Transaction
import androidx.room.Update
import com.example.foodapp.data.local.entity.PendingCheckoutEntity
import com.example.foodapp.data.local.entity.PendingCheckoutItemEntity
import com.example.foodapp.data.local.entity.PendingCheckoutSnapshotHistoryEntity
import kotlinx.coroutines.flow.Flow

data class PendingCheckoutWithItems(
    @Embedded val checkout: PendingCheckoutEntity,
    @Relation(parentColumn = "order_id", entityColumn = "order_id")
    val items: List<PendingCheckoutItemEntity>,
)

@Dao
interface PendingCheckoutDao {

    @Transaction
    @Query("SELECT * FROM pending_checkouts WHERE uid = :uid AND active_slot = 1 LIMIT 1")
    fun observeActiveForUid(uid: String): Flow<PendingCheckoutWithItems?>

    @Transaction
    @Query("SELECT * FROM pending_checkouts WHERE uid = :uid AND active_slot = 1 LIMIT 1")
    suspend fun findActiveForUid(uid: String): PendingCheckoutWithItems?

    @Transaction
    @Query("SELECT * FROM pending_checkouts WHERE order_id = :orderId AND uid = :uid LIMIT 1")
    suspend fun findByOrderIdAndUid(orderId: String, uid: String): PendingCheckoutWithItems?

    @Transaction
    @Query(
        """
        SELECT * FROM pending_checkouts
        WHERE uid = :uid AND request_id = :requestId AND request_id != ''
        ORDER BY updated_at DESC
        LIMIT 1
        """
    )
    suspend fun findByUidAndRequestId(uid: String, requestId: String): PendingCheckoutWithItems?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertCheckout(entity: PendingCheckoutEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertItems(items: List<PendingCheckoutItemEntity>)

    @Update suspend fun updateCheckout(entity: PendingCheckoutEntity): Int

    @Query("DELETE FROM pending_checkout_items WHERE order_id = :orderId")
    suspend fun deleteItemsByOrderId(orderId: String): Int

    @Query(
        """
        UPDATE pending_checkouts
        SET state = :newState,
            last_error_code = :lastErrorCode,
            updated_at = :updatedAt
        WHERE order_id = :orderId AND uid = :uid AND active_slot = 1
        """
    )
    suspend fun updateActiveState(
        orderId: String,
        uid: String,
        newState: String,
        lastErrorCode: String?,
        updatedAt: Long,
    ): Int

    @Query(
        """
        UPDATE pending_checkouts
        SET state = 'COMPLETED',
            active_slot = NULL,
            completed_at = :completedAt,
            updated_at = :completedAt,
            last_error_code = NULL
        WHERE order_id = :orderId AND uid = :uid AND active_slot = 1
        """
    )
    suspend fun markCompleted(orderId: String, uid: String, completedAt: Long): Int

    @Query(
        """
        UPDATE pending_checkouts
        SET state = 'CANCELLED',
            active_slot = NULL,
            updated_at = :updatedAt,
            last_error_code = NULL
        WHERE order_id = :orderId
          AND uid = :uid
          AND active_slot = 1
          AND state != 'CONFIRMED_PENDING_LOCAL_CLEANUP'
        """
    )
    suspend fun markCancelledIfNotConfirmed(orderId: String, uid: String, updatedAt: Long): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSnapshotHistory(entity: PendingCheckoutSnapshotHistoryEntity): Long

    @Query(
        """
        SELECT * FROM pending_checkout_snapshot_history
        WHERE order_id = :orderId
          AND uid = :uid
          AND content_fingerprint = :contentFingerprint
        LIMIT 1
        """
    )
    suspend fun findSnapshotHistoryByFingerprint(
        orderId: String,
        uid: String,
        contentFingerprint: String,
    ): PendingCheckoutSnapshotHistoryEntity?

    @Query(
        """
        SELECT * FROM pending_checkout_snapshot_history
        WHERE order_id = :orderId AND uid = :uid
        ORDER BY recorded_at ASC, history_id ASC
        """
    )
    suspend fun findSnapshotHistoryByOrderId(
        orderId: String,
        uid: String,
    ): List<PendingCheckoutSnapshotHistoryEntity>

    @Query("DELETE FROM pending_checkout_snapshot_history WHERE order_id = :orderId")
    suspend fun deleteSnapshotHistoryByOrderId(orderId: String): Int
}
