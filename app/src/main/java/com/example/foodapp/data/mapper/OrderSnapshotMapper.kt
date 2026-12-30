package com.example.foodapp.data.mapper

import com.example.foodapp.data.local.dao.PendingCheckoutWithItems
import com.example.foodapp.data.local.entity.PendingCheckoutEntity
import com.example.foodapp.data.local.entity.PendingCheckoutItemEntity
import com.example.foodapp.data.local.entity.PendingCheckoutSnapshotHistoryEntity
import com.example.foodapp.data.repository.StrictJsonParser
import com.example.foodapp.domain.model.AdminAnalyticsEngine
import com.example.foodapp.domain.model.CartRules
import com.example.foodapp.domain.model.DeliveryAddressSnapshot
import com.example.foodapp.domain.model.Order
import com.example.foodapp.domain.model.OrderItem
import com.example.foodapp.domain.model.OrderRules
import com.example.foodapp.domain.model.OrderStatus
import com.example.foodapp.domain.model.OrderStatusEvent
import com.example.foodapp.domain.model.PaymentMethod
import com.example.foodapp.domain.model.PaymentStatus
import com.example.foodapp.domain.model.PendingCheckout
import com.example.foodapp.domain.model.PendingCheckoutItem
import com.example.foodapp.domain.model.PendingCheckoutState
import com.example.foodapp.domain.model.UserRole
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.ServerValue

object OrderSnapshotMapper {

    fun toCreatePayloadMap(
        pending: PendingCheckout,
        timestampValue: Any = ServerValue.TIMESTAMP,
    ): Map<String, Any> {
        val itemsMap = LinkedHashMap<String, Any>(pending.items.size)
        for (item in pending.items.sortedBy { it.lineIndex }) {
            val itemKey = "${OrderRules.ITEM_KEY_PREFIX}${item.lineIndex}"
            itemsMap[itemKey] =
                linkedMapOf<String, Any>(
                    "foodId" to item.foodId,
                    "foodName" to item.foodName,
                    "imagePath" to item.imagePath,
                    "unitPriceVnd" to item.unitPriceVnd,
                    "quantity" to item.quantity,
                    "note" to item.normalizedNote,
                    "lineTotalVnd" to item.lineTotalVnd,
                )
        }

        val deliveryAddressMap =
            linkedMapOf<String, Any>(
                "addressId" to pending.deliveryAddress.addressId,
                "recipientName" to pending.deliveryAddress.recipientName,
                "phone" to pending.deliveryAddress.phone,
                "addressLine" to pending.deliveryAddress.addressLine,
                "note" to pending.deliveryAddress.note,
            )

        val initialEventMap =
            linkedMapOf<String, Any>(
                "eventId" to OrderRules.INITIAL_STATUS_EVENT_ID,
                "status" to OrderStatus.PENDING.name,
                "timestamp" to timestampValue,
                "actorUid" to pending.uid,
                "actorRole" to UserRole.CUSTOMER.name,
                "reason" to "",
            )

        val statusHistoryMap =
            linkedMapOf<String, Any>(OrderRules.INITIAL_STATUS_EVENT_ID to initialEventMap)

        return linkedMapOf<String, Any>(
            "orderId" to pending.orderId,
            "userId" to pending.uid,
            "paymentMethod" to pending.paymentMethod.name,
            "paymentStatus" to PaymentStatus.UNPAID.name,
            "status" to OrderStatus.PENDING.name,
            "subtotal" to pending.subtotalVnd,
            "shippingFee" to pending.shippingFeeVnd,
            "totalAmount" to pending.totalAmountVnd,
            "note" to pending.orderNote,
            "createdAt" to timestampValue,
            "deliveryAddress" to deliveryAddressMap,
            "items" to itemsMap,
            "statusHistory" to statusHistoryMap,
        )
    }

    fun parseOrderSnapshot(expectedOrderId: String, snapshot: DataSnapshot?): Order? {
        if (snapshot == null || !snapshot.exists() || snapshot.value == null) return null
        return parseOrderMap(expectedOrderId = expectedOrderId, rawValue = snapshot.value)
    }

    fun parseOrderMap(expectedOrderId: String, rawValue: Any?): Order? {
        val map = rawValue as? Map<*, *> ?: return null
        val orderId = (map["orderId"] as? String)?.trim().orEmpty()
        if (orderId.isEmpty() || orderId != expectedOrderId.trim()) return null
        val userId = (map["userId"] as? String)?.trim().orEmpty()
        if (userId.isEmpty()) return null

        val paymentMethod =
            PaymentMethod.fromWireValue(map["paymentMethod"] as? String) ?: return null
        val paymentStatus =
            PaymentStatus.fromWireValue(map["paymentStatus"] as? String) ?: return null
        val status = OrderStatus.fromWireValue(map["status"] as? String) ?: return null

        val subtotal = StrictSnapshotValueParser.parseExactLong(map["subtotal"]) ?: return null
        val shippingFee =
            StrictSnapshotValueParser.parseExactLong(map["shippingFee"]) ?: return null
        val totalAmount =
            StrictSnapshotValueParser.parseExactLong(map["totalAmount"]) ?: return null
        val createdAt = StrictSnapshotValueParser.parseExactLong(map["createdAt"]) ?: return null
        if (subtotal <= 0L || shippingFee < 0L || createdAt <= 0L) return null
        val expectedTotal = CartRules.addExactVndOrNull(subtotal, shippingFee) ?: return null
        if (totalAmount != expectedTotal) return null

        val paidAt =
            if (map.containsKey("paidAt") && map["paidAt"] != null) {
                StrictSnapshotValueParser.parseExactLong(map["paidAt"])?.takeIf { it > 0L }
                    ?: return null
            } else {
                null
            }
        if (
            paymentMethod == PaymentMethod.ZALOPAY &&
                (paymentStatus != PaymentStatus.PAID || paidAt == null)
        )
            return null
        val completedAt =
            if (map.containsKey("completedAt") && map["completedAt"] != null) {
                StrictSnapshotValueParser.parseExactLong(map["completedAt"])?.takeIf { it > 0L }
                    ?: return null
            } else {
                null
            }

        val note =
            when (val rawNote = map["note"]) {
                null -> ""
                is String -> rawNote
                else -> return null
            }

        val addressRaw = map["deliveryAddress"] as? Map<*, *> ?: return null
        val deliveryAddress = parseDeliveryAddress(addressRaw) ?: return null

        val itemsRaw = map["items"] as? Map<*, *> ?: return null
        val items = parseItems(itemsRaw) ?: return null
        if (items.isEmpty()) return null
        if (
            !AdminAnalyticsEngine.isValidOrderMoneyAndItems(
                subtotalVnd = subtotal,
                shippingFeeVnd = shippingFee,
                totalAmountVnd = totalAmount,
                items = items,
            )
        ) {
            return null
        }
        if (
            !AdminAnalyticsEngine.isConsistentOrderPaymentAndTimestamps(
                status = status,
                paymentMethod = paymentMethod,
                paymentStatus = paymentStatus,
                createdAt = createdAt,
                paidAt = paidAt,
                completedAt = completedAt,
            )
        ) {
            return null
        }

        val historyRaw = map["statusHistory"] as? Map<*, *> ?: return null
        val statusHistory = parseStatusHistory(historyRaw) ?: return null
        if (statusHistory.isEmpty()) return null

        return Order(
            orderId = orderId,
            userId = userId,
            items = items,
            deliveryAddress = deliveryAddress,
            note = note,
            paymentMethod = paymentMethod,
            subtotalVnd = subtotal,
            shippingFeeVnd = shippingFee,
            totalAmountVnd = totalAmount,
            status = status,
            paymentStatus = paymentStatus,
            createdAt = createdAt,
            paidAt = paidAt,
            completedAt = completedAt,
            statusHistory = statusHistory,
        )
    }

    private fun parseDeliveryAddress(map: Map<*, *>): DeliveryAddressSnapshot? {
        val addressId =
            when (val raw = map["addressId"]) {
                null -> ""
                is String -> raw
                else -> return null
            }
        val recipientName = (map["recipientName"] as? String)?.trim().orEmpty()
        val phone = (map["phone"] as? String)?.trim().orEmpty()
        val addressLine = (map["addressLine"] as? String)?.trim().orEmpty()
        val note =
            when (val raw = map["note"]) {
                null -> ""
                is String -> raw
                else -> return null
            }
        if (recipientName.isEmpty() || phone.isEmpty() || addressLine.isEmpty()) return null
        return DeliveryAddressSnapshot(
            addressId = addressId,
            recipientName = recipientName,
            phone = phone,
            addressLine = addressLine,
            note = note,
        )
    }

    private fun parseItems(rawMap: Map<*, *>): List<OrderItem>? {
        val parsed = mutableListOf<Pair<Int, OrderItem>>()
        for ((keyRaw, valueRaw) in rawMap.entries) {
            val key = (keyRaw as? String)?.trim().orEmpty()
            val itemMap = valueRaw as? Map<*, *> ?: return null
            if (key.isEmpty()) return null

            val foodId = (itemMap["foodId"] as? String)?.trim().orEmpty()
            val foodName = (itemMap["foodName"] as? String)?.trim().orEmpty()
            val imagePath =
                when (val raw = itemMap["imagePath"]) {
                    null -> ""
                    is String -> raw
                    else -> return null
                }
            val unitPriceVnd =
                StrictSnapshotValueParser.parseExactLong(itemMap["unitPriceVnd"]) ?: return null
            val quantity =
                StrictSnapshotValueParser.parseExactInt(itemMap["quantity"]) ?: return null
            val lineTotalVnd =
                StrictSnapshotValueParser.parseExactLong(itemMap["lineTotalVnd"]) ?: return null
            val note =
                when (val raw = itemMap["note"]) {
                    null -> ""
                    is String -> raw
                    else -> return null
                }
            if (foodId.isEmpty() || foodName.isEmpty() || unitPriceVnd <= 0L) return null
            if (!CartRules.isValidLineQuantity(quantity)) return null
            val expectedLineTotal =
                CartRules.multiplyExactVndOrNull(unitPriceVnd, quantity) ?: return null
            if (lineTotalVnd != expectedLineTotal) return null

            val sortIndex =
                key.removePrefix(OrderRules.ITEM_KEY_PREFIX).toIntOrNull() ?: Int.MAX_VALUE
            parsed.add(
                sortIndex to
                    OrderItem(
                        lineKey = key,
                        foodId = foodId,
                        foodName = foodName,
                        imagePath = imagePath,
                        unitPriceVnd = unitPriceVnd,
                        quantity = quantity,
                        note = note,
                        lineTotalVnd = lineTotalVnd,
                    )
            )
        }
        return parsed
            .sortedWith(compareBy<Pair<Int, OrderItem>>({ it.first }, { it.second.lineKey }))
            .map { it.second }
    }

    private fun parseStatusHistory(rawMap: Map<*, *>): List<OrderStatusEvent>? {
        val events = mutableListOf<OrderStatusEvent>()
        for ((keyRaw, valueRaw) in rawMap.entries) {
            val key = (keyRaw as? String)?.trim().orEmpty()
            val eventMap = valueRaw as? Map<*, *> ?: return null
            val eventId = (eventMap["eventId"] as? String)?.trim().orEmpty()
            if (key.isEmpty() || eventId != key) return null

            val status = OrderStatus.fromWireValue(eventMap["status"] as? String) ?: return null
            val timestamp =
                StrictSnapshotValueParser.parseExactLong(eventMap["timestamp"]) ?: return null
            if (timestamp <= 0L) return null
            val actorUid = (eventMap["actorUid"] as? String)?.trim().orEmpty()
            if (actorUid.isEmpty()) return null
            val actorRole =
                when ((eventMap["actorRole"] as? String)?.trim()) {
                    UserRole.CUSTOMER.name -> UserRole.CUSTOMER
                    UserRole.ADMIN.name -> UserRole.ADMIN
                    else -> return null
                }
            val reason =
                when (val raw = eventMap["reason"]) {
                    null -> ""
                    is String -> raw
                    else -> return null
                }
            events.add(
                OrderStatusEvent(
                    eventId = eventId,
                    status = status,
                    timestamp = timestamp,
                    actorUid = actorUid,
                    actorRole = actorRole,
                    reason = reason,
                )
            )
        }
        return events.sortedWith(compareBy<OrderStatusEvent>({ it.timestamp }, { it.eventId }))
    }

    fun toRoomEntities(
        pending: PendingCheckout
    ): Pair<PendingCheckoutEntity, List<PendingCheckoutItemEntity>> {
        val activeSlot =
            if (pending.state.isActive) PendingCheckoutEntity.ACTIVE_SLOT_VALUE else null
        val header =
            PendingCheckoutEntity(
                orderId = pending.orderId,
                uid = pending.uid,
                ownerKey = pending.ownerKey,
                requestId = pending.requestId,
                state = pending.state.name,
                activeSlot = activeSlot,
                recipientName = pending.deliveryAddress.recipientName,
                recipientPhone = pending.deliveryAddress.phone,
                deliveryAddressLine = pending.deliveryAddress.addressLine,
                deliveryAddressNote = pending.deliveryAddress.note,
                deliveryAddressId = pending.deliveryAddress.addressId,
                orderNote = pending.orderNote,
                paymentMethod = pending.paymentMethod.name,
                subtotalVnd = pending.subtotalVnd,
                shippingFeeVnd = pending.shippingFeeVnd,
                totalAmountVnd = pending.totalAmountVnd,
                freeShippingThresholdVnd = pending.freeShippingThresholdVnd,
                minimumOrderVnd = pending.minimumOrderVnd,
                contentFingerprint = pending.contentFingerprint,
                createdAt = pending.createdAt,
                updatedAt = pending.updatedAt,
                completedAt = pending.completedAt,
                lastErrorCode = pending.lastErrorCode,
            )
        val itemEntities =
            pending.items
                .sortedBy { it.lineIndex }
                .map { item ->
                    PendingCheckoutItemEntity(
                        orderId = pending.orderId,
                        lineIndex = item.lineIndex,
                        cartItemId = item.cartItemId,
                        foodId = item.foodId,
                        foodName = item.foodName,
                        imagePath = item.imagePath,
                        unitPriceVnd = item.unitPriceVnd,
                        quantity = item.quantity,
                        normalizedNote = item.normalizedNote,
                        lineTotalVnd = item.lineTotalVnd,
                    )
                }
        return header to itemEntities
    }

    fun fromRoomEntity(record: PendingCheckoutWithItems): PendingCheckout {
        val c = record.checkout
        return PendingCheckout(
            orderId = c.orderId,
            uid = c.uid,
            ownerKey = c.ownerKey,
            requestId = c.requestId,
            state = PendingCheckoutState.fromStorageValue(c.state),
            deliveryAddress =
                DeliveryAddressSnapshot(
                    addressId = c.deliveryAddressId,
                    recipientName = c.recipientName,
                    phone = c.recipientPhone,
                    addressLine = c.deliveryAddressLine,
                    note = c.deliveryAddressNote,
                ),
            orderNote = c.orderNote,
            paymentMethod = PaymentMethod.fromWireValue(c.paymentMethod) ?: PaymentMethod.COD,
            subtotalVnd = c.subtotalVnd,
            shippingFeeVnd = c.shippingFeeVnd,
            totalAmountVnd = c.totalAmountVnd,
            freeShippingThresholdVnd = c.freeShippingThresholdVnd,
            minimumOrderVnd = c.minimumOrderVnd,
            contentFingerprint = c.contentFingerprint,
            items =
                record.items
                    .sortedBy { it.lineIndex }
                    .map { item ->
                        PendingCheckoutItem(
                            lineIndex = item.lineIndex,
                            cartItemId = item.cartItemId,
                            foodId = item.foodId,
                            foodName = item.foodName,
                            imagePath = item.imagePath,
                            unitPriceVnd = item.unitPriceVnd,
                            quantity = item.quantity,
                            normalizedNote = item.normalizedNote,
                            lineTotalVnd = item.lineTotalVnd,
                        )
                    },
            createdAt = c.createdAt,
            updatedAt = c.updatedAt,
            completedAt = c.completedAt,
            lastErrorCode = c.lastErrorCode,
        )
    }

    fun toSnapshotHistoryEntity(
        pending: PendingCheckout,
        recordedAt: Long,
    ): PendingCheckoutSnapshotHistoryEntity =
        PendingCheckoutSnapshotHistoryEntity(
            orderId = pending.orderId,
            uid = pending.uid,
            requestId = pending.requestId,
            contentFingerprint = pending.contentFingerprint,
            subtotalVnd = pending.subtotalVnd,
            shippingFeeVnd = pending.shippingFeeVnd,
            totalAmountVnd = pending.totalAmountVnd,
            itemsJson = encodeSnapshotHistoryItems(pending.items),
            recordedAt = recordedAt,
        )

    fun encodeSnapshotHistoryItems(items: List<PendingCheckoutItem>): String {
        val sorted = items.sortedBy { it.lineIndex }
        val sb = StringBuilder(sorted.size * 160 + 2)
        sb.append('[')
        for ((index, item) in sorted.withIndex()) {
            if (index > 0) sb.append(',')
            sb.append('{')
            sb.append("\"lineIndex\":").append(item.lineIndex).append(',')
            sb.append("\"cartItemId\":").append(item.cartItemId).append(',')
            sb.append("\"foodId\":")
            appendJsonString(sb, item.foodId)
            sb.append(',')
            sb.append("\"foodName\":")
            appendJsonString(sb, item.foodName)
            sb.append(',')
            sb.append("\"imagePath\":")
            appendJsonString(sb, item.imagePath)
            sb.append(',')
            sb.append("\"unitPriceVnd\":").append(item.unitPriceVnd).append(',')
            sb.append("\"quantity\":").append(item.quantity).append(',')
            sb.append("\"normalizedNote\":")
            appendJsonString(sb, item.normalizedNote)
            sb.append(',')
            sb.append("\"lineTotalVnd\":").append(item.lineTotalVnd)
            sb.append('}')
        }
        sb.append(']')
        return sb.toString()
    }

    fun decodeSnapshotHistoryItems(json: String): List<PendingCheckoutItem>? {
        if (json.isBlank()) return null
        val rawList = StrictJsonParser.parseOrNull(json) as? List<*> ?: return null
        if (rawList.isEmpty()) return null
        val decoded = ArrayList<PendingCheckoutItem>(rawList.size)
        for (entry in rawList) {
            val map = entry as? Map<*, *> ?: return null
            val lineIndex = StrictSnapshotValueParser.parseExactInt(map["lineIndex"]) ?: return null
            val cartItemId =
                StrictSnapshotValueParser.parseExactLong(map["cartItemId"]) ?: return null
            val foodId = (map["foodId"] as? String)?.trim().orEmpty()
            val foodName = (map["foodName"] as? String)?.trim().orEmpty()
            val imagePath =
                when (val raw = map["imagePath"]) {
                    null -> ""
                    is String -> raw
                    else -> return null
                }
            val unitPriceVnd =
                StrictSnapshotValueParser.parseExactLong(map["unitPriceVnd"]) ?: return null
            val quantity = StrictSnapshotValueParser.parseExactInt(map["quantity"]) ?: return null
            val normalizedNote =
                when (val raw = map["normalizedNote"]) {
                    null -> ""
                    is String -> raw
                    else -> return null
                }
            val lineTotalVnd =
                StrictSnapshotValueParser.parseExactLong(map["lineTotalVnd"]) ?: return null

            if (lineIndex < 0 || foodId.isEmpty() || foodName.isEmpty() || unitPriceVnd <= 0L) {
                return null
            }
            if (!CartRules.isValidLineQuantity(quantity)) return null
            val expectedLineTotal =
                CartRules.multiplyExactVndOrNull(unitPriceVnd, quantity) ?: return null
            if (lineTotalVnd != expectedLineTotal) return null

            decoded.add(
                PendingCheckoutItem(
                    lineIndex = lineIndex,
                    cartItemId = cartItemId,
                    foodId = foodId,
                    foodName = foodName,
                    imagePath = imagePath,
                    unitPriceVnd = unitPriceVnd,
                    quantity = quantity,
                    normalizedNote = normalizedNote,
                    lineTotalVnd = lineTotalVnd,
                )
            )
        }
        return decoded.sortedBy { it.lineIndex }
    }

    /**
     * Verifies that a server [order] strictly matches a recorded [history] snapshot belonging to
     * [pending]'s exact `(uid, orderId)` pair. Returns the verified historical
     * [PendingCheckoutItem] list (preserving `cartItemId`s for exact cart deduction) if and only if
     * every immutable field and the full SHA-256 content fingerprint match; returns `null`
     * otherwise (fail-closed).
     */
    fun matchesHistoricalSnapshot(
        order: Order,
        pending: PendingCheckout,
        history: PendingCheckoutSnapshotHistoryEntity,
    ): List<PendingCheckoutItem>? {
        if (order.orderId != pending.orderId || order.userId != pending.uid) return null
        if (history.orderId != pending.orderId || history.uid != pending.uid) return null
        if (history.contentFingerprint.isBlank()) return null
        if (order.subtotalVnd != history.subtotalVnd) return null
        if (order.shippingFeeVnd != history.shippingFeeVnd) return null
        if (order.totalAmountVnd != history.totalAmountVnd) return null

        val orderFingerprint = OrderRules.computeOrderFingerprint(order)
        if (orderFingerprint != history.contentFingerprint) return null

        val historicalItems = decodeSnapshotHistoryItems(history.itemsJson) ?: return null
        if (historicalItems.isEmpty()) return null

        val recomputedHistoryFingerprint =
            OrderRules.computeContentFingerprint(
                uid = history.uid,
                deliveryAddress = order.deliveryAddress,
                orderNote = order.note,
                paymentMethod = order.paymentMethod,
                subtotalVnd = history.subtotalVnd,
                shippingFeeVnd = history.shippingFeeVnd,
                totalAmountVnd = history.totalAmountVnd,
                items =
                    historicalItems.map { item ->
                        OrderRules.FingerprintItem(
                            foodId = item.foodId,
                            foodName = item.foodName,
                            unitPriceVnd = item.unitPriceVnd,
                            quantity = item.quantity,
                            note = item.normalizedNote,
                            lineTotalVnd = item.lineTotalVnd,
                        )
                    },
            )
        if (recomputedHistoryFingerprint != history.contentFingerprint) return null
        return historicalItems
    }

    private fun appendJsonString(sb: StringBuilder, value: String) {
        sb.append('"')
        for (ch in value) {
            when (ch) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> {
                    if (ch.code < 0x20) {
                        sb.append("\\u%04x".format(ch.code))
                    } else {
                        sb.append(ch)
                    }
                }
            }
        }
        sb.append('"')
    }
}
