package com.example.foodapp.domain.session

import com.example.foodapp.domain.model.AuthResult
import com.example.foodapp.domain.model.CartMergeResult
import com.example.foodapp.domain.model.CartOperationResult
import com.example.foodapp.domain.model.CartOwner
import com.example.foodapp.domain.model.GuestCartMergeStatus
import com.example.foodapp.domain.model.SessionEvent
import com.example.foodapp.domain.model.UserProfile
import com.example.foodapp.domain.model.UserRole
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.repository.CartRepository
import com.example.foodapp.domain.repository.UserRepository
import com.example.foodapp.testutil.FakeAuthRepository
import com.example.foodapp.testutil.FakeCartRepository
import com.example.foodapp.testutil.FakeUserRepository
import com.example.foodapp.testutil.MainDispatcherRule
import com.example.foodapp.testutil.TestMenuFixtures
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class Task52SessionAndDataIntegrityRegressionTest {

    @get:Rule val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    private class PersistentPendingFakeCartRepo : FakeCartRepository() {
        val receipts = LinkedHashMap<String, CartOwner.Account>()

        override suspend fun mergeGuestCartToAccount(
            guestSessionId: String,
            targetOwner: CartOwner.Account,
            rejectOnPriceConflict: Boolean,
        ): CartMergeResult {
            receipts[guestSessionId]?.let { prev ->
                return if (prev == targetOwner) {
                    CartMergeResult.AlreadyMerged(guestSessionId, targetOwner, 0, 0)
                } else {
                    CartMergeResult.SessionConflict(guestSessionId, prev)
                }
            }
            if (!isPendingForOwnerOrActive(guestSessionId, targetOwner)) {
                return CartMergeResult.SessionConflict(guestSessionId, targetOwner)
            }
            val guest = CartOwner.Guest(guestSessionId)
            val items = getCartSnapshot(guest)
            val existingAccountItems = getCartSnapshot(targetOwner)
            for (g in items) {
                val existing =
                    existingAccountItems.firstOrNull { it.foodId == g.foodId && it.note == g.note }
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
            for (line in items) {
                addItem(
                    owner = targetOwner,
                    food = TestMenuFixtures.food(id = line.foodId, priceVnd = line.unitPriceVnd),
                    quantity = line.quantity,
                    note = line.note,
                    rejectIfExistingPriceDiffers = false,
                )
                totalQty += line.quantity
            }
            markMergedForOwner(guestSessionId)
            receipts[guestSessionId] = targetOwner
            return CartMergeResult.Merged(guestSessionId, targetOwner, items.size, totalQty)
        }
    }

    @Test
    fun p101_pendingGuestCart_isolatedAcrossLogoutManagerRecreationAccountBAndRecoveredOnceByA() =
        runTest(mainDispatcherRule.testDispatcher) {
            val auth =
                FakeAuthRepository().apply {
                    seedAccount("u1", "a@test.vn", "Pass1234")
                    seedAccount("u2", "b@test.vn", "Pass1234")
                }
            val users = FakeUserRepository()
            val carts = PersistentPendingFakeCartRepo()
            val guestA = (carts.startNewGuestSession() as CartOperationResult.Success).value
            carts.addItem(
                CartOwner.Account("u1"),
                TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L),
                1,
                "PRIVATE_A",
            )
            carts.addItem(
                guestA,
                TestMenuFixtures.food(id = "food_001", priceVnd = 95_000L),
                2,
                "PRIVATE_A",
            )

            val scope1 = CoroutineScope(mainDispatcherRule.testDispatcher + SupervisorJob())
            val manager1 = UserSessionManager(auth, users, carts, scope1)
            try {
                // 1. A logs in -> PRICE_CONFLICT -> guestA parked persistently for u1
                manager1.signIn("a@test.vn", "Pass1234")
                runCurrent()
                val conflictA =
                    (manager1.sessionState.value as UserSessionState.Customer).mergeStatus
                        as GuestCartMergeStatus.Conflict
                assertEquals(guestA.sessionId, conflictA.guestSessionId)

                // 2. A logs out -> active Guest is a brand-new EMPTY session; guestA is NOT active
                manager1.signOut()
                runCurrent()
                val guestAfterLogout = carts.getActiveGuestOwner()!!
                assertNotEquals(guestA, guestAfterLogout)
                assertTrue(carts.getCartSnapshot(guestAfterLogout).isEmpty())
                assertEquals(1, carts.getCartSnapshot(guestA).size)
            } finally {
                scope1.cancel()
            }

            // 3. Process death / manager recreation -> B logs in:
            //    B sees None, B gets 0 items from A, B cannot discard or merge guestA!
            val manager2 = UserSessionManager(auth, users, carts, backgroundScope)
            runCurrent()
            manager2.signIn("b@test.vn", "Pass1234")
            runCurrent()
            val stateB = manager2.sessionState.value as UserSessionState.Customer
            assertEquals(GuestCartMergeStatus.None, stateB.mergeStatus)
            assertTrue(carts.getCartSnapshot(CartOwner.Account("u2")).isEmpty())

            manager2.discardPendingGuestCart()
            runCurrent()
            assertEquals(1, carts.getCartSnapshot(guestA).size)
            assertTrue(
                carts.discardPendingGuestSessionForAccount(
                    guestA.sessionId,
                    CartOwner.Account("u2"),
                ) is CartOperationResult.SessionInactive
            )
            assertTrue(
                carts.mergeGuestCartToAccount(guestA.sessionId, CartOwner.Account("u2"))
                    is CartMergeResult.SessionConflict
            )
            assertEquals(1, carts.getCartSnapshot(guestA).size)

            // 4. B logs out -> A logs back in -> A sees conflict and merges ONCE with receipt!
            manager2.signOut()
            runCurrent()
            manager2.signIn("a@test.vn", "Pass1234")
            runCurrent()
            val reenteredA = manager2.sessionState.value as UserSessionState.Customer
            assertTrue(reenteredA.mergeStatus is GuestCartMergeStatus.Conflict)

            manager2.retryGuestCartMerge(acceptPriceChanges = true)
            runCurrent()
            val mergedA = carts.getCartSnapshot(CartOwner.Account("u1")).single()
            assertEquals(3, mergedA.quantity)
            assertEquals(95_000L, mergedA.unitPriceVnd)
            assertTrue(carts.getCartSnapshot(guestA).isEmpty())
            assertEquals(CartOwner.Account("u1"), carts.receipts[guestA.sessionId])

            // 5. Re-running retry or re-login never duplicates merge
            manager2.retryGuestCartMerge(acceptPriceChanges = true)
            runCurrent()
            assertEquals(3, carts.getCartSnapshot(CartOwner.Account("u1")).single().quantity)
        }

    @Test
    fun p101_storageErrorOnPendingLookup_blocksDiscardAndPreservesRows() =
        runTest(mainDispatcherRule.testDispatcher) {
            val auth = FakeAuthRepository().apply { seedAccount("u1", "a@test.vn", "Pass1234") }
            val users = FakeUserRepository()
            val carts = PersistentPendingFakeCartRepo()
            val guest = (carts.startNewGuestSession() as CartOperationResult.Success).value
            carts.addItem(guest, TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L), 2)
            carts.parkActiveGuestSessionForAccount(CartOwner.Account("u1"), startFreshGuest = true)

            val failingPendingRepo =
                object : CartRepository by carts {
                    override suspend fun getPendingGuestOwnersForAccount(
                        targetOwner: CartOwner.Account
                    ): CartOperationResult<List<CartOwner.Guest>> =
                        CartOperationResult.StorageError(IllegalStateException("db locked"))
                }

            val manager = UserSessionManager(auth, users, failingPendingRepo, backgroundScope)
            manager.signIn("a@test.vn", "Pass1234")
            runCurrent()
            assertTrue(
                (manager.sessionState.value as UserSessionState.Customer).mergeStatus
                    is GuestCartMergeStatus.Failed
            )

            val discardRes = manager.discardPendingGuestCart()
            assertTrue(discardRes is CartOperationResult.StorageError)
            assertEquals(1, carts.getCartSnapshot(guest).size)
        }

    @Test
    fun p201_callerCancellationDuringSignInAndRegisterRoleCheck_rethrowsAndNeverSticksVerifyingRole() =
        runTest(mainDispatcherRule.testDispatcher) {
            val auth =
                FakeAuthRepository().apply {
                    seedAccount("u1", "a@test.vn", "Pass1234")
                    seedAccount("u2", "b@test.vn", "Pass1234")
                }
            val users = FakeUserRepository()
            val carts = PersistentPendingFakeCartRepo()
            val manager = UserSessionManager(auth, users, carts, backgroundScope)

            // 1. Cancel caller during signIn role check -> CancellationException propagates,
            //    session recovers to Customer(u1) matching Auth SDK once role check completes.
            val gate1 = CompletableDeferred<Unit>()
            users.roleHook = { gate1.await() }
            var caughtCancel = false
            val job1 = launch {
                try {
                    manager.signIn("a@test.vn", "Pass1234")
                } catch (e: CancellationException) {
                    caughtCancel = true
                    throw e
                }
            }
            runCurrent()
            assertTrue(manager.sessionState.value is UserSessionState.VerifyingRole)
            job1.cancel()
            job1.join()
            assertTrue(caughtCancel)

            gate1.complete(Unit)
            users.roleHook = null
            manager.onAppForegrounded()
            advanceTimeBy(60_000L)
            runCurrent()
            assertTrue(manager.sessionState.value is UserSessionState.Customer)
            assertEquals("u1", (manager.sessionState.value as UserSessionState.Customer).user.uid)
            assertEquals("u1", auth.currentUser()?.uid)

            // 2. Cancel caller during register role check followed by signOut -> Guest & SDK null
            manager.signOut()
            runCurrent()
            val gate2 = CompletableDeferred<Unit>()
            users.roleHook = { gate2.await() }
            val job2 = launch { manager.register("Khách Mới", "new@test.vn", "", "Pass1234") }
            runCurrent()
            assertTrue(manager.sessionState.value is UserSessionState.VerifyingRole)
            job2.cancel()
            job2.join()
            manager.signOut()
            gate2.complete(Unit)
            users.roleHook = null
            runCurrent()
            assertEquals(UserSessionState.Guest, manager.sessionState.value)
            assertEquals(null, auth.currentUser())
        }

    @Test
    fun p202_adminRevocation_dropsAdminImmediatelyBeforeSlowProfileReadAndIgnoresStaleProfile() =
        runTest(mainDispatcherRule.testDispatcher) {
            val auth =
                FakeAuthRepository().apply {
                    seedAccount("u1", "admin@test.vn", "Pass1234")
                    seedAccount("u2", "other@test.vn", "Pass1234")
                }
            val users = FakeUserRepository().apply { rolesByUid["u1"] = UserRole.ADMIN }
            val profileGate = CompletableDeferred<Unit>()
            val profileEntered = CompletableDeferred<Unit>()
            var slowRead = false
            val slowUserRepo =
                object : UserRepository by users {
                    override suspend fun getUserProfile(uid: String): AuthResult<UserProfile?> {
                        if (slowRead && uid == "u1") {
                            profileEntered.complete(Unit)
                            profileGate.await()
                            return AuthResult.Success(
                                UserProfile(
                                    uid,
                                    "Delayed Name",
                                    "admin@test.vn",
                                    "0901234567",
                                    1L,
                                    1L,
                                )
                            )
                        }
                        return users.getUserProfile(uid)
                    }
                }
            val events = mutableListOf<SessionEvent>()
            val manager =
                UserSessionManager(
                    auth,
                    slowUserRepo,
                    PersistentPendingFakeCartRepo(),
                    backgroundScope,
                )
            val eventJob = launch { manager.sessionEvents.collect { events.add(it) } }
            runCurrent()

            manager.signIn("admin@test.vn", "Pass1234")
            runCurrent()
            assertTrue(manager.sessionState.value is UserSessionState.Admin)

            // Revoke ADMIN while profile read is blocked -> MUST become Customer IMMEDIATELY!
            slowRead = true
            users.rolesByUid["u1"] = UserRole.CUSTOMER
            runCurrent()
            assertTrue(profileEntered.isCompleted)
            assertFalse(manager.sessionState.value is UserSessionState.Admin)
            assertTrue(manager.sessionState.value is UserSessionState.Customer)
            assertTrue(events.contains(SessionEvent.AdminRoleRevoked))

            // Switch to u2 while u1's slow profile read is still pending -> stale callback ignored
            manager.signOut()
            manager.signIn("other@test.vn", "Pass1234")
            runCurrent()
            profileGate.complete(Unit)
            runCurrent()
            val activeU2 = manager.sessionState.value as UserSessionState.Customer
            assertEquals("u2", activeU2.user.uid)
            assertNotEquals("Delayed Name", activeU2.profile?.fullName)
            assertEquals(1, users.activeRoleObserverCount.get())
            eventJob.cancel()
        }
}
