package com.example.foodapp.domain.usecase

import com.example.foodapp.domain.model.CartOwner
import com.example.foodapp.domain.model.Category
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.Food
import com.example.foodapp.domain.model.OrderCreateTransactionResult
import com.example.foodapp.domain.model.OrderErrorCode
import com.example.foodapp.domain.model.PaymentMethod
import com.example.foodapp.domain.model.PaymentStatus
import com.example.foodapp.domain.model.PendingCheckout
import com.example.foodapp.domain.model.PendingCheckoutState
import com.example.foodapp.domain.model.ServerOrderLookupResult
import com.example.foodapp.domain.model.StoreSettings
import com.example.foodapp.domain.model.UserAddress
import com.example.foodapp.domain.model.UserRole
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.session.UserSessionManager
import com.example.foodapp.testutil.FakeAuthRepository
import com.example.foodapp.testutil.FakeCartRepository
import com.example.foodapp.testutil.FakeFoodRepository
import com.example.foodapp.testutil.FakeOrderRepository
import com.example.foodapp.testutil.FakeUserRepository
import java.util.Calendar
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CheckoutCoordinatorTest {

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
        cal.set(2026, Calendar.DECEMBER, 18, 12, 0, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    private fun createEnv(
        scope: kotlinx.coroutines.CoroutineScope,
        gateway: suspend (PendingCheckout, String) -> CheckoutSubmitOutcome.Online = { _, _ ->
            error("Unexpected online payment")
        },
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
                "11111111-1111-4111-8111-111111111111",
                "22222222-2222-4222-8222-222222222222",
                "33333333-3333-4333-8333-333333333333",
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

    private data class TestEnv(
        val authRepo: FakeAuthRepository,
        val userRepo: FakeUserRepository,
        val cartRepo: FakeCartRepository,
        val foodRepo: FakeFoodRepository,
        val orderRepo: FakeOrderRepository,
        val sessionManager: UserSessionManager,
        val coordinator: CheckoutCoordinator,
    )

    private suspend fun TestEnv.loginCustomer(uid: String, email: String) {
        userRepo.rolesByUid[uid] = UserRole.CUSTOMER
        authRepo.seedAccount(email = email, password = "password123", uid = uid)
        sessionManager.signIn(email, "password123")
    }

    @Test
    fun onlineCheckoutWaitsForVerifiedOrderAndNeverSubmitsCod() = runTest {
        lateinit var sent: PendingCheckout
        val env =
            createEnv(backgroundScope) { pending, _ ->
                sent = pending
                CheckoutSubmitOutcome.Online("WAITING")
            }
        env.loginCustomer("uid-a", "a@example.com")
        advanceUntilIdle()
        val owner = CartOwner.Account("uid-a")
        env.cartRepo.addItem(owner, food1, 2, "")
        val request =
            CheckoutSubmitRequest(
                CheckoutSessionContext("uid-a", env.sessionManager.currentSessionGeneration),
                "online-1",
                address,
                "",
                null,
                PaymentMethod.ZALOPAY,
            )
        assertTrue(env.coordinator.placeOrder(request) is CheckoutSubmitOutcome.Online)
        assertEquals(PaymentMethod.ZALOPAY, sent.paymentMethod)
        assertEquals(1, env.cartRepo.getCartSnapshot(owner).size)
        assertTrue(
            env.coordinator.cancelUncreatedPendingCheckout()
                is CheckoutCancelOutcome.CannotVerifyServer
        )
        val id = sent.orderId
        assertTrue(env.coordinator.recoverPendingCheckout() is CheckoutSubmitOutcome.Online)
        assertEquals(id, sent.orderId)
        env.orderRepo.seedServerOrder(
            env.orderRepo
                .createOrderFromPending(sent)
                .copy(paymentStatus = PaymentStatus.PAID, paidAt = noonVietnamMillis())
        )
        assertEquals(CheckoutSubmitOutcome.Success(id), env.coordinator.recoverPendingCheckout())
        assertTrue(env.cartRepo.getCartSnapshot(owner).isEmpty())
        assertEquals(0, env.orderRepo.submitCallCount.get())
    }

    @Test
    fun tc09_concurrentDoubleClickCreatesOnlySingleOrderAndSingleEvent() = runTest {
        val env = createEnv(backgroundScope)
        env.loginCustomer("uid-a", "a@example.com")
        advanceUntilIdle()
        val ownerA = CartOwner.Account("uid-a")
        env.cartRepo.addItem(ownerA, food1, 2, "Ít cay")

        val gate = CompletableDeferred<Unit>()
        env.orderRepo.customSubmitHandler = { pending ->
            gate.await()
            val created = env.orderRepo.createOrderFromPending(pending)
            env.orderRepo.seedServerOrder(created)
            OrderCreateTransactionResult.Created(created)
        }

        val first = async { env.coordinator.placeOrder(address, "Nhanh giúp mình", null) }
        val second = async { env.coordinator.placeOrder(address, "Nhanh giúp mình", null) }
        advanceUntilIdle()
        gate.complete(Unit)

        val r1 = first.await()
        val r2 = second.await()
        assertTrue(r1 is CheckoutSubmitOutcome.Success)
        assertEquals(
            "11111111-1111-4111-8111-111111111111",
            (r1 as CheckoutSubmitOutcome.Success).orderId,
        )
        // Single-flight coalescing returns the same single orderId without queuing a second submit
        assertEquals(r1, r2)
        assertEquals(1, env.orderRepo.submitCallCount.get())
        assertEquals(1, env.orderRepo.allServerOrders().size)
        assertEquals(1, env.orderRepo.allServerOrders().single().statusHistory.size)
        assertTrue(env.cartRepo.getCartSnapshot(ownerA).isEmpty())
    }

    @Test
    fun tc10_lostResponseAfterServerCommitRecoversWithoutDuplicateAndPreservesAddedItems() =
        runTest {
            val env = createEnv(backgroundScope)
            env.loginCustomer("uid-a", "a@example.com")
            advanceUntilIdle()
            val ownerA = CartOwner.Account("uid-a")
            env.cartRepo.addItem(ownerA, food1, 2, "")

            // Server commits order, but client loses response (Timeout)
            env.orderRepo.customSubmitHandler = { pending ->
                val created = env.orderRepo.createOrderFromPending(pending)
                env.orderRepo.seedServerOrder(created)
                OrderCreateTransactionResult.Uncertain(OrderErrorCode.TIMEOUT)
            }

            val first = env.coordinator.placeOrder(address, "", null)
            assertTrue(first is CheckoutSubmitOutcome.VerificationPending)
            val orderId = (first as CheckoutSubmitOutcome.VerificationPending).orderId

            // While waiting for recovery, customer adds 3 more of food1 (qty 2 -> 5) and a brand
            // new food2
            env.cartRepo.addItem(ownerA, food1, 3, "")
            env.cartRepo.addItem(ownerA, food2, 1, "Thêm phô mai")

            // Recover: server confirms existing order, deducts ONLY ordered 2 of food1, keeps 3 of
            // food1 + 1 of food2!
            env.orderRepo.customSubmitHandler = null
            val recovered = env.coordinator.recoverPendingCheckout()
            assertEquals(CheckoutSubmitOutcome.Success(orderId), recovered)
            assertEquals(1, env.orderRepo.submitCallCount.get()) // NEVER re-submitted!
            assertEquals(1, env.orderRepo.allServerOrders().size)

            val remainingCart = env.cartRepo.getCartSnapshot(ownerA)
            assertEquals(2, remainingCart.size)
            assertEquals(3, remainingCart.first { it.foodId == food1.id }.quantity)
            assertEquals(1, remainingCart.first { it.foodId == food2.id }.quantity)
        }

    @Test
    fun tc10_roomFailureAfterServerCommitTransitionsToLocalCleanupAndNeverResubmitsFirebase() =
        runTest {
            val env = createEnv(backgroundScope)
            env.loginCustomer("uid-a", "a@example.com")
            advanceUntilIdle()
            val ownerA = CartOwner.Account("uid-a")
            env.cartRepo.addItem(ownerA, food1, 2, "")

            env.orderRepo.failNextFinalizeWith = IllegalStateException("Disk full")
            val first = env.coordinator.placeOrder(address, "", null)
            assertTrue(first is CheckoutSubmitOutcome.LocalCleanupPending)
            val orderId = (first as CheckoutSubmitOutcome.LocalCleanupPending).orderId
            assertEquals(
                PendingCheckoutState.CONFIRMED_PENDING_LOCAL_CLEANUP,
                env.orderRepo.getPendingDirectly(orderId)?.state,
            )
            assertEquals(1, env.orderRepo.submitCallCount.get())

            // Retry recovery -> MUST NOT call Firebase submit or verify, ONLY finish Room deduction
            val retry = env.coordinator.recoverPendingCheckout()
            assertEquals(CheckoutSubmitOutcome.Success(orderId), retry)
            assertEquals(1, env.orderRepo.submitCallCount.get())
            assertEquals(0, env.orderRepo.verifyCallCount.get())
            assertTrue(env.cartRepo.getCartSnapshot(ownerA).isEmpty())
        }

    @Test
    fun tc10_tc22_uncertainLookupNeverResends_andConfirmedNotFoundRequotesWithSameOrderId() =
        runTest {
            val env = createEnv(backgroundScope)
            env.loginCustomer("uid-a", "a@example.com")
            advanceUntilIdle()
            val ownerA = CartOwner.Account("uid-a")
            env.cartRepo.addItem(ownerA, food1, 1, "")

            // Offline before first submit -> PendingCheckout saved, nothing on server
            env.orderRepo.isServerOnline = false
            val first = env.coordinator.placeOrder(address, "", null)
            val orderId = (first as CheckoutSubmitOutcome.VerificationPending).orderId

            // PermissionDenied on lookup MUST NOT be treated as NotFound
            env.orderRepo.customVerifyHandler = {
                ServerOrderLookupResult.Uncertain(OrderErrorCode.PERMISSION_DENIED)
            }
            val denied = env.coordinator.recoverPendingCheckout()
            assertEquals(
                CheckoutSubmitOutcome.VerificationPending(
                    orderId,
                    OrderErrorCode.PERMISSION_DENIED,
                ),
                denied,
            )
            assertEquals(1, env.orderRepo.submitCallCount.get()) // Did not resend

            // Now server online, ConfirmedNotFound, AND food1 price increased 89k -> 99k
            env.orderRepo.customVerifyHandler = null
            env.orderRepo.isServerOnline = true
            env.foodRepo.emitFoods(
                DataStreamState.Success(listOf(food1.copy(priceVnd = 99_000L), food2))
            )

            val requote = env.coordinator.recoverPendingCheckout()
            assertTrue(requote is CheckoutSubmitOutcome.RecoveryQuoteChanged)
            val changed = requote as CheckoutSubmitOutcome.RecoveryQuoteChanged
            assertEquals(orderId, changed.orderId)
            assertEquals(114_000L, changed.newQuote.totalAmountVnd)

            // Customer confirms new quote -> resends with the EXACT SAME orderId!
            val resent = env.coordinator.recoverPendingCheckout(acceptedNewQuote = changed.newQuote)
            assertEquals(CheckoutSubmitOutcome.Success(orderId), resent)
            assertEquals(1, env.orderRepo.allServerOrders().size)
            val created = env.orderRepo.allServerOrders().single()
            assertEquals(orderId, created.orderId)
            assertEquals(99_000L, created.subtotalVnd)
            assertEquals(114_000L, created.totalAmountVnd)
        }

    @Test
    fun accountSwitchAtoBtoAIsolatesPendingCheckoutAndNeverLeaksOrWritesWrongAccount() = runTest {
        val env = createEnv(backgroundScope)
        env.loginCustomer("uid-a", "a@example.com")
        advanceUntilIdle()
        val ownerA = CartOwner.Account("uid-a")
        env.cartRepo.addItem(ownerA, food1, 1, "Của A")

        val gate = CompletableDeferred<Unit>()
        env.orderRepo.customSubmitHandler = { pending ->
            gate.await()
            val created = env.orderRepo.createOrderFromPending(pending)
            env.orderRepo.seedServerOrder(created)
            OrderCreateTransactionResult.Created(created)
        }

        val submitA = async { env.coordinator.placeOrder(address, "Note A", null) }
        advanceUntilIdle()

        // Switch from A -> B while A's order is in flight!
        env.sessionManager.signOut()
        advanceUntilIdle()
        env.loginCustomer("uid-b", "b@example.com")
        advanceUntilIdle()
        assertTrue(env.sessionManager.sessionState.value is UserSessionState.Customer)
        assertEquals(
            "uid-b",
            (env.sessionManager.sessionState.value as UserSessionState.Customer).user.uid,
        )

        // Release A's Firebase callback after B is active
        gate.complete(Unit)
        val outcomeA = submitA.await()
        assertEquals(CheckoutSubmitOutcome.SessionChanged, outcomeA)

        // B places their own order cleanly with a separate UUID
        env.orderRepo.customSubmitHandler = null
        val ownerB = CartOwner.Account("uid-b")
        env.cartRepo.addItem(ownerB, food2, 1, "Của B")
        val outcomeB = env.coordinator.placeOrder(address, "Note B", null)
        assertEquals(
            CheckoutSubmitOutcome.Success("22222222-2222-4222-8222-222222222222"),
            outcomeB,
        )
        assertTrue(env.cartRepo.getCartSnapshot(ownerB).isEmpty())
        // A's cart was NOT touched while B was active
        assertEquals(1, env.cartRepo.getCartSnapshot(ownerA).size)

        // Switch back to A -> A recovers CONFIRMED_PENDING_LOCAL_CLEANUP and deducts A's cart once
        env.sessionManager.signOut()
        advanceUntilIdle()
        env.loginCustomer("uid-a", "a@example.com")
        advanceUntilIdle()
        val recoveredA = env.coordinator.recoverPendingCheckout()
        assertEquals(
            CheckoutSubmitOutcome.Success("11111111-1111-4111-8111-111111111111"),
            recoveredA,
        )
        assertTrue(env.cartRepo.getCartSnapshot(ownerA).isEmpty())
        assertEquals(2, env.orderRepo.allServerOrders().size)
    }

    @Test
    fun cancelUncreatedRefusesToCancelWhenServerActuallyCommittedOrder() = runTest {
        val env = createEnv(backgroundScope)
        env.loginCustomer("uid-a", "a@example.com")
        advanceUntilIdle()
        env.cartRepo.addItem(CartOwner.Account("uid-a"), food1, 1, "")

        env.orderRepo.customSubmitHandler = { pending ->
            val created = env.orderRepo.createOrderFromPending(pending)
            env.orderRepo.seedServerOrder(created)
            OrderCreateTransactionResult.Uncertain(OrderErrorCode.TIMEOUT)
        }
        val first = env.coordinator.placeOrder(address, "", null)
        val orderId = (first as CheckoutSubmitOutcome.VerificationPending).orderId

        val cancelOutcome = env.coordinator.cancelUncreatedPendingCheckout()
        assertEquals(CheckoutCancelOutcome.ActuallyConfirmed(orderId), cancelOutcome)
        assertEquals(
            PendingCheckoutState.COMPLETED,
            env.orderRepo.getPendingDirectly(orderId)?.state,
        )
    }
}
