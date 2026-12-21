package com.example.foodapp.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "pending_checkout_items",
    foreignKeys =
        [
            ForeignKey(
                entity = PendingCheckoutEntity::class,
                parentColumns = ["order_id"],
                childColumns = ["order_id"],
                onDelete = ForeignKey.CASCADE,
            )
        ],
    indices =
        [
            Index(
                name = "idx_pending_checkout_items_order_line",
                value = ["order_id", "line_index"],
                unique = true,
            )
        ],
)
data class PendingCheckoutItemEntity(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "id") val id: Long = 0L,
    @ColumnInfo(name = "order_id") val orderId: String,
    @ColumnInfo(name = "line_index") val lineIndex: Int,
    @ColumnInfo(name = "cart_item_id") val cartItemId: Long,
    @ColumnInfo(name = "food_id") val foodId: String,
    @ColumnInfo(name = "food_name") val foodName: String,
    @ColumnInfo(name = "image_path") val imagePath: String,
    @ColumnInfo(name = "unit_price_vnd") val unitPriceVnd: Long,
    @ColumnInfo(name = "quantity") val quantity: Int,
    @ColumnInfo(name = "normalized_note") val normalizedNote: String,
    @ColumnInfo(name = "line_total_vnd") val lineTotalVnd: Long,
)
