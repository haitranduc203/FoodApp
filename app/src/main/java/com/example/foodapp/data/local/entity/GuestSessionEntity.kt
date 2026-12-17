package com.example.foodapp.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Persisted guest cart session lifecycle inside Room SQLite.
 *
 * Keeping guest session state in the same Room database as `cart_items` and `guest_cart_merges`
 * guarantees atomic ACID transitions (zero split-brain with external preferences) and enforces two
 * database-level invariants:
 * 1. Primary key on `session_id` ensures ended/merged session IDs can never be reused.
 * 2. Unique index on `active_slot` (`1` when `state == "ACTIVE"`, `NULL` otherwise) ensures at most
 *    one active guest session exists at any time in SQLite.
 */
@Entity(
    tableName = "guest_sessions",
    indices =
        [
            Index(
                name = "idx_guest_sessions_single_active",
                value = ["active_slot"],
                unique = true,
            ),
            Index(name = "idx_guest_sessions_pending_owner", value = ["pending_target_owner_key"]),
        ],
)
data class GuestSessionEntity(
    @PrimaryKey @ColumnInfo(name = "session_id") val sessionId: String,
    @ColumnInfo(name = "state") val state: String,
    @ColumnInfo(name = "active_slot") val activeSlot: Int?,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "ended_at") val endedAt: Long?,
    @ColumnInfo(name = "pending_target_owner_key") val pendingTargetOwnerKey: String? = null,
) {
    companion object {
        const val STATE_ACTIVE: String = "ACTIVE"
        const val STATE_PENDING_MERGE: String = "PENDING_MERGE"
        const val STATE_ENDED: String = "ENDED"
        const val STATE_MERGED: String = "MERGED"
        const val ACTIVE_SLOT_VALUE: Int = 1
    }
}
