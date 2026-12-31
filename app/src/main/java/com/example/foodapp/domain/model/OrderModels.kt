package com.example.foodapp.domain.model

import java.security.MessageDigest

enum class OrderStatus {
    PENDING,
    CONFIRMED,
    PREPARING,
    DELIVERING,
    COMPLETED,
    CANCELLED,
    REJECTED,
    DELIVERY_FAILED;

    val isTerminal: Boolean
        get() =
            this == COMPLETED || this == CANCELLED || this == REJECTED || this == DELIVERY_FAILED

    companion object {
        fun fromWireValue(raw: String?): OrderStatus? =
            entries.firstOrNull { it.name == raw?.trim() }
    }
}

enum class PaymentMethod {
    COD,
    ZALOPAY;

    companion object {
        fun fromWireValue(raw: String?): PaymentMethod? =
            entries.firstOrNull { it.name == raw?.trim() }
    }
}

enum class PaymentStatus {
    UNPAID,
    PAID;

    companion object {
        fun fromWireValue(raw: String?): PaymentStatus? =
            entries.firstOrNull { it.name == raw?.trim() }
    }
}

enum class OrderRefundStatus {
    REQUESTING,
    VERIFICATION_REQUIRED,
    PROCESSING,
    REFUNDED,
    FAILED;

    companion object {
        fun fromWireValue(raw: String?): OrderRefundStatus? =
            entries.firstOrNull { it.name == raw?.trim() }
    }
}

enum class OrderRefundErrorKind {
    PERMISSION_DENIED,
    NETWORK_OR_OFFLINE,
    MALFORMED_DATA,
    UNKNOWN,
}

sealed interface OrderRefundState {
    data object Loading : OrderRefundState

    data object NotRequested : OrderRefundState

    data class Loaded(val info: OrderRefundInfo) : OrderRefundState

    data class Error(val kind: OrderRefundErrorKind, val cause: Throwable? = null) :
        OrderRefundState
}

data class OrderRefundInfo(
    val orderId: String,
    val status: OrderRefundStatus,
    val amountVnd: Long,
    val mRefundId: String = "",
    val refundId: String = "",
    val returnCode: Int = 0,
    val subReturnCode: Int = 0,
    val message: String = "",
    val requestedAt: Long = 0L,
    val updatedAt: Long = 0L,
    val attempt: Int = 1,
    val version: Int = 1,
)

data class DeliveryAddressSnapshot(
    val addressId: String = "",
    val recipientName: String,
    val phone: String,
    val addressLine: String,
    val note: String = "",
)

data class OrderItem(
    val lineKey: String,
    val foodId: String,
    val foodName: String,
    val imagePath: String,
    val unitPriceVnd: Long,
    val quantity: Int,
    val note: String = "",
    val lineTotalVnd: Long = CartRules.multiplyExactLineTotalVnd(unitPriceVnd, quantity),
)

data class OrderStatusEvent(
    val eventId: String,
    val status: OrderStatus,
    val timestamp: Long,
    val actorUid: String,
    val actorRole: UserRole,
    val reason: String = "",
)

data class Order(
    val orderId: String,
    val userId: String,
    val items: List<OrderItem>,
    val deliveryAddress: DeliveryAddressSnapshot,
    val note: String = "",
    val paymentMethod: PaymentMethod = PaymentMethod.COD,
    val subtotalVnd: Long,
    val shippingFeeVnd: Long,
    val totalAmountVnd: Long,
    val status: OrderStatus,
    val paymentStatus: PaymentStatus,
    val createdAt: Long,
    val paidAt: Long? = null,
    val completedAt: Long? = null,
    val statusHistory: List<OrderStatusEvent>,
)

object OrderRules {
    const val INITIAL_STATUS_EVENT_ID: String = "evt_created"
    const val ITEM_KEY_PREFIX: String = "item_"
    const val MAX_ORDER_NOTE_LENGTH: Int = 300
    const val MAX_REASON_LENGTH: Int = 300

    private val UUID_V4_REGEX =
        Regex(
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-4[0-9a-fA-F]{3}-[89abAB][0-9a-fA-F]{3}-[0-9a-fA-F]{12}$"
        )

    fun normalizeOrderNote(raw: String?): String = raw?.trim().orEmpty()

    fun isValidOrderNote(raw: String?): Boolean {
        val normalized = normalizeOrderNote(raw)
        return normalized.length <= MAX_ORDER_NOTE_LENGTH &&
            normalized.none { (it.code < 0x20 && it != '\n') || it.code == 0x7F }
    }

    fun isValidOrderId(orderId: String?): Boolean {
        val clean = orderId?.trim().orEmpty()
        return clean.isNotEmpty() && UUID_V4_REGEX.matches(clean)
    }

    /**
     * Deterministic SHA-256 content fingerprint binding owner UID, delivery snapshot, order note,
     * payment method, totals, and ordered line snapshots so server-existing orders can be verified
     * against a local [PendingCheckout] before accepting them as confirmed or deducting the cart.
     */
    fun computeContentFingerprint(
        uid: String,
        deliveryAddress: DeliveryAddressSnapshot,
        orderNote: String,
        paymentMethod: PaymentMethod,
        subtotalVnd: Long,
        shippingFeeVnd: Long,
        totalAmountVnd: Long,
        items: List<FingerprintItem>,
    ): String {
        val canonical = buildString {
            append("uid=").append(uid.trim()).append('\n')
            append("pm=").append(paymentMethod.name).append('\n')
            append("sub=").append(subtotalVnd).append('\n')
            append("ship=").append(shippingFeeVnd).append('\n')
            append("tot=").append(totalAmountVnd).append('\n')
            append("note=").append(normalizeOrderNote(orderNote)).append('\n')
            append("addr_id=").append(deliveryAddress.addressId.trim()).append('\n')
            append("addr_name=").append(deliveryAddress.recipientName.trim()).append('\n')
            append("addr_phone=").append(deliveryAddress.phone.trim()).append('\n')
            append("addr_line=").append(deliveryAddress.addressLine.trim()).append('\n')
            append("addr_note=").append(deliveryAddress.note.trim()).append('\n')
            val sortedItems =
                items.sortedWith(
                    compareBy<FingerprintItem>(
                        { it.foodId.trim() },
                        { CartRules.normalizeNote(it.note) },
                        { it.unitPriceVnd },
                        { it.quantity },
                        { it.foodName.trim() },
                    )
                )
            for (item in sortedItems) {
                append("item=")
                    .append(item.foodId.trim())
                    .append('|')
                    .append(item.foodName.trim())
                    .append('|')
                    .append(item.unitPriceVnd)
                    .append('|')
                    .append(item.quantity)
                    .append('|')
                    .append(CartRules.normalizeNote(item.note))
                    .append('|')
                    .append(item.lineTotalVnd)
                    .append('\n')
            }
        }
        val digest =
            MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(Charsets.UTF_8))
        return digest.joinToString(separator = "") { byte -> "%02x".format(byte) }
    }

    data class FingerprintItem(
        val foodId: String,
        val foodName: String,
        val unitPriceVnd: Long,
        val quantity: Int,
        val note: String,
        val lineTotalVnd: Long,
    )

    fun computeOrderFingerprint(order: Order): String =
        computeContentFingerprint(
            uid = order.userId,
            deliveryAddress = order.deliveryAddress,
            orderNote = order.note,
            paymentMethod = order.paymentMethod,
            subtotalVnd = order.subtotalVnd,
            shippingFeeVnd = order.shippingFeeVnd,
            totalAmountVnd = order.totalAmountVnd,
            items =
                order.items.map {
                    FingerprintItem(
                        foodId = it.foodId,
                        foodName = it.foodName,
                        unitPriceVnd = it.unitPriceVnd,
                        quantity = it.quantity,
                        note = it.note,
                        lineTotalVnd = it.lineTotalVnd,
                    )
                },
        )

    fun matchesPending(order: Order, pending: PendingCheckout): Boolean {
        if (order.orderId != pending.orderId) return false
        if (order.userId != pending.uid) return false
        if (order.paymentMethod != pending.paymentMethod) return false
        if (order.subtotalVnd != pending.subtotalVnd) return false
        if (order.shippingFeeVnd != pending.shippingFeeVnd) return false
        if (order.totalAmountVnd != pending.totalAmountVnd) return false
        return computeOrderFingerprint(order) == pending.contentFingerprint
    }
}
