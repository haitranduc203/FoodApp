package com.example.foodapp.domain.session

import com.example.foodapp.domain.model.AuthError
import com.example.foodapp.domain.model.AuthResult
import com.example.foodapp.domain.model.AuthState
import com.example.foodapp.domain.model.CartMergeConflictReason
import com.example.foodapp.domain.model.CartMergeResult
import com.example.foodapp.domain.model.CartOperationResult
import com.example.foodapp.domain.model.CartOwner
import com.example.foodapp.domain.model.GuestCartMergeStatus
import com.example.foodapp.domain.model.SessionEvent
import com.example.foodapp.domain.model.UserRole
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.testutil.FakeAuthRepository
import com.example.foodapp.testutil.FakeCartRepository
import com.example.foodapp.testutil.FakeUserRepository
import com.example.foodapp.testutil.TestMenuFixtures
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class UserSessionManagerTest {

    /**
     * Full in-memory transactional CartRepository supporting atomic merge receipts and price/qty
     * conflicts for deterministic JVM session testing.
     */
    private class MergeCapableFakeCartRepository : FakeCartRepository() {
        val mergedReceipts = LinkedHashMap<String, CartOwner.Account>()
        var forcedMergeError: Throwable? = null
        var mergeCallCount = 0

        override suspend fun mergeGuestCartToAccount(
            guestSessionId: String,
            targetOwner: CartOwner.Account,
            rejectOnPriceConflict: Boolean,
        ): CartMergeResult {
            mergeCallCount++
            forcedMergeError?.let {
                return CartMergeResult.StorageError(it)
            }
            mergedReceipts[guestSessionId]?.let { existingTarget ->
                return if (existingTarget == targetOwner) {
                    CartMergeResult.AlreadyMerged(guestSessionId, targetOwner, 0, 0)
                } else {
                    CartMergeResult.SessionConflict(guestSessionId, existingTarget)
                }
            }
            val guestOwner = CartOwner.Guest(guestSessionId)
            val guestItems = getCartSnapshot(guestOwner)
            val accountItems = getCartSnapshot(targetOwner)

            for (g in guestItems) {
                val existing =
                    accountItems.firstOrNull { it.foodId == g.foodId && it.note == g.note }
                if (existing != null) {
                    if (rejectOnPriceConflict && existing.unitPriceVnd != g.unitPriceVnd) {
                        return CartMergeResult.PriceChangedConflict(
                            foodId = g.foodId,
                            normalizedNote = g.note,
                            existingAccountUnitPriceVnd = existing.unitPriceVnd,
                            guestUnitPriceVnd = g.unitPriceVnd,
                        )
                    }
                    if (existing.quantity + g.quantity > 99) {
                        return CartMergeResult.QuantityLimitExceeded(
                            foodId = g.foodId,
                            normalizedNote = g.note,
                            existingAccountQuantity = existing.quantity,
                            guestQuantity = g.quantity,
                        )
                    }
                }
            }

            var totalQty = 0
            for (g in guestItems) {
                val food =
                    TestMenuFixtures.food(
                        id = g.foodId,
                        name = g.foodName,
                        priceVnd = g.unitPriceVnd,
                    )
                addItem(targetOwner, food, g.quantity, g.note, rejectIfExistingPriceDiffers = false)
                totalQty += g.quantity
            }
            markMergedForOwner(guestSessionId)
            mergedReceipts[guestSessionId] = targetOwner
            return CartMergeResult.Merged(
                guestSessionId = guestSessionId,
                targetOwner = targetOwner,
                mergedLineCount = guestItems.size,
                mergedTotalQuantity = totalQty,
            )
        }
    }

    private fun createManager(
        scope: TestScope,
        authRepo: FakeAuthRepository = FakeAuthRepository(),
        userRepo: FakeUserRepository = FakeUserRepository(),
        cartRepo: MergeCapableFakeCartRepository = MergeCapableFakeCartRepository(),
    ): Triple<UserSessionManager, FakeAuthRepository, MergeCapableFakeCartRepository> {
        val manager =
            UserSessionManager(
                authRepository = authRepo,
                userRepository = userRepo,
                cartRepository = cartRepo,
                applicationScope = scope.backgroundScope,
                clockMillis = { 1_700_000_000_000L },
            )
        return Triple(manager, authRepo, cartRepo)
    }

    @Test
    fun tc01_adminSignIn_entersAdminAndNeverMergesGuestCart() =
        runTest(UnconfinedTestDispatcher()) {
            val authRepo = FakeAuthRepository()
            val userRepo = FakeUserRepository()
            val cartRepo = MergeCapableFakeCartRepository()
            authRepo.seedAccount("admin_01", "admin@lovefood.vn", "Admin@123", "Quản lý")
            userRepo.rolesByUid["admin_01"] = UserRole.ADMIN

            val guest = (cartRepo.startNewGuestSession() as CartOperationResult.Success).value
            cartRepo.addItem(guest, TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L), 2)

            val (manager, _, _) = createManager(this, authRepo, userRepo, cartRepo)
            runCurrent()
            assertEquals(UserSessionState.Guest, manager.sessionState.value)

            val res = manager.signIn("admin@lovefood.vn", "Admin@123")
            runCurrent()

            assertEquals(AuthResult.Success(UserRole.ADMIN), res)
            assertTrue(manager.sessionState.value is UserSessionState.Admin)
            assertEquals(0, cartRepo.mergeCallCount)
            assertTrue(cartRepo.getCartSnapshot(CartOwner.Account("admin_01")).isEmpty())
            assertEquals(1, cartRepo.getCartSnapshot(guest).size)
        }

    @Test
    fun roleVerificationFailure_neverGrantsAdminAndBlocksMergeUntilRetrySucceeds() =
        runTest(UnconfinedTestDispatcher()) {
            val authRepo = FakeAuthRepository()
            val userRepo = FakeUserRepository()
            val cartRepo = MergeCapableFakeCartRepository()
            authRepo.seedAccount("admin_02", "admin2@lovefood.vn", "Admin@123")
            userRepo.rolesByUid["admin_02"] = UserRole.ADMIN
            userRepo.forcedRoleError = AuthError.NetworkError

            val guest = (cartRepo.startNewGuestSession() as CartOperationResult.Success).value
            cartRepo.addItem(guest, TestMenuFixtures.food(id = "food_001"), 1)

            val (manager, _, _) = createManager(this, authRepo, userRepo, cartRepo)
            runCurrent()

            val res = manager.signIn("admin2@lovefood.vn", "Admin@123")
            runCurrent()
            assertEquals(AuthResult.Error(AuthError.NetworkError), res)
            val failedState = manager.sessionState.value
            assertTrue(failedState is UserSessionState.RoleVerificationFailed)
            assertFalse(failedState is UserSessionState.Admin)
            assertEquals(0, cartRepo.mergeCallCount)

            // Retry after network returns -> verifies ADMIN and still never merges guest cart
            userRepo.forcedRoleError = null
            val retryRes = manager.retryRoleVerification()
            runCurrent()
            assertEquals(AuthResult.Success(UserRole.ADMIN), retryRes)
            assertTrue(manager.sessionState.value is UserSessionState.Admin)
            assertEquals(0, cartRepo.mergeCallCount)
        }

    @Test
    fun tc17_tc27_guestToCustomerA_logout_customerB_backToCustomerA_mergesOnceAndIsolatesCarts() =
        runTest(UnconfinedTestDispatcher()) {
            val authRepo = FakeAuthRepository()
            val userRepo = FakeUserRepository()
            val cartRepo = MergeCapableFakeCartRepository()
            authRepo.seedAccount("uid_a", "a@example.com", "Pass123", "Khách A")
            authRepo.seedAccount("uid_b", "b@example.com", "Pass123", "Khách B")

            val pizza = TestMenuFixtures.food(id = "food_001", name = "Pizza", priceVnd = 89_000L)
            val burger = TestMenuFixtures.food(id = "food_002", name = "Burger", priceVnd = 59_000L)

            val (manager, _, _) = createManager(this, authRepo, userRepo, cartRepo)
            runCurrent()

            // 1. Guest adds Pizza x 2
            val guest1 = (cartRepo.startNewGuestSession() as CartOperationResult.Success).value
            cartRepo.addItem(guest1, pizza, 2, "Ít cay")

            // 2. Customer A signs in -> guest1 merged ONCE into uid_a
            assertEquals(
                AuthResult.Success(UserRole.CUSTOMER),
                manager.signIn("a@example.com", "Pass123"),
            )
            runCurrent()
            val stateA = manager.sessionState.value as UserSessionState.Customer
            assertEquals("uid_a", stateA.user.uid)
            assertEquals(GuestCartMergeStatus.Merged(1, 2), stateA.mergeStatus)
            assertEquals(
                listOf("food_001" to 2),
                cartRepo.getCartSnapshot(CartOwner.Account("uid_a")).map {
                    it.foodId to it.quantity
                },
            )

            // Customer A adds Burger x 1
            cartRepo.addItem(CartOwner.Account("uid_a"), burger, 1)

            // 3. Logout Customer A -> new empty guest2 session, uid_a preserved
            manager.signOut()
            runCurrent()
            assertEquals(UserSessionState.Guest, manager.sessionState.value)
            val guest2 = cartRepo.getActiveGuestOwner()!!
            assertNotEquals(guest1.sessionId, guest2.sessionId)
            assertTrue(cartRepo.getCartSnapshot(guest2).isEmpty())
            assertEquals(2, cartRepo.getCartSnapshot(CartOwner.Account("uid_a")).size)

            // 4. Customer B signs in -> empty cart, zero items from Customer A
            assertEquals(
                AuthResult.Success(UserRole.CUSTOMER),
                manager.signIn("b@example.com", "Pass123"),
            )
            runCurrent()
            assertTrue(cartRepo.getCartSnapshot(CartOwner.Account("uid_b")).isEmpty())

            // 5. Logout B & login Customer A again -> uid_a keeps exact 2 lines, guest1 never
            // re-merged
            manager.signOut()
            runCurrent()
            assertEquals(
                AuthResult.Success(UserRole.CUSTOMER),
                manager.signIn("a@example.com", "Pass123"),
            )
            runCurrent()
            val finalA = cartRepo.getCartSnapshot(CartOwner.Account("uid_a"))
            assertEquals(
                mapOf("food_001" to 2, "food_002" to 1),
                finalA.associate { it.foodId to it.quantity },
            )
            assertEquals(CartOwner.Account("uid_a"), cartRepo.mergedReceipts[guest1.sessionId])
        }

    @Test
    fun guestMerge_handlesPriceConflictQuantityLimitAndStorageErrorWithoutSilentLoss() =
        runTest(UnconfinedTestDispatcher()) {
            val authRepo = FakeAuthRepository()
            val userRepo = FakeUserRepository()
            val cartRepo = MergeCapableFakeCartRepository()
            authRepo.seedAccount("uid_a", "a@example.com", "Pass123", "Khách A")

            val pizzaOld = TestMenuFixtures.food(id = "food_001", priceVnd = 80_000L)
            val pizzaNew = TestMenuFixtures.food(id = "food_001", priceVnd = 95_000L)
            cartRepo.addItem(CartOwner.Account("uid_a"), pizzaOld, 2)

            val guest1 = (cartRepo.startNewGuestSession() as CartOperationResult.Success).value
            cartRepo.addItem(guest1, pizzaNew, 3)

            val (manager, _, _) = createManager(this, authRepo, userRepo, cartRepo)
            runCurrent()

            // Case 1: Price conflict -> guest cart preserved, conflict surfaced
            manager.signIn("a@example.com", "Pass123")
            runCurrent()
            val conflictState = manager.sessionState.value as UserSessionState.Customer
            val conflict = conflictState.mergeStatus as GuestCartMergeStatus.Conflict
            assertEquals(CartMergeConflictReason.PRICE_CONFLICT, conflict.reason)
            assertEquals(1, cartRepo.getCartSnapshot(guest1).size)
            assertEquals(2, cartRepo.getCartSnapshot(CartOwner.Account("uid_a")).single().quantity)

            // User accepts latest price -> merge succeeds cleanly
            manager.retryGuestCartMerge(acceptPriceChanges = true)
            runCurrent()
            assertEquals(5, cartRepo.getCartSnapshot(CartOwner.Account("uid_a")).single().quantity)
            assertEquals(
                95_000L,
                cartRepo.getCartSnapshot(CartOwner.Account("uid_a")).single().unitPriceVnd,
            )
            assertTrue(cartRepo.getCartSnapshot(guest1).isEmpty())

            // Case 2: Storage error -> guest preserved -> retry succeeds
            manager.signOut()
            runCurrent()
            val guest2 = cartRepo.getActiveGuestOwner()!!
            cartRepo.addItem(guest2, pizzaNew, 2)
            cartRepo.forcedMergeError = IllegalStateException("sqlite busy")

            manager.signIn("a@example.com", "Pass123")
            runCurrent()
            val failedState = manager.sessionState.value as UserSessionState.Customer
            assertTrue(failedState.mergeStatus is GuestCartMergeStatus.Failed)
            assertEquals(1, cartRepo.getCartSnapshot(guest2).size)

            cartRepo.forcedMergeError = null
            manager.retryGuestCartMerge(acceptPriceChanges = false)
            runCurrent()
            assertEquals(7, cartRepo.getCartSnapshot(CartOwner.Account("uid_a")).single().quantity)

            // Case 3: Quantity limit > 99 -> conflict -> discard guest cart cleanly
            manager.signOut()
            runCurrent()
            val guest3 = cartRepo.getActiveGuestOwner()!!
            cartRepo.addItem(guest3, pizzaNew, 95)
            manager.signIn("a@example.com", "Pass123")
            runCurrent()
            val qtyConflict =
                (manager.sessionState.value as UserSessionState.Customer).mergeStatus
                    as GuestCartMergeStatus.Conflict
            assertEquals(CartMergeConflictReason.QUANTITY_LIMIT_EXCEEDED, qtyConflict.reason)
            assertEquals(1, cartRepo.getCartSnapshot(guest3).size)

            manager.discardPendingGuestCart()
            runCurrent()
            assertEquals(
                GuestCartMergeStatus.None,
                (manager.sessionState.value as UserSessionState.Customer).mergeStatus,
            )
            assertTrue(cartRepo.getCartSnapshot(guest3).isEmpty())
            assertEquals(7, cartRepo.getCartSnapshot(CartOwner.Account("uid_a")).single().quantity)
        }

    @Test
    fun registrationProfileWriteFailure_marksProfileSyncPendingAndHealsOnRetry() =
        runTest(UnconfinedTestDispatcher()) {
            val authRepo = FakeAuthRepository()
            val userRepo = FakeUserRepository()
            val cartRepo = MergeCapableFakeCartRepository()
            userRepo.forcedProfileWriteError = AuthError.NetworkError

            val (manager, _, _) = createManager(this, authRepo, userRepo, cartRepo)
            runCurrent()

            val res =
                manager.register(
                    fullName = "Trần Minh",
                    email = "minh@example.com",
                    phone = "0912345678",
                    password = "Password123",
                )
            runCurrent()

            assertEquals(AuthResult.Success(UserRole.CUSTOMER), res)
            val customer = manager.sessionState.value as UserSessionState.Customer
            assertTrue(customer.isProfileSyncPending)
            assertEquals("Trần Minh", customer.profile?.fullName)
            assertEquals("0912345678", customer.profile?.phone)
            assertTrue(userRepo.profilesByUid.value.isEmpty())

            // Network returns -> retryProfileSync persists full profile cleanly
            userRepo.forcedProfileWriteError = null
            val syncRes = manager.retryProfileSync()
            runCurrent()
            assertTrue(syncRes is AuthResult.Success)
            val synced = manager.sessionState.value as UserSessionState.Customer
            assertFalse(synced.isProfileSyncPending)
            assertEquals("Trần Minh", userRepo.profilesByUid.value[customer.user.uid]?.fullName)
            assertEquals("0912345678", userRepo.profilesByUid.value[customer.user.uid]?.phone)
        }

    @Test
    fun startupReloadSessionExpired_signsOutRotatesGuestAndEmitsExpiredEvent() = runTest {
        val user = com.example.foodapp.domain.model.AuthUser("uid_exp", "exp@example.com")
        val authRepo = FakeAuthRepository(AuthState.Authenticated(user))
        authRepo.forcedReloadError = AuthError.SessionExpired
        val userRepo = FakeUserRepository()
        val cartRepo = MergeCapableFakeCartRepository()

        val events = mutableListOf<SessionEvent>()
        val (manager, _, _) = createManager(this, authRepo, userRepo, cartRepo)
        val job = launch { manager.sessionEvents.collect { events.add(it) } }
        runCurrent()

        assertEquals(UserSessionState.Guest, manager.sessionState.value)
        assertTrue(events.contains(SessionEvent.SessionExpired))
        job.cancel()
    }

    @Test
    fun concurrentSignOutWhileRoleVerificationInFlight_neverLeavesStaleCustomerActive() =
        runTest(UnconfinedTestDispatcher()) {
            val authRepo = FakeAuthRepository()
            val userRepo = FakeUserRepository()
            val cartRepo = MergeCapableFakeCartRepository()
            authRepo.seedAccount("uid_race", "race@example.com", "Pass123")

            val roleGate = CompletableDeferred<Unit>()
            userRepo.roleHook = { roleGate.await() }

            val (manager, _, _) = createManager(this, authRepo, userRepo, cartRepo)
            runCurrent()

            val signInDeferred = async { manager.signIn("race@example.com", "Pass123") }
            runCurrent()
            assertTrue(manager.sessionState.value is UserSessionState.VerifyingRole)

            // User triggers signOut while role check is still suspended
            val signOutDeferred = async { manager.signOut() }
            runCurrent()

            // Release role check -> generation guard ensures signOut wins cleanly
            roleGate.complete(Unit)
            signInDeferred.await()
            signOutDeferred.await()
            runCurrent()

            assertEquals(UserSessionState.Guest, manager.sessionState.value)
            assertEquals(0, cartRepo.mergeCallCount)
        }
}
