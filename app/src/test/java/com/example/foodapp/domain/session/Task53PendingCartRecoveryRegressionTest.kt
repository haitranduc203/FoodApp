package com.example.foodapp.domain.session

import com.example.foodapp.domain.model.AuthResult
import com.example.foodapp.domain.model.CartMergeConflictReason
import com.example.foodapp.domain.model.CartMergeResult
import com.example.foodapp.domain.model.CartOperationResult
import com.example.foodapp.domain.model.CartOwner
import com.example.foodapp.domain.model.GuestCartMergeStatus
import com.example.foodapp.domain.model.UserRole
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.usecase.ActiveGuestCartState
import com.example.foodapp.domain.usecase.CalculateCartTotalUseCase
import com.example.foodapp.domain.usecase.LiveCartOwnerResolution
import com.example.foodapp.domain.usecase.ObserveActiveGuestCartUseCase
import com.example.foodapp.testutil.FakeAuthRepository
import com.example.foodapp.testutil.FakeCartRepository
import com.example.foodapp.testutil.FakeUserRepository
import com.example.foodapp.testutil.MainDispatcherRule
import com.example.foodapp.testutil.TestMenuFixtures
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class Task53PendingCartRecoveryRegressionTest {

    @get:Rule val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    private class StrictMergeFakeCartRepository : FakeCartRepository() {
        private val receipts = LinkedHashMap<String, CartOwner.Account>()
        var failAllWrites: Boolean = false

        override suspend fun parkActiveGuestSessionForAccount(
            targetOwner: CartOwner.Account,
            startFreshGuest: Boolean,
        ): CartOperationResult<CartOwner.Guest?> {
            if (failAllWrites) {
                return CartOperationResult.StorageError(IllegalStateException("simulated db fault"))
            }
            return super.parkActiveGuestSessionForAccount(targetOwner, startFreshGuest)
        }

        override suspend fun startNewGuestSession(
            clearPreviousItems: Boolean
        ): CartOperationResult<CartOwner.Guest> {
            if (failAllWrites) {
                return CartOperationResult.StorageError(IllegalStateException("simulated db fault"))
            }
            return super.startNewGuestSession(clearPreviousItems)
        }

        override suspend fun claimAndMergeGuestCartToAccount(
            guestSessionId: String,
            targetOwner: CartOwner.Account,
            rejectOnPriceConflict: Boolean,
        ): CartMergeResult {
            if (failAllWrites) {
                return CartMergeResult.StorageError(IllegalStateException("simulated db fault"))
            }
            val res = mergeGuestCartToAccount(guestSessionId, targetOwner, rejectOnPriceConflict)
            if (
                res is CartMergeResult.PriceChangedConflict ||
                    res is CartMergeResult.QuantityLimitExceeded ||
                    res is CartMergeResult.InvalidInput
            ) {
                if (getActiveGuestOwner()?.sessionId == guestSessionId) {
                    parkActiveGuestSessionForAccount(targetOwner, startFreshGuest = false)
                }
            }
            return res
        }

        override suspend fun mergeGuestCartToAccount(
            guestSessionId: String,
            targetOwner: CartOwner.Account,
            rejectOnPriceConflict: Boolean,
        ): CartMergeResult {
            if (failAllWrites) {
                return CartMergeResult.StorageError(IllegalStateException("simulated db fault"))
            }
            receipts[guestSessionId]?.let { owner ->
                return if (owner == targetOwner) {
                    CartMergeResult.AlreadyMerged(guestSessionId, targetOwner, 0, 0)
                } else {
                    CartMergeResult.SessionConflict(guestSessionId, owner)
                }
            }
            val pendingForOwner =
                (getPendingGuestOwnersForAccount(targetOwner) as CartOperationResult.Success).value
            val active = getActiveGuestOwner()
            if (
                active?.sessionId != guestSessionId &&
                    pendingForOwner.none { it.sessionId == guestSessionId }
            ) {
                return CartMergeResult.SessionConflict(guestSessionId, CartOwner.Account("other"))
            }
            val guest = CartOwner.Guest(guestSessionId)
            val guestItems = getCartSnapshot(guest)
            val accountItems = getCartSnapshot(targetOwner)
            for (line in guestItems) {
                val existing =
                    accountItems.firstOrNull { it.foodId == line.foodId && it.note == line.note }
                if (existing != null) {
                    if (rejectOnPriceConflict && existing.unitPriceVnd != line.unitPriceVnd) {
                        return CartMergeResult.PriceChangedConflict(
                            foodId = line.foodId,
                            normalizedNote = line.note,
                            existingAccountUnitPriceVnd = existing.unitPriceVnd,
                            guestUnitPriceVnd = line.unitPriceVnd,
                        )
                    }
                    if (existing.quantity + line.quantity > 99) {
                        return CartMergeResult.QuantityLimitExceeded(
                            foodId = line.foodId,
                            normalizedNote = line.note,
                            existingAccountQuantity = existing.quantity,
                            guestQuantity = line.quantity,
                        )
                    }
                }
            }
            var totalQty = 0
            for (line in guestItems) {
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
            return CartMergeResult.Merged(guestSessionId, targetOwner, guestItems.size, totalQty)
        }
    }

    @Test
    fun p101_prolongedStorageErrorOnSignInAndSignOut_locksCartBlocksGuestAndB_andRecoversOnceForA() =
        runTest(mainDispatcherRule.testDispatcher) {
            val auth =
                FakeAuthRepository().apply {
                    seedAccount("uid_a", "a@test.vn", "Pass1234")
                    seedAccount("uid_b", "b@test.vn", "Pass1234")
                }
            val users = FakeUserRepository()
            val carts = StrictMergeFakeCartRepository()
            val lockStore = InMemoryCartIsolationLockStore()
            val scope = CoroutineScope(mainDispatcherRule.testDispatcher + SupervisorJob())
            val manager =
                UserSessionManager(
                    authRepository = auth,
                    userRepository = users,
                    cartRepository = carts,
                    applicationScope = scope,
                    clockMillis = System::currentTimeMillis,
                    cartIsolationLockStore = lockStore,
                )
            val cartUseCase =
                ObserveActiveGuestCartUseCase(
                    cartRepository = carts,
                    calculateCartTotalUseCase = CalculateCartTotalUseCase(),
                    applicationScope = scope,
                    stopTimeoutMillis = 0L,
                    sessionStateProvider = manager,
                )

            try {
                runCurrent()
                val g1 = (carts.startNewGuestSession() as CartOperationResult.Success).value
                assertTrue(
                    carts.addItem(
                        g1,
                        TestMenuFixtures.food(id = "food_001", priceVnd = 95_000L),
                        2,
                        "PRIVATE_A",
                    ) is CartOperationResult.Success
                )

                // Prolonged full-DB write failure during BOTH signIn(A) and signOut()
                carts.failAllWrites = true
                assertEquals(
                    AuthResult.Success(UserRole.CUSTOMER),
                    manager.signIn("a@test.vn", "Pass1234"),
                )
                runCurrent()
                assertTrue(
                    (manager.sessionState.value as UserSessionState.Customer).mergeStatus
                        is GuestCartMergeStatus.Failed
                )

                // Auth sign-out completes cleanly, while cart access is LOCKED durably
                manager.signOut()
                runCurrent()
                assertEquals(UserSessionState.Guest, manager.sessionState.value)
                assertEquals(null, auth.currentUser())
                val lock = manager.cartIsolationState.value as CartIsolationState.RecoveryRequired
                assertEquals(CartOwner.Account("uid_a"), lock.ownerToIsolate)
                assertEquals("user:uid_a", lockStore.getPendingOwnerKey())

                // Guest cart observer MUST refuse access (ReadError, badge=0, owner blocked)
                val lockedCartState =
                    cartUseCase.observeCartStateVerifiedOnStart().first {
                        it is ActiveGuestCartState.ReadError
                    }
                assertEquals(0, lockedCartState.badgeQuantity)
                assertFalse(cartUseCase.isOwnerCurrentlyAllowed(g1))
                assertEquals(
                    LiveCartOwnerResolution.Unavailable,
                    cartUseCase.resolveCurrentLiveCartOwner(),
                )

                // B signs in while DB is STILL failing -> B MUST NOT receive A's active guest cart
                assertEquals(
                    AuthResult.Success(UserRole.CUSTOMER),
                    manager.signIn("b@test.vn", "Pass1234"),
                )
                runCurrent()
                assertEquals(
                    GuestCartMergeStatus.None,
                    (manager.sessionState.value as UserSessionState.Customer).mergeStatus,
                )
                assertTrue(carts.getCartSnapshot(CartOwner.Account("uid_b")).isEmpty())
                manager.signOut()
                runCurrent()

                // DB recovers -> user triggers retry/recovery -> G1 parked for A + fresh empty
                // Guest
                carts.failAllWrites = false
                assertTrue(manager.attemptCartIsolationRecovery())
                runCurrent()
                assertEquals(CartIsolationState.Clear, manager.cartIsolationState.value)
                assertEquals(null, lockStore.getPendingOwnerKey())
                val freshGuest = carts.getActiveGuestOwner()!!
                assertNotEquals(g1.sessionId, freshGuest.sessionId)
                assertTrue(carts.getCartSnapshot(freshGuest).isEmpty())

                // B signs in after recovery -> still zero items, cannot discard A's parked cart
                assertEquals(
                    AuthResult.Success(UserRole.CUSTOMER),
                    manager.signIn("b@test.vn", "Pass1234"),
                )
                runCurrent()
                assertTrue(carts.getCartSnapshot(CartOwner.Account("uid_b")).isEmpty())
                manager.discardPendingGuestCart()
                assertEquals(
                    listOf(g1),
                    (carts.getPendingGuestOwnersForAccount(CartOwner.Account("uid_a"))
                            as CartOperationResult.Success)
                        .value,
                )
                manager.signOut()
                runCurrent()

                // A signs back in -> merges G1 ONCE with exact items
                assertEquals(
                    AuthResult.Success(UserRole.CUSTOMER),
                    manager.signIn("a@test.vn", "Pass1234"),
                )
                runCurrent()
                val aItems = carts.getCartSnapshot(CartOwner.Account("uid_a"))
                assertEquals(1, aItems.size)
                assertEquals("PRIVATE_A", aItems.single().note)
                assertEquals(2, aItems.single().quantity)
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun p101_crashBetweenAuthSignOutAndRoom_recoversOnRestartAndBlocksGuestAndB() =
        runTest(mainDispatcherRule.testDispatcher) {
            val auth =
                FakeAuthRepository().apply {
                    seedAccount("uid_a", "a@test.vn", "Pass1234")
                    seedAccount("uid_b", "b@test.vn", "Pass1234")
                }
            val users = FakeUserRepository()
            val carts = StrictMergeFakeCartRepository()
            val persistentLockStore = InMemoryCartIsolationLockStore()

            // Simulate state right after crash between auth.signOut() and Room park transaction:
            // Auth is Unauthenticated, G1 is still ACTIVE in SQLite, lockStore holds user:uid_a.
            val g1 = (carts.startNewGuestSession() as CartOperationResult.Success).value
            assertTrue(
                carts.addItem(
                    g1,
                    TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L),
                    2,
                    "CRASH_PRIVATE_A",
                ) is CartOperationResult.Success
            )
            persistentLockStore.setPendingOwnerKey("user:uid_a")

            // Restart process while Room is STILL failing -> stays locked on startup
            carts.failAllWrites = true
            val scope1 = CoroutineScope(mainDispatcherRule.testDispatcher + SupervisorJob())
            val restartedWhileFailing =
                UserSessionManager(
                    authRepository = auth,
                    userRepository = users,
                    cartRepository = carts,
                    applicationScope = scope1,
                    clockMillis = System::currentTimeMillis,
                    cartIsolationLockStore = persistentLockStore,
                )
            try {
                runCurrent()
                assertEquals(UserSessionState.Guest, restartedWhileFailing.sessionState.value)
                assertTrue(
                    restartedWhileFailing.cartIsolationState.value
                        is CartIsolationState.RecoveryRequired
                )

                // DB recovers and app comes to foreground -> auto-recovers into clean Guest!
                carts.failAllWrites = false
                restartedWhileFailing.onAppForegrounded()
                runCurrent()
                assertEquals(
                    CartIsolationState.Clear,
                    restartedWhileFailing.cartIsolationState.value,
                )
                assertEquals(null, persistentLockStore.getPendingOwnerKey())
                val cleanGuest = carts.getActiveGuestOwner()!!
                assertNotEquals(g1.sessionId, cleanGuest.sessionId)
                assertTrue(carts.getCartSnapshot(cleanGuest).isEmpty())

                // B signs in -> empty cart
                assertEquals(
                    AuthResult.Success(UserRole.CUSTOMER),
                    restartedWhileFailing.signIn("b@test.vn", "Pass1234"),
                )
                runCurrent()
                assertTrue(carts.getCartSnapshot(CartOwner.Account("uid_b")).isEmpty())
                restartedWhileFailing.signOut()
                runCurrent()

                // A signs in -> recovers CRASH_PRIVATE_A x 2 cleanly
                assertEquals(
                    AuthResult.Success(UserRole.CUSTOMER),
                    restartedWhileFailing.signIn("a@test.vn", "Pass1234"),
                )
                runCurrent()
                val aItems = carts.getCartSnapshot(CartOwner.Account("uid_a"))
                assertEquals(listOf("CRASH_PRIVATE_A" to 2), aItems.map { it.note to it.quantity })
            } finally {
                scope1.cancel()
            }
        }

    @Test
    fun p201_multiplePendingCarts_discardOldConflictMergesSecondAndSurfacesThirdConflict() =
        runTest(mainDispatcherRule.testDispatcher) {
            val auth = FakeAuthRepository().apply { seedAccount("uid_a", "a@test.vn", "Pass1234") }
            val users = FakeUserRepository()
            val carts = StrictMergeFakeCartRepository()
            val scope = CoroutineScope(mainDispatcherRule.testDispatcher + SupervisorJob())
            val manager = UserSessionManager(auth, users, carts, scope)

            try {
                runCurrent()
                val ownerA = CartOwner.Account("uid_a")
                assertTrue(
                    carts.addItem(
                        ownerA,
                        TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L),
                        1,
                        "PRIVATE_A",
                    ) is CartOperationResult.Success
                )
                assertTrue(
                    carts.addItem(
                        ownerA,
                        TestMenuFixtures.food(id = "food_003", priceVnd = 40_000L),
                        95,
                        "LIMIT_99",
                    ) is CartOperationResult.Success
                )

                // G1: price conflict on food_001
                val g1 = (carts.startNewGuestSession() as CartOperationResult.Success).value
                assertTrue(
                    carts.addItem(
                        g1,
                        TestMenuFixtures.food(id = "food_001", priceVnd = 95_000L),
                        2,
                        "PRIVATE_A",
                    ) is CartOperationResult.Success
                )
                manager.signIn("a@test.vn", "Pass1234")
                runCurrent()
                val c1 =
                    (manager.sessionState.value as UserSessionState.Customer).mergeStatus
                        as GuestCartMergeStatus.Conflict
                assertEquals(g1.sessionId, c1.guestSessionId)
                assertEquals(CartMergeConflictReason.PRICE_CONFLICT, c1.reason)
                manager.signOut()
                runCurrent()

                // G2: clean mergeable item SECOND_GUEST
                val g2 = carts.getActiveGuestOwner()!!
                assertTrue(
                    carts.addItem(
                        g2,
                        TestMenuFixtures.food(id = "food_002", priceVnd = 59_000L),
                        1,
                        "SECOND_GUEST",
                    ) is CartOperationResult.Success
                )
                manager.signIn("a@test.vn", "Pass1234")
                runCurrent()
                // Still surfaces G1 first while durably parking G2!
                val c1Again =
                    (manager.sessionState.value as UserSessionState.Customer).mergeStatus
                        as GuestCartMergeStatus.Conflict
                assertEquals(g1.sessionId, c1Again.guestSessionId)
                manager.signOut()
                runCurrent()

                // G3: quantity overflow (95 + 10 > 99)
                val g3 = carts.getActiveGuestOwner()!!
                assertTrue(
                    carts.addItem(
                        g3,
                        TestMenuFixtures.food(id = "food_003", priceVnd = 40_000L),
                        10,
                        "LIMIT_99",
                    ) is CartOperationResult.Success
                )
                manager.signIn("a@test.vn", "Pass1234")
                runCurrent()
                val pendingAll =
                    (carts.getPendingGuestOwnersForAccount(ownerA) as CartOperationResult.Success)
                        .value
                assertEquals(listOf(g1, g2, g3), pendingAll)

                // Discard ONLY G1 -> MUST immediately merge G2 AND surface G3's quantity overflow
                // (NEVER set mergeStatus = None while G3 remains!)
                manager.discardPendingGuestCart()
                runCurrent()
                val statusAfterDiscardG1 =
                    (manager.sessionState.value as UserSessionState.Customer).mergeStatus
                        as GuestCartMergeStatus.Conflict
                assertEquals(g3.sessionId, statusAfterDiscardG1.guestSessionId)
                assertEquals(
                    CartMergeConflictReason.QUANTITY_LIMIT_EXCEEDED,
                    statusAfterDiscardG1.reason,
                )
                val notesAfterDiscardG1 = carts.getCartSnapshot(ownerA).map { it.note }
                assertTrue("SECOND_GUEST" in notesAfterDiscardG1)

                // Logout & re-login A -> G3 STILL pending and surfaced, SECOND_GUEST preserved
                manager.signOut()
                runCurrent()
                manager.signIn("a@test.vn", "Pass1234")
                runCurrent()
                val statusAfterRelogin =
                    (manager.sessionState.value as UserSessionState.Customer).mergeStatus
                        as GuestCartMergeStatus.Conflict
                assertEquals(g3.sessionId, statusAfterRelogin.guestSessionId)

                // Discard G3 -> queue now empty -> status becomes None
                manager.discardPendingGuestCart()
                runCurrent()
                assertEquals(
                    GuestCartMergeStatus.None,
                    (manager.sessionState.value as UserSessionState.Customer).mergeStatus,
                )
                assertTrue(
                    (carts.getPendingGuestOwnersForAccount(ownerA) as CartOperationResult.Success)
                        .value
                        .isEmpty()
                )
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun p201_retryAcceptPriceChanges_onlyAcceptsReviewedSessionAndPromptsNextPriceConflict() =
        runTest(mainDispatcherRule.testDispatcher) {
            val auth = FakeAuthRepository().apply { seedAccount("uid_a", "a@test.vn", "Pass1234") }
            val users = FakeUserRepository()
            val carts = StrictMergeFakeCartRepository()
            val scope = CoroutineScope(mainDispatcherRule.testDispatcher + SupervisorJob())
            val manager = UserSessionManager(auth, users, carts, scope)

            try {
                runCurrent()
                val ownerA = CartOwner.Account("uid_a")
                assertTrue(
                    carts.addItem(
                        ownerA,
                        TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L),
                        1,
                        "N1",
                    ) is CartOperationResult.Success
                )
                assertTrue(
                    carts.addItem(
                        ownerA,
                        TestMenuFixtures.food(id = "food_002", priceVnd = 50_000L),
                        1,
                        "N2",
                    ) is CartOperationResult.Success
                )

                val g1 = (carts.startNewGuestSession() as CartOperationResult.Success).value
                carts.addItem(
                    g1,
                    TestMenuFixtures.food(id = "food_001", priceVnd = 95_000L),
                    1,
                    "N1",
                )
                manager.signIn("a@test.vn", "Pass1234")
                runCurrent()
                manager.signOut()
                runCurrent()

                val g2 = carts.getActiveGuestOwner()!!
                carts.addItem(
                    g2,
                    TestMenuFixtures.food(id = "food_002", priceVnd = 75_000L),
                    1,
                    "N2",
                )
                manager.signIn("a@test.vn", "Pass1234")
                runCurrent()
                val firstConflict =
                    (manager.sessionState.value as UserSessionState.Customer).mergeStatus
                        as GuestCartMergeStatus.Conflict
                assertEquals(g1.sessionId, firstConflict.guestSessionId)

                // Accept price change for G1 -> G1 merges, G2 MUST still prompt for its own price
                // change!
                manager.retryGuestCartMerge(acceptPriceChanges = true)
                runCurrent()
                val secondConflict =
                    (manager.sessionState.value as UserSessionState.Customer).mergeStatus
                        as GuestCartMergeStatus.Conflict
                assertEquals(g2.sessionId, secondConflict.guestSessionId)
                assertEquals(CartMergeConflictReason.PRICE_CONFLICT, secondConflict.reason)

                // Accept G2 -> both merged cleanly
                manager.retryGuestCartMerge(acceptPriceChanges = true)
                runCurrent()
                assertTrue(
                    (manager.sessionState.value as UserSessionState.Customer).mergeStatus
                        is GuestCartMergeStatus.Merged
                )
                val items = carts.getCartSnapshot(ownerA)
                assertEquals(2, items.first { it.foodId == "food_001" }.quantity)
                assertEquals(2, items.first { it.foodId == "food_002" }.quantity)
            } finally {
                scope.cancel()
            }
        }
}
