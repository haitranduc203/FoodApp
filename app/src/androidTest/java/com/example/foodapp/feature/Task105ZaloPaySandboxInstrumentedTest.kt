package com.example.foodapp.feature

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.foodapp.R
import com.example.foodapp.domain.model.DeliveryAddressSnapshot
import com.example.foodapp.domain.model.Order
import com.example.foodapp.domain.model.OrderItem
import com.example.foodapp.domain.model.OrderRefundInfo
import com.example.foodapp.domain.model.OrderRefundStatus
import com.example.foodapp.domain.model.OrderStatus
import com.example.foodapp.domain.model.OrderStatusEvent
import com.example.foodapp.domain.model.PaymentMethod
import com.example.foodapp.domain.model.PaymentStatus
import com.example.foodapp.domain.model.PendingCheckout
import com.example.foodapp.domain.model.PendingCheckoutState
import com.example.foodapp.domain.model.UserAddress
import com.example.foodapp.domain.model.UserRole
import com.example.foodapp.domain.usecase.CheckoutQuote
import com.example.foodapp.feature.checkout.CheckoutAddressState
import com.example.foodapp.feature.checkout.CheckoutLineDisplayItem
import com.example.foodapp.feature.checkout.CheckoutScreen
import com.example.foodapp.feature.checkout.CheckoutScreenUiState
import com.example.foodapp.feature.order.OrderDetailScreen
import com.example.foodapp.feature.order.OrderDetailUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Task105ZaloPaySandboxInstrumentedTest {

    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val sampleAddress =
        UserAddress(
            id = "addr_1",
            recipientName = "Nguyễn Văn A",
            phone = "0901234567",
            addressLine = "125 Nguyễn Thị Minh Khai, Quận 1",
            isDefault = true,
        )

    private val sampleOrderAddress =
        DeliveryAddressSnapshot(
            addressId = "addr_1",
            recipientName = "Nguyễn Văn A",
            phone = "0901234567",
            addressLine = "125 Nguyễn Thị Minh Khai, Quận 1",
        )

    private fun sampleZaloPayOrder(
        status: OrderStatus = OrderStatus.CANCELLED,
        paymentMethod: PaymentMethod = PaymentMethod.ZALOPAY,
        paymentStatus: PaymentStatus = PaymentStatus.PAID,
    ): Order =
        Order(
            orderId = "eeeeeeee-eeee-4eee-8eee-eeeeeeeeeee5",
            userId = "uid-customer",
            items =
                listOf(
                    OrderItem(
                        lineKey = "item_0",
                        foodId = "food_001",
                        foodName = "Pizza Margherita",
                        imagePath = "file:///android_asset/food/margherita.jpg",
                        unitPriceVnd = 89_000L,
                        quantity = 2,
                        note = "",
                        lineTotalVnd = 178_000L,
                    )
                ),
            deliveryAddress = sampleOrderAddress,
            note = "",
            paymentMethod = paymentMethod,
            subtotalVnd = 178_000L,
            shippingFeeVnd = 0L,
            totalAmountVnd = 178_000L,
            status = status,
            paymentStatus = paymentStatus,
            createdAt = 1_797_210_000_000L,
            paidAt = if (paymentStatus == PaymentStatus.PAID) 1_797_210_010_000L else null,
            completedAt = if (status == OrderStatus.COMPLETED) 1_797_210_100_000L else null,
            statusHistory =
                listOf(
                    OrderStatusEvent(
                        eventId = "evt_created",
                        status = OrderStatus.PENDING,
                        timestamp = 1_797_210_000_000L,
                        actorUid = "uid-customer",
                        actorRole = UserRole.CUSTOMER,
                    )
                ),
        )

    @Test
    fun checkoutScreen_togglesCodAndZaloPayAndRendersOnlineRecoveryActions() {
        var selectedOnline by mutableStateOf(false)
        var pending by mutableStateOf<PendingCheckout?>(null)
        var paymentState by mutableStateOf<String?>(null)
        var paymentUrl by mutableStateOf<String?>(null)
        var verifyClicks = 0
        var webFallbackClicks = 0

        composeRule.setContent {
            CheckoutScreen(
                uiState =
                    CheckoutScreenUiState(
                        isLoading = false,
                        addressState =
                            CheckoutAddressState.Loaded(
                                addresses = listOf(sampleAddress),
                                selectedAddress = sampleAddress,
                            ),
                        items =
                            listOf(
                                CheckoutLineDisplayItem(
                                    cartItemId = 1L,
                                    foodId = "food_001",
                                    foodName = "Pizza Margherita",
                                    imagePath = "file:///android_asset/food/margherita.jpg",
                                    storedUnitPriceVnd = 89_000L,
                                    liveUnitPriceVnd = 89_000L,
                                    quantity = 2,
                                    note = "",
                                    lineTotalVnd = 178_000L,
                                    isUnavailable = false,
                                )
                            ),
                        activeQuote =
                            CheckoutQuote(
                                lines = emptyList(),
                                subtotalVnd = 178_000L,
                                shippingFeeVnd = 0L,
                                totalAmountVnd = 178_000L,
                                freeShippingThresholdVnd = 150_000L,
                                amountToFreeShippingVnd = 0L,
                                isFreeShippingApplied = true,
                                minimumOrderVnd = 30_000L,
                            ),
                        online = selectedOnline,
                        activePendingCheckout = pending,
                        onlinePaymentState = paymentState,
                        onlinePaymentUrl = paymentUrl,
                    ),
                onBackClick = {},
                onBackToCart = {},
                onManageAddresses = {},
                onOrderNoteChange = {},
                onOpenAddressPicker = {},
                onDismissAddressPicker = {},
                onSelectAddress = {},
                onOpenAddAddress = {},
                onOpenEditAddress = {},
                onDismissAddressEditor = {},
                onEditorRecipientChange = {},
                onEditorPhoneChange = {},
                onEditorLineChange = {},
                onEditorNoteChange = {},
                onEditorDefaultChange = {},
                onSaveEditor = {},
                onRetryAddresses = {},
                onRetryDataSync = {},
                onConfirmQuoteChanges = {},
                onPlaceOrder = {},
                onRecoverPendingCheckout = {},
                onConfirmRecoveryNewQuote = {},
                onCancelUncreatedPending = {},
                onOpenConfirmedOrder = {},
                onPaymentChange = { selectedOnline = it },
                onVerifyOnlinePayment = { verifyClicks++ },
                onOpenOnlineWebFallback = { webFallbackClicks++ },
            )
        }

        // Scroll to payment card and select ZaloPay Sandbox
        composeRule
            .onNodeWithTag("checkout_items_list")
            .performScrollToNode(hasTestTag("checkout_payment_method_card"))
        composeRule.onNodeWithTag("zlp_select").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(true, selectedOnline)
        composeRule
            .onNodeWithTag("checkout_place_order_button")
            .assertTextContains(composeRule.activity.getString(R.string.zlp_pay))

        // Enter active ZaloPay pending recovery state
        composeRule.runOnUiThread {
            pending =
                PendingCheckout(
                    orderId = "ffffffff-ffff-4fff-8fff-fffffffffff6",
                    uid = "uid-customer",
                    ownerKey = "ACCOUNT:uid-customer",
                    requestId = "req-zlp-ui",
                    deliveryAddress = sampleOrderAddress,
                    orderNote = "",
                    paymentMethod = PaymentMethod.ZALOPAY,
                    subtotalVnd = 178_000L,
                    shippingFeeVnd = 0L,
                    totalAmountVnd = 178_000L,
                    freeShippingThresholdVnd = 150_000L,
                    minimumOrderVnd = 30_000L,
                    contentFingerprint = "fp",
                    state = PendingCheckoutState.VERIFICATION_REQUIRED,
                    lastErrorCode = null,
                    createdAt = 1_797_210_000_000L,
                    updatedAt = 1_797_210_000_000L,
                    items = emptyList(),
                )
            paymentState = "WAITING"
            paymentUrl = "https://sbgateway.zalopay.vn/openinapp?order=ui_test"
        }
        composeRule.waitForIdle()

        composeRule
            .onNodeWithTag("checkout_items_list")
            .performScrollToNode(hasTestTag("checkout_recovery_card"))
        composeRule.onNodeWithTag("zlp_recovery_status_badge").assertIsDisplayed()
        composeRule.onNodeWithTag("zlp_verify_status_button").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("zlp_web_fallback_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertEquals(1, verifyClicks)
        assertEquals(1, webFallbackClicks)
    }

    @Test
    fun orderDetailScreen_rendersTruthfulRefundStatusesForAdminAndCustomer() {
        var viewerRole by mutableStateOf(UserRole.ADMIN)
        var refundInfo by mutableStateOf<OrderRefundInfo?>(null)
        var requestRefundClicks = 0
        var queryRefundClicks = 0

        composeRule.setContent {
            OrderDetailScreen(
                uiState =
                    OrderDetailUiState.Content(
                        order = sampleZaloPayOrder(status = OrderStatus.CANCELLED),
                        viewerRole = viewerRole,
                        allowedActions = emptyList(),
                        viewerUid = "uid-admin",
                        sessionGeneration = 1L,
                        refundInfo = refundInfo,
                    ),
                onBackClick = {},
                onRetry = {},
                onBackToHome = {},
                onRequestRefund = { requestRefundClicks++ },
                onQueryRefund = { queryRefundClicks++ },
            )
        }

        // Initial: Paid cancelled ZaloPay order, no refund requested yet -> Admin sees Request
        // button
        composeRule
            .onNodeWithTag("order_detail_refund_status")
            .assertIsDisplayed()
            .assertTextContains(composeRule.activity.getString(R.string.zlp_refund_status_required))
        composeRule.onNodeWithTag("order_refund_request_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(1, requestRefundClicks)

        // Transition to PROCESSING -> Admin sees Query button, NOT Refunded
        composeRule.runOnUiThread {
            refundInfo =
                OrderRefundInfo(
                    orderId = "eeeeeeee-eeee-4eee-8eee-eeeeeeeeeee5",
                    status = OrderRefundStatus.PROCESSING,
                    amountVnd = 178_000L,
                    mRefundId = "261230_2554_aabbccddeeff",
                    returnCode = 3,
                    message = "Đang xử lý",
                )
        }
        composeRule.waitForIdle()
        composeRule
            .onNodeWithTag("order_detail_refund_status")
            .assertTextContains(
                composeRule.activity.getString(R.string.zlp_refund_status_processing)
            )
        composeRule.onNodeWithTag("order_refund_query_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(1, queryRefundClicks)

        // Customer sees status truthfully but NEVER sees Admin refund buttons
        composeRule.runOnUiThread { viewerRole = UserRole.CUSTOMER }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("order_detail_refund_status").assertIsDisplayed()
        assertEquals(
            0,
            composeRule.onAllNodesWithTag("order_refund_query_button").fetchSemanticsNodes().size,
        )
        assertEquals(
            0,
            composeRule.onAllNodesWithTag("order_refund_request_button").fetchSemanticsNodes().size,
        )

        // Transition to REFUNDED -> Admin no longer sees refund action buttons
        composeRule.runOnUiThread {
            viewerRole = UserRole.ADMIN
            refundInfo = refundInfo?.copy(status = OrderRefundStatus.REFUNDED, returnCode = 1)
        }
        composeRule.waitForIdle()
        composeRule
            .onNodeWithTag("order_detail_refund_status")
            .assertTextContains(composeRule.activity.getString(R.string.zlp_refund_status_refunded))
        assertEquals(
            0,
            composeRule.onAllNodesWithTag("order_refund_request_button").fetchSemanticsNodes().size,
        )
        assertEquals(
            0,
            composeRule.onAllNodesWithTag("order_refund_query_button").fetchSemanticsNodes().size,
        )
    }

    @Test
    fun orderDetailScreen_hidesRefundCardForCodOrActiveOrders() {
        var order by mutableStateOf(sampleZaloPayOrder(status = OrderStatus.DELIVERING))

        composeRule.setContent {
            OrderDetailScreen(
                uiState =
                    OrderDetailUiState.Content(
                        order = order,
                        viewerRole = UserRole.ADMIN,
                        allowedActions = emptyList(),
                        viewerUid = "uid-admin",
                        sessionGeneration = 1L,
                        refundInfo = null,
                    ),
                onBackClick = {},
                onRetry = {},
                onBackToHome = {},
            )
        }

        // Active paid ZaloPay order -> no refund card
        assertEquals(
            0,
            composeRule.onAllNodesWithTag("order_detail_refund_card").fetchSemanticsNodes().size,
        )

        // Cancelled COD unpaid order -> no refund card
        composeRule.runOnUiThread {
            order =
                sampleZaloPayOrder(
                    status = OrderStatus.CANCELLED,
                    paymentMethod = PaymentMethod.COD,
                    paymentStatus = PaymentStatus.UNPAID,
                )
        }
        composeRule.waitForIdle()
        assertEquals(
            0,
            composeRule.onAllNodesWithTag("order_detail_refund_card").fetchSemanticsNodes().size,
        )
    }
}
