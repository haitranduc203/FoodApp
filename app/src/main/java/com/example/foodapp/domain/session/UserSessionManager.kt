package com.example.foodapp.domain.session

import com.example.foodapp.di.ApplicationScope
import com.example.foodapp.domain.model.AuthError
import com.example.foodapp.domain.model.AuthResult
import com.example.foodapp.domain.model.AuthState
import com.example.foodapp.domain.model.AuthUser
import com.example.foodapp.domain.model.CartMergeConflictReason
import com.example.foodapp.domain.model.CartMergeResult
import com.example.foodapp.domain.model.CartOperationResult
import com.example.foodapp.domain.model.CartOwner
import com.example.foodapp.domain.model.GuestCartMergeStatus
import com.example.foodapp.domain.model.SessionEvent
import com.example.foodapp.domain.model.UserProfile
import com.example.foodapp.domain.model.UserRole
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.repository.AuthRepository
import com.example.foodapp.domain.repository.CartRepository
import com.example.foodapp.domain.repository.UserRepository
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import java.util.logging.Level
import java.util.logging.Logger
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

interface SessionStateProvider {
    val sessionState: StateFlow<UserSessionState>

    val cartIsolationState: StateFlow<CartIsolationState>
        get() = MutableStateFlow(CartIsolationState.Clear)

    suspend fun attemptCartIsolationRecovery(): Boolean = true
}

/**
 * Single unified source of truth for Guest / Customer / Admin session state across the app.
 *
 * Guarantees:
 * - Assigns a monotonic session generation BEFORE any async auth call and executes post-auth
 *   verification on [applicationScope] serialized behind [transitionMutex] so caller cancellation
 *   never leaves the session stuck in [UserSessionState.VerifyingRole], while late callbacks can
 *   never reverse a newer sign-out or account switch.
 * - Observes `Roles/{uid}` live and re-verifies role on app foreground; revoking ADMIN immediately
 *   drops administrative access and clears admin navigation back stack BEFORE syncing customer
 *   profile asynchronously.
 * - Persists unmerged/conflicted guest cart ownership durably inside Room SQLite
 *   (`guest_sessions.state = 'PENDING_MERGE'`, `pending_target_owner_key = 'user:<uid>'`,
 *   `active_slot = NULL`) atomically on conflict or sign-out, backed by [CartIsolationLockStore] so
 *   that even across prolonged Room `StorageError` or a crash between Firebase Auth `signOut()` and
 *   Room, logout still completes while cart access stays locked until isolation recovery succeeds.
 */
@Singleton
class UserSessionManager
internal constructor(
    private val authRepository: AuthRepository,
    private val userRepository: UserRepository,
    private val cartRepository: CartRepository,
    @param:ApplicationScope private val applicationScope: CoroutineScope,
    private val clockMillis: () -> Long,
    private val cartIsolationLockStore: CartIsolationLockStore = InMemoryCartIsolationLockStore(),
) : SessionStateProvider {

    @Inject
    constructor(
        authRepository: AuthRepository,
        userRepository: UserRepository,
        cartRepository: CartRepository,
        @ApplicationScope applicationScope: CoroutineScope,
        cartIsolationLockStore: CartIsolationLockStore,
    ) : this(
        authRepository = authRepository,
        userRepository = userRepository,
        cartRepository = cartRepository,
        applicationScope = applicationScope,
        clockMillis = System::currentTimeMillis,
        cartIsolationLockStore = cartIsolationLockStore,
    )

    constructor(
        authRepository: AuthRepository,
        userRepository: UserRepository,
        cartRepository: CartRepository,
        applicationScope: CoroutineScope,
    ) : this(
        authRepository = authRepository,
        userRepository = userRepository,
        cartRepository = cartRepository,
        applicationScope = applicationScope,
        clockMillis = System::currentTimeMillis,
        cartIsolationLockStore = InMemoryCartIsolationLockStore(),
    )

    private data class PendingRegistrationData(
        val generation: Long,
        val email: String,
        val fullName: String,
        val phone: String,
    )

    private data class ProfileSyncOutcome(
        val profile: UserProfile?,
        val isPending: Boolean,
        val error: AuthError? = null,
    )

    private sealed interface ActiveGuestLookup {
        data class Found(val guest: CartOwner.Guest?) : ActiveGuestLookup

        data class Failed(val cause: Throwable) : ActiveGuestLookup
    }

    private val _sessionState = MutableStateFlow<UserSessionState>(UserSessionState.Initializing)
    override val sessionState: StateFlow<UserSessionState> = _sessionState.asStateFlow()

    private val _cartIsolationState =
        MutableStateFlow(restorePersistedCartIsolationState(cartIsolationLockStore))
    override val cartIsolationState: StateFlow<CartIsolationState> =
        _cartIsolationState.asStateFlow()

    private val _sessionEvents = MutableSharedFlow<SessionEvent>(extraBufferCapacity = 8)
    val sessionEvents: SharedFlow<SessionEvent> = _sessionEvents.asSharedFlow()

    private val transitionMutex = Mutex()
    private val transitionGeneration = AtomicLong(0L)
    private val explicitAuthCallDepth = AtomicInteger(0)
    private val pendingRegistrationRef = AtomicReference<PendingRegistrationData?>(null)
    private val recentlyAuthenticatedUidRef = AtomicReference<String?>(null)
    @Volatile private var roleObserverJob: Job? = null
    @Volatile private var activeVerificationJob: Job? = null
    @Volatile private var postDemotionProfileSyncJob: Job? = null

    val currentSessionGeneration: Long
        get() = transitionGeneration.get()

    init {
        applicationScope.launch {
            authRepository.authState.collectLatest { authState ->
                handleAuthStateChanged(authState)
            }
        }
    }

    suspend fun signIn(email: String, password: String): AuthResult<UserRole> {
        val requestGen = transitionGeneration.incrementAndGet()
        activeVerificationJob?.cancel()
        explicitAuthCallDepth.incrementAndGet()
        val authResult =
            try {
                authRepository.signInWithEmail(email, password)
            } catch (e: CancellationException) {
                handleCancelledPreVerificationAuth(requestGen)
                throw e
            } finally {
                explicitAuthCallDepth.decrementAndGet()
            }

        return when (authResult) {
            is AuthResult.Error -> authResult
            is AuthResult.Success ->
                launchAndAwaitVerification(
                    user = authResult.data,
                    requestGen = requestGen,
                    skipReload = true,
                )
        }
    }

    suspend fun register(
        fullName: String,
        email: String,
        phone: String,
        password: String,
    ): AuthResult<UserRole> {
        val cleanName = fullName.trim()
        val cleanEmail = email.trim().lowercase()
        val cleanPhone = phone.trim()
        val requestGen = transitionGeneration.incrementAndGet()
        activeVerificationJob?.cancel()
        val pendingData =
            PendingRegistrationData(
                generation = requestGen,
                email = cleanEmail,
                fullName = cleanName,
                phone = cleanPhone,
            )
        pendingRegistrationRef.set(pendingData)
        explicitAuthCallDepth.incrementAndGet()
        val authRes =
            try {
                authRepository.registerWithEmail(cleanName, cleanEmail, password)
            } catch (e: CancellationException) {
                pendingRegistrationRef.compareAndSet(pendingData, null)
                handleCancelledPreVerificationAuth(requestGen)
                throw e
            } finally {
                explicitAuthCallDepth.decrementAndGet()
            }

        return when (authRes) {
            is AuthResult.Error -> {
                pendingRegistrationRef.compareAndSet(pendingData, null)
                authRes
            }
            is AuthResult.Success ->
                launchAndAwaitVerification(
                    user = authRes.data,
                    requestGen = requestGen,
                    skipReload = true,
                    pendingDataToClearOnStale = pendingData,
                )
        }
    }

    private suspend fun launchAndAwaitVerification(
        user: AuthUser,
        requestGen: Long,
        skipReload: Boolean,
        pendingDataToClearOnStale: PendingRegistrationData? = null,
    ): AuthResult<UserRole> {
        // Run verification in applicationScope so cancelling a UI/caller coroutine never orphans
        // sessionState in VerifyingRole, while still rethrowing CancellationException to the
        // caller.
        explicitAuthCallDepth.incrementAndGet()
        val deferred =
            applicationScope.async {
                try {
                    transitionMutex.withLock {
                        if (transitionGeneration.get() != requestGen) {
                            pendingDataToClearOnStale?.let {
                                pendingRegistrationRef.compareAndSet(it, null)
                            }
                            reconcileStaleAuthCompletionLocked(staleUser = user)
                            return@withLock AuthResult.Error(AuthError.SessionExpired)
                        }
                        recentlyAuthenticatedUidRef.set(user.uid)
                        verifyAndActivateUserLocked(
                            user = user,
                            generation = requestGen,
                            skipReload = skipReload,
                        )
                    }
                } finally {
                    explicitAuthCallDepth.decrementAndGet()
                }
            }
        activeVerificationJob = deferred
        return try {
            deferred.await()
        } catch (e: CancellationException) {
            // Rethrow immediately if the caller coroutine itself was cancelled; otherwise the
            // verification job was superseded by signOut() or a newer signIn()/register().
            currentCoroutineContext().ensureActive()
            AuthResult.Error(AuthError.SessionExpired)
        }
    }

    private suspend fun handleCancelledPreVerificationAuth(requestGen: Long) {
        withContext(NonCancellable) {
            transitionMutex.withLock {
                if (transitionGeneration.get() != requestGen) {
                    authRepository.currentUser()?.let { sdkUser ->
                        reconcileStaleAuthCompletionLocked(staleUser = sdkUser)
                    }
                } else {
                    val sdkUser = authRepository.currentUser()
                    if (
                        sdkUser != null &&
                            activeAuthenticatedUid(_sessionState.value) != sdkUser.uid
                    ) {
                        // Auth SDK completed right as caller cancelled -> finish verification on
                        // applicationScope so SDK and sessionState remain strictly consistent.
                        explicitAuthCallDepth.incrementAndGet()
                        activeVerificationJob =
                            applicationScope.launch {
                                try {
                                    transitionMutex.withLock {
                                        if (transitionGeneration.get() == requestGen) {
                                            verifyAndActivateUserLocked(
                                                user = sdkUser,
                                                generation = requestGen,
                                                skipReload = false,
                                            )
                                        } else {
                                            reconcileStaleAuthCompletionLocked(sdkUser)
                                        }
                                    }
                                } finally {
                                    explicitAuthCallDepth.decrementAndGet()
                                }
                            }
                    } else if (
                        sdkUser == null && _sessionState.value is UserSessionState.VerifyingRole
                    ) {
                        _sessionState.value = UserSessionState.Guest
                    }
                }
            }
        }
    }

    suspend fun retryRoleVerification(): AuthResult<UserRole> {
        val currentUser =
            authRepository.currentUser()
                ?: run {
                    val gen = transitionGeneration.incrementAndGet()
                    transitionMutex.withLock {
                        if (transitionGeneration.get() == gen) {
                            stopSessionAuxJobsLocked()
                            _sessionState.value = UserSessionState.Guest
                        }
                    }
                    return AuthResult.Error(AuthError.SessionExpired)
                }
        val gen = transitionGeneration.incrementAndGet()
        activeVerificationJob?.cancel()
        return launchAndAwaitVerification(user = currentUser, requestGen = gen, skipReload = false)
    }

    suspend fun retryProfileSync(): AuthResult<UserProfile> {
        return transitionMutex.withLock {
            val current =
                _sessionState.value as? UserSessionState.Customer
                    ?: return@withLock AuthResult.Error(AuthError.SessionExpired)
            val gen = transitionGeneration.get()
            val outcome = syncCustomerProfileLocked(current.user)
            val latest = _sessionState.value
            if (
                transitionGeneration.get() != gen ||
                    latest !is UserSessionState.Customer ||
                    latest.user.uid != current.user.uid
            ) {
                return@withLock AuthResult.Error(AuthError.SessionExpired)
            }
            if (!outcome.isPending && outcome.profile != null) {
                _sessionState.value =
                    latest.copy(profile = outcome.profile, isProfileSyncPending = false)
                AuthResult.Success(outcome.profile)
            } else {
                _sessionState.value =
                    latest.copy(
                        profile = outcome.profile ?: latest.profile,
                        isProfileSyncPending = true,
                    )
                AuthResult.Error(outcome.error ?: AuthError.ProfileSyncFailed(current.user.uid))
            }
        }
    }

    override suspend fun attemptCartIsolationRecovery(): Boolean {
        return transitionMutex.withLock { recoverCartIsolationLocked() }
    }

    suspend fun retryGuestCartMerge(acceptPriceChanges: Boolean = false): CartMergeResult? {
        return transitionMutex.withLock {
            val current = _sessionState.value as? UserSessionState.Customer ?: return@withLock null
            val gen = transitionGeneration.get()
            val currentConflictSessionId =
                (current.mergeStatus as? GuestCartMergeStatus.Conflict)?.guestSessionId?.takeIf {
                    it.isNotBlank()
                }
            val (result, newStatus) =
                mergeOwnedPendingAndActiveGuestCartsLocked(
                    targetAccount = current.cartOwner,
                    rejectOnPriceConflict = !acceptPriceChanges,
                    acceptPriceChangesOnlyForSessionId =
                        if (acceptPriceChanges) currentConflictSessionId else null,
                )
            val latest = _sessionState.value
            if (
                transitionGeneration.get() == gen &&
                    latest is UserSessionState.Customer &&
                    latest.user.uid == current.user.uid
            ) {
                _sessionState.value = latest.copy(mergeStatus = newStatus)
            }
            result
        }
    }

    suspend fun discardPendingGuestCart(
        guestSessionId: String? = null
    ): CartOperationResult<Unit>? {
        return transitionMutex.withLock {
            val current = _sessionState.value as? UserSessionState.Customer ?: return@withLock null
            val gen = transitionGeneration.get()
            // CRITICAL (P1-01 & P2-01): Discard ONLY the single targeted guest session persistently
            // bound to THIS exact UID in Room, then immediately continue processing any remaining
            // queued pending/active guest carts so discarding an old conflict never drops newer
            // carts or clears mergeStatus prematurely.
            val pendingRes = cartRepository.getPendingGuestOwnersForAccount(current.cartOwner)
            val ownedPending =
                when (pendingRes) {
                    is CartOperationResult.Success -> pendingRes.value
                    is CartOperationResult.StorageError -> return@withLock pendingRes
                    else -> return@withLock CartOperationResult.Success(Unit)
                }
            val targetSessionId =
                guestSessionId?.takeIf { it.isNotBlank() }
                    ?: (current.mergeStatus as? GuestCartMergeStatus.Conflict)
                        ?.guestSessionId
                        ?.takeIf { it.isNotBlank() }
                    ?: (current.mergeStatus as? GuestCartMergeStatus.Failed)
                        ?.guestSessionId
                        ?.takeIf { it.isNotBlank() }
                    ?: ownedPending.firstOrNull()?.sessionId

            var discardResult: CartOperationResult<Unit> = CartOperationResult.Success(Unit)
            if (targetSessionId != null && ownedPending.any { it.sessionId == targetSessionId }) {
                discardResult =
                    cartRepository.discardPendingGuestSessionForAccount(
                        guestSessionId = targetSessionId,
                        targetOwner = current.cartOwner,
                    )
                if (discardResult is CartOperationResult.StorageError) {
                    return@withLock discardResult
                }
            }

            // Continue processing remaining pending/active guest carts for this account.
            val (_, nextStatus) =
                mergeOwnedPendingAndActiveGuestCartsLocked(
                    targetAccount = current.cartOwner,
                    rejectOnPriceConflict = true,
                )
            val latest = _sessionState.value
            if (
                transitionGeneration.get() == gen &&
                    latest is UserSessionState.Customer &&
                    latest.user.uid == current.user.uid
            ) {
                _sessionState.value = latest.copy(mergeStatus = nextStatus)
            }
            discardResult
        }
    }

    fun dismissMergeNotice() {
        val current = _sessionState.value
        if (
            current is UserSessionState.Customer &&
                current.mergeStatus is GuestCartMergeStatus.Merged
        ) {
            _sessionState.value = current.copy(mergeStatus = GuestCartMergeStatus.None)
        }
    }

    fun updateCachedProfile(profile: UserProfile) {
        when (val current = _sessionState.value) {
            is UserSessionState.Customer -> {
                if (current.user.uid == profile.uid) {
                    _sessionState.value =
                        current.copy(profile = profile, isProfileSyncPending = false)
                }
            }
            is UserSessionState.Admin -> {
                if (current.user.uid == profile.uid) {
                    _sessionState.value = current.copy(profile = profile)
                }
            }
            else -> Unit
        }
    }

    suspend fun signOut(): AuthResult<Unit> {
        val gen = transitionGeneration.incrementAndGet()
        activeVerificationJob?.cancel()
        explicitAuthCallDepth.incrementAndGet()
        return try {
            transitionMutex.withLock {
                val previousState = _sessionState.value
                stopSessionAuxJobsLocked()
                pendingRegistrationRef.set(null)
                recentlyAuthenticatedUidRef.set(null)
                // Persist isolation intent BEFORE Auth sign-out so a hard crash between
                // authRepository.signOut() and Room parking still locks Guest cart on next start.
                // NEVER overwrite an existing RecoveryRequired owner (e.g. B signing out while A's
                // unisolated guest cart is still awaiting recovery).
                if (
                    previousState is UserSessionState.Customer &&
                        _cartIsolationState.value !is CartIsolationState.RecoveryRequired
                ) {
                    cartIsolationLockStore.setPendingOwnerKey(previousState.cartOwner.storageKey)
                }
                val signOutResult = authRepository.signOut()
                rotateGuestOnLeavingSessionLocked(previousState)
                if (transitionGeneration.get() == gen) {
                    _sessionState.value = UserSessionState.Guest
                    _sessionEvents.tryEmit(SessionEvent.SignedOut)
                }
                signOutResult
            }
        } finally {
            explicitAuthCallDepth.decrementAndGet()
        }
    }

    fun onAppForegrounded() {
        if (_cartIsolationState.value is CartIsolationState.RecoveryRequired) {
            applicationScope.launch { attemptCartIsolationRecovery() }
        }
        val snapshotState = _sessionState.value
        if (snapshotState is UserSessionState.VerifyingRole) {
            if (activeVerificationJob?.isActive != true) {
                applicationScope.launch { retryRoleVerification() }
            }
            return
        }
        val expectedUid =
            when (snapshotState) {
                is UserSessionState.Customer -> snapshotState.user.uid
                is UserSessionState.Admin -> snapshotState.user.uid
                is UserSessionState.RoleVerificationFailed -> snapshotState.user.uid
                else -> return
            }
        val expectedGen = transitionGeneration.get()
        applicationScope.launch {
            val reloadRes = authRepository.reloadCurrentUser()
            when (reloadRes) {
                is AuthResult.Error -> {
                    if (
                        reloadRes.error == AuthError.SessionExpired ||
                            authRepository.currentUser() == null
                    ) {
                        handleSessionExpiredInternal(expectedUid, expectedGen)
                        return@launch
                    }
                    // Fail-closed for ADMIN: never retain admin privileges if reload/verification
                    // fails while returning to foreground.
                    if (snapshotState is UserSessionState.Admin) {
                        transitionMutex.withLock {
                            val current = _sessionState.value
                            if (
                                transitionGeneration.get() == expectedGen &&
                                    current is UserSessionState.Admin &&
                                    current.user.uid == expectedUid
                            ) {
                                stopSessionAuxJobsLocked()
                                _sessionState.value =
                                    UserSessionState.RoleVerificationFailed(
                                        current.user,
                                        reloadRes.error,
                                    )
                            }
                        }
                    }
                    return@launch
                }
                is AuthResult.Success -> {
                    if (reloadRes.data == null) {
                        handleSessionExpiredInternal(expectedUid, expectedGen)
                        return@launch
                    }
                    if (snapshotState is UserSessionState.RoleVerificationFailed) {
                        retryRoleVerification()
                        return@launch
                    }
                    val roleRes = userRepository.getUserRole(expectedUid)
                    transitionMutex.withLock {
                        if (transitionGeneration.get() != expectedGen) return@withLock
                        applyLiveRoleUpdateLocked(
                            expectedUid = expectedUid,
                            generation = expectedGen,
                            roleRes = roleRes,
                        )
                    }
                }
            }
        }
    }

    private suspend fun handleAuthStateChanged(authState: AuthState) {
        when (authState) {
            is AuthState.Loading -> {
                if (_sessionState.value !is UserSessionState.Initializing) {
                    _sessionState.value = UserSessionState.Initializing
                }
            }
            is AuthState.Unauthenticated -> {
                if (explicitAuthCallDepth.get() > 0) return
                val current = _sessionState.value
                if (current == UserSessionState.Guest) return
                val gen = transitionGeneration.incrementAndGet()
                transitionMutex.withLock {
                    if (
                        explicitAuthCallDepth.get() > 0 ||
                            transitionGeneration.get() != gen ||
                            _sessionState.value == UserSessionState.Guest
                    ) {
                        return@withLock
                    }
                    val previousState = _sessionState.value
                    stopSessionAuxJobsLocked()
                    pendingRegistrationRef.set(null)
                    recentlyAuthenticatedUidRef.set(null)
                    rotateGuestOnLeavingSessionLocked(previousState)
                    recoverCartIsolationLocked()
                    _sessionState.value = UserSessionState.Guest
                }
            }
            is AuthState.Authenticated -> {
                if (explicitAuthCallDepth.get() > 0) return
                val user = authState.user
                val alreadyActive =
                    when (val current = _sessionState.value) {
                        is UserSessionState.Customer -> current.user.uid == user.uid
                        is UserSessionState.Admin -> current.user.uid == user.uid
                        else -> false
                    }
                if (alreadyActive) return
                val skipReload = recentlyAuthenticatedUidRef.getAndSet(null) == user.uid
                val gen = transitionGeneration.incrementAndGet()
                transitionMutex.withLock {
                    val lockedState = _sessionState.value
                    val lockedActive =
                        (lockedState is UserSessionState.Customer &&
                            lockedState.user.uid == user.uid) ||
                            (lockedState is UserSessionState.Admin &&
                                lockedState.user.uid == user.uid)
                    if (lockedActive || transitionGeneration.get() != gen) {
                        return@withLock
                    }
                    verifyAndActivateUserLocked(
                        user = user,
                        generation = gen,
                        skipReload = skipReload,
                    )
                }
            }
        }
    }

    private suspend fun handleSessionExpiredInternal(expectedUid: String, expectedGen: Long) {
        val gen = transitionGeneration.incrementAndGet()
        activeVerificationJob?.cancel()
        explicitAuthCallDepth.incrementAndGet()
        try {
            transitionMutex.withLock {
                if (transitionGeneration.get() != gen) return@withLock
                val current = _sessionState.value
                val currentUid = activeAuthenticatedOrFailedUid(current)
                if (currentUid != expectedUid) return@withLock
                stopSessionAuxJobsLocked()
                pendingRegistrationRef.set(null)
                recentlyAuthenticatedUidRef.set(null)
                if (
                    current is UserSessionState.Customer &&
                        _cartIsolationState.value !is CartIsolationState.RecoveryRequired
                ) {
                    cartIsolationLockStore.setPendingOwnerKey(current.cartOwner.storageKey)
                }
                authRepository.signOut()
                rotateGuestOnLeavingSessionLocked(current)
                _sessionState.value = UserSessionState.Guest
                _sessionEvents.tryEmit(SessionEvent.SessionExpired)
            }
        } finally {
            explicitAuthCallDepth.decrementAndGet()
        }
    }

    private suspend fun reconcileStaleAuthCompletionLocked(staleUser: AuthUser) {
        val sdkUid = authRepository.currentUser()?.uid
        val activeUid = activeAuthenticatedOrFailedUid(_sessionState.value)
        if (sdkUid == null || sdkUid == activeUid) return

        if (_sessionState.value == UserSessionState.Guest) {
            authRepository.signOut()
            return
        }
        if (sdkUid == staleUser.uid) {
            val previousState = _sessionState.value
            transitionGeneration.incrementAndGet()
            stopSessionAuxJobsLocked()
            pendingRegistrationRef.set(null)
            recentlyAuthenticatedUidRef.set(null)
            authRepository.signOut()
            rotateGuestOnLeavingSessionLocked(previousState)
            _sessionState.value = UserSessionState.Guest
            _sessionEvents.tryEmit(SessionEvent.SessionExpired)
        }
    }

    private suspend fun verifyAndActivateUserLocked(
        user: AuthUser,
        generation: Long,
        skipReload: Boolean,
    ): AuthResult<UserRole> {
        if (transitionGeneration.get() != generation) {
            reconcileStaleAuthCompletionLocked(user)
            return AuthResult.Error(AuthError.SessionExpired)
        }
        stopSessionAuxJobsLocked()
        _sessionState.value = UserSessionState.VerifyingRole(user)

        var effectiveUser = user
        if (!skipReload) {
            when (val reloadRes = authRepository.reloadCurrentUser()) {
                is AuthResult.Success -> {
                    val reloaded = reloadRes.data
                    if (reloaded == null) {
                        rotateGuestOnLeavingSessionLocked(_sessionState.value)
                        _sessionState.value = UserSessionState.Guest
                        _sessionEvents.tryEmit(SessionEvent.SessionExpired)
                        return AuthResult.Error(AuthError.SessionExpired)
                    }
                    effectiveUser = reloaded
                }
                is AuthResult.Error -> {
                    if (reloadRes.error == AuthError.SessionExpired) {
                        authRepository.signOut()
                        rotateGuestOnLeavingSessionLocked(_sessionState.value)
                        _sessionState.value = UserSessionState.Guest
                        _sessionEvents.tryEmit(SessionEvent.SessionExpired)
                        return reloadRes
                    }
                    if (transitionGeneration.get() == generation) {
                        _sessionState.value =
                            UserSessionState.RoleVerificationFailed(effectiveUser, reloadRes.error)
                    }
                    return reloadRes
                }
            }
        }

        if (
            transitionGeneration.get() != generation ||
                authRepository.currentUser()?.uid != effectiveUser.uid
        ) {
            reconcileStaleAuthCompletionLocked(effectiveUser)
            return AuthResult.Error(AuthError.SessionExpired)
        }

        val role =
            when (val roleRes = userRepository.getUserRole(effectiveUser.uid)) {
                is AuthResult.Success -> roleRes.data
                is AuthResult.Error -> {
                    if (transitionGeneration.get() == generation) {
                        _sessionState.value =
                            UserSessionState.RoleVerificationFailed(effectiveUser, roleRes.error)
                    }
                    return roleRes
                }
            }

        if (
            transitionGeneration.get() != generation ||
                authRepository.currentUser()?.uid != effectiveUser.uid
        ) {
            reconcileStaleAuthCompletionLocked(effectiveUser)
            return AuthResult.Error(AuthError.SessionExpired)
        }

        if (role == UserRole.ADMIN) {
            // CRITICAL: NEVER merge or park guest cart into ADMIN!
            pendingRegistrationRef.set(null)
            val adminProfile =
                (userRepository.getUserProfile(effectiveUser.uid) as? AuthResult.Success)?.data
            if (
                transitionGeneration.get() != generation ||
                    authRepository.currentUser()?.uid != effectiveUser.uid
            ) {
                reconcileStaleAuthCompletionLocked(effectiveUser)
                return AuthResult.Error(AuthError.SessionExpired)
            }
            _sessionState.value = UserSessionState.Admin(effectiveUser, adminProfile)
            startRoleObserverLocked(effectiveUser, generation)
            return AuthResult.Success(UserRole.ADMIN)
        }

        // CUSTOMER path: ensure profile consistency & perform atomic one-time guest cart merge.
        val profileOutcome = syncCustomerProfileLocked(effectiveUser)

        if (
            transitionGeneration.get() != generation ||
                authRepository.currentUser()?.uid != effectiveUser.uid
        ) {
            reconcileStaleAuthCompletionLocked(effectiveUser)
            return AuthResult.Error(AuthError.SessionExpired)
        }

        val targetAccount = CartOwner.Account(effectiveUser.uid)
        _sessionState.value =
            UserSessionState.Customer(
                user = effectiveUser,
                profile = profileOutcome.profile,
                isProfileSyncPending = profileOutcome.isPending,
                mergeStatus = GuestCartMergeStatus.Merging,
            )

        val (_, mergeStatus) =
            mergeOwnedPendingAndActiveGuestCartsLocked(
                targetAccount = targetAccount,
                rejectOnPriceConflict = true,
            )

        if (
            transitionGeneration.get() != generation ||
                authRepository.currentUser()?.uid != effectiveUser.uid
        ) {
            reconcileStaleAuthCompletionLocked(effectiveUser)
            return AuthResult.Error(AuthError.SessionExpired)
        }

        _sessionState.value =
            UserSessionState.Customer(
                user = effectiveUser,
                profile = profileOutcome.profile,
                isProfileSyncPending = profileOutcome.isPending,
                mergeStatus = mergeStatus,
            )
        startRoleObserverLocked(effectiveUser, generation)
        return AuthResult.Success(UserRole.CUSTOMER)
    }

    private suspend fun mergeOwnedPendingAndActiveGuestCartsLocked(
        targetAccount: CartOwner.Account,
        rejectOnPriceConflict: Boolean,
        acceptPriceChangesOnlyForSessionId: String? = null,
    ): Pair<CartMergeResult?, GuestCartMergeStatus> {
        // CRITICAL (P1-01): If an earlier Room StorageError or crash left another account's cart
        // unisolated, recover it durably into Room BEFORE inspecting or merging any active guest
        // cart. Never allow another account to claim or view an unisolated guest cart.
        val currentLock = _cartIsolationState.value
        if (currentLock is CartIsolationState.RecoveryRequired) {
            val recovered = recoverCartIsolationLocked()
            if (!recovered) {
                return if (currentLock.ownerToIsolate == targetAccount) {
                    CartMergeResult.StorageError(
                        currentLock.cause ?: IllegalStateException("Cart isolation recovery failed")
                    ) to GuestCartMergeStatus.Failed(guestSessionId = "")
                } else {
                    null to GuestCartMergeStatus.None
                }
            }
        }

        val pendingRes = cartRepository.getPendingGuestOwnersForAccount(targetAccount)
        val pendingForAccount =
            when (pendingRes) {
                is CartOperationResult.Success -> pendingRes.value
                is CartOperationResult.StorageError -> {
                    return CartMergeResult.StorageError(pendingRes.cause) to
                        GuestCartMergeStatus.Failed(guestSessionId = "")
                }
                else -> emptyList()
            }

        val activeLookup = lookupActiveGuestOwnerSafely()
        if (activeLookup is ActiveGuestLookup.Failed) {
            // Park any active guest cart durably in Room under targetAccount (without calling the
            // failing lookup path). If parking ALSO fails, engage durable isolation lock so neither
            // Guest nor another account can access it after logout/restart.
            cartIsolationLockStore.setPendingOwnerKey(targetAccount.storageKey)
            val parkRes =
                cartRepository.parkActiveGuestSessionForAccount(
                    targetOwner = targetAccount,
                    startFreshGuest = false,
                )
            return when (parkRes) {
                is CartOperationResult.Success -> {
                    cartIsolationLockStore.clearPendingOwnerKey()
                    _cartIsolationState.value = CartIsolationState.Clear
                    CartMergeResult.StorageError(activeLookup.cause) to
                        GuestCartMergeStatus.Failed(
                            guestSessionId = parkRes.value?.sessionId.orEmpty()
                        )
                }
                is CartOperationResult.StorageError -> {
                    _cartIsolationState.value =
                        CartIsolationState.RecoveryRequired(
                            ownerToIsolate = targetAccount,
                            cause = parkRes.cause,
                        )
                    CartMergeResult.StorageError(activeLookup.cause) to
                        GuestCartMergeStatus.Failed(guestSessionId = "")
                }
                else -> {
                    cartIsolationLockStore.clearPendingOwnerKey()
                    _cartIsolationState.value = CartIsolationState.Clear
                    CartMergeResult.StorageError(activeLookup.cause) to
                        GuestCartMergeStatus.Failed(guestSessionId = "")
                }
            }
        }

        var activeGuest = (activeLookup as ActiveGuestLookup.Found).guest
        val candidates = mutableListOf<CartOwner.Guest>()
        candidates.addAll(pendingForAccount)

        if (activeGuest != null) {
            if (pendingForAccount.isNotEmpty()) {
                // CRITICAL (P2-01): When older PENDING_MERGE carts exist AND a newer ACTIVE guest
                // cart also exists, durably bind the newer ACTIVE guest cart to targetAccount
                // BEFORE processing older conflicts so G2 is never left unparked or lost on
                // discard/logout.
                val parkNewRes =
                    cartRepository.parkActiveGuestSessionForAccount(
                        targetOwner = targetAccount,
                        startFreshGuest = false,
                    )
                when (parkNewRes) {
                    is CartOperationResult.Success -> {
                        parkNewRes.value?.let { parkedNew ->
                            if (candidates.none { it.sessionId == parkedNew.sessionId }) {
                                candidates.add(parkedNew)
                            }
                        }
                        activeGuest = null
                    }
                    is CartOperationResult.StorageError -> {
                        // Keep durable lock so the unparked active guest can never leak to Guest/B.
                        cartIsolationLockStore.setPendingOwnerKey(targetAccount.storageKey)
                        _cartIsolationState.value =
                            CartIsolationState.RecoveryRequired(
                                ownerToIsolate = targetAccount,
                                cause = parkNewRes.cause,
                            )
                        if (candidates.none { it.sessionId == activeGuest!!.sessionId }) {
                            candidates.add(activeGuest!!)
                        }
                    }
                    else -> {
                        if (candidates.none { it.sessionId == activeGuest!!.sessionId }) {
                            candidates.add(activeGuest!!)
                        }
                    }
                }
            } else {
                candidates.add(activeGuest)
            }
        }

        if (candidates.isEmpty()) {
            return null to GuestCartMergeStatus.None
        }

        var mergedLines = 0
        var mergedQty = 0
        var lastResult: CartMergeResult? = null

        for (candidate in candidates) {
            val effectiveRejectPrice =
                if (acceptPriceChangesOnlyForSessionId != null) {
                    candidate.sessionId != acceptPriceChangesOnlyForSessionId
                } else {
                    rejectOnPriceConflict
                }
            val (result, status) =
                performGuestCartMergeLocked(
                    activeGuest = candidate,
                    targetAccount = targetAccount,
                    rejectOnPriceConflict = effectiveRejectPrice,
                )
            lastResult = result
            when (status) {
                is GuestCartMergeStatus.Merged -> {
                    mergedLines += status.mergedLineCount
                    mergedQty += status.mergedTotalQuantity
                }
                GuestCartMergeStatus.None -> Unit
                is GuestCartMergeStatus.Conflict,
                is GuestCartMergeStatus.Failed -> {
                    // For CartRepositoryImpl, claimAndMergeGuestCartToAccount already atomically
                    // committed PENDING_MERGE on conflict. If candidate is still ACTIVE (e.g.
                    // StorageError during claim/merge or custom fake repo), park explicitly and
                    // engage durable isolation lock if parking fails!
                    if (candidate == activeGuest) {
                        val stillActive =
                            when (val check = lookupActiveGuestOwnerSafely()) {
                                is ActiveGuestLookup.Found -> check.guest == candidate
                                is ActiveGuestLookup.Failed -> true
                            }
                        if (stillActive) {
                            cartIsolationLockStore.setPendingOwnerKey(targetAccount.storageKey)
                            val parkRes =
                                cartRepository.parkActiveGuestSessionForAccount(
                                    targetOwner = targetAccount,
                                    startFreshGuest = false,
                                )
                            when (parkRes) {
                                is CartOperationResult.Success -> {
                                    cartIsolationLockStore.clearPendingOwnerKey()
                                    _cartIsolationState.value = CartIsolationState.Clear
                                }
                                is CartOperationResult.StorageError -> {
                                    _cartIsolationState.value =
                                        CartIsolationState.RecoveryRequired(
                                            ownerToIsolate = targetAccount,
                                            cause = parkRes.cause,
                                        )
                                }
                                else -> {
                                    cartIsolationLockStore.clearPendingOwnerKey()
                                    _cartIsolationState.value = CartIsolationState.Clear
                                }
                            }
                        }
                    }
                    if (mergedLines > 0) {
                        _sessionEvents.tryEmit(
                            SessionEvent.GuestCartMerged(
                                mergedLineCount = mergedLines,
                                mergedTotalQuantity = mergedQty,
                            )
                        )
                    }
                    return result to status
                }
                GuestCartMergeStatus.Merging -> Unit
            }
        }

        return if (mergedLines > 0) {
            _sessionEvents.tryEmit(
                SessionEvent.GuestCartMerged(
                    mergedLineCount = mergedLines,
                    mergedTotalQuantity = mergedQty,
                )
            )
            lastResult to
                GuestCartMergeStatus.Merged(
                    mergedLineCount = mergedLines,
                    mergedTotalQuantity = mergedQty,
                )
        } else {
            lastResult to GuestCartMergeStatus.None
        }
    }

    private fun startRoleObserverLocked(user: AuthUser, generation: Long) {
        roleObserverJob?.cancel()
        roleObserverJob =
            applicationScope.launch {
                userRepository.observeUserRole(user.uid).collect { roleRes ->
                    transitionMutex.withLock {
                        if (transitionGeneration.get() != generation) return@withLock
                        applyLiveRoleUpdateLocked(
                            expectedUid = user.uid,
                            generation = generation,
                            roleRes = roleRes,
                        )
                    }
                }
            }
    }

    private fun stopSessionAuxJobsLocked() {
        roleObserverJob?.cancel()
        roleObserverJob = null
        postDemotionProfileSyncJob?.cancel()
        postDemotionProfileSyncJob = null
    }

    private suspend fun applyLiveRoleUpdateLocked(
        expectedUid: String,
        generation: Long,
        roleRes: AuthResult<UserRole>,
    ) {
        if (transitionGeneration.get() != generation) return
        when (val current = _sessionState.value) {
            is UserSessionState.Admin -> {
                if (current.user.uid != expectedUid) return
                when (roleRes) {
                    is AuthResult.Success -> {
                        if (roleRes.data == UserRole.CUSTOMER) {
                            // CRITICAL (P2-02): Revoke ADMIN immediately BEFORE any network
                            // profile sync so admin UI & back stack are cleared without delay.
                            _sessionState.value =
                                UserSessionState.Customer(
                                    user = current.user,
                                    profile = current.profile,
                                    isProfileSyncPending = current.profile == null,
                                    mergeStatus = GuestCartMergeStatus.None,
                                )
                            _sessionEvents.tryEmit(SessionEvent.AdminRoleRevoked)
                            schedulePostDemotionProfileSyncLocked(current.user, generation)
                        }
                    }
                    is AuthResult.Error -> {
                        // Fail-closed: never retain ADMIN access when role verification fails.
                        stopSessionAuxJobsLocked()
                        _sessionState.value =
                            UserSessionState.RoleVerificationFailed(current.user, roleRes.error)
                    }
                }
            }
            is UserSessionState.Customer -> {
                if (current.user.uid != expectedUid) return
                when (roleRes) {
                    is AuthResult.Success -> {
                        if (roleRes.data == UserRole.ADMIN) {
                            postDemotionProfileSyncJob?.cancel()
                            postDemotionProfileSyncJob = null
                            _sessionState.value =
                                UserSessionState.Admin(current.user, current.profile)
                        }
                    }
                    is AuthResult.Error -> {
                        if (roleRes.error != AuthError.NetworkError) {
                            stopSessionAuxJobsLocked()
                            _sessionState.value =
                                UserSessionState.RoleVerificationFailed(current.user, roleRes.error)
                        }
                    }
                }
            }
            else -> Unit
        }
    }

    private fun schedulePostDemotionProfileSyncLocked(user: AuthUser, generation: Long) {
        postDemotionProfileSyncJob?.cancel()
        postDemotionProfileSyncJob =
            applicationScope.launch {
                val outcome = syncCustomerProfileLocked(user)
                transitionMutex.withLock {
                    if (transitionGeneration.get() != generation) return@withLock
                    val latest = _sessionState.value
                    if (latest is UserSessionState.Customer && latest.user.uid == user.uid) {
                        _sessionState.value =
                            latest.copy(
                                profile = outcome.profile ?: latest.profile,
                                isProfileSyncPending = outcome.isPending,
                            )
                    }
                }
            }
    }

    private suspend fun syncCustomerProfileLocked(user: AuthUser): ProfileSyncOutcome {
        val pendingReg = pendingRegistrationRef.get()?.takeIf { it.email == user.email.lowercase() }
        return when (val existingRes = userRepository.getUserProfile(user.uid)) {
            is AuthResult.Error -> {
                val preview =
                    if (pendingReg != null) buildFallbackProfile(user, existing = null) else null
                ProfileSyncOutcome(profile = preview, isPending = true, error = existingRes.error)
            }
            is AuthResult.Success -> {
                val existing = existingRes.data
                if (existing != null) {
                    if (pendingReg != null) {
                        pendingRegistrationRef.compareAndSet(pendingReg, null)
                    }
                    ProfileSyncOutcome(profile = existing, isPending = false)
                } else {
                    val candidate = buildFallbackProfile(user, existing = null)
                    when (val createRes = userRepository.createUserProfileIfAbsent(candidate)) {
                        is AuthResult.Success -> {
                            if (pendingReg != null) {
                                pendingRegistrationRef.compareAndSet(pendingReg, null)
                            }
                            ProfileSyncOutcome(profile = createRes.data, isPending = false)
                        }
                        is AuthResult.Error -> {
                            ProfileSyncOutcome(
                                profile = candidate,
                                isPending = true,
                                error = createRes.error,
                            )
                        }
                    }
                }
            }
        }
    }

    private fun buildFallbackProfile(user: AuthUser, existing: UserProfile?): UserProfile {
        val pendingReg = pendingRegistrationRef.get()?.takeIf { it.email == user.email.lowercase() }
        val now = clockMillis()
        val emailFallbackName =
            user.email.substringBefore('@').takeIf { it.length >= 2 } ?: DEFAULT_CUSTOMER_NAME
        val resolvedName =
            pendingReg?.fullName?.takeIf { it.length >= 2 }
                ?: existing?.fullName?.takeIf { it.length >= 2 }
                ?: user.displayName?.trim()?.takeIf { it.length >= 2 }
                ?: emailFallbackName
        val resolvedPhone =
            pendingReg?.phone?.takeIf { it.isNotBlank() } ?: existing?.phone.orEmpty()
        val createdAt = existing?.createdAt?.takeIf { it > 0L } ?: now
        return UserProfile(
            uid = user.uid,
            fullName = resolvedName,
            email = user.email.lowercase(),
            phone = resolvedPhone,
            createdAt = createdAt,
            updatedAt = now,
        )
    }

    private suspend fun lookupActiveGuestOwnerSafely(): ActiveGuestLookup =
        try {
            ActiveGuestLookup.Found(cartRepository.getActiveGuestOwner())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LOGGER.log(Level.WARNING, "Failed to inspect active guest session", e)
            ActiveGuestLookup.Failed(e)
        }

    private suspend fun recoverCartIsolationLocked(): Boolean {
        val lock =
            (_cartIsolationState.value as? CartIsolationState.RecoveryRequired)
                ?: (restorePersistedCartIsolationState(cartIsolationLockStore)
                    as? CartIsolationState.RecoveryRequired)
                ?: return true
        val owner = lock.ownerToIsolate
        val parkRes =
            cartRepository.parkActiveGuestSessionForAccount(
                targetOwner = owner,
                startFreshGuest = true,
            )
        return when (parkRes) {
            is CartOperationResult.Success -> {
                cartIsolationLockStore.clearPendingOwnerKey()
                _cartIsolationState.value = CartIsolationState.Clear
                true
            }
            is CartOperationResult.StorageError -> {
                // If no ACTIVE guest session exists in SQLite (e.g., already atomically parked as
                // PENDING_MERGE), rotation only needs a fresh empty guest (or null).
                val activeCheck = lookupActiveGuestOwnerSafely()
                if (activeCheck is ActiveGuestLookup.Found && activeCheck.guest == null) {
                    cartRepository.startNewGuestSession(clearPreviousItems = false)
                    cartIsolationLockStore.clearPendingOwnerKey()
                    _cartIsolationState.value = CartIsolationState.Clear
                    true
                } else {
                    LOGGER.log(
                        Level.WARNING,
                        "Cart isolation recovery still failing for owner=${owner.uid}",
                        parkRes.cause,
                    )
                    cartIsolationLockStore.setPendingOwnerKey(owner.storageKey)
                    _cartIsolationState.value =
                        CartIsolationState.RecoveryRequired(
                            ownerToIsolate = owner,
                            cause = parkRes.cause,
                        )
                    false
                }
            }
            else -> {
                cartIsolationLockStore.clearPendingOwnerKey()
                _cartIsolationState.value = CartIsolationState.Clear
                true
            }
        }
    }

    private suspend fun rotateGuestOnLeavingSessionLocked(previousState: UserSessionState) {
        val wasAuthenticated =
            previousState is UserSessionState.Customer ||
                previousState is UserSessionState.Admin ||
                previousState is UserSessionState.VerifyingRole ||
                previousState is UserSessionState.RoleVerificationFailed
        if (!wasAuthenticated) return

        // CRITICAL (P1-01): If an earlier account's unisolated guest cart is still awaiting
        // recovery, NEVER re-bind it to the leaving user; recover it exclusively under its
        // original locked owner instead.
        if (_cartIsolationState.value is CartIsolationState.RecoveryRequired) {
            recoverCartIsolationLocked()
            return
        }

        if (previousState is UserSessionState.Customer) {
            // CRITICAL (P1-01 & P2-01): Always park any non-empty active guest session under
            // previousState.cartOwner (NEVER blindly mark ENDED via startNewGuestSession) and start
            // a clean empty guest session atomically. If Room fails and an active guest still
            // exists (or cannot be verified), keep durable CartIsolationState.RecoveryRequired so
            // Guest/other accounts are locked out until Room recovers.
            cartIsolationLockStore.setPendingOwnerKey(previousState.cartOwner.storageKey)
            val parkRes =
                cartRepository.parkActiveGuestSessionForAccount(
                    targetOwner = previousState.cartOwner,
                    startFreshGuest = true,
                )
            when (parkRes) {
                is CartOperationResult.Success -> {
                    cartIsolationLockStore.clearPendingOwnerKey()
                    _cartIsolationState.value = CartIsolationState.Clear
                }
                is CartOperationResult.StorageError -> {
                    val activeCheck = lookupActiveGuestOwnerSafely()
                    if (activeCheck is ActiveGuestLookup.Found && activeCheck.guest == null) {
                        // Already parked (active_slot = NULL); safe to create fresh empty guest.
                        cartRepository.startNewGuestSession(clearPreviousItems = false)
                        cartIsolationLockStore.clearPendingOwnerKey()
                        _cartIsolationState.value = CartIsolationState.Clear
                    } else {
                        LOGGER.log(
                            Level.WARNING,
                            "Failed to park pending guest session on sign-out; locking cart access",
                            parkRes.cause,
                        )
                        _cartIsolationState.value =
                            CartIsolationState.RecoveryRequired(
                                ownerToIsolate = previousState.cartOwner,
                                cause = parkRes.cause,
                            )
                    }
                }
                else -> {
                    cartIsolationLockStore.clearPendingOwnerKey()
                    _cartIsolationState.value = CartIsolationState.Clear
                }
            }
            return
        }

        // Always create a clean empty Guest session on sign-out without deleting any parked
        // PENDING_MERGE guest sessions belonging to any account.
        val rotateRes = cartRepository.startNewGuestSession(clearPreviousItems = false)
        if (rotateRes is CartOperationResult.StorageError) {
            LOGGER.log(
                Level.WARNING,
                "Failed to start new guest session on sign-out",
                rotateRes.cause,
            )
        }
    }

    private fun activeAuthenticatedUid(state: UserSessionState): String? =
        when (state) {
            is UserSessionState.Customer -> state.user.uid
            is UserSessionState.Admin -> state.user.uid
            else -> null
        }

    private fun activeAuthenticatedOrFailedUid(state: UserSessionState): String? =
        when (state) {
            is UserSessionState.Customer -> state.user.uid
            is UserSessionState.Admin -> state.user.uid
            is UserSessionState.VerifyingRole -> state.user.uid
            is UserSessionState.RoleVerificationFailed -> state.user.uid
            else -> null
        }

    private suspend fun performGuestCartMergeLocked(
        activeGuest: CartOwner.Guest,
        targetAccount: CartOwner.Account,
        rejectOnPriceConflict: Boolean,
    ): Pair<CartMergeResult, GuestCartMergeStatus> {
        val result =
            cartRepository.claimAndMergeGuestCartToAccount(
                guestSessionId = activeGuest.sessionId,
                targetOwner = targetAccount,
                rejectOnPriceConflict = rejectOnPriceConflict,
            )
        val status =
            when (result) {
                is CartMergeResult.Merged -> {
                    if (result.mergedLineCount > 0) {
                        GuestCartMergeStatus.Merged(
                            mergedLineCount = result.mergedLineCount,
                            mergedTotalQuantity = result.mergedTotalQuantity,
                        )
                    } else {
                        GuestCartMergeStatus.None
                    }
                }
                is CartMergeResult.AlreadyMerged -> GuestCartMergeStatus.None
                is CartMergeResult.SessionInactive -> GuestCartMergeStatus.None
                is CartMergeResult.PriceChangedConflict ->
                    GuestCartMergeStatus.Conflict(
                        reason = CartMergeConflictReason.PRICE_CONFLICT,
                        guestSessionId = activeGuest.sessionId,
                        foodId = result.foodId,
                        storedPriceVnd = result.existingAccountUnitPriceVnd,
                        guestPriceVnd = result.guestUnitPriceVnd,
                    )
                is CartMergeResult.QuantityLimitExceeded ->
                    GuestCartMergeStatus.Conflict(
                        reason = CartMergeConflictReason.QUANTITY_LIMIT_EXCEEDED,
                        guestSessionId = activeGuest.sessionId,
                        foodId = result.foodId,
                        existingQuantity = result.existingAccountQuantity,
                        guestQuantity = result.guestQuantity,
                    )
                is CartMergeResult.SessionConflict ->
                    GuestCartMergeStatus.Conflict(
                        reason = CartMergeConflictReason.SESSION_CONFLICT,
                        guestSessionId = activeGuest.sessionId,
                    )
                is CartMergeResult.InvalidInput ->
                    GuestCartMergeStatus.Conflict(
                        reason = CartMergeConflictReason.INVALID_DATA,
                        guestSessionId = activeGuest.sessionId,
                    )
                is CartMergeResult.StorageError ->
                    GuestCartMergeStatus.Failed(guestSessionId = activeGuest.sessionId)
            }
        return result to status
    }

    private companion object {
        private const val DEFAULT_CUSTOMER_NAME = "Khách hàng"
        private val LOGGER = Logger.getLogger(UserSessionManager::class.java.simpleName)

        private fun restorePersistedCartIsolationState(
            lockStore: CartIsolationLockStore
        ): CartIsolationState {
            val persistedKey = lockStore.getPendingOwnerKey() ?: return CartIsolationState.Clear
            val parsedAccount =
                runCatching { CartOwner.fromStorageKey(persistedKey) as? CartOwner.Account }
                    .getOrNull()
            return if (parsedAccount != null) {
                CartIsolationState.RecoveryRequired(ownerToIsolate = parsedAccount)
            } else {
                lockStore.clearPendingOwnerKey()
                CartIsolationState.Clear
            }
        }
    }
}
