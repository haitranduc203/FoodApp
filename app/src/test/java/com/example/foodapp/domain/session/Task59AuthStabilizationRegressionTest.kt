package com.example.foodapp.domain.session

import com.example.foodapp.core.navigation.SessionViewModel
import com.example.foodapp.data.repository.FirebaseAuthRepositoryImpl
import com.example.foodapp.domain.model.AuthError
import com.example.foodapp.domain.model.AuthResult
import com.example.foodapp.domain.model.AuthState
import com.example.foodapp.domain.model.AuthUser
import com.example.foodapp.domain.model.CartOperationResult
import com.example.foodapp.domain.model.CartOwner
import com.example.foodapp.domain.model.UserProfile
import com.example.foodapp.domain.model.UserRole
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.repository.AuthRepository
import com.example.foodapp.domain.repository.CartRepository
import com.example.foodapp.testutil.FakeAuthRepository
import com.example.foodapp.testutil.FakeCartRepository
import com.example.foodapp.testutil.FakeUserRepository
import com.example.foodapp.testutil.MainDispatcherRule
import java.io.EOFException
import java.net.SocketException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class Task59AuthStabilizationRegressionTest {

    @get:Rule val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    @Test
    fun p201_midParkProcessDeath_recreatedManagerNeverExposesCustomerOrAdminA_andClearsSdk() =
        runTest(mainDispatcherRule.testDispatcher) {
            val auth =
                FakeAuthRepository().apply {
                    seedAccount("uA", "a@test.vn", "Pass1234")
                    seedAccount("uAdmin", "admin@test.vn", "Pass1234")
                }
            val users = FakeUserRepository().apply { rolesByUid["uAdmin"] = UserRole.ADMIN }
            val cartRepo = FakeCartRepository()
            val sharedRevocationStore = InMemorySessionRevocationStore()

            // 1) Customer A killed mid-Room-park (SDK still holds uA, revocation committed)
            val parkPaused = CompletableDeferred<Unit>()
            val parkHold = CompletableDeferred<Unit>()
            var pausePark = false
            val pausingCart =
                object : CartRepository by cartRepo {
                    override suspend fun parkActiveGuestSessionForAccount(
                        targetOwner: CartOwner.Account,
                        startFreshGuest: Boolean,
                    ): CartOperationResult<CartOwner.Guest?> {
                        if (pausePark && startFreshGuest) {
                            parkPaused.complete(Unit)
                            parkHold.await()
                        }
                        return cartRepo.parkActiveGuestSessionForAccount(
                            targetOwner,
                            startFreshGuest,
                        )
                    }
                }

            val scope1 = CoroutineScope(SupervisorJob() + mainDispatcherRule.testDispatcher)
            val m1 =
                UserSessionManager(
                    authRepository = auth,
                    userRepository = users,
                    cartRepository = pausingCart,
                    applicationScope = scope1,
                    clockMillis = System::currentTimeMillis,
                    cartIsolationLockStore = InMemoryCartIsolationLockStore(),
                    sessionRevocationStore = sharedRevocationStore,
                )
            withTimeout(5_000) { m1.sessionState.first { it == UserSessionState.Guest } }
            assertEquals(AuthResult.Success(UserRole.CUSTOMER), m1.signIn("a@test.vn", "Pass1234"))
            pausePark = true
            val killedSignOut = scope1.launch { m1.signOut() }
            withTimeout(5_000) { parkPaused.await() }
            // Simulate hard process death mid-park: SDK still holds uA, revocation is persisted.
            killedSignOut.cancel()
            scope1.cancel()
            assertEquals("uA", auth.currentUser()?.uid)
            assertEquals(
                SessionRevocationReadResult.Present("uA"),
                sharedRevocationStore.readPendingRevocation(),
            )

            // Recreated manager on new process MUST NOT emit Customer(uA) even transiently!
            val scope2 = CoroutineScope(SupervisorJob() + mainDispatcherRule.testDispatcher)
            val observedStates = CopyOnWriteArrayList<UserSessionState>()
            try {
                val m2 =
                    UserSessionManager(
                        authRepository = auth,
                        userRepository = users,
                        cartRepository = cartRepo,
                        applicationScope = scope2,
                        clockMillis = System::currentTimeMillis,
                        cartIsolationLockStore = InMemoryCartIsolationLockStore(),
                        sessionRevocationStore = sharedRevocationStore,
                    )
                val collector =
                    scope2.launch(start = CoroutineStart.UNDISPATCHED) {
                        m2.sessionState.collect { observedStates.add(it) }
                    }
                withTimeout(5_000) { m2.sessionState.first { it == UserSessionState.Guest } }
                runCurrent()
                collector.cancel()

                assertFalse(
                    "Revoked Customer(uA) must NEVER be emitted on restart: $observedStates",
                    observedStates.any {
                        it is UserSessionState.Customer || it is UserSessionState.VerifyingRole
                    },
                )
                assertNull(auth.currentUser())
                assertEquals(UserSessionState.Guest, m2.sessionState.value)
                assertEquals(
                    SessionRevocationReadResult.Missing,
                    sharedRevocationStore.readPendingRevocation(),
                )

                // Explicit re-login of same UID A succeeds cleanly after revocation cleared.
                assertEquals(
                    AuthResult.Success(UserRole.CUSTOMER),
                    m2.signIn("a@test.vn", "Pass1234"),
                )
                assertEquals("uA", (m2.sessionState.value as UserSessionState.Customer).user.uid)
            } finally {
                parkHold.complete(Unit)
                scope2.cancel()
            }

            // 2) Admin session revoked before process death MUST NOT emit Admin even transiently!
            auth.setAuthenticated(AuthUser("uAdmin", "admin@test.vn", "Admin"))
            sharedRevocationStore.markPendingRevocation("uAdmin")
            val scope3 = CoroutineScope(SupervisorJob() + mainDispatcherRule.testDispatcher)
            val adminObserved = CopyOnWriteArrayList<UserSessionState>()
            try {
                val m3 =
                    UserSessionManager(
                        authRepository = auth,
                        userRepository = users,
                        cartRepository = cartRepo,
                        applicationScope = scope3,
                        clockMillis = System::currentTimeMillis,
                        cartIsolationLockStore = InMemoryCartIsolationLockStore(),
                        sessionRevocationStore = sharedRevocationStore,
                    )
                val collector =
                    scope3.launch(start = CoroutineStart.UNDISPATCHED) {
                        m3.sessionState.collect { adminObserved.add(it) }
                    }
                withTimeout(5_000) { m3.sessionState.first { it == UserSessionState.Guest } }
                runCurrent()
                collector.cancel()

                assertFalse(
                    "Revoked Admin must NEVER be emitted on restart: $adminObserved",
                    adminObserved.any {
                        it is UserSessionState.Admin || it is UserSessionState.VerifyingRole
                    },
                )
                assertNull(auth.currentUser())
                assertEquals(UserSessionState.Guest, m3.sessionState.value)
            } finally {
                scope3.cancel()
            }
        }

    @Test
    fun p201_revocationStoreReadError_failsClosedToGuest_andRecoversOnExplicitSignIn() =
        runTest(mainDispatcherRule.testDispatcher) {
            val auth =
                FakeAuthRepository(
                        initialState = AuthState.Authenticated(AuthUser("uA", "a@test.vn", "A"))
                    )
                    .apply { seedAccount("uA", "a@test.vn", "Pass1234") }
            val users = FakeUserRepository()
            val cartRepo = FakeCartRepository()
            var corruptStore = true
            val store =
                object : SessionRevocationStore {
                    override fun readPendingRevocation(): SessionRevocationReadResult =
                        if (corruptStore) {
                            SessionRevocationReadResult.ReadError(
                                IllegalStateException("corrupt revocation prefs")
                            )
                        } else {
                            SessionRevocationReadResult.Missing
                        }

                    override fun markPendingRevocation(uid: String): Boolean = false

                    override fun clearPendingRevocation(): Boolean {
                        corruptStore = false
                        return true
                    }
                }
            val scope = CoroutineScope(SupervisorJob() + mainDispatcherRule.testDispatcher)
            val observed = CopyOnWriteArrayList<UserSessionState>()
            try {
                val manager =
                    UserSessionManager(
                        authRepository = auth,
                        userRepository = users,
                        cartRepository = cartRepo,
                        applicationScope = scope,
                        clockMillis = System::currentTimeMillis,
                        cartIsolationLockStore = InMemoryCartIsolationLockStore(),
                        sessionRevocationStore = store,
                    )
                val collector =
                    scope.launch(start = CoroutineStart.UNDISPATCHED) {
                        manager.sessionState.collect { observed.add(it) }
                    }
                withTimeout(5_000) { manager.sessionState.first { it == UserSessionState.Guest } }
                runCurrent()
                collector.cancel()

                assertFalse(
                    "Corrupt revocation store must fail closed and never expose Customer/Admin",
                    observed.any { it is UserSessionState.Customer || it is UserSessionState.Admin },
                )
                assertNull(auth.currentUser())
                assertEquals(UserSessionState.Guest, manager.sessionState.value)

                // Explicit sign-in clears corrupt revocation record and succeeds cleanly.
                assertEquals(
                    AuthResult.Success(UserRole.CUSTOMER),
                    manager.signIn("a@test.vn", "Pass1234"),
                )
                assertEquals(
                    "uA",
                    (manager.sessionState.value as UserSessionState.Customer).user.uid,
                )
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun p301_signInFailsAfterDeferredSignOut_completesSdkSignOutSynchronouslyBeforeReturning() =
        runTest(mainDispatcherRule.testDispatcher) {
            val auth =
                FakeAuthRepository().apply {
                    seedAccount("u1", "a@test.vn", "Pass1234")
                    seedAccount("u2", "b@test.vn", "Pass1234")
                }
            val users = FakeUserRepository()
            val cartRepo = FakeCartRepository()
            val failFirstConditionalSignOut = AtomicInteger(1)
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
            val flakySignOutAuth =
                object : AuthRepository by auth {
                    override suspend fun signInWithEmail(
                        email: String,
                        password: String,
                    ): AuthResult<AuthUser> {
                        if (email == "b@test.vn") deliverB.await()
                        return auth.signInWithEmail(email, password)
                    }

                    override suspend fun signOutIfCurrentUser(
                        expectedUid: String,
                        expectedAuthEpoch: Long?,
                    ): AuthResult<Unit> {
                        if (failFirstConditionalSignOut.getAndDecrement() > 0) {
                            // Simulate transient SDK signOut failure -> leaves deferred sign-out.
                            return AuthResult.Error(AuthError.Unknown)
                        }
                        return auth.signOutIfCurrentUser(expectedUid, expectedAuthEpoch)
                    }
                }

            val scope = CoroutineScope(SupervisorJob() + mainDispatcherRule.testDispatcher)
            try {
                val manager = UserSessionManager(flakySignOutAuth, users, wrappedCart, scope)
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
                // Because first signOutIfCurrentUser failed, signOut MUST NOT claim Success!
                assertTrue(logoutJob.await() is AuthResult.Error)
                assertEquals(UserSessionState.Guest, manager.sessionState.value)
                assertEquals("u1", auth.currentUser()?.uid)

                // Now let B fail: signIn() MUST synchronously finish deferred SDK sign-out BEFORE
                // returning AuthResult.Error (zero race without waiting for background jobs!).
                deliverB.complete(Unit)
                val loginResult = loginJob.await()
                assertTrue(loginResult is AuthResult.Error)
                assertNull(
                    "SDK must ALREADY be null the instant failed signIn returns",
                    auth.currentUser(),
                )
                assertEquals(UserSessionState.Guest, manager.sessionState.value)
            } finally {
                parkResume.complete(Unit)
                deliverB.complete(Unit)
                scope.cancel()
            }
        }

    @Test
    fun p302_registrationTransportDropAfterServerCreatesAccount_noAutoRetry_andSafeLoginRecovery() =
        runTest(mainDispatcherRule.testDispatcher) {
            val createUserAttempts = AtomicInteger(0)
            val backingAuth = FakeAuthRepository()
            val users = FakeUserRepository()
            val cartRepo = FakeCartRepository()

            // Simulate server creating account on first attempt then dropping HTTP response with
            // EOFException/SocketException so client currentUser remains null.
            val serverDropAuth =
                object : AuthRepository by backingAuth {
                    override suspend fun registerWithEmail(
                        fullName: String,
                        email: String,
                        password: String,
                    ): AuthResult<AuthUser> {
                        val attempt = createUserAttempts.incrementAndGet()
                        if (attempt == 1) {
                            backingAuth.seedAccount(
                                uid = "uid_created_on_server",
                                email = email,
                                password = password,
                                displayName = fullName,
                            )
                            val mapped =
                                FirebaseAuthRepositoryImpl.mapAuthException(
                                    SocketException("Connection reset")
                                )
                            return AuthResult.Error(mapped)
                        }
                        return backingAuth.registerWithEmail(fullName, email, password)
                    }
                }

            val scope = CoroutineScope(SupervisorJob() + mainDispatcherRule.testDispatcher)
            try {
                val manager = UserSessionManager(serverDropAuth, users, cartRepo, scope)
                withTimeout(5_000) { manager.sessionState.first { it == UserSessionState.Guest } }

                val regRes =
                    manager.register(
                        fullName = "Nguyễn An",
                        email = "drop@test.vn",
                        phone = "0909123456",
                        password = "Password123",
                    )
                // Must fail cleanly with NetworkError and NEVER auto-retry createUser!
                assertEquals(AuthResult.Error(AuthError.NetworkError), regRes)
                assertEquals(1, createUserAttempts.get())
                assertNull(backingAuth.currentUser())

                // Verify EOFException also maps strictly to NetworkError (never Unknown/Collision).
                assertEquals(
                    AuthError.NetworkError,
                    FirebaseAuthRepositoryImpl.mapAuthException(
                        EOFException("unexpected end of stream")
                    ),
                )

                // Safe recovery: user signs in with the server-created credentials -> profile is
                // created via createUserProfileIfAbsent without overwriting existing data.
                assertEquals(
                    AuthResult.Success(UserRole.CUSTOMER),
                    manager.signIn("drop@test.vn", "Password123"),
                )
                val customer = manager.sessionState.value as UserSessionState.Customer
                assertEquals("uid_created_on_server", customer.user.uid)
                assertEquals("Nguyễn An", customer.profile?.fullName)

                // If profile already existed on server, re-login preserves it verbatim!
                val existing =
                    UserProfile(
                        uid = "uid_created_on_server",
                        fullName = "Tên Đã Tồn Tại",
                        email = "drop@test.vn",
                        phone = "0911222333",
                        createdAt = 123456L,
                        updatedAt = 123456L,
                    )
                users.profilesByUid.value = mapOf("uid_created_on_server" to existing)
                assertTrue(manager.signOut() is AuthResult.Success)
                assertEquals(
                    AuthResult.Success(UserRole.CUSTOMER),
                    manager.signIn("drop@test.vn", "Password123"),
                )
                val restored = manager.sessionState.value as UserSessionState.Customer
                assertEquals("Tên Đã Tồn Tại", restored.profile?.fullName)
                assertEquals("0911222333", restored.profile?.phone)
                assertEquals(123456L, restored.profile?.createdAt)
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun improvement_concurrentGenerationIncrementsAcrossThreads_strictlyMonotonicAndSyncsDialogKey() =
        runBlocking {
            val auth = FakeAuthRepository().apply { seedAccount("u1", "a@test.vn", "Pass1234") }
            val users = FakeUserRepository()
            val cartRepo = FakeCartRepository()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val observedGenerations = CopyOnWriteArrayList<Long>()
            try {
                val manager = UserSessionManager(auth, users, cartRepo, scope)
                val vm = SessionViewModel(manager)
                withTimeout(5_000) { manager.sessionState.first { it == UserSessionState.Guest } }

                val collector =
                    scope.launch {
                        manager.sessionGenerationFlow.collect { observedGenerations.add(it) }
                    }

                // Stress-test concurrent failed signIn calls across 8 worker coroutines on
                // Dispatchers.Default (each bumps generation atomically via updateAndGet).
                val workers = 8
                val iterationsPerWorker = 25
                val beforeGen = manager.currentSessionGeneration
                val jobs =
                    (1..workers).map {
                        async(Dispatchers.Default) {
                            repeat(iterationsPerWorker) { manager.signIn("a@test.vn", "badpass") }
                        }
                    }
                jobs.awaitAll()
                collector.cancel()

                val expectedFinalGen = beforeGen + (workers * iterationsPerWorker)
                assertEquals(expectedFinalGen, manager.currentSessionGeneration)
                assertEquals(expectedFinalGen, manager.sessionGenerationFlow.value)

                // Every observed generation in StateFlow MUST be strictly non-decreasing (no
                // stale thread overwrite).
                for (i in 1 until observedGenerations.size) {
                    assertTrue(
                        "Generation regressed at index $i: ${observedGenerations[i - 1]} -> ${observedGenerations[i]}",
                        observedGenerations[i] >= observedGenerations[i - 1],
                    )
                }

                // Also verify cancellation during auth never deadlocks and keeps generation moving.
                val cancelJob =
                    async(Dispatchers.Default) { manager.signIn("a@test.vn", "badpass") }
                cancelJob.cancel(CancellationException("cancelled"))
                assertNotEquals(0L, manager.currentSessionGeneration)
                assertNull(vm.cartRecoveryUiState.value.dialogContextKey)
            } finally {
                scope.cancel()
            }
        }
}
