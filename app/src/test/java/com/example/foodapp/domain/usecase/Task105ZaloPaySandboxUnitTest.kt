package com.example.foodapp.domain.usecase

import androidx.lifecycle.SavedStateHandle
import com.example.foodapp.core.navigation.Screen
import com.example.foodapp.data.repository.FirebaseOrderRepositoryImpl
import com.example.foodapp.domain.model.AdminAnalyticsEngine
import com.example.foodapp.domain.model.AnalyticsTimeRange
import com.example.foodapp.domain.model.CartOwner
import com.example.foodapp.domain.model.Category
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.DeliveryAddressSnapshot
import com.example.foodapp.domain.model.Food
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
import com.example.foodapp.domain.model.StoreSettings
import com.example.foodapp.domain.model.UserAddress
import com.example.foodapp.domain.model.UserRole
import com.example.foodapp.domain.session.UserSessionManager
import com.example.foodapp.feature.checkout.CheckoutViewModel
import com.example.foodapp.feature.order.OrderDetailUiState
import com.example.foodapp.feature.order.OrderDetailViewModel
import com.example.foodapp.testutil.FakeAuthRepository
import com.example.foodapp.testutil.FakeCartRepository
import com.example.foodapp.testutil.FakeFoodRepository
import com.example.foodapp.testutil.FakeOrderRepository
import com.example.foodapp.testutil.FakeUserRepository
import com.example.foodapp.testutil.MainDispatcherRule
import com.google.firebase.database.DatabaseError
import java.util.Calendar
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class Task105ZaloPaySandboxUnitTest {

    @get:Rule val mainDispatcherRule = MainDispatcherRule()

    private val category = Category(id = "cat_001", name = "Pizza", imagePath = "")
    private val food1 =
        Food(
            id = "food_001",
            categoryId = "cat_001",
            name = "Pizza Margherita",
            description = "Desc",
            priceVnd = 89_000L,
            imagePath = "file:///android_asset/food/margherita.jpg",
            rating = 4.5,
            preparationTimeMinutes = 15,
            calories = 550,
            isActive = true,
            isAvailable = true,
            isFeatured = true,
            createdAt = 1L,
            updatedAt = 1L,
        )
    private val food2 = food1.copy(id = "food_002", name = "Pizza Pepperoni", priceVnd = 95_000L)

    private val settings =
        StoreSettings(
            storeName = "Love Food",
            address = "125 NTMK",
            phone = "0901234567",
            isAcceptingOrders = true,
            openingTime = "08:00",
            closingTime = "22:00",
            timezone = "Asia/Ho_Chi_Minh",
            shippingFeeVnd = 15_000L,
            freeShippingThresholdVnd = 150_000L,
            minimumOrderVnd = 30_000L,
            estimatedPreparationMinutes = 20,
            updatedAt = 1L,
        )

    private val address =
        UserAddress(
            id = "addr_1",
            recipientName = "Nguyễn Văn A",
            phone = "0901234567",
            addressLine = "125 Nguyễn Thị Minh Khai, Quận 1",
            isDefault = true,
        )

    private fun noonVietnamMillis(): Long {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("Asia/Ho_Chi_Minh"))
        cal.set(2026, Calendar.DECEMBER, 30, 12, 0, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    private data class TestEnv(
        val authRepo: FakeAuthRepository,
        val userRepo: FakeUserRepository,
        val cartRepo: FakeCartRepository,
        val foodRepo: FakeFoodRepository,
        val orderRepo: FakeOrderRepository,
        val sessionManager: UserSessionManager,
        val coordinator: CheckoutCoordinator,
    )

    private fun createEnv(
        scope: kotlinx.coroutines.CoroutineScope,
        gateway: suspend (PendingCheckout, String) -> CheckoutSubmitOutcome.Online,
    ): TestEnv {
        val authRepo = FakeAuthRepository()
        val userRepo = FakeUserRepository()
        val cartRepo = FakeCartRepository()
        val foodRepo =
            FakeFoodRepository().apply {
                emitCategories(DataStreamState.Success(listOf(category)))
                emitFoods(DataStreamState.Success(listOf(food1, food2)))
                emitStoreSettings(DataStreamState.Success(settings))
                setRtdbConnected(true)
                setServerTimeOffsetMillis(0L)
            }
        val orderRepo =
            FakeOrderRepository(cartRepository = cartRepo, clockMillis = ::noonVietnamMillis)
        val sessionManager = UserSessionManager(authRepo, userRepo, cartRepo, scope)
        val idCounter = AtomicInteger(0)
        val uuids =
            listOf(
                "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaa1",
                "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbb2",
                "cccccccc-cccc-4ccc-8ccc-ccccccccccc3",
            )
        val coordinator =
            CheckoutCoordinator(
                orderRepository = orderRepo,
                cartRepository = cartRepo,
                foodRepository = foodRepo,
                userSessionManager = sessionManager,
                validateCheckoutUseCase = ValidateCheckoutUseCase(),
                orderIdGenerator = { uuids[idCounter.getAndIncrement()] },
                clockMillis = ::noonVietnamMillis,
                payOnline = gateway,
            )
        return TestEnv(
            authRepo,
            userRepo,
            cartRepo,
            foodRepo,
            orderRepo,
            sessionManager,
            coordinator,
        )
    }

    private suspend fun TestEnv.login(uid: String, email: String, role: UserRole) {
        userRepo.rolesByUid[uid] = role
        authRepo.seedAccount(email = email, password = "password123", uid = uid)
        sessionManager.signIn(email, "password123")
    }

    @Test
    fun verifyOnlinePendingStatusPollsCheckAndDeductsOnlyOrderedQuantityOnce() = runTest {
        val actions = mutableListOf<String>()
        var lastPending: PendingCheckout? = null
        var serverCommitted = false
        lateinit var env: TestEnv
        env =
            createEnv(backgroundScope) { pending, action ->
                actions.add(action)
                lastPending = pending
                if (serverCommitted) {
                    env.orderRepo.seedServerOrder(
                        env.orderRepo
                            .createOrderFromPending(pending)
                            .copy(
                                paymentMethod = PaymentMethod.ZALOPAY,
                                paymentStatus = PaymentStatus.PAID,
                                paidAt = noonVietnamMillis(),
                            )
                    )
                    CheckoutSubmitOutcome.Online(state = "PAID")
                } else {
                    CheckoutSubmitOutcome.Online(
                        state = "WAITING",
                        url = "https://sbgateway.zalopay.vn/openinapp?order=tok",
                        zpTransToken = "AC_TOKEN_105",
                        expiresAtMillis = noonVietnamMillis() + 900_000L,
                    )
                }
            }

        env.login("uid-a", "a@example.com", UserRole.CUSTOMER)
        advanceUntilIdle()
        val owner = CartOwner.Account("uid-a")
        env.cartRepo.addItem(owner, food1, 2, "Không hành")

        val submitOutcome =
            env.coordinator.placeOrder(
                CheckoutSubmitRequest(
                    session =
                        CheckoutSessionContext(
                            "uid-a",
                            env.sessionManager.currentSessionGeneration,
                        ),
                    requestId = "zlp-req-1",
                    selectedAddress = address,
                    orderNote = "Giao nhanh",
                    acknowledgedQuote = null,
                    paymentMethod = PaymentMethod.ZALOPAY,
                )
            )
        assertTrue(submitOutcome is CheckoutSubmitOutcome.Online)
        val waiting = submitOutcome as CheckoutSubmitOutcome.Online
        assertEquals("WAITING", waiting.state)
        assertEquals("AC_TOKEN_105", waiting.zpTransToken)
        assertNotNull(waiting.expiresAtMillis)
        assertEquals(listOf("pay"), actions)
        assertEquals(1, env.cartRepo.getCartSnapshot(owner).size)

        // User adds 1 more of food1 and 1 of food2 while payment is pending
        env.cartRepo.addItem(owner, food1, 1, "Không hành")
        env.cartRepo.addItem(owner, food2, 1, "")

        val checkWaiting =
            env.coordinator.verifyOnlinePendingStatus(
                CheckoutRecoveryRequest(
                    session =
                        CheckoutSessionContext(
                            "uid-a",
                            env.sessionManager.currentSessionGeneration,
                        ),
                    expectedOrderId = lastPending!!.orderId,
                )
            )
        assertTrue(checkWaiting is CheckoutSubmitOutcome.Online)
        assertEquals("WAITING", (checkWaiting as CheckoutSubmitOutcome.Online).state)
        assertEquals(listOf("pay", "check"), actions)
        assertEquals(
            3,
            env.cartRepo.getCartSnapshot(owner).first { it.foodId == food1.id }.quantity,
        )

        // Server verifies ZaloPay PAID and commits Order
        serverCommitted = true
        val verifiedPaid =
            env.coordinator.verifyOnlinePendingStatus(
                CheckoutRecoveryRequest(
                    session =
                        CheckoutSessionContext(
                            "uid-a",
                            env.sessionManager.currentSessionGeneration,
                        ),
                    expectedOrderId = lastPending!!.orderId,
                )
            )
        assertEquals(CheckoutSubmitOutcome.Success(lastPending!!.orderId), verifiedPaid)
        assertEquals(listOf("pay", "check", "check"), actions)

        // Cart deducted EXACTLY the 2 ordered items; 1 extra food1 and 1 food2 preserved
        val remaining = env.cartRepo.getCartSnapshot(owner)
        assertEquals(2, remaining.size)
        assertEquals(1, remaining.first { it.foodId == food1.id }.quantity)
        assertEquals(1, remaining.first { it.foodId == food2.id }.quantity)

        // Second verify is idempotent and never double-deducts
        val repeatCheck =
            env.coordinator.verifyOnlinePendingStatus(
                CheckoutRecoveryRequest(
                    session =
                        CheckoutSessionContext(
                            "uid-a",
                            env.sessionManager.currentSessionGeneration,
                        ),
                    expectedOrderId = lastPending!!.orderId,
                )
            )
        assertEquals(CheckoutSubmitOutcome.NoActivePendingCheckout, repeatCheck)
        assertEquals(
            1,
            env.cartRepo.getCartSnapshot(owner).first { it.foodId == food1.id }.quantity,
        )
    }

    @Test
    fun expiredZaloPayTransactionAllowsCleanCancelAndRetryWithNewOrderId() = runTest {
        val actions = mutableListOf<Pair<String, String>>()
        val env =
            createEnv(backgroundScope) { pending, action ->
                actions.add(pending.orderId to action)
                when (action) {
                    "pay" ->
                        if (pending.orderId.endsWith("1")) {
                            CheckoutSubmitOutcome.Online(state = "EXPIRED")
                        } else {
                            CheckoutSubmitOutcome.Online(
                                state = "WAITING",
                                url = "https://sbgateway.zalopay.vn/openinapp?order=retry",
                                zpTransToken = "AC_RETRY_2",
                            )
                        }
                    "cancel" -> CheckoutSubmitOutcome.Online(state = "CANCELLED")
                    else -> CheckoutSubmitOutcome.Online(state = "EXPIRED")
                }
            }

        env.login("uid-a", "a@example.com", UserRole.CUSTOMER)
        advanceUntilIdle()
        val owner = CartOwner.Account("uid-a")
        env.cartRepo.addItem(owner, food1, 1, "")

        val first =
            env.coordinator.placeOrder(
                CheckoutSubmitRequest(
                    session =
                        CheckoutSessionContext(
                            "uid-a",
                            env.sessionManager.currentSessionGeneration,
                        ),
                    requestId = "zlp-exp-1",
                    selectedAddress = address,
                    orderNote = "",
                    acknowledgedQuote = null,
                    paymentMethod = PaymentMethod.ZALOPAY,
                )
            )
        assertEquals("EXPIRED", (first as CheckoutSubmitOutcome.Online).state)

        val cancelled = env.coordinator.cancelUncreatedPendingCheckout()
        assertTrue(cancelled is CheckoutCancelOutcome.Cancelled)
        assertEquals(1, env.cartRepo.getCartSnapshot(owner).size)

        val second =
            env.coordinator.placeOrder(
                CheckoutSubmitRequest(
                    session =
                        CheckoutSessionContext(
                            "uid-a",
                            env.sessionManager.currentSessionGeneration,
                        ),
                    requestId = "zlp-exp-2",
                    selectedAddress = address,
                    orderNote = "",
                    acknowledgedQuote = null,
                    paymentMethod = PaymentMethod.ZALOPAY,
                )
            )
        assertTrue(second is CheckoutSubmitOutcome.Online)
        assertEquals("WAITING", (second as CheckoutSubmitOutcome.Online).state)
        assertEquals("AC_RETRY_2", second.zpTransToken)
        assertTrue(actions.any { it.first.endsWith("1") && it.second == "cancel" })
        assertTrue(actions.any { it.first.endsWith("2") && it.second == "pay" })
    }

    @Test
    fun accountSwitchDuringInFlightZaloPayRequestIsolatesSessionsCompletely() = runTest {
        val gate = CompletableDeferred<Unit>()
        val env =
            createEnv(backgroundScope) { pending, _ ->
                if (pending.uid == "uid-a") {
                    gate.await()
                }
                CheckoutSubmitOutcome.Online(
                    state = "WAITING",
                    url = "https://sbgateway.zalopay.vn/openinapp?order=${pending.uid}",
                )
            }

        env.login("uid-a", "a@example.com", UserRole.CUSTOMER)
        advanceUntilIdle()
        env.cartRepo.addItem(CartOwner.Account("uid-a"), food1, 1, "")
        val genA = env.sessionManager.currentSessionGeneration

        val deferredA = async {
            env.coordinator.placeOrder(
                CheckoutSubmitRequest(
                    session = CheckoutSessionContext("uid-a", genA),
                    requestId = "zlp-switch-a",
                    selectedAddress = address,
                    orderNote = "Của A",
                    acknowledgedQuote = null,
                    paymentMethod = PaymentMethod.ZALOPAY,
                )
            )
        }
        advanceUntilIdle()

        env.sessionManager.signOut()
        advanceUntilIdle()
        env.login("uid-b", "b@example.com", UserRole.CUSTOMER)
        advanceUntilIdle()

        gate.complete(Unit)
        assertEquals(CheckoutSubmitOutcome.SessionChanged, deferredA.await())

        // B sees zero pending checkout from A and can place COD cleanly
        assertNull(env.orderRepo.observeActivePendingCheckout("uid-b").first())
        env.cartRepo.addItem(CartOwner.Account("uid-b"), food2, 1, "Của B")
        val outcomeB = env.coordinator.placeOrder(address, "Của B", null)
        assertTrue(outcomeB is CheckoutSubmitOutcome.Success)
        assertEquals(1, env.cartRepo.getCartSnapshot(CartOwner.Account("uid-a")).size)
    }

    @Test
    fun orderDetailViewModelObservesOrderRefundTransitionsAndResetsAcrossSessions() = runTest {
        val authRepo = FakeAuthRepository()
        val userRepo = FakeUserRepository()
        val cartRepo = FakeCartRepository()
        val orderRepo =
            FakeOrderRepository(cartRepository = cartRepo, clockMillis = ::noonVietnamMillis)
        val sessionManager = UserSessionManager(authRepo, userRepo, cartRepo, backgroundScope)

        val orderId = "dddddddd-dddd-4ddd-8ddd-ddddddddddd4"
        val now = noonVietnamMillis()
        val paidCancelledOrder =
            Order(
                orderId = orderId,
                userId = "uid-customer",
                items =
                    listOf(
                        OrderItem(
                            lineKey = "item_0",
                            foodId = "food_001",
                            foodName = "Pizza Margherita",
                            imagePath = "",
                            unitPriceVnd = 89_000L,
                            quantity = 2,
                            note = "",
                            lineTotalVnd = 178_000L,
                        )
                    ),
                deliveryAddress =
                    DeliveryAddressSnapshot(
                        addressId = "addr_1",
                        recipientName = "Khách A",
                        phone = "0901234567",
                        addressLine = "125 NTMK",
                    ),
                note = "",
                paymentMethod = PaymentMethod.ZALOPAY,
                subtotalVnd = 178_000L,
                shippingFeeVnd = 0L,
                totalAmountVnd = 178_000L,
                status = OrderStatus.CANCELLED,
                paymentStatus = PaymentStatus.PAID,
                createdAt = now - 60_000L,
                paidAt = now - 30_000L,
                completedAt = null,
                statusHistory =
                    listOf(
                        OrderStatusEvent(
                            eventId = "evt_created",
                            status = OrderStatus.PENDING,
                            timestamp = now - 60_000L,
                            actorUid = "uid-customer",
                            actorRole = UserRole.CUSTOMER,
                        ),
                        OrderStatusEvent(
                            eventId = "evt_cancelled",
                            status = OrderStatus.CANCELLED,
                            timestamp = now,
                            actorUid = "uid-admin",
                            actorRole = UserRole.ADMIN,
                            reason = "Hết nguyên liệu",
                        ),
                    ),
            )
        orderRepo.seedServerOrder(paidCancelledOrder)

        userRepo.rolesByUid["uid-admin"] = UserRole.ADMIN
        authRepo.seedAccount(
            email = "admin@example.com",
            password = "password123",
            uid = "uid-admin",
        )
        sessionManager.signIn("admin@example.com", "password123")
        advanceUntilIdle()

        val vm =
            OrderDetailViewModel(
                savedStateHandle =
                    SavedStateHandle(mapOf(Screen.OrderDetail.ARG_ORDER_ID to orderId)),
                userSessionManager = sessionManager,
                orderRepository = orderRepo,
            )
        val collectJob = launch { vm.uiState.collect {} }
        advanceUntilIdle()

        val initial = vm.uiState.value as OrderDetailUiState.Content
        assertEquals(UserRole.ADMIN, initial.viewerRole)
        assertNull(initial.refundInfo)

        val processing =
            OrderRefundInfo(
                orderId = orderId,
                status = OrderRefundStatus.PROCESSING,
                amountVnd = 178_000L,
                mRefundId = "261230_2554_abc123",
                refundId = "9900112233",
                returnCode = 3,
                message = "Đang xử lý",
                requestedAt = now,
                updatedAt = now,
            )
        orderRepo.seedOrderRefund(orderId, processing)
        advanceUntilIdle()
        assertEquals(
            OrderRefundStatus.PROCESSING,
            (vm.uiState.value as OrderDetailUiState.Content).refundInfo?.status,
        )

        val refunded = processing.copy(status = OrderRefundStatus.REFUNDED, returnCode = 1)
        orderRepo.seedOrderRefund(orderId, refunded)
        advanceUntilIdle()
        assertEquals(
            OrderRefundStatus.REFUNDED,
            (vm.uiState.value as OrderDetailUiState.Content).refundInfo?.status,
        )

        // Switching to another unrelated customer blocks access cleanly
        sessionManager.signOut()
        advanceUntilIdle()
        userRepo.rolesByUid["uid-other"] = UserRole.CUSTOMER
        authRepo.seedAccount(
            email = "other@example.com",
            password = "password123",
            uid = "uid-other",
        )
        sessionManager.signIn("other@example.com", "password123")
        advanceUntilIdle()
        assertTrue(vm.uiState.value is OrderDetailUiState.Error)

        collectJob.cancel()
    }

    @Test
    fun analyticsIncludesCompletedPaidZaloPayAndExcludesCancelledPaidZaloPayOrders() {
        val now = noonVietnamMillis()
        val addr =
            DeliveryAddressSnapshot(
                addressId = "addr_1",
                recipientName = "Khách A",
                phone = "0901234567",
                addressLine = "125 NTMK",
            )
        val completedZlp =
            Order(
                orderId = "11111111-1111-4111-8111-111111111111",
                userId = "uid-a",
                items =
                    listOf(
                        OrderItem(
                            lineKey = "item_0",
                            foodId = "food_001",
                            foodName = "Pizza Margherita",
                            imagePath = "",
                            unitPriceVnd = 89_000L,
                            quantity = 2,
                            note = "",
                            lineTotalVnd = 178_000L,
                        )
                    ),
                deliveryAddress = addr,
                note = "",
                paymentMethod = PaymentMethod.ZALOPAY,
                subtotalVnd = 178_000L,
                shippingFeeVnd = 0L,
                totalAmountVnd = 178_000L,
                status = OrderStatus.COMPLETED,
                paymentStatus = PaymentStatus.PAID,
                createdAt = now - 300_000L,
                paidAt = now - 250_000L,
                completedAt = now - 10_000L,
                statusHistory =
                    listOf(
                        OrderStatusEvent(
                            "evt_created",
                            OrderStatus.PENDING,
                            now - 300_000L,
                            "uid-a",
                            UserRole.CUSTOMER,
                        ),
                        OrderStatusEvent(
                            "evt_completed",
                            OrderStatus.COMPLETED,
                            now - 10_000L,
                            "uid-admin",
                            UserRole.ADMIN,
                        ),
                    ),
            )
        val cancelledPaidZlp =
            completedZlp.copy(
                orderId = "22222222-2222-4222-8222-222222222222",
                items =
                    listOf(
                        OrderItem(
                            lineKey = "item_0",
                            foodId = "food_002",
                            foodName = "Pizza Pepperoni",
                            imagePath = "",
                            unitPriceVnd = 95_000L,
                            quantity = 3,
                            note = "",
                            lineTotalVnd = 285_000L,
                        )
                    ),
                subtotalVnd = 285_000L,
                totalAmountVnd = 285_000L,
                status = OrderStatus.CANCELLED,
                paymentStatus = PaymentStatus.PAID,
                completedAt = null,
                statusHistory =
                    listOf(
                        OrderStatusEvent(
                            "evt_created",
                            OrderStatus.PENDING,
                            now - 200_000L,
                            "uid-a",
                            UserRole.CUSTOMER,
                        ),
                        OrderStatusEvent(
                            "evt_cancelled",
                            OrderStatus.CANCELLED,
                            now - 50_000L,
                            "uid-admin",
                            UserRole.ADMIN,
                            reason = "Quán hết món",
                        ),
                    ),
            )

        val dashboard =
            AdminAnalyticsEngine.computeDashboard(
                orders = listOf(completedZlp, cancelledPaidZlp),
                foods = listOf(food1, food2),
                categories = listOf(category),
                nowMillis = now,
            )
        val analytics =
            AdminAnalyticsEngine.computeAnalytics(
                orders = listOf(completedZlp, cancelledPaidZlp),
                foods = listOf(food1, food2),
                selectedRange = AnalyticsTimeRange.TODAY,
                nowMillis = now,
            )

        assertEquals(178_000L, dashboard.todayRevenueVnd)
        assertEquals(1, dashboard.todayCompletedPaidOrders)
        assertEquals(2, dashboard.todayTotalOrders)
        assertEquals(178_000L, analytics.rangeRevenueVnd)
        assertEquals(1, analytics.rangeCompletedPaidOrders)
        assertEquals(1, analytics.rangeCancelledOrders)
        assertEquals(1, analytics.rangeBestSellingFoods.size)
        assertEquals("food_001", analytics.rangeBestSellingFoods.single().foodId)
        assertEquals(2L, analytics.rangeBestSellingFoods.single().soldCount)
    }

    @Test
    fun parseOrderRefundSnapshotDistinguishesMissingValidAndMalformedSchemas() {
        val orderId = "dddddddd-dddd-4ddd-8ddd-ddddddddddd4"

        // Missing or null snapshot -> NotRequested
        assertEquals(
            OrderRefundState.NotRequested,
            FirebaseOrderRepositoryImpl.parseOrderRefundSnapshot(orderId, false, null),
        )
        assertEquals(
            OrderRefundState.NotRequested,
            FirebaseOrderRepositoryImpl.parseOrderRefundSnapshot(orderId, true, null),
        )

        // Valid snapshot for all 5 statuses -> Loaded
        for (status in OrderRefundStatus.entries) {
            val parsed =
                FirebaseOrderRepositoryImpl.parseOrderRefundSnapshot(
                    expectedOrderId = orderId,
                    snapshotExists = true,
                    rawValue =
                        mapOf(
                            "orderId" to orderId,
                            "status" to status.name,
                            "amountVnd" to 178_000L,
                            "mRefundId" to "261230_2554_abcdef123456",
                            "refundId" to "9900112233",
                            "returnCode" to 3,
                            "subReturnCode" to 0,
                            "message" to "OK",
                            "requestedAt" to 1_797_210_000_000L,
                            "updatedAt" to 1_797_210_010_000L,
                            "attempt" to 2,
                            "version" to 4,
                        ),
                )
            assertTrue(parsed is OrderRefundState.Loaded)
            val info = (parsed as OrderRefundState.Loaded).info
            assertEquals(status, info.status)
            assertEquals(178_000L, info.amountVnd)
            assertEquals(2, info.attempt)
            assertEquals(4, info.version)
        }

        // Malformed snapshots NEVER fall back to NotRequested
        val malformedPayloads: List<Any> =
            listOf(
                "scalar_string",
                mapOf("orderId" to orderId, "status" to "INVALID_STATUS", "amountVnd" to 100_000L),
                mapOf(
                    "orderId" to "other-order",
                    "status" to "PROCESSING",
                    "amountVnd" to 100_000L,
                ),
                mapOf("orderId" to orderId, "status" to "PROCESSING", "amountVnd" to 0L),
                mapOf("orderId" to orderId, "status" to "PROCESSING", "amountVnd" to 12.5),
                mapOf(
                    "orderId" to orderId,
                    "status" to "PROCESSING",
                    "amountVnd" to 100_000L,
                    "mRefundId" to 12345,
                ),
                mapOf(
                    "orderId" to orderId,
                    "status" to "PROCESSING",
                    "amountVnd" to 100_000L,
                    "requestedAt" to -1L,
                ),
            )
        for (payload in malformedPayloads) {
            val state = FirebaseOrderRepositoryImpl.parseOrderRefundSnapshot(orderId, true, payload)
            assertTrue("Expected Error for $payload, got $state", state is OrderRefundState.Error)
            assertEquals(
                OrderRefundErrorKind.MALFORMED_DATA,
                (state as OrderRefundState.Error).kind,
            )
        }

        // DatabaseError codes map cleanly
        assertEquals(
            OrderRefundErrorKind.PERMISSION_DENIED,
            FirebaseOrderRepositoryImpl.mapRefundErrorKind(DatabaseError.PERMISSION_DENIED),
        )
        assertEquals(
            OrderRefundErrorKind.NETWORK_OR_OFFLINE,
            FirebaseOrderRepositoryImpl.mapRefundErrorKind(DatabaseError.DISCONNECTED),
        )
        assertEquals(
            OrderRefundErrorKind.NETWORK_OR_OFFLINE,
            FirebaseOrderRepositoryImpl.mapRefundErrorKind(DatabaseError.NETWORK_ERROR),
        )
        assertEquals(
            OrderRefundErrorKind.UNKNOWN,
            FirebaseOrderRepositoryImpl.mapRefundErrorKind(DatabaseError.OPERATION_FAILED),
        )
    }

    @Test
    fun orderDetailViewModelFailsClosedOnRefundErrorLoadingAndRecoversViaIndependentRetry() =
        runTest {
            val authRepo = FakeAuthRepository()
            val userRepo = FakeUserRepository()
            val cartRepo = FakeCartRepository()
            val orderRepo =
                FakeOrderRepository(cartRepository = cartRepo, clockMillis = ::noonVietnamMillis)
            val sessionManager = UserSessionManager(authRepo, userRepo, cartRepo, backgroundScope)

            val orderId = "eeeeeeee-eeee-4eee-8eee-eeeeeeeeeee9"
            val now = noonVietnamMillis()
            val paidCancelledOrder =
                Order(
                    orderId = orderId,
                    userId = "uid-customer",
                    items =
                        listOf(
                            OrderItem(
                                lineKey = "item_0",
                                foodId = "food_001",
                                foodName = "Pizza Margherita",
                                imagePath = "",
                                unitPriceVnd = 89_000L,
                                quantity = 2,
                                note = "",
                                lineTotalVnd = 178_000L,
                            )
                        ),
                    deliveryAddress =
                        DeliveryAddressSnapshot(
                            addressId = "addr_1",
                            recipientName = "Khách A",
                            phone = "0901234567",
                            addressLine = "125 NTMK",
                        ),
                    note = "",
                    paymentMethod = PaymentMethod.ZALOPAY,
                    subtotalVnd = 178_000L,
                    shippingFeeVnd = 0L,
                    totalAmountVnd = 178_000L,
                    status = OrderStatus.CANCELLED,
                    paymentStatus = PaymentStatus.PAID,
                    createdAt = now - 60_000L,
                    paidAt = now - 30_000L,
                    completedAt = null,
                    statusHistory =
                        listOf(
                            OrderStatusEvent(
                                "evt_created",
                                OrderStatus.PENDING,
                                now - 60_000L,
                                "uid-customer",
                                UserRole.CUSTOMER,
                            ),
                            OrderStatusEvent(
                                "evt_cancelled",
                                OrderStatus.CANCELLED,
                                now,
                                "uid-admin",
                                UserRole.ADMIN,
                                reason = "Hết món",
                            ),
                        ),
                )
            orderRepo.seedServerOrder(paidCancelledOrder)
            orderRepo.seedOrderRefundState(orderId, OrderRefundState.Loading)

            userRepo.rolesByUid["uid-admin"] = UserRole.ADMIN
            authRepo.seedAccount(
                email = "admin@example.com",
                password = "password123",
                uid = "uid-admin",
            )
            sessionManager.signIn("admin@example.com", "password123")
            advanceUntilIdle()

            val gatewayActions = mutableListOf<String>()
            val vm =
                OrderDetailViewModel(
                    savedStateHandle =
                        SavedStateHandle(mapOf(Screen.OrderDetail.ARG_ORDER_ID to orderId)),
                    userSessionManager = sessionManager,
                    orderRepository = orderRepo,
                    isSandboxGatewayEnabled = true,
                    sandboxRefundExecutor = { _, action, _, _ ->
                        gatewayActions.add(action)
                        SandboxRefundOutcome(status = OrderRefundStatus.PROCESSING)
                    },
                )
            val collectJob = launch { vm.uiState.collect {} }
            advanceUntilIdle()

            // Loading: Order detail remains visible, refund calls are strictly blocked
            val loadingContent = vm.uiState.value as OrderDetailUiState.Content
            assertEquals(orderId, loadingContent.order.orderId)
            assertEquals(OrderRefundState.Loading, loadingContent.refundState)
            vm.requestSandboxRefund(queryOnly = false)
            vm.requestSandboxRefund(queryOnly = true)
            advanceUntilIdle()
            assertTrue(gatewayActions.isEmpty())

            // Error (PERMISSION_DENIED / NETWORK / MALFORMED): Order detail stays intact, actions
            // fail-closed
            for (kind in OrderRefundErrorKind.entries) {
                orderRepo.seedOrderRefundState(orderId, OrderRefundState.Error(kind))
                advanceUntilIdle()
                val errContent = vm.uiState.value as OrderDetailUiState.Content
                assertEquals(orderId, errContent.order.orderId)
                assertTrue(errContent.refundState is OrderRefundState.Error)
                vm.requestSandboxRefund(queryOnly = false)
                vm.requestSandboxRefund(queryOnly = true)
                advanceUntilIdle()
                assertTrue("Action must fail closed for $kind", gatewayActions.isEmpty())
            }

            // Independent retry re-subscribes ONLY refund stream and recovers cleanly
            val observeBeforeRetry = orderRepo.orderRefundObserveCount.get()
            val verificationRequired =
                OrderRefundInfo(
                    orderId = orderId,
                    status = OrderRefundStatus.VERIFICATION_REQUIRED,
                    amountVnd = 178_000L,
                    mRefundId = "261230_2554_aabbccddeeff",
                    message = "Cần đối soát",
                )
            orderRepo.onObserveOrderRefund = { _, _ ->
                OrderRefundState.Loaded(verificationRequired)
            }
            vm.retryOrderRefund()
            advanceUntilIdle()
            assertEquals(observeBeforeRetry + 1, orderRepo.orderRefundObserveCount.get())
            val recoveredContent = vm.uiState.value as OrderDetailUiState.Content
            assertEquals(
                OrderRefundState.Loaded(verificationRequired),
                recoveredContent.refundState,
            )

            // During VERIFICATION_REQUIRED: duplicate /refund is blocked, /query-refund is allowed
            vm.requestSandboxRefund(queryOnly = false)
            advanceUntilIdle()
            assertTrue(gatewayActions.isEmpty())
            vm.requestSandboxRefund(queryOnly = true)
            advanceUntilIdle()
            assertEquals(listOf("query-refund"), gatewayActions)

            // During REQUESTING: BOTH duplicate /refund AND /query-refund are blocked so an
            // in-flight claim cannot be disrupted by a premature -101 response.
            orderRepo.seedOrderRefund(
                orderId,
                verificationRequired.copy(status = OrderRefundStatus.REQUESTING),
            )
            advanceUntilIdle()
            vm.requestSandboxRefund(queryOnly = false)
            vm.requestSandboxRefund(queryOnly = true)
            advanceUntilIdle()
            assertEquals(listOf("query-refund"), gatewayActions)

            orderRepo.seedOrderRefund(
                orderId,
                verificationRequired.copy(status = OrderRefundStatus.REFUNDED),
            )
            advanceUntilIdle()
            vm.requestSandboxRefund(queryOnly = false)
            vm.requestSandboxRefund(queryOnly = true)
            advanceUntilIdle()
            assertEquals(listOf("query-refund"), gatewayActions)

            // Revoking Admin role to Customer blocks refund execution immediately
            orderRepo.seedOrderRefundState(orderId, OrderRefundState.NotRequested)
            userRepo.rolesByUid["uid-admin"] = UserRole.CUSTOMER
            sessionManager.onAppForegrounded()
            advanceUntilIdle()
            vm.requestSandboxRefund(queryOnly = false)
            advanceUntilIdle()
            assertEquals(listOf("query-refund"), gatewayActions)

            collectJob.cancel()
        }

    @Test
    fun checkoutViewModelClearsExpiredLinksAndStopsResumeAutoPolling() = runTest {
        var checkCalls = 0
        var expired = false
        val env =
            createEnv(backgroundScope) { _, action ->
                when (action) {
                    "pay" ->
                        CheckoutSubmitOutcome.Online(
                            state = "WAITING",
                            url = "https://sbgateway.zalopay.vn/openinapp?order=exp_1",
                            zpTransToken = "TOK_EXP_1",
                            expiresAtMillis = noonVietnamMillis() + 900_000L,
                        )
                    "check" -> {
                        checkCalls++
                        if (expired) {
                            CheckoutSubmitOutcome.Online(state = "EXPIRED")
                        } else {
                            CheckoutSubmitOutcome.Online(
                                state = "WAITING",
                                url = "https://sbgateway.zalopay.vn/openinapp?order=exp_1",
                                zpTransToken = "TOK_EXP_1",
                            )
                        }
                    }
                    "cancel" -> CheckoutSubmitOutcome.Online(state = "CANCELLED")
                    else -> CheckoutSubmitOutcome.Online(state = "UNKNOWN")
                }
            }
        env.login("uid-a", "a@example.com", UserRole.CUSTOMER)
        env.userRepo.saveAddress("uid-a", address)
        env.cartRepo.addItem(CartOwner.Account("uid-a"), food1, 1, "")
        advanceUntilIdle()

        val vm =
            CheckoutViewModel(
                savedStateHandle = SavedStateHandle(),
                userSessionManager = env.sessionManager,
                cartRepository = env.cartRepo,
                userRepository = env.userRepo,
                foodRepository = env.foodRepo,
                orderRepository = env.orderRepo,
                validateCheckoutUseCase = ValidateCheckoutUseCase(),
                checkoutCoordinator = env.coordinator,
                clockMillis = ::noonVietnamMillis,
            )
        val emittedLinks = mutableListOf<CheckoutViewModel.PaymentLinkLaunch>()
        val collectUi = launch { vm.uiState.collect {} }
        val collectLinks = launch { vm.collectPaymentLinks { emittedLinks.add(it) } }
        advanceUntilIdle()

        vm.selectOnline(true)
        advanceUntilIdle()
        vm.placeOrder()
        advanceUntilIdle()

        assertEquals("WAITING", vm.uiState.value.onlinePaymentState)
        assertNotNull(vm.uiState.value.onlinePaymentUrl)
        assertNotNull(vm.uiState.value.onlinePaymentToken)
        assertEquals(1, emittedLinks.size)

        // Transition to EXPIRED clears URL/token/expiry and blocks web fallback & resume auto-poll
        expired = true
        vm.verifyOnlinePaymentOnResume()
        advanceUntilIdle()
        assertEquals(1, checkCalls)
        assertEquals("EXPIRED", vm.uiState.value.onlinePaymentState)
        assertNull(vm.uiState.value.onlinePaymentUrl)
        assertNull(vm.uiState.value.onlinePaymentToken)
        assertNull(vm.uiState.value.onlinePaymentExpiresAtMillis)

        // Subsequent resume does NOT keep polling EXPIRED attempt, and web fallback emits nothing
        vm.verifyOnlinePaymentOnResume()
        vm.openZaloPayWebFallback()
        advanceUntilIdle()
        assertEquals(1, checkCalls)
        assertEquals(1, emittedLinks.size)

        // Cancelling expired pending succeeds cleanly
        vm.cancelUncreatedPendingCheckout()
        advanceUntilIdle()
        assertNull(vm.uiState.value.activePendingCheckout)
        assertNull(vm.uiState.value.onlinePaymentState)

        collectUi.cancel()
        collectLinks.cancel()
    }
}
