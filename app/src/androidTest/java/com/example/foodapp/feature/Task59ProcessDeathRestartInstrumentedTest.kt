package com.example.foodapp.feature

import android.content.Context
import android.os.Process
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.foodapp.data.local.AppDatabase
import com.example.foodapp.data.repository.CartRepositoryImpl
import com.example.foodapp.data.repository.FirebaseAuthRepositoryImpl
import com.example.foodapp.domain.model.AuthResult
import com.example.foodapp.domain.model.AuthState
import com.example.foodapp.domain.model.CartOperationResult
import com.example.foodapp.domain.model.CartOwner
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.UserAddress
import com.example.foodapp.domain.model.UserProfile
import com.example.foodapp.domain.model.UserRole
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.repository.CartRepository
import com.example.foodapp.domain.repository.UserRepository
import com.example.foodapp.domain.session.UserSessionManager
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real-device 2-PID process-death regression test for Task 5.9 P2-01.
 *
 * Verifies that even if the app is hard-killed (`adb shell am force-stop`) mid-Room-park AFTER
 * `signOut()` persisted pending revocation to `SharedPreferences` and BEFORE `FirebaseAuth` SDK
 * cleared user A on disk, a freshly started `UserSessionManager` on a brand-new PID:
 * 1. NEVER emits `Customer(A)` or `Admin(A)` even transiently;
 * 2. Completes `FirebaseAuth.signOut()` on disk so `auth.currentUser() == null`;
 * 3. Lands cleanly in `UserSessionState.Guest`.
 */
@RunWith(AndroidJUnit4::class)
class Task59ProcessDeathRestartInstrumentedTest {

    @Test
    fun setupMidParkProcessDeath() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val repo = CartRepositoryImpl(db, db.cartDao())
        val users = SimpleCustomerUserRepository()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val app = getOrInitRestartFirebaseApp(context)
        val sdk = FirebaseAuth.getInstance(app).apply { useEmulator("10.0.2.2", 9099) }
        val auth = FirebaseAuthRepositoryImpl(sdk, scope)

        val parkPaused = CompletableDeferred<Unit>()
        val parkHold = CompletableDeferred<Unit>()
        var pausePark = false
        var leaveSuspended = false
        val pausingCart =
            object : CartRepository by repo {
                override suspend fun parkActiveGuestSessionForAccount(
                    targetOwner: CartOwner.Account,
                    startFreshGuest: Boolean,
                ): CartOperationResult<CartOwner.Guest?> {
                    if (pausePark && startFreshGuest) {
                        parkPaused.complete(Unit)
                        parkHold.await()
                    }
                    return repo.parkActiveGuestSessionForAccount(targetOwner, startFreshGuest)
                }
            }

        try {
            auth.signOut()
            withTimeout(10_000) { auth.authState.first { it == AuthState.Unauthenticated } }
            val unique = UUID.randomUUID().toString()
            val emailA = "restart59-$unique@example.test"
            val regA = auth.registerWithEmail("User A", emailA, "Pass1234")
            check(regA is AuthResult.Success) { "Registration A failed: $regA" }
            val uidA = regA.data.uid
            auth.signOut()
            withTimeout(10_000) { auth.authState.first { it == AuthState.Unauthenticated } }

            // Use the exact 4-arg constructor (inherits per-FirebaseApp SharedPrefs revocation).
            val manager = UserSessionManager(auth, users, pausingCart, scope)
            withTimeout(10_000) { manager.sessionState.first { it == UserSessionState.Guest } }
            check(manager.signIn(emailA, "Pass1234") is AuthResult.Success)
            check((manager.sessionState.value as UserSessionState.Customer).user.uid == uidA)

            pausePark = true
            val signOutJob = scope.launch { manager.signOut() }
            withTimeout(10_000) { parkPaused.await() }

            // At this exact cut-point: revocation is committed on disk, while FirebaseAuth SDK
            // STILL persists uidA on disk. Save uidA & current PID and exit without finishing.
            assertEquals(uidA, auth.currentUser()?.uid)
            val saved =
                context
                    .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_UID, uidA)
                    .putInt(KEY_PID, Process.myPid())
                    .commit()
            assertTrue("Failed to commit restart test marker", saved)
            // In the two-process test let instrumentation termination stop the suspended
            // writer. Cancelling it here can run cleanup and erase the SDK precondition.
            if (
                InstrumentationRegistry.getArguments().getString("task59_require_new_pid") == "true"
            ) {
                leaveSuspended = true
            }
            if (!leaveSuspended) signOutJob.cancelAndJoin()
        } finally {
            if (!leaveSuspended) {
                parkHold.complete(Unit)
                scope.cancel()
                db.close()
            }
        }
    }

    @Test
    fun verifyAfterForceStop() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val prevPid = prefs.getInt(KEY_PID, -1)
        val uidA = prefs.getString(KEY_UID, null)

        val requireNewPid =
            InstrumentationRegistry.getArguments().getString("task59_require_new_pid") == "true"
        // When run inside the full single-PID connected suite without a prior force-stop,
        // execute setupMidParkProcessDeath inline first if no marker exists yet.
        if (prevPid <= 0 || uidA.isNullOrBlank()) {
            assertFalse(
                "2-PID verification requires setupMidParkProcessDeath to run before force-stop",
                requireNewPid,
            )
            setupMidParkProcessDeath()
        }
        val effectiveUidA = checkNotNull(prefs.getString(KEY_UID, null))
        val recordedPid = prefs.getInt(KEY_PID, -1)
        val currentPid = Process.myPid()
        if (requireNewPid) {
            assertTrue("Expected positive recorded PID", recordedPid > 0)
            assertNotEquals(
                "Expected brand-new PID after adb shell am force-stop",
                recordedPid,
                currentPid,
            )
        }

        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val repo = CartRepositoryImpl(db, db.cartDao())
        val users = SimpleCustomerUserRepository()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val app = getOrInitRestartFirebaseApp(context)
        val sdk = FirebaseAuth.getInstance(app).apply { useEmulator("10.0.2.2", 9099) }
        val auth = FirebaseAuthRepositoryImpl(sdk, scope)
        val observedStates = CopyOnWriteArrayList<UserSessionState>()

        try {
            // Confirm FirebaseAuth SDK on disk actually still held uidA before startup!
            val sdkBeforeStartup = auth.currentUser()?.uid
            if (requireNewPid) assertEquals(effectiveUidA, sdkBeforeStartup)
            val manager = UserSessionManager(auth, users, repo, scope)
            val collector =
                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    manager.sessionState.collect { observedStates.add(it) }
                }
            val finalState =
                withTimeout(10_000) {
                    manager.sessionState.first {
                        it is UserSessionState.Guest || it is UserSessionState.Customer
                    }
                }
            collector.cancel()

            assertFalse(
                "pid=$recordedPid->$currentPid sdkBefore=$sdkBeforeStartup observed=$observedStates",
                observedStates.any {
                    (it is UserSessionState.Customer && it.user.uid == effectiveUidA) ||
                        (it is UserSessionState.Admin && it.user.uid == effectiveUidA) ||
                        (it is UserSessionState.VerifyingRole && it.user.uid == effectiveUidA)
                },
            )
            assertEquals(UserSessionState.Guest, finalState)
            assertNull(
                "FirebaseAuth SDK must be signed out on restart (pid=$recordedPid->$currentPid)",
                auth.currentUser(),
            )
        } finally {
            prefs.edit().clear().commit()
            auth.signOut()
            scope.cancel()
            db.close()
            runCatching { app.delete() }
        }
    }

    @Test fun cancelledLoginCannotActivateAfterLogout() = verifyCancelledWriter(register = false)

    @Test
    fun cancelledRegistrationCannotActivateAfterLogout() = verifyCancelledWriter(register = true)

    private fun verifyCancelledWriter(register: Boolean) = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val app = getOrInitRestartFirebaseApp(context)
        val sdk = FirebaseAuth.getInstance(app).apply { useEmulator("10.0.2.2", 9099) }
        val auth = FirebaseAuthRepositoryImpl(sdk, scope)
        val suffix = UUID.randomUUID()
        val a = "a-$suffix@example.test"
        val b = "b-$suffix@example.test"
        try {
            auth.signOut()
            if (!register) {
                check(auth.registerWithEmail("User B", b, "Pass1234") is AuthResult.Success)
                auth.signOut()
            }
            val manager =
                UserSessionManager(
                    auth,
                    SimpleCustomerUserRepository(),
                    CartRepositoryImpl(db, db.cartDao()),
                    scope,
                )
            withTimeout(10_000) { manager.sessionState.first { it == UserSessionState.Guest } }
            check(manager.register("User A", a, "0901234567", "Pass1234") is AuthResult.Success)
            val states = CopyOnWriteArrayList<UserSessionState>()
            val observer =
                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    manager.sessionState.collect { states.add(it) }
                }
            // Start the SDK request before cancelling its caller.
            val attempt =
                launch(start = CoroutineStart.UNDISPATCHED) {
                    if (register) manager.register("User B", b, "0901234567", "Pass1234")
                    else manager.signIn(b, "Pass1234")
                }
            attempt.cancelAndJoin()
            assertTrue(attempt.isCancelled)
            assertTrue(withTimeout(20_000) { manager.signOut() } is AuthResult.Success)
            assertNull(sdk.currentUser)
            assertEquals(UserSessionState.Guest, manager.sessionState.value)
            // A fresh write must not be cleared by the preceding task's completion.
            assertTrue(manager.signIn(a, "Pass1234") is AuthResult.Success)
            assertEquals(a, sdk.currentUser?.email)
            observer.cancel()
            assertFalse(
                states.any {
                    when (it) {
                        is UserSessionState.Customer -> it.user.email == b
                        is UserSessionState.Admin -> it.user.email == b
                        is UserSessionState.VerifyingRole -> it.user.email == b
                        else -> false
                    }
                }
            )
        } finally {
            auth.signOut()
            scope.cancel()
            db.close()
            app.delete()
        }
    }

    private fun getOrInitRestartFirebaseApp(context: Context): FirebaseApp {
        FirebaseApp.getApps(context)
            .firstOrNull { it.name == RESTART_APP_NAME }
            ?.let {
                return it
            }
        val opts =
            FirebaseOptions.Builder()
                .setProjectId("demo-uilovefoodapp")
                .setApplicationId("1:1234567890:android:abcdef1234567890")
                .setApiKey("fake-api-key")
                .build()
        return FirebaseApp.initializeApp(context, opts, RESTART_APP_NAME)
    }

    private class SimpleCustomerUserRepository : UserRepository {
        private val profiles = LinkedHashMap<String, UserProfile>()

        override suspend fun getUserRole(uid: String): AuthResult<UserRole> =
            AuthResult.Success(UserRole.CUSTOMER)

        override fun observeUserRole(uid: String): Flow<AuthResult<UserRole>> =
            flowOf(AuthResult.Success(UserRole.CUSTOMER))

        override fun observeUserProfile(uid: String): Flow<DataStreamState<UserProfile?>> =
            flowOf(DataStreamState.Success(profiles[uid]))

        override suspend fun getUserProfile(uid: String): AuthResult<UserProfile?> =
            AuthResult.Success(profiles[uid])

        override suspend fun upsertUserProfile(profile: UserProfile): AuthResult<UserProfile> {
            profiles[profile.uid] = profile
            return AuthResult.Success(profile)
        }

        override suspend fun createUserProfileIfAbsent(
            profile: UserProfile
        ): AuthResult<UserProfile> {
            val existing = profiles.putIfAbsent(profile.uid, profile)
            return AuthResult.Success(existing ?: profile)
        }

        override suspend fun updateUserProfile(
            uid: String,
            fullName: String,
            phone: String,
        ): AuthResult<UserProfile> {
            val updated =
                (profiles[uid]
                        ?: UserProfile(
                            uid = uid,
                            fullName = fullName,
                            email = "",
                            phone = phone,
                            createdAt = 1L,
                            updatedAt = 1L,
                        ))
                    .copy(fullName = fullName, phone = phone)
            profiles[uid] = updated
            return AuthResult.Success(updated)
        }

        override fun observeAddresses(uid: String): Flow<DataStreamState<List<UserAddress>>> =
            flowOf(DataStreamState.Success(emptyList()))

        override suspend fun saveAddress(
            uid: String,
            address: UserAddress,
        ): AuthResult<UserAddress> = AuthResult.Success(address)

        override suspend fun deleteAddress(uid: String, addressId: String): AuthResult<Unit> =
            AuthResult.Success(Unit)

        override suspend fun setDefaultAddress(uid: String, addressId: String): AuthResult<Unit> =
            AuthResult.Success(Unit)
    }

    private companion object {
        private const val RESTART_APP_NAME = "task59RestartApp"
        private const val PREFS_NAME = "task59_restart_marker"
        private const val KEY_UID = "uid"
        private const val KEY_PID = "pid"
    }
}
