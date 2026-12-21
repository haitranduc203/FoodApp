package com.example.foodapp.data.mapper

import com.example.foodapp.domain.model.DeliveryAddressSnapshot
import com.example.foodapp.domain.model.OrderRules
import com.example.foodapp.domain.model.OrderStatus
import com.example.foodapp.domain.model.PaymentMethod
import com.example.foodapp.domain.model.PaymentStatus
import com.example.foodapp.domain.model.PendingCheckout
import com.example.foodapp.domain.model.PendingCheckoutItem
import com.example.foodapp.domain.model.PendingCheckoutState
import com.example.foodapp.domain.model.UserRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OrderSnapshotMapperTest {

    private fun samplePending(
        orderId: String = "11111111-1111-4111-8111-111111111111"
    ): PendingCheckout {
        val address =
            DeliveryAddressSnapshot(
                addressId = "addr_1",
                recipientName = "Nguyễn Văn A",
                phone = "0901234567",
                addressLine = "125 Nguyễn Thị Minh Khai, Quận 1",
                note = "Gọi trước",
            )
        val item =
            PendingCheckoutItem(
                lineIndex = 0,
                cartItemId = 10L,
                foodId = "food_001",
                foodName = "Pizza Margherita",
                imagePath = "file:///android_asset/food/margherita.jpg",
                unitPriceVnd = 89_000L,
                quantity = 2,
                normalizedNote = "Ít cay",
                lineTotalVnd = 178_000L,
            )
        val fp =
            OrderRules.computeContentFingerprint(
                uid = "uid-a",
                deliveryAddress = address,
                orderNote = "Giao giờ trưa",
                paymentMethod = PaymentMethod.COD,
                subtotalVnd = 178_000L,
                shippingFeeVnd = 0L,
                totalAmountVnd = 178_000L,
                items =
                    listOf(
                        OrderRules.FingerprintItem(
                            foodId = item.foodId,
                            foodName = item.foodName,
                            unitPriceVnd = item.unitPriceVnd,
                            quantity = item.quantity,
                            note = item.normalizedNote,
                            lineTotalVnd = item.lineTotalVnd,
                        )
                    ),
            )
        return PendingCheckout(
            orderId = orderId,
            uid = "uid-a",
            ownerKey = "user:uid-a",
            state = PendingCheckoutState.PREPARED,
            deliveryAddress = address,
            orderNote = "Giao giờ trưa",
            paymentMethod = PaymentMethod.COD,
            subtotalVnd = 178_000L,
            shippingFeeVnd = 0L,
            totalAmountVnd = 178_000L,
            freeShippingThresholdVnd = 150_000L,
            minimumOrderVnd = 30_000L,
            contentFingerprint = fp,
            items = listOf(item),
            createdAt = 1_000L,
            updatedAt = 1_000L,
        )
    }

    @Test
    fun createPayloadRoundTripsAndMatchesPendingFingerprint() {
        val pending = samplePending()
        val payload =
            OrderSnapshotMapper.toCreatePayloadMap(pending, timestampValue = 1_797_210_000_000L)

        val parsed = OrderSnapshotMapper.parseOrderMap(pending.orderId, payload)
        assertNotNull(parsed)
        assertEquals(pending.orderId, parsed!!.orderId)
        assertEquals(OrderStatus.PENDING, parsed.status)
        assertEquals(PaymentStatus.UNPAID, parsed.paymentStatus)
        assertEquals(PaymentMethod.COD, parsed.paymentMethod)
        assertEquals(1, parsed.statusHistory.size)
        assertEquals(OrderRules.INITIAL_STATUS_EVENT_ID, parsed.statusHistory.single().eventId)
        assertEquals(UserRole.CUSTOMER, parsed.statusHistory.single().actorRole)
        assertTrue(OrderRules.matchesPending(parsed, pending))

        // Tampering totalAmount breaks fingerprint match
        assertFalse(OrderRules.matchesPending(parsed.copy(totalAmountVnd = 179_000L), pending))
    }

    @Test
    fun parseOrderMapRejectsFractionalNumbersAndInconsistentTotals() {
        val pending = samplePending()
        val payload =
            OrderSnapshotMapper.toCreatePayloadMap(pending, timestampValue = 1_797_210_000_000L)
                .toMutableMap()

        // Fractional subtotal rejected
        val fractional = payload.toMutableMap().apply { put("subtotal", 178000.5) }
        assertNull(OrderSnapshotMapper.parseOrderMap(pending.orderId, fractional))

        // Mismatched totalAmount != subtotal + shippingFee rejected
        val badTotal = payload.toMutableMap().apply { put("totalAmount", 100_000L) }
        assertNull(OrderSnapshotMapper.parseOrderMap(pending.orderId, badTotal))

        // Wrong expectedOrderId rejected
        assertNull(
            OrderSnapshotMapper.parseOrderMap("22222222-2222-4222-8222-222222222222", payload)
        )
    }
}
