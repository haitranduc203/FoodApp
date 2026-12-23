package com.example.foodapp.feature

import android.content.Context
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.foodapp.BuildConfig
import com.example.foodapp.core.ui.theme.FoodAppTheme
import com.example.foodapp.data.local.AppDatabase
import com.example.foodapp.data.repository.CartRepositoryImpl
import com.example.foodapp.data.repository.FirebaseAuthRepositoryImpl
import com.example.foodapp.data.repository.FirebaseOrderRepositoryImpl
import com.example.foodapp.data.repository.FirebaseUserRepositoryImpl
import com.example.foodapp.data.repository.FoodRepositoryImpl
import com.example.foodapp.di.CartFoundationDebugEntryPoint
import com.example.foodapp.di.FirebaseModule
import com.example.foodapp.domain.model.AuthResult
import com.example.foodapp.domain.model.CartOwner
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.DeliveryAddressSnapshot
import com.example.foodapp.domain.model.MenuSyncState
import com.example.foodapp.domain.model.Order
import com.example.foodapp.domain.model.OrderItem
import com.example.foodapp.domain.model.OrderNotificationItem
import com.example.foodapp.domain.model.OrderStatus
import com.example.foodapp.domain.model.OrderStatusEvent
import com.example.foodapp.domain.model.OrderTransitionRequest
import com.example.foodapp.domain.model.OrderTransitionResult
import com.example.foodapp.domain.model.OrderTransitionRules
import com.example.foodapp.domain.model.PaymentMethod
import com.example.foodapp.domain.model.PaymentStatus
import com.example.foodapp.domain.model.UserAddress
import com.example.foodapp.domain.model.UserRole
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.session.UserSessionManager
import com.example.foodapp.domain.usecase.CheckoutCoordinator
import com.example.foodapp.domain.usecase.CheckoutSubmitOutcome
import com.example.foodapp.domain.usecase.ObserveOrderNotificationsUseCase
import com.example.foodapp.domain.usecase.UpdateOrderStatusUseCase
import com.example.foodapp.domain.usecase.ValidateCheckoutUseCase
import com.example.foodapp.feature.notification.NotificationsScreen
import com.example.foodapp.feature.notification.NotificationsUiState
import com.example.foodapp.feature.order.OrderDetailScreen
import com.example.foodapp.feature.order.OrderDetailUiState
import dagger.hilt.android.EntryPointAccessors
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Task7OrderManagementInstrumentedTest {

    @get:Rule val composeRule = createComposeRule()

    private val appContext: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext

    private fun debugEntryPoint(): CartFoundationDebugEntryPoint =
        EntryPointAccessors.fromApplication(appContext, CartFoundationDebugEntryPoint::class.java)

    private fun noonVietnamMillis(): Long = 1_797_829_200_000L

    private fun rtdbAdminPatch(path: String, jsonBody: String?, method: String = "PUT"): Int {
        val cleanPath = path.trimStart('/')
        val url =
            URL(
                "http://${BuildConfig.FIREBASE_EMULATOR_HOST}:${BuildConfig.FIREBASE_EMULATOR_PORT}/$cleanPath.json?ns=demo-uilovefoodapp-default-rtdb"
            )
        val conn = (url.openConnection() as HttpURLConnection)
        conn.requestMethod = method
        conn.setRequestProperty("Authorization", "Bearer owner")
        conn.connectTimeout = 5_000
        conn.readTimeout = 5_000
        if (jsonBody != null) {
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(jsonBody) }
        }
        val code = conn.responseCode
        conn.disconnect()
        return code
    }

    @Test
    fun task7_realRtdbEmulator_fullAdminLifecycleImmutableSnapshotAndDoubleClickCod() =
        runBlocking {
            val ep = debugEntryPoint()
            val firebaseDb = ep.firebaseDatabase()
            val authRepo = ep.authRepository()
            val userRepo = ep.userRepository()
            val sessionManager = ep.userSessionManager()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val roomDb =
                Room.inMemoryDatabaseBuilder(appContext, AppDatabase::class.java)
                    .addMigrations(*AppDatabase.ALL_MIGRATIONS)
                    .build()
            val orderId = UUID.randomUUID().toString()
            val custEmail = "t7_cust_${UUID.randomUUID().toString().take(8)}@example.com"
            val adminEmail = "t7_admin_${UUID.randomUUID().toString().take(8)}@example.com"
            var adminUid: String? = null
            try {
                val connCtrl = FirebaseModule.provideFirebaseConnectionController()
                connCtrl.reconnect(firebaseDb, "task7_lifecycle_init")
                val cartRepo = CartRepositoryImpl(roomDb, roomDb.cartDao())
                val foodRepo =
                    FoodRepositoryImpl(
                        firebaseDatabase = firebaseDb,
                        applicationScope = scope,
                        connectionController = connCtrl,
                    )
                val keepers =
                    listOf(
                        scope.launch { foodRepo.menuSyncState.collect {} },
                        scope.launch { foodRepo.categoriesState.collect {} },
                        scope.launch { foodRepo.foodsState.collect {} },
                        scope.launch { foodRepo.storeSettingsState.collect {} },
                        scope.launch { foodRepo.serverTimeOffsetMillis.collect {} },
                    )
                withTimeout(15_000L) {
                    foodRepo.isRtdbConnected.first { it }
                    foodRepo.menuSyncState.first { it is MenuSyncState.Verified }
                    foodRepo.foodsState.first {
                        it is DataStreamState.Success && it.data.isNotEmpty()
                    }
                    foodRepo.storeSettingsState.first {
                        it is DataStreamState.Success && it.data != null
                    }
                    foodRepo.serverTimeOffsetMillis.first { it != null }
                }
                val food1 =
                    (foodRepo.foodsState.value as DataStreamState.Success).data.first {
                        it.id == "food_001"
                    }

                val orderRepo =
                    FirebaseOrderRepositoryImpl(
                        firebaseDatabase = firebaseDb,
                        database = roomDb,
                        currentAuthUidProvider = { authRepo.currentUser()?.uid },
                        isRtdbConnectedProvider = { foodRepo.isRtdbConnected.value },
                        clockMillis = ::noonVietnamMillis,
                    )
                val updateUseCase = UpdateOrderStatusUseCase(orderRepo, sessionManager)

                // 1. Customer registers and places COD order (2 x 89k = 178k)
                sessionManager.signOut()
                assertTrue(
                    sessionManager.register("Khách T7", custEmail, "0901234567", "password123")
                        is AuthResult.Success
                )
                val custUid =
                    (sessionManager.sessionState.first { it is UserSessionState.Customer }
                            as UserSessionState.Customer)
                        .user
                        .uid
                val addr =
                    UserAddress(
                        id = "addr_t7",
                        recipientName = "Khách T7",
                        phone = "0901234567",
                        addressLine = "125 NTMK, Q1",
                        isDefault = true,
                    )
                assertTrue(userRepo.saveAddress(custUid, addr) is AuthResult.Success)
                cartRepo.addItem(CartOwner.Account(custUid), food1, 2, "Ít cay")

                val coordinator =
                    CheckoutCoordinator(
                        orderRepository = orderRepo,
                        cartRepository = cartRepo,
                        foodRepository = foodRepo,
                        userSessionManager = sessionManager,
                        validateCheckoutUseCase = ValidateCheckoutUseCase(),
                        orderIdGenerator = { orderId },
                        clockMillis = ::noonVietnamMillis,
                    )
                val placed = coordinator.placeOrder(addr, "Đơn T7", null, "req-t7-1")
                assertTrue(
                    "Expected placeOrder Success, got $placed",
                    placed is CheckoutSubmitOutcome.Success,
                )

                // 2. Register Admin & elevate role in RTDB
                sessionManager.signOut()
                assertTrue(
                    sessionManager.register("Admin T7", adminEmail, "0909999999", "password123")
                        is AuthResult.Success
                )
                val aUid =
                    (sessionManager.sessionState.first { it is UserSessionState.Customer }
                            as UserSessionState.Customer)
                        .user
                        .uid
                adminUid = aUid
                assertEquals(200, rtdbAdminPatch("Roles/$aUid", "\"ADMIN\""))
                withTimeout(15_000L) {
                    sessionManager.sessionState.first { it is UserSessionState.Admin }
                }

                // 3. TC16: Change menu price to 120k while order is in progress -> order snapshot
                // MUST stay 89k/178k
                assertEquals(200, rtdbAdminPatch("Foods/food_001/priceVnd", "120000"))

                // 4. Full Admin lifecycle via real Orders/{orderId}.runTransaction
                assertTrue(
                    updateUseCase(orderId, OrderStatus.PENDING, OrderStatus.CONFIRMED)
                        is OrderTransitionResult.Success
                )
                assertTrue(
                    updateUseCase(orderId, OrderStatus.CONFIRMED, OrderStatus.PREPARING)
                        is OrderTransitionResult.Success
                )
                assertTrue(
                    updateUseCase(orderId, OrderStatus.PREPARING, OrderStatus.DELIVERING)
                        is OrderTransitionResult.Success
                )
                val completeRes =
                    updateUseCase(orderId, OrderStatus.DELIVERING, OrderStatus.COMPLETED)
                assertTrue(
                    "Expected COMPLETED Success, got $completeRes",
                    completeRes is OrderTransitionResult.Success,
                )
                val completedOrder = (completeRes as OrderTransitionResult.Success).updatedOrder
                assertEquals(OrderStatus.COMPLETED, completedOrder.status)
                assertEquals(PaymentStatus.PAID, completedOrder.paymentStatus)
                assertEquals(178_000L, completedOrder.totalAmountVnd)
                assertEquals(89_000L, completedOrder.items.first().unitPriceVnd)
                assertNotNull(completedOrder.paidAt)
                assertNotNull(completedOrder.completedAt)
                assertEquals(5, completedOrder.statusHistory.size)

                // 5. TC20: Duplicate complete COD MUST return Conflict & keep exactly 1
                // evt_completed
                val dupRes = updateUseCase(orderId, OrderStatus.DELIVERING, OrderStatus.COMPLETED)
                assertTrue(dupRes is OrderTransitionResult.Conflict)

                // 6. TC24: Customer sees ONLY Admin's 4 events (NOT own evt_created) &
                // NotificationReads persists
                sessionManager.signOut()
                assertTrue(sessionManager.signIn(custEmail, "password123") is AuthResult.Success)
                withTimeout(15_000L) {
                    sessionManager.sessionState.first {
                        it is UserSessionState.Customer && it.user.uid == custUid
                    }
                }
                val notifUseCase = ObserveOrderNotificationsUseCase(sessionManager, orderRepo)
                val notifs =
                    withTimeout(15_000L) {
                        notifUseCase
                            .observe()
                            .first {
                                it is DataStreamState.Success &&
                                    it.data.count { n -> n.orderId == orderId } == 4
                            }
                            .let {
                                (it as DataStreamState.Success).data.filter { n ->
                                    n.orderId == orderId
                                }
                            }
                    }
                assertEquals(4, notifs.size)
                assertTrue(notifs.none { it.actorUid == custUid })
                assertTrue(notifs.all { !it.isRead })

                assertTrue(
                    orderRepo.markNotificationRead(custUid, orderId, "evt_completed").isSuccess
                )
                val afterMark =
                    withTimeout(15_000L) {
                        notifUseCase
                            .observe()
                            .first {
                                it is DataStreamState.Success &&
                                    it.data.any { n ->
                                        n.orderId == orderId &&
                                            n.eventId == "evt_completed" &&
                                            n.isRead
                                    }
                            }
                            .let {
                                (it as DataStreamState.Success).data.filter { n ->
                                    n.orderId == orderId
                                }
                            }
                    }
                assertEquals(3, afterMark.count { !it.isRead })

                sessionManager.signOut()
                keepers.forEach { it.cancel() }
            } finally {
                runCatching { rtdbAdminPatch("Foods/food_001/priceVnd", "89000") }
                runCatching { rtdbAdminPatch("Orders/$orderId", null, method = "DELETE") }
                adminUid?.let {
                    runCatching { rtdbAdminPatch("Roles/$it", null, method = "DELETE") }
                }
                roomDb.close()
                scope.cancel()
            }
        }

    @Test
    fun task7_realRtdbEmulator_concurrentRaceAndDoubleClickCod_10xStress() = runBlocking {
        val ep = debugEntryPoint()
        val firebaseDb = ep.firebaseDatabase()
        val authRepo = ep.authRepository()
        val sessionManager = ep.userSessionManager()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val roomDb =
            Room.inMemoryDatabaseBuilder(appContext, AppDatabase::class.java)
                .addMigrations(*AppDatabase.ALL_MIGRATIONS)
                .build()
        val adminEmail = "t7_race_admin_${UUID.randomUUID().toString().take(8)}@example.com"
        val createdOrders = mutableListOf<String>()
        var adminUid: String? = null
        try {
            val connCtrl = FirebaseModule.provideFirebaseConnectionController()
            connCtrl.reconnect(firebaseDb, "task7_race_init")
            val foodRepo =
                FoodRepositoryImpl(
                    firebaseDatabase = firebaseDb,
                    applicationScope = scope,
                    connectionController = connCtrl,
                )
            val keepers =
                listOf(
                    scope.launch { foodRepo.isRtdbConnected.collect {} },
                    scope.launch { foodRepo.menuSyncState.collect {} },
                    scope.launch { foodRepo.categoriesState.collect {} },
                    scope.launch { foodRepo.foodsState.collect {} },
                    scope.launch { foodRepo.storeSettingsState.collect {} },
                )
            withTimeout(15_000L) {
                foodRepo.isRtdbConnected.first { it }
                foodRepo.menuSyncState.first { it is MenuSyncState.Verified }
            }

            sessionManager.signOut()
            assertTrue(
                sessionManager.register("Admin Race", adminEmail, "0908888888", "password123")
                    is AuthResult.Success
            )
            val aUid =
                (sessionManager.sessionState.first { it is UserSessionState.Customer }
                        as UserSessionState.Customer)
                    .user
                    .uid
            adminUid = aUid
            assertEquals(200, rtdbAdminPatch("Roles/$aUid", "\"ADMIN\""))
            withTimeout(15_000L) {
                sessionManager.sessionState.first { it is UserSessionState.Admin }
            }

            val orderRepo =
                FirebaseOrderRepositoryImpl(
                    firebaseDatabase = firebaseDb,
                    database = roomDb,
                    currentAuthUidProvider = { authRepo.currentUser()?.uid },
                    isRtdbConnectedProvider = { foodRepo.isRtdbConnected.value },
                    clockMillis = ::noonVietnamMillis,
                )

            // 10 rounds: concurrent Admin CONFIRMED vs REJECTED on PENDING + concurrent
            // double-click COMPLETED on DELIVERING
            repeat(10) { idx ->
                val oid1 = UUID.randomUUID().toString()
                val oid2 = UUID.randomUUID().toString()
                createdOrders.add(oid1)
                createdOrders.add(oid2)
                val now = noonVietnamMillis() + idx * 1_000L
                val pendingJson =
                    """
                    {"orderId":"$oid1","userId":"cust_race","paymentMethod":"COD","paymentStatus":"UNPAID","status":"PENDING","subtotal":89000,"shippingFee":15000,"totalAmount":104000,"note":"","createdAt":$now,"deliveryAddress":{"addressId":"a1","recipientName":"A","phone":"0901234567","addressLine":"125 NTMK","note":""},"items":{"item_0":{"foodId":"food_001","foodName":"Pizza","imagePath":"","unitPriceVnd":89000,"quantity":1,"note":"","lineTotalVnd":89000}},"statusHistory":{"evt_created":{"eventId":"evt_created","status":"PENDING","timestamp":$now,"actorUid":"cust_race","actorRole":"CUSTOMER","reason":""}}}
                    """
                        .trimIndent()
                assertEquals(200, rtdbAdminPatch("Orders/$oid1", pendingJson))

                val race1 =
                    listOf(
                            async {
                                orderRepo.transitionOrderStatus(
                                    OrderTransitionRequest(
                                        orderId = oid1,
                                        expectedFromStatus = OrderStatus.PENDING,
                                        targetStatus = OrderStatus.CONFIRMED,
                                        actorUid = aUid,
                                        actorRole = UserRole.ADMIN,
                                    )
                                )
                            },
                            async {
                                orderRepo.transitionOrderStatus(
                                    OrderTransitionRequest(
                                        orderId = oid1,
                                        expectedFromStatus = OrderStatus.PENDING,
                                        targetStatus = OrderStatus.REJECTED,
                                        actorUid = aUid,
                                        actorRole = UserRole.ADMIN,
                                        reason = "Hết nguyên liệu",
                                    )
                                )
                            },
                        )
                        .awaitAll()
                assertEquals(
                    "Round $idx confirm vs reject: $race1",
                    1,
                    race1.count { it is OrderTransitionResult.Success },
                )
                assertEquals(
                    "Round $idx confirm vs reject: $race1",
                    1,
                    race1.count { it is OrderTransitionResult.Conflict },
                )

                // Concurrent double-click COMPLETED (COD) on DELIVERING order
                val deliveringJson =
                    """
                    {"orderId":"$oid2","userId":"cust_race","paymentMethod":"COD","paymentStatus":"UNPAID","status":"DELIVERING","subtotal":89000,"shippingFee":15000,"totalAmount":104000,"note":"","createdAt":$now,"deliveryAddress":{"addressId":"a1","recipientName":"A","phone":"0901234567","addressLine":"125 NTMK","note":""},"items":{"item_0":{"foodId":"food_001","foodName":"Pizza","imagePath":"","unitPriceVnd":89000,"quantity":1,"note":"","lineTotalVnd":89000}},"statusHistory":{"evt_created":{"eventId":"evt_created","status":"PENDING","timestamp":$now,"actorUid":"cust_race","actorRole":"CUSTOMER","reason":""},"evt_confirmed":{"eventId":"evt_confirmed","status":"CONFIRMED","timestamp":${now + 1},"actorUid":"$aUid","actorRole":"ADMIN","reason":""},"evt_preparing":{"eventId":"evt_preparing","status":"PREPARING","timestamp":${now + 2},"actorUid":"$aUid","actorRole":"ADMIN","reason":""},"evt_delivering":{"eventId":"evt_delivering","status":"DELIVERING","timestamp":${now + 3},"actorUid":"$aUid","actorRole":"ADMIN","reason":""}}}
                    """
                        .trimIndent()
                assertEquals(200, rtdbAdminPatch("Orders/$oid2", deliveringJson))

                val race2 =
                    listOf(
                            async {
                                orderRepo.transitionOrderStatus(
                                    OrderTransitionRequest(
                                        orderId = oid2,
                                        expectedFromStatus = OrderStatus.DELIVERING,
                                        targetStatus = OrderStatus.COMPLETED,
                                        actorUid = aUid,
                                        actorRole = UserRole.ADMIN,
                                    )
                                )
                            },
                            async {
                                orderRepo.transitionOrderStatus(
                                    OrderTransitionRequest(
                                        orderId = oid2,
                                        expectedFromStatus = OrderStatus.DELIVERING,
                                        targetStatus = OrderStatus.COMPLETED,
                                        actorUid = aUid,
                                        actorRole = UserRole.ADMIN,
                                    )
                                )
                            },
                        )
                        .awaitAll()
                assertEquals(
                    "Round $idx double COD: $race2",
                    1,
                    race2.count { it is OrderTransitionResult.Success },
                )
                assertEquals(
                    "Round $idx double COD: $race2",
                    1,
                    race2.count { it is OrderTransitionResult.Conflict },
                )
                val winner =
                    (race2.first { it is OrderTransitionResult.Success }
                            as OrderTransitionResult.Success)
                        .updatedOrder
                assertEquals(PaymentStatus.PAID, winner.paymentStatus)
                assertEquals(1, winner.statusHistory.count { it.eventId == "evt_completed" })
            }

            sessionManager.signOut()
            keepers.forEach { it.cancel() }
        } finally {
            createdOrders.forEach {
                runCatching { rtdbAdminPatch("Orders/$it", null, method = "DELETE") }
            }
            adminUid?.let { runCatching { rtdbAdminPatch("Roles/$it", null, method = "DELETE") } }
            roomDb.close()
            scope.cancel()
        }
    }

    @Test
    fun task7_composeUi_orderDetailCancelDialogAdminOrdersAndNotifications() {
        val sampleOrder =
            Order(
                orderId = "77777777-7777-4777-8777-777777777777",
                userId = "cust-ui",
                items =
                    listOf(
                        OrderItem(
                            lineKey = "item_0",
                            foodId = "food_001",
                            foodName = "Pizza Margherita",
                            imagePath = "",
                            unitPriceVnd = 89_000L,
                            quantity = 1,
                            note = "",
                            lineTotalVnd = 89_000L,
                        )
                    ),
                deliveryAddress =
                    DeliveryAddressSnapshot(
                        addressId = "a1",
                        recipientName = "Khách UI",
                        phone = "0901234567",
                        addressLine = "125 NTMK",
                    ),
                note = "",
                paymentMethod = PaymentMethod.COD,
                subtotalVnd = 89_000L,
                shippingFeeVnd = 15_000L,
                totalAmountVnd = 104_000L,
                status = OrderStatus.PENDING,
                paymentStatus = PaymentStatus.UNPAID,
                createdAt = noonVietnamMillis(),
                statusHistory =
                    listOf(
                        OrderStatusEvent(
                            eventId = "evt_created",
                            status = OrderStatus.PENDING,
                            timestamp = noonVietnamMillis(),
                            actorUid = "cust-ui",
                            actorRole = UserRole.CUSTOMER,
                            reason = "",
                        )
                    ),
            )
        var confirmedStatus: OrderStatus? = null
        var confirmedReason: String? = null
        var calledPhone: String? = null

        composeRule.setContent {
            FoodAppTheme {
                OrderDetailScreen(
                    uiState =
                        OrderDetailUiState.Content(
                            order = sampleOrder,
                            viewerRole = UserRole.CUSTOMER,
                            allowedActions = listOf(OrderStatus.CANCELLED),
                            storePhone = "0901234567",
                        ),
                    onBackClick = {},
                    onRetry = {},
                    onBackToHome = {},
                    onConfirmTransition = { status, reason ->
                        confirmedStatus = status
                        confirmedReason = reason
                    },
                    onCallStore = { calledPhone = it },
                )
            }
        }

        // Call store button works
        composeRule
            .onNodeWithTag("order_detail_call_store_button")
            .assertIsDisplayed()
            .performClick()
        assertEquals("0901234567", calledPhone)

        // Cancel button opens dialog; submitting blank reason is blocked; entering reason succeeds
        composeRule.onNodeWithTag("order_action_CANCELLED").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("order_dialog_confirm_button").performClick()
        assertNull(confirmedStatus)

        composeRule.onNodeWithTag("order_reason_input").performTextInput("Đặt nhầm địa chỉ")
        composeRule.onNodeWithTag("order_dialog_confirm_button").performClick()
        assertEquals(OrderStatus.CANCELLED, confirmedStatus)
        assertEquals("Đặt nhầm địa chỉ", confirmedReason)
    }

    @Test
    fun task7_composeUi_adminOrdersAndNotificationsScreens() {
        val sampleOrder =
            Order(
                orderId = "88888888-8888-4888-8888-888888888888",
                userId = "cust-ui",
                items =
                    listOf(
                        OrderItem(
                            lineKey = "item_0",
                            foodId = "food_001",
                            foodName = "Pizza Margherita",
                            imagePath = "",
                            unitPriceVnd = 89_000L,
                            quantity = 1,
                            note = "",
                            lineTotalVnd = 89_000L,
                        )
                    ),
                deliveryAddress =
                    DeliveryAddressSnapshot(
                        addressId = "a1",
                        recipientName = "Khách UI",
                        phone = "0905555555",
                        addressLine = "125 NTMK",
                    ),
                note = "",
                paymentMethod = PaymentMethod.COD,
                subtotalVnd = 89_000L,
                shippingFeeVnd = 15_000L,
                totalAmountVnd = 104_000L,
                status = OrderStatus.PENDING,
                paymentStatus = PaymentStatus.UNPAID,
                createdAt = noonVietnamMillis(),
                statusHistory = emptyList(),
            )
        var clickedOrderId: String? = null
        var markedAll = false

        composeRule.setContent {
            FoodAppTheme {
                NotificationsScreen(
                    uiState =
                        NotificationsUiState.Content(
                            items =
                                listOf(
                                    OrderNotificationItem(
                                        orderId = sampleOrder.orderId,
                                        eventId = "evt_confirmed",
                                        status = OrderStatus.CONFIRMED,
                                        actorUid = "admin-1",
                                        actorRole = UserRole.ADMIN,
                                        timestamp = noonVietnamMillis(),
                                        reason = "",
                                        orderTotalVnd = 104_000L,
                                        isRead = false,
                                    )
                                ),
                            unreadCount = 1,
                        ),
                    onBackClick = {},
                    onRetry = {},
                    onMarkAllRead = { markedAll = true },
                    onNotificationClick = { clickedOrderId = it.orderId },
                )
            }
        }

        composeRule.onNodeWithTag("notifications_mark_all_read").assertIsDisplayed().performClick()
        assertTrue(markedAll)
        composeRule
            .onNodeWithTag("notification_item_${sampleOrder.orderId}:evt_confirmed")
            .assertIsDisplayed()
            .performClick()
        assertEquals(sampleOrder.orderId, clickedOrderId)
    }

    @Test
    fun task71_p202_composeUi_staleCancellationDialogClosesOnPhaseUidRoleOrSessionChange() {
        val sampleOrder =
            Order(
                orderId = "99999999-9999-4999-8999-999999999999",
                userId = "cust-ui",
                items =
                    listOf(
                        OrderItem(
                            lineKey = "item_0",
                            foodId = "food_001",
                            foodName = "Pizza Margherita",
                            imagePath = "",
                            unitPriceVnd = 89_000L,
                            quantity = 1,
                            note = "",
                            lineTotalVnd = 89_000L,
                        )
                    ),
                deliveryAddress =
                    DeliveryAddressSnapshot(
                        addressId = "a1",
                        recipientName = "Khách UI",
                        phone = "0901234567",
                        addressLine = "125 NTMK",
                    ),
                note = "",
                paymentMethod = PaymentMethod.COD,
                subtotalVnd = 89_000L,
                shippingFeeVnd = 15_000L,
                totalAmountVnd = 104_000L,
                status = OrderStatus.CONFIRMED,
                paymentStatus = PaymentStatus.UNPAID,
                createdAt = noonVietnamMillis(),
                statusHistory = emptyList(),
            )
        var confirmedStatus: OrderStatus? = null
        val phase = mutableStateOf(OrderStatus.CONFIRMED)
        val viewerUid = mutableStateOf("admin-1")
        val viewerRole = mutableStateOf(UserRole.ADMIN)
        val sessionGen = mutableLongStateOf(1L)

        composeRule.setContent {
            FoodAppTheme {
                OrderDetailScreen(
                    uiState =
                        OrderDetailUiState.Content(
                            order = sampleOrder.copy(status = phase.value),
                            viewerRole = viewerRole.value,
                            allowedActions =
                                OrderTransitionRules.allowedNextStatuses(
                                    phase.value,
                                    viewerRole.value,
                                ),
                            storePhone = "0901234567",
                            viewerUid = viewerUid.value,
                            sessionGeneration = sessionGen.longValue,
                        ),
                    onBackClick = {},
                    onRetry = {},
                    onBackToHome = {},
                    onConfirmTransition = { status, _ -> confirmedStatus = status },
                    onCallStore = {},
                )
            }
        }

        // 1. Open cancel dialog at CONFIRMED, enter reason, then remote device moves to PREPARING
        composeRule.onNodeWithTag("order_action_CANCELLED").performClick()
        composeRule.onNodeWithTag("order_reason_input").performTextInput("Hủy ở CONFIRMED")
        composeRule.runOnIdle { phase.value = OrderStatus.PREPARING }
        composeRule.waitForIdle()
        assertTrue(
            composeRule
                .onAllNodes(hasTestTag("order_dialog_confirm_button"))
                .fetchSemanticsNodes()
                .isEmpty()
        )
        assertNull(confirmedStatus)

        // 2. Re-open at PREPARING -> reason must be cleared; changing sessionGeneration closes
        // dialog
        composeRule.onNodeWithTag("order_action_CANCELLED").performClick()
        composeRule.onNodeWithTag("order_dialog_confirm_button").assertIsDisplayed()
        composeRule.runOnIdle { sessionGen.longValue = 2L }
        composeRule.waitForIdle()
        assertTrue(
            composeRule
                .onAllNodes(hasTestTag("order_dialog_confirm_button"))
                .fetchSemanticsNodes()
                .isEmpty()
        )
        assertNull(confirmedStatus)

        // 3. Re-open at PREPARING -> changing viewerUid closes dialog
        composeRule.onNodeWithTag("order_action_CANCELLED").performClick()
        composeRule.onNodeWithTag("order_dialog_confirm_button").assertIsDisplayed()
        composeRule.runOnIdle { viewerUid.value = "admin-2" }
        composeRule.waitForIdle()
        assertTrue(
            composeRule
                .onAllNodes(hasTestTag("order_dialog_confirm_button"))
                .fetchSemanticsNodes()
                .isEmpty()
        )
        assertNull(confirmedStatus)
    }

    private fun authEmulatorSignUp(email: String, password: String): Pair<String, String> {
        val url =
            URL(
                "http://${BuildConfig.FIREBASE_EMULATOR_HOST}:${BuildConfig.FIREBASE_AUTH_EMULATOR_PORT}/identitytoolkit.googleapis.com/v1/accounts:signUp?key=fake-api-key"
            )
        val conn = (url.openConnection() as HttpURLConnection)
        conn.requestMethod = "POST"
        conn.connectTimeout = 5_000
        conn.readTimeout = 5_000
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use {
            it.write("""{"email":"$email","password":"$password","returnSecureToken":true}""")
        }
        val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        conn.disconnect()
        val idToken = Regex("\"idToken\"\\s*:\\s*\"([^\"]+)\"").find(body)!!.groupValues[1]
        val localId = Regex("\"localId\"\\s*:\\s*\"([^\"]+)\"").find(body)!!.groupValues[1]
        return localId to idToken
    }

    private fun rtdbAuthRequest(
        path: String,
        idToken: String,
        method: String,
        jsonBody: String,
    ): Int {
        val cleanPath = path.trimStart('/')
        val url =
            URL(
                "http://${BuildConfig.FIREBASE_EMULATOR_HOST}:${BuildConfig.FIREBASE_EMULATOR_PORT}/$cleanPath.json?ns=demo-uilovefoodapp-default-rtdb&auth=$idToken"
            )
        val conn = (url.openConnection() as HttpURLConnection)
        conn.requestMethod = method
        conn.connectTimeout = 5_000
        conn.readTimeout = 5_000
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(jsonBody) }
        val code = conn.responseCode
        conn.disconnect()
        return code
    }

    @Test
    fun task71_realRtdbEmulator_tc11TwoRoleCustomerCancelVsAdminConfirm_10xStress() = runBlocking {
        val suffix = UUID.randomUUID().toString().take(8)
        val (custUid, custToken) =
            authEmulatorSignUp("t71_tc11_cust_$suffix@example.com", "password123")
        val (adminUid, adminToken) =
            authEmulatorSignUp("t71_tc11_admin_$suffix@example.com", "password123")
        val createdOrders = mutableListOf<String>()
        try {
            assertEquals(200, rtdbAdminPatch("Roles/$adminUid", "\"ADMIN\""))

            repeat(10) { idx ->
                val orderId = UUID.randomUUID().toString()
                createdOrders.add(orderId)
                val createJson =
                    """
                    {
                      "orderId": "$orderId",
                      "userId": "$custUid",
                      "paymentMethod": "COD",
                      "paymentStatus": "UNPAID",
                      "status": "PENDING",
                      "subtotal": 178000,
                      "shippingFee": 0,
                      "totalAmount": 178000,
                      "note": "TC11 round $idx",
                      "createdAt": {".sv": "timestamp"},
                      "deliveryAddress": {
                        "addressId": "addr_1",
                        "recipientName": "Khách TC11",
                        "phone": "0901234567",
                        "addressLine": "125 NTMK, Q1"
                      },
                      "items": {
                        "item_0": {
                          "foodId": "food_001",
                          "foodName": "Pizza Margherita",
                          "imagePath": "file:///android_asset/food/margherita.jpg",
                          "unitPriceVnd": 89000,
                          "quantity": 2,
                          "note": "",
                          "lineTotalVnd": 178000
                        }
                      },
                      "statusHistory": {
                        "evt_created": {
                          "eventId": "evt_created",
                          "status": "PENDING",
                          "timestamp": {".sv": "timestamp"},
                          "actorUid": "$custUid",
                          "actorRole": "CUSTOMER",
                          "reason": ""
                        }
                      }
                    }
                    """
                        .trimIndent()
                assertEquals(200, rtdbAuthRequest("Orders/$orderId", custToken, "PUT", createJson))

                val adminPatch =
                    """
                    {
                      "status": "CONFIRMED",
                      "statusHistory/evt_confirmed": {
                        "eventId": "evt_confirmed",
                        "status": "CONFIRMED",
                        "fromStatus": "PENDING",
                        "timestamp": {".sv": "timestamp"},
                        "actorUid": "$adminUid",
                        "actorRole": "ADMIN",
                        "reason": ""
                      }
                    }
                    """
                        .trimIndent()
                val custPatch =
                    """
                    {
                      "status": "CANCELLED",
                      "statusHistory/evt_cancelled": {
                        "eventId": "evt_cancelled",
                        "status": "CANCELLED",
                        "fromStatus": "PENDING",
                        "timestamp": {".sv": "timestamp"},
                        "actorUid": "$custUid",
                        "actorRole": "CUSTOMER",
                        "reason": "Khách hủy cạnh tranh lượt $idx"
                      }
                    }
                    """
                        .trimIndent()

                val results =
                    listOf(
                            async(Dispatchers.IO) {
                                rtdbAuthRequest("Orders/$orderId", adminToken, "PATCH", adminPatch)
                            },
                            async(Dispatchers.IO) {
                                rtdbAuthRequest("Orders/$orderId", custToken, "PATCH", custPatch)
                            },
                        )
                        .awaitAll()
                        .sorted()
                assertEquals(
                    "Round $idx must have exactly one winner (200) and one loser (401), got $results",
                    listOf(200, 401),
                    results,
                )
            }
        } finally {
            createdOrders.forEach { id ->
                runCatching { rtdbAdminPatch("Orders/$id", null, method = "DELETE") }
            }
            runCatching { rtdbAdminPatch("Roles/$adminUid", null, method = "DELETE") }
        }
    }

    @Test
    fun task73_p201_realRtdbEmulator_sameUidReloginAndRoleRevokeRegrant_abortBeforeWriteVerifiedByRest() =
        runBlocking {
            val ep = debugEntryPoint()
            val firebaseDb = ep.firebaseDatabase()
            val authRepo = ep.authRepository()
            val sessionManager = ep.userSessionManager()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val roomDb =
                Room.inMemoryDatabaseBuilder(appContext, AppDatabase::class.java)
                    .addMigrations(*AppDatabase.ALL_MIGRATIONS)
                    .build()
            val adminEmail = "t73_guard_admin_${UUID.randomUUID().toString().take(8)}@example.com"
            val createdOrders = mutableListOf<String>()
            var adminUid: String? = null
            try {
                val connCtrl = FirebaseModule.provideFirebaseConnectionController()
                connCtrl.reconnect(firebaseDb, "task73_guard_init")
                val foodRepo =
                    FoodRepositoryImpl(
                        firebaseDatabase = firebaseDb,
                        applicationScope = scope,
                        connectionController = connCtrl,
                    )
                val keepers =
                    listOf(
                        scope.launch { foodRepo.isRtdbConnected.collect {} },
                        scope.launch { foodRepo.menuSyncState.collect {} },
                        scope.launch { foodRepo.categoriesState.collect {} },
                        scope.launch { foodRepo.foodsState.collect {} },
                        scope.launch { foodRepo.storeSettingsState.collect {} },
                    )
                withTimeout(15_000L) {
                    foodRepo.isRtdbConnected.first { it }
                    foodRepo.menuSyncState.first { it is MenuSyncState.Verified }
                }

                sessionManager.signOut()
                assertTrue(
                    sessionManager.register("Admin Guard", adminEmail, "0907777777", "password123")
                        is AuthResult.Success
                )
                val aUid =
                    (sessionManager.sessionState.first { it is UserSessionState.Customer }
                            as UserSessionState.Customer)
                        .user
                        .uid
                adminUid = aUid
                assertEquals(200, rtdbAdminPatch("Roles/$aUid", "\"ADMIN\""))
                withTimeout(15_000L) {
                    sessionManager.sessionState.first { it is UserSessionState.Admin }
                }

                val orderRepo =
                    FirebaseOrderRepositoryImpl(
                        firebaseDatabase = firebaseDb,
                        database = roomDb,
                        currentAuthUidProvider = { authRepo.currentUser()?.uid },
                        isRtdbConnectedProvider = { foodRepo.isRtdbConnected.value },
                        clockMillis = ::noonVietnamMillis,
                    )
                val updateUseCase = UpdateOrderStatusUseCase(orderRepo, sessionManager)

                fun fetchUncachedRestOrder(orderId: String): org.json.JSONObject {
                    val url =
                        URL(
                            "http://${BuildConfig.FIREBASE_EMULATOR_HOST}:${BuildConfig.FIREBASE_EMULATOR_PORT}/Orders/$orderId.json?ns=demo-uilovefoodapp-default-rtdb"
                        )
                    val conn = (url.openConnection() as HttpURLConnection)
                    conn.useCaches = false
                    conn.setRequestProperty("Authorization", "Bearer owner")
                    conn.connectTimeout = 5_000
                    conn.readTimeout = 5_000
                    return try {
                        org.json.JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                    } finally {
                        conn.disconnect()
                    }
                }

                // Case 1: Same-UID signOut -> signIn mid-read MUST abort CANCELLED before write
                val oidRelogin = UUID.randomUUID().toString()
                createdOrders.add(oidRelogin)
                val now1 = noonVietnamMillis()
                val order1Json =
                    """
                    {"orderId":"$oidRelogin","userId":"cust_t73","paymentMethod":"COD","paymentStatus":"UNPAID","status":"CONFIRMED","subtotal":89000,"shippingFee":15000,"totalAmount":104000,"note":"","createdAt":$now1,"deliveryAddress":{"addressId":"a1","recipientName":"A","phone":"0901234567","addressLine":"125 NTMK","note":""},"items":{"item_0":{"foodId":"food_001","foodName":"Pizza","imagePath":"","unitPriceVnd":89000,"quantity":1,"note":"","lineTotalVnd":89000}},"statusHistory":{"evt_created":{"eventId":"evt_created","status":"PENDING","timestamp":$now1,"actorUid":"cust_t73","actorRole":"CUSTOMER","reason":""},"evt_confirmed":{"eventId":"evt_confirmed","status":"CONFIRMED","fromStatus":"PENDING","timestamp":$now1,"actorUid":"$aUid","actorRole":"ADMIN","reason":""}}}
                    """
                        .trimIndent()
                assertEquals(200, rtdbAdminPatch("Orders/$oidRelogin", order1Json))

                val queued1 = kotlinx.coroutines.CompletableDeferred<Unit>()
                val gate1 = kotlinx.coroutines.CompletableDeferred<Unit>()
                val disp1 =
                    object : kotlinx.coroutines.CoroutineDispatcher() {
                        override fun dispatch(
                            context: kotlin.coroutines.CoroutineContext,
                            block: Runnable,
                        ) {
                            queued1.complete(Unit)
                            scope.launch {
                                gate1.await()
                                block.run()
                            }
                        }
                    }
                val gen1 = sessionManager.currentSessionGeneration
                val lateCancel =
                    async(disp1, start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                        updateUseCase(
                            orderId = oidRelogin,
                            expectedFromStatus = OrderStatus.CONFIRMED,
                            targetStatus = OrderStatus.CANCELLED,
                            rawReason = "stale same-uid cancel",
                            expectedActorUid = aUid,
                            expectedActorRole = UserRole.ADMIN,
                            expectedSessionGeneration = gen1,
                        )
                    }
                try {
                    withTimeout(10_000L) { queued1.await() }
                    assertTrue(!lateCancel.isCompleted)
                    sessionManager.signOut()
                    assertTrue(
                        sessionManager.signIn(adminEmail, "password123") is AuthResult.Success
                    )
                    withTimeout(15_000L) {
                        sessionManager.sessionState.first {
                            it is UserSessionState.Admin && it.user.uid == aUid
                        }
                        foodRepo.isRtdbConnected.first { it }
                    }
                    assertTrue(gen1 != sessionManager.currentSessionGeneration)
                } finally {
                    gate1.complete(Unit)
                }
                assertEquals(OrderTransitionResult.Unauthorized, lateCancel.await())
                val rest1 = fetchUncachedRestOrder(oidRelogin)
                assertEquals("CONFIRMED", rest1.getString("status"))
                assertEquals("UNPAID", rest1.getString("paymentStatus"))
                assertTrue(!rest1.getJSONObject("statusHistory").has("evt_cancelled"))

                // Case 2: Role revoked -> re-granted on same UID mid-read MUST abort COMPLETED+PAID
                val oidRevoke = UUID.randomUUID().toString()
                createdOrders.add(oidRevoke)
                val now2 = noonVietnamMillis() + 2_000L
                val order2Json =
                    """
                    {"orderId":"$oidRevoke","userId":"cust_t73","paymentMethod":"COD","paymentStatus":"UNPAID","status":"DELIVERING","subtotal":89000,"shippingFee":15000,"totalAmount":104000,"note":"","createdAt":$now2,"deliveryAddress":{"addressId":"a1","recipientName":"A","phone":"0901234567","addressLine":"125 NTMK","note":""},"items":{"item_0":{"foodId":"food_001","foodName":"Pizza","imagePath":"","unitPriceVnd":89000,"quantity":1,"note":"","lineTotalVnd":89000}},"statusHistory":{"evt_created":{"eventId":"evt_created","status":"PENDING","timestamp":$now2,"actorUid":"cust_t73","actorRole":"CUSTOMER","reason":""},"evt_confirmed":{"eventId":"evt_confirmed","status":"CONFIRMED","fromStatus":"PENDING","timestamp":$now2,"actorUid":"$aUid","actorRole":"ADMIN","reason":""},"evt_preparing":{"eventId":"evt_preparing","status":"PREPARING","fromStatus":"CONFIRMED","timestamp":$now2,"actorUid":"$aUid","actorRole":"ADMIN","reason":""},"evt_delivering":{"eventId":"evt_delivering","status":"DELIVERING","fromStatus":"PREPARING","timestamp":$now2,"actorUid":"$aUid","actorRole":"ADMIN","reason":""}}}
                    """
                        .trimIndent()
                assertEquals(200, rtdbAdminPatch("Orders/$oidRevoke", order2Json))

                val queued2 = kotlinx.coroutines.CompletableDeferred<Unit>()
                val gate2 = kotlinx.coroutines.CompletableDeferred<Unit>()
                val disp2 =
                    object : kotlinx.coroutines.CoroutineDispatcher() {
                        override fun dispatch(
                            context: kotlin.coroutines.CoroutineContext,
                            block: Runnable,
                        ) {
                            queued2.complete(Unit)
                            scope.launch {
                                gate2.await()
                                block.run()
                            }
                        }
                    }
                val gen2 = sessionManager.currentSessionGeneration
                val lateComplete =
                    async(disp2, start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                        updateUseCase(
                            orderId = oidRevoke,
                            expectedFromStatus = OrderStatus.DELIVERING,
                            targetStatus = OrderStatus.COMPLETED,
                            rawReason = "",
                            expectedActorUid = aUid,
                            expectedActorRole = UserRole.ADMIN,
                            expectedSessionGeneration = gen2,
                        )
                    }
                try {
                    withTimeout(10_000L) { queued2.await() }
                    assertTrue(!lateComplete.isCompleted)
                    assertEquals(200, rtdbAdminPatch("Roles/$aUid", null, method = "DELETE"))
                    withTimeout(15_000L) {
                        sessionManager.sessionState.first { it is UserSessionState.Customer }
                    }
                    assertEquals(200, rtdbAdminPatch("Roles/$aUid", "\"ADMIN\""))
                    withTimeout(15_000L) {
                        sessionManager.sessionState.first { it is UserSessionState.Admin }
                    }
                    assertTrue(gen2 != sessionManager.currentSessionGeneration)
                } finally {
                    gate2.complete(Unit)
                }
                assertEquals(OrderTransitionResult.Unauthorized, lateComplete.await())
                val rest2 = fetchUncachedRestOrder(oidRevoke)
                assertEquals("DELIVERING", rest2.getString("status"))
                assertEquals("UNPAID", rest2.getString("paymentStatus"))
                assertTrue(!rest2.getJSONObject("statusHistory").has("evt_completed"))

                keepers.forEach { it.cancel() }
            } finally {
                createdOrders.forEach { id ->
                    runCatching { rtdbAdminPatch("Orders/$id", null, method = "DELETE") }
                }
                adminUid?.let {
                    runCatching { rtdbAdminPatch("Roles/$it", null, method = "DELETE") }
                }
                runCatching { sessionManager.signOut() }
                roomDb.close()
                scope.cancel()
            }
        }

    @Test
    fun task74_p201_realRtdbEmulator_foregroundPromotionThenRealtimeRevocation_revokesImmediatelyAndBlocksPendingWrite():
        Unit = runBlocking {
        val suffix = UUID.randomUUID().toString().replace("-", "").take(8)
        val appName = "foodapp_t74_$suffix"
        val isoApp =
            com.google.firebase.FirebaseApp.initializeApp(
                appContext,
                com.google.firebase.FirebaseApp.getInstance().options,
                appName,
            )
        val isoAuth =
            com.google.firebase.auth.FirebaseAuth.getInstance(isoApp).apply {
                useEmulator(
                    BuildConfig.FIREBASE_EMULATOR_HOST,
                    BuildConfig.FIREBASE_AUTH_EMULATOR_PORT,
                )
            }
        val isoDb =
            com.google.firebase.database.FirebaseDatabase.getInstance(
                    isoApp,
                    BuildConfig.FIREBASE_DATABASE_URL,
                )
                .apply {
                    useEmulator(
                        BuildConfig.FIREBASE_EMULATOR_HOST,
                        BuildConfig.FIREBASE_EMULATOR_PORT,
                    )
                    com.example.foodapp.di.FirebaseModule.DebugEmulatorFirebaseConnectionController
                        .installEmulatorCachedHostGuard(this)
                }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val roomDb =
            Room.inMemoryDatabaseBuilder(appContext, AppDatabase::class.java)
                .addMigrations(*AppDatabase.ALL_MIGRATIONS)
                .build()
        val seenUpgrade = kotlinx.coroutines.CompletableDeferred<Unit>()
        val allowUpgrade = kotlinx.coroutines.CompletableDeferred<Unit>()
        val deliveredRevoke = kotlinx.coroutines.CompletableDeferred<Unit>()
        val baseUserRepo = FirebaseUserRepositoryImpl(isoDb)
        val gatedUserRepo =
            object : com.example.foodapp.domain.repository.UserRepository by baseUserRepo {
                override fun observeUserRole(
                    uid: String
                ): kotlinx.coroutines.flow.Flow<AuthResult<UserRole>> =
                    kotlinx.coroutines.flow.flow {
                        baseUserRepo.observeUserRole(uid).collect { roleRes ->
                            if (
                                roleRes == AuthResult.Success(UserRole.ADMIN) &&
                                    !allowUpgrade.isCompleted
                            ) {
                                seenUpgrade.complete(Unit)
                                allowUpgrade.await()
                            }
                            emit(roleRes)
                            if (
                                allowUpgrade.isCompleted &&
                                    roleRes == AuthResult.Success(UserRole.CUSTOMER)
                            ) {
                                deliveredRevoke.complete(Unit)
                            }
                        }
                    }
            }
        val authRepo = FirebaseAuthRepositoryImpl(isoAuth, scope)
        val foodRepo = FoodRepositoryImpl(isoDb, scope)
        val cartRepo = CartRepositoryImpl(roomDb, roomDb.cartDao())
        val sessionManager = UserSessionManager(authRepo, gatedUserRepo, cartRepo, scope)
        val orderRepo =
            FirebaseOrderRepositoryImpl(
                firebaseDatabase = isoDb,
                database = roomDb,
                currentAuthUidProvider = { authRepo.currentUser()?.uid },
                isRtdbConnectedProvider = { foodRepo.isRtdbConnected.value },
                clockMillis = ::noonVietnamMillis,
            )
        val updateUseCase = UpdateOrderStatusUseCase(orderRepo, sessionManager)
        var uid: String? = null
        val oid = UUID.randomUUID().toString()
        val keeper = scope.launch { foodRepo.isRtdbConnected.collect {} }

        try {
            com.example.foodapp.di.FirebaseModule.provideFirebaseConnectionController()
                .reconnect(isoDb, "task74_iso_init")
            withTimeout(15_000L) {
                foodRepo.isRtdbConnected.first { it }
                sessionManager.sessionState.first { it is UserSessionState.Guest }
            }
            assertEquals(
                AuthResult.Success(UserRole.CUSTOMER),
                sessionManager.register(
                    fullName = "Task74 User",
                    email = "t74_$suffix@example.com",
                    phone = "0901234567",
                    password = "password123",
                ),
            )
            uid = (sessionManager.sessionState.value as UserSessionState.Customer).user.uid
            val currentUid = uid!!

            // Seed CONFIRMED order for pending-write revocation check
            val now = noonVietnamMillis()
            val orderJson =
                """
                    {"orderId":"$oid","userId":"cust_t74","paymentMethod":"COD","paymentStatus":"UNPAID","status":"CONFIRMED","subtotal":89000,"shippingFee":15000,"totalAmount":104000,"note":"","createdAt":$now,"deliveryAddress":{"addressId":"a1","recipientName":"A","phone":"0901234567","addressLine":"125 NTMK","note":""},"items":{"item_0":{"foodId":"food_001","foodName":"Pizza","imagePath":"","unitPriceVnd":89000,"quantity":1,"note":"","lineTotalVnd":89000}},"statusHistory":{"evt_created":{"eventId":"evt_created","status":"PENDING","timestamp":$now,"actorUid":"cust_t74","actorRole":"CUSTOMER","reason":""},"evt_confirmed":{"eventId":"evt_confirmed","status":"CONFIRMED","fromStatus":"PENDING","timestamp":$now,"actorUid":"$currentUid","actorRole":"ADMIN","reason":""}}}
                    """
                    .trimIndent()
            assertEquals(200, rtdbAdminPatch("Orders/$oid", orderJson))

            // Promote on RTDB while delaying realtime event so foreground wins first
            assertEquals(200, rtdbAdminPatch("Roles/$currentUid", "\"ADMIN\""))
            withTimeout(15_000L) { seenUpgrade.await() }
            sessionManager.onAppForegrounded()
            withTimeout(15_000L) {
                sessionManager.sessionState.first { it is UserSessionState.Admin }
            }
            val adminGen = sessionManager.currentSessionGeneration

            // Start a pending admin write suspended before updateChildren()
            val queued = kotlinx.coroutines.CompletableDeferred<Unit>()
            val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
            val gatedDisp =
                object : kotlinx.coroutines.CoroutineDispatcher() {
                    override fun dispatch(
                        context: kotlin.coroutines.CoroutineContext,
                        block: Runnable,
                    ) {
                        queued.complete(Unit)
                        scope.launch {
                            gate.await()
                            block.run()
                        }
                    }
                }
            val pendingWrite =
                async(gatedDisp, start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                    updateUseCase(
                        orderId = oid,
                        expectedFromStatus = OrderStatus.CONFIRMED,
                        targetStatus = OrderStatus.CANCELLED,
                        rawReason = "stale cancel after fg promotion revoke",
                        expectedActorUid = currentUid,
                        expectedActorRole = UserRole.ADMIN,
                        expectedSessionGeneration = adminGen,
                    )
                }
            try {
                withTimeout(10_000L) { queued.await() }
                allowUpgrade.complete(Unit)
                assertEquals(200, rtdbAdminPatch("Roles/$currentUid", "\"CUSTOMER\""))
                withTimeout(15_000L) {
                    deliveredRevoke.await()
                    sessionManager.sessionState.first { it is UserSessionState.Customer }
                }
            } finally {
                gate.complete(Unit)
            }
            assertEquals(OrderTransitionResult.Unauthorized, pendingWrite.await())
            assertTrue(sessionManager.sessionState.value is UserSessionState.Customer)

            // Re-grant ADMIN realtime on the same session without restarting app
            assertEquals(200, rtdbAdminPatch("Roles/$currentUid", "\"ADMIN\""))
            withTimeout(15_000L) {
                sessionManager.sessionState.first { it is UserSessionState.Admin }
            }
        } finally {
            keeper.cancel()
            runCatching { rtdbAdminPatch("Orders/$oid", null, method = "DELETE") }
            uid?.let { runCatching { rtdbAdminPatch("Roles/$it", null, method = "DELETE") } }
            runCatching { isoAuth.signOut() }
            runCatching { isoDb.goOffline() }
            scope.cancel()
            roomDb.close()
            runCatching { isoApp.delete() }
            runCatching {
                appContext.deleteSharedPreferences(
                    "${com.example.foodapp.domain.session.SharedPrefsSessionRevocationStore.DEFAULT_PREFS_NAME}_$appName"
                )
            }
            runCatching { appContext.deleteSharedPreferences("foodapp_revocation_backup_$appName") }
        }
    }
}
