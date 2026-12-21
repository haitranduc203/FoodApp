package com.example.foodapp.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Durable local record of an in-flight or completed COD checkout request in Room SQLite.
 *
 * Enforces two database-level invariants:
 * 1. `order_id` primary key (UUID v4) guarantees a logical checkout never creates duplicate rows.
 * 2. Unique index `idx_pending_checkouts_uid_active(uid, active_slot)` (`active_slot = 1` for
 *    non-terminal states, `NULL` for `COMPLETED`/`CANCELLED`) guarantees at most ONE active
 *    checkout per account while keeping Account A and Account B completely isolated.
 */
@Entity(
    tableName = "pending_checkouts",
    indices =
        [
            Index(
                name = "idx_pending_checkouts_uid_active",
                value = ["uid", "active_slot"],
                unique = true,
            ),
            Index(name = "idx_pending_checkouts_uid_updated", value = ["uid", "updated_at"]),
            Index(name = "idx_pending_checkouts_uid_request", value = ["uid", "request_id"]),
        ],
)
data class PendingCheckoutEntity(
    @PrimaryKey @ColumnInfo(name = "order_id") val orderId: String,
    @ColumnInfo(name = "uid") val uid: String,
    @ColumnInfo(name = "owner_key") val ownerKey: String,
    @ColumnInfo(name = "request_id", defaultValue = "") val requestId: String = "",
    @ColumnInfo(name = "state") val state: String,
    @ColumnInfo(name = "active_slot") val activeSlot: Int?,
    @ColumnInfo(name = "recipient_name") val recipientName: String,
    @ColumnInfo(name = "recipient_phone") val recipientPhone: String,
    @ColumnInfo(name = "delivery_address_line") val deliveryAddressLine: String,
    @ColumnInfo(name = "delivery_address_note") val deliveryAddressNote: String,
    @ColumnInfo(name = "delivery_address_id") val deliveryAddressId: String,
    @ColumnInfo(name = "order_note") val orderNote: String,
    @ColumnInfo(name = "payment_method") val paymentMethod: String,
    @ColumnInfo(name = "subtotal_vnd") val subtotalVnd: Long,
    @ColumnInfo(name = "shipping_fee_vnd") val shippingFeeVnd: Long,
    @ColumnInfo(name = "total_amount_vnd") val totalAmountVnd: Long,
    @ColumnInfo(name = "free_shipping_threshold_vnd") val freeShippingThresholdVnd: Long,
    @ColumnInfo(name = "minimum_order_vnd") val minimumOrderVnd: Long,
    @ColumnInfo(name = "content_fingerprint") val contentFingerprint: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    @ColumnInfo(name = "completed_at") val completedAt: Long? = null,
    @ColumnInfo(name = "last_error_code") val lastErrorCode: String? = null,
) {
    companion object {
        const val ACTIVE_SLOT_VALUE: Int = 1
    }
}
