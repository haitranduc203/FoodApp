package com.example.foodapp.data.repository

import com.example.foodapp.di.ApplicationScope
import com.example.foodapp.domain.model.AuthError
import com.example.foodapp.domain.model.AuthResult
import com.example.foodapp.domain.model.AuthState
import com.example.foodapp.domain.model.AuthUser
import com.example.foodapp.domain.model.AuthValidators
import com.example.foodapp.domain.repository.AuthRepository
import com.example.foodapp.domain.session.SessionRevocationStore
import com.example.foodapp.domain.session.SharedPrefsSessionRevocationStore
import com.google.android.gms.tasks.Task
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseAuthRecentLoginRequiredException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseAuthWeakPasswordException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.UserProfileChangeRequest
import java.io.EOFException
import java.io.IOException
import java.net.SocketException
import java.util.concurrent.atomic.AtomicLong
import java.util.logging.Level
import java.util.logging.Logger
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout

@Singleton
class FirebaseAuthRepositoryImpl
@Inject
constructor(
    private val firebaseAuth: FirebaseAuth,
    @param:ApplicationScope private val applicationScope: CoroutineScope,
) : AuthRepository {

    private val sdkAuthMutex = Mutex()
    private val authEpoch = AtomicLong(0L)
    @Volatile private var pendingWriter: PendingWriter? = null

    private class PendingWriter(val previousUid: String?)

    override val authState: StateFlow<AuthState> =
        callbackFlow {
                val listener = FirebaseAuth.AuthStateListener { trySend(Unit) }
                firebaseAuth.addAuthStateListener(listener)
                awaitClose { firebaseAuth.removeAuthStateListener(listener) }
            }
            // Never queue a captured user from an abandoned SDK operation.
            .map {
                sdkAuthMutex.withLock {
                    currentUser()?.let { AuthState.Authenticated(it) } ?: AuthState.Unauthenticated
                }
            }
            .distinctUntilChanged()
            .stateIn(
                scope = applicationScope,
                started = SharingStarted.Eagerly,
                initialValue = AuthState.Loading,
            )

    override fun currentUser(): AuthUser? {
        // Synchronous callers must not observe a new UID while the SDK result is unclaimed.
        val writer = pendingWriter
        val user = firebaseAuth.currentUser ?: return null
        return if (writer != null && writer.previousUid != user.uid) null
        else user.toDomainAuthUser()
    }

    override fun currentAuthEpoch(): Long = authEpoch.get()

    override fun defaultSessionRevocationStore(): SessionRevocationStore =
        SharedPrefsSessionRevocationStore(
            context = firebaseAuth.app.applicationContext,
            prefsName =
                "${SharedPrefsSessionRevocationStore.DEFAULT_PREFS_NAME}_${firebaseAuth.app.name}",
        )

    override fun fallbackSessionRevocationStore(): SessionRevocationStore =
        SharedPrefsSessionRevocationStore(
            context = firebaseAuth.app.applicationContext,
            prefsName = "foodapp_revocation_backup_${firebaseAuth.app.name}",
        )

    override suspend fun reloadCurrentUser(): AuthResult<AuthUser?> {
        val epochBeforeReload = currentAuthEpoch()
        val current = firebaseAuth.currentUser ?: return AuthResult.Success(null)
        return try {
            withTimeout(AUTH_OPERATION_TIMEOUT_MILLIS) {
                current.reload().awaitResult()
                current.getIdToken(false).awaitResult()
            }
            val refreshed = firebaseAuth.currentUser?.toDomainAuthUser()
            if (refreshed == null) {
                AuthResult.Error(AuthError.SessionExpired)
            } else {
                AuthResult.Success(refreshed)
            }
        } catch (e: CancellationException) {
            if (e is TimeoutCancellationException) {
                AuthResult.Error(AuthError.NetworkError)
            } else {
                throw e
            }
        } catch (e: Exception) {
            LOGGER.log(Level.WARNING, "Failed to reload FirebaseAuth user", e)
            val mapped = mapAuthException(e, isReload = true)
            if (mapped == AuthError.SessionExpired) {
                signOutIfCurrentUser(current.uid, epochBeforeReload)
            }
            AuthResult.Error(mapped)
        }
    }

    // Keep the SDK writer lock until the actual Task finishes. Coroutine cancellation
    // only stops waiting for Firebase, it does not cancel its sign-in side effect.
    private suspend fun authenticate(
        start: () -> Task<com.google.firebase.auth.AuthResult>
    ): com.google.firebase.auth.AuthResult =
        withTimeout(AUTH_OPERATION_TIMEOUT_MILLIS) {
            sdkAuthMutex.lock()
            var completionOwnsLock = false
            try {
                pendingWriter = PendingWriter(firebaseAuth.currentUser?.uid)
                val task = start()
                try {
                    task.awaitResult().also { authEpoch.incrementAndGet() }
                } catch (cancelled: CancellationException) {
                    completionOwnsLock = true
                    task.addOnCompleteListener { finished ->
                        try {
                            // No subsequent login can have acquired this lock, even for the same
                            // UID.
                            if (
                                finished.isSuccessful &&
                                    finished.result.user?.uid == firebaseAuth.currentUser?.uid
                            ) {
                                firebaseAuth.signOut()
                            }
                        } finally {
                            pendingWriter = null
                            sdkAuthMutex.unlock()
                        }
                    }
                    throw cancelled
                }
            } finally {
                if (!completionOwnsLock) {
                    pendingWriter = null
                    sdkAuthMutex.unlock()
                }
            }
        }

    override suspend fun signInWithEmail(email: String, password: String): AuthResult<AuthUser> {
        val normalizedEmail = AuthValidators.normalizeEmail(email)
        if (!AuthValidators.isValidEmail(normalizedEmail)) {
            return AuthResult.Error(AuthError.InvalidEmail)
        }
        if (password.isEmpty()) {
            return AuthResult.Error(AuthError.InvalidCredentials)
        }
        return try {
            val result = authenticate {
                firebaseAuth.signInWithEmailAndPassword(normalizedEmail, password)
            }
            val signedInUser = result.user ?: firebaseAuth.currentUser
            if (signedInUser == null) {
                AuthResult.Error(AuthError.Unknown)
            } else {
                runCatching {
                    withTimeout(TOKEN_SYNC_TIMEOUT_MILLIS) {
                        signedInUser.getIdToken(false).awaitResult()
                    }
                }
                AuthResult.Success(signedInUser.toDomainAuthUser())
            }
        } catch (e: CancellationException) {
            if (e is TimeoutCancellationException) {
                AuthResult.Error(AuthError.NetworkError)
            } else {
                throw e
            }
        } catch (e: Exception) {
            LOGGER.log(Level.WARNING, "FirebaseAuth signIn failed", e)
            AuthResult.Error(mapAuthException(e))
        }
    }

    override suspend fun registerWithEmail(
        fullName: String,
        email: String,
        password: String,
    ): AuthResult<AuthUser> {
        val cleanName = fullName.trim()
        val normalizedEmail = AuthValidators.normalizeEmail(email)
        if (!AuthValidators.isValidEmail(normalizedEmail)) {
            return AuthResult.Error(AuthError.InvalidEmail)
        }
        if (!AuthValidators.isValidPassword(password)) {
            return AuthResult.Error(AuthError.WeakPassword)
        }
        return try {
            val result = authenticate {
                firebaseAuth.createUserWithEmailAndPassword(normalizedEmail, password)
            }
            val createdUser = result.user ?: firebaseAuth.currentUser
            if (createdUser == null) {
                AuthResult.Error(AuthError.Unknown)
            } else {
                if (cleanName.isNotEmpty()) {
                    runCatching {
                        withTimeout(TOKEN_SYNC_TIMEOUT_MILLIS) {
                            val profileUpdate =
                                UserProfileChangeRequest.Builder().setDisplayName(cleanName).build()
                            createdUser.updateProfile(profileUpdate).awaitResult()
                        }
                    }
                }
                runCatching {
                    withTimeout(TOKEN_SYNC_TIMEOUT_MILLIS) {
                        createdUser.getIdToken(false).awaitResult()
                    }
                }
                AuthResult.Success(
                    createdUser.toDomainAuthUser(fallbackDisplayName = cleanName.ifEmpty { null })
                )
            }
        } catch (e: CancellationException) {
            if (e is TimeoutCancellationException) {
                AuthResult.Error(AuthError.NetworkError)
            } else {
                throw e
            }
        } catch (e: Exception) {
            LOGGER.log(Level.WARNING, "FirebaseAuth registration failed", e)
            AuthResult.Error(mapAuthException(e))
        }
    }

    override suspend fun sendPasswordResetEmail(email: String): AuthResult<Unit> {
        val normalizedEmail = AuthValidators.normalizeEmail(email)
        if (!AuthValidators.isValidEmail(normalizedEmail)) {
            return AuthResult.Error(AuthError.InvalidEmail)
        }
        return try {
            withTimeout(AUTH_OPERATION_TIMEOUT_MILLIS) {
                firebaseAuth.sendPasswordResetEmail(normalizedEmail).awaitResult()
            }
            AuthResult.Success(Unit)
        } catch (e: CancellationException) {
            if (e is TimeoutCancellationException) {
                AuthResult.Error(AuthError.NetworkError)
            } else {
                throw e
            }
        } catch (e: Exception) {
            LOGGER.log(Level.WARNING, "FirebaseAuth sendPasswordResetEmail failed", e)
            AuthResult.Error(mapAuthException(e))
        }
    }

    override suspend fun changePassword(
        currentPassword: String,
        newPassword: String,
    ): AuthResult<Unit> {
        val user = firebaseAuth.currentUser ?: return AuthResult.Error(AuthError.SessionExpired)
        val email = user.email?.trim().orEmpty()
        if (email.isEmpty()) {
            return AuthResult.Error(AuthError.SessionExpired)
        }
        if (currentPassword.isEmpty()) {
            return AuthResult.Error(AuthError.InvalidCredentials)
        }
        if (!AuthValidators.isValidPassword(newPassword)) {
            return AuthResult.Error(AuthError.WeakPassword)
        }
        return try {
            withTimeout(AUTH_OPERATION_TIMEOUT_MILLIS) {
                val credential = EmailAuthProvider.getCredential(email, currentPassword)
                user.reauthenticate(credential).awaitResult()
                user.updatePassword(newPassword).awaitResult()
            }
            AuthResult.Success(Unit)
        } catch (e: CancellationException) {
            if (e is TimeoutCancellationException) {
                AuthResult.Error(AuthError.NetworkError)
            } else {
                throw e
            }
        } catch (e: Exception) {
            LOGGER.log(Level.WARNING, "FirebaseAuth changePassword failed", e)
            AuthResult.Error(mapAuthException(e))
        }
    }

    override suspend fun signOut(): AuthResult<Unit> {
        return sdkAuthMutex.withLock {
            try {
                firebaseAuth.signOut()
                AuthResult.Success(Unit)
            } catch (e: Exception) {
                LOGGER.log(Level.WARNING, "FirebaseAuth signOut failed", e)
                AuthResult.Error(AuthError.Unknown)
            }
        }
    }

    override suspend fun signOutIfCurrentUser(
        expectedUid: String,
        expectedAuthEpoch: Long?,
    ): AuthResult<Unit> {
        return sdkAuthMutex.withLock {
            try {
                val currentUid = firebaseAuth.currentUser?.uid
                if (
                    currentUid == expectedUid &&
                        (expectedAuthEpoch == null || authEpoch.get() == expectedAuthEpoch)
                ) {
                    firebaseAuth.signOut()
                }
                AuthResult.Success(Unit)
            } catch (e: Exception) {
                LOGGER.log(Level.WARNING, "FirebaseAuth conditional signOut failed", e)
                AuthResult.Error(AuthError.Unknown)
            }
        }
    }

    private fun FirebaseUser.toDomainAuthUser(fallbackDisplayName: String? = null): AuthUser =
        AuthUser(
            uid = uid,
            email = email.orEmpty(),
            displayName = displayName?.takeIf { it.isNotBlank() } ?: fallbackDisplayName,
        )

    internal companion object {
        private const val AUTH_OPERATION_TIMEOUT_MILLIS = 15_000L
        private const val TOKEN_SYNC_TIMEOUT_MILLIS = 5_000L
        private val LOGGER = Logger.getLogger(FirebaseAuthRepositoryImpl::class.java.simpleName)

        internal fun mapAuthException(e: Throwable, isReload: Boolean = false): AuthError =
            when (e) {
                is FirebaseNetworkException -> AuthError.NetworkError
                is FirebaseTooManyRequestsException -> AuthError.TooManyRequests
                is FirebaseAuthWeakPasswordException -> AuthError.WeakPassword
                is FirebaseAuthUserCollisionException -> AuthError.EmailAlreadyInUse
                is FirebaseAuthRecentLoginRequiredException -> AuthError.RequiresRecentLogin
                is FirebaseAuthInvalidUserException -> {
                    when (e.errorCode) {
                        "ERROR_USER_DISABLED",
                        "ERROR_USER_TOKEN_EXPIRED",
                        "ERROR_INVALID_USER_TOKEN" -> AuthError.SessionExpired
                        "ERROR_USER_NOT_FOUND" ->
                            if (isReload) AuthError.SessionExpired else AuthError.UserNotFound
                        else -> if (isReload) AuthError.SessionExpired else AuthError.UserNotFound
                    }
                }
                is FirebaseAuthInvalidCredentialsException -> {
                    when (e.errorCode) {
                        "ERROR_INVALID_EMAIL" -> AuthError.InvalidEmail
                        "ERROR_USER_TOKEN_EXPIRED",
                        "ERROR_INVALID_USER_TOKEN" -> AuthError.SessionExpired
                        else -> AuthError.InvalidCredentials
                    }
                }
                is FirebaseAuthException -> {
                    when (e.errorCode) {
                        "ERROR_INVALID_EMAIL" -> AuthError.InvalidEmail
                        "ERROR_EMAIL_ALREADY_IN_USE" -> AuthError.EmailAlreadyInUse
                        "ERROR_WEAK_PASSWORD" -> AuthError.WeakPassword
                        "ERROR_TOO_MANY_REQUESTS" -> AuthError.TooManyRequests
                        "ERROR_REQUIRES_RECENT_LOGIN" -> AuthError.RequiresRecentLogin
                        "ERROR_USER_DISABLED",
                        "ERROR_USER_TOKEN_EXPIRED",
                        "ERROR_INVALID_USER_TOKEN" -> AuthError.SessionExpired
                        "ERROR_NETWORK_REQUEST_FAILED" -> AuthError.NetworkError
                        "ERROR_WRONG_PASSWORD",
                        "ERROR_INVALID_CREDENTIAL",
                        "INVALID_LOGIN_CREDENTIALS" -> AuthError.InvalidCredentials
                        else -> AuthError.Unknown
                    }
                }
                else ->
                    when {
                        hasExpiredSessionCause(e, isReload) -> AuthError.SessionExpired
                        isStaleKeepAliveTransportError(e) || e is IOException ->
                            AuthError.NetworkError
                        else -> AuthError.Unknown
                    }
            }

        internal fun hasExpiredSessionCause(e: Throwable, isReload: Boolean = false): Boolean {
            var current: Throwable? = e
            var depth = 0
            while (current != null && depth < 8) {
                val msg = current.message?.uppercase().orEmpty()
                if (msg.isNotEmpty()) {
                    if (
                        msg.contains("INVALID_REFRESH_TOKEN") ||
                            msg.contains("TOKEN_EXPIRED") ||
                            msg.contains("USER_TOKEN_EXPIRED") ||
                            msg.contains("INVALID_USER_TOKEN") ||
                            msg.contains("USER_DISABLED") ||
                            msg.contains("CREDENTIAL_TOO_OLD_LOGIN_AGAIN")
                    ) {
                        return true
                    }
                    if (isReload && msg.contains("USER_NOT_FOUND")) {
                        return true
                    }
                }
                current = current.cause
                depth++
            }
            return false
        }

        internal fun isStaleKeepAliveTransportError(e: Throwable): Boolean {
            var current: Throwable? = e
            var depth = 0
            while (current != null && depth < 8) {
                if (current is EOFException || current is SocketException) return true
                val msg = current.message?.lowercase().orEmpty()
                if (
                    msg.contains("unexpected end of stream") ||
                        msg.contains("connection reset") ||
                        msg.contains("broken pipe")
                ) {
                    return true
                }
                current = current.cause
                depth++
            }
            return false
        }
    }
}
