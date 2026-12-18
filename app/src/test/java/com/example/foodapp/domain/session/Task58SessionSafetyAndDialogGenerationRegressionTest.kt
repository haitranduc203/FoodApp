package com.example.foodapp.domain.session

import com.example.foodapp.core.navigation.SessionViewModel
import com.example.foodapp.data.repository.FirebaseAuthRepositoryImpl
import com.example.foodapp.domain.model.AuthError
import com.example.foodapp.domain.model.AuthResult
import com.example.foodapp.domain.model.AuthUser
import com.example.foodapp.domain.model.CartOperationResult
import com.example.foodapp.domain.model.CartOwner
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.repository.AuthRepository
import com.example.foodapp.domain.repository.CartRepository
import com.example.foodapp.testutil.FakeAuthRepository
import com.example.foodapp.testutil.FakeCartRepository
import com.example.foodapp.testutil.FakeUserRepository
import com.example.foodapp.testutil.MainDispatcherRule
import com.example.foodapp.testutil.TestMenuFixtures
import java.io.EOFException
import java.net.SocketException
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
class Task58SessionSafetyAndDialogGenerationRegressionTest {

    @get:Rule val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    @Test
    fun p201_signOutWhileNextSignInPendingBeforeSdkChanges_doesNotReportSuccessAndBlocksSessionA() =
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
            val deliverB = CompletableDeferred<Unit>()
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
                        if (email == "b@test.vn") deliverB.await()
                        return auth.signInWithEmail(email, password)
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
                        manager.signIn("b@test.vn", "wrongPass")
                    }

                parkResume.complete(Unit)
                val logoutRes = withTimeout(5_000) { logoutJob.await() }
                runCurrent()

                // CRITICAL (Task 5.9 P2-01): signOut atomically revokes u1 on BOTH SDK and Manager
                // immediately while B has not yet changed SDK, so SDK is already null and Guest.
                assertTrue(logoutRes is AuthResult.Success)
                assertNull(auth.currentUser())
                assertEquals(UserSessionState.Guest, manager.sessionState.value)

                // Once B fails, deferred sign-out clears SDK to null and stays Guest.
                deliverB.complete(Unit)
                assertTrue(loginJob.await() is AuthResult.Error)
                runCurrent()
                assertNull(auth.currentUser())
                assertEquals(UserSessionState.Guest, manager.sessionState.value)
            } finally {
                parkResume.complete(Unit)
                deliverB.complete(Unit)
                scope.cancel()
            }
        }

    @Test
    fun p301_failedSignInBumpsReactiveGenerationFlow_refreshesDialogKeyAndAllowsFreshConfirm() =
        runTest(mainDispatcherRule.testDispatcher) {
            val auth = FakeAuthRepository().apply { seedAccount("uA", "a@test.vn", "Pass1234") }
            val users = FakeUserRepository()
            val cartRepo = FakeCartRepository()
            val guest = (cartRepo.startNewGuestSession(false) as CartOperationResult.Success).value
            cartRepo.addItem(
                owner = guest,
                food = TestMenuFixtures.food(id = "f1", priceVnd = 50_000L),
                quantity = 2,
                note = "PROTECTED_GUEST",
            )
            cartRepo.addItem(
                owner = CartOwner.Account("uA"),
                food = TestMenuFixtures.food(id = "f2", priceVnd = 75_000L),
                quantity = 1,
                note = "ACCOUNT_A_SAFE",
            )

            var corruptReads = true
            val lockStore =
                object : CartIsolationLockStore {
                    override fun getPendingOwnerKey(): String? = null

                    override fun readPendingOwnerKey(): CartIsolationLockReadResult =
                        if (corruptReads) {
                            CartIsolationLockReadResult.ReadError(
                                IllegalStateException("corrupted prefs")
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

                val genBefore = manager.currentSessionGeneration
                val firstKey = vm.cartRecoveryUiState.value.dialogContextKey
                assertNotNull(firstKey)
                assertEquals("guest|$genBefore|1", firstKey)

                // Failed signIn keeps sessionState=Guest and JournalReadError, but bumps generation
                assertTrue(manager.signIn("a@test.vn", "WrongPass999") is AuthResult.Error)
                runCurrent()

                val genAfter = manager.currentSessionGeneration
                assertTrue(genAfter > genBefore)
                val refreshedKey = vm.cartRecoveryUiState.value.dialogContextKey
                assertEquals("guest|$genAfter|1", refreshedKey)
                assertNotEquals(firstKey, refreshedKey)

                // Stale confirmation with firstKey MUST be rejected and preserve guest items
                vm.resetUnreadableCartIsolationLock(expectedContextKey = firstKey)
                runCurrent()
                assertTrue(manager.cartIsolationState.value is CartIsolationState.JournalReadError)
                assertEquals(1, cartRepo.getCartSnapshot(guest).size)

                // Fresh confirmation with refreshedKey MUST succeed and preserve Account A's cart
                vm.resetUnreadableCartIsolationLock(expectedContextKey = refreshedKey)
                runCurrent()
                assertEquals(CartIsolationState.Clear, manager.cartIsolationState.value)
                assertNull(vm.cartRecoveryUiState.value.dialogContextKey)
                assertEquals(1, cartRepo.getCartSnapshot(CartOwner.Account("uA")).size)
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun transportStability_staleKeepAliveEofAndConnectionReset_classifiedAsNetworkError() {
        val eofWrapped =
            RuntimeException(
                "An internal error has occurred. [ unexpected end of stream on com.android.okhttp.Address@1234 ]"
            )
        val resetWrapped = RuntimeException("An internal error has occurred. [ Connection reset ]")
        val directEof = EOFException("eof")
        val directSocket = SocketException("Connection reset")

        assertTrue(FirebaseAuthRepositoryImpl.isStaleKeepAliveTransportError(eofWrapped))
        assertTrue(FirebaseAuthRepositoryImpl.isStaleKeepAliveTransportError(resetWrapped))
        assertTrue(FirebaseAuthRepositoryImpl.isStaleKeepAliveTransportError(directEof))
        assertTrue(FirebaseAuthRepositoryImpl.isStaleKeepAliveTransportError(directSocket))
        assertEquals(
            AuthError.NetworkError,
            FirebaseAuthRepositoryImpl.mapAuthException(eofWrapped),
        )
        assertEquals(
            AuthError.NetworkError,
            FirebaseAuthRepositoryImpl.mapAuthException(resetWrapped),
        )
        assertEquals(
            AuthError.Unknown,
            FirebaseAuthRepositoryImpl.mapAuthException(IllegalStateException("other")),
        )
    }
}
