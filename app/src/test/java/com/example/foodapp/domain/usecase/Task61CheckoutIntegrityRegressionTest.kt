package com.example.foodapp.domain.usecase

import androidx.lifecycle.SavedStateHandle
import com.example.foodapp.domain.model.CartOwner
import com.example.foodapp.domain.model.Category
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.Food
import com.example.foodapp.domain.model.OrderCreateTransactionResult
import com.example.foodapp.domain.model.StoreSettings
import com.example.foodapp.domain.model.UserAddress
import com.example.foodapp.domain.model.UserRole
import com.example.foodapp.domain.session.UserSessionManager
import com.example.foodapp.feature.checkout.CheckoutAddressState
import com.example.foodapp.feature.checkout.CheckoutViewModel
import com.example.foodapp.testutil.FakeAuthRepository
import com.example.foodapp.testutil.FakeCartRepository
import com.example.foodapp.testutil.FakeFoodRepository
import com.example.foodapp.testutil.FakeOrderRepository
import com.example.foodapp.testutil.FakeUserRepository
import java.util.Calendar
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class Task61CheckoutIntegrityRegressionTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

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
    private val foodSamePrice =
        food1.copy(id = "food_003", name = "Pizza Hải Sản", priceVnd = 89_000L)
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

    private val addrA =
        UserAddress(
            id = "addr_a",
            recipientName = "Nguyễn Văn A",
            phone = "0901234567",
            addressLine = "125 Nguyễn Thị Minh Khai, Quận 1",
            note = "Gọi A",
            isDefault = true,
        )

    private val addrB =
        UserAddress(
            id = "addr_b",
            recipientName = "Trần Thị B",
            phone = "0909876543",
            addressLine = "456 Lê Lợi, Quận 1",
            note = "Gọi B",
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

    private fun createEnv(scope: CoroutineScope): Env {
        val authRepo = FakeAuthRepository()
        val userRepo = FakeUserRepository()
        val cartRepo = FakeCartRepository()
        val foodRepo =
            FakeFoodRepository().apply {
                emitCategories(DataStreamState.Success(listOf(category)))
                emitFoods(DataStreamState.Success(listOf(food1, food2, foodSamePrice)))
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
        sessionManager.signIn(email, "password123")
    }

    // --- P1-01: Session Isolation ---

    @Test
    fun p101_queuedRequestFromACannotCreateOrderForB_andBSubsequentOrderUsesBAddress() = runTest {
        val env = createEnv(backgroundScope)
        env.loginCustomer("uid-a", "a@example.com")
        advanceUntilIdle()
        val ownerA = CartOwner.Account("uid-a")
        val ownerB = CartOwner.Account("uid-b")
        env.cartRepo.addItem(ownerA, food1, 2, "Ghi chú A")

        val gate = CompletableDeferred<Unit>()
        env.orderRepo.customSubmitHandler = { pending ->
            if (pending.uid == "uid-a") gate.await()
            val created = env.orderRepo.createOrderFromPending(pending)
            env.orderRepo.seedServerOrder(created)
            OrderCreateTransactionResult.Created(created)
        }

        val firstA = async { env.coordinator.placeOrder(addrA, "Note A", null) }
        val secondA = async { env.coordinator.placeOrder(addrA, "Note A", null) }
        advanceUntilIdle()

        // Switch session A -> B while A is in-flight
        env.sessionManager.signOut()
        env.loginCustomer("uid-b", "b@example.com")
        advanceUntilIdle()
        env.cartRepo.addItem(ownerB, food1, 2, "Ghi chú B")

        gate.complete(Unit)
        assertEquals(CheckoutSubmitOutcome.SessionChanged, firstA.await())
        assertEquals(CheckoutSubmitOutcome.SessionChanged, secondA.await())

        assertTrue(env.orderRepo.allServerOrders().none { it.userId == "uid-b" })
        assertEquals(2, env.cartRepo.getCartSnapshot(ownerB).sumOf { it.quantity })

        // B's own fresh order succeeds cleanly with B's address & note
        val orderB = env.coordinator.placeOrder(addrB, "Note B", null)
        assertTrue(orderB is CheckoutSubmitOutcome.Success)
        val bServerOrder = env.orderRepo.allServerOrders().single { it.userId == "uid-b" }
        assertEquals("Trần Thị B", bServerOrder.deliveryAddress.recipientName)
        assertEquals("Note B", bServerOrder.note)
    }

    @Test
    fun p101_staleRequestRejectedAfterLogoutAndReloginSameAccountA() = runTest {
        val env = createEnv(backgroundScope)
        env.loginCustomer("uid-a", "a@example.com")
        advanceUntilIdle()
        val ownerA = CartOwner.Account("uid-a")
        env.cartRepo.addItem(ownerA, food1, 2, "")

        val staleContext =
            CheckoutSessionContext(
                uid = "uid-a",
                sessionGeneration = env.sessionManager.currentSessionGeneration,
            )

        // A logs out and logs back in (same UID, newer session generation)
        env.sessionManager.signOut()
        env.loginCustomer("uid-a", "a@example.com")
        advanceUntilIdle()

        val staleResult =
            env.coordinator.placeOrder(
                CheckoutSubmitRequest(
                    session = staleContext,
                    requestId = "req-stale-gen",
                    selectedAddress = addrA,
                    orderNote = "Old session note",
                    acknowledgedQuote = null,
                )
            )
        assertEquals(CheckoutSubmitOutcome.SessionChanged, staleResult)
        assertTrue(env.orderRepo.allServerOrders().isEmpty())
    }

    @Test
    fun p101_checkoutViewModelNeverExposesAccountAAddressOrNoteToAccountB() = runTest {
        val env = createEnv(backgroundScope)
        env.userRepo.saveAddress("uid-a", addrA)
        env.userRepo.saveAddress("uid-b", addrB)
        env.loginCustomer("uid-a", "a@example.com")
        advanceUntilIdle()
        env.cartRepo.addItem(CartOwner.Account("uid-a"), food1, 1, "")
        env.cartRepo.addItem(CartOwner.Account("uid-b"), food2, 1, "")

        val vm =
            CheckoutViewModel(
                savedStateHandle = SavedStateHandle(),
                userSessionManager = env.sessionManager,
                cartRepository = env.cartRepo,
                foodRepository = env.foodRepo,
                userRepository = env.userRepo,
                orderRepository = env.orderRepo,
                validateCheckoutUseCase = ValidateCheckoutUseCase(),
                checkoutCoordinator = env.coordinator,
                clockMillis = ::noonVietnamMillis,
            )
        val collector = backgroundScope.launch { vm.uiState.collect {} }
        advanceUntilIdle()

        vm.updateOrderNote("Ghi chú riêng của A")
        advanceUntilIdle()
        val stateA = vm.uiState.first { it.addressState is CheckoutAddressState.Loaded }
        assertEquals(
            "Nguyễn Văn A",
            (stateA.addressState as CheckoutAddressState.Loaded).selectedAddress?.recipientName,
        )
        assertEquals("Ghi chú riêng của A", stateA.orderNote)

        // Switch to B -> A's note & address must never leak into B's state
        env.sessionManager.signOut()
        env.loginCustomer("uid-b", "b@example.com")
        advanceUntilIdle()

        val stateB =
            vm.uiState.first {
                val loaded = it.addressState as? CheckoutAddressState.Loaded
                loaded?.selectedAddress?.id == "addr_b" && !it.isLoading
            }
        assertEquals("", stateB.orderNote)
        assertEquals(
            "Trần Thị B",
            (stateB.addressState as CheckoutAddressState.Loaded).selectedAddress?.recipientName,
        )
        collector.cancel()
    }

    // --- P2-01: Single-Flight & Durable RequestId Idempotency ---

    @Test
    fun p201_concurrentDuplicateWithCartDeltaCreatesSingleOrderAndPreservesAddedQty() = runTest {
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

        val first = async { env.coordinator.placeOrder(addrA, "Giao nhanh", null) }
        val second = async { env.coordinator.placeOrder(addrA, "Giao nhanh", null) }
        advanceUntilIdle()

        // Add +2 more portions while first submission is in-flight
        env.cartRepo.addItem(ownerA, food1, 2, "Ít cay")
        gate.complete(Unit)

        val r1 = first.await()
        val r2 = second.await()
        assertEquals(CheckoutSubmitOutcome.Success("11111111-1111-4111-8111-111111111111"), r1)
        assertEquals(r1, r2)
        assertEquals(1, env.orderRepo.allServerOrders().size)
        assertEquals(2, env.orderRepo.allServerOrders().single().items.single().quantity)
        assertEquals(2, env.cartRepo.getCartSnapshot(ownerA).sumOf { it.quantity })
    }

    @Test
    fun p201_durableRequestIdReplayAfterCompletionNeverDuplicates_whileNewRequestIdCreatesSecondOrder() =
        runTest {
            val env = createEnv(backgroundScope)
            env.loginCustomer("uid-a", "a@example.com")
            advanceUntilIdle()
            val ownerA = CartOwner.Account("uid-a")
            env.cartRepo.addItem(ownerA, food1, 2, "")

            // 1. Place order with stable requestId = "confirm-intent-1"
            val r1 =
                env.coordinator.placeOrder(addrA, "Lần 1", null, requestId = "confirm-intent-1")
            assertEquals(CheckoutSubmitOutcome.Success("11111111-1111-4111-8111-111111111111"), r1)

            // 2. Customer adds 2 more items to cart; stale duplicate replay of "confirm-intent-1"
            // arrives AFTER completion -> MUST return original orderId and preserve the 2 new
            // items!
            env.cartRepo.addItem(ownerA, food1, 2, "")
            val replay =
                env.coordinator.placeOrder(addrA, "Lần 1", null, requestId = "confirm-intent-1")
            assertEquals(r1, replay)
            assertEquals(1, env.orderRepo.allServerOrders().size)
            assertEquals(2, env.cartRepo.getCartSnapshot(ownerA).sumOf { it.quantity })

            // 3. Brand-new legitimate confirmation with requestId = "confirm-intent-2" succeeds!
            val r2 =
                env.coordinator.placeOrder(addrA, "Lần 2", null, requestId = "confirm-intent-2")
            assertEquals(CheckoutSubmitOutcome.Success("22222222-2222-4222-8222-222222222222"), r2)
            assertEquals(2, env.orderRepo.allServerOrders().size)
            assertTrue(env.cartRepo.getCartSnapshot(ownerA).isEmpty())
        }

    @Test
    fun p201_differentConcurrentRequestSameSessionRejectedWithoutQueuingSecondOrder() = runTest {
        val env = createEnv(backgroundScope)
        env.loginCustomer("uid-a", "a@example.com")
        advanceUntilIdle()
        val ownerA = CartOwner.Account("uid-a")
        env.cartRepo.addItem(ownerA, food1, 2, "")

        val gate = CompletableDeferred<Unit>()
        env.orderRepo.customSubmitHandler = { pending ->
            gate.await()
            val created = env.orderRepo.createOrderFromPending(pending)
            env.orderRepo.seedServerOrder(created)
            OrderCreateTransactionResult.Created(created)
        }

        val first = async { env.coordinator.placeOrder(addrA, "Note 1", null, requestId = "req-1") }
        advanceUntilIdle()
        val secondDifferent = async {
            env.coordinator.placeOrder(addrA, "Note 2", null, requestId = "req-2")
        }
        advanceUntilIdle()

        assertEquals(CheckoutSubmitOutcome.SubmissionAlreadyInProgress, secondDifferent.await())
        env.cartRepo.addItem(ownerA, food1, 2, "")
        gate.complete(Unit)
        assertTrue(first.await() is CheckoutSubmitOutcome.Success)
        assertEquals(1, env.orderRepo.allServerOrders().size)
        assertEquals(2, env.cartRepo.getCartSnapshot(ownerA).sumOf { it.quantity })
    }

    // --- P2-02: Full Quote Snapshot Verification ---

    @Test
    fun p202_quantityChangeRequiresQuoteReconfirmationEvenWhenShippingUnchanged() = runTest {
        val env = createEnv(backgroundScope)
        env.loginCustomer("uid-a", "a@example.com")
        advanceUntilIdle()
        val ownerA = CartOwner.Account("uid-a")
        env.cartRepo.addItem(ownerA, food1, 2, "")

        val oldQuote =
            (ValidateCheckoutUseCase()(
                    CheckoutValidationInput(
                        sessionState = env.sessionManager.sessionState.value,
                        cartItems = env.cartRepo.getCartSnapshot(ownerA),
                        categoriesState = env.foodRepo.categoriesState.value,
                        foodsState = env.foodRepo.foodsState.value,
                        menuSyncState = env.foodRepo.menuSyncState.value,
                        storeSettingsState = env.foodRepo.storeSettingsState.value,
                        estimatedServerNowMillis = noonVietnamMillis(),
                        selectedAddress = addrA,
                    )
                )
                    as CheckoutValidationResult.Ready)
                .quote
        assertEquals(178_000L, oldQuote.totalAmountVnd)

        // Increase 2 -> 3 (both free shipping = 0)
        env.cartRepo.addItem(ownerA, food1, 1, "")
        val outcome = env.coordinator.placeOrder(addrA, "", oldQuote)
        assertTrue(
            "Expected QuoteChanged, got $outcome",
            outcome is CheckoutSubmitOutcome.QuoteChanged,
        )
        val changed = outcome as CheckoutSubmitOutcome.QuoteChanged
        assertEquals(267_000L, changed.newQuote.totalAmountVnd)
        assertTrue(changed.changes.any { it is QuoteChangeDetail.ItemQuantityChanged })
        assertTrue(changed.changes.any { it is QuoteChangeDetail.TotalChanged })
        assertTrue(env.orderRepo.allServerOrders().isEmpty())
    }

    @Test
    fun p202_itemNoteChangeOrSamePriceSwapRequiresReconfirmationEvenWithIdenticalTotal() = runTest {
        val env = createEnv(backgroundScope)
        env.loginCustomer("uid-a", "a@example.com")
        advanceUntilIdle()
        val ownerA = CartOwner.Account("uid-a")
        env.cartRepo.addItem(ownerA, food1, 1, "Ít cay")

        val initialCart = env.cartRepo.getCartSnapshot(ownerA)
        val oldQuote =
            (ValidateCheckoutUseCase()(
                    CheckoutValidationInput(
                        sessionState = env.sessionManager.sessionState.value,
                        cartItems = initialCart,
                        categoriesState = env.foodRepo.categoriesState.value,
                        foodsState = env.foodRepo.foodsState.value,
                        menuSyncState = env.foodRepo.menuSyncState.value,
                        storeSettingsState = env.foodRepo.storeSettingsState.value,
                        estimatedServerNowMillis = noonVietnamMillis(),
                        selectedAddress = addrA,
                    )
                )
                    as CheckoutValidationResult.Ready)
                .quote

        // Case A: edit note in place -> total stays 104.000 đ, MUST still require reconfirmation!
        env.cartRepo.updateItemNote(ownerA, initialCart.single().id, "Không hành")
        val noteChangedOutcome = env.coordinator.placeOrder(addrA, "", oldQuote)
        assertTrue(noteChangedOutcome is CheckoutSubmitOutcome.QuoteChanged)
        val noteChanges = (noteChangedOutcome as CheckoutSubmitOutcome.QuoteChanged).changes
        assertEquals(oldQuote.totalAmountVnd, noteChangedOutcome.newQuote.totalAmountVnd)
        assertTrue(
            "Expected note/item change detail, got $noteChanges",
            noteChanges.any {
                it is QuoteChangeDetail.ItemNoteChanged ||
                    (it is QuoteChangeDetail.ItemRemoved || it is QuoteChangeDetail.ItemAdded)
            },
        )
        assertTrue(env.orderRepo.allServerOrders().isEmpty())

        // Case B: swap food1 (89k) for foodSamePrice (89k) -> total stays 104.000 đ, MUST require
        // reconfirmation!
        val currentId = env.cartRepo.getCartSnapshot(ownerA).single().id
        env.cartRepo.removeItem(ownerA, currentId)
        env.cartRepo.addItem(ownerA, foodSamePrice, 1, "Ít cay")
        val swapOutcome = env.coordinator.placeOrder(addrA, "", oldQuote)
        assertTrue(swapOutcome is CheckoutSubmitOutcome.QuoteChanged)
        val swapChanges = (swapOutcome as CheckoutSubmitOutcome.QuoteChanged).changes
        assertEquals(oldQuote.totalAmountVnd, swapOutcome.newQuote.totalAmountVnd)
        assertTrue(swapChanges.any { it is QuoteChangeDetail.ItemRemoved })
        assertTrue(swapChanges.any { it is QuoteChangeDetail.ItemAdded })
        assertFalse(env.orderRepo.allServerOrders().isNotEmpty())
    }
}
