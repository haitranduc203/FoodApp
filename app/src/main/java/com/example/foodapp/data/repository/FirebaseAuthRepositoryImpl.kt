package com.example.foodapp.data.repository

import com.example.foodapp.di.ApplicationScope
import com.example.foodapp.domain.model.AuthError
import com.example.foodapp.domain.model.AuthResult
import com.example.foodapp.domain.model.AuthState
import com.example.foodapp.domain.model.AuthUser
import com.example.foodapp.domain.model.AuthValidators
import com.example.foodapp.domain.repository.AuthRepository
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
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withTimeout

@Singleton
class FirebaseAuthRepositoryImpl
@Inject
constructor(
    private val firebaseAuth: FirebaseAuth,
    @param:ApplicationScope private val applicationScope: CoroutineScope,
) : AuthRepository {

    override val authState: StateFlow<AuthState> =
        callbackFlow {
                val listener =
                    FirebaseAuth.AuthStateListener { auth ->
                        val user = auth.currentUser?.toDomainAuthUser()
                        trySend(
                            if (user != null) {
                                AuthState.Authenticated(user)
                            } else {
                                AuthState.Unauthenticated
                            }
                        )
                    }
                firebaseAuth.addAuthStateListener(listener)
                awaitClose { firebaseAuth.removeAuthStateListener(listener) }
            }
            .distinctUntilChanged()
            .stateIn(
                scope = applicationScope,
                started = SharingStarted.Eagerly,
                initialValue = AuthState.Loading,
            )

    override fun currentUser(): AuthUser? = firebaseAuth.currentUser?.toDomainAuthUser()

    override suspend fun reloadCurrentUser(): AuthResult<AuthUser?> {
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
                runCatching { firebaseAuth.signOut() }
            }
            AuthResult.Error(mapped)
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
            val result =
                withTimeout(AUTH_OPERATION_TIMEOUT_MILLIS) {
                    firebaseAuth.signInWithEmailAndPassword(normalizedEmail, password).awaitResult()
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
            val result =
                withTimeout(AUTH_OPERATION_TIMEOUT_MILLIS) {
                    firebaseAuth
                        .createUserWithEmailAndPassword(normalizedEmail, password)
                        .awaitResult()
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
        return try {
            firebaseAuth.signOut()
            AuthResult.Success(Unit)
        } catch (e: Exception) {
            LOGGER.log(Level.WARNING, "FirebaseAuth signOut failed", e)
            AuthResult.Error(AuthError.Unknown)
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
                else -> AuthError.Unknown
            }
    }
}
