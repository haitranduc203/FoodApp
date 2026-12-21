package com.example.foodapp.domain.usecase

import com.example.foodapp.domain.model.AuthResult
import com.example.foodapp.domain.model.CartOwner
import com.example.foodapp.domain.model.Category
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.Food
import com.example.foodapp.domain.model.OrderCreateTransactionResult
import com.example.foodapp.domain.model.OrderErrorCode
import com.example.foodapp.domain.model.PendingCheckoutState
import com.example.foodapp.domain.model.ServerCancellationTombstoneResult
import com.example.foodapp.domain.model.StoreSettings
import com.example.foodapp.domain.model.UserAddress
import com.example.foodapp.domain.model.UserRole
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Official Task 6.2 JVM regression suite covering:
 * - P2-01: Per-session flight registration prevents duplicate orders across account switches (A ->
 *   B, A -> logout -> A) even with distinct requestIds.
 * - P2-02: Zero deadlock / wait cycle when multiple callers queue behind another session's mutex,
 *   and clean deferred wakeup + map cleanup on owner cancellation.
 * - P2-03: Atomic server-side cancellation tombstone prevents delayed commit after cancellation,
 *   detects late-commit-before-tombstone races, fails closed when offline, and allows direct cancel
 *   for never-dispatched PREPARED checkouts.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class Task62CheckoutConcurrencyRegressionTest {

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

    private data class Env(
        val authRepo: FakeAuthRepository,
        val userRepo: FakeUserRepository,
        val cartRepo: FakeCartRepository,
        val foodRepo: FakeFoodRepository,
        val orderRepo: FakeOrderRepository,
        val sessionManager: UserSessionManager,
        val coordinator: CheckoutCoordinator,
    )

    private fun createEnv(scope: kotlinx.coroutines.CoroutineScope): Env {
        val authRepo = FakeAuthRepository()
        val userRepo = FakeUserRepository()
        val cartRepo = FakeCartRepository()
        val foodRepo =
            FakeFoodRepository().apply {
                emitCategories(DataStreamState.Success(listOf(category)))
                emitFoods(DataStreamState.Success(listOf(food1)))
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
                "44444444-4444-4444-8444-444444444444",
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
            )
        return Env(authRepo, userRepo, cartRepo, foodRepo, orderRepo, sessionManager, coordinator)
    }

    private suspend fun Env.loginCustomer(uid: String, email: String) {
        userRepo.rolesByUid[uid] = UserRole.CUSTOMER
        authRepo.seedAccount(email = email, password = "password123", uid = uid)
        assertEquals(
            AuthResult.Success(UserRole.CUSTOMER),
            sessionManager.signIn(email, "password123"),
        )
    }

    private suspend fun Env.buildQuote(owner: CartOwner.Account): CheckoutQuote =
        (ValidateCheckoutUseCase()(
                CheckoutValidationInput(
                    sessionState = sessionManager.sessionState.value,
                    cartItems = cartRepo.getCartSnapshot(owner),
                    categoriesState = foodRepo.categoriesState.value,
                    foodsState = foodRepo.foodsState.value,
                    menuSyncState = foodRepo.menuSyncState.value,
                    storeSettingsState = foodRepo.storeSettingsState.value,
                    estimatedServerNowMillis = noonVietnamMillis(),
                    selectedAddress = address,
                )
            )
                as CheckoutValidationResult.Ready)
            .quote

    @Test
    fun p201_duplicateAfterSwitchWithDifferentRequestIds_createsSingleOrderAndPreservesNewQty() =
        runTest {
            val env = createEnv(backgroundScope)
            env.loginCustomer("uid-a", "a@example.com")
            val ownerA = CartOwner.Account("uid-a")
            val ownerB = CartOwner.Account("uid-b")
            env.cartRepo.addItem(ownerA, food1, 2, "")

            val gateA = CompletableDeferred<Unit>()
            val gateB = CompletableDeferred<Unit>()
            var submits = 0
            env.orderRepo.customSubmitHandler = { pending ->
                if (++submits == 1) gateA.await() else gateB.await()
                val order = env.orderRepo.createOrderFromPending(pending)
                env.orderRepo.seedServerOrder(order)
                OrderCreateTransactionResult.Created(order)
            }

            val reqA = async { env.coordinator.placeOrder(address, "A", null, "req-a") }
            advanceUntilIdle()

            env.sessionManager.signOut()
            env.loginCustomer("uid-b", "b@example.com")
            env.cartRepo.addItem(ownerB, food1, 2, "")
            val quoteB = env.buildQuote(ownerB)

            val b1 = async { env.coordinator.placeOrder(address, "B", quoteB, "req-b1") }
            advanceUntilIdle()
            val b2 = async { env.coordinator.placeOrder(address, "B", quoteB, "req-b2") }
            advanceUntilIdle()

            gateA.complete(Unit)
            advanceUntilIdle()
            // Customer adds 2 more units while B1 is submitting
            env.cartRepo.addItem(ownerB, food1, 2, "")
            gateB.complete(Unit)
            advanceUntilIdle()

            assertTrue(reqA.isCompleted)
            assertTrue(b1.isCompleted)
            assertTrue(b2.isCompleted)
            val res1 = b1.await()
            val res2 = b2.await()
            assertTrue(res1 is CheckoutSubmitOutcome.Success)
            assertEquals(res1, res2)
            assertEquals(2, submits)
            assertEquals(2, env.cartRepo.getCartSnapshot(ownerB).sumOf { it.quantity })

            // Subsequent sequential order for the remaining 2 items MUST still succeed cleanly
            val quoteBNext = env.buildQuote(ownerB)
            val b3 = env.coordinator.placeOrder(address, "B", quoteBNext, "req-b3")
            assertTrue(b3 is CheckoutSubmitOutcome.Success)
            assertEquals(3, submits)
            assertEquals(0, env.cartRepo.getCartSnapshot(ownerB).sumOf { it.quantity })
        }

    @Test
    fun p202_queueWaitCycleAndOwnerCancellation_neverDeadlocksAndCleansUpFlight() = runTest {
        val env = createEnv(backgroundScope)
        env.loginCustomer("uid-a", "a@example.com")
        val ownerA = CartOwner.Account("uid-a")
        val ownerB = CartOwner.Account("uid-b")
        env.cartRepo.addItem(ownerA, food1, 2, "")

        val gateA = CompletableDeferred<Unit>()
        val gateB = CompletableDeferred<Unit>()
        var submits = 0
        env.orderRepo.customSubmitHandler = { pending ->
            if (++submits == 1) gateA.await() else gateB.await()
            val order = env.orderRepo.createOrderFromPending(pending)
            env.orderRepo.seedServerOrder(order)
            OrderCreateTransactionResult.Created(order)
        }

        val reqA = async { env.coordinator.placeOrder(address, "A", null, "req-a") }
        advanceUntilIdle()

        env.sessionManager.signOut()
        env.loginCustomer("uid-b", "b@example.com")
        env.cartRepo.addItem(ownerB, food1, 2, "")
        val quoteB = env.buildQuote(ownerB)

        val b1 = async { env.coordinator.placeOrder(address, "B", quoteB, "req-b1") }
        advanceUntilIdle()
        // Release A right before B2 joins — previously triggered mutex/deferred wait cycle
        gateA.complete(Unit)
        val b2 = async { env.coordinator.placeOrder(address, "B", quoteB, "req-b2") }
        advanceUntilIdle()
        gateB.complete(Unit)
        advanceUntilIdle()

        assertTrue(reqA.isCompleted)
        assertTrue(b1.isCompleted)
        assertTrue(b2.isCompleted)
        assertEquals(b1.await(), b2.await())
        assertEquals(2, submits)

        // Now verify owner cancellation wakes joiner and removes stale flight cleanly
        env.cartRepo.addItem(ownerB, food1, 2, "")
        val quoteB2 = env.buildQuote(ownerB)
        val blockNext = CompletableDeferred<Unit>()
        env.orderRepo.customSubmitHandler = { pending ->
            blockNext.await()
            val order = env.orderRepo.createOrderFromPending(pending)
            env.orderRepo.seedServerOrder(order)
            OrderCreateTransactionResult.Created(order)
        }
        val ownerJob = async { env.coordinator.placeOrder(address, "CancelTest", quoteB2, "c1") }
        advanceUntilIdle()
        val joinerJob = async { env.coordinator.placeOrder(address, "CancelTest", quoteB2, "c2") }
        advanceUntilIdle()

        ownerJob.cancel()
        advanceUntilIdle()
        assertTrue("Joiner must wake up when owner is cancelled", joinerJob.isCompleted)
        assertEquals(CheckoutSubmitOutcome.SubmissionAlreadyInProgress, joinerJob.await())
    }

    @Test
    fun p203_tombstoneBlocksDelayedCommit_andDetectsLateCommitBeforeTombstone_andFailsClosedOffline() =
        runTest {
            val env = createEnv(backgroundScope)
            env.loginCustomer("uid-a", "a@example.com")
            val ownerA = CartOwner.Account("uid-a")
            env.cartRepo.addItem(ownerA, food1, 2, "Ít cay")

            // 1. Delayed transport returns TIMEOUT; user cancels -> tombstone written -> late
            // commit
            //    MUST be rejected (server has 0 orders, cart intact, pending cleared).
            val delayedGate = CompletableDeferred<Unit>()
            var latePending: com.example.foodapp.domain.model.PendingCheckout? = null
            env.orderRepo.customSubmitHandler = { pending ->
                latePending = pending
                OrderCreateTransactionResult.Uncertain(
                    code = OrderErrorCode.TIMEOUT,
                    detail = "Delayed transport timeout",
                )
            }
            val first = env.coordinator.placeOrder(address, "late", null, "req-late-1")
            assertTrue(first is CheckoutSubmitOutcome.VerificationPending)
            val orderId1 = (first as CheckoutSubmitOutcome.VerificationPending).orderId

            val cancel1 = env.coordinator.cancelUncreatedPendingCheckout(orderId1)
            assertEquals(CheckoutCancelOutcome.Cancelled(orderId1), cancel1)
            assertTrue(env.orderRepo.cancellationTombstones.containsKey("uid-a/$orderId1"))

            // Delayed transport now tries to submit through the real repo rules (tombstone check)
            env.orderRepo.customSubmitHandler = null
            delayedGate.complete(Unit)
            val lateSubmitResult = env.orderRepo.submitOrderTransaction(checkNotNull(latePending))
            assertTrue(lateSubmitResult is OrderCreateTransactionResult.Uncertain)
            assertEquals(
                OrderErrorCode.PERMISSION_DENIED,
                (lateSubmitResult as OrderCreateTransactionResult.Uncertain).code,
            )
            assertTrue(env.orderRepo.allServerOrders().isEmpty())
            assertEquals(2, env.cartRepo.getCartSnapshot(ownerA).sumOf { it.quantity })

            // 2. Offline when trying to cancel VERIFICATION_REQUIRED -> MUST fail closed
            env.orderRepo.customSubmitHandler = { _ ->
                OrderCreateTransactionResult.Uncertain(OrderErrorCode.TIMEOUT)
            }
            val second = env.coordinator.placeOrder(address, "offline-cancel", null, "req-late-2")
            assertTrue(second is CheckoutSubmitOutcome.VerificationPending)
            val orderId2 = (second as CheckoutSubmitOutcome.VerificationPending).orderId

            env.orderRepo.customTombstoneHandler = {
                ServerCancellationTombstoneResult.Error(OrderErrorCode.NETWORK_OR_OFFLINE)
            }
            val offlineCancel = env.coordinator.cancelUncreatedPendingCheckout(orderId2)
            assertTrue(offlineCancel is CheckoutCancelOutcome.CannotVerifyServer)
            val stillActive =
                (env.orderRepo.getActivePendingCheckout("uid-a")
                        as com.example.foodapp.domain.model.PendingCheckoutStorageResult.Success)
                    .value
            assertNotNull("Pending must stay active when tombstone fails", stillActive)
            assertEquals(orderId2, stillActive!!.orderId)

            // 3. Race won by delayed commit right before tombstone -> tombstone returns
            //    RejectedOrderMayExist -> coordinator re-verifies server and returns
            //    ActuallyConfirmed, deducting cart cleanly once!
            env.orderRepo.customTombstoneHandler = { pending ->
                val created = env.orderRepo.createOrderFromPending(pending)
                env.orderRepo.seedServerOrder(created)
                ServerCancellationTombstoneResult.RejectedOrderMayExist
            }
            val raceCancel = env.coordinator.cancelUncreatedPendingCheckout(orderId2)
            assertEquals(CheckoutCancelOutcome.ActuallyConfirmed(orderId2), raceCancel)
            assertEquals(0, env.cartRepo.getCartSnapshot(ownerA).sumOf { it.quantity })
            val clearedActive =
                (env.orderRepo.getActivePendingCheckout("uid-a")
                        as com.example.foodapp.domain.model.PendingCheckoutStorageResult.Success)
                    .value
            assertNull(clearedActive)
            assertFalse(env.orderRepo.cancellationTombstones.containsKey("uid-a/$orderId2"))
        }

    @Test
    fun task63_p201_repriceInterruptedSubmitting_neverRegressesToPrepared_andTombstoneBlocksPreRepriceLateCommit() =
        runTest {
            val env = createEnv(backgroundScope)
            env.loginCustomer("uid-a", "a@example.com")
            val ownerA = CartOwner.Account("uid-a")
            env.cartRepo.addItem(ownerA, food1, 2, "Ít cay")

            // 1. Initial submit times out with pre-reprice snapshot (89k x 2 = 178k)
            var preRepricePending: com.example.foodapp.domain.model.PendingCheckout? = null
            env.orderRepo.customSubmitHandler = { pending ->
                preRepricePending = pending
                OrderCreateTransactionResult.Uncertain(OrderErrorCode.TIMEOUT)
            }
            val first = env.coordinator.placeOrder(address, "reprice-1", null, "req-reprice-1")
            assertTrue(first is CheckoutSubmitOutcome.VerificationPending)
            val orderId = (first as CheckoutSubmitOutcome.VerificationPending).orderId

            // 2. Price changes 89k -> 91k, user confirms new quote, then SUBMITTING state update
            //    fails with RoomStorageError -> state MUST stay VERIFICATION_REQUIRED (NEVER
            //    PREPARED) and cancel MUST write tombstone blocking the delayed pre-reprice commit.
            env.foodRepo.emitFoods(DataStreamState.Success(listOf(food1.copy(priceVnd = 91_000L))))
            val quoteChanged = env.coordinator.recoverPendingCheckout(expectedOrderId = orderId)
            assertTrue(quoteChanged is CheckoutSubmitOutcome.RecoveryQuoteChanged)
            val newQuote = (quoteChanged as CheckoutSubmitOutcome.RecoveryQuoteChanged).newQuote

            val faultRepo =
                object : com.example.foodapp.domain.repository.OrderRepository by env.orderRepo {
                    override suspend fun updatePendingCheckoutState(
                        uid: String,
                        orderId: String,
                        newState: PendingCheckoutState,
                        lastErrorCode: String?,
                    ): com.example.foodapp.domain.model.PendingCheckoutStorageResult<Unit> {
                        if (newState == PendingCheckoutState.SUBMITTING) {
                            return com.example.foodapp.domain.model.PendingCheckoutStorageResult
                                .StorageError(IllegalStateException("Simulated SUBMITTING fault"))
                        }
                        return env.orderRepo.updatePendingCheckoutState(
                            uid,
                            orderId,
                            newState,
                            lastErrorCode,
                        )
                    }
                }
            val faultCoordinator =
                CheckoutCoordinator(
                    orderRepository = faultRepo,
                    cartRepository = env.cartRepo,
                    foodRepository = env.foodRepo,
                    userSessionManager = env.sessionManager,
                    validateCheckoutUseCase = ValidateCheckoutUseCase(),
                    orderIdGenerator = { "99999999-9999-4999-8999-999999999999" },
                    clockMillis = ::noonVietnamMillis,
                )
            val interrupted = faultCoordinator.recoverPendingCheckout(newQuote, orderId)
            assertEquals(CheckoutSubmitOutcome.RoomStorageError, interrupted)
            val persisted = env.orderRepo.getPendingDirectly(orderId)
            assertNotNull(persisted)
            assertEquals(PendingCheckoutState.VERIFICATION_REQUIRED, persisted!!.state)

            // Cancel writes tombstone even after interrupted reprice -> delayed pre-reprice submit
            // MUST be rejected and server has 0 orders!
            val cancelled = env.coordinator.cancelUncreatedPendingCheckout(orderId)
            assertEquals(CheckoutCancelOutcome.Cancelled(orderId), cancelled)
            assertTrue(env.orderRepo.cancellationTombstones.containsKey("uid-a/$orderId"))

            env.orderRepo.customSubmitHandler = null
            val lateResult = env.orderRepo.submitOrderTransaction(checkNotNull(preRepricePending))
            assertTrue(
                lateResult is OrderCreateTransactionResult.Uncertain &&
                    lateResult.code == OrderErrorCode.PERMISSION_DENIED
            )
            assertTrue(env.orderRepo.allServerOrders().isEmpty())
            assertEquals(2, env.cartRepo.getCartSnapshot(ownerA).sumOf { it.quantity })

            // 3. Task 6.4: If delayed pre-reprice commit (178k) ALREADY landed on server BEFORE
            //    cancel while local pending holds repriced snapshot (182k), historical snapshot
            //    matching MUST recognize the confirmed 178k quote, return ActuallyConfirmed,
            //    deduct cart once, clear active pending, and unlock checkout cleanly!
            env.foodRepo.emitFoods(DataStreamState.Success(listOf(food1)))
            var oldPending2: com.example.foodapp.domain.model.PendingCheckout? = null
            env.orderRepo.customSubmitHandler = { pending ->
                oldPending2 = pending
                OrderCreateTransactionResult.Uncertain(OrderErrorCode.TIMEOUT)
            }
            val second = env.coordinator.placeOrder(address, "reprice-2", null, "req-reprice-2")
            val orderId2 = (second as CheckoutSubmitOutcome.VerificationPending).orderId
            env.foodRepo.emitFoods(DataStreamState.Success(listOf(food1.copy(priceVnd = 91_000L))))
            val changed2 =
                env.coordinator.recoverPendingCheckout(expectedOrderId = orderId2)
                    as CheckoutSubmitOutcome.RecoveryQuoteChanged
            assertEquals(
                CheckoutSubmitOutcome.RoomStorageError,
                faultCoordinator.recoverPendingCheckout(changed2.newQuote, orderId2),
            )
            // Old pre-reprice order lands on server before cancel
            env.orderRepo.seedServerOrder(
                env.orderRepo.createOrderFromPending(checkNotNull(oldPending2))
            )
            val recoveredCancel = env.coordinator.cancelUncreatedPendingCheckout(orderId2)
            assertEquals(CheckoutCancelOutcome.ActuallyConfirmed(orderId2), recoveredCancel)
            assertNull(
                (env.orderRepo.getActivePendingCheckout("uid-a")
                        as com.example.foodapp.domain.model.PendingCheckoutStorageResult.Success)
                    .value
            )
            assertEquals(0, env.cartRepo.getCartSnapshot(ownerA).sumOf { it.quantity })
        }

    @Test
    fun task64_historicalQuoteWinsBeforeCancel_recoversDeductsOncePreservesNewItemsAndUnlocksNextOrder() =
        runTest {
            val env = createEnv(backgroundScope)
            env.loginCustomer("uid-a", "a@example.com")
            val ownerA = CartOwner.Account("uid-a")
            env.cartRepo.addItem(ownerA, food1, 2, "Ít cay")

            // 1. Place order for 2x 89k = 178k -> times out
            var oldPending: com.example.foodapp.domain.model.PendingCheckout? = null
            env.orderRepo.customSubmitHandler = { pending ->
                oldPending = pending
                OrderCreateTransactionResult.Uncertain(OrderErrorCode.TIMEOUT)
            }
            val first = env.coordinator.placeOrder(address, "hist-1", null, "req-hist-1")
            val orderId = (first as CheckoutSubmitOutcome.VerificationPending).orderId

            // 2. Price changes 89k -> 91k, user confirms 182k, SUBMITTING fails with
            // RoomStorageError
            env.foodRepo.emitFoods(DataStreamState.Success(listOf(food1.copy(priceVnd = 91_000L))))
            val changed =
                env.coordinator.recoverPendingCheckout(expectedOrderId = orderId)
                    as CheckoutSubmitOutcome.RecoveryQuoteChanged
            val faultRepo =
                object : com.example.foodapp.domain.repository.OrderRepository by env.orderRepo {
                    override suspend fun updatePendingCheckoutState(
                        uid: String,
                        orderId: String,
                        newState: PendingCheckoutState,
                        lastErrorCode: String?,
                    ): com.example.foodapp.domain.model.PendingCheckoutStorageResult<Unit> {
                        if (newState == PendingCheckoutState.SUBMITTING) {
                            return com.example.foodapp.domain.model.PendingCheckoutStorageResult
                                .StorageError(IllegalStateException("Simulated SUBMITTING fault"))
                        }
                        return env.orderRepo.updatePendingCheckoutState(
                            uid,
                            orderId,
                            newState,
                            lastErrorCode,
                        )
                    }
                }
            val faultCoordinator =
                CheckoutCoordinator(
                    orderRepository = faultRepo,
                    cartRepository = env.cartRepo,
                    foodRepository = env.foodRepo,
                    userSessionManager = env.sessionManager,
                    validateCheckoutUseCase = ValidateCheckoutUseCase(),
                    orderIdGenerator = { "88888888-8888-4888-8888-888888888888" },
                    clockMillis = ::noonVietnamMillis,
                )
            assertEquals(
                CheckoutSubmitOutcome.RoomStorageError,
                faultCoordinator.recoverPendingCheckout(changed.newQuote, orderId),
            )

            // 3. Customer adds 1 more unit to cart (total 3 in cart) before old 178k order commits
            env.cartRepo.addItem(ownerA, food1.copy(priceVnd = 91_000L), 1, "Ít cay")
            assertEquals(3, env.cartRepo.getCartSnapshot(ownerA).sumOf { it.quantity })

            // Old 178k order commits on server BEFORE cancel
            env.orderRepo.seedServerOrder(
                env.orderRepo.createOrderFromPending(checkNotNull(oldPending))
            )

            // 4. Cancel detects historical confirmed match -> ActuallyConfirmed, deducts ONLY 2
            //    (preserves newly added 1), clears pending, and second finalize is idempotent!
            val cancelOutcome = env.coordinator.cancelUncreatedPendingCheckout(orderId)
            assertEquals(CheckoutCancelOutcome.ActuallyConfirmed(orderId), cancelOutcome)
            assertEquals(1, env.cartRepo.getCartSnapshot(ownerA).sumOf { it.quantity })
            assertNull(
                (env.orderRepo.getActivePendingCheckout("uid-a")
                        as com.example.foodapp.domain.model.PendingCheckoutStorageResult.Success)
                    .value
            )
            val secondFinalize =
                env.orderRepo.completePendingCheckoutAndDeductCart("uid-a", orderId)
            assertEquals(
                com.example.foodapp.domain.model.PendingCheckoutFinalizeResult.AlreadyCompleted(
                    orderId
                ),
                secondFinalize,
            )
            assertEquals(1, env.cartRepo.getCartSnapshot(ownerA).sumOf { it.quantity })

            // 5. Checkout is unlocked: placing a fresh order for the remaining 1 item succeeds!
            env.orderRepo.customSubmitHandler = null
            val nextOrder =
                env.coordinator.placeOrder(address, "next-after-hist", null, "req-hist-2")
            assertTrue(
                "Expected fresh order to succeed after historical recovery, got $nextOrder",
                nextOrder is CheckoutSubmitOutcome.Success,
            )
            assertEquals(0, env.cartRepo.getCartSnapshot(ownerA).sumOf { it.quantity })
        }

    @Test
    fun task64_multiRepriceHistory_matchesIntermediateQuote_andRejectsUnconfirmedSameTotalOrder() =
        runTest {
            val env = createEnv(backgroundScope)
            env.loginCustomer("uid-a", "a@example.com")
            val ownerA = CartOwner.Account("uid-a")
            env.cartRepo.addItem(ownerA, food1, 2, "Ít cay")

            // Quote A: 89k x 2 = 178k (timeout)
            val submittedSnapshots =
                mutableListOf<com.example.foodapp.domain.model.PendingCheckout>()
            env.orderRepo.customSubmitHandler = { pending ->
                submittedSnapshots.add(pending)
                OrderCreateTransactionResult.Uncertain(OrderErrorCode.TIMEOUT)
            }
            val first = env.coordinator.placeOrder(address, "multi-1", null, "req-multi-1")
            val orderId = (first as CheckoutSubmitOutcome.VerificationPending).orderId

            // Reprice to Quote B: 91k x 2 = 182k (timeout)
            env.foodRepo.emitFoods(DataStreamState.Success(listOf(food1.copy(priceVnd = 91_000L))))
            val changedB =
                env.coordinator.recoverPendingCheckout(expectedOrderId = orderId)
                    as CheckoutSubmitOutcome.RecoveryQuoteChanged
            assertTrue(
                env.coordinator.recoverPendingCheckout(changedB.newQuote, orderId)
                    is CheckoutSubmitOutcome.VerificationPending
            )

            // Reprice to Quote C: 95k x 2 = 190k (timeout)
            env.foodRepo.emitFoods(DataStreamState.Success(listOf(food1.copy(priceVnd = 95_000L))))
            val changedC =
                env.coordinator.recoverPendingCheckout(expectedOrderId = orderId)
                    as CheckoutSubmitOutcome.RecoveryQuoteChanged
            assertTrue(
                env.coordinator.recoverPendingCheckout(changedC.newQuote, orderId)
                    is CheckoutSubmitOutcome.VerificationPending
            )
            assertEquals(3, submittedSnapshots.size)

            // Intermediate Quote B (182k) lands on server while local holds Quote C (190k) ->
            // recoverPendingCheckout MUST resolve Success(orderId)!
            env.orderRepo.seedServerOrder(
                env.orderRepo.createOrderFromPending(submittedSnapshots[1])
            )
            val recovered = env.coordinator.recoverPendingCheckout(expectedOrderId = orderId)
            assertTrue(
                "Expected intermediate historical quote B to recover cleanly, got $recovered",
                recovered is CheckoutSubmitOutcome.Success && recovered.orderId == orderId,
            )
            assertEquals(0, env.cartRepo.getCartSnapshot(ownerA).sumOf { it.quantity })

            // Unconfirmed server order with IDENTICAL total (190k) but tampered note MUST STILL
            // fail closed with OrderConflictMismatch!
            env.cartRepo.addItem(ownerA, food1.copy(priceVnd = 95_000L), 2, "Ít cay")
            val second = env.coordinator.placeOrder(address, "genuine-note", null, "req-multi-2")
            val orderId2 = (second as CheckoutSubmitOutcome.VerificationPending).orderId
            val pending2 = checkNotNull(env.orderRepo.getPendingDirectly(orderId2))
            val tamperedSameTotal =
                env.orderRepo.createOrderFromPending(pending2).copy(note = "tampered-note")
            env.orderRepo.seedServerOrder(tamperedSameTotal)

            assertEquals(
                CheckoutSubmitOutcome.OrderConflictMismatch(orderId2),
                env.coordinator.recoverPendingCheckout(expectedOrderId = orderId2),
            )
            assertEquals(
                CheckoutCancelOutcome.OrderConflictMismatch(orderId2),
                env.coordinator.cancelUncreatedPendingCheckout(orderId2),
            )
            assertEquals(2, env.cartRepo.getCartSnapshot(ownerA).sumOf { it.quantity })
        }
}
