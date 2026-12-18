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
import com.example.foodapp.domain.repository.AuthRepository
import com.example.foodapp.domain.repository.CartRepository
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
class Task55CartIsolationAndSessionRaceRegressionTest {

    @get:Rule val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    private class StrictMergeFakeCartRepository : FakeCartRepository() {
        private val receipts = LinkedHashMap<String, CartOwner.Account>()
        var failAllWrites: Boolean = false
        private val mergeCallsByOwner = LinkedHashMap<CartOwner.Account, Int>()

        fun mergeCallsFor(owner: CartOwner.Account): Int = mergeCallsByOwner[owner] ?: 0

        override suspend fun parkActiveGuestSessionForAccount(
            targetOwner: CartOwner.Account,
            startFreshGuest: Boolean,
        ): CartOperationResult<CartOwner.Guest?> {
            if (failAllWrites) {
                return CartOperationResult.StorageError(IllegalStateException("park fault"))
            }
            return super.parkActiveGuestSessionForAccount(targetOwner, startFreshGuest)
        }

        override suspend fun startNewGuestSession(
            clearPreviousItems: Boolean
        ): CartOperationResult<CartOwner.Guest> {
            if (failAllWrites) {
                return CartOperationResult.StorageError(IllegalStateException("rotate fault"))
            }
            return super.startNewGuestSession(clearPreviousItems)
        }

        override suspend fun claimAndMergeGuestCartToAccount(
            guestSessionId: String,
            targetOwner: CartOwner.Account,
            rejectOnPriceConflict: Boolean,
        ): CartMergeResult {
            mergeCallsByOwner[targetOwner] = (mergeCallsByOwner[targetOwner] ?: 0) + 1
            if (failAllWrites) {
                return CartMergeResult.StorageError(IllegalStateException("claim fault"))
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
                return CartMergeResult.StorageError(IllegalStateException("merge fault"))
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

    private class TypedFakeSharedPreferences : SharedPreferences {
        val rawMap = LinkedHashMap<String, Any?>()
        var throwOnRead: Boolean = false
        var commitResult: Boolean = true

        override fun getAll(): MutableMap<String, *> = LinkedHashMap(rawMap)

        override fun getString(key: String?, defValue: String?): String? {
            if (throwOnRead) throw IllegalStateException("prefs I/O read failure")
            if (!rawMap.containsKey(key)) return defValue
            val value = rawMap[key] ?: return defValue
            if (value !is String) {
                throw ClassCastException("Expected String for key=$key, got ${value::class.java}")
            }
            return value
        }

        override fun getStringSet(
            key: String?,
            defValues: MutableSet<String>?,
        ): MutableSet<String>? = defValues

        override fun getInt(key: String?, defValue: Int): Int = (rawMap[key] as? Int) ?: defValue

        override fun getLong(key: String?, defValue: Long): Long =
            (rawMap[key] as? Long) ?: defValue

        override fun getFloat(key: String?, defValue: Float): Float =
            (rawMap[key] as? Float) ?: defValue

        override fun getBoolean(key: String?, defValue: Boolean): Boolean =
            (rawMap[key] as? Boolean) ?: defValue

        override fun contains(key: String?): Boolean {
            if (throwOnRead) throw IllegalStateException("prefs I/O contains failure")
            return rawMap.containsKey(key)
        }

        override fun edit(): SharedPreferences.Editor =
            object : SharedPreferences.Editor {
                private val puts = LinkedHashMap<String, Any?>()
                private val removes = LinkedHashSet<String>()

                override fun putString(key: String?, value: String?): SharedPreferences.Editor {
                    if (key != null) puts[key] = value
                    return this
                }

                override fun putStringSet(
                    key: String?,
                    values: MutableSet<String>?,
                ): SharedPreferences.Editor = this

                override fun putInt(key: String?, value: Int): SharedPreferences.Editor {
                    if (key != null) puts[key] = value
                    return this
                }

                override fun putLong(key: String?, value: Long): SharedPreferences.Editor = this

                override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = this

                override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor =
                    this

                override fun remove(key: String?): SharedPreferences.Editor {
                    if (key != null) removes.add(key)
                    return this
                }

                override fun clear(): SharedPreferences.Editor {
                    removes.addAll(rawMap.keys)
                    return this
                }

                override fun commit(): Boolean {
                    if (!commitResult) return false
                    removes.forEach { rawMap.remove(it) }
                    puts.forEach { (k, v) -> rawMap[k] = v }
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
    fun p101_roomRecoversBeforeSignOut_parksDurablyBeforeAuthCleared_andRecoversOnceForA() =
        runTest(mainDispatcherRule.testDispatcher) {
            val auth =
                FakeAuthRepository().apply {
                    seedAccount("uid_a", "a@test.vn", "Pass1234")
                    seedAccount("uid_b", "b@test.vn", "Pass1234")
                }
            val users = FakeUserRepository()
            val carts = StrictMergeFakeCartRepository()
            val pauseAfterAuthSignOut = CompletableDeferred<Unit>()
            val resumeAfterAuthSignOut = CompletableDeferred<Unit>()
            val authWrapper =
                object : AuthRepository by auth {
                    override suspend fun signOut(): AuthResult<Unit> {
                        val res = auth.signOut()
                        pauseAfterAuthSignOut.complete(Unit)
                        resumeAfterAuthSignOut.await()
                        return res
                    }
                }
            val failingLock =
                object : CartIsolationLockStore {
                    override fun getPendingOwnerKey(): String? = null

                    override fun setPendingOwnerKey(ownerKey: String): Boolean = false

                    override fun clearPendingOwnerKey(): Boolean = true
                }

            val scope1 = CoroutineScope(SupervisorJob() + mainDispatcherRule.testDispatcher)
            val m1 = UserSessionManager(authWrapper, users, carts, scope1, failingLock)
            runCurrent()

            val g1 = (carts.startNewGuestSession() as CartOperationResult.Success).value
            assertTrue(
                carts.addItem(
                    g1,
                    TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L),
                    2,
                    "PRIVATE_A",
                ) is CartOperationResult.Success
            )

            // Both Room and lockStore fail during signIn(A) -> RAM RecoveryRequired(A)
            carts.failAllWrites = true
            assertEquals(AuthResult.Success(UserRole.CUSTOMER), m1.signIn("a@test.vn", "Pass1234"))
            runCurrent()
            assertTrue(m1.cartIsolationState.value is CartIsolationState.RecoveryRequired)

            // Room recovers BEFORE signOut(); simulate crash right after authRepository.signOut()
            carts.failAllWrites = false
            val logoutJob = scope1.async { m1.signOut() }
            runCurrent()
            assertTrue(pauseAfterAuthSignOut.isCompleted)
            assertNull(auth.currentUser())
            scope1.cancel()
            runCurrent()
            assertTrue(logoutJob.isCancelled)

            // Restart manager2 -> Guest active cart MUST be clean/empty, B gets nothing, A recovers
            // PRIVATE_A exactly once
            val scope2 = CoroutineScope(SupervisorJob() + mainDispatcherRule.testDispatcher)
            val m2 = UserSessionManager(auth, users, carts, scope2, failingLock)
            try {
                runCurrent()
                assertEquals(UserSessionState.Guest, m2.sessionState.value)
                assertEquals(CartIsolationState.Clear, m2.cartIsolationState.value)
                val activeAfterRestart = carts.getActiveGuestOwner()
                assertTrue(
                    activeAfterRestart == null ||
                        carts.getCartSnapshot(activeAfterRestart).isEmpty()
                )

                assertEquals(
                    AuthResult.Success(UserRole.CUSTOMER),
                    m2.signIn("b@test.vn", "Pass1234"),
                )
                runCurrent()
                assertTrue(carts.getCartSnapshot(CartOwner.Account("uid_b")).isEmpty())
                m2.signOut()
                runCurrent()

                assertEquals(
                    AuthResult.Success(UserRole.CUSTOMER),
                    m2.signIn("a@test.vn", "Pass1234"),
                )
                runCurrent()
                val aItems = carts.getCartSnapshot(CartOwner.Account("uid_a"))
                assertEquals(1, aItems.size)
                assertEquals("PRIVATE_A", aItems.single().note)
                assertEquals(2, aItems.single().quantity)

                // Re-login A is idempotent (merged exactly once)
                m2.signOut()
                runCurrent()
                assertEquals(
                    AuthResult.Success(UserRole.CUSTOMER),
                    m2.signIn("a@test.vn", "Pass1234"),
                )
                runCurrent()
                assertEquals(2, carts.getCartSnapshot(CartOwner.Account("uid_a")).single().quantity)
            } finally {
                scope2.cancel()
            }
        }

    @Test
    fun p101_lockStoreRecoversWhileRoomStillDown_persistsLockBeforeAuthSignOut_andBlocksGuestAndB() =
        runTest(mainDispatcherRule.testDispatcher) {
            val auth =
                FakeAuthRepository().apply {
                    seedAccount("uid_a", "a@test.vn", "Pass1234")
                    seedAccount("uid_b", "b@test.vn", "Pass1234")
                }
            val users = FakeUserRepository()
            val carts = StrictMergeFakeCartRepository()
            val pauseAfterAuthSignOut = CompletableDeferred<Unit>()
            val resumeAfterAuthSignOut = CompletableDeferred<Unit>()
            val authWrapper =
                object : AuthRepository by auth {
                    override suspend fun signOut(): AuthResult<Unit> {
                        val res = auth.signOut()
                        pauseAfterAuthSignOut.complete(Unit)
                        resumeAfterAuthSignOut.await()
                        return res
                    }
                }
            val prefs = TypedFakeSharedPreferences().apply { commitResult = false }
            val lockStore = SharedPrefsCartIsolationLockStore(prefs)

            val scope1 = CoroutineScope(SupervisorJob() + mainDispatcherRule.testDispatcher)
            val m1 = UserSessionManager(authWrapper, users, carts, scope1, lockStore)
            runCurrent()

            val g1 = (carts.startNewGuestSession() as CartOperationResult.Success).value
            carts.addItem(
                g1,
                TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L),
                2,
                "PRIVATE_A",
            )

            // Both Room and lockStore fail on signIn(A)
            carts.failAllWrites = true
            assertEquals(AuthResult.Success(UserRole.CUSTOMER), m1.signIn("a@test.vn", "Pass1234"))
            runCurrent()
            assertTrue(m1.cartIsolationState.value is CartIsolationState.RecoveryRequired)
            assertEquals(CartIsolationLockReadResult.Missing, lockStore.readPendingOwnerKey())

            // LockStore becomes writable BEFORE signOut() while Room stays down
            prefs.commitResult = true
            scope1.async { m1.signOut() }
            runCurrent()
            assertTrue(pauseAfterAuthSignOut.isCompleted)
            assertNull(auth.currentUser())
            // Durable lock MUST ALREADY be committed before authRepository.signOut()!
            assertEquals(
                CartIsolationLockReadResult.Present("user:uid_a"),
                lockStore.readPendingOwnerKey(),
            )
            scope1.cancel()
            runCurrent()

            // Restart while Room is still down -> Guest & B remain blocked; once Room recovers A
            // gets PRIVATE_A once
            val scope2 = CoroutineScope(SupervisorJob() + mainDispatcherRule.testDispatcher)
            val m2 = UserSessionManager(auth, users, carts, scope2, lockStore)
            try {
                runCurrent()
                assertEquals(UserSessionState.Guest, m2.sessionState.value)
                assertTrue(m2.cartIsolationState.value is CartIsolationState.RecoveryRequired)

                assertEquals(
                    AuthResult.Success(UserRole.CUSTOMER),
                    m2.signIn("b@test.vn", "Pass1234"),
                )
                runCurrent()
                assertTrue(carts.getCartSnapshot(CartOwner.Account("uid_b")).isEmpty())
                m2.signOut()
                runCurrent()

                // Room recovers -> recovery parks g1 under uid_a and clears lock
                carts.failAllWrites = false
                assertTrue(m2.attemptCartIsolationRecovery())
                assertEquals(CartIsolationState.Clear, m2.cartIsolationState.value)
                assertEquals(
                    AuthResult.Success(UserRole.CUSTOMER),
                    m2.signIn("a@test.vn", "Pass1234"),
                )
                runCurrent()
                assertEquals(
                    "PRIVATE_A",
                    carts.getCartSnapshot(CartOwner.Account("uid_a")).single().note,
                )
            } finally {
                scope2.cancel()
            }
        }

    @Test
    fun p201_discardSuspendedDuringPendingLookup_concurrentSignInBOrSignOut_abortsWithoutDeletingOrMerging() =
        runTest(mainDispatcherRule.testDispatcher) {
            val auth =
                FakeAuthRepository().apply {
                    seedAccount("uid_a", "a@test.vn", "Pass1234")
                    seedAccount("uid_b", "b@test.vn", "Pass1234")
                }
            val users = FakeUserRepository()
            val carts = StrictMergeFakeCartRepository()
            val ownerA = CartOwner.Account("uid_a")
            var pause: CompletableDeferred<Unit>? = null
            var resume: CompletableDeferred<Unit>? = null
            val wrapper =
                object : CartRepository by carts {
                    override suspend fun getPendingGuestOwnersForAccount(
                        targetOwner: CartOwner.Account
                    ): CartOperationResult<List<CartOwner.Guest>> {
                        if (targetOwner == ownerA && pause != null && resume != null) {
                            pause!!.complete(Unit)
                            resume!!.await()
                        }
                        return carts.getPendingGuestOwnersForAccount(targetOwner)
                    }
                }

            val scope = CoroutineScope(SupervisorJob() + mainDispatcherRule.testDispatcher)
            val m = UserSessionManager(auth, users, wrapper, scope)
            try {
                runCurrent()
                // Seed A so G1 triggers PRICE_CONFLICT
                carts.addItem(
                    ownerA,
                    TestMenuFixtures.food(id = "food_001", priceVnd = 79_000L),
                    1,
                    "PRIVATE_A",
                )
                val g1 = (carts.startNewGuestSession() as CartOperationResult.Success).value
                carts.addItem(
                    g1,
                    TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L),
                    2,
                    "PRIVATE_A",
                )
                assertEquals(
                    AuthResult.Success(UserRole.CUSTOMER),
                    m.signIn("a@test.vn", "Pass1234"),
                )
                runCurrent()
                val conflict =
                    (m.sessionState.value as UserSessionState.Customer).mergeStatus
                        as GuestCartMergeStatus.Conflict
                assertEquals(g1.sessionId, conflict.guestSessionId)

                // Scenario 1: Concurrent signIn(B) while discard is paused on pending lookup
                val gen1 = m.currentSessionGeneration
                val mergesForABefore1 = carts.mergeCallsFor(ownerA)
                pause = CompletableDeferred()
                resume = CompletableDeferred()
                val discard1 = async { m.discardPendingGuestCart(g1.sessionId, "uid_a", gen1) }
                runCurrent()
                assertTrue(pause!!.isCompleted)

                val loginB = async { m.signIn("b@test.vn", "Pass1234") }
                runCurrent()
                assertEquals("uid_b", auth.currentUser()?.uid)
                assertNotEquals(gen1, m.currentSessionGeneration)

                resume!!.complete(Unit)
                pause = null
                resume = null
                runCurrent()

                assertEquals(CartOperationResult.WriteAborted, discard1.await())
                assertEquals(AuthResult.Success(UserRole.CUSTOMER), loginB.await())
                assertEquals(mergesForABefore1, carts.mergeCallsFor(ownerA))
                assertEquals(listOf("PRIVATE_A"), carts.getCartSnapshot(g1).map { it.note })
                assertTrue(carts.getCartSnapshot(CartOwner.Account("uid_b")).isEmpty())

                // Scenario 2: Re-login A, then concurrent signOut() while discard is paused
                assertEquals(
                    AuthResult.Success(UserRole.CUSTOMER),
                    m.signIn("a@test.vn", "Pass1234"),
                )
                runCurrent()
                val gen2 = m.currentSessionGeneration
                val mergesForABefore2 = carts.mergeCallsFor(ownerA)
                pause = CompletableDeferred()
                resume = CompletableDeferred()
                val discard2 = async { m.discardPendingGuestCart(g1.sessionId, "uid_a", gen2) }
                runCurrent()
                assertTrue(pause!!.isCompleted)

                val signOutJob = async { m.signOut() }
                runCurrent()
                assertNotEquals(gen2, m.currentSessionGeneration)

                resume!!.complete(Unit)
                pause = null
                resume = null
                runCurrent()

                assertEquals(CartOperationResult.WriteAborted, discard2.await())
                signOutJob.await()
                assertEquals(mergesForABefore2, carts.mergeCallsFor(ownerA))
                assertEquals(listOf("PRIVATE_A"), carts.getCartSnapshot(g1).map { it.note })
                assertEquals(UserSessionState.Guest, m.sessionState.value)
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun p201_discardPreCommitGuardAbortsWriteAndDoubleClickOnlyDiscardsTargetOnce() =
        runTest(mainDispatcherRule.testDispatcher) {
            val carts = StrictMergeFakeCartRepository()
            val ownerA = CartOwner.Account("uid_a")
            val g1 = (carts.startNewGuestSession() as CartOperationResult.Success).value
            carts.addItem(
                g1,
                TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L),
                2,
                "KEEP_ON_ABORT",
            )
            carts.parkActiveGuestSessionForAccount(ownerA, startFreshGuest = true)

            // Guard returns false -> WriteAborted without mutating rows
            val aborted =
                carts.discardPendingGuestSessionForAccount(
                    guestSessionId = g1.sessionId,
                    targetOwner = ownerA,
                    isWriteStillValid = { false },
                )
            assertEquals(CartOperationResult.WriteAborted, aborted)
            assertEquals(listOf("KEEP_ON_ABORT"), carts.getCartSnapshot(g1).map { it.note })

            // Guard returns true -> succeeds once, second call (double-click) returns
            // SessionInactive
            val ok =
                carts.discardPendingGuestSessionForAccount(
                    guestSessionId = g1.sessionId,
                    targetOwner = ownerA,
                    isWriteStillValid = { true },
                )
            assertTrue(ok is CartOperationResult.Success)
            assertTrue(carts.getCartSnapshot(g1).isEmpty())

            val duplicate =
                carts.discardPendingGuestSessionForAccount(
                    guestSessionId = g1.sessionId,
                    targetOwner = ownerA,
                    isWriteStillValid = { true },
                )
            assertTrue(duplicate is CartOperationResult.SessionInactive)
        }

    @Test
    fun p301_sharedPrefsLockStore_distinguishesMissingPresentWrongTypeBlankAndException() {
        val prefs = TypedFakeSharedPreferences()
        val store = SharedPrefsCartIsolationLockStore(prefs)

        // 1. Key absent -> Missing
        assertEquals(CartIsolationLockReadResult.Missing, store.readPendingOwnerKey())
        assertNull(store.getPendingOwnerKey())

        // 2. Valid String key -> Present
        assertTrue(store.setPendingOwnerKey("user:uid_a"))
        assertEquals(CartIsolationLockReadResult.Present("user:uid_a"), store.readPendingOwnerKey())
        assertEquals("user:uid_a", store.getPendingOwnerKey())

        // 3. Wrong stored type (Int = 42) -> ReadError(ClassCastException)
        val key = prefs.rawMap.keys.single()
        assertTrue(prefs.edit().putInt(key, 42).commit())
        val wrongType = store.readPendingOwnerKey()
        assertTrue(
            "Expected ReadError for wrong type, got $wrongType",
            wrongType is CartIsolationLockReadResult.ReadError,
        )
        assertTrue((wrongType as CartIsolationLockReadResult.ReadError).cause is ClassCastException)

        // 4. Blank value under existing key -> ReadError
        assertTrue(prefs.edit().putString(key, "   ").commit())
        assertTrue(store.readPendingOwnerKey() is CartIsolationLockReadResult.ReadError)

        // 5. Exception during read -> ReadError
        assertTrue(prefs.edit().putString(key, "user:uid_a").commit())
        prefs.throwOnRead = true
        assertTrue(store.readPendingOwnerKey() is CartIsolationLockReadResult.ReadError)

        // 6. Read recovers -> Present again
        prefs.throwOnRead = false
        assertEquals(CartIsolationLockReadResult.Present("user:uid_a"), store.readPendingOwnerKey())
    }

    @Test
    fun p301_unreadableOrMalformedJournal_failsClosed_recoversTransientError_andSupportsSafeReset() =
        runTest(mainDispatcherRule.testDispatcher) {
            val auth =
                FakeAuthRepository().apply {
                    seedAccount("uid_a", "a@test.vn", "Pass1234")
                    seedAccount("uid_b", "b@test.vn", "Pass1234")
                }
            val users = FakeUserRepository()
            val carts = StrictMergeFakeCartRepository()
            val prefs = TypedFakeSharedPreferences()
            val lockStore = SharedPrefsCartIsolationLockStore(prefs)

            // Seed an existing parked cart for A AND an Account A cart (must survive quarantine!)
            val ownerA = CartOwner.Account("uid_a")
            carts.addItem(
                ownerA,
                TestMenuFixtures.food(id = "food_002", priceVnd = 50_000L),
                1,
                "ACCOUNT_A_SAFE",
            )
            val parkedA = (carts.startNewGuestSession() as CartOperationResult.Success).value
            carts.addItem(
                parkedA,
                TestMenuFixtures.food(id = "food_003", priceVnd = 45_000L),
                1,
                "PARKED_A_SAFE",
            )
            carts.parkActiveGuestSessionForAccount(ownerA, startFreshGuest = true)

            // Add unverified items to ACTIVE guest cart + corrupt journal with malformed owner key
            val activeGuest = carts.getActiveGuestOwner()!!
            carts.addItem(
                activeGuest,
                TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L),
                2,
                "UNVERIFIED_ACTIVE",
            )
            assertTrue(lockStore.setPendingOwnerKey("malformed_corrupt_owner"))

            val scope1 = CoroutineScope(SupervisorJob() + mainDispatcherRule.testDispatcher)
            val m1 = UserSessionManager(auth, users, carts, scope1, lockStore)
            val cartUseCase1 =
                ObserveActiveGuestCartUseCase(
                    cartRepository = carts,
                    calculateCartTotalUseCase = CalculateCartTotalUseCase(),
                    applicationScope = scope1,
                    stopTimeoutMillis = 0L,
                    sessionStateProvider = m1,
                )
            try {
                runCurrent()
                assertEquals(UserSessionState.Guest, m1.sessionState.value)
                // Malformed key MUST stay JournalReadError (NOT Clear) and MUST NOT delete key!
                assertTrue(m1.cartIsolationState.value is CartIsolationState.JournalReadError)
                assertEquals(
                    CartIsolationLockReadResult.Present("malformed_corrupt_owner"),
                    lockStore.readPendingOwnerKey(),
                )
                // Guest cart observer blocks access completely
                val errState =
                    cartUseCase1.observeCartStateVerifiedOnStart().first {
                        it is ActiveGuestCartState.ReadError
                    }
                assertEquals(0, errState.badgeQuantity)
                assertFalse(cartUseCase1.isOwnerCurrentlyAllowed(activeGuest))
                assertEquals(
                    LiveCartOwnerResolution.Unavailable,
                    cartUseCase1.resolveCurrentLiveCartOwner(),
                )

                // Account B signing in MUST NOT receive or discard UNVERIFIED_ACTIVE!
                assertEquals(
                    AuthResult.Success(UserRole.CUSTOMER),
                    m1.signIn("b@test.vn", "Pass1234"),
                )
                runCurrent()
                assertTrue(carts.getCartSnapshot(CartOwner.Account("uid_b")).isEmpty())
                val discardAttemptByB = m1.discardPendingGuestCart(activeGuest.sessionId)
                assertTrue(discardAttemptByB is CartOperationResult.SessionInactive)
                assertEquals(
                    listOf("UNVERIFIED_ACTIVE"),
                    carts.getCartSnapshot(activeGuest).map { it.note },
                )
                m1.signOut()
                runCurrent()
                assertTrue(m1.cartIsolationState.value is CartIsolationState.JournalReadError)

                // Explicit quarantine reset via SessionViewModel clears ONLY unverified active
                // guest + corrupted journal, unlocking Guest while preserving A's account & parked
                // carts!
                val vm = SessionViewModel(m1)
                assertTrue(vm.cartIsolationState.value is CartIsolationState.JournalReadError)
                vm.resetUnreadableCartIsolationLock()
                runCurrent()
                assertEquals(CartIsolationState.Clear, m1.cartIsolationState.value)
                assertEquals(CartIsolationLockReadResult.Missing, lockStore.readPendingOwnerKey())
                val cleanGuest = carts.getActiveGuestOwner()!!
                assertNotEquals(activeGuest.sessionId, cleanGuest.sessionId)
                assertTrue(carts.getCartSnapshot(cleanGuest).isEmpty())
                assertEquals(
                    listOf("ACCOUNT_A_SAFE"),
                    carts.getCartSnapshot(ownerA).map { it.note },
                )
                assertEquals(
                    listOf("PARKED_A_SAFE"),
                    carts.getCartSnapshot(parkedA).map { it.note },
                )
            } finally {
                scope1.cancel()
            }

            // Now verify transient ReadError recovery: throwOnRead -> JournalReadError -> recovers
            // to Present("user:uid_a") -> parks cleanly and unlocks!
            val gTransient = carts.getActiveGuestOwner()!!
            carts.addItem(
                gTransient,
                TestMenuFixtures.food(id = "food_004", priceVnd = 35_000L),
                1,
                "TRANSIENT_RECOVER",
            )
            assertTrue(lockStore.setPendingOwnerKey("user:uid_a"))
            prefs.throwOnRead = true

            val scope2 = CoroutineScope(SupervisorJob() + mainDispatcherRule.testDispatcher)
            val m2 = UserSessionManager(auth, users, carts, scope2, lockStore)
            try {
                runCurrent()
                assertTrue(m2.cartIsolationState.value is CartIsolationState.JournalReadError)
                assertFalse(m2.attemptCartIsolationRecovery())

                // Transient I/O resolves -> retry recovers & parks gTransient under uid_a!
                prefs.throwOnRead = false
                assertTrue(m2.attemptCartIsolationRecovery())
                assertEquals(CartIsolationState.Clear, m2.cartIsolationState.value)
                assertEquals(CartIsolationLockReadResult.Missing, lockStore.readPendingOwnerKey())
                val pendingForA =
                    (carts.getPendingGuestOwnersForAccount(ownerA) as CartOperationResult.Success)
                        .value
                assertTrue(pendingForA.any { it.sessionId == gTransient.sessionId })

                // Empty active guest + corrupted journal auto-clears cleanly (no permanent lockout)
                val key = "pending_owner_key"
                assertTrue(prefs.edit().putInt(key, 42).commit())
                assertTrue(m2.attemptCartIsolationRecovery())
                assertEquals(CartIsolationState.Clear, m2.cartIsolationState.value)
                assertEquals(CartIsolationLockReadResult.Missing, lockStore.readPendingOwnerKey())
            } finally {
                scope2.cancel()
            }
        }
}
