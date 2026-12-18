package com.example.foodapp.domain.session

import android.content.SharedPreferences
import com.example.foodapp.core.navigation.SessionViewModel
import com.example.foodapp.domain.model.AuthResult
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class Task54CartRecoveryAndDiscardRegressionTest {

    @get:Rule val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    private class FaultyCartRepository : FakeCartRepository() {
        private val receipts = LinkedHashMap<String, CartOwner.Account>()
        var failPendingReads: Boolean = false
        var failAllWrites: Boolean = false
        var suspendBeforeDiscard: CompletableDeferred<Unit>? = null
        var discardStarted: CompletableDeferred<Unit>? = null
        var mergeCallCount: Int = 0
            private set

        override suspend fun getPendingGuestOwnersForAccount(
            targetOwner: CartOwner.Account
        ): CartOperationResult<List<CartOwner.Guest>> {
            if (failPendingReads) {
                return CartOperationResult.StorageError(IllegalStateException("pending read fault"))
            }
            return super.getPendingGuestOwnersForAccount(targetOwner)
        }

        override suspend fun parkActiveGuestSessionForAccount(
            targetOwner: CartOwner.Account,
            startFreshGuest: Boolean,
        ): CartOperationResult<CartOwner.Guest?> {
            if (failAllWrites) {
                return CartOperationResult.StorageError(IllegalStateException("park write fault"))
            }
            return super.parkActiveGuestSessionForAccount(targetOwner, startFreshGuest)
        }

        override suspend fun startNewGuestSession(
            clearPreviousItems: Boolean
        ): CartOperationResult<CartOwner.Guest> {
            if (failAllWrites) {
                return CartOperationResult.StorageError(IllegalStateException("rotate write fault"))
            }
            return super.startNewGuestSession(clearPreviousItems)
        }

        override suspend fun discardPendingGuestSessionForAccount(
            guestSessionId: String,
            targetOwner: CartOwner.Account,
        ): CartOperationResult<Unit> {
            discardStarted?.complete(Unit)
            suspendBeforeDiscard?.await()
            if (failAllWrites) {
                return CartOperationResult.StorageError(
                    IllegalStateException("discard write fault")
                )
            }
            return super.discardPendingGuestSessionForAccount(guestSessionId, targetOwner)
        }

        override suspend fun claimAndMergeGuestCartToAccount(
            guestSessionId: String,
            targetOwner: CartOwner.Account,
            rejectOnPriceConflict: Boolean,
        ): CartMergeResult {
            mergeCallCount++
            if (failAllWrites) {
                return CartMergeResult.StorageError(IllegalStateException("merge write fault"))
            }
            val result = mergeGuestCartToAccount(guestSessionId, targetOwner, rejectOnPriceConflict)
            if (
                result is CartMergeResult.PriceChangedConflict ||
                    result is CartMergeResult.QuantityLimitExceeded ||
                    result is CartMergeResult.InvalidInput
            ) {
                if (getActiveGuestOwner()?.sessionId == guestSessionId) {
                    parkActiveGuestSessionForAccount(targetOwner, startFreshGuest = false)
                }
            }
            return result
        }

        override suspend fun mergeGuestCartToAccount(
            guestSessionId: String,
            targetOwner: CartOwner.Account,
            rejectOnPriceConflict: Boolean,
        ): CartMergeResult {
            if (failAllWrites) {
                return CartMergeResult.StorageError(IllegalStateException("merge write fault"))
            }
            receipts[guestSessionId]?.let { existingOwner ->
                return if (existingOwner == targetOwner) {
                    CartMergeResult.AlreadyMerged(guestSessionId, targetOwner, 0, 0)
                } else {
                    CartMergeResult.SessionConflict(guestSessionId, existingOwner)
                }
            }
            val pendingForOwner =
                when (val res = super.getPendingGuestOwnersForAccount(targetOwner)) {
                    is CartOperationResult.Success -> res.value
                    else -> emptyList()
                }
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

    private class ControllableCartIsolationLockStore : CartIsolationLockStore {
        private var stored: String? = null
        var failSet: Boolean = false
        var failClear: Boolean = false

        override fun getPendingOwnerKey(): String? = stored

        override fun setPendingOwnerKey(ownerKey: String): Boolean {
            if (failSet) return false
            stored = ownerKey
            return true
        }

        override fun clearPendingOwnerKey(): Boolean {
            if (failClear) return false
            stored = null
            return true
        }
    }

    private class FakeSharedPreferences(
        var commitResult: Boolean = true,
        var throwOnCommit: Boolean = false,
    ) : SharedPreferences {
        private val data = LinkedHashMap<String, Any?>()

        override fun getAll(): MutableMap<String, *> = LinkedHashMap(data)

        override fun getString(key: String?, defValue: String?): String? =
            (data[key] as? String) ?: defValue

        override fun getStringSet(
            key: String?,
            defValues: MutableSet<String>?,
        ): MutableSet<String>? = null

        override fun getInt(key: String?, defValue: Int): Int = defValue

        override fun getLong(key: String?, defValue: Long): Long = defValue

        override fun getFloat(key: String?, defValue: Float): Float = defValue

        override fun getBoolean(key: String?, defValue: Boolean): Boolean = defValue

        override fun contains(key: String?): Boolean = data.containsKey(key)

        override fun edit(): SharedPreferences.Editor =
            object : SharedPreferences.Editor {
                private val pendingPut = LinkedHashMap<String, Any?>()
                private val pendingRemove = LinkedHashSet<String>()

                override fun putString(key: String?, value: String?): SharedPreferences.Editor {
                    if (key != null) pendingPut[key] = value
                    return this
                }

                override fun putStringSet(
                    key: String?,
                    values: MutableSet<String>?,
                ): SharedPreferences.Editor = this

                override fun putInt(key: String?, value: Int): SharedPreferences.Editor = this

                override fun putLong(key: String?, value: Long): SharedPreferences.Editor = this

                override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = this

                override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor =
                    this

                override fun remove(key: String?): SharedPreferences.Editor {
                    if (key != null) pendingRemove.add(key)
                    return this
                }

                override fun clear(): SharedPreferences.Editor {
                    pendingRemove.addAll(data.keys)
                    return this
                }

                override fun commit(): Boolean {
                    if (throwOnCommit) throw IllegalStateException("disk full")
                    if (!commitResult) return false
                    pendingRemove.forEach { data.remove(it) }
                    pendingPut.forEach { (k, v) -> data[k] = v }
                    return true
                }

                override fun apply() {
                    commit()
                }
            }

        override fun registerOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?
        ) {}

        override fun unregisterOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?
        ) {}
    }

    @Test
    fun p101_pendingReadFailureOnSignIn_directSwitchToB_andRestartWithoutAuth_isolatesACartAndRecoversOnce() =
        runTest(mainDispatcherRule.testDispatcher) {
            val auth =
                FakeAuthRepository().apply {
                    seedAccount("uid_a", "a@test.vn", "Pass1234")
                    seedAccount("uid_b", "b@test.vn", "Pass1234")
                }
            val users = FakeUserRepository()
            val carts = FaultyCartRepository()
            val lockStore = InMemoryCartIsolationLockStore()
            val scope1 = CoroutineScope(mainDispatcherRule.testDispatcher + SupervisorJob())
            val manager1 =
                UserSessionManager(
                    authRepository = auth,
                    userRepository = users,
                    cartRepository = carts,
                    applicationScope = scope1,
                    clockMillis = System::currentTimeMillis,
                    cartIsolationLockStore = lockStore,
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

                // Pending list query fails on sign-in A, while park still succeeds
                carts.failPendingReads = true
                assertEquals(
                    AuthResult.Success(UserRole.CUSTOMER),
                    manager1.signIn("a@test.vn", "Pass1234"),
                )
                runCurrent()
                val failedA =
                    (manager1.sessionState.value as UserSessionState.Customer).mergeStatus
                        as GuestCartMergeStatus.Failed
                assertEquals("", failedA.guestSessionId)

                // Direct account switch A -> B without signOut() MUST NOT leak A's cart to B
                carts.failPendingReads = false
                assertEquals(
                    AuthResult.Success(UserRole.CUSTOMER),
                    manager1.signIn("b@test.vn", "Pass1234"),
                )
                runCurrent()
                assertEquals(
                    GuestCartMergeStatus.None,
                    (manager1.sessionState.value as UserSessionState.Customer).mergeStatus,
                )
                assertTrue(carts.getCartSnapshot(CartOwner.Account("uid_b")).isEmpty())
            } finally {
                scope1.cancel()
            }

            // Simulate process restart with Auth lost (logged out externally -> Guest startup)
            auth.signOut()
            val scope2 = CoroutineScope(mainDispatcherRule.testDispatcher + SupervisorJob())
            val manager2 =
                UserSessionManager(
                    authRepository = auth,
                    userRepository = users,
                    cartRepository = carts,
                    applicationScope = scope2,
                    clockMillis = System::currentTimeMillis,
                    cartIsolationLockStore = lockStore,
                )
            try {
                runCurrent()
                assertEquals(UserSessionState.Guest, manager2.sessionState.value)
                val activeGuestAfterRestart = carts.getActiveGuestOwner()
                assertTrue(
                    activeGuestAfterRestart == null ||
                        carts.getCartSnapshot(activeGuestAfterRestart).isEmpty()
                )

                // A signs back in -> recovers & merges PRIVATE_A exactly once
                assertEquals(
                    AuthResult.Success(UserRole.CUSTOMER),
                    manager2.signIn("a@test.vn", "Pass1234"),
                )
                runCurrent()
                val itemsA = carts.getCartSnapshot(CartOwner.Account("uid_a"))
                assertEquals(1, itemsA.size)
                assertEquals("PRIVATE_A", itemsA.first().note)
                assertEquals(2, itemsA.first().quantity)

                // Re-login A -> idempotent (no duplicate merge)
                manager2.signOut()
                runCurrent()
                assertEquals(
                    AuthResult.Success(UserRole.CUSTOMER),
                    manager2.signIn("a@test.vn", "Pass1234"),
                )
                runCurrent()
                assertEquals(2, carts.getCartSnapshot(CartOwner.Account("uid_a")).first().quantity)
            } finally {
                scope2.cancel()
            }
        }

    @Test
    fun p101_pendingReadAndParkBothFail_engagesRecoveryLock_blocksGuestAndDirectSwitchB_untilRecovered() =
        runTest(mainDispatcherRule.testDispatcher) {
            val auth =
                FakeAuthRepository().apply {
                    seedAccount("uid_a", "a@test.vn", "Pass1234")
                    seedAccount("uid_b", "b@test.vn", "Pass1234")
                }
            val users = FakeUserRepository()
            val carts = FaultyCartRepository()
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

                // Both pending read AND park fail -> durable recovery lock engaged for uid_a
                carts.failPendingReads = true
                carts.failAllWrites = true
                assertEquals(
                    AuthResult.Success(UserRole.CUSTOMER),
                    manager.signIn("a@test.vn", "Pass1234"),
                )
                runCurrent()
                val lock = manager.cartIsolationState.value as CartIsolationState.RecoveryRequired
                assertEquals(CartOwner.Account("uid_a"), lock.ownerToIsolate)
                assertEquals("user:uid_a", lockStore.getPendingOwnerKey())

                // Direct switch to B while DB recovers -> lock parks g1 under A, B gets nothing
                carts.failPendingReads = false
                carts.failAllWrites = false
                assertEquals(
                    AuthResult.Success(UserRole.CUSTOMER),
                    manager.signIn("b@test.vn", "Pass1234"),
                )
                runCurrent()
                assertTrue(carts.getCartSnapshot(CartOwner.Account("uid_b")).isEmpty())
                assertEquals(CartIsolationState.Clear, manager.cartIsolationState.value)
                assertNull(lockStore.getPendingOwnerKey())

                // Sign out to Guest -> clean empty guest
                manager.signOut()
                runCurrent()
                val freshGuest = carts.getActiveGuestOwner()!!
                assertNotEquals(g1.sessionId, freshGuest.sessionId)
                assertTrue(carts.getCartSnapshot(freshGuest).isEmpty())
                assertTrue(cartUseCase.isOwnerCurrentlyAllowed(freshGuest))

                // Sign in A -> recovers g1 exactly once
                assertEquals(
                    AuthResult.Success(UserRole.CUSTOMER),
                    manager.signIn("a@test.vn", "Pass1234"),
                )
                runCurrent()
                val aItems = carts.getCartSnapshot(CartOwner.Account("uid_a"))
                assertEquals(1, aItems.size)
                assertEquals("PRIVATE_A", aItems.first().note)
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun p201_discardWithUnknownId_returnsInvalidInput_preservesOlderPendingCart_andDoesNotMergeActiveGuest() =
        runTest(mainDispatcherRule.testDispatcher) {
            val auth = FakeAuthRepository().apply { seedAccount("uid_a", "a@test.vn", "Pass1234") }
            val users = FakeUserRepository()
            val carts = FaultyCartRepository()
            val scope = CoroutineScope(mainDispatcherRule.testDispatcher + SupervisorJob())
            val manager =
                UserSessionManager(
                    authRepository = auth,
                    userRepository = users,
                    cartRepository = carts,
                    applicationScope = scope,
                    clockMillis = System::currentTimeMillis,
                )

            try {
                runCurrent()
                // Seed A with existing food_001 @ 89k so G1 triggers PRICE_CONFLICT
                assertTrue(
                    carts.addItem(
                        CartOwner.Account("uid_a"),
                        TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L),
                        1,
                        "PRIVATE_A",
                    ) is CartOperationResult.Success
                )
                val g1 = (carts.startNewGuestSession() as CartOperationResult.Success).value
                assertTrue(
                    carts.addItem(
                        g1,
                        TestMenuFixtures.food(id = "food_001", priceVnd = 95_000L),
                        2,
                        "PRIVATE_A",
                    ) is CartOperationResult.Success
                )
                assertEquals(
                    AuthResult.Success(UserRole.CUSTOMER),
                    manager.signIn("a@test.vn", "Pass1234"),
                )
                runCurrent()
                assertTrue(
                    (manager.sessionState.value as UserSessionState.Customer).mergeStatus
                        is GuestCartMergeStatus.Conflict
                )
                manager.signOut()
                runCurrent()

                // Guest G2 adds SECOND_GUEST
                val g2 = carts.getActiveGuestOwner()!!
                assertNotEquals(g1.sessionId, g2.sessionId)
                assertTrue(
                    carts.addItem(
                        g2,
                        TestMenuFixtures.food(id = "food_002", priceVnd = 45_000L),
                        1,
                        "SECOND_GUEST",
                    ) is CartOperationResult.Success
                )

                // Pending read fails on A sign-in -> status is Failed(guestSessionId = "")
                carts.failPendingReads = true
                assertEquals(
                    AuthResult.Success(UserRole.CUSTOMER),
                    manager.signIn("a@test.vn", "Pass1234"),
                )
                runCurrent()
                val failedStatus =
                    (manager.sessionState.value as UserSessionState.Customer).mergeStatus
                        as GuestCartMergeStatus.Failed
                assertEquals("", failedStatus.guestSessionId)

                // DB recovers; user calls discardPendingGuestCart() without explicit ID
                carts.failPendingReads = false
                val mergesBeforeDiscard = carts.mergeCallCount
                val discardRes = manager.discardPendingGuestCart()
                assertTrue(
                    "Expected InvalidInput when target guestSessionId is unknown, got $discardRes",
                    discardRes is CartOperationResult.InvalidInput,
                )
                assertEquals(
                    "Discard MUST NEVER trigger a merge",
                    mergesBeforeDiscard,
                    carts.mergeCallCount,
                )

                // Older G1 (PRIVATE_A) AND parked G2 (SECOND_GUEST) are BOTH still preserved!
                val pendingForA =
                    (carts.getPendingGuestOwnersForAccount(CartOwner.Account("uid_a"))
                            as CartOperationResult.Success)
                        .value
                assertEquals(
                    setOf(g1.sessionId, g2.sessionId),
                    pendingForA.map { it.sessionId }.toSet(),
                )
                assertFalse(
                    carts.getCartSnapshot(CartOwner.Account("uid_a")).any {
                        it.note == "SECOND_GUEST"
                    }
                )
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun p201_discardAfterWriteFailure_recoversUnparkedActiveSession_discardsWithoutMerging() =
        runTest(mainDispatcherRule.testDispatcher) {
            val auth = FakeAuthRepository().apply { seedAccount("uid_a", "a@test.vn", "Pass1234") }
            val users = FakeUserRepository()
            val carts = FaultyCartRepository()
            val scope = CoroutineScope(mainDispatcherRule.testDispatcher + SupervisorJob())
            val manager =
                UserSessionManager(
                    authRepository = auth,
                    userRepository = users,
                    cartRepository = carts,
                    applicationScope = scope,
                    clockMillis = System::currentTimeMillis,
                )

            try {
                runCurrent()
                val g1 = (carts.startNewGuestSession() as CartOperationResult.Success).value
                assertTrue(
                    carts.addItem(
                        g1,
                        TestMenuFixtures.food(id = "food_001", priceVnd = 95_000L),
                        2,
                        "UNPARKED_ACTIVE",
                    ) is CartOperationResult.Success
                )

                // Pending read succeeds, but merge/park writes fail -> Failed(g1.sessionId)
                carts.failAllWrites = true
                assertEquals(
                    AuthResult.Success(UserRole.CUSTOMER),
                    manager.signIn("a@test.vn", "Pass1234"),
                )
                runCurrent()
                val failed =
                    (manager.sessionState.value as UserSessionState.Customer).mergeStatus
                        as GuestCartMergeStatus.Failed
                assertEquals(g1.sessionId, failed.guestSessionId)

                // Writes recover -> explicit discard recovers/parks g1 under A and deletes ONLY g1
                carts.failAllWrites = false
                val mergesBeforeDiscard = carts.mergeCallCount
                val discardRes = manager.discardPendingGuestCart(g1.sessionId)
                assertTrue(discardRes is CartOperationResult.Success)
                assertEquals(
                    "Discard MUST NOT merge UNPARKED_ACTIVE into Account A",
                    mergesBeforeDiscard,
                    carts.mergeCallCount,
                )
                assertTrue(carts.getCartSnapshot(CartOwner.Account("uid_a")).isEmpty())
                assertTrue(carts.getCartSnapshot(g1).isEmpty())
                assertEquals(
                    GuestCartMergeStatus.None,
                    (manager.sessionState.value as UserSessionState.Customer).mergeStatus,
                )
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun p201_multiPendingDoubleClickAndAccountSwitch_discardsExactSessionAndAbortsStaleOwner() =
        runTest(mainDispatcherRule.testDispatcher) {
            val auth =
                FakeAuthRepository().apply {
                    seedAccount("uid_a", "a@test.vn", "Pass1234")
                    seedAccount("uid_b", "b@test.vn", "Pass1234")
                }
            val users = FakeUserRepository()
            val carts = FaultyCartRepository()
            val scope = CoroutineScope(mainDispatcherRule.testDispatcher + SupervisorJob())
            val manager =
                UserSessionManager(
                    authRepository = auth,
                    userRepository = users,
                    cartRepository = carts,
                    applicationScope = scope,
                    clockMillis = System::currentTimeMillis,
                )

            try {
                runCurrent()
                // Seed Account A so BOTH G1 and G2 hit PRICE_CONFLICT
                assertTrue(
                    carts.addItem(
                        CartOwner.Account("uid_a"),
                        TestMenuFixtures.food(id = "food_001", priceVnd = 50_000L),
                        1,
                        "N1",
                    ) is CartOperationResult.Success
                )
                assertTrue(
                    carts.addItem(
                        CartOwner.Account("uid_a"),
                        TestMenuFixtures.food(id = "food_002", priceVnd = 60_000L),
                        1,
                        "N2",
                    ) is CartOperationResult.Success
                )

                val g1 = (carts.startNewGuestSession() as CartOperationResult.Success).value
                carts.addItem(
                    g1,
                    TestMenuFixtures.food(id = "food_001", priceVnd = 55_000L),
                    2,
                    "N1",
                )
                assertEquals(
                    AuthResult.Success(UserRole.CUSTOMER),
                    manager.signIn("a@test.vn", "Pass1234"),
                )
                runCurrent()
                manager.signOut()
                runCurrent()

                val g2 = carts.getActiveGuestOwner()!!
                carts.addItem(
                    g2,
                    TestMenuFixtures.food(id = "food_002", priceVnd = 65_000L),
                    3,
                    "N2",
                )
                assertEquals(
                    AuthResult.Success(UserRole.CUSTOMER),
                    manager.signIn("a@test.vn", "Pass1234"),
                )
                runCurrent()

                val stateA = manager.sessionState.value as UserSessionState.Customer
                val genA = manager.currentSessionGeneration
                val firstConflict = stateA.mergeStatus as GuestCartMergeStatus.Conflict
                val firstId = firstConflict.guestSessionId
                val secondId = if (firstId == g1.sessionId) g2.sessionId else g1.sessionId

                // Double-click discard on firstId: 1st succeeds & advances to secondId; 2nd returns
                // SessionInactive and NEVER deletes secondId!
                val d1 =
                    manager.discardPendingGuestCart(
                        guestSessionId = firstId,
                        expectedUid = "uid_a",
                        expectedGeneration = genA,
                    )
                assertTrue(d1 is CartOperationResult.Success)
                val secondConflict =
                    (manager.sessionState.value as UserSessionState.Customer).mergeStatus
                        as GuestCartMergeStatus.Conflict
                assertEquals(secondId, secondConflict.guestSessionId)

                val d2Duplicate =
                    manager.discardPendingGuestCart(
                        guestSessionId = firstId,
                        expectedUid = "uid_a",
                        expectedGeneration = genA,
                    )
                assertTrue(
                    "Duplicate click on already-discarded session must return SessionInactive, got $d2Duplicate",
                    d2Duplicate is CartOperationResult.SessionInactive,
                )
                // secondId is still intact!
                val remaining =
                    (carts.getPendingGuestOwnersForAccount(CartOwner.Account("uid_a"))
                            as CartOperationResult.Success)
                        .value
                assertEquals(listOf(CartOwner.Guest(secondId)), remaining)

                // Stale UID or generation -> WriteAborted without touching pending cart
                val wrongUidRes =
                    manager.discardPendingGuestCart(
                        guestSessionId = secondId,
                        expectedUid = "uid_b",
                        expectedGeneration = genA,
                    )
                assertTrue(wrongUidRes is CartOperationResult.WriteAborted)

                val wrongGenRes =
                    manager.discardPendingGuestCart(
                        guestSessionId = secondId,
                        expectedUid = "uid_a",
                        expectedGeneration = genA - 1,
                    )
                assertTrue(wrongGenRes is CartOperationResult.WriteAborted)

                // Account switch while discard is suspended -> queued discard with A's UID/gen
                // aborts cleanly and does not affect B
                val vm = SessionViewModel(manager)
                val gate = CompletableDeferred<Unit>()
                val started = CompletableDeferred<Unit>()
                carts.suspendBeforeDiscard = gate
                carts.discardStarted = started

                val inFlightDiscard = async {
                    manager.discardPendingGuestCart(
                        guestSessionId = secondId,
                        expectedUid = "uid_a",
                        expectedGeneration = genA,
                    )
                }
                started.await()

                // Blank ID via SessionViewModel is a strict no-op
                vm.discardPendingGuestCart("")
                vm.discardPendingGuestCart("   ")

                // Switch to B while discard is in flight (will queue behind mutex until gate opens)
                val switchToB = async { manager.signIn("b@test.vn", "Pass1234") }
                gate.complete(Unit)
                assertTrue(inFlightDiscard.await() is CartOperationResult.Success)
                assertEquals(AuthResult.Success(UserRole.CUSTOMER), switchToB.await())
                runCurrent()
                assertTrue(carts.getCartSnapshot(CartOwner.Account("uid_b")).isEmpty())
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun p301_sharedPrefsCartIsolationLockStore_checksCommitBooleanAndExceptionsForSetAndClear() {
        val prefs = FakeSharedPreferences(commitResult = true, throwOnCommit = false)
        val store = SharedPrefsCartIsolationLockStore(prefs)

        assertNull(store.getPendingOwnerKey())
        assertTrue(store.setPendingOwnerKey("user:uid_a"))
        assertEquals("user:uid_a", store.getPendingOwnerKey())

        // Write failure (commit returns false) -> returns false and does not overwrite stored value
        prefs.commitResult = false
        assertFalse(store.setPendingOwnerKey("user:uid_b"))
        assertEquals("user:uid_a", store.getPendingOwnerKey())

        // Clear failure (commit returns false) -> returns false and preserves stored lock key
        assertFalse(store.clearPendingOwnerKey())
        assertEquals("user:uid_a", store.getPendingOwnerKey())

        // Exception during commit on set & clear -> returns false without crashing
        prefs.commitResult = true
        prefs.throwOnCommit = true
        assertFalse(store.setPendingOwnerKey("user:uid_c"))
        assertFalse(store.clearPendingOwnerKey())
        assertEquals("user:uid_a", store.getPendingOwnerKey())

        // Recovery -> clear returns true and key becomes null
        prefs.throwOnCommit = false
        assertTrue(store.clearPendingOwnerKey())
        assertNull(store.getPendingOwnerKey())
    }

    @Test
    fun p301_userSessionManager_failsClosedWhenLockCommitFailsOnSetOrClear() =
        runTest(mainDispatcherRule.testDispatcher) {
            val auth =
                FakeAuthRepository().apply {
                    seedAccount("uid_a", "a@test.vn", "Pass1234")
                    seedAccount("uid_b", "b@test.vn", "Pass1234")
                }
            val users = FakeUserRepository()
            val carts = FaultyCartRepository()
            val lockStore = ControllableCartIsolationLockStore()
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
                carts.addItem(
                    g1,
                    TestMenuFixtures.food(id = "food_001", priceVnd = 95_000L),
                    2,
                    "PRIVATE_A",
                )

                // Both Room AND SharedPreferences.commit() fail on signIn + signOut
                carts.failAllWrites = true
                lockStore.failSet = true
                assertEquals(
                    AuthResult.Success(UserRole.CUSTOMER),
                    manager.signIn("a@test.vn", "Pass1234"),
                )
                runCurrent()
                manager.signOut()
                runCurrent()

                // Even though SharedPrefs write failed, in-memory fail-closed RecoveryRequired
                // blocks Guest and B from reading or merging g1!
                assertEquals(UserSessionState.Guest, manager.sessionState.value)
                assertTrue(manager.cartIsolationState.value is CartIsolationState.RecoveryRequired)
                val blockedState =
                    cartUseCase.observeCartStateVerifiedOnStart().first {
                        it is ActiveGuestCartState.ReadError
                    }
                assertEquals(0, blockedState.badgeQuantity)
                assertEquals(
                    LiveCartOwnerResolution.Unavailable,
                    cartUseCase.resolveCurrentLiveCartOwner(),
                )

                // Room recovers, but clearing SharedPrefs lock fails -> stays RecoveryRequired!
                carts.failAllWrites = false
                lockStore.failSet = false
                lockStore.failClear = true
                assertFalse(
                    "Recovery must fail closed when lockStore.clearPendingOwnerKey() returns false",
                    manager.attemptCartIsolationRecovery(),
                )
                assertTrue(manager.cartIsolationState.value is CartIsolationState.RecoveryRequired)

                // SharedPrefs clear recovers -> recovery completes and unlocks cleanly
                lockStore.failClear = false
                assertTrue(manager.attemptCartIsolationRecovery())
                assertEquals(CartIsolationState.Clear, manager.cartIsolationState.value)
                assertNull(lockStore.getPendingOwnerKey())
            } finally {
                scope.cancel()
            }
        }
}
