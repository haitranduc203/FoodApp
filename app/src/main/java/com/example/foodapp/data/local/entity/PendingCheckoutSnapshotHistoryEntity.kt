package com.example.foodapp.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Durable history of confirmed checkout snapshots for an active [PendingCheckoutEntity].
 *
 * Whenever a pending checkout is prepared or repriced, its confirmed snapshot (money totals, items
 * with `cartItemId`s, and full SHA-256 `content_fingerprint`) is recorded here inside the same Room
 * transaction. If an earlier in-flight submission commits on Firebase RTDB after a reprice has
 * already replaced the active snapshot in `pending_checkouts`, authoritative server verification
 * can still match the committed order against the historical confirmed snapshot for the exact
 * `(uid, order_id, content_fingerprint)`, reconcile Room to that snapshot, deduct the committed
 * cart quantities exactly once, and unlock checkout cleanly.
 */
@Entity(
    tableName = "pending_checkout_snapshot_history",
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
                name = "idx_pending_history_uid_order_fp",
                value = ["uid", "order_id", "content_fingerprint"],
                unique = true,
            ),
            Index(name = "idx_pending_history_order_id", value = ["order_id"]),
        ],
)
data class PendingCheckoutSnapshotHistoryEntity(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "history_id") val historyId: Long = 0L,
    @ColumnInfo(name = "order_id") val orderId: String,
    @ColumnInfo(name = "uid") val uid: String,
    @ColumnInfo(name = "request_id", defaultValue = "") val requestId: String = "",
    @ColumnInfo(name = "content_fingerprint") val contentFingerprint: String,
    @ColumnInfo(name = "subtotal_vnd") val subtotalVnd: Long,
    @ColumnInfo(name = "shipping_fee_vnd") val shippingFeeVnd: Long,
    @ColumnInfo(name = "total_amount_vnd") val totalAmountVnd: Long,
    @ColumnInfo(name = "items_json") val itemsJson: String,
    @ColumnInfo(name = "recorded_at") val recordedAt: Long,
)
