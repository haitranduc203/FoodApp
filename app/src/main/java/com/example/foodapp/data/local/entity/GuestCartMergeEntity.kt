package com.example.foodapp.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "guest_cart_merges")
data class GuestCartMergeEntity(
    @PrimaryKey @ColumnInfo(name = "guest_session_id") val guestSessionId: String,
    @ColumnInfo(name = "target_owner_key") val targetOwnerKey: String,
    @ColumnInfo(name = "merged_line_count") val mergedLineCount: Int,
    @ColumnInfo(name = "merged_total_quantity") val mergedTotalQuantity: Int,
    @ColumnInfo(name = "merged_at") val mergedAt: Long,
)
