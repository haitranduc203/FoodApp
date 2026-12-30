package com.example.foodapp.feature.order

import com.example.foodapp.R
import com.example.foodapp.core.ui.motion.FoodAppMotionConfig
import com.example.foodapp.core.ui.motion.MotionSessionKey
import com.example.foodapp.core.ui.motion.OneShotMotionDecision
import com.example.foodapp.core.ui.motion.OneShotMotionGate
import com.example.foodapp.domain.model.DeliveryAddressSnapshot
import com.example.foodapp.domain.model.Order
import com.example.foodapp.domain.model.OrderItem
import com.example.foodapp.domain.model.OrderStatus
import com.example.foodapp.domain.model.OrderStatusEvent
import com.example.foodapp.domain.model.PaymentMethod
import com.example.foodapp.domain.model.PaymentStatus
import com.example.foodapp.domain.model.PendingCheckoutState
import com.example.foodapp.domain.model.UserAddress
import com.example.foodapp.domain.model.UserRole
import com.example.foodapp.domain.usecase.CheckoutBlockReason
import com.example.foodapp.domain.usecase.CheckoutQuote
import com.example.foodapp.domain.usecase.QuoteChangeDetail
import com.example.foodapp.feature.checkout.CheckoutAddressState
import com.example.foodapp.feature.checkout.CheckoutScreenUiState
import com.example.foodapp.feature.checkout.CheckoutSubmitButtonVisualState
import com.example.foodapp.feature.checkout.CheckoutValidationTarget
import com.example.foodapp.feature.checkout.resolveCheckoutSubmitButtonState
import com.example.foodapp.feature.checkout.resolveCheckoutValidationErrorSignature
import com.example.foodapp.feature.checkout.resolveCheckoutValidationScrollTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Task113CheckoutOrderMotionUnitTest {

    private fun sampleQuote(): CheckoutQuote =
        CheckoutQuote(
            lines = emptyList(),
            subtotalVnd = 120_000L,
            shippingFeeVnd = 15_000L,
            totalAmountVnd = 135_000L,
            freeShippingThresholdVnd = 150_000L,
            amountToFreeShippingVnd = 30_000L,
            isFreeShippingApplied = false,
            minimumOrderVnd = 30_000L,
        )

    private fun sampleOrder(
        orderId: String = "ord_task113_001",
        userId: String = "uid_customer_a",
        status: OrderStatus = OrderStatus.PENDING,
        paymentStatus: PaymentStatus = PaymentStatus.UNPAID,
        createdAt: Long = 1_760_000_000_000L,
        history: List<OrderStatusEvent> =
            listOf(
                OrderStatusEvent(
                    eventId = "evt_1",
                    status = OrderStatus.PENDING,
                    timestamp = createdAt,
                    actorUid = userId,
                    actorRole = UserRole.CUSTOMER,
                    reason = "",
                )
            ),
    ): Order =
        Order(
            orderId = orderId,
            userId = userId,
            items =
                listOf(
                    OrderItem(
                        lineKey = "item_0",
                        foodId = "food_001",
                        foodName = "Pizza Pepperoni",
                        imagePath = "file:///android_asset/food/Pepperoni.jpg",
                        unitPriceVnd = 89_000L,
                        quantity = 1,
                        note = "",
                        lineTotalVnd = 89_000L,
                    )
                ),
            deliveryAddress =
                DeliveryAddressSnapshot(
                    recipientName = "Nguyen Van A",
                    phone = "0901234567",
                    addressLine = "123 Le Loi, Q1",
                    note = "",
                ),
            note = "",
            paymentMethod = PaymentMethod.COD,
            subtotalVnd = 89_000L,
            shippingFeeVnd = 15_000L,
            totalAmountVnd = 104_000L,
            status = status,
            paymentStatus = paymentStatus,
            createdAt = createdAt,
            paidAt = if (paymentStatus == PaymentStatus.PAID) createdAt + 1_000L else null,
            completedAt = if (status == OrderStatus.COMPLETED) createdAt + 1_000L else null,
            statusHistory = history,
        )

    @Test
    fun checkoutSubmitButtonState_transitionsAcrossRealStatesWithoutFakeSuccess() {
        val quote = sampleQuote()
        val readyState =
            CheckoutScreenUiState(
                isLoading = false,
                isEmptyCart = false,
                activeQuote = quote,
                addressState =
                    CheckoutAddressState.Loaded(
                        addresses = emptyList(),
                        selectedAddress =
                            UserAddress(
                                id = "addr_1",
                                recipientName = "An",
                                phone = "0901234567",
                                addressLine = "10 Nguyen Hue",
                                note = "",
                                isDefault = true,
                            ),
                    ),
            )
        assertEquals(
            CheckoutSubmitButtonVisualState.IDLE,
            resolveCheckoutSubmitButtonState(readyState),
        )
        assertEquals(
            CheckoutSubmitButtonVisualState.PROCESSING,
            resolveCheckoutSubmitButtonState(readyState.copy(isSubmitting = true)),
        )
        assertEquals(
            CheckoutSubmitButtonVisualState.ERROR,
            resolveCheckoutSubmitButtonState(
                readyState.copy(
                    isFeedbackError = true,
                    feedbackMessageResId = R.string.checkout_block_unverified,
                )
            ),
        )
        assertEquals(
            CheckoutSubmitButtonVisualState.BLOCKED,
            resolveCheckoutSubmitButtonState(
                readyState.copy(blockingReasons = listOf(CheckoutBlockReason.StorePaused))
            ),
        )
        val pendingCheckout =
            quote.toPendingCheckout(
                orderId = "11111111-1111-4111-8111-111111111111",
                uid = "uid_a",
                address =
                    DeliveryAddressSnapshot(
                        addressId = "addr_1",
                        recipientName = "An",
                        phone = "0901234567",
                        addressLine = "10 Nguyen Hue",
                        note = "",
                    ),
                orderNote = "",
                nowMillis = 100L,
                state = PendingCheckoutState.SUBMITTING,
            )
        assertEquals(
            CheckoutSubmitButtonVisualState.VERIFYING_PENDING,
            resolveCheckoutSubmitButtonState(
                readyState.copy(activePendingCheckout = pendingCheckout)
            ),
        )
    }

    @Test
    fun checkoutValidationTargetAndSignature_prioritizeNoteAddressQuoteAndBlocking() {
        val clean =
            CheckoutScreenUiState(
                isLoading = false,
                addressState =
                    CheckoutAddressState.Loaded(
                        addresses = emptyList(),
                        selectedAddress =
                            UserAddress(
                                id = "addr_1",
                                recipientName = "An",
                                phone = "0901234567",
                                addressLine = "10 Nguyen Hue",
                                note = "",
                                isDefault = true,
                            ),
                    ),
                activeQuote = sampleQuote(),
            )
        assertNull(resolveCheckoutValidationScrollTarget(clean))
        assertNull(resolveCheckoutValidationErrorSignature(clean))

        val blockedStore = clean.copy(blockingReasons = listOf(CheckoutBlockReason.StorePaused))
        assertEquals(
            CheckoutValidationTarget.BLOCKING_REASONS,
            resolveCheckoutValidationScrollTarget(blockedStore),
        )

        val quoteChanged =
            blockedStore.copy(
                quoteChangesRequiringConfirmation =
                    listOf(QuoteChangeDetail.TotalChanged(100_000L, 120_000L))
            )
        assertEquals(
            CheckoutValidationTarget.QUOTE_CHANGED,
            resolveCheckoutValidationScrollTarget(quoteChanged),
        )

        val missingAddress = quoteChanged.copy(addressState = CheckoutAddressState.Empty)
        assertEquals(
            CheckoutValidationTarget.ADDRESS,
            resolveCheckoutValidationScrollTarget(missingAddress),
        )

        val invalidNote =
            missingAddress.copy(orderNoteErrorResId = R.string.checkout_order_note_invalid)
        assertEquals(
            CheckoutValidationTarget.ORDER_NOTE,
            resolveCheckoutValidationScrollTarget(invalidNote),
        )
        assertNotEquals(
            resolveCheckoutValidationErrorSignature(missingAddress),
            resolveCheckoutValidationErrorSignature(invalidNote),
        )
    }

    @Test
    fun orderSuccessCelebrationGate_requiresServerConfirmedCustomerOwnedActiveOrder() {
        val validCodUnpaid =
            sampleOrder(status = OrderStatus.PENDING, paymentStatus = PaymentStatus.UNPAID)
        assertTrue(
            shouldPlayOrderSuccessCelebration(
                order = validCodUnpaid,
                viewerUid = "uid_customer_a",
                viewerRole = UserRole.CUSTOMER,
            )
        )
        // Unconfirmed / blank orderId or createdAt <= 0 must NEVER celebrate
        assertFalse(
            shouldPlayOrderSuccessCelebration(
                order = validCodUnpaid.copy(orderId = ""),
                viewerUid = "uid_customer_a",
                viewerRole = UserRole.CUSTOMER,
            )
        )
        assertFalse(
            shouldPlayOrderSuccessCelebration(
                order = validCodUnpaid.copy(createdAt = 0L),
                viewerUid = "uid_customer_a",
                viewerRole = UserRole.CUSTOMER,
            )
        )
        // Wrong user or Admin viewer must NEVER celebrate
        assertFalse(
            shouldPlayOrderSuccessCelebration(
                order = validCodUnpaid,
                viewerUid = "uid_customer_b",
                viewerRole = UserRole.CUSTOMER,
            )
        )
        assertFalse(
            shouldPlayOrderSuccessCelebration(
                order = validCodUnpaid,
                viewerUid = "uid_customer_a",
                viewerRole = UserRole.ADMIN,
            )
        )
        // Negative terminal statuses must NEVER celebrate
        for (negative in
            listOf(OrderStatus.CANCELLED, OrderStatus.REJECTED, OrderStatus.DELIVERY_FAILED)) {
            assertFalse(
                "Must not celebrate $negative",
                shouldPlayOrderSuccessCelebration(
                    order = validCodUnpaid.copy(status = negative),
                    viewerUid = "uid_customer_a",
                    viewerRole = UserRole.CUSTOMER,
                ),
            )
        }
    }

    @Test
    fun task1131_p202_orderSuccessPaymentNoticeKind_neverPromptsCodCollectionOnNegativeStatuses() {
        assertEquals(
            OrderSuccessPaymentNoticeKind.ACTIVE_COD_UNPAID,
            resolveOrderSuccessPaymentNoticeKind(
                sampleOrder(status = OrderStatus.PENDING, paymentStatus = PaymentStatus.UNPAID)
            ),
        )
        assertEquals(
            OrderSuccessPaymentNoticeKind.ACTIVE_PAID,
            resolveOrderSuccessPaymentNoticeKind(
                sampleOrder(status = OrderStatus.COMPLETED, paymentStatus = PaymentStatus.PAID)
            ),
        )
        assertEquals(
            OrderSuccessPaymentNoticeKind.CANCELLED_UNPAID,
            resolveOrderSuccessPaymentNoticeKind(
                sampleOrder(status = OrderStatus.CANCELLED, paymentStatus = PaymentStatus.UNPAID)
            ),
        )
        assertEquals(
            OrderSuccessPaymentNoticeKind.REJECTED_UNPAID,
            resolveOrderSuccessPaymentNoticeKind(
                sampleOrder(status = OrderStatus.REJECTED, paymentStatus = PaymentStatus.UNPAID)
            ),
        )
        assertEquals(
            OrderSuccessPaymentNoticeKind.DELIVERY_FAILED_UNPAID,
            resolveOrderSuccessPaymentNoticeKind(
                sampleOrder(
                    status = OrderStatus.DELIVERY_FAILED,
                    paymentStatus = PaymentStatus.UNPAID,
                )
            ),
        )
        assertEquals(
            OrderSuccessPaymentNoticeKind.NEGATIVE_TERMINAL_PAID,
            resolveOrderSuccessPaymentNoticeKind(
                sampleOrder(status = OrderStatus.REJECTED, paymentStatus = PaymentStatus.PAID)
            ),
        )
    }

    @Test
    fun orderSuccessOneShot_neverReplaysAcrossDuplicateRotationProcessDeathAndAccountSwitch() {
        val sessionA = MotionSessionKey(ownerKey = "user:uid_a", sessionGeneration = 0L)
        val sessionB = MotionSessionKey(ownerKey = "user:uid_b", sessionGeneration = 0L)
        val gate = OneShotMotionGate(initialSessionKey = sessionA)

        // First server-confirmed arrival -> PLAY_ONCE
        val first =
            gate.evaluateHandle("order_success:ord_1", FoodAppMotionConfig.Default, sessionA)
        assertEquals(OneShotMotionDecision.PLAY_ONCE, first.decision)
        first.markCompleted()

        // Duplicate Firebase emission -> ALREADY_CONSUMED
        assertEquals(
            OneShotMotionDecision.ALREADY_CONSUMED,
            gate.evaluate("order_success:ord_1", FoodAppMotionConfig.Default, sessionA),
        )

        // Rotation / Process Death restoration with same uid -> ALREADY_CONSUMED (zero replay)
        val restoredAfterProcessDeath = gate.restorePersistedCopy()
        assertEquals(
            OneShotMotionDecision.ALREADY_CONSUMED,
            restoredAfterProcessDeath.evaluate(
                "order_success:ord_1",
                FoodAppMotionConfig.Default,
                sessionA,
            ),
        )

        // OFF -> FULL toggle never replays consumed order
        val gateOff = OneShotMotionGate(initialSessionKey = sessionA)
        assertEquals(
            OneShotMotionDecision.SHOW_FINAL_IMMEDIATELY,
            gateOff.evaluate("order_success:ord_2", FoodAppMotionConfig.Disabled, sessionA),
        )
        assertEquals(
            OneShotMotionDecision.ALREADY_CONSUMED,
            gateOff.evaluate("order_success:ord_2", FoodAppMotionConfig.Default, sessionA),
        )

        // Account switch drops A's consumed history cleanly
        assertEquals(
            OneShotMotionDecision.PLAY_ONCE,
            restoredAfterProcessDeath.evaluate(
                "order_success:ord_b1",
                FoodAppMotionConfig.Default,
                sessionB,
            ),
        )
    }

    @Test
    fun orderTrackingTimeline_mapsAllEightStatusesAndNegativeLastReachedStage() {
        val happyStatuses =
            listOf(
                OrderStatus.PENDING to 0.0f,
                OrderStatus.CONFIRMED to 0.22f,
                OrderStatus.PREPARING to 0.50f,
                OrderStatus.DELIVERING to 0.78f,
                OrderStatus.COMPLETED to 1.0f,
            )
        var prev = -1f
        for ((status, expectedProgress) in happyStatuses) {
            val model = resolveOrderTrackingTimeline(sampleOrder(status = status))
            assertFalse(model.isNegativeTerminal)
            assertEquals(expectedProgress, model.progressFraction, 0.001f)
            assertTrue(
                "Progress must be strictly increasing for $status",
                model.progressFraction > prev,
            )
            prev = model.progressFraction
        }

        // Delivery failed after DELIVERING stops strictly at DELIVERING (0.78f) with reason
        val failedOrder =
            sampleOrder(
                status = OrderStatus.DELIVERY_FAILED,
                history =
                    listOf(
                        OrderStatusEvent(
                            "e1",
                            OrderStatus.PENDING,
                            100L,
                            "uid_a",
                            UserRole.CUSTOMER,
                            "",
                        ),
                        OrderStatusEvent(
                            "e2",
                            OrderStatus.CONFIRMED,
                            200L,
                            "uid_adm",
                            UserRole.ADMIN,
                            "",
                        ),
                        OrderStatusEvent(
                            "e3",
                            OrderStatus.PREPARING,
                            300L,
                            "uid_adm",
                            UserRole.ADMIN,
                            "",
                        ),
                        OrderStatusEvent(
                            "e4",
                            OrderStatus.DELIVERING,
                            400L,
                            "uid_adm",
                            UserRole.ADMIN,
                            "",
                        ),
                        OrderStatusEvent(
                            "e5",
                            OrderStatus.DELIVERY_FAILED,
                            500L,
                            "uid_adm",
                            UserRole.ADMIN,
                            "Khong lien lac duoc voi khach",
                        ),
                    ),
            )
        val failedModel = resolveOrderTrackingTimeline(failedOrder)
        assertTrue(failedModel.isNegativeTerminal)
        assertEquals(OrderStatus.DELIVERING, failedModel.lastReachedHappyStatus)
        assertEquals(0.78f, failedModel.progressFraction, 0.001f)
        assertEquals("Khong lien lac duoc voi khach", failedModel.terminalReason)

        // Rejected after PENDING stops at PENDING (0.0f) with reason
        val rejectedOrder =
            sampleOrder(
                status = OrderStatus.REJECTED,
                history =
                    listOf(
                        OrderStatusEvent(
                            "e1",
                            OrderStatus.PENDING,
                            100L,
                            "uid_a",
                            UserRole.CUSTOMER,
                            "",
                        ),
                        OrderStatusEvent(
                            "e2",
                            OrderStatus.REJECTED,
                            200L,
                            "uid_adm",
                            UserRole.ADMIN,
                            "Het nguyen lieu",
                        ),
                    ),
            )
        val rejectedModel = resolveOrderTrackingTimeline(rejectedOrder)
        assertTrue(rejectedModel.isNegativeTerminal)
        assertEquals(OrderStatus.PENDING, rejectedModel.lastReachedHappyStatus)
        assertEquals(0.0f, rejectedModel.progressFraction, 0.001f)
        assertEquals("Het nguyen lieu", rejectedModel.terminalReason)
    }

    @Test
    fun orderTimelineTransition_animatesOnlyOnRealStatusChangeWithinSameOrderAndSession() {
        val sessionA = MotionSessionKey(ownerKey = "CUSTOMER:uid_a", sessionGeneration = 1L)
        val sessionB = MotionSessionKey(ownerKey = "CUSTOMER:uid_b", sessionGeneration = 2L)

        // Initial load snaps immediately
        assertEquals(
            OrderTimelineTransitionDecision.SNAP_IMMEDIATELY,
            resolveOrderTimelineTransition(
                previousOrderId = null,
                previousStatus = null,
                previousSessionKey = null,
                currentOrderId = "ord_1",
                currentStatus = OrderStatus.PENDING,
                currentSessionKey = sessionA,
                motionConfig = FoodAppMotionConfig.Default,
            ),
        )
        // Duplicate emission / reconnect delivering same status snaps immediately
        assertEquals(
            OrderTimelineTransitionDecision.SNAP_IMMEDIATELY,
            resolveOrderTimelineTransition(
                previousOrderId = "ord_1",
                previousStatus = OrderStatus.PREPARING,
                previousSessionKey = sessionA,
                currentOrderId = "ord_1",
                currentStatus = OrderStatus.PREPARING,
                currentSessionKey = sessionA,
                motionConfig = FoodAppMotionConfig.Default,
            ),
        )
        // Real status progression (including skipped intermediate statuses) animates
        assertEquals(
            OrderTimelineTransitionDecision.ANIMATE_STATUS_CHANGE,
            resolveOrderTimelineTransition(
                previousOrderId = "ord_1",
                previousStatus = OrderStatus.PENDING,
                previousSessionKey = sessionA,
                currentOrderId = "ord_1",
                currentStatus = OrderStatus.DELIVERING,
                currentSessionKey = sessionA,
                motionConfig = FoodAppMotionConfig.Default,
            ),
        )
        // Different orderId or different session snaps immediately (no cross-order/session bleed)
        assertEquals(
            OrderTimelineTransitionDecision.SNAP_IMMEDIATELY,
            resolveOrderTimelineTransition(
                previousOrderId = "ord_1",
                previousStatus = OrderStatus.PENDING,
                previousSessionKey = sessionA,
                currentOrderId = "ord_2",
                currentStatus = OrderStatus.COMPLETED,
                currentSessionKey = sessionA,
                motionConfig = FoodAppMotionConfig.Default,
            ),
        )
        assertEquals(
            OrderTimelineTransitionDecision.SNAP_IMMEDIATELY,
            resolveOrderTimelineTransition(
                previousOrderId = "ord_1",
                previousStatus = OrderStatus.PENDING,
                previousSessionKey = sessionA,
                currentOrderId = "ord_1",
                currentStatus = OrderStatus.CONFIRMED,
                currentSessionKey = sessionB,
                motionConfig = FoodAppMotionConfig.Default,
            ),
        )
        // REDUCED / OFF always snaps immediately
        assertEquals(
            OrderTimelineTransitionDecision.SNAP_IMMEDIATELY,
            resolveOrderTimelineTransition(
                previousOrderId = "ord_1",
                previousStatus = OrderStatus.PENDING,
                previousSessionKey = sessionA,
                currentOrderId = "ord_1",
                currentStatus = OrderStatus.CONFIRMED,
                currentSessionKey = sessionA,
                motionConfig = FoodAppMotionConfig.Reduced,
            ),
        )
        assertEquals(
            OrderTimelineTransitionDecision.SNAP_IMMEDIATELY,
            resolveOrderTimelineTransition(
                previousOrderId = "ord_1",
                previousStatus = OrderStatus.PENDING,
                previousSessionKey = sessionA,
                currentOrderId = "ord_1",
                currentStatus = OrderStatus.CONFIRMED,
                currentSessionKey = sessionA,
                motionConfig = FoodAppMotionConfig.Disabled,
            ),
        )
    }
}
