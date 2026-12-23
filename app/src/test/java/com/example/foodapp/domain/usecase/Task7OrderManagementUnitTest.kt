package com.example.foodapp.domain.usecase

import androidx.lifecycle.SavedStateHandle
import com.example.foodapp.R
import com.example.foodapp.core.navigation.Screen
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.DeliveryAddressSnapshot
import com.example.foodapp.domain.model.Order
import com.example.foodapp.domain.model.OrderItem
import com.example.foodapp.domain.model.OrderStatus
import com.example.foodapp.domain.model.OrderStatusEvent
import com.example.foodapp.domain.model.OrderTransitionResult
import com.example.foodapp.domain.model.OrderTransitionRules
import com.example.foodapp.domain.model.PaymentMethod
import com.example.foodapp.domain.model.PaymentStatus
import com.example.foodapp.domain.model.StoreSettings
import com.example.foodapp.domain.model.UserRole
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.session.UserSessionManager
import com.example.foodapp.feature.admin.AdminOrderFilter
import com.example.foodapp.feature.admin.AdminOrdersUiState
import com.example.foodapp.feature.admin.AdminOrdersViewModel
import com.example.foodapp.feature.notification.NotificationsUiState
import com.example.foodapp.feature.notification.NotificationsViewModel
import com.example.foodapp.feature.order.CustomerOrderFilter
import com.example.foodapp.feature.order.CustomerOrdersUiState
import com.example.foodapp.feature.order.CustomerOrdersViewModel
import com.example.foodapp.feature.order.OrderDetailUiState
import com.example.foodapp.feature.order.OrderDetailViewModel
import com.example.foodapp.testutil.FakeAuthRepository
import com.example.foodapp.testutil.FakeCartRepository
import com.example.foodapp.testutil.FakeFoodRepository
import com.example.foodapp.testutil.FakeOrderRepository
import com.example.foodapp.testutil.FakeUserRepository
import com.example.foodapp.testutil.MainDispatcherRule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class Task7OrderManagementUnitTest {

    @get:Rule val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())
    private val testDispatcher
        get() = mainDispatcherRule.testDispatcher

    private fun sampleOrder(
        orderId: String = "11111111-1111-4111-8111-111111111111",
        uid: String = "cust-a",
        status: OrderStatus = OrderStatus.PENDING,
        paymentStatus: PaymentStatus = PaymentStatus.UNPAID,
        createdAt: Long = 1_797_900_000_000L,
        phone: String = "0901234567",
        history: List<OrderStatusEvent> =
            listOf(
                OrderStatusEvent(
                    eventId = "evt_created",
                    status = OrderStatus.PENDING,
                    timestamp = createdAt,
                    actorUid = uid,
                    actorRole = UserRole.CUSTOMER,
                    reason = "",
                )
            ),
    ): Order =
        Order(
            orderId = orderId,
            userId = uid,
            items =
                listOf(
                    OrderItem(
                        lineKey = "item_0",
                        foodId = "food_001",
                        foodName = "Pizza Margherita",
                        imagePath = "",
                        unitPriceVnd = 89_000L,
                        quantity = 2,
                        note = "Ít cay",
                        lineTotalVnd = 178_000L,
                    )
                ),
            deliveryAddress =
                DeliveryAddressSnapshot(
                    addressId = "addr_1",
                    recipientName = "Nguyễn Văn A",
                    phone = phone,
                    addressLine = "125 NTMK, Quận 1",
                ),
            note = "Giao nhanh",
            paymentMethod = PaymentMethod.COD,
            subtotalVnd = 178_000L,
            shippingFeeVnd = 0L,
            totalAmountVnd = 178_000L,
            status = status,
            paymentStatus = paymentStatus,
            createdAt = createdAt,
            statusHistory = history,
        )

    private class Env(scope: CoroutineScope) {
        val authRepo = FakeAuthRepository()
        val userRepo = FakeUserRepository()
        val cartRepo = FakeCartRepository()
        val foodRepo = FakeFoodRepository()
        val orderRepo = FakeOrderRepository(cartRepository = cartRepo)
        val sessionManager = UserSessionManager(authRepo, userRepo, cartRepo, scope)
        val updateOrderStatusUseCase = UpdateOrderStatusUseCase(orderRepo, sessionManager)
        val observeNotificationsUseCase =
            ObserveOrderNotificationsUseCase(sessionManager, orderRepo)

        suspend fun login(uid: String, email: String, role: UserRole) {
            userRepo.rolesByUid[uid] = role
            authRepo.seedAccount(email = email, password = "password123", uid = uid)
            sessionManager.signIn(email, "password123")
        }
    }

    @Test
    fun orderTransitionRules_enforcesCompleteStateMachineAndTerminalLock() {
        // Customer: ONLY PENDING -> CANCELLED
        assertEquals(
            listOf(OrderStatus.CANCELLED),
            OrderTransitionRules.allowedNextStatuses(OrderStatus.PENDING, UserRole.CUSTOMER),
        )
        for (nonPending in OrderStatus.entries.filter { it != OrderStatus.PENDING }) {
            assertTrue(
                OrderTransitionRules.allowedNextStatuses(nonPending, UserRole.CUSTOMER).isEmpty()
            )
        }

        // Admin transitions
        assertEquals(
            listOf(OrderStatus.CONFIRMED, OrderStatus.REJECTED),
            OrderTransitionRules.allowedNextStatuses(OrderStatus.PENDING, UserRole.ADMIN),
        )
        assertEquals(
            listOf(OrderStatus.PREPARING, OrderStatus.CANCELLED),
            OrderTransitionRules.allowedNextStatuses(OrderStatus.CONFIRMED, UserRole.ADMIN),
        )
        assertEquals(
            listOf(OrderStatus.DELIVERING, OrderStatus.CANCELLED),
            OrderTransitionRules.allowedNextStatuses(OrderStatus.PREPARING, UserRole.ADMIN),
        )
        assertEquals(
            listOf(OrderStatus.COMPLETED, OrderStatus.DELIVERY_FAILED),
            OrderTransitionRules.allowedNextStatuses(OrderStatus.DELIVERING, UserRole.ADMIN),
        )

        // All 4 terminal statuses locked for both roles
        val terminals =
            listOf(
                OrderStatus.COMPLETED,
                OrderStatus.CANCELLED,
                OrderStatus.REJECTED,
                OrderStatus.DELIVERY_FAILED,
            )
        for (term in terminals) {
            assertTrue(OrderTransitionRules.isTerminal(term))
            assertTrue(OrderTransitionRules.allowedNextStatuses(term, UserRole.ADMIN).isEmpty())
            assertTrue(OrderTransitionRules.allowedNextStatuses(term, UserRole.CUSTOMER).isEmpty())
        }

        // Reason required strictly for CANCELLED, REJECTED, DELIVERY_FAILED
        assertTrue(OrderTransitionRules.requiresReason(OrderStatus.CANCELLED))
        assertTrue(OrderTransitionRules.requiresReason(OrderStatus.REJECTED))
        assertTrue(OrderTransitionRules.requiresReason(OrderStatus.DELIVERY_FAILED))
        assertFalse(OrderTransitionRules.requiresReason(OrderStatus.CONFIRMED))
        assertFalse(OrderTransitionRules.requiresReason(OrderStatus.COMPLETED))
    }

    @Test
    fun updateOrderStatusUseCase_fullAdminLifecycleAndCustomerCancelValidation() =
        runTest(testDispatcher) {
            val env = Env(backgroundScope)
            val orderId = "11111111-1111-4111-8111-111111111111"
            env.orderRepo.seedServerOrder(sampleOrder(orderId = orderId, uid = "cust-a"))

            // Customer tries to cancel with blank reason -> ValidationError
            env.login("cust-a", "a@example.com", UserRole.CUSTOMER)
            val blankReason =
                env.updateOrderStatusUseCase(
                    orderId,
                    OrderStatus.PENDING,
                    OrderStatus.CANCELLED,
                    "   ",
                )
            assertEquals(
                OrderTransitionResult.ValidationError(R.string.order_reason_required_error),
                blankReason,
            )

            // Admin logs in and progresses PENDING -> CONFIRMED -> PREPARING -> DELIVERING ->
            // COMPLETED
            env.sessionManager.signOut()
            env.login("admin-1", "admin@example.com", UserRole.ADMIN)

            val c1 =
                env.updateOrderStatusUseCase(orderId, OrderStatus.PENDING, OrderStatus.CONFIRMED)
            assertTrue(c1 is OrderTransitionResult.Success)
            val c2 =
                env.updateOrderStatusUseCase(orderId, OrderStatus.CONFIRMED, OrderStatus.PREPARING)
            assertTrue(c2 is OrderTransitionResult.Success)
            val c3 =
                env.updateOrderStatusUseCase(orderId, OrderStatus.PREPARING, OrderStatus.DELIVERING)
            assertTrue(c3 is OrderTransitionResult.Success)
            val c4 =
                env.updateOrderStatusUseCase(orderId, OrderStatus.DELIVERING, OrderStatus.COMPLETED)
            assertTrue(c4 is OrderTransitionResult.Success)
            val done = (c4 as OrderTransitionResult.Success).updatedOrder
            assertEquals(OrderStatus.COMPLETED, done.status)
            assertEquals(PaymentStatus.PAID, done.paymentStatus)
            assertNotNull(done.paidAt)
            assertNotNull(done.completedAt)
            assertEquals(5, done.statusHistory.size)

            // TC20: Duplicate complete click MUST return Conflict and never add a 2nd evt_completed
            val dup =
                env.updateOrderStatusUseCase(orderId, OrderStatus.DELIVERING, OrderStatus.COMPLETED)
            assertTrue(dup is OrderTransitionResult.Conflict)
            assertEquals(
                1,
                env.orderRepo
                    .allServerOrders()
                    .first { it.orderId == orderId }
                    .statusHistory
                    .count { it.eventId == "evt_completed" },
            )

            // TC15: DELIVERY_FAILED keeps UNPAID and null paidAt/completedAt
            val failOrderId = "22222222-2222-4222-8222-222222222222"
            env.orderRepo.seedServerOrder(
                sampleOrder(orderId = failOrderId, uid = "cust-a", status = OrderStatus.DELIVERING)
            )
            val failRes =
                env.updateOrderStatusUseCase(
                    failOrderId,
                    OrderStatus.DELIVERING,
                    OrderStatus.DELIVERY_FAILED,
                    "Khách không nghe máy",
                )
            assertTrue(failRes is OrderTransitionResult.Success)
            val failedOrder = (failRes as OrderTransitionResult.Success).updatedOrder
            assertEquals(PaymentStatus.UNPAID, failedOrder.paymentStatus)
            assertNull(failedOrder.paidAt)
            assertNull(failedOrder.completedAt)
        }

    @Test
    fun tc11_concurrentCustomerCancelVsAdminConfirm_onlyOneSucceeds() = runTest {
        val env = Env(backgroundScope)
        val orderId = "33333333-3333-4333-8333-333333333333"
        env.orderRepo.seedServerOrder(sampleOrder(orderId = orderId, uid = "cust-a"))

        // Fire two concurrent repository transitions (Customer cancel vs Admin confirm)
        val results =
            listOf(
                    async {
                        env.orderRepo.transitionOrderStatus(
                            com.example.foodapp.domain.model.OrderTransitionRequest(
                                orderId = orderId,
                                expectedFromStatus = OrderStatus.PENDING,
                                targetStatus = OrderStatus.CANCELLED,
                                actorUid = "cust-a",
                                actorRole = UserRole.CUSTOMER,
                                reason = "Đổi ý",
                            )
                        )
                    },
                    async {
                        env.orderRepo.transitionOrderStatus(
                            com.example.foodapp.domain.model.OrderTransitionRequest(
                                orderId = orderId,
                                expectedFromStatus = OrderStatus.PENDING,
                                targetStatus = OrderStatus.CONFIRMED,
                                actorUid = "admin-1",
                                actorRole = UserRole.ADMIN,
                                reason = "",
                            )
                        )
                    },
                )
                .awaitAll()

        assertEquals(1, results.count { it is OrderTransitionResult.Success })
        assertEquals(1, results.count { it is OrderTransitionResult.Conflict })
    }

    @Test
    fun tc24_notificationsFilterActorUid_deduplicateAndTrackReads() =
        runTest(testDispatcher) {
            val env = Env(backgroundScope)
            val orderId = "44444444-4444-4444-8444-444444444444"
            env.orderRepo.seedServerOrder(
                sampleOrder(
                    orderId = orderId,
                    uid = "cust-a",
                    status = OrderStatus.CONFIRMED,
                    history =
                        listOf(
                            OrderStatusEvent(
                                eventId = "evt_created",
                                status = OrderStatus.PENDING,
                                timestamp = 1_000L,
                                actorUid = "cust-a",
                                actorRole = UserRole.CUSTOMER,
                                reason = "",
                            ),
                            OrderStatusEvent(
                                eventId = "evt_confirmed",
                                status = OrderStatus.CONFIRMED,
                                timestamp = 2_000L,
                                actorUid = "admin-1",
                                actorRole = UserRole.ADMIN,
                                reason = "",
                            ),
                        ),
                )
            )

            env.login("cust-a", "a@example.com", UserRole.CUSTOMER)
            val vm =
                NotificationsViewModel(
                    userSessionManager = env.sessionManager,
                    orderRepository = env.orderRepo,
                    observeOrderNotificationsUseCase = env.observeNotificationsUseCase,
                )
            val job = backgroundScope.launch { vm.uiState.collect {} }
            advanceUntilIdle()

            // Customer ONLY sees Admin's evt_confirmed (NOT own evt_created)
            val content = vm.uiState.value as NotificationsUiState.Content
            assertEquals(1, content.items.size)
            assertEquals("evt_confirmed", content.items.first().eventId)
            assertEquals(1, content.unreadCount)

            // Mark read -> unreadCount becomes 0
            vm.markRead(content.items.first())
            advanceUntilIdle()
            val afterRead = vm.uiState.value as NotificationsUiState.Content
            assertEquals(0, afterRead.unreadCount)
            assertTrue(afterRead.items.first().isRead)
            job.cancel()
        }

    @Test
    fun customerOrdersAndAdminOrdersViewModels_filterSearchAndIsolateAccounts() =
        runTest(testDispatcher) {
            val env = Env(backgroundScope)
            advanceUntilIdle()
            val o1 =
                sampleOrder(
                    orderId = "aaaaaaaa-1111-4111-8111-111111111111",
                    uid = "cust-a",
                    status = OrderStatus.PENDING,
                    createdAt = 2_000L,
                    phone = "0901111111",
                )
            val o2 =
                sampleOrder(
                    orderId = "bbbbbbbb-2222-4222-8222-222222222222",
                    uid = "cust-a",
                    status = OrderStatus.COMPLETED,
                    paymentStatus = PaymentStatus.PAID,
                    createdAt = 3_000L,
                    phone = "0902222222",
                )
            val o3 =
                sampleOrder(
                    orderId = "cccccccc-3333-4333-8333-333333333333",
                    uid = "cust-b",
                    status = OrderStatus.REJECTED,
                    createdAt = 4_000L,
                    phone = "0909999999",
                )
            env.orderRepo.seedServerOrder(o1)
            env.orderRepo.seedServerOrder(o2)
            env.orderRepo.seedServerOrder(o3)

            // Customer A sees ONLY o2 (newest) and o1 — NEVER o3 (cust-b)
            env.login("cust-a", "a@example.com", UserRole.CUSTOMER)
            val custVm = CustomerOrdersViewModel(env.sessionManager, env.orderRepo)
            val cJob = backgroundScope.launch { custVm.uiState.collect {} }
            advanceUntilIdle()
            val cState = custVm.uiState.value as CustomerOrdersUiState.Content
            assertEquals(listOf(o2.orderId, o1.orderId), cState.filteredOrders.map { it.orderId })

            custVm.selectFilter(CustomerOrderFilter.IN_PROGRESS)
            advanceUntilIdle()
            assertEquals(
                listOf(o1.orderId),
                (custVm.uiState.value as CustomerOrdersUiState.Content).filteredOrders.map {
                    it.orderId
                },
            )
            cJob.cancel()

            // Admin sees all 3 orders, counts by status, and searches by phone & orderId
            val adminEnv = Env(backgroundScope)
            adminEnv.orderRepo.seedServerOrder(o1)
            adminEnv.orderRepo.seedServerOrder(o2)
            adminEnv.orderRepo.seedServerOrder(o3)
            advanceUntilIdle()
            adminEnv.login("admin-1", "admin@example.com", UserRole.ADMIN)
            advanceUntilIdle()
            val adminVm = AdminOrdersViewModel(adminEnv.sessionManager, adminEnv.orderRepo)
            val aJob = backgroundScope.launch { adminVm.uiState.collect {} }
            advanceUntilIdle()
            val aState = adminVm.uiState.value as AdminOrdersUiState.Content
            assertEquals(3, aState.countsByFilter[AdminOrderFilter.ALL])
            assertEquals(1, aState.countsByFilter[AdminOrderFilter.PENDING])
            assertEquals(1, aState.countsByFilter[AdminOrderFilter.COMPLETED])
            assertEquals(1, aState.countsByFilter[AdminOrderFilter.ENDED_OTHER])

            adminVm.onSearchQueryChanged("0909999999")
            advanceUntilIdle()
            assertEquals(
                listOf(o3.orderId),
                (adminVm.uiState.value as AdminOrdersUiState.Content).filteredOrders.map {
                    it.orderId
                },
            )

            // Revoking ADMIN role immediately switches AdminOrdersViewModel to permission Error
            adminEnv.userRepo.rolesByUid["admin-1"] = UserRole.CUSTOMER
            runCurrent()
            advanceUntilIdle()
            assertTrue(
                "Expected AdminOrdersUiState.Error after role revoke, session=${adminEnv.sessionManager.sessionState.value}, ui=${adminVm.uiState.value}",
                adminVm.uiState.value is AdminOrdersUiState.Error,
            )
            aJob.cancel()
        }

    @Test
    fun orderDetailViewModel_exposesStorePhoneAndRoleScopedActions() =
        runTest(testDispatcher) {
            val env = Env(backgroundScope)
            val orderId = "55555555-5555-4555-8555-555555555555"
            env.orderRepo.seedServerOrder(sampleOrder(orderId = orderId, uid = "cust-a"))
            env.foodRepo.emitStoreSettings(
                DataStreamState.Success(
                    StoreSettings(
                        storeName = "Love Food Kitchen",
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
                        updatedAt = 1_000L,
                    )
                )
            )

            env.login("cust-a", "a@example.com", UserRole.CUSTOMER)
            val vm =
                OrderDetailViewModel(
                    savedStateHandle =
                        SavedStateHandle(mapOf(Screen.OrderDetail.ARG_ORDER_ID to orderId)),
                    userSessionManager = env.sessionManager,
                    orderRepository = env.orderRepo,
                    foodRepository = env.foodRepo,
                    updateOrderStatusUseCase = env.updateOrderStatusUseCase,
                )
            val job = backgroundScope.launch { vm.uiState.collect {} }
            advanceUntilIdle()
            val content = vm.uiState.value as OrderDetailUiState.Content
            assertEquals("0901234567", content.storePhone)
            assertEquals(listOf(OrderStatus.CANCELLED), content.allowedActions)

            vm.performTransition(OrderStatus.CANCELLED, "Đặt nhầm")
            advanceUntilIdle()
            val updated = vm.uiState.value as OrderDetailUiState.Content
            assertEquals(OrderStatus.CANCELLED, updated.order.status)
            assertTrue(updated.allowedActions.isEmpty())
            assertEquals(R.string.order_transition_success, updated.feedbackMessageResId)
            job.cancel()
        }

    @Test
    fun task71_p202_staleDialogContextRejectedAfterPhaseOrSessionChange() =
        runTest(testDispatcher) {
            val env = Env(backgroundScope)
            val orderId = "66666666-6666-4666-8666-666666666666"
            env.orderRepo.seedServerOrder(
                sampleOrder(orderId = orderId, uid = "cust-a", status = OrderStatus.CONFIRMED)
            )
            env.login("admin-1", "admin@example.com", UserRole.ADMIN)
            val vm =
                OrderDetailViewModel(
                    savedStateHandle =
                        SavedStateHandle(mapOf(Screen.OrderDetail.ARG_ORDER_ID to orderId)),
                    userSessionManager = env.sessionManager,
                    orderRepository = env.orderRepo,
                    foodRepository = env.foodRepo,
                    updateOrderStatusUseCase = env.updateOrderStatusUseCase,
                )
            val job = backgroundScope.launch { vm.uiState.collect {} }
            advanceUntilIdle()

            val opened = vm.uiState.value as OrderDetailUiState.Content
            assertEquals(OrderStatus.CONFIRMED, opened.order.status)
            val openedGen = opened.sessionGeneration

            // Another device transitions order CONFIRMED -> PREPARING while cancel dialog was open
            env.orderRepo.seedServerOrder(
                sampleOrder(orderId = orderId, uid = "cust-a", status = OrderStatus.PREPARING)
            )
            advanceUntilIdle()
            assertEquals(
                OrderStatus.PREPARING,
                (vm.uiState.value as OrderDetailUiState.Content).order.status,
            )

            // Confirming stale dialog captured at CONFIRMED MUST be rejected (NOT re-bound to
            // PREPARING)
            vm.performTransition(
                expectedOrderId = orderId,
                expectedFromStatus = OrderStatus.CONFIRMED,
                targetStatus = OrderStatus.CANCELLED,
                reason = "Hủy lúc CONFIRMED",
                expectedViewerUid = "admin-1",
                expectedViewerRole = UserRole.ADMIN,
                expectedSessionGeneration = openedGen,
            )
            advanceUntilIdle()
            val afterStale = vm.uiState.value as OrderDetailUiState.Content
            assertEquals(OrderStatus.PREPARING, afterStale.order.status)
            assertEquals(R.string.order_transition_conflict, afterStale.feedbackMessageResId)
            assertTrue(afterStale.isFeedbackError)

            // Stale session generation MUST also be rejected even when status matches
            vm.performTransition(
                expectedOrderId = orderId,
                expectedFromStatus = OrderStatus.PREPARING,
                targetStatus = OrderStatus.CANCELLED,
                reason = "Phiên cũ",
                expectedViewerUid = "admin-1",
                expectedViewerRole = UserRole.ADMIN,
                expectedSessionGeneration = openedGen + 99L,
            )
            advanceUntilIdle()
            assertEquals(
                OrderStatus.PREPARING,
                (vm.uiState.value as OrderDetailUiState.Content).order.status,
            )
            job.cancel()
        }

    @Test
    fun task71_p301_rejectsBlankWhitespaceTabNewlineAndOverlongReasons() =
        runTest(testDispatcher) {
            val env = Env(backgroundScope)
            val orderId = "77777777-7777-4777-8777-777777777777"
            env.orderRepo.seedServerOrder(
                sampleOrder(orderId = orderId, uid = "cust-a", status = OrderStatus.PENDING)
            )
            env.login("cust-a", "a@example.com", UserRole.CUSTOMER)
            advanceUntilIdle()

            // Exact 31-codepoint blank/separator table shared 1-to-1 with database.rules.json
            val sharedBlankCodePoints =
                listOf(
                    0x0009,
                    0x000A,
                    0x000B,
                    0x000C,
                    0x000D,
                    0x001C,
                    0x001D,
                    0x001E,
                    0x001F,
                    0x0020,
                    0x0085,
                    0x00A0,
                    0x1680,
                    0x2000,
                    0x2001,
                    0x2002,
                    0x2003,
                    0x2004,
                    0x2005,
                    0x2006,
                    0x2007,
                    0x2008,
                    0x2009,
                    0x200A,
                    0x200B,
                    0x2028,
                    0x2029,
                    0x202F,
                    0x205F,
                    0x3000,
                    0xFEFF,
                )
            for (cp in sharedBlankCodePoints) {
                val single = Character.toString(cp)
                assertEquals(
                    "Code point U+${cp.toString(16).uppercase()} must normalize to empty",
                    "",
                    OrderTransitionRules.normalizeReason(single),
                )
            }

            // Verify all 3 reason-required statuses reject every blank/separator code point + >300
            val reasonTargets =
                listOf(
                    Triple(OrderStatus.PENDING, OrderStatus.CANCELLED, UserRole.CUSTOMER),
                    Triple(OrderStatus.PENDING, OrderStatus.REJECTED, UserRole.ADMIN),
                    Triple(OrderStatus.DELIVERING, OrderStatus.DELIVERY_FAILED, UserRole.ADMIN),
                )
            for ((fromStatus, targetStatus, role) in reasonTargets) {
                env.sessionManager.signOut()
                if (role == UserRole.ADMIN) {
                    env.login("admin-reason", "admin_reason@example.com", UserRole.ADMIN)
                } else {
                    env.login("cust-a", "a@example.com", UserRole.CUSTOMER)
                }
                val targetOrderId = "77777777-7777-4777-8777-7777777777${targetStatus.ordinal}"
                env.orderRepo.seedServerOrder(
                    sampleOrder(orderId = targetOrderId, uid = "cust-a", status = fromStatus)
                )
                val badSamples =
                    sharedBlankCodePoints.map { Character.toString(it) } +
                        listOf(
                            "",
                            "\u0085\u001C\u001D\u001E\u001F\u00A0\u3000\u200B\uFEFF \t\n",
                            "a".repeat(301),
                        )
                for (bad in badSamples) {
                    val res =
                        env.updateOrderStatusUseCase(
                            orderId = targetOrderId,
                            expectedFromStatus = fromStatus,
                            targetStatus = targetStatus,
                            rawReason = bad,
                        )
                    assertTrue(
                        "Expected ValidationError for $targetStatus bad reason, got $res",
                        res is OrderTransitionResult.ValidationError,
                    )
                }
            }

            // Valid single-line, multiline Vietnamese, and exact 300-char reason are accepted
            env.sessionManager.signOut()
            env.login("cust-a", "a@example.com", UserRole.CUSTOMER)
            assertEquals(
                "Hết nguyên liệu Giao lại sau",
                OrderTransitionRules.normalizeReason("Hết nguyên liệu\nGiao lại sau"),
            )
            assertEquals(300, OrderTransitionRules.normalizeReason("ă".repeat(300)).length)
            val ok =
                env.updateOrderStatusUseCase(
                    orderId = orderId,
                    expectedFromStatus = OrderStatus.PENDING,
                    targetStatus = OrderStatus.CANCELLED,
                    rawReason = "\u0085\u00A0  Khách đổi ý đặt món khác \u3000\u001F\n",
                )
            assertTrue("Expected Success, got $ok", ok is OrderTransitionResult.Success)
            assertEquals(
                "Khách đổi ý đặt món khác",
                (ok as OrderTransitionResult.Success).updatedOrder.statusHistory.last().reason,
            )
        }

    @Test
    fun task73_p201_sessionWriteGuardBlocksStaleSameUidReloginRoleRevokeRegrantAndCompletedCod() =
        runTest(testDispatcher) {
            val env = Env(backgroundScope)

            // 1. Same-UID relogin (A -> signOut -> signIn(A)) while paused before repository write
            val oidCancel = "91111111-1111-4111-8111-111111111111"
            env.orderRepo.seedServerOrder(
                sampleOrder(orderId = oidCancel, uid = "cust-a", status = OrderStatus.CONFIRMED)
            )
            env.login("admin-1", "admin1@example.com", UserRole.ADMIN)
            val genBeforeRelogin = env.sessionManager.currentSessionGeneration

            val cancelPaused = kotlinx.coroutines.CompletableDeferred<Unit>()
            val cancelResume = kotlinx.coroutines.CompletableDeferred<Unit>()
            env.orderRepo.customTransitionHandler = { req ->
                cancelPaused.complete(Unit)
                cancelResume.await()
                if (req.sessionWriteGuard?.isWriteStillAuthorized() == false) {
                    OrderTransitionResult.Unauthorized
                } else {
                    env.orderRepo.customTransitionHandler = null
                    env.orderRepo.transitionOrderStatus(req)
                }
            }

            val staleCancel =
                backgroundScope.launch {
                    val res =
                        env.updateOrderStatusUseCase(
                            orderId = oidCancel,
                            expectedFromStatus = OrderStatus.CONFIRMED,
                            targetStatus = OrderStatus.CANCELLED,
                            rawReason = "Old admin session",
                            expectedActorUid = "admin-1",
                            expectedActorRole = UserRole.ADMIN,
                            expectedSessionGeneration = genBeforeRelogin,
                        )
                    assertEquals(OrderTransitionResult.Unauthorized, res)
                }
            cancelPaused.await()
            env.sessionManager.signOut()
            env.login("admin-1", "admin1@example.com", UserRole.ADMIN)
            assertTrue(env.sessionManager.currentSessionGeneration != genBeforeRelogin)
            cancelResume.complete(Unit)
            staleCancel.join()

            val orderAfterRelogin =
                env.orderRepo.allServerOrders().first { it.orderId == oidCancel }
            assertEquals(OrderStatus.CONFIRMED, orderAfterRelogin.status)
            assertTrue(orderAfterRelogin.statusHistory.none { it.eventId == "evt_cancelled" })

            // 2. Role revoked (ADMIN -> CUSTOMER) then re-granted (CUSTOMER -> ADMIN) on same UID
            // MUST invalidate old generation and block COMPLETED + PAID write!
            val oidComplete = "92222222-2222-4222-8222-222222222222"
            env.orderRepo.seedServerOrder(
                sampleOrder(orderId = oidComplete, uid = "cust-a", status = OrderStatus.DELIVERING)
            )
            val genBeforeRevoke = env.sessionManager.currentSessionGeneration
            val completePaused = kotlinx.coroutines.CompletableDeferred<Unit>()
            val completeResume = kotlinx.coroutines.CompletableDeferred<Unit>()
            env.orderRepo.customTransitionHandler = { req ->
                completePaused.complete(Unit)
                completeResume.await()
                if (req.sessionWriteGuard?.isWriteStillAuthorized() == false) {
                    OrderTransitionResult.Unauthorized
                } else {
                    env.orderRepo.customTransitionHandler = null
                    env.orderRepo.transitionOrderStatus(req)
                }
            }

            val staleComplete =
                backgroundScope.launch {
                    val res =
                        env.updateOrderStatusUseCase(
                            orderId = oidComplete,
                            expectedFromStatus = OrderStatus.DELIVERING,
                            targetStatus = OrderStatus.COMPLETED,
                            rawReason = "",
                            expectedActorUid = "admin-1",
                            expectedActorRole = UserRole.ADMIN,
                            expectedSessionGeneration = genBeforeRevoke,
                        )
                    assertEquals(OrderTransitionResult.Unauthorized, res)
                }
            completePaused.await()
            env.userRepo.rolesByUid["admin-1"] = UserRole.CUSTOMER
            advanceUntilIdle()
            env.userRepo.rolesByUid["admin-1"] = UserRole.ADMIN
            advanceUntilIdle()
            assertTrue(env.sessionManager.currentSessionGeneration != genBeforeRevoke)
            completeResume.complete(Unit)
            staleComplete.join()

            val orderAfterRevoke =
                env.orderRepo.allServerOrders().first { it.orderId == oidComplete }
            assertEquals(OrderStatus.DELIVERING, orderAfterRevoke.status)
            assertEquals(PaymentStatus.UNPAID, orderAfterRevoke.paymentStatus)
            assertNull(orderAfterRevoke.paidAt)
            assertTrue(orderAfterRevoke.statusHistory.none { it.eventId == "evt_completed" })

            // 3. Unchanged valid session succeeds normally
            env.orderRepo.customTransitionHandler = null
            val freshGen = env.sessionManager.currentSessionGeneration
            val validComplete =
                env.updateOrderStatusUseCase(
                    orderId = oidComplete,
                    expectedFromStatus = OrderStatus.DELIVERING,
                    targetStatus = OrderStatus.COMPLETED,
                    rawReason = "",
                    expectedActorUid = "admin-1",
                    expectedActorRole = UserRole.ADMIN,
                    expectedSessionGeneration = freshGen,
                )
            assertTrue(validComplete is OrderTransitionResult.Success)
            assertEquals(
                PaymentStatus.PAID,
                (validComplete as OrderTransitionResult.Success).updatedOrder.paymentStatus,
            )
        }

    @Test
    fun task72_p202_staleSessionAfterBackgroundStopNeverExecutesUnderNewAdmin() =
        runTest(testDispatcher) {
            val env = Env(backgroundScope)
            val orderId = "88888888-8888-4888-8888-888888888888"
            env.orderRepo.seedServerOrder(
                sampleOrder(orderId = orderId, uid = "cust-a", status = OrderStatus.CONFIRMED)
            )
            env.login("admin-1", "admin1@example.com", UserRole.ADMIN)
            val vm =
                OrderDetailViewModel(
                    savedStateHandle =
                        SavedStateHandle(mapOf(Screen.OrderDetail.ARG_ORDER_ID to orderId)),
                    userSessionManager = env.sessionManager,
                    orderRepository = env.orderRepo,
                    foodRepository = env.foodRepo,
                    updateOrderStatusUseCase = env.updateOrderStatusUseCase,
                )
            val job = backgroundScope.launch { vm.uiState.collect {} }
            advanceUntilIdle()
            val opened = vm.uiState.value as OrderDetailUiState.Content
            val openedGen = opened.sessionGeneration

            // Stop collecting >5s so WhileSubscribed uiState.value retains admin-1, then switch to
            // admin-2
            job.cancel()
            advanceTimeBy(6_000L)
            env.sessionManager.signOut()
            env.login("admin-2", "admin2@example.com", UserRole.ADMIN)
            advanceUntilIdle()

            vm.performTransition(
                expectedOrderId = orderId,
                expectedFromStatus = OrderStatus.CONFIRMED,
                targetStatus = OrderStatus.CANCELLED,
                reason = "Admin 1 stale",
                expectedViewerUid = opened.viewerUid,
                expectedViewerRole = opened.viewerRole,
                expectedSessionGeneration = openedGen,
            )
            advanceUntilIdle()

            // Order MUST remain CONFIRMED (never written by admin-2)
            assertEquals(OrderStatus.CONFIRMED, env.orderRepo.allServerOrders().single().status)

            // Same account A -> logout -> A (new generation) MUST also reject old generation
            env.sessionManager.signOut()
            env.login("admin-1", "admin1@example.com", UserRole.ADMIN)
            advanceUntilIdle()
            val useCaseRes =
                env.updateOrderStatusUseCase(
                    orderId = orderId,
                    expectedFromStatus = OrderStatus.CONFIRMED,
                    targetStatus = OrderStatus.CANCELLED,
                    rawReason = "Old gen A",
                    expectedActorUid = "admin-1",
                    expectedActorRole = UserRole.ADMIN,
                    expectedSessionGeneration = openedGen,
                )
            assertEquals(OrderTransitionResult.Unauthorized, useCaseRes)
            assertEquals(OrderStatus.CONFIRMED, env.orderRepo.allServerOrders().single().status)
        }

    @Test
    fun task74_p201_foregroundAndRealtimeRoleTransitions_multiCycleRevocationSameUidReloginAndWriteGuard() =
        runTest(testDispatcher) {
            val auth = FakeAuthRepository()
            var reloadFailure: com.example.foodapp.domain.model.AuthError? = null
            val authRepo =
                object : com.example.foodapp.domain.repository.AuthRepository by auth {
                    override suspend fun reloadCurrentUser():
                        com.example.foodapp.domain.model.AuthResult<
                            com.example.foodapp.domain.model.AuthUser?
                        > =
                        reloadFailure?.let { com.example.foodapp.domain.model.AuthResult.Error(it) }
                            ?: auth.reloadCurrentUser()
                }
            val realTime = FakeUserRepository()
            val uid = "role-74-uid"
            var oneShotRole: com.example.foodapp.domain.model.AuthResult<UserRole> =
                com.example.foodapp.domain.model.AuthResult.Success(UserRole.CUSTOMER)
            var staleFlowEmitter:
                kotlinx.coroutines.flow.MutableSharedFlow<
                    com.example.foodapp.domain.model.AuthResult<UserRole>
                >? =
                null
            val delegateRepo =
                object : com.example.foodapp.domain.repository.UserRepository by realTime {
                    override suspend fun getUserRole(
                        uid: String
                    ): com.example.foodapp.domain.model.AuthResult<UserRole> = oneShotRole

                    override fun observeUserRole(
                        uid: String
                    ): kotlinx.coroutines.flow.Flow<
                        com.example.foodapp.domain.model.AuthResult<UserRole>
                    > = staleFlowEmitter ?: realTime.observeUserRole(uid)
                }
            val manager =
                UserSessionManager(authRepo, delegateRepo, FakeCartRepository(), backgroundScope)
            val orderRepo = FakeOrderRepository()
            val updateUseCase = UpdateOrderStatusUseCase(orderRepo, manager)
            val events = mutableListOf<com.example.foodapp.domain.model.SessionEvent>()
            val eventJob =
                backgroundScope.launch { manager.sessionEvents.collect { events.add(it) } }

            realTime.rolesByUid[uid] = UserRole.CUSTOMER
            auth.seedAccount(email = "role74@example.com", password = "password123", uid = uid)
            manager.signIn("role74@example.com", "password123")
            advanceUntilIdle()
            assertTrue(manager.sessionState.value is UserSessionState.Customer)

            // Cycle 1: Foreground promotes CUSTOMER -> ADMIN, late realtime ADMIN arrives, then
            // realtime revokes ADMIN -> CUSTOMER and invalidates pending write guard.
            val genCustomer = manager.currentSessionGeneration
            oneShotRole = com.example.foodapp.domain.model.AuthResult.Success(UserRole.ADMIN)
            manager.onAppForegrounded()
            advanceUntilIdle()
            assertTrue(manager.sessionState.value is UserSessionState.Admin)
            val genAdminAfterFg = manager.currentSessionGeneration
            assertTrue(genAdminAfterFg > genCustomer)

            // Queue a write captured at genAdminAfterFg and revoke ADMIN realtime mid-flight
            val orderId = "74747474-7474-4747-8747-747474747474"
            orderRepo.seedServerOrder(
                sampleOrder(orderId = orderId, uid = "cust-74", status = OrderStatus.CONFIRMED)
            )
            orderRepo.customTransitionHandler = { req ->
                // Simulate late realtime ADMIN followed by realtime CUSTOMER revocation before
                // write
                realTime.rolesByUid[uid] = UserRole.ADMIN
                realTime.rolesByUid[uid] = UserRole.CUSTOMER
                advanceUntilIdle()
                if (req.sessionWriteGuard?.isWriteStillAuthorized() == false) {
                    OrderTransitionResult.Unauthorized
                } else {
                    orderRepo.customTransitionHandler = null
                    orderRepo.transitionOrderStatus(req)
                }
            }
            val revokedWrite =
                updateUseCase(
                    orderId = orderId,
                    expectedFromStatus = OrderStatus.CONFIRMED,
                    targetStatus = OrderStatus.CANCELLED,
                    rawReason = "pending write before revoke",
                    expectedActorUid = uid,
                    expectedActorRole = UserRole.ADMIN,
                    expectedSessionGeneration = genAdminAfterFg,
                )
            advanceUntilIdle()
            assertEquals(OrderTransitionResult.Unauthorized, revokedWrite)
            assertTrue(manager.sessionState.value is UserSessionState.Customer)
            assertTrue(
                events.contains(com.example.foodapp.domain.model.SessionEvent.AdminRoleRevoked)
            )
            assertEquals(OrderStatus.CONFIRMED, orderRepo.allServerOrders().single().status)

            // Cycle 2: Listener promotes back to ADMIN, then foreground demotes to CUSTOMER,
            // then realtime re-grants ADMIN without restarting app.
            realTime.rolesByUid[uid] = UserRole.ADMIN
            advanceUntilIdle()
            assertTrue(manager.sessionState.value is UserSessionState.Admin)

            oneShotRole = com.example.foodapp.domain.model.AuthResult.Success(UserRole.CUSTOMER)
            manager.onAppForegrounded()
            advanceUntilIdle()
            assertTrue(manager.sessionState.value is UserSessionState.Customer)

            realTime.rolesByUid[uid] = UserRole.CUSTOMER
            realTime.rolesByUid[uid] = UserRole.ADMIN
            advanceUntilIdle()
            assertTrue(manager.sessionState.value is UserSessionState.Admin)

            // Cycle 3: Same-UID logout -> login; stale emitter from prior session MUST be ignored.
            val oldEmitter =
                kotlinx.coroutines.flow.MutableSharedFlow<
                    com.example.foodapp.domain.model.AuthResult<UserRole>
                >(
                    extraBufferCapacity = 4
                )
            staleFlowEmitter = oldEmitter
            manager.signOut()
            advanceUntilIdle()
            oneShotRole = com.example.foodapp.domain.model.AuthResult.Success(UserRole.ADMIN)
            manager.signIn("role74@example.com", "password123")
            advanceUntilIdle()
            assertTrue(manager.sessionState.value is UserSessionState.Admin)

            val freshEmitter =
                kotlinx.coroutines.flow.MutableSharedFlow<
                    com.example.foodapp.domain.model.AuthResult<UserRole>
                >(
                    extraBufferCapacity = 4
                )
            staleFlowEmitter = freshEmitter
            manager.signOut()
            advanceUntilIdle()
            manager.signIn("role74@example.com", "password123")
            advanceUntilIdle()
            assertTrue(manager.sessionState.value is UserSessionState.Admin)

            // Stale emission from oldEmitter MUST NOT demote new session
            oldEmitter.tryEmit(
                com.example.foodapp.domain.model.AuthResult.Success(UserRole.CUSTOMER)
            )
            advanceUntilIdle()
            assertTrue(manager.sessionState.value is UserSessionState.Admin)

            // Fresh emission from freshEmitter demotes immediately
            freshEmitter.tryEmit(
                com.example.foodapp.domain.model.AuthResult.Success(UserRole.CUSTOMER)
            )
            advanceUntilIdle()
            assertTrue(manager.sessionState.value is UserSessionState.Customer)

            // Cycle 4: Reload error on foreground while ADMIN fails closed and advances generation
            freshEmitter.tryEmit(
                com.example.foodapp.domain.model.AuthResult.Success(UserRole.ADMIN)
            )
            advanceUntilIdle()
            assertTrue(manager.sessionState.value is UserSessionState.Admin)
            val genBeforeReloadError = manager.currentSessionGeneration
            reloadFailure = com.example.foodapp.domain.model.AuthError.NetworkError
            manager.onAppForegrounded()
            advanceUntilIdle()
            assertTrue(manager.sessionState.value is UserSessionState.RoleVerificationFailed)
            assertTrue(manager.currentSessionGeneration > genBeforeReloadError)

            eventJob.cancel()
        }

    @Test
    fun task74_firebaseAuth_mapsInvalidRefreshTokenAndExpiredSessionFirebaseExceptionsToSessionExpired() {
        val invalidRefresh =
            IllegalStateException("An internal error has occurred. [ INVALID_REFRESH_TOKEN ]")
        assertEquals(
            com.example.foodapp.domain.model.AuthError.SessionExpired,
            com.example.foodapp.data.repository.FirebaseAuthRepositoryImpl.mapAuthException(
                invalidRefresh,
                isReload = true,
            ),
        )
        assertEquals(
            com.example.foodapp.domain.model.AuthError.SessionExpired,
            com.example.foodapp.data.repository.FirebaseAuthRepositoryImpl.mapAuthException(
                RuntimeException("wrapped", invalidRefresh),
                isReload = false,
            ),
        )
        assertEquals(
            com.example.foodapp.domain.model.AuthError.SessionExpired,
            com.example.foodapp.data.repository.FirebaseAuthRepositoryImpl.mapAuthException(
                IllegalStateException("Server error [ TOKEN_EXPIRED ]"),
                isReload = true,
            ),
        )
        assertEquals(
            com.example.foodapp.domain.model.AuthError.SessionExpired,
            com.example.foodapp.data.repository.FirebaseAuthRepositoryImpl.mapAuthException(
                IllegalStateException("Server error [ USER_DISABLED ]"),
                isReload = false,
            ),
        )
        assertEquals(
            com.example.foodapp.domain.model.AuthError.SessionExpired,
            com.example.foodapp.data.repository.FirebaseAuthRepositoryImpl.mapAuthException(
                IllegalStateException("Server error [ USER_NOT_FOUND ]"),
                isReload = true,
            ),
        )
        assertEquals(
            com.example.foodapp.domain.model.AuthError.Unknown,
            com.example.foodapp.data.repository.FirebaseAuthRepositoryImpl.mapAuthException(
                IllegalStateException("Unrelated internal error"),
                isReload = true,
            ),
        )
    }
}
