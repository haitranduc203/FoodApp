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
import com.example.foodapp.domain.model.OrderRefundErrorKind
import com.example.foodapp.domain.model.OrderRefundInfo
import com.example.foodapp.domain.model.OrderRefundState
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
import com.example.foodapp.feature.checkout.SandboxQrDialog
import com.example.foodapp.feature.checkout.paymentQr
import com.example.foodapp.feature.order.OrderDetailScreen
import com.example.foodapp.feature.order.OrderDetailUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Task105ZaloPaySandboxInstrumentedTest {

    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun walletMissingTokenDoesNotOpenBrowser() {
        val activity = composeRule.activity
        composeRule.runOnUiThread {
            assertEquals(
                com.example.foodapp.domain.usecase.SandboxLaunchResult.NO_HANDLER_FOUND,
                com.example.foodapp.domain.usecase.SandboxGateway.openPayment(activity, null),
            )
        }
    }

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
        var refundState by mutableStateOf<OrderRefundState>(OrderRefundState.NotRequested)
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
                        refundState = refundState,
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
        val processingInfo =
            OrderRefundInfo(
                orderId = "eeeeeeee-eeee-4eee-8eee-eeeeeeeeeee5",
                status = OrderRefundStatus.PROCESSING,
                amountVnd = 178_000L,
                mRefundId = "261230_2554_aabbccddeeff",
                returnCode = 3,
                message = "Đang xử lý",
            )
        composeRule.runOnUiThread { refundState = OrderRefundState.Loaded(processingInfo) }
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
            refundState =
                OrderRefundState.Loaded(
                    processingInfo.copy(status = OrderRefundStatus.REFUNDED, returnCode = 1)
                )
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
                        refundState = OrderRefundState.NotRequested,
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

    @Test
    fun orderDetailScreen_refundLoadingErrorFailClosedAndIndependentRetry() {
        var refundState by mutableStateOf<OrderRefundState>(OrderRefundState.Loading)
        var retryClicks = 0
        var requestClicks = 0
        var queryClicks = 0

        composeRule.setContent {
            OrderDetailScreen(
                uiState =
                    OrderDetailUiState.Content(
                        order = sampleZaloPayOrder(status = OrderStatus.REJECTED),
                        viewerRole = UserRole.ADMIN,
                        allowedActions = emptyList(),
                        viewerUid = "uid-admin",
                        sessionGeneration = 1L,
                        refundState = refundState,
                    ),
                onBackClick = {},
                onRetry = {},
                onBackToHome = {},
                onRequestRefund = { requestClicks++ },
                onQueryRefund = { queryClicks++ },
                onRetryRefund = { retryClicks++ },
            )
        }

        // Loading: shows loading row, hides all Admin refund triggers
        composeRule.onNodeWithTag("order_detail_refund_loading").assertIsDisplayed()
        assertEquals(
            0,
            composeRule.onAllNodesWithTag("order_refund_request_button").fetchSemanticsNodes().size,
        )
        assertEquals(
            0,
            composeRule.onAllNodesWithTag("order_refund_query_button").fetchSemanticsNodes().size,
        )

        // Error (PERMISSION_DENIED): shows error + independent Retry button, fail-closed on refund
        // actions
        composeRule.runOnUiThread {
            refundState = OrderRefundState.Error(OrderRefundErrorKind.PERMISSION_DENIED)
        }
        composeRule.waitForIdle()
        composeRule
            .onNodeWithTag("order_detail_refund_error")
            .assertIsDisplayed()
            .assertTextContains(
                composeRule.activity.getString(R.string.zlp_refund_error_permission)
            )
        assertEquals(
            0,
            composeRule.onAllNodesWithTag("order_refund_request_button").fetchSemanticsNodes().size,
        )
        assertEquals(
            0,
            composeRule.onAllNodesWithTag("order_refund_query_button").fetchSemanticsNodes().size,
        )
        composeRule.onNodeWithTag("order_refund_retry_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(1, retryClicks)

        // REQUESTING: shows wait progress indicator and hides BOTH request and query buttons
        composeRule.runOnUiThread {
            refundState =
                OrderRefundState.Loaded(
                    OrderRefundInfo(
                        orderId = "eeeeeeee-eeee-4eee-8eee-eeeeeeeeeee5",
                        status = OrderRefundStatus.REQUESTING,
                        amountVnd = 178_000L,
                        mRefundId = "261231_2554_inflight1234",
                        message = "Đang gửi yêu cầu hoàn tiền tới ZaloPay",
                    )
                )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("order_detail_refund_requesting_progress").assertIsDisplayed()
        assertEquals(
            0,
            composeRule.onAllNodesWithTag("order_refund_request_button").fetchSemanticsNodes().size,
        )
        assertEquals(
            0,
            composeRule.onAllNodesWithTag("order_refund_query_button").fetchSemanticsNodes().size,
        )

        // VERIFICATION_REQUIRED: shows ONLY query button, NEVER duplicate request button
        composeRule.runOnUiThread {
            refundState =
                OrderRefundState.Loaded(
                    OrderRefundInfo(
                        orderId = "eeeeeeee-eeee-4eee-8eee-eeeeeeeeeee5",
                        status = OrderRefundStatus.VERIFICATION_REQUIRED,
                        amountVnd = 178_000L,
                        mRefundId = "261230_2554_verify123456",
                        message = "Cần đối soát",
                    )
                )
        }
        composeRule.waitForIdle()
        composeRule
            .onNodeWithTag("order_detail_refund_status")
            .assertTextContains(
                composeRule.activity.getString(R.string.zlp_refund_status_verification_required)
            )
        assertEquals(
            0,
            composeRule.onAllNodesWithTag("order_refund_request_button").fetchSemanticsNodes().size,
        )
        composeRule.onNodeWithTag("order_refund_query_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(1, queryClicks)
        assertEquals(0, requestClicks)
    }

    @Test
    fun qrEncodesOnlyOriginalSandboxUrl() {
        val url = "https://qcgateway.zalopay.vn/openinapp?order=AbC%2B32%3D"
        val bitmap = requireNotNull(paymentQr(url))
        val size = bitmap.width * 8
        val large = android.graphics.Bitmap.createScaledBitmap(bitmap, size, size, false)
        val pixels = IntArray(size * size)
        large.getPixels(pixels, 0, size, 0, 0, size, size)
        val source = com.google.zxing.RGBLuminanceSource(size, size, pixels)
        val result =
            com.google.zxing.qrcode
                .QRCodeReader()
                .decode(
                    com.google.zxing.BinaryBitmap(com.google.zxing.common.HybridBinarizer(source))
                )
        assertEquals(url, result.text)
        for (invalid in
            listOf(
                url.replace("https", "http"),
                url.replace(".vn/", ".vn.invalid/"),
                url.replace("order=", "other="),
                url + "#fragment",
            )) assertEquals(null, paymentQr(invalid))
    }

    @Test
    fun sandboxQrClosesOnTerminalStateAndOwnerLoss() {
        val pendingZlp =
            PendingCheckout(
                orderId = "ffffffff-ffff-4fff-8fff-fffffffffff7",
                uid = "uid-customer",
                ownerKey = "ACCOUNT:uid-customer",
                requestId = "req-zlp-exp-ui",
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

        var state by
            mutableStateOf(
                CheckoutScreenUiState(
                    activePendingCheckout = pendingZlp,
                    onlinePaymentState = "WAITING",
                    onlinePaymentUrl = "https://qcgateway.zalopay.vn/openinapp?order=test",
                    onlinePaymentExpiresAtMillis = System.currentTimeMillis() + 120000,
                )
            )
        composeRule.setContent { SandboxQrDialog(state, {}, {}, {}) }
        composeRule.waitUntil(10000) {
            composeRule.onAllNodesWithTag("sandbox_qr_image").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("sandbox_qr_image").assertIsDisplayed()
        composeRule.runOnIdle { state = state.copy(onlinePaymentState = "EXPIRED") }
        composeRule.onNodeWithTag("sandbox_qr_dialog").assertDoesNotExist()
        composeRule.runOnIdle {
            state = state.copy(onlinePaymentState = "WAITING", activePendingCheckout = null)
        }
        composeRule.onNodeWithTag("sandbox_qr_dialog").assertDoesNotExist()
    }

    @Test
    fun checkoutScreen_expiredAndFailedHideReopenAndWebFallbackKeepCancel() {
        var paymentState by mutableStateOf<String?>("WAITING")
        var paymentUrl by mutableStateOf<String?>("https://sbgateway.zalopay.vn/openinapp?order=t")
        var cancelClicks = 0

        val pendingZlp =
            PendingCheckout(
                orderId = "ffffffff-ffff-4fff-8fff-fffffffffff7",
                uid = "uid-customer",
                ownerKey = "ACCOUNT:uid-customer",
                requestId = "req-zlp-exp-ui",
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
                        online = true,
                        activePendingCheckout = pendingZlp,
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
                onCancelUncreatedPending = { cancelClicks++ },
                onOpenConfirmedOrder = {},
            )
        }

        // WAITING: reopen and web fallback buttons are visible
        composeRule
            .onNodeWithTag("checkout_items_list")
            .performScrollToNode(hasTestTag("checkout_recovery_card"))
        composeRule.onNodeWithTag("checkout_recovery_verify_button").assertIsDisplayed()
        composeRule.onNodeWithTag("zlp_web_fallback_button").assertIsDisplayed()

        // EXPIRED: reopen and web fallback buttons disappear; cancel stays prominent and clickable
        composeRule.runOnUiThread {
            paymentState = "EXPIRED"
            paymentUrl = null
        }
        composeRule.waitForIdle()
        composeRule
            .onNodeWithTag("zlp_recovery_status_badge")
            .assertTextContains(composeRule.activity.getString(R.string.zlp_status_expired))
        assertEquals(
            0,
            composeRule
                .onAllNodesWithTag("checkout_recovery_verify_button")
                .fetchSemanticsNodes()
                .size,
        )
        assertEquals(
            0,
            composeRule.onAllNodesWithTag("zlp_web_fallback_button").fetchSemanticsNodes().size,
        )
        composeRule
            .onNodeWithTag("checkout_recovery_cancel_button")
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(1, cancelClicks)
    }
}
