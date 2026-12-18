package com.example.foodapp.domain.session

import android.content.SharedPreferences
import com.example.foodapp.R
import com.example.foodapp.core.navigation.SessionViewModel
import com.example.foodapp.domain.model.AuthResult
import com.example.foodapp.domain.model.CartMergeResult
import com.example.foodapp.domain.model.CartOperationResult
import com.example.foodapp.domain.model.CartOwner
import com.example.foodapp.domain.model.UserRole
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.repository.CartRepository
import com.example.foodapp.testutil.FakeAuthRepository
import com.example.foodapp.testutil.FakeCartRepository
import com.example.foodapp.testutil.FakeUserRepository
import com.example.foodapp.testutil.MainDispatcherRule
import com.example.foodapp.testutil.TestMenuFixtures
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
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
class Task56AuthSyncAndCartRecoveryUiRegressionTest {

    @get:Rule val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    private class StrictCartRepo : FakeCartRepository() {
        private val receipts = LinkedHashMap<String, CartOwner.Account>()
        var failRotate: Boolean = false
        var startNewGuestPause: CompletableDeferred<Unit>? = null
        var startNewGuestResume: CompletableDeferred<Unit>? = null
        var startNewGuestCalls: Int = 0
            private set

        override suspend fun startNewGuestSession(
            clearPreviousItems: Boolean
        ): CartOperationResult<CartOwner.Guest> {
            startNewGuestCalls++
            startNewGuestPause?.complete(Unit)
            startNewGuestResume?.await()
            if (failRotate) {
                return CartOperationResult.StorageError(IllegalStateException("rotate failed"))
            }
            return super.startNewGuestSession(clearPreviousItems)
        }

        override suspend fun claimAndMergeGuestCartToAccount(
            guestSessionId: String,
            targetOwner: CartOwner.Account,
            rejectOnPriceConflict: Boolean,
        ): CartMergeResult =
            mergeGuestCartToAccount(guestSessionId, targetOwner, rejectOnPriceConflict)

        override suspend fun mergeGuestCartToAccount(
            guestSessionId: String,
            targetOwner: CartOwner.Account,
            rejectOnPriceConflict: Boolean,
        ): CartMergeResult {
            receipts[guestSessionId]?.let { owner ->
                return if (owner == targetOwner) {
                    CartMergeResult.AlreadyMerged(guestSessionId, targetOwner, 0, 0)
                } else {
                    CartMergeResult.SessionConflict(guestSessionId, owner)
                }
            }
            val guest = CartOwner.Guest(guestSessionId)
            val guestItems = getCartSnapshot(guest)
            var qty = 0
            for (line in guestItems) {
                addItem(
                    owner = targetOwner,
                    food = TestMenuFixtures.food(id = line.foodId, priceVnd = line.unitPriceVnd),
                    quantity = line.quantity,
                    note = line.note,
                    rejectIfExistingPriceDiffers = false,
                )
                qty += line.quantity
            }
            markMergedForOwner(guestSessionId)
            receipts[guestSessionId] = targetOwner
            return CartMergeResult.Merged(guestSessionId, targetOwner, guestItems.size, qty)
        }
    }

    private class ControllableTypedPrefs : SharedPreferences {
        val raw = LinkedHashMap<String, Any?>()
        var throwOnRead: Boolean = false
        var commitResult: Boolean = true

        override fun getAll(): MutableMap<String, *> = LinkedHashMap(raw)

        override fun getString(key: String?, defValue: String?): String? {
            if (throwOnRead) throw IllegalStateException("prefs read failure")
            if (!raw.containsKey(key)) return defValue
            val value = raw[key] ?: return defValue
            if (value !is String) throw ClassCastException("Wrong type for $key")
            return value
        }

        override fun getStringSet(
            key: String?,
            defValues: MutableSet<String>?,
        ): MutableSet<String>? = defValues

        override fun getInt(key: String?, defValue: Int): Int = (raw[key] as? Int) ?: defValue

        override fun getLong(key: String?, defValue: Long): Long = (raw[key] as? Long) ?: defValue

        override fun getFloat(key: String?, defValue: Float): Float =
            (raw[key] as? Float) ?: defValue

        override fun getBoolean(key: String?, defValue: Boolean): Boolean =
            (raw[key] as? Boolean) ?: defValue

        override fun contains(key: String?): Boolean {
            if (throwOnRead) throw IllegalStateException("prefs contains failure")
            return raw.containsKey(key)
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
                    removes.addAll(raw.keys)
                    return this
                }

                override fun commit(): Boolean {
                    if (!commitResult) return false
                    removes.forEach { raw.remove(it) }
                    puts.forEach { (k, v) -> raw[k] = v }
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
    fun p201_validAndFailedSignInDuringSignOutParking_keepSdkAndManagerStrictlyConsistentAndIsolateCart() =
        runTest(mainDispatcherRule.testDispatcher) {
            val auth =
                FakeAuthRepository().apply {
                    seedAccount("uid_a", "a@test.vn", "Pass1234")
                    seedAccount("uid_b", "b@test.vn", "Pass1234")
                }
            val users = FakeUserRepository()
            val carts = StrictCartRepo()
            var paused: CompletableDeferred<Unit>? = null
            var resume: CompletableDeferred<Unit>? = null
            val wrapper =
                object : CartRepository by carts {
                    override suspend fun parkActiveGuestSessionForAccount(
                        targetOwner: CartOwner.Account,
                        startFreshGuest: Boolean,
                    ): CartOperationResult<CartOwner.Guest?> {
                        if (startFreshGuest && paused != null && resume != null) {
                            paused!!.complete(Unit)
                            resume!!.await()
                        }
                        return carts.parkActiveGuestSessionForAccount(targetOwner, startFreshGuest)
                    }
                }

            val scope = CoroutineScope(SupervisorJob() + mainDispatcherRule.testDispatcher)
            val manager = UserSessionManager(auth, users, wrapper, scope)
            try {
                runCurrent()
                assertEquals(
                    AuthResult.Success(UserRole.CUSTOMER),
                    manager.signIn("a@test.vn", "Pass1234"),
                )
                runCurrent()
                // Seed an unmerged ACTIVE guest item under A before signOut
                val g1 = (carts.startNewGuestSession() as CartOperationResult.Success).value
                carts.addItem(
                    g1,
                    TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L),
                    2,
                    "PRIVATE_A",
                )

                // Case 1: Valid signIn(B) while signOut(A) is paused in Room parking
                paused = CompletableDeferred()
                resume = CompletableDeferred()
                val logout1 = async { manager.signOut() }
                runCurrent()
                assertTrue(paused!!.isCompleted)

                val loginB =
                    async(start = CoroutineStart.UNDISPATCHED) {
                        manager.signIn("b@test.vn", "Pass1234")
                    }
                assertEquals("uid_b", auth.currentUser()?.uid)

                resume!!.complete(Unit)
                paused = null
                resume = null
                assertTrue(logout1.await() is AuthResult.Success)
                assertEquals(AuthResult.Success(UserRole.CUSTOMER), loginB.await())
                runCurrent()

                // SDK == uid_b AND Manager == Customer(uid_b), B got 0 items from A, A's cart
                // parked safely under uid_a!
                assertEquals("uid_b", auth.currentUser()?.uid)
                assertEquals(
                    "uid_b",
                    (manager.sessionState.value as UserSessionState.Customer).user.uid,
                )
                assertTrue(carts.getCartSnapshot(CartOwner.Account("uid_b")).isEmpty())
                val pendingA =
                    (carts.getPendingGuestOwnersForAccount(CartOwner.Account("uid_a"))
                            as CartOperationResult.Success)
                        .value
                assertEquals(listOf(g1), pendingA)

                // Case 2: Failed signIn(A, wrong) while signOut(B) is paused in Room parking
                paused = CompletableDeferred()
                resume = CompletableDeferred()
                val logout2 = async { manager.signOut() }
                runCurrent()
                assertTrue(paused!!.isCompleted)

                val failedLogin =
                    async(start = CoroutineStart.UNDISPATCHED) {
                        manager.signIn("a@test.vn", "incorrect")
                    }
                assertTrue(failedLogin.await() is AuthResult.Error)

                resume!!.complete(Unit)
                paused = null
                resume = null
                assertTrue(logout2.await() is AuthResult.Success)
                runCurrent()

                // SDK == null AND Manager == Guest immediately (never stuck on Customer B!)
                assertNull(auth.currentUser())
                assertEquals(UserSessionState.Guest, manager.sessionState.value)

                // A signs back in -> recovers PRIVATE_A exactly once
                assertEquals(
                    AuthResult.Success(UserRole.CUSTOMER),
                    manager.signIn("a@test.vn", "Pass1234"),
                )
                runCurrent()
                assertEquals(
                    "PRIVATE_A",
                    carts.getCartSnapshot(CartOwner.Account("uid_a")).single().note,
                )
            } finally {
                resume?.complete(Unit)
                scope.cancel()
            }
        }

    @Test
    fun p201_registerConsecutiveSignOutAndForegroundRecovery_stayStrictlyConsistent() =
        runTest(mainDispatcherRule.testDispatcher) {
            val auth =
                FakeAuthRepository().apply {
                    seedAccount("uid_a", "a@test.vn", "Pass1234")
                    seedAccount("admin_1", "admin@test.vn", "Pass1234")
                }
            val users = FakeUserRepository().apply { rolesByUid["admin_1"] = UserRole.ADMIN }
            val carts = StrictCartRepo()
            var paused: CompletableDeferred<Unit>? = null
            var resume: CompletableDeferred<Unit>? = null
            val wrapper =
                object : CartRepository by carts {
                    override suspend fun parkActiveGuestSessionForAccount(
                        targetOwner: CartOwner.Account,
                        startFreshGuest: Boolean,
                    ): CartOperationResult<CartOwner.Guest?> {
                        if (startFreshGuest && paused != null && resume != null) {
                            paused!!.complete(Unit)
                            resume!!.await()
                        }
                        return carts.parkActiveGuestSessionForAccount(targetOwner, startFreshGuest)
                    }
                }

            val scope = CoroutineScope(SupervisorJob() + mainDispatcherRule.testDispatcher)
            val manager = UserSessionManager(auth, users, wrapper, scope)
            try {
                runCurrent()
                assertEquals(
                    AuthResult.Success(UserRole.CUSTOMER),
                    manager.signIn("a@test.vn", "Pass1234"),
                )
                runCurrent()

                // 1. Valid register during signOut(A) parking -> new user activated with profile!
                paused = CompletableDeferred()
                resume = CompletableDeferred()
                val logoutA = async { manager.signOut() }
                runCurrent()
                assertTrue(paused!!.isCompleted)

                val registerNew =
                    async(start = CoroutineStart.UNDISPATCHED) {
                        manager.register("Khách Mới", "new@test.vn", "0901234567", "Pass1234")
                    }
                val newUid = auth.currentUser()?.uid
                assertTrue(newUid != null && newUid != "uid_a")

                resume!!.complete(Unit)
                paused = null
                resume = null
                logoutA.await()
                assertEquals(AuthResult.Success(UserRole.CUSTOMER), registerNew.await())
                runCurrent()
                val stateNew = manager.sessionState.value as UserSessionState.Customer
                assertEquals(newUid, stateNew.user.uid)
                assertEquals("Khách Mới", stateNew.profile?.fullName)

                // 2. Consecutive signOut #1 + signOut #2 while parking -> clean Guest
                paused = CompletableDeferred()
                resume = CompletableDeferred()
                val out1 = async { manager.signOut() }
                runCurrent()
                assertTrue(paused!!.isCompleted)
                val out2 = async { manager.signOut() }
                resume!!.complete(Unit)
                paused = null
                resume = null
                out1.await()
                out2.await()
                runCurrent()
                assertNull(auth.currentUser())
                assertEquals(UserSessionState.Guest, manager.sessionState.value)

                // 3. Failed signIn while ADMIN is logged in -> live role observer stays active!
                assertEquals(
                    AuthResult.Success(UserRole.ADMIN),
                    manager.signIn("admin@test.vn", "Pass1234"),
                )
                runCurrent()
                assertTrue(manager.sessionState.value is UserSessionState.Admin)

                val badAttempt = manager.signIn("a@test.vn", "wrong_pass")
                assertTrue(badAttempt is AuthResult.Error)
                runCurrent()
                assertTrue(manager.sessionState.value is UserSessionState.Admin)

                // Revoking ADMIN live MUST still demote immediately despite bumped generation!
                users.rolesByUid["admin_1"] = UserRole.CUSTOMER
                runCurrent()
                assertTrue(manager.sessionState.value is UserSessionState.Customer)

                // Foreground check when auth expires externally -> transitions cleanly to Guest
                auth.signOut()
                manager.onAppForegrounded()
                runCurrent()
                assertEquals(UserSessionState.Guest, manager.sessionState.value)
            } finally {
                resume?.complete(Unit)
                scope.cancel()
            }
        }

    @Test
    fun p301_sessionViewModel_retryNonDestructive_resetFailureDoubleClickPreservesAccountsAndSessionSwitchClearsError() =
        runTest(mainDispatcherRule.testDispatcher) {
            val auth = FakeAuthRepository().apply { seedAccount("uid_a", "a@test.vn", "Pass1234") }
            val users = FakeUserRepository()
            val carts = StrictCartRepo()
            val prefs = ControllableTypedPrefs()
            val lockStore = SharedPrefsCartIsolationLockStore(prefs)

            val ownerA = CartOwner.Account("uid_a")
            carts.addItem(
                ownerA,
                TestMenuFixtures.food(id = "food_001", priceVnd = 75_000L),
                1,
                "ACCOUNT_SAFE",
            )
            val parkedA = (carts.startNewGuestSession() as CartOperationResult.Success).value
            carts.addItem(
                parkedA,
                TestMenuFixtures.food(id = "food_002", priceVnd = 55_000L),
                1,
                "PENDING_SAFE",
            )
            carts.parkActiveGuestSessionForAccount(ownerA, startFreshGuest = true)

            val activeGuest = carts.getActiveGuestOwner()!!
            carts.addItem(
                activeGuest,
                TestMenuFixtures.food(id = "food_003", priceVnd = 89_000L),
                2,
                "UNVERIFIED_ACTIVE",
            )

            // Corrupt journal with wrong type (Int = 42)
            assertTrue(lockStore.setPendingOwnerKey("user:uid_a"))
            val key = prefs.raw.keys.single()
            assertTrue(prefs.edit().putInt(key, 42).commit())

            val scope = CoroutineScope(SupervisorJob() + mainDispatcherRule.testDispatcher)
            val manager = UserSessionManager(auth, users, carts, scope, lockStore)
            val vm = SessionViewModel(manager)
            try {
                runCurrent()
                assertTrue(
                    vm.cartRecoveryUiState.value.isolationState
                        is CartIsolationState.JournalReadError
                )
                assertNull(vm.cartRecoveryUiState.value.errorMessageResId)

                // 1. Non-destructive retry fails while corrupted -> shows retry_failed, NEVER
                // deletes UNVERIFIED_ACTIVE!
                vm.retryCartIsolationRecovery()
                runCurrent()
                assertEquals(
                    R.string.cart_journal_retry_failed,
                    vm.cartRecoveryUiState.value.errorMessageResId,
                )
                assertEquals(
                    listOf("UNVERIFIED_ACTIVE"),
                    carts.getCartSnapshot(activeGuest).map { it.note },
                )
                assertEquals(42, prefs.raw[key])

                // 2. Session switch clears stale recovery error banner cleanly
                assertEquals(
                    AuthResult.Success(UserRole.CUSTOMER),
                    manager.signIn("a@test.vn", "Pass1234"),
                )
                runCurrent()
                assertNull(vm.cartRecoveryUiState.value.errorMessageResId)
                manager.signOut()
                runCurrent()
                assertTrue(
                    vm.cartRecoveryUiState.value.isolationState
                        is CartIsolationState.JournalReadError
                )

                // 3. Reset fails when Room write or SharedPrefs.commit() fails -> shows
                // reset_failed and keeps JournalReadError!
                carts.failRotate = true
                vm.resetUnreadableCartIsolationLock()
                runCurrent()
                assertEquals(
                    R.string.cart_journal_reset_failed,
                    vm.cartRecoveryUiState.value.errorMessageResId,
                )
                assertTrue(
                    vm.cartRecoveryUiState.value.isolationState
                        is CartIsolationState.JournalReadError
                )
                assertEquals(42, prefs.raw[key])

                // 4. Double-click serialization while reset is in progress (only 1 Room call!)
                carts.failRotate = false
                val callsBefore = carts.startNewGuestCalls
                val pause = CompletableDeferred<Unit>()
                val resume = CompletableDeferred<Unit>()
                carts.startNewGuestPause = pause
                carts.startNewGuestResume = resume

                vm.resetUnreadableCartIsolationLock()
                runCurrent()
                assertTrue(pause.isCompleted)
                assertTrue(vm.cartRecoveryUiState.value.isInProgress)

                // Rapid second click while busy MUST be ignored!
                vm.resetUnreadableCartIsolationLock()
                vm.retryCartIsolationRecovery()
                assertEquals(callsBefore + 1, carts.startNewGuestCalls)

                resume.complete(Unit)
                carts.startNewGuestPause = null
                carts.startNewGuestResume = null
                runCurrent()

                // Reset succeeded -> Clear, fresh empty guest, Account & PENDING_MERGE preserved!
                assertFalse(vm.cartRecoveryUiState.value.isInProgress)
                assertEquals(CartIsolationState.Clear, vm.cartRecoveryUiState.value.isolationState)
                assertNull(vm.cartRecoveryUiState.value.errorMessageResId)
                assertEquals(CartIsolationLockReadResult.Missing, lockStore.readPendingOwnerKey())
                val freshGuest = carts.getActiveGuestOwner()!!
                assertNotEquals(activeGuest.sessionId, freshGuest.sessionId)
                assertTrue(carts.getCartSnapshot(freshGuest).isEmpty())
                assertEquals(listOf("ACCOUNT_SAFE"), carts.getCartSnapshot(ownerA).map { it.note })
                assertEquals(listOf("PENDING_SAFE"), carts.getCartSnapshot(parkedA).map { it.note })
            } finally {
                scope.cancel()
            }
        }
}
