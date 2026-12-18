package com.example.foodapp.domain.session

import com.example.foodapp.core.navigation.SessionViewModel
import com.example.foodapp.domain.model.AuthResult
import com.example.foodapp.domain.model.AuthUser
import com.example.foodapp.domain.model.CartOperationResult
import com.example.foodapp.domain.model.CartOwner
import com.example.foodapp.domain.model.UserRole
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.repository.AuthRepository
import com.example.foodapp.domain.repository.CartRepository
import com.example.foodapp.testutil.FakeAuthRepository
import com.example.foodapp.testutil.FakeCartRepository
import com.example.foodapp.testutil.FakeUserRepository
import com.example.foodapp.testutil.MainDispatcherRule
import com.example.foodapp.testutil.TestMenuFixtures
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class Task57AuthSyncAndDialogSafetyRegressionTest {

    @get:Rule val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    @Test
    fun p201_signInDifferentUid_sdkChangedBeforeRepoReturns_whileSignOutParksRoom_preservesNewSession() =
        runTest(mainDispatcherRule.testDispatcher) {
            val auth =
                FakeAuthRepository().apply {
                    seedAccount("u1", "a@test.vn", "Pass1234")
                    seedAccount("u2", "b@test.vn", "Pass1234")
                }
            val users = FakeUserRepository()
            val cartRepo = FakeCartRepository()
            val scope = CoroutineScope(SupervisorJob() + mainDispatcherRule.testDispatcher)
            val parkPaused = CompletableDeferred<Unit>()
            val parkResume = CompletableDeferred<Unit>()
            val deliverSignIn = CompletableDeferred<Unit>()
            var pausePark = false

            val wrappedCart =
                object : CartRepository by cartRepo {
                    override suspend fun parkActiveGuestSessionForAccount(
                        targetOwner: CartOwner.Account,
                        startFreshGuest: Boolean,
                    ): CartOperationResult<CartOwner.Guest?> {
                        if (pausePark && startFreshGuest) {
                            parkPaused.complete(Unit)
                            parkResume.await()
                        }
                        return cartRepo.parkActiveGuestSessionForAccount(
                            targetOwner,
                            startFreshGuest,
                        )
                    }
                }
            val delayedAuth =
                object : AuthRepository by auth {
                    override suspend fun signInWithEmail(
                        email: String,
                        password: String,
                    ): AuthResult<AuthUser> {
                        val res = auth.signInWithEmail(email, password)
                        if (email == "b@test.vn") deliverSignIn.await()
                        return res
                    }
                }
            try {
                val manager = UserSessionManager(delayedAuth, users, wrappedCart, scope)
                withTimeout(5_000) { manager.sessionState.first { it == UserSessionState.Guest } }
                assertTrue(manager.signIn("a@test.vn", "Pass1234") is AuthResult.Success)

                pausePark = true
                val logoutJob = async { manager.signOut() }
                withTimeout(5_000) { parkPaused.await() }

                val loginJob =
                    async(start = CoroutineStart.UNDISPATCHED) {
                        manager.signIn("b@test.vn", "Pass1234")
                    }
                assertEquals("u2", auth.currentUser()?.uid)

                parkResume.complete(Unit)
                assertTrue(logoutJob.await() is AuthResult.Success)
                deliverSignIn.complete(Unit)
                assertEquals(AuthResult.Success(UserRole.CUSTOMER), loginJob.await())
                runCurrent()

                assertEquals("u2", auth.currentUser()?.uid)
                val finalState = manager.sessionState.value as UserSessionState.Customer
                assertEquals("u2", finalState.user.uid)
            } finally {
                parkResume.complete(Unit)
                deliverSignIn.complete(Unit)
                scope.cancel()
            }
        }

    @Test
    fun p201_signInSameUid_andRegisterDuringSignOut_sdkChangedBeforeRepoReturns_preserveNewSession() =
        runTest(mainDispatcherRule.testDispatcher) {
            val auth = FakeAuthRepository().apply { seedAccount("u1", "a@test.vn", "Pass1234") }
            val users = FakeUserRepository()
            val cartRepo = FakeCartRepository()
            val scope = CoroutineScope(SupervisorJob() + mainDispatcherRule.testDispatcher)
            var parkPaused = CompletableDeferred<Unit>()
            var parkResume = CompletableDeferred<Unit>()
            var deliverAuth = CompletableDeferred<Unit>()
            var pausePark = false
            var delayAuthReturn = false

            val wrappedCart =
                object : CartRepository by cartRepo {
                    override suspend fun parkActiveGuestSessionForAccount(
                        targetOwner: CartOwner.Account,
                        startFreshGuest: Boolean,
                    ): CartOperationResult<CartOwner.Guest?> {
                        if (pausePark && startFreshGuest) {
                            parkPaused.complete(Unit)
                            parkResume.await()
                        }
                        return cartRepo.parkActiveGuestSessionForAccount(
                            targetOwner,
                            startFreshGuest,
                        )
                    }
                }
            val delayedAuth =
                object : AuthRepository by auth {
                    override suspend fun signInWithEmail(
                        email: String,
                        password: String,
                    ): AuthResult<AuthUser> {
                        val res = auth.signInWithEmail(email, password)
                        if (delayAuthReturn) deliverAuth.await()
                        return res
                    }

                    override suspend fun registerWithEmail(
                        fullName: String,
                        email: String,
                        password: String,
                    ): AuthResult<AuthUser> {
                        val res = auth.registerWithEmail(fullName, email, password)
                        if (delayAuthReturn) deliverAuth.await()
                        return res
                    }
                }
            try {
                val manager = UserSessionManager(delayedAuth, users, wrappedCart, scope)
                withTimeout(5_000) { manager.sessionState.first { it == UserSessionState.Guest } }
                assertTrue(manager.signIn("a@test.vn", "Pass1234") is AuthResult.Success)

                // 1) Same-UID re-login while signOut parks Room
                pausePark = true
                delayAuthReturn = true
                val logout1 = async { manager.signOut() }
                withTimeout(5_000) { parkPaused.await() }
                val relogin =
                    async(start = CoroutineStart.UNDISPATCHED) {
                        manager.signIn("a@test.vn", "Pass1234")
                    }
                assertEquals("u1", auth.currentUser()?.uid)
                parkResume.complete(Unit)
                assertTrue(logout1.await() is AuthResult.Success)
                assertEquals("u1", auth.currentUser()?.uid)
                deliverAuth.complete(Unit)
                assertEquals(AuthResult.Success(UserRole.CUSTOMER), relogin.await())
                runCurrent()
                assertEquals("u1", auth.currentUser()?.uid)
                assertEquals(
                    "u1",
                    (manager.sessionState.value as UserSessionState.Customer).user.uid,
                )

                // 2) Register new account while signOut parks Room (simulating
                // updateProfile/getIdToken delay)
                parkPaused = CompletableDeferred()
                parkResume = CompletableDeferred()
                deliverAuth = CompletableDeferred()
                val logout2 = async { manager.signOut() }
                withTimeout(5_000) { parkPaused.await() }
                val regJob =
                    async(start = CoroutineStart.UNDISPATCHED) {
                        manager.register("Người Dùng Mới", "new@test.vn", "0901234567", "Pass1234")
                    }
                val newUid = auth.currentUser()?.uid
                assertNotNull(newUid)
                assertNotEquals("u1", newUid)
                parkResume.complete(Unit)
                assertTrue(logout2.await() is AuthResult.Success)
                deliverAuth.complete(Unit)
                assertEquals(AuthResult.Success(UserRole.CUSTOMER), regJob.await())
                runCurrent()
                assertEquals(newUid, auth.currentUser()?.uid)
                assertEquals(
                    newUid,
                    (manager.sessionState.value as UserSessionState.Customer).user.uid,
                )
            } finally {
                parkResume.complete(Unit)
                deliverAuth.complete(Unit)
                scope.cancel()
            }
        }

    @Test
    fun p201_delayedFailedAndCancelledSignInAfterSignOutDeferred_completeSignOutToGuest() =
        runTest(mainDispatcherRule.testDispatcher) {
            val auth =
                FakeAuthRepository().apply {
                    seedAccount("u1", "a@test.vn", "Pass1234")
                    seedAccount("u2", "b@test.vn", "Pass1234")
                }
            val users = FakeUserRepository()
            val cartRepo = FakeCartRepository()
            val scope = CoroutineScope(SupervisorJob() + mainDispatcherRule.testDispatcher)
            var parkPaused = CompletableDeferred<Unit>()
            var parkResume = CompletableDeferred<Unit>()
            var gateSignIn = CompletableDeferred<Unit>()
            var pausePark = false
            var holdSignIn = false

            val wrappedCart =
                object : CartRepository by cartRepo {
                    override suspend fun parkActiveGuestSessionForAccount(
                        targetOwner: CartOwner.Account,
                        startFreshGuest: Boolean,
                    ): CartOperationResult<CartOwner.Guest?> {
                        if (pausePark && startFreshGuest) {
                            parkPaused.complete(Unit)
                            parkResume.await()
                        }
                        return cartRepo.parkActiveGuestSessionForAccount(
                            targetOwner,
                            startFreshGuest,
                        )
                    }
                }
            val delayedAuth =
                object : AuthRepository by auth {
                    override suspend fun signInWithEmail(
                        email: String,
                        password: String,
                    ): AuthResult<AuthUser> {
                        if (holdSignIn) gateSignIn.await()
                        return auth.signInWithEmail(email, password)
                    }
                }
            try {
                val manager = UserSessionManager(delayedAuth, users, wrappedCart, scope)
                withTimeout(5_000) { manager.sessionState.first { it == UserSessionState.Guest } }

                // Case A: signOut finishes Room park WHILE signIn(wrongPass) is still in-flight ->
                // signOut defers -> signIn returns Error -> deferred signOut executes cleanly!
                assertTrue(manager.signIn("a@test.vn", "Pass1234") is AuthResult.Success)
                pausePark = true
                holdSignIn = true
                val logout1 = async { manager.signOut() }
                withTimeout(5_000) { parkPaused.await() }
                val badLogin =
                    async(start = CoroutineStart.UNDISPATCHED) {
                        manager.signIn("b@test.vn", "WrongPass999")
                    }
                parkResume.complete(Unit)
                assertTrue(logout1.await() is AuthResult.Success)
                assertNull(auth.currentUser())
                assertEquals(UserSessionState.Guest, manager.sessionState.value)
                gateSignIn.complete(Unit)
                assertTrue(badLogin.await() is AuthResult.Error)
                runCurrent()
                assertNull(auth.currentUser())
                assertEquals(UserSessionState.Guest, manager.sessionState.value)

                // Case B: signOut defers to in-flight signIn(B), then signIn(B) is CANCELLED before
                // SDK changes -> deferred signOut completes so A is NOT retained!
                pausePark = false
                holdSignIn = false
                assertTrue(manager.signIn("a@test.vn", "Pass1234") is AuthResult.Success)
                parkPaused = CompletableDeferred()
                parkResume = CompletableDeferred()
                gateSignIn = CompletableDeferred()
                pausePark = true
                holdSignIn = true
                val logout2 = async { manager.signOut() }
                withTimeout(5_000) { parkPaused.await() }
                val cancelledLogin =
                    async(start = CoroutineStart.UNDISPATCHED) {
                        manager.signIn("b@test.vn", "Pass1234")
                    }
                parkResume.complete(Unit)
                assertTrue(logout2.await() is AuthResult.Success)
                assertNull(auth.currentUser())
                assertEquals(UserSessionState.Guest, manager.sessionState.value)
                cancelledLogin.cancel(CancellationException("user navigated away"))
                runCurrent()
                assertNull(auth.currentUser())
                assertEquals(UserSessionState.Guest, manager.sessionState.value)
            } finally {
                parkResume.complete(Unit)
                gateSignIn.complete(Unit)
                scope.cancel()
            }
        }

    @Test
    fun p301_staleDialogContextKey_rejectedOnSessionAndJournalChange_preservesCarts() =
        runTest(mainDispatcherRule.testDispatcher) {
            val auth =
                FakeAuthRepository().apply {
                    seedAccount("uA", "a@test.vn", "Pass1234")
                    seedAccount("uB", "b@test.vn", "Pass1234")
                }
            val users = FakeUserRepository()
            val cartRepo = FakeCartRepository()
            val guest = (cartRepo.startNewGuestSession(false) as CartOperationResult.Success).value
            cartRepo.addItem(
                owner = guest,
                food = TestMenuFixtures.food(id = "f1", priceVnd = 50_000L),
                quantity = 2,
                note = "KEEP_GUEST",
            )
            cartRepo.addItem(
                owner = CartOwner.Account("uA"),
                food = TestMenuFixtures.food(id = "f2", priceVnd = 70_000L),
                quantity = 1,
                note = "ACCOUNT_A",
            )

            var corruptReads = true
            val lockStore =
                object : CartIsolationLockStore {
                    override fun getPendingOwnerKey(): String? = null

                    override fun readPendingOwnerKey(): CartIsolationLockReadResult =
                        if (corruptReads) {
                            CartIsolationLockReadResult.ReadError(
                                IllegalStateException("corrupt prefs")
                            )
                        } else {
                            CartIsolationLockReadResult.Missing
                        }

                    override fun setPendingOwnerKey(ownerKey: String): Boolean = true

                    override fun clearPendingOwnerKey(): Boolean {
                        corruptReads = false
                        return true
                    }
                }

            val scope = CoroutineScope(SupervisorJob() + mainDispatcherRule.testDispatcher)
            try {
                val manager =
                    UserSessionManager(
                        auth,
                        users,
                        cartRepo,
                        scope,
                        cartIsolationLockStore = lockStore,
                    )
                val vm = SessionViewModel(manager)
                withTimeout(5_000) { manager.sessionState.first { it == UserSessionState.Guest } }
                runCurrent()

                val guestDialogKey = vm.cartRecoveryUiState.value.dialogContextKey
                assertNotNull(guestDialogKey)
                assertTrue(guestDialogKey!!.startsWith("guest|"))

                // Retry is non-destructive and keeps JournalReadError + guest items intact
                vm.retryCartIsolationRecovery()
                runCurrent()
                assertTrue(manager.cartIsolationState.value is CartIsolationState.JournalReadError)
                assertEquals(1, cartRepo.getCartSnapshot(guest).size)

                // Switch Guest -> Customer A: dialogContextKey MUST change and stale Guest key MUST
                // be rejected!
                assertTrue(manager.signIn("a@test.vn", "Pass1234") is AuthResult.Success)
                runCurrent()
                val customerADialogKey = vm.cartRecoveryUiState.value.dialogContextKey
                assertNotNull(customerADialogKey)
                assertNotEquals(guestDialogKey, customerADialogKey)

                vm.resetUnreadableCartIsolationLock(expectedContextKey = guestDialogKey)
                runCurrent()
                // Stale guest confirmation was rejected -> journal stays locked, guest items NOT
                // wiped!
                assertTrue(manager.cartIsolationState.value is CartIsolationState.JournalReadError)
                assertEquals(1, cartRepo.getCartSnapshot(guest).size)

                // Malformed context key is also rejected safely
                vm.resetUnreadableCartIsolationLock(expectedContextKey = "malformed")
                runCurrent()
                assertTrue(manager.cartIsolationState.value is CartIsolationState.JournalReadError)

                // Switch Customer A -> Customer B: stale A key MUST be rejected!
                assertTrue(manager.signIn("b@test.vn", "Pass1234") is AuthResult.Success)
                runCurrent()
                val customerBDialogKey = vm.cartRecoveryUiState.value.dialogContextKey
                assertNotNull(customerBDialogKey)
                assertNotEquals(customerADialogKey, customerBDialogKey)

                vm.resetUnreadableCartIsolationLock(expectedContextKey = customerADialogKey)
                runCurrent()
                assertTrue(manager.cartIsolationState.value is CartIsolationState.JournalReadError)

                // Valid current Customer B key unlocks journal AND preserves Account A's cart!
                vm.resetUnreadableCartIsolationLock(expectedContextKey = customerBDialogKey)
                runCurrent()
                assertEquals(CartIsolationState.Clear, manager.cartIsolationState.value)
                assertNull(vm.cartRecoveryUiState.value.dialogContextKey)
                assertEquals(1, cartRepo.getCartSnapshot(CartOwner.Account("uA")).size)
            } finally {
                scope.cancel()
            }
        }
}
