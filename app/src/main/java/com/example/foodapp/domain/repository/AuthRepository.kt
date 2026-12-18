package com.example.foodapp.domain.repository

import com.example.foodapp.domain.model.AuthResult
import com.example.foodapp.domain.model.AuthState
import com.example.foodapp.domain.model.AuthUser
import com.example.foodapp.domain.session.SessionRevocationStore
import kotlinx.coroutines.flow.StateFlow

interface AuthRepository {
    val authState: StateFlow<AuthState>

    fun currentUser(): AuthUser?

    /**
     * Monotonic counter incremented whenever an explicit authentication succeeds on the underlying
     * SDK. Allows conditional sign-out to distinguish an older session of the same UID from a newer
     * re-authentication of that UID.
     */
    fun currentAuthEpoch(): Long = 0L

    suspend fun reloadCurrentUser(): AuthResult<AuthUser?>

    suspend fun signInWithEmail(email: String, password: String): AuthResult<AuthUser>

    suspend fun registerWithEmail(
        fullName: String,
        email: String,
        password: String,
    ): AuthResult<AuthUser>

    suspend fun sendPasswordResetEmail(email: String): AuthResult<Unit>

    suspend fun changePassword(currentPassword: String, newPassword: String): AuthResult<Unit>

    suspend fun signOut(): AuthResult<Unit>

    /**
     * Atomically signs out the underlying SDK ONLY if the currently authenticated user still
     * matches [expectedUid] (and [expectedAuthEpoch], when provided). Never signs out a newer user
     * or a freshly re-authenticated session of the same UID.
     */
    suspend fun signOutIfCurrentUser(
        expectedUid: String,
        expectedAuthEpoch: Long? = null,
    ): AuthResult<Unit> =
        if (
            currentUser()?.uid == expectedUid &&
                (expectedAuthEpoch == null || currentAuthEpoch() == expectedAuthEpoch)
        ) {
            signOut()
        } else {
            AuthResult.Success(Unit)
        }

    /**
     * Optional persistent [SessionRevocationStore] bound to this repository's underlying app
     * instance, allowing non-DI callers (e.g. integration tests) to inherit process-death-safe
     * revocation storage automatically.
     */
    fun defaultSessionRevocationStore(): SessionRevocationStore? = null

    /** Independent file used when a revocation cannot be committed to the primary journal. */
    fun fallbackSessionRevocationStore(): SessionRevocationStore? = null
}
