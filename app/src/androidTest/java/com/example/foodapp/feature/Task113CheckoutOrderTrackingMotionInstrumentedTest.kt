package com.example.foodapp.feature

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.foodapp.R
import com.example.foodapp.core.ui.motion.FoodAppMotionConfig
import com.example.foodapp.core.ui.motion.LocalFoodAppMotion
import com.example.foodapp.core.ui.motion.MotionSessionKey
import com.example.foodapp.data.local.AppDatabase
import com.example.foodapp.data.repository.CartRepositoryImpl
import com.example.foodapp.data.repository.FirebaseAuthRepositoryImpl
import com.example.foodapp.data.repository.FirebaseOrderRepositoryImpl
import com.example.foodapp.data.repository.FirebaseUserRepositoryImpl
import com.example.foodapp.data.repository.FoodRepositoryImpl
import com.example.foodapp.di.CartFoundationDebugEntryPoint
import com.example.foodapp.domain.model.AuthResult
import com.example.foodapp.domain.model.CartOwner
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.DeliveryAddressSnapshot
import com.example.foodapp.domain.model.MenuSyncState
import com.example.foodapp.domain.model.Order
import com.example.foodapp.domain.model.OrderItem
import com.example.foodapp.domain.model.OrderStatus
import com.example.foodapp.domain.model.OrderStatusEvent
import com.example.foodapp.domain.model.PaymentMethod
import com.example.foodapp.domain.model.PaymentStatus
import com.example.foodapp.domain.model.UserAddress
import com.example.foodapp.domain.model.UserRole
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.usecase.CheckoutBlockReason
import com.example.foodapp.domain.usecase.CheckoutCoordinator
import com.example.foodapp.domain.usecase.CheckoutQuote
import com.example.foodapp.domain.usecase.CheckoutSubmitOutcome
import com.example.foodapp.domain.usecase.ValidateCheckoutUseCase
import com.example.foodapp.feature.address.AddressEditorDialogState
import com.example.foodapp.feature.admin.AdminOrderFilter
import com.example.foodapp.feature.admin.AdminOrdersScreen
import com.example.foodapp.feature.admin.AdminOrdersUiState
import com.example.foodapp.feature.checkout.CheckoutAddressState
import com.example.foodapp.feature.checkout.CheckoutLineDisplayItem
import com.example.foodapp.feature.checkout.CheckoutScreen
import com.example.foodapp.feature.checkout.CheckoutScreenUiState
import com.example.foodapp.feature.checkout.CheckoutSubmitButtonVisualState
import com.example.foodapp.feature.checkout.CheckoutSubmitVisualStateSemanticKey
import com.example.foodapp.feature.order.CustomerOrderFilter
import com.example.foodapp.feature.order.CustomerOrdersScreen
import com.example.foodapp.feature.order.CustomerOrdersUiState
import com.example.foodapp.feature.order.OrderDetailScreen
import com.example.foodapp.feature.order.OrderDetailUiState
import com.example.foodapp.feature.order.OrderSuccessCelebrationPhaseSemanticKey
import com.example.foodapp.feature.order.OrderSuccessScreen
import com.example.foodapp.feature.order.OrderTimelineTransitionDecision
import com.example.foodapp.feature.order.OrderTrackingProgressPercentSemanticKey
import com.example.foodapp.feature.order.OrderTrackingStatusSemanticKey
import com.example.foodapp.feature.order.OrderTrackingTransitionModeSemanticKey
import dagger.hilt.android.EntryPointAccessors
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Task113CheckoutOrderTrackingMotionInstrumentedTest {

    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val appContext: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext

    private fun debugEntryPoint(): CartFoundationDebugEntryPoint =
        EntryPointAccessors.fromApplication(appContext, CartFoundationDebugEntryPoint::class.java)

    private fun noonVietnamMillis(): Long {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("Asia/Ho_Chi_Minh"))
        cal.set(2026, Calendar.DECEMBER, 29, 12, 0, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    private fun rtdbAdminDelete(path: String) {
        val url = URL("http://10.0.2.2:9000/$path.json?ns=demo-uilovefoodapp-default-rtdb")
        val conn =
            (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "DELETE"
                connectTimeout = 5_000
                readTimeout = 5_000
                setRequestProperty("Authorization", "Bearer owner")
            }
        try {
            conn.responseCode
        } finally {
            conn.disconnect()
        }
    }

    private fun sampleOrder(
        orderId: String = "ord_113_live",
        userId: String = "uid_customer_a",
        status: OrderStatus = OrderStatus.PENDING,
        paymentStatus: PaymentStatus = PaymentStatus.UNPAID,
        history: List<OrderStatusEvent> =
            listOf(
                OrderStatusEvent(
                    eventId = "evt_created",
                    status = OrderStatus.PENDING,
                    timestamp = 1_760_000_000_000L,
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
                        quantity = 2,
                        note = "",
                        lineTotalVnd = 178_000L,
                    )
                ),
            deliveryAddress =
                DeliveryAddressSnapshot(
                    recipientName = "Nguyen Van A",
                    phone = "0901234567",
                    addressLine = "123 Le Loi, Q1",
                    note = "",
                ),
            note = "Giao nhanh",
            paymentMethod = PaymentMethod.COD,
            subtotalVnd = 178_000L,
            shippingFeeVnd = 0L,
            totalAmountVnd = 178_000L,
            status = status,
            paymentStatus = paymentStatus,
            createdAt = 1_760_000_000_000L,
            paidAt = if (paymentStatus == PaymentStatus.PAID) 1_760_000_500_000L else null,
            completedAt = if (status == OrderStatus.COMPLETED) 1_760_000_500_000L else null,
            statusHistory = history,
        )

    @Test
    fun task113_checkout_selectionValidationScrollShakeAndButtonStates() {
        val address1 =
            UserAddress(
                id = "addr_1",
                recipientName = "Nguyen Van A",
                phone = "0901234567",
                addressLine = "123 Le Loi, Q1",
                note = "",
                isDefault = true,
            )
        val quote =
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
        val initialLines =
            (1L..6L).map { idx ->
                CheckoutLineDisplayItem(
                    cartItemId = idx,
                    foodId = "food_00$idx",
                    foodName = "Mon ngon #$idx",
                    imagePath = "file:///android_asset/food/Pepperoni.jpg",
                    storedUnitPriceVnd = 20_000L,
                    liveUnitPriceVnd = 20_000L,
                    quantity = 1,
                    note = "",
                    lineTotalVnd = 20_000L,
                    isUnavailable = false,
                )
            }
        var state by
            mutableStateOf(
                CheckoutScreenUiState(
                    isLoading = false,
                    addressState = CheckoutAddressState.Loaded(listOf(address1), address1),
                    items = initialLines,
                    activeQuote = quote,
                )
            )
        val placeOrderClicks = AtomicInteger(0)

        composeRule.setContent {
            CompositionLocalProvider(LocalFoodAppMotion provides FoodAppMotionConfig.Default) {
                CheckoutScreen(
                    uiState = state,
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
                    onPlaceOrder = { placeOrderClicks.incrementAndGet() },
                    onRecoverPendingCheckout = {},
                    onConfirmRecoveryNewQuote = {},
                    onCancelUncreatedPending = {},
                    onOpenConfirmedOrder = {},
                )
            }
        }

        // 1. IDLE state immediately triggers business callback without animation delay
        composeRule
            .onNodeWithTag("checkout_place_order_button")
            .assertIsEnabled()
            .assert(
                SemanticsMatcher.expectValue(
                    CheckoutSubmitVisualStateSemanticKey,
                    CheckoutSubmitButtonVisualState.IDLE,
                )
            )
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.StateDescription,
                    "Sẵn sàng đặt hàng",
                )
            )
            .performClick()
        assertEquals(1, placeOrderClicks.get())

        // 2. PROCESSING state disables button and reflects Vietnamese stateDescription + custom key
        composeRule.runOnIdle { state = state.copy(isSubmitting = true) }
        composeRule
            .onNodeWithTag("checkout_place_order_button")
            .assertIsNotEnabled()
            .assert(
                SemanticsMatcher.expectValue(
                    CheckoutSubmitVisualStateSemanticKey,
                    CheckoutSubmitButtonVisualState.PROCESSING,
                )
            )
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.StateDescription,
                    "Đang xử lý đơn hàng",
                )
            )

        // 3. ERROR state enables clear retry without fabricating Success
        composeRule.runOnIdle {
            state =
                state.copy(
                    isSubmitting = false,
                    isFeedbackError = true,
                    feedbackMessageResId = R.string.checkout_block_unverified,
                )
        }
        composeRule
            .onNodeWithTag("checkout_place_order_button")
            .assertIsEnabled()
            .assert(
                SemanticsMatcher.expectValue(
                    CheckoutSubmitVisualStateSemanticKey,
                    CheckoutSubmitButtonVisualState.ERROR,
                )
            )
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.StateDescription,
                    "Cần thử lại đặt hàng",
                )
            )

        // 4. Validation error on order note auto-scrolls to note field, shows error text, and
        // blocks CTA
        composeRule.runOnIdle {
            state =
                state.copy(
                    orderNote = "a".repeat(320),
                    orderNoteErrorResId = R.string.checkout_order_note_invalid,
                    blockingReasons = listOf(CheckoutBlockReason.InvalidOrderNote),
                )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("checkout_order_note_section").assertIsDisplayed()
        composeRule
            .onNodeWithTag("checkout_place_order_button")
            .assertIsNotEnabled()
            .assert(
                SemanticsMatcher.expectValue(
                    CheckoutSubmitVisualStateSemanticKey,
                    CheckoutSubmitButtonVisualState.BLOCKED,
                )
            )
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.StateDescription,
                    "Chưa đủ điều kiện đặt hàng",
                )
            )

        // 5. Address editor dialog displays validation errors and handles Save press cleanly
        composeRule.runOnIdle {
            state =
                state.copy(
                    addressEditorDialog =
                        AddressEditorDialogState(
                            recipientName = "",
                            phone = "123",
                            addressLine = "",
                            recipientNameErrorResId = R.string.checkout_block_missing_address,
                            phoneErrorResId = R.string.checkout_order_note_invalid,
                        )
                )
        }
        composeRule.onNodeWithTag("checkout_addr_save_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("checkout_addr_recipient_input").assertIsDisplayed()

        // 6. Verified free-shipping progress bar is shown when activeQuote has threshold > 0
        composeRule.runOnIdle { state = state.copy(addressEditorDialog = null) }
        composeRule
            .onNodeWithTag("checkout_items_list")
            .performScrollToNode(hasTestTag("checkout_free_shipping_progress"))
        composeRule.onNodeWithTag("checkout_free_shipping_progress").assertIsDisplayed()
    }

    @Test
    fun task113_orderSuccess_codUnpaidOneShotAndZeroReplayAfterStateRestoration() {
        val restorationTester = StateRestorationTester(composeRule)
        var screenState by mutableStateOf<OrderDetailUiState>(OrderDetailUiState.Loading)
        var motionConfig by mutableStateOf(FoodAppMotionConfig.Default)

        composeRule.mainClock.autoAdvance = false
        restorationTester.setContent {
            CompositionLocalProvider(LocalFoodAppMotion provides motionConfig) {
                OrderSuccessScreen(
                    uiState = screenState,
                    onRetry = {},
                    onTrackOrder = {},
                    onContinueShopping = {},
                )
            }
        }

        // 1. Loading MUST NOT display fake checkmark celebration
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithTag("order_success_loading").assertIsDisplayed()
        assertEquals(
            0,
            composeRule.onAllNodesWithTag("order_success_checkmark").fetchSemanticsNodes().size,
        )

        // 2. Error MUST NOT display fake checkmark celebration
        composeRule.runOnIdle {
            screenState = OrderDetailUiState.Error(R.string.order_detail_load_error)
        }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithTag("order_success_error").assertIsDisplayed()
        assertEquals(
            0,
            composeRule.onAllNodesWithTag("order_success_checkmark").fetchSemanticsNodes().size,
        )

        // 3. Server-confirmed COD UNPAID order plays checkmark & confetti ONCE and shows UNPAID
        // honestly
        val confirmedOrder =
            sampleOrder(orderId = "ord_success_113", paymentStatus = PaymentStatus.UNPAID)
        composeRule.runOnIdle {
            screenState =
                OrderDetailUiState.Content(
                    order = confirmedOrder,
                    viewerRole = UserRole.CUSTOMER,
                    viewerUid = "uid_customer_a",
                    sessionGeneration = 3L,
                )
        }
        composeRule.mainClock.advanceTimeBy(120L)
        composeRule
            .onNodeWithTag("order_success_checkmark")
            .assertIsDisplayed()
            .assert(
                SemanticsMatcher.expectValue(OrderSuccessCelebrationPhaseSemanticKey, "playing")
            )
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.StateDescription,
                    "Đang hiển thị hiệu ứng xác nhận đặt hàng",
                )
            )
        composeRule.onNodeWithTag("order_success_confetti").assertIsDisplayed()
        composeRule
            .onNodeWithTag("order_success_payment_status")
            .assertTextContains("Chưa thanh toán", substring = true)

        // Advance past checkmark + card settle + confetti durations -> settled & confetti
        // unmounted
        composeRule.mainClock.advanceTimeBy(2_500L)
        composeRule.waitForIdle()
        composeRule
            .onNodeWithTag("order_success_checkmark")
            .assert(
                SemanticsMatcher.expectValue(OrderSuccessCelebrationPhaseSemanticKey, "settled")
            )
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.StateDescription,
                    "Đã hoàn tất xác nhận đặt hàng",
                )
            )
        assertEquals(
            0,
            composeRule.onAllNodesWithTag("order_success_confetti").fetchSemanticsNodes().size,
        )

        // 4a. Reload through Loading and Error MUST NOT replay confetti for the same order (P3-01)
        composeRule.runOnIdle { screenState = OrderDetailUiState.Loading }
        composeRule.mainClock.advanceTimeBy(160L)
        composeRule.onNodeWithTag("order_success_loading").assertIsDisplayed()
        composeRule.runOnIdle {
            screenState =
                OrderDetailUiState.Content(
                    order = confirmedOrder,
                    viewerRole = UserRole.CUSTOMER,
                    viewerUid = "uid_customer_a",
                    sessionGeneration = 3L,
                )
        }
        composeRule.mainClock.advanceTimeBy(160L)
        assertEquals(
            "Confetti must not replay after Loading -> Content",
            0,
            composeRule.onAllNodesWithTag("order_success_confetti").fetchSemanticsNodes().size,
        )

        composeRule.runOnIdle {
            screenState = OrderDetailUiState.Error(R.string.order_detail_load_error)
        }
        composeRule.mainClock.advanceTimeBy(160L)
        composeRule.onNodeWithTag("order_success_error").assertIsDisplayed()
        composeRule.runOnIdle {
            screenState =
                OrderDetailUiState.Content(
                    order = confirmedOrder,
                    viewerRole = UserRole.CUSTOMER,
                    viewerUid = "uid_customer_a",
                    sessionGeneration = 3L,
                )
        }
        composeRule.mainClock.advanceTimeBy(160L)
        assertEquals(
            "Confetti must not replay after Error -> Content",
            0,
            composeRule.onAllNodesWithTag("order_success_confetti").fetchSemanticsNodes().size,
        )

        // 4b. Duplicate Firebase emission of the same order MUST NOT replay celebration
        composeRule.runOnIdle {
            screenState =
                OrderDetailUiState.Content(
                    order = confirmedOrder.copy(status = OrderStatus.CONFIRMED),
                    viewerRole = UserRole.CUSTOMER,
                    viewerUid = "uid_customer_a",
                    sessionGeneration = 3L,
                )
        }
        composeRule.mainClock.advanceTimeBy(200L)
        assertEquals(
            0,
            composeRule.onAllNodesWithTag("order_success_confetti").fetchSemanticsNodes().size,
        )

        // 5. Simulate Rotation / Process Death state restoration (even with fresh sessionGeneration
        // = 1L)
        composeRule.runOnIdle {
            screenState =
                OrderDetailUiState.Content(
                    order = confirmedOrder,
                    viewerRole = UserRole.CUSTOMER,
                    viewerUid = "uid_customer_a",
                    sessionGeneration = 1L,
                )
        }
        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.mainClock.advanceTimeBy(200L)
        composeRule
            .onNodeWithTag("order_success_checkmark")
            .assertIsDisplayed()
            .assert(
                SemanticsMatcher.expectValue(OrderSuccessCelebrationPhaseSemanticKey, "settled")
            )
        assertEquals(
            0,
            composeRule.onAllNodesWithTag("order_success_confetti").fetchSemanticsNodes().size,
        )

        // 6. Negative terminal orders (REJECTED / CANCELLED / DELIVERY_FAILED) MUST NOT render
        // celebratory checkmark or prompt COD cash preparation (P2-02)
        for (negativeStatus in
            listOf(OrderStatus.REJECTED, OrderStatus.CANCELLED, OrderStatus.DELIVERY_FAILED)) {
            composeRule.runOnIdle {
                screenState =
                    OrderDetailUiState.Content(
                        order =
                            confirmedOrder.copy(
                                orderId = "ord_${negativeStatus.name.lowercase()}_113",
                                status = negativeStatus,
                                paymentStatus = PaymentStatus.UNPAID,
                            ),
                        viewerRole = UserRole.CUSTOMER,
                        viewerUid = "uid_customer_a",
                        sessionGeneration = 1L,
                    )
            }
            composeRule.mainClock.advanceTimeBy(200L)
            assertEquals(
                0,
                composeRule.onAllNodesWithTag("order_success_checkmark").fetchSemanticsNodes().size,
            )
            assertEquals(
                "Negative status $negativeStatus must not ask buyer to prepare cash",
                0,
                composeRule
                    .onAllNodesWithText("Vui lòng chuẩn bị", substring = true)
                    .fetchSemanticsNodes()
                    .size,
            )
            composeRule.onNodeWithTag("order_success_payment_notice").assertIsDisplayed()
            assertTrue(
                "Negative status $negativeStatus must show no-COD-collection notice",
                composeRule
                    .onAllNodesWithText("Không phát sinh thu tiền COD", substring = true)
                    .fetchSemanticsNodes()
                    .isNotEmpty(),
            )
        }

        // 7. OFF / REDUCED motion settles immediately without confetti even for a brand new order
        composeRule.runOnIdle {
            motionConfig = FoodAppMotionConfig.Disabled
            screenState =
                OrderDetailUiState.Content(
                    order = confirmedOrder.copy(orderId = "ord_off_113"),
                    viewerRole = UserRole.CUSTOMER,
                    viewerUid = "uid_customer_a",
                    sessionGeneration = 1L,
                )
        }
        composeRule.mainClock.advanceTimeBy(100L)
        composeRule
            .onNodeWithTag("order_success_checkmark")
            .assertIsDisplayed()
            .assert(
                SemanticsMatcher.expectValue(OrderSuccessCelebrationPhaseSemanticKey, "settled")
            )
        assertEquals(
            0,
            composeRule.onAllNodesWithTag("order_success_confetti").fetchSemanticsNodes().size,
        )
    }

    @Test
    fun task113_orderTracking_realTransitionsSkipNegativeBranchAndDialogAutoClose() {
        var orderState by mutableStateOf(sampleOrder(status = OrderStatus.PENDING))
        var allowedActions by mutableStateOf(listOf(OrderStatus.CANCELLED))

        composeRule.setContent {
            CompositionLocalProvider(LocalFoodAppMotion provides FoodAppMotionConfig.Default) {
                OrderDetailScreen(
                    uiState =
                        OrderDetailUiState.Content(
                            order = orderState,
                            viewerRole = UserRole.CUSTOMER,
                            allowedActions = allowedActions,
                            viewerUid = "uid_customer_a",
                            sessionGeneration = 4L,
                        ),
                    onBackClick = {},
                    onRetry = {},
                    onBackToHome = {},
                )
            }
        }

        // Scroll to timeline stepper & verify initial load snaps immediately (0%, SNAP_IMMEDIATELY)
        // while TalkBack stateDescription is natural Vietnamese (P3-03)
        composeRule
            .onNodeWithTag("order_detail_content")
            .performScrollToNode(hasTestTag("order_tracking_progress_line"))
        composeRule
            .onNodeWithTag("order_tracking_progress_line")
            .assert(
                SemanticsMatcher.expectValue(OrderTrackingStatusSemanticKey, OrderStatus.PENDING)
            )
            .assert(SemanticsMatcher.expectValue(OrderTrackingProgressPercentSemanticKey, 0))
            .assert(
                SemanticsMatcher.expectValue(
                    OrderTrackingTransitionModeSemanticKey,
                    OrderTimelineTransitionDecision.SNAP_IMMEDIATELY,
                )
            )
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.StateDescription,
                    "Trạng thái Chờ quán xác nhận, hoàn thành 0%",
                )
            )

        // Open Cancel dialog while PENDING, submit empty reason -> stays open with validation error
        composeRule
            .onNodeWithTag("order_detail_content")
            .performScrollToNode(hasTestTag("order_action_CANCELLED"))
        composeRule.onNodeWithTag("order_action_CANCELLED").performClick()
        composeRule.onNodeWithTag("order_dialog_confirm_button").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("order_reason_input").assertIsDisplayed()

        // Admin confirms order realtime -> dialog MUST auto-close immediately & progress animates
        // to 22%
        composeRule.runOnIdle {
            orderState = orderState.copy(status = OrderStatus.CONFIRMED)
            allowedActions = emptyList()
        }
        composeRule.waitForIdle()
        assertEquals(
            0,
            composeRule.onAllNodesWithTag("order_dialog_confirm_button").fetchSemanticsNodes().size,
        )
        composeRule
            .onNodeWithTag("order_detail_content")
            .performScrollToNode(hasTestTag("order_tracking_progress_line"))
        composeRule
            .onNodeWithTag("order_tracking_progress_line")
            .assert(
                SemanticsMatcher.expectValue(OrderTrackingStatusSemanticKey, OrderStatus.CONFIRMED)
            )
            .assert(SemanticsMatcher.expectValue(OrderTrackingProgressPercentSemanticKey, 22))
            .assert(
                SemanticsMatcher.expectValue(
                    OrderTrackingTransitionModeSemanticKey,
                    OrderTimelineTransitionDecision.ANIMATE_STATUS_CHANGE,
                )
            )
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.StateDescription,
                    "Trạng thái Quán đã xác nhận, hoàn thành 22%",
                )
            )

        // Skip PREPARING directly to DELIVERING -> animates smoothly to 78%
        composeRule.runOnIdle { orderState = orderState.copy(status = OrderStatus.DELIVERING) }
        composeRule.waitForIdle()
        composeRule
            .onNodeWithTag("order_tracking_progress_line")
            .assert(
                SemanticsMatcher.expectValue(OrderTrackingStatusSemanticKey, OrderStatus.DELIVERING)
            )
            .assert(SemanticsMatcher.expectValue(OrderTrackingProgressPercentSemanticKey, 78))
            .assert(
                SemanticsMatcher.expectValue(
                    OrderTrackingTransitionModeSemanticKey,
                    OrderTimelineTransitionDecision.ANIMATE_STATUS_CHANGE,
                )
            )

        // Transition to DELIVERY_FAILED -> dedicated negative branch appears & progress stays at
        // 78%
        composeRule.runOnIdle {
            orderState =
                orderState.copy(
                    status = OrderStatus.DELIVERY_FAILED,
                    statusHistory =
                        orderState.statusHistory +
                            listOf(
                                OrderStatusEvent(
                                    "e_del",
                                    OrderStatus.DELIVERING,
                                    200L,
                                    "adm",
                                    UserRole.ADMIN,
                                    "",
                                ),
                                OrderStatusEvent(
                                    "e_fail",
                                    OrderStatus.DELIVERY_FAILED,
                                    300L,
                                    "adm",
                                    UserRole.ADMIN,
                                    "Khach khong nghe may",
                                ),
                            ),
                )
        }
        composeRule.waitForIdle()
        composeRule
            .onNodeWithTag("order_detail_content")
            .performScrollToNode(hasTestTag("order_tracking_negative_branch"))
        composeRule.onNodeWithTag("order_tracking_negative_branch").assertIsDisplayed()
        composeRule
            .onNodeWithTag("order_tracking_progress_line")
            .assert(
                SemanticsMatcher.expectValue(
                    OrderTrackingStatusSemanticKey,
                    OrderStatus.DELIVERY_FAILED,
                )
            )
            .assert(SemanticsMatcher.expectValue(OrderTrackingProgressPercentSemanticKey, 78))
            .assert(
                SemanticsMatcher.expectValue(
                    OrderTrackingTransitionModeSemanticKey,
                    OrderTimelineTransitionDecision.ANIMATE_STATUS_CHANGE,
                )
            )
    }

    @Test
    fun task113_orderHistory_stableKeysAndInstantCutOnSessionSwitch() {
        val orderA1 = sampleOrder(orderId = "ord_a1", userId = "uid_a")
        val orderA2 =
            sampleOrder(
                orderId = "ord_a2",
                userId = "uid_a",
                status = OrderStatus.COMPLETED,
                paymentStatus = PaymentStatus.PAID,
            )
        val orderB1 = sampleOrder(orderId = "ord_b1", userId = "uid_b")

        var sessionKey by
            mutableStateOf(MotionSessionKey(ownerKey = "customer:uid_a", sessionGeneration = 1L))
        var uiState by
            mutableStateOf<CustomerOrdersUiState>(
                CustomerOrdersUiState.Content(
                    allOrders = listOf(orderA1, orderA2),
                    filteredOrders = listOf(orderA1, orderA2),
                    selectedFilter = CustomerOrderFilter.ALL,
                )
            )

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalFoodAppMotion provides FoodAppMotionConfig.Default) {
                CustomerOrdersScreen(
                    uiState = uiState,
                    sessionKey = sessionKey,
                    onBackClick = {},
                    onSelectFilter = {},
                    onRetry = {},
                    onOpenOrderDetail = {},
                )
            }
        }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithTag("order_card_ord_a1").assertIsDisplayed()
        composeRule.onNodeWithTag("order_card_ord_a2").assertIsDisplayed()

        val oldPixels =
            composeRule.onNodeWithTag("customer_orders_list").captureToImage().toPixelMap()
        val listTop =
            composeRule.onNodeWithTag("customer_orders_list").fetchSemanticsNode().boundsInRoot.top
        val card2Bounds =
            composeRule.onNodeWithTag("order_card_ord_a2").fetchSemanticsNode().boundsInRoot

        // Switch session A -> B: A's orders MUST disappear on the very first frame (0 residual
        // pixels from ord_a2, strict INSTANT_CUT)
        composeRule.runOnIdle {
            sessionKey = MotionSessionKey(ownerKey = "customer:uid_b", sessionGeneration = 2L)
            uiState =
                CustomerOrdersUiState.Content(
                    allOrders = listOf(orderB1),
                    filteredOrders = listOf(orderB1),
                    selectedFilter = CustomerOrderFilter.ALL,
                )
        }
        composeRule.mainClock.advanceTimeByFrame()
        assertEquals(
            0,
            composeRule.onAllNodesWithTag("order_card_ord_a1").fetchSemanticsNodes().size,
        )
        assertEquals(
            0,
            composeRule.onAllNodesWithTag("order_card_ord_a2").fetchSemanticsNodes().size,
        )
        composeRule.onNodeWithTag("order_card_ord_b1").assertIsDisplayed()

        val firstFramePixels =
            composeRule.onNodeWithTag("customer_orders_list").captureToImage().toPixelMap()
        composeRule.mainClock.advanceTimeBy(800L)
        val settledPixels =
            composeRule.onNodeWithTag("customer_orders_list").captureToImage().toPixelMap()
        var residual = 0
        var sampled = 0
        for (x in 60 until oldPixels.width - 60 step 2) {
            for (y in
                ((card2Bounds.top - listTop).toInt() + 45) until
                    minOf(oldPixels.height - 10, (card2Bounds.bottom - listTop).toInt() - 5) step
                    2) {
                if (oldPixels[x, y].red > 0.65f && settledPixels[x, y].red < 0.35f) {
                    sampled++
                    if (firstFramePixels[x, y].red > 0.5f) residual++
                }
            }
        }
        assertTrue("Expected >20 sampled card2 pixels, got $sampled", sampled > 20)
        assertEquals(
            "Residual pixels from previous owner's ord_a2 still drawn on frame 1",
            0,
            residual,
        )
    }

    @Test
    fun task1131_adminOrdersAndOrderSuccessFont15_instantCutPixelsAndReadableMethodLabel() {
        // 1. AdminOrdersScreen strict frame-1 INSTANT_CUT across admin session change (P2-01)
        val orderA1 = sampleOrder(orderId = "ord_adm_1", userId = "uid_a")
        val orderA2 =
            sampleOrder(
                orderId = "ord_adm_2",
                userId = "uid_a",
                status = OrderStatus.COMPLETED,
                paymentStatus = PaymentStatus.PAID,
            )
        val orderB1 = sampleOrder(orderId = "ord_adm_3", userId = "uid_b")
        var adminSession by
            mutableStateOf(MotionSessionKey(ownerKey = "admin:adm_1", sessionGeneration = 1L))
        var adminState by
            mutableStateOf<AdminOrdersUiState>(
                AdminOrdersUiState.Content(
                    allOrders = listOf(orderA1, orderA2),
                    filteredOrders = listOf(orderA1, orderA2),
                    countsByFilter = mapOf(AdminOrderFilter.ALL to 2),
                    selectedFilter = AdminOrderFilter.ALL,
                    searchQuery = "",
                )
            )
        var showFontCheck by mutableStateOf(false)

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalFoodAppMotion provides FoodAppMotionConfig.Default) {
                if (!showFontCheck) {
                    AdminOrdersScreen(
                        uiState = adminState,
                        sessionKey = adminSession,
                        onBackClick = {},
                        onSelectFilter = {},
                        onSearchQueryChanged = {},
                        onRetry = {},
                        onOpenOrderDetail = {},
                    )
                } else {
                    val density = LocalDensity.current
                    CompositionLocalProvider(LocalDensity provides Density(density.density, 1.5f)) {
                        OrderSuccessScreen(
                            uiState =
                                OrderDetailUiState.Content(
                                    order = orderA1,
                                    viewerRole = UserRole.CUSTOMER,
                                    viewerUid = "uid_a",
                                    sessionGeneration = 1L,
                                ),
                            onRetry = {},
                            onTrackOrder = {},
                            onContinueShopping = {},
                            motionConfig = FoodAppMotionConfig.Disabled,
                        )
                    }
                }
            }
        }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithTag("order_card_ord_adm_2").assertIsDisplayed()
        val oldPixels = composeRule.onNodeWithTag("admin_orders_list").captureToImage().toPixelMap()
        val listTop =
            composeRule.onNodeWithTag("admin_orders_list").fetchSemanticsNode().boundsInRoot.top
        val card2Bounds =
            composeRule.onNodeWithTag("order_card_ord_adm_2").fetchSemanticsNode().boundsInRoot

        composeRule.runOnIdle {
            adminSession = MotionSessionKey(ownerKey = "admin:adm_2", sessionGeneration = 2L)
            adminState =
                AdminOrdersUiState.Content(
                    allOrders = listOf(orderB1),
                    filteredOrders = listOf(orderB1),
                    countsByFilter = mapOf(AdminOrderFilter.ALL to 1),
                    selectedFilter = AdminOrderFilter.ALL,
                    searchQuery = "",
                )
        }
        composeRule.mainClock.advanceTimeByFrame()
        val firstPixels =
            composeRule.onNodeWithTag("admin_orders_list").captureToImage().toPixelMap()
        composeRule.mainClock.advanceTimeBy(800L)
        val lastPixels =
            composeRule.onNodeWithTag("admin_orders_list").captureToImage().toPixelMap()
        var residual = 0
        var sampled = 0
        for (x in 60 until oldPixels.width - 60 step 2) {
            for (y in
                ((card2Bounds.top - listTop).toInt() + 45) until
                    minOf(oldPixels.height - 10, (card2Bounds.bottom - listTop).toInt() - 5) step
                    2) {
                if (oldPixels[x, y].red > 0.65f && lastPixels[x, y].red < 0.35f) {
                    sampled++
                    if (firstPixels[x, y].red > 0.5f) residual++
                }
            }
        }
        assertTrue("Expected >20 sampled admin card2 pixels, got $sampled", sampled > 20)
        assertEquals("AdminOrdersScreen leaked old pixels on frame 1", 0, residual)

        // 2. OrderSuccessMetaRow at fontScale = 1.5f never wraps "Phương thức" vertically (P3-02)
        composeRule.runOnIdle { showFontCheck = true }
        composeRule.mainClock.advanceTimeByFrame()
        val labelNode =
            composeRule
                .onAllNodesWithText("Phương thức", substring = true, useUnmergedTree = true)[0]
                .fetchSemanticsNode()
        val box = labelNode.size
        assertTrue(
            "Method label must stay readable at fontScale=1.5f, got $box",
            box.width > 0 && box.height < 3 * box.width,
        )
    }

    @Test
    fun task113_stress_realRoomAndFirebaseEmulator_concurrentDoubleTapCreatesSingleOrder(): Unit =
        runBlocking {
            val ep = debugEntryPoint()
            val firebaseAuth = ep.firebaseAuth()
            val firebaseDb = ep.firebaseDatabase()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val roomDb =
                Room.inMemoryDatabaseBuilder(appContext, AppDatabase::class.java)
                    .addMigrations(*AppDatabase.ALL_MIGRATIONS)
                    .build()
            val createdOrderIds = mutableListOf<String>()
            val email = "task113_stress_${UUID.randomUUID().toString().take(8)}@example.com"

            try {
                val authRepo = FirebaseAuthRepositoryImpl(firebaseAuth, scope)
                val userRepo = FirebaseUserRepositoryImpl(firebaseDb)
                val cartRepo = CartRepositoryImpl(roomDb, roomDb.cartDao())
                val foodRepo = FoodRepositoryImpl(firebaseDb, scope)
                val sessionManager = ep.userSessionManager()
                sessionManager.signOut()
                val orderRepo =
                    FirebaseOrderRepositoryImpl(
                        firebaseDatabase = firebaseDb,
                        database = roomDb,
                        currentAuthUidProvider = { authRepo.currentUser()?.uid },
                        isRtdbConnectedProvider = { foodRepo.isRtdbConnected.value },
                        clockMillis = ::noonVietnamMillis,
                    )

                val menuKeeper = scope.launch { foodRepo.menuSyncState.collect {} }
                val catKeeper = scope.launch { foodRepo.categoriesState.collect {} }
                val foodKeeper = scope.launch { foodRepo.foodsState.collect {} }
                val settingsKeeper = scope.launch { foodRepo.storeSettingsState.collect {} }
                val offsetKeeper = scope.launch { foodRepo.serverTimeOffsetMillis.collect {} }
                withTimeout(15_000L) {
                    foodRepo.isRtdbConnected.first { it }
                    foodRepo.menuSyncState.first { it is MenuSyncState.Verified }
                    foodRepo.categoriesState.first { it is DataStreamState.Success }
                    foodRepo.foodsState.first { it is DataStreamState.Success }
                    foodRepo.storeSettingsState.first {
                        it is DataStreamState.Success && it.data != null
                    }
                    foodRepo.serverTimeOffsetMillis.first { it != null }
                }

                val liveFoods = (foodRepo.foodsState.value as DataStreamState.Success).data
                val food1 = liveFoods.first { it.id == "food_001" }
                val reg =
                    sessionManager.register(
                        fullName = "Stress Test 113",
                        email = email,
                        phone = "0901234567",
                        password = "password123",
                    )
                assertTrue("Register must succeed: $reg", reg is AuthResult.Success)
                val customer =
                    sessionManager.sessionState.first { it is UserSessionState.Customer }
                        as UserSessionState.Customer
                val uid = customer.user.uid
                val owner = CartOwner.Account(uid)
                val addr =
                    UserAddress(
                        id = "addr_113",
                        recipientName = "Stress Test 113",
                        phone = "0901234567",
                        addressLine = "123 Le Loi, Q1",
                        note = "",
                        isDefault = true,
                    )
                assertTrue(userRepo.saveAddress(uid, addr) is AuthResult.Success)
                cartRepo.addItem(owner, food1, 2, "Stress note")

                val uuidPool = (1..5).map { UUID.randomUUID().toString() }
                val uuidIdx = AtomicInteger(0)
                val coordinator =
                    CheckoutCoordinator(
                        orderRepository = orderRepo,
                        cartRepository = cartRepo,
                        foodRepository = foodRepo,
                        userSessionManager = sessionManager,
                        validateCheckoutUseCase = ValidateCheckoutUseCase(),
                        orderIdGenerator = { uuidPool[uuidIdx.getAndIncrement()] },
                        clockMillis = ::noonVietnamMillis,
                    )

                // Fire 4 concurrent rapid taps with identical payload -> strictly 1 order created,
                // cart deducted once
                val deferreds =
                    (1..4).map { async { coordinator.placeOrder(addr, "Double tap stress", null) } }
                val outcomes = deferreds.map { it.await() }
                val successes = outcomes.filterIsInstance<CheckoutSubmitOutcome.Success>()
                assertTrue(
                    "At least one Success outcome expected: $outcomes",
                    successes.isNotEmpty(),
                )
                val distinctOrderIds = successes.map { it.orderId }.distinct()
                assertEquals(
                    "All concurrent taps must coalesce to strictly 1 orderId: $outcomes",
                    listOf(uuidPool[0]),
                    distinctOrderIds,
                )
                assertEquals("Must allocate strictly 1 UUID across 4 rapid taps", 1, uuidIdx.get())
                val createdId = distinctOrderIds.first()
                createdOrderIds.add(createdId)
                assertEquals(
                    "Cart must be deducted to 0 rows",
                    0,
                    cartRepo.observeCart(owner).first().size,
                )

                menuKeeper.cancel()
                catKeeper.cancel()
                foodKeeper.cancel()
                settingsKeeper.cancel()
                offsetKeeper.cancel()
            } finally {
                for (oid in createdOrderIds) {
                    runCatching { rtdbAdminDelete("Orders/$oid") }
                }
                roomDb.close()
                scope.cancel()
            }
        }
}
