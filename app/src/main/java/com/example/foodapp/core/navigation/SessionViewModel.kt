package com.example.foodapp.core.navigation

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.foodapp.R
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.SessionEvent
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.repository.OrderRepository
import com.example.foodapp.domain.session.CartIsolationState
import com.example.foodapp.domain.session.UserSessionManager
import com.example.foodapp.domain.usecase.ObserveOrderNotificationsUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class CartIsolationRecoveryUiState(
    val isolationState: CartIsolationState = CartIsolationState.Clear,
    val isInProgress: Boolean = false,
    @param:StringRes val errorMessageResId: Int? = null,
    val dialogContextKey: String? = null,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class SessionViewModel
private constructor(
    private val userSessionManager: UserSessionManager,
    private val orderRepository: OrderRepository?,
    private val observeOrderNotificationsUseCase: ObserveOrderNotificationsUseCase?,
    @Suppress("UNUSED_PARAMETER") unused: Unit,
) : ViewModel() {

    @Inject
    constructor(
        userSessionManager: UserSessionManager,
        orderRepository: OrderRepository,
        observeOrderNotificationsUseCase: ObserveOrderNotificationsUseCase,
    ) : this(
        userSessionManager = userSessionManager,
        orderRepository = orderRepository,
        observeOrderNotificationsUseCase = observeOrderNotificationsUseCase,
        unused = Unit,
    )

    internal constructor(
        userSessionManager: UserSessionManager
    ) : this(
        userSessionManager = userSessionManager,
        orderRepository = null,
        observeOrderNotificationsUseCase = null,
        unused = Unit,
    )

    val sessionState: StateFlow<UserSessionState> = userSessionManager.sessionState
    val sessionGeneration: StateFlow<Long> = userSessionManager.sessionGenerationFlow
    val cartIsolationState: StateFlow<CartIsolationState> = userSessionManager.cartIsolationState
    val sessionEvents: SharedFlow<SessionEvent> = userSessionManager.sessionEvents

    val unreadNotificationCount: StateFlow<Int> =
        (observeOrderNotificationsUseCase?.observe()
                ?: flowOf(DataStreamState.Success(emptyList())))
            .map { state ->
                when (state) {
                    is DataStreamState.Success -> state.data.count { !it.isRead }
                    else -> 0
                }
            }
            .distinctUntilChanged()
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000L),
                initialValue = 0,
            )

    val activePendingCheckoutOrderId: StateFlow<String?> =
        userSessionManager.sessionState
            .map { (it as? UserSessionState.Customer)?.user?.uid }
            .distinctUntilChanged()
            .flatMapLatest { uid ->
                if (uid == null || orderRepository == null) {
                    flowOf(null)
                } else {
                    orderRepository.observeActivePendingCheckout(uid).map { it?.orderId }
                }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000L),
                initialValue = null,
            )

    private val isBusy = AtomicBoolean(false)
    private val _isActionInProgress = MutableStateFlow(false)
    val isActionInProgress: StateFlow<Boolean> = _isActionInProgress.asStateFlow()

    private val _isCartRecoveryInProgress = MutableStateFlow(false)
    private val _cartRecoveryErrorResId = MutableStateFlow<Int?>(null)

    val cartRecoveryUiState: StateFlow<CartIsolationRecoveryUiState> =
        combine(
                combine(
                    userSessionManager.sessionState,
                    userSessionManager.cartIsolationState,
                    userSessionManager.sessionGenerationFlow,
                    userSessionManager.journalErrorEpochFlow,
                ) { session, isolationState, sessionGen, journalEpoch ->
                    val dialogContextKey =
                        if (isolationState is CartIsolationState.JournalReadError) {
                            buildCartRecoveryDialogContextKey(
                                sessionIdentity = UserSessionManager.sessionIdentityKey(session),
                                sessionGeneration = sessionGen,
                                journalErrorEpoch = journalEpoch,
                            )
                        } else {
                            null
                        }
                    isolationState to dialogContextKey
                },
                _isCartRecoveryInProgress,
                _cartRecoveryErrorResId,
            ) { (isolationState, dialogContextKey), inProgress, errorResId ->
                CartIsolationRecoveryUiState(
                    isolationState = isolationState,
                    isInProgress = inProgress,
                    errorMessageResId =
                        if (isolationState is CartIsolationState.JournalReadError) errorResId
                        else null,
                    dialogContextKey = dialogContextKey,
                )
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.Eagerly,
                initialValue =
                    CartIsolationRecoveryUiState(
                        isolationState = userSessionManager.cartIsolationState.value,
                        dialogContextKey =
                            if (
                                userSessionManager.cartIsolationState.value
                                    is CartIsolationState.JournalReadError
                            ) {
                                buildCartRecoveryDialogContextKey(
                                    sessionIdentity =
                                        UserSessionManager.sessionIdentityKey(
                                            userSessionManager.sessionState.value
                                        ),
                                    sessionGeneration = userSessionManager.currentSessionGeneration,
                                    journalErrorEpoch = userSessionManager.currentJournalErrorEpoch,
                                )
                            } else {
                                null
                            },
                    ),
            )

    init {
        // Clear stale recovery feedback whenever the active session, generation, or lock changes.
        viewModelScope.launch {
            combine(
                    userSessionManager.sessionState.map(UserSessionManager::sessionIdentityKey),
                    userSessionManager.sessionGenerationFlow,
                    userSessionManager.cartIsolationState.map { it::class },
                    userSessionManager.journalErrorEpochFlow,
                ) { sessionKey, gen, lockClass, epoch ->
                    listOf(sessionKey, gen, lockClass, epoch)
                }
                .distinctUntilChanged()
                .collect { _cartRecoveryErrorResId.value = null }
        }
    }

    fun retryRoleVerification() {
        launchSerialized { userSessionManager.retryRoleVerification() }
    }

    fun signOut() {
        launchSerialized { userSessionManager.signOut() }
    }

    fun retryGuestCartMerge(acceptPriceChanges: Boolean) {
        launchSerialized {
            userSessionManager.retryGuestCartMerge(acceptPriceChanges = acceptPriceChanges)
        }
    }

    fun discardPendingGuestCart(guestSessionId: String) {
        if (guestSessionId.isBlank()) return
        val current = sessionState.value as? UserSessionState.Customer ?: return
        val expectedUid = current.user.uid
        val expectedGen = userSessionManager.currentSessionGeneration
        launchSerialized {
            userSessionManager.discardPendingGuestCart(
                guestSessionId = guestSessionId,
                expectedUid = expectedUid,
                expectedGeneration = expectedGen,
            )
        }
    }

    fun dismissMergeNotice() {
        userSessionManager.dismissMergeNotice()
    }

    /**
     * Non-destructive recovery attempt for [CartIsolationState.JournalReadError] or
     * [CartIsolationState.RecoveryRequired]. Never clears or deletes unverified guest items.
     */
    fun retryCartIsolationRecovery() {
        val expectedGen = userSessionManager.currentSessionGeneration
        launchSerialized {
            _isCartRecoveryInProgress.value = true
            _cartRecoveryErrorResId.value = null
            try {
                val recovered = userSessionManager.attemptCartIsolationRecovery()
                if (
                    !recovered &&
                        userSessionManager.currentSessionGeneration == expectedGen &&
                        userSessionManager.cartIsolationState.value is
                            CartIsolationState.JournalReadError
                ) {
                    _cartRecoveryErrorResId.value = R.string.cart_journal_retry_failed
                }
            } finally {
                _isCartRecoveryInProgress.value = false
            }
        }
    }

    /**
     * Destructive quarantine/reset of an unreadable cart-isolation journal and unverified ACTIVE
     * guest cart, invoked ONLY after explicit user confirmation in the UI dialog. Preserves all
     * Account and `PENDING_MERGE` carts.
     */
    fun resetUnreadableCartIsolationLock(expectedContextKey: String? = null) {
        val parsedTarget =
            if (expectedContextKey != null) {
                parseCartRecoveryDialogContextKey(expectedContextKey) ?: return
            } else {
                CartRecoveryDialogTarget(
                    sessionIdentity = UserSessionManager.sessionIdentityKey(sessionState.value),
                    sessionGeneration = userSessionManager.currentSessionGeneration,
                    journalErrorEpoch = userSessionManager.currentJournalErrorEpoch,
                )
            }
        launchSerialized {
            _isCartRecoveryInProgress.value = true
            _cartRecoveryErrorResId.value = null
            try {
                if (
                    !isResetTargetStillActive(parsedTarget) ||
                        userSessionManager.cartIsolationState.value !is
                            CartIsolationState.JournalReadError
                ) {
                    return@launchSerialized
                }
                val resetOk =
                    userSessionManager.resetUnreadableCartIsolationLock(
                        expectedSessionIdentity = parsedTarget.sessionIdentity,
                        expectedGeneration = parsedTarget.sessionGeneration,
                        expectedJournalEpoch = parsedTarget.journalErrorEpoch,
                    )
                if (
                    !resetOk &&
                        isResetTargetStillActive(parsedTarget) &&
                        userSessionManager.cartIsolationState.value is
                            CartIsolationState.JournalReadError
                ) {
                    _cartRecoveryErrorResId.value = R.string.cart_journal_reset_failed
                }
            } finally {
                _isCartRecoveryInProgress.value = false
            }
        }
    }

    private fun isResetTargetStillActive(target: CartRecoveryDialogTarget): Boolean =
        UserSessionManager.sessionIdentityKey(userSessionManager.sessionState.value) ==
            target.sessionIdentity &&
            userSessionManager.currentSessionGeneration == target.sessionGeneration &&
            userSessionManager.currentJournalErrorEpoch == target.journalErrorEpoch

    private data class CartRecoveryDialogTarget(
        val sessionIdentity: String,
        val sessionGeneration: Long,
        val journalErrorEpoch: Long,
    )

    private fun buildCartRecoveryDialogContextKey(
        sessionIdentity: String,
        sessionGeneration: Long,
        journalErrorEpoch: Long,
    ): String = "$sessionIdentity|$sessionGeneration|$journalErrorEpoch"

    private fun parseCartRecoveryDialogContextKey(key: String): CartRecoveryDialogTarget? {
        val parts = key.split('|')
        if (parts.size != 3) return null
        val identity = parts[0].takeIf { it.isNotBlank() } ?: return null
        val gen = parts[1].toLongOrNull() ?: return null
        val epoch = parts[2].toLongOrNull() ?: return null
        return CartRecoveryDialogTarget(identity, gen, epoch)
    }

    fun dismissCartRecoveryError() {
        _cartRecoveryErrorResId.value = null
    }

    private fun launchSerialized(block: suspend () -> Unit) {
        if (!isBusy.compareAndSet(false, true)) return
        _isActionInProgress.value = true
        viewModelScope.launch {
            try {
                block()
            } finally {
                isBusy.set(false)
                _isActionInProgress.value = false
            }
        }
    }

    private fun sessionIdentityKey(state: UserSessionState): String =
        when (state) {
            UserSessionState.Initializing -> "init"
            UserSessionState.Guest -> "guest"
            is UserSessionState.VerifyingRole -> "verifying:${state.user.uid}"
            is UserSessionState.RoleVerificationFailed -> "failed:${state.user.uid}"
            is UserSessionState.Customer -> "customer:${state.user.uid}"
            is UserSessionState.Admin -> "admin:${state.user.uid}"
        }
}
