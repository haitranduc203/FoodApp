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
import com.example.foodapp.domain.model.GuestSessionInactiveReason
import com.example.foodapp.domain.model.SessionEvent
import com.example.foodapp.domain.model.UserProfile
import com.example.foodapp.domain.model.UserRole
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.repository.AuthRepository
import com.example.foodapp.domain.repository.CartRepository
import com.example.foodapp.domain.repository.UserRepository
import java.util.concurrent.ConcurrentHashMap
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
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private val DEFAULT_SESSION_GENERATION_FLOW: StateFlow<Long> = MutableStateFlow(0L)

interface SessionStateProvider {
    val sessionState: StateFlow<UserSessionState>

    val sessionGenerationFlow: StateFlow<Long>
        get() = DEFAULT_SESSION_GENERATION_FLOW

    val cartIsolationState: StateFlow<CartIsolationState>
        get() = MutableStateFlow(CartIsolationState.Clear)

    suspend fun attemptCartIsolationRecovery(): Boolean = true

    /**
     * Explicit user-confirmed recovery path when the persisted cart-isolation journal is
     * permanently unreadable/corrupted alongside an unverified ACTIVE guest cart. Quarantines the
     * unverified active guest session into a fresh empty guest cart without touching any account or
     * `PENDING_MERGE` carts, then clears the corrupted journal key.
     */
    suspend fun resetUnreadableCartIsolationLock(): Boolean = true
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
    sessionRevocationStore: SessionRevocationStore =
        authRepository.defaultSessionRevocationStore() ?: InMemorySessionRevocationStore(),
) : SessionStateProvider {

    @Inject
    constructor(
        authRepository: AuthRepository,
        userRepository: UserRepository,
        cartRepository: CartRepository,
        @ApplicationScope applicationScope: CoroutineScope,
        cartIsolationLockStore: CartIsolationLockStore,
        sessionRevocationStore: SessionRevocationStore,
    ) : this(
        authRepository = authRepository,
        userRepository = userRepository,
        cartRepository = cartRepository,
        applicationScope = applicationScope,
        clockMillis = System::currentTimeMillis,
        cartIsolationLockStore = cartIsolationLockStore,
        sessionRevocationStore = sessionRevocationStore,
    )

    constructor(
        authRepository: AuthRepository,
        userRepository: UserRepository,
        cartRepository: CartRepository,
        applicationScope: CoroutineScope,
        cartIsolationLockStore: CartIsolationLockStore,
    ) : this(
        authRepository = authRepository,
        userRepository = userRepository,
        cartRepository = cartRepository,
        applicationScope = applicationScope,
        clockMillis = System::currentTimeMillis,
        cartIsolationLockStore = cartIsolationLockStore,
        sessionRevocationStore =
            authRepository.defaultSessionRevocationStore() ?: InMemorySessionRevocationStore(),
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
        sessionRevocationStore =
            authRepository.defaultSessionRevocationStore() ?: InMemorySessionRevocationStore(),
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

    private val revocations =
        authRepository.fallbackSessionRevocationStore()?.let {
            FallbackRevocationStore(sessionRevocationStore, it)
        } ?: sessionRevocationStore

    private val _sessionState = MutableStateFlow<UserSessionState>(UserSessionState.Initializing)
    override val sessionState: StateFlow<UserSessionState> = _sessionState.asStateFlow()

    private val _cartIsolationState =
        MutableStateFlow(restorePersistedCartIsolationState(cartIsolationLockStore))
    override val cartIsolationState: StateFlow<CartIsolationState> =
        _cartIsolationState.asStateFlow()

    private val _journalErrorEpochFlow =
        MutableStateFlow(
            if (_cartIsolationState.value is CartIsolationState.JournalReadError) 1L else 0L
        )
    val journalErrorEpochFlow: StateFlow<Long> = _journalErrorEpochFlow.asStateFlow()
    val currentJournalErrorEpoch: Long
        get() = _journalErrorEpochFlow.value

    private val _sessionEvents = MutableSharedFlow<SessionEvent>(extraBufferCapacity = 8)
    val sessionEvents: SharedFlow<SessionEvent> = _sessionEvents.asSharedFlow()

    private val transitionMutex = Mutex()
    private val _sessionGenerationFlow = MutableStateFlow(0L)
    override val sessionGenerationFlow: StateFlow<Long> = _sessionGenerationFlow.asStateFlow()
    private val latestAuthSuccessGen = AtomicLong(0L)
    private val pendingSignOutGen = AtomicLong(0L)
    private val pendingSignOutUid = AtomicReference<String?>(null)
    private val pendingSignOutEvent = AtomicReference<SessionEvent?>(null)
    private val inFlightAuthGens = ConcurrentHashMap<Long, Boolean>()
    private val explicitAuthCallDepth = AtomicInteger(0)
    private val pendingRegistrationRef = AtomicReference<PendingRegistrationData?>(null)
    private val recentlyAuthenticatedUidRef = AtomicReference<String?>(null)
    @Volatile private var roleObserverJob: Job? = null
    private var activeRoleObserverToken: Any? = null
    private var activeRoleObserverUid: String? = null
    private var activeRoleObserverGeneration: Long = -1L
    @Volatile private var activeVerificationJob: Job? = null
    @Volatile private var postDemotionProfileSyncJob: Job? = null

    val currentSessionGeneration: Long
        get() = _sessionGenerationFlow.value

    private fun nextTransitionGeneration(): Long = _sessionGenerationFlow.updateAndGet { it + 1L }

    init {
        applicationScope.launch {
            authRepository.authState.collectLatest { authState ->
                handleAuthStateChanged(authState)
            }
        }
    }

    suspend fun signIn(email: String, password: String): AuthResult<UserRole> {
        val requestGen = nextTransitionGeneration()
        activeVerificationJob?.cancel()
        inFlightAuthGens[requestGen] = true
        explicitAuthCallDepth.incrementAndGet()
        return try {
            val authResult =
                try {
                    authRepository.signInWithEmail(email, password)
                } catch (e: CancellationException) {
                    inFlightAuthGens.remove(requestGen)
                    handleCancelledPreVerificationAuth(requestGen)
                    throw e
                }

            when (authResult) {
                is AuthResult.Error -> {
                    inFlightAuthGens.remove(requestGen)
                    reconcileAfterFailedAuthAttempt(requestGen)
                    authResult
                }
                is AuthResult.Success -> {
                    if (currentSessionGeneration == requestGen) {
                        updateMaxGen(latestAuthSuccessGen, requestGen)
                        pendingSignOutUid.set(null)
                        revocations.clearPendingRevocation()
                    }
                    inFlightAuthGens.remove(requestGen)
                    launchAndAwaitVerification(
                        user = authResult.data,
                        requestGen = requestGen,
                        skipReload = true,
                    )
                }
            }
        } finally {
            inFlightAuthGens.remove(requestGen)
            releaseExplicitAuthDepth()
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
        val requestGen = nextTransitionGeneration()
        activeVerificationJob?.cancel()
        val pendingData =
            PendingRegistrationData(
                generation = requestGen,
                email = cleanEmail,
                fullName = cleanName,
                phone = cleanPhone,
            )
        pendingRegistrationRef.set(pendingData)
        inFlightAuthGens[requestGen] = true
        explicitAuthCallDepth.incrementAndGet()
        return try {
            val authRes =
                try {
                    authRepository.registerWithEmail(cleanName, cleanEmail, password)
                } catch (e: CancellationException) {
                    pendingRegistrationRef.compareAndSet(pendingData, null)
                    inFlightAuthGens.remove(requestGen)
                    handleCancelledPreVerificationAuth(requestGen)
                    throw e
                }

            when (authRes) {
                is AuthResult.Error -> {
                    pendingRegistrationRef.compareAndSet(pendingData, null)
                    inFlightAuthGens.remove(requestGen)
                    reconcileAfterFailedAuthAttempt(requestGen)
                    authRes
                }
                is AuthResult.Success -> {
                    if (currentSessionGeneration == requestGen) {
                        updateMaxGen(latestAuthSuccessGen, requestGen)
                        pendingSignOutUid.set(null)
                        revocations.clearPendingRevocation()
                    }
                    inFlightAuthGens.remove(requestGen)
                    launchAndAwaitVerification(
                        user = authRes.data,
                        requestGen = requestGen,
                        skipReload = true,
                        pendingDataToClearOnStale = pendingData,
                    )
                }
            }
        } finally {
            inFlightAuthGens.remove(requestGen)
            releaseExplicitAuthDepth()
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
                        if (currentSessionGeneration != requestGen) {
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
                    releaseExplicitAuthDepth()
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
                if (currentSessionGeneration != requestGen) {
                    if (!executeDeferredSignOutIfNeededLocked()) {
                        val sdkUser = authRepository.currentUser()
                        if (sdkUser != null) {
                            reconcileStaleAuthCompletionLocked(staleUser = sdkUser)
                        } else {
                            reconcileSdkUnauthenticatedLocked()
                        }
                    }
                } else {
                    val sdkUser = authRepository.currentUser()
                    val isSdkStillPendingSignOutUser =
                        sdkUser != null &&
                            pendingSignOutGen.get() > latestAuthSuccessGen.get() &&
                            sdkUser.uid == pendingSignOutUid.get()
                    if (
                        sdkUser != null &&
                            !isSdkStillPendingSignOutUser &&
                            activeAuthenticatedUid(_sessionState.value) != sdkUser.uid
                    ) {
                        updateMaxGen(latestAuthSuccessGen, requestGen)
                        // Auth SDK completed right as caller cancelled -> finish verification on
                        // applicationScope so SDK and sessionState remain strictly consistent.
                        explicitAuthCallDepth.incrementAndGet()
                        activeVerificationJob =
                            applicationScope.launch {
                                try {
                                    transitionMutex.withLock {
                                        if (currentSessionGeneration == requestGen) {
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
                                    releaseExplicitAuthDepth()
                                }
                            }
                    } else if (!executeDeferredSignOutIfNeededLocked() && sdkUser == null) {
                        reconcileSdkUnauthenticatedLocked()
                    }
                }
            }
        }
    }

    private suspend fun reconcileAfterFailedAuthAttempt(failedRequestGen: Long) {
        withContext(NonCancellable) {
            if (transitionMutex.tryLock()) {
                try {
                    reconcileAfterFailedAuthAttemptLocked(failedRequestGen)
                } finally {
                    transitionMutex.unlock()
                }
            } else {
                // Another transition (e.g. signOut parking Room) currently holds transitionMutex;
                // never block returning the failed auth result on that caller's mutex, and schedule
                // post-lock reconciliation so SDK/Manager stay strictly consistent once released.
                applicationScope.launch {
                    transitionMutex.withLock {
                        reconcileAfterFailedAuthAttemptLocked(failedRequestGen)
                    }
                }
            }
        }
    }

    private suspend fun reconcileAfterFailedAuthAttemptLocked(failedRequestGen: Long) {
        if (executeDeferredSignOutIfNeededLocked()) {
            return
        }
        val sdkUser = authRepository.currentUser()
        val currentState = _sessionState.value
        if (sdkUser == null) {
            reconcileSdkUnauthenticatedLocked()
        } else if (currentSessionGeneration == failedRequestGen) {
            // Preserve live role observer for an already-authenticated user whose
            // session generation was bumped by a failed signIn/register attempt.
            val activeUid = activeAuthenticatedUid(currentState)
            if (activeUid == sdkUser.uid) {
                startRoleObserverLocked(sdkUser, failedRequestGen)
            }
        }
    }

    private suspend fun executeDeferredSignOutIfNeededLocked(): Boolean {
        val deferredGen = pendingSignOutGen.get()
        if (deferredGen <= latestAuthSuccessGen.get() || hasInFlightAuthAfter(deferredGen)) {
            return false
        }
        val sdkUser = authRepository.currentUser()
        val currentState = _sessionState.value
        if (sdkUser == null && currentState == UserSessionState.Guest) {
            pendingSignOutUid.set(null)
            revocations.clearPendingRevocation()
            pendingSignOutEvent.set(null)
            return false
        }
        stopSessionAuxJobsLocked()
        pendingRegistrationRef.set(null)
        recentlyAuthenticatedUidRef.set(null)
        rotateGuestOnLeavingSessionLocked(currentState)
        if (latestAuthSuccessGen.get() > deferredGen || hasInFlightAuthAfter(deferredGen)) {
            return false
        }
        val expectedUid = pendingSignOutUid.get()
        if (expectedUid != null) {
            authRepository.signOutIfCurrentUser(expectedUid = expectedUid)
        } else {
            authRepository.signOut()
        }
        if (authRepository.currentUser() == null) {
            pendingSignOutUid.set(null)
            revocations.clearPendingRevocation()
            _sessionState.value = UserSessionState.Guest
            pendingSignOutEvent.getAndSet(null)?.let { _sessionEvents.tryEmit(it) }
        }
        return true
    }

    private fun hasInFlightAuthAfter(gen: Long): Boolean = inFlightAuthGens.keys.any { it > gen }

    private fun releaseExplicitAuthDepth() {
        if (explicitAuthCallDepth.decrementAndGet() == 0) {
            val deferredGen = pendingSignOutGen.get()
            val hasDeferredSignOut =
                deferredGen > latestAuthSuccessGen.get() && !hasInFlightAuthAfter(deferredGen)
            val sdkUid = authRepository.currentUser()?.uid
            val state = _sessionState.value
            val stateUid = activeAuthenticatedOrFailedUid(state)
            val desynced =
                (hasDeferredSignOut && (sdkUid != null || state != UserSessionState.Guest)) ||
                    (sdkUid == null &&
                        state != UserSessionState.Guest &&
                        state != UserSessionState.Initializing) ||
                    (sdkUid != null && sdkUid != stateUid)
            if (desynced) {
                applicationScope.launch {
                    if (explicitAuthCallDepth.get() > 0) return@launch
                    val handledDeferred =
                        transitionMutex.withLock { executeDeferredSignOutIfNeededLocked() }
                    if (handledDeferred || explicitAuthCallDepth.get() > 0) return@launch
                    val currentAuthState =
                        authRepository.currentUser()?.let { AuthState.Authenticated(it) }
                            ?: AuthState.Unauthenticated
                    handleAuthStateChanged(currentAuthState)
                }
            }
        }
    }

    private fun updateMaxGen(target: AtomicLong, candidate: Long) {
        while (true) {
            val current = target.get()
            if (candidate <= current) return
            if (target.compareAndSet(current, candidate)) return
        }
    }

    suspend fun retryRoleVerification(): AuthResult<UserRole> {
        val currentUser =
            authRepository.currentUser()
                ?: run {
                    val gen = nextTransitionGeneration()
                    transitionMutex.withLock {
                        if (currentSessionGeneration == gen) {
                            stopSessionAuxJobsLocked()
                            _sessionState.value = UserSessionState.Guest
                        }
                    }
                    return AuthResult.Error(AuthError.SessionExpired)
                }
        val gen = nextTransitionGeneration()
        activeVerificationJob?.cancel()
        return launchAndAwaitVerification(user = currentUser, requestGen = gen, skipReload = false)
    }

    suspend fun retryProfileSync(): AuthResult<UserProfile> {
        return transitionMutex.withLock {
            val current =
                _sessionState.value as? UserSessionState.Customer
                    ?: return@withLock AuthResult.Error(AuthError.SessionExpired)
            val gen = currentSessionGeneration
            val outcome = syncCustomerProfileLocked(current.user)
            val latest = _sessionState.value
            if (
                currentSessionGeneration != gen ||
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

    override suspend fun resetUnreadableCartIsolationLock(): Boolean =
        resetUnreadableCartIsolationLock(
            expectedSessionIdentity = null,
            expectedGeneration = null,
            expectedJournalEpoch = null,
        )

    suspend fun resetUnreadableCartIsolationLock(
        expectedSessionIdentity: String?,
        expectedGeneration: Long?,
        expectedJournalEpoch: Long?,
    ): Boolean {
        return transitionMutex.withLock {
            if (expectedGeneration != null && currentSessionGeneration != expectedGeneration) {
                return@withLock false
            }
            if (
                expectedSessionIdentity != null &&
                    sessionIdentityKey(_sessionState.value) != expectedSessionIdentity
            ) {
                return@withLock false
            }
            if (expectedJournalEpoch != null && currentJournalErrorEpoch != expectedJournalEpoch) {
                return@withLock false
            }
            if (_cartIsolationState.value !is CartIsolationState.JournalReadError) {
                return@withLock _cartIsolationState.value is CartIsolationState.Clear
            }
            // Attempt non-destructive recovery first in case the read error was transient.
            if (recoverCartIsolationLocked()) {
                return@withLock true
            }
            if (_cartIsolationState.value !is CartIsolationState.JournalReadError) {
                return@withLock false
            }
            if (
                (expectedGeneration != null && currentSessionGeneration != expectedGeneration) ||
                    (expectedSessionIdentity != null &&
                        sessionIdentityKey(_sessionState.value) != expectedSessionIdentity) ||
                    (expectedJournalEpoch != null &&
                        currentJournalErrorEpoch != expectedJournalEpoch)
            ) {
                return@withLock false
            }
            val rotateRes = cartRepository.startNewGuestSession(clearPreviousItems = true)
            if (rotateRes !is CartOperationResult.Success) {
                return@withLock false
            }
            val cleared = cartIsolationLockStore.clearPendingOwnerKey()
            if (cleared) {
                updateCartIsolationState(CartIsolationState.Clear)
                true
            } else {
                updateCartIsolationState(
                    CartIsolationState.JournalReadError(
                        cause =
                            IllegalStateException(
                                "Failed to clear corrupted cart isolation lock after quarantine"
                            )
                    )
                )
                false
            }
        }
    }

    suspend fun retryGuestCartMerge(acceptPriceChanges: Boolean = false): CartMergeResult? {
        return transitionMutex.withLock {
            val current = _sessionState.value as? UserSessionState.Customer ?: return@withLock null
            val gen = currentSessionGeneration
            val isMergeStillValid: () -> Boolean = {
                isCustomerSessionStillValid(current.user.uid, gen)
            }
            if (!isMergeStillValid()) return@withLock null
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
                    isSessionStillValid = isMergeStillValid,
                )
            val latest = _sessionState.value
            if (isMergeStillValid() && latest is UserSessionState.Customer) {
                _sessionState.value = latest.copy(mergeStatus = newStatus)
            }
            result
        }
    }

    suspend fun discardPendingGuestCart(
        guestSessionId: String? = null,
        expectedUid: String? = null,
        expectedGeneration: Long? = null,
    ): CartOperationResult<Unit>? {
        return transitionMutex.withLock {
            val current = _sessionState.value as? UserSessionState.Customer ?: return@withLock null
            val gen = currentSessionGeneration
            if (
                (expectedUid != null && current.user.uid != expectedUid) ||
                    (expectedGeneration != null && gen != expectedGeneration) ||
                    !isCustomerSessionStillValid(current.user.uid, gen)
            ) {
                return@withLock CartOperationResult.WriteAborted
            }
            val isDiscardStillValid: () -> Boolean = {
                isCustomerSessionStillValid(current.user.uid, gen)
            }

            // CRITICAL (P2-01): Discard ONLY an explicit verified guestSessionId bound to this
            // exact Customer session. NEVER guess ownedPending.firstOrNull(), NEVER return fake
            // Success, NEVER delete or advance the queue if the session changed across any suspend
            // point, and enforce the same validity guard inside the Room delete transaction.
            if (guestSessionId != null && guestSessionId.isBlank()) {
                return@withLock CartOperationResult.InvalidInput(
                    "Cannot discard guest cart with a blank guestSessionId"
                )
            }
            val pendingRes = cartRepository.getPendingGuestOwnersForAccount(current.cartOwner)
            if (!isDiscardStillValid()) {
                return@withLock CartOperationResult.WriteAborted
            }
            var ownedPending =
                when (pendingRes) {
                    is CartOperationResult.Success -> pendingRes.value
                    is CartOperationResult.StorageError -> return@withLock pendingRes
                    else -> emptyList()
                }

            val surfacedSessionId =
                when (val status = current.mergeStatus) {
                    is GuestCartMergeStatus.Conflict ->
                        status.guestSessionId.takeIf { it.isNotBlank() }
                    is GuestCartMergeStatus.Failed ->
                        status.guestSessionId.takeIf { it.isNotBlank() }
                    else -> null
                }
            val targetSessionId = guestSessionId?.takeIf { it.isNotBlank() } ?: surfacedSessionId
            if (targetSessionId == null) {
                return@withLock CartOperationResult.InvalidInput(
                    "Cannot discard guest cart without an explicit guestSessionId"
                )
            }

            var targetAlreadyEndedEmpty = false
            if (ownedPending.none { it.sessionId == targetSessionId }) {
                // If an earlier write/park StorageError left this exact target session ACTIVE,
                // recover & park it under current.cartOwner FIRST, then verify ownership before
                // discarding. Never touch an unisolated session locked to another account or under
                // an unreadable journal!
                val activeLock = _cartIsolationState.value
                if (
                    activeLock is CartIsolationState.JournalReadError ||
                        (activeLock is CartIsolationState.RecoveryRequired &&
                            activeLock.ownerToIsolate != current.cartOwner)
                ) {
                    recoverCartIsolationLocked()
                    return@withLock if (!isDiscardStillValid()) {
                        CartOperationResult.WriteAborted
                    } else {
                        CartOperationResult.SessionInactive(
                            guestSessionId = targetSessionId,
                            reason = GuestSessionInactiveReason.ENDED,
                        )
                    }
                }
                when (val activeCheck = lookupActiveGuestOwnerSafely()) {
                    is ActiveGuestLookup.Failed ->
                        return@withLock if (!isDiscardStillValid()) {
                            CartOperationResult.WriteAborted
                        } else {
                            CartOperationResult.StorageError(activeCheck.cause)
                        }
                    is ActiveGuestLookup.Found -> {
                        if (!isDiscardStillValid()) {
                            return@withLock CartOperationResult.WriteAborted
                        }
                        if (activeCheck.guest?.sessionId == targetSessionId) {
                            val parkRes =
                                cartRepository.parkActiveGuestSessionForAccount(
                                    targetOwner = current.cartOwner,
                                    startFreshGuest = false,
                                )
                            if (!isDiscardStillValid()) {
                                return@withLock CartOperationResult.WriteAborted
                            }
                            when (parkRes) {
                                is CartOperationResult.StorageError -> return@withLock parkRes
                                is CartOperationResult.Success -> {
                                    if (
                                        activeLock is CartIsolationState.RecoveryRequired &&
                                            activeLock.ownerToIsolate == current.cartOwner
                                    ) {
                                        clearCartIsolationLockLocked(current.cartOwner)
                                    }
                                    if (parkRes.value == null) {
                                        targetAlreadyEndedEmpty = true
                                    } else {
                                        val refreshed =
                                            cartRepository.getPendingGuestOwnersForAccount(
                                                current.cartOwner
                                            )
                                        if (!isDiscardStillValid()) {
                                            return@withLock CartOperationResult.WriteAborted
                                        }
                                        ownedPending =
                                            when (refreshed) {
                                                is CartOperationResult.Success -> refreshed.value
                                                is CartOperationResult.StorageError ->
                                                    return@withLock refreshed
                                                else -> emptyList()
                                            }
                                    }
                                }
                                else ->
                                    return@withLock CartOperationResult.SessionInactive(
                                        guestSessionId = targetSessionId,
                                        reason = GuestSessionInactiveReason.NOT_FOUND,
                                    )
                            }
                        }
                    }
                }
            }

            if (!isDiscardStillValid()) {
                return@withLock CartOperationResult.WriteAborted
            }

            val discardResult: CartOperationResult<Unit> =
                if (targetAlreadyEndedEmpty) {
                    CartOperationResult.Success(Unit)
                } else if (ownedPending.any { it.sessionId == targetSessionId }) {
                    cartRepository.discardPendingGuestSessionForAccount(
                        guestSessionId = targetSessionId,
                        targetOwner = current.cartOwner,
                        isWriteStillValid = isDiscardStillValid,
                    )
                } else {
                    // Target session is not owned/pending (e.g. already discarded on a double-tap
                    // or belongs to another account). Do NOT return fake Success and do NOT merge!
                    return@withLock CartOperationResult.SessionInactive(
                        guestSessionId = targetSessionId,
                        reason = GuestSessionInactiveReason.NOT_FOUND,
                    )
                }

            if (discardResult !is CartOperationResult.Success) {
                return@withLock discardResult
            }

            // ONLY after targeted discard succeeded AND session is still unchanged, continue
            // processing any remaining queued pending/active guest carts for this account.
            if (!isDiscardStillValid()) {
                return@withLock discardResult
            }
            val (_, nextStatus) =
                mergeOwnedPendingAndActiveGuestCartsLocked(
                    targetAccount = current.cartOwner,
                    rejectOnPriceConflict = true,
                    isSessionStillValid = isDiscardStillValid,
                )
            val latest = _sessionState.value
            if (isDiscardStillValid() && latest is UserSessionState.Customer) {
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

    // Avoid a suspension in Room with a restorable SDK session and no durable revocation.
    // If both journals failed, first secure the cart and then revoke this SDK epoch directly.
    private suspend fun prepareRevocationLocked(
        state: UserSessionState,
        uid: String,
        epoch: Long,
    ): Boolean {
        if (revocations.markPendingRevocation(uid)) return true
        val canIsolate =
            when (val lock = _cartIsolationState.value) {
                is CartIsolationState.JournalReadError -> false
                is CartIsolationState.RecoveryRequired ->
                    persistCartIsolationLockLocked(lock.ownerToIsolate)
                CartIsolationState.Clear ->
                    state !is UserSessionState.Customer ||
                        persistCartIsolationLockLocked(state.cartOwner)
            }
        if (canIsolate) {
            authRepository.signOutIfCurrentUser(uid, epoch)
            if (
                authRepository.currentUser()?.uid != uid ||
                    authRepository.currentAuthEpoch() != epoch
            )
                return true
        }
        stopSessionAuxJobsLocked()
        val user = authRepository.currentUser()
        if (user != null && user.uid == uid) {
            _sessionState.value =
                UserSessionState.RoleVerificationFailed(user, AuthError.SessionExpired)
        }
        return false
    }

    suspend fun signOut(): AuthResult<Unit> {
        val gen = nextTransitionGeneration()
        val authEpochAtStart = authRepository.currentAuthEpoch()
        activeVerificationJob?.cancel()
        explicitAuthCallDepth.incrementAndGet()
        return try {
            transitionMutex.withLock {
                val previousState = _sessionState.value
                val previousUid =
                    activeAuthenticatedOrFailedUid(previousState)
                        ?: authRepository.currentUser()?.uid
                if (previousUid != null) {
                    // Persist revocation intent synchronously BEFORE Room cart parking or SDK
                    // sign-out so a hard force-stop / process death at any point cannot restore
                    // the revoked session on startup.
                    if (!prepareRevocationLocked(previousState, previousUid, authEpochAtStart))
                        return@withLock AuthResult.Error(AuthError.SessionExpired)
                }
                stopSessionAuxJobsLocked()
                pendingRegistrationRef.set(null)
                recentlyAuthenticatedUidRef.set(null)
                // CRITICAL (P1-01): Durably park/isolate any pending/active cart (or commit the
                // recovery lock journal) BEFORE clearing Firebase Auth so a process death right
                // after authRepository.signOut() can NEVER leave A's ACTIVE guest cart exposed to
                // Guest or B when Room or SharedPreferences is writable.
                rotateGuestOnLeavingSessionLocked(previousState)
                if (latestAuthSuccessGen.get() > gen) {
                    return@withLock AuthResult.Success(Unit)
                }
                // Conditional atomic SDK sign-out: when another auth request is in-flight, clear
                // previousUid ONLY if the SDK has not already moved to a newer user or auth epoch.
                // When no concurrent auth is in-flight, invoke authRepository.signOut() directly.
                val signOutResult =
                    if (hasInFlightAuthAfter(gen) && previousUid != null) {
                        authRepository.signOutIfCurrentUser(
                            expectedUid = previousUid,
                            expectedAuthEpoch = authEpochAtStart,
                        )
                    } else {
                        authRepository.signOut()
                    }
                if (latestAuthSuccessGen.get() > gen) {
                    return@withLock AuthResult.Success(Unit)
                }
                val sdkUser = authRepository.currentUser()
                if (sdkUser == null) {
                    pendingSignOutUid.set(null)
                    revocations.clearPendingRevocation()
                    _sessionState.value = UserSessionState.Guest
                    _sessionEvents.tryEmit(SessionEvent.SignedOut)
                    return@withLock signOutResult
                }
                if (previousUid != null && sdkUser.uid != previousUid) {
                    // SDK already moved away from previousUid to a newer user (e.g. B succeeded on
                    // SDK while repository awaits getIdToken/updateProfile). Revoke previousUid in
                    // SessionManager immediately without signing out B.
                    pendingSignOutUid.set(null)
                    revocations.clearPendingRevocation()
                    if (activeAuthenticatedOrFailedUid(_sessionState.value) == previousUid) {
                        _sessionState.value = UserSessionState.VerifyingRole(sdkUser)
                    }
                    return@withLock AuthResult.Success(Unit)
                }
                if (
                    previousUid != null &&
                        sdkUser.uid == previousUid &&
                        authRepository.currentAuthEpoch() != authEpochAtStart
                ) {
                    // A fresh same-UID re-authentication (A -> A) succeeded on SDK while parking.
                    pendingSignOutUid.set(null)
                    revocations.clearPendingRevocation()
                    return@withLock AuthResult.Success(Unit)
                }
                // SDK still holds the revoked previousUid (e.g. signOutIfCurrentUser failed).
                // Keep durable revocation persisted, immediately revoke in SessionManager, and
                // NEVER claim signOut succeeded while SDK still holds the revoked session.
                _sessionState.value = UserSessionState.Guest
                pendingSignOutUid.set(previousUid)
                updateMaxGen(pendingSignOutGen, gen)
                pendingSignOutEvent.set(SessionEvent.SignedOut)
                AuthResult.Error(AuthError.SessionExpired)
            }
        } finally {
            releaseExplicitAuthDepth()
        }
    }

    fun onAppForegrounded() {
        if (_cartIsolationState.value !is CartIsolationState.Clear) {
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
        val expectedGen = currentSessionGeneration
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
                                currentSessionGeneration == expectedGen &&
                                    current is UserSessionState.Admin &&
                                    current.user.uid == expectedUid
                            ) {
                                nextTransitionGeneration()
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
                        if (currentSessionGeneration != expectedGen) return@withLock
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
                if (_sessionState.value == UserSessionState.Guest) return
                if (authRepository.currentUser() != null) return
                transitionMutex.withLock {
                    if (
                        explicitAuthCallDepth.get() > 0 ||
                            _sessionState.value == UserSessionState.Guest ||
                            authRepository.currentUser() != null
                    ) {
                        return@withLock
                    }
                    val gen = nextTransitionGeneration()
                    if (currentSessionGeneration != gen) return@withLock
                    val previousState = _sessionState.value
                    stopSessionAuxJobsLocked()
                    pendingRegistrationRef.set(null)
                    recentlyAuthenticatedUidRef.set(null)
                    rotateGuestOnLeavingSessionLocked(previousState)
                    recoverCartIsolationLocked()
                    if (
                        revocations.readPendingRevocation() is SessionRevocationReadResult.Present
                    ) {
                        revocations.clearPendingRevocation()
                    }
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
                if (authRepository.currentUser()?.uid != user.uid) return
                transitionMutex.withLock {
                    if (
                        explicitAuthCallDepth.get() > 0 ||
                            authRepository.currentUser()?.uid != user.uid
                    ) {
                        return@withLock
                    }
                    val lockedState = _sessionState.value
                    val lockedActive =
                        (lockedState is UserSessionState.Customer &&
                            lockedState.user.uid == user.uid) ||
                            (lockedState is UserSessionState.Admin &&
                                lockedState.user.uid == user.uid)
                    if (lockedActive) {
                        return@withLock
                    }
                    val skipReload = recentlyAuthenticatedUidRef.getAndSet(null) == user.uid
                    val gen = nextTransitionGeneration()
                    if (currentSessionGeneration != gen) {
                        return@withLock
                    }
                    // CRITICAL (P2-01): Check durable session revocation BEFORE publishing
                    // VerifyingRole / Customer / Admin so a revoked session can NEVER be restored
                    // after process death or storage corruption.
                    when (val revocation = revocations.readPendingRevocation()) {
                        SessionRevocationReadResult.Missing -> Unit
                        is SessionRevocationReadResult.Present -> {
                            if (revocation.revokedUid == user.uid) {
                                stopSessionAuxJobsLocked()
                                pendingRegistrationRef.set(null)
                                recentlyAuthenticatedUidRef.set(null)
                                authRepository.signOutIfCurrentUser(expectedUid = user.uid)
                                if (authRepository.currentUser() == null) {
                                    revocations.clearPendingRevocation()
                                    pendingSignOutUid.set(null)
                                } else {
                                    pendingSignOutUid.set(user.uid)
                                    updateMaxGen(pendingSignOutGen, gen)
                                }
                                _sessionState.value = UserSessionState.Guest
                                _sessionEvents.tryEmit(SessionEvent.SignedOut)
                                return@withLock
                            } else {
                                // SDK already moved to a different account; clear stale revocation.
                                revocations.clearPendingRevocation()
                            }
                        }
                        is SessionRevocationReadResult.ReadError -> {
                            // Fail-closed: unreadable/corrupted revocation store MUST NOT restore
                            // a persisted Firebase session. Sign out SDK and stay Guest.
                            LOGGER.log(
                                Level.WARNING,
                                "Session revocation store unreadable on startup; failing closed to Guest",
                                revocation.cause,
                            )
                            stopSessionAuxJobsLocked()
                            pendingRegistrationRef.set(null)
                            recentlyAuthenticatedUidRef.set(null)
                            authRepository.signOut()
                            _sessionState.value = UserSessionState.Guest
                            return@withLock
                        }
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
        val gen = expectedGen + 1L
        if (!_sessionGenerationFlow.compareAndSet(expectedGen, gen)) return
        val authEpochAtStart = authRepository.currentAuthEpoch()
        activeVerificationJob?.cancel()
        explicitAuthCallDepth.incrementAndGet()
        try {
            transitionMutex.withLock {
                if (currentSessionGeneration != gen) return@withLock
                val current = _sessionState.value
                val currentUid = activeAuthenticatedOrFailedUid(current)
                if (currentUid != expectedUid) return@withLock
                if (!prepareRevocationLocked(current, expectedUid, authEpochAtStart))
                    return@withLock
                stopSessionAuxJobsLocked()
                pendingRegistrationRef.set(null)
                recentlyAuthenticatedUidRef.set(null)
                rotateGuestOnLeavingSessionLocked(current)
                if (latestAuthSuccessGen.get() > gen) {
                    return@withLock
                }
                authRepository.signOutIfCurrentUser(
                    expectedUid = expectedUid,
                    expectedAuthEpoch = authEpochAtStart,
                )
                if (latestAuthSuccessGen.get() > gen) {
                    return@withLock
                }
                val sdkUser = authRepository.currentUser()
                if (sdkUser == null) {
                    pendingSignOutUid.set(null)
                    revocations.clearPendingRevocation()
                    _sessionState.value = UserSessionState.Guest
                    _sessionEvents.tryEmit(SessionEvent.SessionExpired)
                } else if (sdkUser.uid != expectedUid) {
                    pendingSignOutUid.set(null)
                    revocations.clearPendingRevocation()
                    _sessionState.value = UserSessionState.VerifyingRole(sdkUser)
                } else if (authRepository.currentAuthEpoch() != authEpochAtStart) {
                    pendingSignOutUid.set(null)
                    revocations.clearPendingRevocation()
                } else {
                    _sessionState.value = UserSessionState.Guest
                    pendingSignOutUid.set(expectedUid)
                    updateMaxGen(pendingSignOutGen, gen)
                    pendingSignOutEvent.set(SessionEvent.SessionExpired)
                }
            }
        } finally {
            releaseExplicitAuthDepth()
        }
    }

    private suspend fun reconcileSdkUnauthenticatedLocked() {
        val currentState = _sessionState.value
        if (
            currentState != UserSessionState.Guest && currentState != UserSessionState.Initializing
        ) {
            stopSessionAuxJobsLocked()
            pendingRegistrationRef.set(null)
            recentlyAuthenticatedUidRef.set(null)
            rotateGuestOnLeavingSessionLocked(currentState)
            _sessionState.value = UserSessionState.Guest
        }
    }

    private suspend fun reconcileStaleAuthCompletionLocked(staleUser: AuthUser) {
        val sdkUid = authRepository.currentUser()?.uid
        if (sdkUid == null) {
            reconcileSdkUnauthenticatedLocked()
            return
        }
        val activeUid = activeAuthenticatedOrFailedUid(_sessionState.value)
        if (sdkUid == activeUid) return

        if (_sessionState.value == UserSessionState.Guest) {
            if (authRepository.currentUser()?.uid == staleUser.uid) {
                authRepository.signOut()
            }
            return
        }
        if (sdkUid == staleUser.uid) {
            val previousState = _sessionState.value
            nextTransitionGeneration()
            stopSessionAuxJobsLocked()
            pendingRegistrationRef.set(null)
            recentlyAuthenticatedUidRef.set(null)
            rotateGuestOnLeavingSessionLocked(previousState)
            if (authRepository.currentUser()?.uid == staleUser.uid) {
                authRepository.signOut()
            }
            _sessionState.value = UserSessionState.Guest
            _sessionEvents.tryEmit(SessionEvent.SessionExpired)
        }
    }

    private suspend fun verifyAndActivateUserLocked(
        user: AuthUser,
        generation: Long,
        skipReload: Boolean,
    ): AuthResult<UserRole> {
        if (
            currentSessionGeneration != generation || authRepository.currentUser()?.uid != user.uid
        ) {
            reconcileStaleAuthCompletionLocked(user)
            return AuthResult.Error(AuthError.SessionExpired)
        }
        val previousState = _sessionState.value
        if (previousState is UserSessionState.Customer && previousState.user.uid != user.uid) {
            // Direct UID switch without signOut(): isolate any active guest cart for previous
            // customer BEFORE starting verification/merge for the incoming user.
            rotateGuestOnLeavingSessionLocked(previousState)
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
                        val leavingState =
                            if (previousState is UserSessionState.Customer) {
                                previousState
                            } else {
                                _sessionState.value
                            }
                        rotateGuestOnLeavingSessionLocked(leavingState)
                        authRepository.signOut()
                        _sessionState.value = UserSessionState.Guest
                        _sessionEvents.tryEmit(SessionEvent.SessionExpired)
                        return reloadRes
                    }
                    if (currentSessionGeneration == generation) {
                        _sessionState.value =
                            UserSessionState.RoleVerificationFailed(effectiveUser, reloadRes.error)
                    }
                    return reloadRes
                }
            }
        }

        if (
            currentSessionGeneration != generation ||
                authRepository.currentUser()?.uid != effectiveUser.uid
        ) {
            reconcileStaleAuthCompletionLocked(effectiveUser)
            return AuthResult.Error(AuthError.SessionExpired)
        }

        val role =
            when (val roleRes = userRepository.getUserRole(effectiveUser.uid)) {
                is AuthResult.Success -> roleRes.data
                is AuthResult.Error -> {
                    if (currentSessionGeneration == generation) {
                        _sessionState.value =
                            UserSessionState.RoleVerificationFailed(effectiveUser, roleRes.error)
                    }
                    return roleRes
                }
            }

        if (
            currentSessionGeneration != generation ||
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
                currentSessionGeneration != generation ||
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
            currentSessionGeneration != generation ||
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
                isSessionStillValid = {
                    currentSessionGeneration == generation &&
                        authRepository.currentUser()?.uid == effectiveUser.uid
                },
            )

        if (
            currentSessionGeneration != generation ||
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
        isSessionStillValid: () -> Boolean = { true },
    ): Pair<CartMergeResult?, GuestCartMergeStatus> {
        if (!isSessionStillValid()) {
            return null to GuestCartMergeStatus.None
        }
        // CRITICAL (P1-01 & P3-01): If an earlier Room StorageError, crash, or unreadable journal
        // left an unverified cart, recover it durably BEFORE inspecting or merging any active guest
        // cart. Never allow another account to claim or view an unisolated or unverified cart.
        val currentLock = _cartIsolationState.value
        if (currentLock !is CartIsolationState.Clear) {
            val recovered = recoverCartIsolationLocked()
            if (!recovered) {
                return when (val remainingLock = _cartIsolationState.value) {
                    is CartIsolationState.RecoveryRequired ->
                        if (remainingLock.ownerToIsolate == targetAccount) {
                            CartMergeResult.StorageError(
                                remainingLock.cause
                                    ?: IllegalStateException("Cart isolation recovery failed")
                            ) to GuestCartMergeStatus.Failed(guestSessionId = "")
                        } else {
                            null to GuestCartMergeStatus.None
                        }
                    is CartIsolationState.JournalReadError ->
                        CartMergeResult.StorageError(remainingLock.cause) to
                            GuestCartMergeStatus.Failed(guestSessionId = "")
                    CartIsolationState.Clear -> null to GuestCartMergeStatus.None
                }
            }
        }
        if (!isSessionStillValid()) {
            return null to GuestCartMergeStatus.None
        }

        val pendingRes = cartRepository.getPendingGuestOwnersForAccount(targetAccount)
        val pendingForAccount =
            when (pendingRes) {
                is CartOperationResult.Success -> pendingRes.value
                is CartOperationResult.StorageError -> {
                    // CRITICAL (P1-01): Even when listing pending carts fails, isolate any ACTIVE
                    // guest cart under targetAccount (or engage durable RecoveryRequired lock) so
                    // neither Guest, direct UID switch, nor restart after Auth loss can leak it.
                    // Keep guestSessionId = "" because older pending carts could not be inspected.
                    return isolateActiveGuestOnMergeFailureLocked(
                        targetAccount = targetAccount,
                        originalCause = pendingRes.cause,
                        exposeParkedId = false,
                    )
                }
                else -> emptyList()
            }

        val activeLookup = lookupActiveGuestOwnerSafely()
        if (activeLookup is ActiveGuestLookup.Failed) {
            return isolateActiveGuestOnMergeFailureLocked(
                targetAccount = targetAccount,
                originalCause = activeLookup.cause,
                exposeParkedId = pendingForAccount.isEmpty(),
            )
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
                        persistCartIsolationLockLocked(targetAccount)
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
            if (!isSessionStillValid()) {
                return lastResult to GuestCartMergeStatus.None
            }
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
                            persistCartIsolationLockLocked(targetAccount)
                            val parkRes =
                                cartRepository.parkActiveGuestSessionForAccount(
                                    targetOwner = targetAccount,
                                    startFreshGuest = false,
                                )
                            when (parkRes) {
                                is CartOperationResult.Success -> {
                                    clearCartIsolationLockLocked(targetAccount)
                                }
                                is CartOperationResult.StorageError -> {
                                    _cartIsolationState.value =
                                        CartIsolationState.RecoveryRequired(
                                            ownerToIsolate = targetAccount,
                                            cause = parkRes.cause,
                                        )
                                }
                                else -> {
                                    clearCartIsolationLockLocked(targetAccount)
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
        val token = Any()
        activeRoleObserverToken = token
        activeRoleObserverUid = user.uid
        activeRoleObserverGeneration = generation
        roleObserverJob =
            applicationScope.launch {
                userRepository.observeUserRole(user.uid).collect { roleRes ->
                    transitionMutex.withLock {
                        if (activeRoleObserverToken !== token) return@withLock
                        val expectedGen = activeRoleObserverGeneration
                        if (currentSessionGeneration != expectedGen) return@withLock
                        applyLiveRoleUpdateLocked(
                            expectedUid = user.uid,
                            generation = expectedGen,
                            roleRes = roleRes,
                        )
                    }
                }
            }
    }

    private fun syncActiveRoleObserverGenerationLocked(
        expectedUid: String,
        fromGeneration: Long,
        toGeneration: Long,
    ) {
        if (
            activeRoleObserverToken != null &&
                activeRoleObserverUid == expectedUid &&
                activeRoleObserverGeneration == fromGeneration
        ) {
            activeRoleObserverGeneration = toGeneration
        }
    }

    private fun stopSessionAuxJobsLocked() {
        roleObserverJob?.cancel()
        roleObserverJob = null
        activeRoleObserverToken = null
        activeRoleObserverUid = null
        activeRoleObserverGeneration = -1L
        postDemotionProfileSyncJob?.cancel()
        postDemotionProfileSyncJob = null
    }

    private suspend fun applyLiveRoleUpdateLocked(
        expectedUid: String,
        generation: Long,
        roleRes: AuthResult<UserRole>,
    ): Long {
        if (currentSessionGeneration != generation) return generation
        when (val current = _sessionState.value) {
            is UserSessionState.Admin -> {
                if (current.user.uid != expectedUid) return generation
                when (roleRes) {
                    is AuthResult.Success -> {
                        if (roleRes.data == UserRole.CUSTOMER) {
                            // CRITICAL (P2-02 / Task 7.3 P2-01): Revoke ADMIN immediately and
                            // advance sessionGeneration BEFORE any network profile sync so both
                            // UI/back stack and in-flight write guards invalidate immediately,
                            // even if ADMIN is later re-granted to the same UID.
                            val nextGen = nextTransitionGeneration()
                            syncActiveRoleObserverGenerationLocked(expectedUid, generation, nextGen)
                            _sessionState.value =
                                UserSessionState.Customer(
                                    user = current.user,
                                    profile = current.profile,
                                    isProfileSyncPending = current.profile == null,
                                    mergeStatus = GuestCartMergeStatus.None,
                                )
                            _sessionEvents.tryEmit(SessionEvent.AdminRoleRevoked)
                            schedulePostDemotionProfileSyncLocked(current.user, nextGen)
                            return nextGen
                        }
                    }
                    is AuthResult.Error -> {
                        // Fail-closed: never retain ADMIN access when role verification fails.
                        val nextGen = nextTransitionGeneration()
                        stopSessionAuxJobsLocked()
                        _sessionState.value =
                            UserSessionState.RoleVerificationFailed(current.user, roleRes.error)
                        return nextGen
                    }
                }
            }
            is UserSessionState.Customer -> {
                if (current.user.uid != expectedUid) return generation
                when (roleRes) {
                    is AuthResult.Success -> {
                        if (roleRes.data == UserRole.ADMIN) {
                            val nextGen = nextTransitionGeneration()
                            syncActiveRoleObserverGenerationLocked(expectedUid, generation, nextGen)
                            postDemotionProfileSyncJob?.cancel()
                            postDemotionProfileSyncJob = null
                            _sessionState.value =
                                UserSessionState.Admin(current.user, current.profile)
                            return nextGen
                        }
                    }
                    is AuthResult.Error -> {
                        if (roleRes.error != AuthError.NetworkError) {
                            val nextGen = nextTransitionGeneration()
                            stopSessionAuxJobsLocked()
                            _sessionState.value =
                                UserSessionState.RoleVerificationFailed(current.user, roleRes.error)
                            return nextGen
                        }
                    }
                }
            }
            else -> Unit
        }
        return generation
    }

    private fun schedulePostDemotionProfileSyncLocked(user: AuthUser, generation: Long) {
        postDemotionProfileSyncJob?.cancel()
        postDemotionProfileSyncJob =
            applicationScope.launch {
                val outcome = syncCustomerProfileLocked(user)
                transitionMutex.withLock {
                    if (currentSessionGeneration != generation) return@withLock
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

    private suspend fun isolateActiveGuestOnMergeFailureLocked(
        targetAccount: CartOwner.Account,
        originalCause: Throwable,
        exposeParkedId: Boolean,
    ): Pair<CartMergeResult, GuestCartMergeStatus> {
        persistCartIsolationLockLocked(targetAccount)
        val parkRes =
            cartRepository.parkActiveGuestSessionForAccount(
                targetOwner = targetAccount,
                startFreshGuest = false,
            )
        return when (parkRes) {
            is CartOperationResult.Success -> {
                clearCartIsolationLockLocked(targetAccount)
                CartMergeResult.StorageError(originalCause) to
                    GuestCartMergeStatus.Failed(
                        guestSessionId =
                            if (exposeParkedId) parkRes.value?.sessionId.orEmpty() else ""
                    )
            }
            is CartOperationResult.StorageError -> {
                _cartIsolationState.value =
                    CartIsolationState.RecoveryRequired(
                        ownerToIsolate = targetAccount,
                        cause = parkRes.cause,
                    )
                CartMergeResult.StorageError(originalCause) to
                    GuestCartMergeStatus.Failed(guestSessionId = "")
            }
            else -> {
                clearCartIsolationLockLocked(targetAccount)
                CartMergeResult.StorageError(originalCause) to
                    GuestCartMergeStatus.Failed(guestSessionId = "")
            }
        }
    }

    private fun persistCartIsolationLockLocked(owner: CartOwner.Account): Boolean {
        val committed = cartIsolationLockStore.setPendingOwnerKey(owner.storageKey)
        if (!committed) {
            // Fail-closed (P3-01): never assume durable persistence succeeded when commit() returns
            // false; keep in-memory RecoveryRequired lock active to block Guest/cross-account
            // access.
            _cartIsolationState.value =
                CartIsolationState.RecoveryRequired(
                    ownerToIsolate = owner,
                    cause = IllegalStateException("Failed to persist cart isolation lock"),
                )
        }
        return committed
    }

    private fun clearCartIsolationLockLocked(ownerJustIsolated: CartOwner.Account): Boolean {
        val cleared = cartIsolationLockStore.clearPendingOwnerKey()
        if (cleared) {
            _cartIsolationState.value = CartIsolationState.Clear
            return true
        }
        // Fail-closed (P3-01): SharedPreferences.commit() returned false on clear; keep
        // RecoveryRequired so RAM and disk never diverge silently and retry clears it safely.
        _cartIsolationState.value =
            CartIsolationState.RecoveryRequired(
                ownerToIsolate = ownerJustIsolated,
                cause = IllegalStateException("Failed to clear persisted cart isolation lock"),
            )
        return false
    }

    private suspend fun recoverCartIsolationLocked(): Boolean {
        val currentState =
            when (val inMemory = _cartIsolationState.value) {
                is CartIsolationState.RecoveryRequired -> inMemory
                is CartIsolationState.JournalReadError -> {
                    val refreshed = restorePersistedCartIsolationState(cartIsolationLockStore)
                    updateCartIsolationState(refreshed)
                    refreshed
                }
                CartIsolationState.Clear -> {
                    val persisted = restorePersistedCartIsolationState(cartIsolationLockStore)
                    if (persisted !is CartIsolationState.Clear) {
                        updateCartIsolationState(persisted)
                    }
                    persisted
                }
            }

        return when (currentState) {
            CartIsolationState.Clear -> true
            is CartIsolationState.JournalReadError -> {
                // Ownership cannot be verified while journal is unreadable/malformed. Auto-clear
                // ONLY if Room proves no non-empty ACTIVE guest cart exists; otherwise fail closed
                // and preserve both the journal entry and Room rows.
                val activeCheck = lookupActiveGuestOwnerSafely()
                if (activeCheck is ActiveGuestLookup.Found) {
                    val activeGuest = activeCheck.guest
                    val activeItems =
                        if (activeGuest == null) {
                            emptyList()
                        } else {
                            try {
                                cartRepository.getCartSnapshot(activeGuest)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                LOGGER.log(
                                    Level.WARNING,
                                    "Failed to inspect active guest cart while journal is unreadable",
                                    e,
                                )
                                null
                            }
                        }
                    if (activeItems != null && activeItems.isEmpty()) {
                        val cleared = cartIsolationLockStore.clearPendingOwnerKey()
                        if (cleared) {
                            updateCartIsolationState(CartIsolationState.Clear)
                            true
                        } else {
                            updateCartIsolationState(
                                CartIsolationState.JournalReadError(
                                    cause =
                                        IllegalStateException(
                                            "Failed to clear corrupted cart isolation lock"
                                        )
                                )
                            )
                            false
                        }
                    } else {
                        false
                    }
                } else {
                    false
                }
            }
            is CartIsolationState.RecoveryRequired -> {
                val owner = currentState.ownerToIsolate
                // Persist recovery intent first if lockStore is writable, then attempt durable
                // Room parking immediately so whichever store is healthy isolates the cart.
                persistCartIsolationLockLocked(owner)
                val parkRes =
                    cartRepository.parkActiveGuestSessionForAccount(
                        targetOwner = owner,
                        startFreshGuest = true,
                    )
                when (parkRes) {
                    is CartOperationResult.Success -> clearCartIsolationLockLocked(owner)
                    is CartOperationResult.StorageError -> {
                        // If no ACTIVE guest session exists in SQLite (e.g., already atomically
                        // parked as PENDING_MERGE), rotation only needs a fresh empty guest.
                        val activeCheck = lookupActiveGuestOwnerSafely()
                        if (activeCheck is ActiveGuestLookup.Found && activeCheck.guest == null) {
                            cartRepository.startNewGuestSession(clearPreviousItems = false)
                            clearCartIsolationLockLocked(owner)
                        } else {
                            LOGGER.log(
                                Level.WARNING,
                                "Cart isolation recovery still failing for owner=${owner.uid}",
                                parkRes.cause,
                            )
                            persistCartIsolationLockLocked(owner)
                            _cartIsolationState.value =
                                CartIsolationState.RecoveryRequired(
                                    ownerToIsolate = owner,
                                    cause = parkRes.cause,
                                )
                            false
                        }
                    }
                    else -> clearCartIsolationLockLocked(owner)
                }
            }
        }
    }

    private suspend fun rotateGuestOnLeavingSessionLocked(previousState: UserSessionState) {
        // CRITICAL (P1-01 & P3-01): If an earlier account's unisolated guest cart or unreadable
        // journal is awaiting recovery, NEVER re-bind it to the leaving user; attempt recovery
        // under its original locked owner first BEFORE Auth sign-out clears the session.
        if (_cartIsolationState.value !is CartIsolationState.Clear) {
            recoverCartIsolationLocked()
            return
        }

        val wasAuthenticated =
            previousState is UserSessionState.Customer ||
                previousState is UserSessionState.Admin ||
                previousState is UserSessionState.VerifyingRole ||
                previousState is UserSessionState.RoleVerificationFailed
        if (!wasAuthenticated) return

        if (previousState is UserSessionState.Customer) {
            // CRITICAL (P1-01 & P2-01): Always park any non-empty active guest session under
            // previousState.cartOwner (NEVER blindly mark ENDED via startNewGuestSession) and start
            // a clean empty guest session atomically. If Room fails and an active guest still
            // exists (or cannot be verified), keep durable CartIsolationState.RecoveryRequired so
            // Guest/other accounts are locked out until Room recovers.
            persistCartIsolationLockLocked(previousState.cartOwner)
            val parkRes =
                cartRepository.parkActiveGuestSessionForAccount(
                    targetOwner = previousState.cartOwner,
                    startFreshGuest = true,
                )
            when (parkRes) {
                is CartOperationResult.Success -> {
                    clearCartIsolationLockLocked(previousState.cartOwner)
                }
                is CartOperationResult.StorageError -> {
                    val activeCheck = lookupActiveGuestOwnerSafely()
                    if (activeCheck is ActiveGuestLookup.Found && activeCheck.guest == null) {
                        // Already parked (active_slot = NULL); safe to create fresh empty guest.
                        cartRepository.startNewGuestSession(clearPreviousItems = false)
                        clearCartIsolationLockLocked(previousState.cartOwner)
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
                    clearCartIsolationLockLocked(previousState.cartOwner)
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

    private fun isCustomerSessionStillValid(expectedUid: String, expectedGen: Long): Boolean {
        if (currentSessionGeneration != expectedGen) return false
        val latest = _sessionState.value
        if (latest !is UserSessionState.Customer || latest.user.uid != expectedUid) return false
        if (authRepository.currentUser()?.uid != expectedUid) return false
        return true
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

    private fun updateCartIsolationState(newState: CartIsolationState) {
        val previous = _cartIsolationState.value
        if (
            newState is CartIsolationState.JournalReadError &&
                previous !is CartIsolationState.JournalReadError
        ) {
            _journalErrorEpochFlow.updateAndGet { it + 1L }
        }
        _cartIsolationState.value = newState
    }

    internal companion object {
        private const val DEFAULT_CUSTOMER_NAME = "Khách hàng"
        private val LOGGER = Logger.getLogger(UserSessionManager::class.java.simpleName)

        internal fun sessionIdentityKey(state: UserSessionState): String =
            when (state) {
                UserSessionState.Initializing -> "init"
                UserSessionState.Guest -> "guest"
                is UserSessionState.VerifyingRole -> "verifying:${state.user.uid}"
                is UserSessionState.RoleVerificationFailed -> "failed:${state.user.uid}"
                is UserSessionState.Customer -> "customer:${state.user.uid}"
                is UserSessionState.Admin -> "admin:${state.user.uid}"
            }

        private fun restorePersistedCartIsolationState(
            lockStore: CartIsolationLockStore
        ): CartIsolationState =
            when (val readResult = lockStore.readPendingOwnerKey()) {
                CartIsolationLockReadResult.Missing -> CartIsolationState.Clear
                is CartIsolationLockReadResult.ReadError ->
                    CartIsolationState.JournalReadError(cause = readResult.cause)
                is CartIsolationLockReadResult.Present -> {
                    val parsedAccount =
                        runCatching {
                                CartOwner.fromStorageKey(readResult.ownerKey) as? CartOwner.Account
                            }
                            .getOrNull()
                    if (parsedAccount != null) {
                        CartIsolationState.RecoveryRequired(ownerToIsolate = parsedAccount)
                    } else {
                        // Fail-closed (P3-01): NEVER clear a malformed journal key or silently
                        // transition to Clear when ownership of an ACTIVE cart is unverified.
                        CartIsolationState.JournalReadError(
                            cause =
                                IllegalStateException(
                                    "Malformed persisted cart isolation owner key"
                                )
                        )
                    }
                }
            }
    }
}
