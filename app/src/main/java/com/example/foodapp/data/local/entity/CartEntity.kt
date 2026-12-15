package com.example.foodapp.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "cart_items",
    indices =
        [
            Index(
                name = "idx_cart_items_owner_food_note",
                value = ["owner_key", "food_id", "normalized_note"],
                unique = true,
            ),
            Index(name = "idx_cart_items_owner_order", value = ["owner_key", "created_at", "id"]),
        ],
)
data class CartEntity(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "id") val id: Long = 0L,
    @ColumnInfo(name = "owner_key") val ownerKey: String,
    @ColumnInfo(name = "food_id") val foodId: String,
    @ColumnInfo(name = "food_name") val foodName: String,
    @ColumnInfo(name = "image_path") val imagePath: String,
    @ColumnInfo(name = "unit_price_vnd") val unitPriceVnd: Long,
    @ColumnInfo(name = "quantity") val quantity: Int,
    @ColumnInfo(name = "normalized_note") val normalizedNote: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)
