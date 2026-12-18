package com.example.foodapp.domain.session

import com.example.foodapp.domain.model.AuthResult
import com.example.foodapp.domain.model.CartOperationResult
import com.example.foodapp.domain.model.CartOwner
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.repository.CartRepository
import com.example.foodapp.testutil.FakeAuthRepository
import com.example.foodapp.testutil.FakeCartRepository
import com.example.foodapp.testutil.FakeUserRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class Task510SessionSafetyTest {
    @Test
    fun noRevocationStorage_securesCartAndRevokesSdkBeforeRoomWaits() = runTest {
        val auth = FakeAuthRepository().apply { seedAccount("A", "a@test.vn", "Pass1234") }
        val journal =
            object : SessionRevocationStore by InMemorySessionRevocationStore() {
                override fun markPendingRevocation(uid: String) = false
            }
        val locks = InMemoryCartIsolationLockStore()
        val repo = FakeCartRepository()
        var checked = false
        val cart =
            object : CartRepository by repo {
                override suspend fun parkActiveGuestSessionForAccount(
                    targetOwner: CartOwner.Account,
                    startFreshGuest: Boolean,
                ): CartOperationResult<CartOwner.Guest?> {
                    if (startFreshGuest) {
                        assertEquals(targetOwner.storageKey, locks.getPendingOwnerKey())
                        assertNull(
                            "SDK retained a revocable session with no durable marker",
                            auth.currentUser(),
                        )
                        checked = true
                    }
                    return repo.parkActiveGuestSessionForAccount(targetOwner, startFreshGuest)
                }
            }
        val manager =
            UserSessionManager(
                auth,
                FakeUserRepository(),
                cart,
                backgroundScope,
                System::currentTimeMillis,
                locks,
                journal,
            )
        manager.sessionState.first { it == UserSessionState.Guest }
        assertTrue(manager.signIn("a@test.vn", "Pass1234") is AuthResult.Success)
        assertTrue(manager.signOut() is AuthResult.Success)
        assertTrue(checked)
        assertEquals(UserSessionState.Guest, manager.sessionState.value)
        assertNull(locks.getPendingOwnerKey())
    }

    @Test
    fun fallbackSurvivesRestartAndClearsBothCopies() {
        val primary =
            object : SessionRevocationStore by InMemorySessionRevocationStore() {
                override fun markPendingRevocation(uid: String) = false
            }
        val backup = InMemorySessionRevocationStore()
        assertTrue(FallbackRevocationStore(primary, backup).markPendingRevocation("A"))
        val restarted = FallbackRevocationStore(primary, backup)
        assertEquals(SessionRevocationReadResult.Present("A"), restarted.readPendingRevocation())
        assertTrue(restarted.clearPendingRevocation())
        assertEquals(SessionRevocationReadResult.Missing, backup.readPendingRevocation())
    }

    @Test
    fun inconsistentJournalsFailClosed() {
        val primary = InMemorySessionRevocationStore().apply { markPendingRevocation("B") }
        val backup = InMemorySessionRevocationStore().apply { markPendingRevocation("A") }
        val store = FallbackRevocationStore(primary, backup)
        assertTrue(store.readPendingRevocation() is SessionRevocationReadResult.ReadError)
        assertTrue(store.clearPendingRevocation())
        assertEquals(SessionRevocationReadResult.Missing, store.readPendingRevocation())
    }
}
