package com.example.foodapp.domain.usecase

import com.example.foodapp.di.ApplicationScope
import com.example.foodapp.domain.model.CartItem
import com.example.foodapp.domain.model.CartOwner
import com.example.foodapp.domain.model.CartTotalResult
import com.example.foodapp.domain.model.GuestCartMergeStatus
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.repository.CartRepository
import com.example.foodapp.domain.session.CartIsolationState
import com.example.foodapp.domain.session.SessionStateProvider
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.logging.Level
import java.util.logging.Logger
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface ActiveGuestCartState {
    val activeOwner: CartOwner?
    val badgeQuantity: Int

    data class Loading(override val activeOwner: CartOwner? = null) : ActiveGuestCartState {
        override val badgeQuantity: Int = 0
    }

    data class Ready(
        override val activeOwner: CartOwner?,
        val items: List<CartItem>,
        val totalQuantity: Int,
        val subtotalVnd: Long,
        val hasCalculationError: Boolean,
    ) : ActiveGuestCartState {
        override val badgeQuantity: Int
            get() = totalQuantity.coerceAtLeast(0)
    }

    data class ReadError(val cause: Throwable, override val activeOwner: CartOwner? = null) :
        ActiveGuestCartState {
        override val badgeQuantity: Int = 0
    }
}

sealed interface LiveCartOwnerResolution {
    data class Guest(val owner: CartOwner.Guest?) : LiveCartOwnerResolution

    data class Account(val owner: CartOwner.Account) : LiveCartOwnerResolution

    data object Unavailable : LiveCartOwnerResolution

    fun toCartOwnerOrNull(): CartOwner? =
        when (this) {
            is Guest -> owner
            is Account -> owner
            Unavailable -> null
        }
}

object CartBadgeFormatter {
    const val MAX_EXACT_DISPLAY: Int = 99

    fun formatBadgeText(totalQuantity: Int): String? =
        when {
            totalQuantity <= 0 -> null
            totalQuantity > MAX_EXACT_DISPLAY -> "99+"
            else -> totalQuantity.toString()
        }
}

/**
 * Single shared reactive source for the active Room cart across Home, FoodDetail, and Cart.
 *
 * Driven by [SessionStateProvider]:
 * - In [UserSessionState.Guest], observes Room's active guest session (`observeActiveGuestOwner()`
 *     + `observeCart(guestOwner)`).
 * - In verified [UserSessionState.Customer] (once any guest cart merge completes), observes the
 *   customer's UID-scoped cart (`CartOwner.Account(uid)`).
 * - During [UserSessionState.Initializing], [UserSessionState.VerifyingRole],
 *   [UserSessionState.RoleVerificationFailed], [UserSessionState.Admin], or active
 *   [GuestCartMergeStatus.Merging], emits [ActiveGuestCartState.Loading] (`activeOwner = null`,
 *   badge `0`) so stale items/badges/drafts never leak across sessions.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class ObserveActiveGuestCartUseCase
internal constructor(
    private val cartRepository: CartRepository,
    private val calculateCartTotalUseCase: CalculateCartTotalUseCase,
    @param:ApplicationScope private val applicationScope: CoroutineScope,
    stopTimeoutMillis: Long,
    private val sessionStateProvider: SessionStateProvider = StaticGuestSessionStateProvider,
) {
    @Inject
    constructor(
        cartRepository: CartRepository,
        calculateCartTotalUseCase: CalculateCartTotalUseCase,
        @ApplicationScope applicationScope: CoroutineScope,
        sessionStateProvider: SessionStateProvider,
    ) : this(
        cartRepository = cartRepository,
        calculateCartTotalUseCase = calculateCartTotalUseCase,
        applicationScope = applicationScope,
        stopTimeoutMillis = DEFAULT_STOP_TIMEOUT_MILLIS,
        sessionStateProvider = sessionStateProvider,
    )

    internal constructor(
        cartRepository: CartRepository,
        calculateCartTotalUseCase: CalculateCartTotalUseCase,
        applicationScope: CoroutineScope,
    ) : this(
        cartRepository = cartRepository,
        calculateCartTotalUseCase = calculateCartTotalUseCase,
        applicationScope = applicationScope,
        stopTimeoutMillis = DEFAULT_STOP_TIMEOUT_MILLIS,
        sessionStateProvider = StaticGuestSessionStateProvider,
    )

    private sealed interface SessionCartScope {
        data object Guest : SessionCartScope

        data class Account(val owner: CartOwner.Account) : SessionCartScope

        data class RecoveryRequired(val cause: Throwable) : SessionCartScope

        data object Unavailable : SessionCartScope
    }

    private data class SessionTrigger(val triggerSeq: Long, val scope: SessionCartScope)

    private data class TaggedCartState(
        val triggerSeq: Long,
        val scope: SessionCartScope,
        val state: ActiveGuestCartState,
    )

    private class OwnerVerificationReadFailedException(val causeError: Throwable) :
        CancellationException()

    val sessionState: StateFlow<UserSessionState>
        get() = sessionStateProvider.sessionState

    val sessionGenerationFlow: StateFlow<Long>
        get() = sessionStateProvider.sessionGenerationFlow

    val cartIsolationState: StateFlow<CartIsolationState>
        get() = sessionStateProvider.cartIsolationState

    private val sessionTriggerFlow =
        MutableStateFlow(
            SessionTrigger(
                triggerSeq = 0L,
                scope =
                    toCartScope(
                        sessionStateProvider.sessionState.value,
                        sessionStateProvider.cartIsolationState.value,
                    ),
            )
        )

    init {
        if (sessionStateProvider !== StaticGuestSessionStateProvider) {
            applicationScope.launch {
                combine(
                        sessionStateProvider.sessionState,
                        sessionStateProvider.cartIsolationState,
                        ::toCartScope,
                    )
                    .distinctUntilChanged()
                    .collect { scope ->
                        sessionTriggerFlow.update { current ->
                            if (current.scope == scope) current else current.copy(scope = scope)
                        }
                    }
            }
        }
    }

    private val taggedCartState: StateFlow<TaggedCartState> =
        createTaggedCartStateFlow(sessionTriggerFlow)
            .stateInResettingOnStop(
                scope = applicationScope,
                stopTimeoutMillis = stopTimeoutMillis,
                initialValue =
                    TaggedCartState(
                        triggerSeq = INITIAL_UNSTARTED_SEQ,
                        scope = SessionCartScope.Unavailable,
                        state = ActiveGuestCartState.Loading(activeOwner = null),
                    ),
            )

    val cartState: StateFlow<ActiveGuestCartState> = MappedStateFlow(taggedCartState) { it.state }

    fun retry() {
        if (sessionStateProvider.cartIsolationState.value !is CartIsolationState.Clear) {
            applicationScope.launch {
                sessionStateProvider.attemptCartIsolationRecovery()
                sessionTriggerFlow.update { current ->
                    current.copy(
                        triggerSeq = current.triggerSeq + 1L,
                        scope =
                            toCartScope(
                                sessionStateProvider.sessionState.value,
                                sessionStateProvider.cartIsolationState.value,
                            ),
                    )
                }
            }
            return
        }
        sessionTriggerFlow.update { current ->
            current.copy(
                triggerSeq = current.triggerSeq + 1L,
                scope =
                    toCartScope(
                        sessionStateProvider.sessionState.value,
                        sessionStateProvider.cartIsolationState.value,
                    ),
            )
        }
    }

    fun isOwnerCurrentlyAllowed(expectedOwner: CartOwner?): Boolean {
        val currentScope =
            toCartScope(
                sessionStateProvider.sessionState.value,
                sessionStateProvider.cartIsolationState.value,
            )
        return when (currentScope) {
            SessionCartScope.Guest -> expectedOwner == null || expectedOwner is CartOwner.Guest
            is SessionCartScope.Account -> expectedOwner == currentScope.owner
            is SessionCartScope.RecoveryRequired,
            SessionCartScope.Unavailable -> false
        }
    }

    suspend fun resolveCurrentLiveCartOwner(
        guestOwnerReader: CartRepository = cartRepository
    ): LiveCartOwnerResolution {
        return when (
            val currentScope =
                toCartScope(
                    sessionStateProvider.sessionState.value,
                    sessionStateProvider.cartIsolationState.value,
                )
        ) {
            SessionCartScope.Guest ->
                LiveCartOwnerResolution.Guest(guestOwnerReader.getActiveGuestOwner())
            is SessionCartScope.Account -> LiveCartOwnerResolution.Account(currentScope.owner)
            is SessionCartScope.RecoveryRequired,
            SessionCartScope.Unavailable -> LiveCartOwnerResolution.Unavailable
        }
    }

    /**
     * Subscribes to the shared [cartState] while verifying the live active cart owner on collection
     * start, on every session scope transition, and on every explicit [retry] trigger.
     */
    fun observeCartStateVerifiedOnStart(): Flow<ActiveGuestCartState> = channelFlow {
        send(ActiveGuestCartState.Loading(activeOwner = null))
        val taggedUpdates = MutableStateFlow<TaggedCartState?>(null)
        val bridgeJob = launch {
            taggedCartState.collect { tagged -> taggedUpdates.value = tagged }
        }
        var isFirstEmission = true
        try {
            sessionTriggerFlow.collectLatest { (triggerSeq, scope) ->
                if (isFirstEmission) {
                    isFirstEmission = false
                } else {
                    send(ActiveGuestCartState.Loading(activeOwner = null))
                }

                if (scope is SessionCartScope.Unavailable) {
                    return@collectLatest
                }
                if (scope is SessionCartScope.RecoveryRequired) {
                    send(ActiveGuestCartState.ReadError(cause = scope.cause))
                    return@collectLatest
                }

                val ownerAtStart: CartOwner? =
                    when (scope) {
                        SessionCartScope.Guest ->
                            try {
                                cartRepository.getActiveGuestOwner()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                LOGGER.log(
                                    Level.WARNING,
                                    "Failed to verify active guest owner on cart resubscription",
                                    e,
                                )
                                send(ActiveGuestCartState.ReadError(cause = e))
                                return@collectLatest
                            }
                        is SessionCartScope.Account -> scope.owner
                        is SessionCartScope.RecoveryRequired,
                        SessionCartScope.Unavailable -> return@collectLatest
                    }

                var syncedWithLiveOwner = false
                try {
                    taggedUpdates.filterNotNull().collect { tagged ->
                        if (tagged.triggerSeq < triggerSeq || tagged.scope != scope) {
                            return@collect
                        }
                        val state = tagged.state
                        if (!syncedWithLiveOwner) {
                            val stateOwner = state.activeOwner
                            val matchesStartOwner =
                                when (state) {
                                    is ActiveGuestCartState.Ready -> stateOwner == ownerAtStart
                                    is ActiveGuestCartState.Loading ->
                                        stateOwner == null || stateOwner == ownerAtStart
                                    is ActiveGuestCartState.ReadError -> true
                                }
                            if (!matchesStartOwner) {
                                val latestOwner: CartOwner? =
                                    when (scope) {
                                        SessionCartScope.Guest ->
                                            try {
                                                cartRepository.getActiveGuestOwner()
                                            } catch (e: CancellationException) {
                                                throw e
                                            } catch (e: Exception) {
                                                LOGGER.log(
                                                    Level.WARNING,
                                                    "Failed to re-verify active guest owner during cart sync",
                                                    e,
                                                )
                                                throw OwnerVerificationReadFailedException(e)
                                            }
                                        is SessionCartScope.Account -> scope.owner
                                        is SessionCartScope.RecoveryRequired,
                                        SessionCartScope.Unavailable -> null
                                    }
                                if (stateOwner != latestOwner) {
                                    return@collect
                                }
                            }
                            if (
                                state is ActiveGuestCartState.Ready ||
                                    state is ActiveGuestCartState.ReadError ||
                                    (state is ActiveGuestCartState.Loading &&
                                        ownerAtStart != null &&
                                        stateOwner == ownerAtStart)
                            ) {
                                syncedWithLiveOwner = true
                            }
                        }
                        send(state)
                    }
                } catch (failed: OwnerVerificationReadFailedException) {
                    send(ActiveGuestCartState.ReadError(cause = failed.causeError))
                }
            }
        } finally {
            bridgeJob.cancel()
        }
    }

    internal fun createCartStateFlow(trigger: Flow<Long>): Flow<ActiveGuestCartState> =
        createTaggedCartStateFlow(
                trigger.map { seq ->
                    SessionTrigger(
                        seq,
                        toCartScope(
                            sessionStateProvider.sessionState.value,
                            sessionStateProvider.cartIsolationState.value,
                        ),
                    )
                }
            )
            .map { it.state }

    private fun createTaggedCartStateFlow(trigger: Flow<SessionTrigger>): Flow<TaggedCartState> =
        trigger.flatMapLatest { (triggerSeq, scope) ->
            val stateFlow: Flow<ActiveGuestCartState> =
                when (scope) {
                    SessionCartScope.Unavailable ->
                        flowOf(ActiveGuestCartState.Loading(activeOwner = null))
                    is SessionCartScope.RecoveryRequired ->
                        flowOf(ActiveGuestCartState.ReadError(cause = scope.cause))
                    SessionCartScope.Guest ->
                        cartRepository
                            .observeActiveGuestOwner()
                            .flatMapLatest { owner ->
                                if (owner == null) {
                                    flowOf(
                                        ActiveGuestCartState.Ready(
                                            activeOwner = null,
                                            items = emptyList(),
                                            totalQuantity = 0,
                                            subtotalVnd = 0L,
                                            hasCalculationError = false,
                                        )
                                    )
                                } else {
                                    cartRepository
                                        .observeCart(owner)
                                        .map { items -> buildReadyState(owner, items) }
                                        .onStart {
                                            emit(ActiveGuestCartState.Loading(activeOwner = owner))
                                        }
                                }
                            }
                            .onStart { emit(ActiveGuestCartState.Loading(activeOwner = null)) }
                            .catch { error ->
                                if (error is CancellationException) throw error
                                LOGGER.log(
                                    Level.WARNING,
                                    "Failed to observe active guest cart from Room",
                                    error,
                                )
                                emit(ActiveGuestCartState.ReadError(cause = error))
                            }
                    is SessionCartScope.Account ->
                        cartRepository
                            .observeCart(scope.owner)
                            .map { items -> buildReadyState(scope.owner, items) }
                            .onStart {
                                emit(ActiveGuestCartState.Loading(activeOwner = scope.owner))
                            }
                            .catch { error ->
                                if (error is CancellationException) throw error
                                LOGGER.log(
                                    Level.WARNING,
                                    "Failed to observe account cart from Room",
                                    error,
                                )
                                emit(
                                    ActiveGuestCartState.ReadError(
                                        cause = error,
                                        activeOwner = scope.owner,
                                    )
                                )
                            }
                }
            stateFlow.map { state ->
                TaggedCartState(triggerSeq = triggerSeq, scope = scope, state = state)
            }
        }

    private fun buildReadyState(owner: CartOwner, items: List<CartItem>): ActiveGuestCartState {
        return when (val totalResult = calculateCartTotalUseCase(items)) {
            is CartTotalResult.Success ->
                ActiveGuestCartState.Ready(
                    activeOwner = owner,
                    items = items,
                    totalQuantity = totalResult.summary.totalQuantity,
                    subtotalVnd = totalResult.summary.subtotalVnd,
                    hasCalculationError = false,
                )

            is CartTotalResult.Overflow,
            is CartTotalResult.InvalidItem -> {
                val safeBadgeCount =
                    items
                        .fold(0L) { acc, item ->
                            (acc + item.quantity.coerceAtLeast(0).toLong()).coerceAtMost(
                                Int.MAX_VALUE.toLong()
                            )
                        }
                        .toInt()
                ActiveGuestCartState.Ready(
                    activeOwner = owner,
                    items = items,
                    totalQuantity = safeBadgeCount,
                    subtotalVnd = 0L,
                    hasCalculationError = true,
                )
            }
        }
    }

    private fun toCartScope(
        session: UserSessionState,
        isolationState: CartIsolationState,
    ): SessionCartScope =
        when (session) {
            UserSessionState.Guest ->
                when (isolationState) {
                    CartIsolationState.Clear -> SessionCartScope.Guest
                    is CartIsolationState.RecoveryRequired ->
                        SessionCartScope.RecoveryRequired(
                            cause =
                                isolationState.cause
                                    ?: IllegalStateException("Cart isolation recovery required")
                        )
                    is CartIsolationState.JournalReadError ->
                        SessionCartScope.RecoveryRequired(cause = isolationState.cause)
                }
            is UserSessionState.Customer ->
                if (session.mergeStatus is GuestCartMergeStatus.Merging) {
                    SessionCartScope.Unavailable
                } else {
                    SessionCartScope.Account(session.cartOwner)
                }
            UserSessionState.Initializing,
            is UserSessionState.VerifyingRole,
            is UserSessionState.RoleVerificationFailed,
            is UserSessionState.Admin -> SessionCartScope.Unavailable
        }

    internal companion object {
        const val DEFAULT_STOP_TIMEOUT_MILLIS = 5_000L
        private const val INITIAL_UNSTARTED_SEQ = -1L
        val LOGGER: Logger = Logger.getLogger(ObserveActiveGuestCartUseCase::class.java.simpleName)
    }
}

private object StaticGuestSessionStateProvider : SessionStateProvider {
    override val sessionState: StateFlow<UserSessionState> =
        MutableStateFlow<UserSessionState>(UserSessionState.Guest)
}

@OptIn(ExperimentalForInheritanceCoroutinesApi::class)
private class MappedStateFlow<T, R>(
    private val source: StateFlow<T>,
    private val transform: (T) -> R,
) : StateFlow<R> {
    override val value: R
        get() = transform(source.value)

    override val replayCache: List<R>
        get() = listOf(value)

    override suspend fun collect(collector: FlowCollector<R>): Nothing {
        var hasEmitted = false
        var lastValue: Any? = null
        source.collect { item ->
            val mapped = transform(item)
            if (!hasEmitted || mapped != lastValue) {
                hasEmitted = true
                lastValue = mapped
                collector.emit(mapped)
            }
        }
    }
}

/**
 * Converts a cold [Flow] into a hot [StateFlow] that synchronously resets its exposed value to
 * [resetValue] whenever its active collector count drops to zero OR a new collector subscribes
 * after a zero-collector gap. Upstream collection is stopped after [stopTimeoutMillis] without
 * collectors, and a fresh upstream collection session starts on resubscription so stale
 * previous-session state can never be replayed even when returning before [stopTimeoutMillis].
 */
internal fun <T> Flow<T>.stateInResettingOnStop(
    scope: CoroutineScope,
    stopTimeoutMillis: Long,
    initialValue: T,
    resetValue: T = initialValue,
): StateFlow<T> =
    ResettingOnUnsubscribeStateFlow(
        upstream = this,
        scope = scope,
        stopTimeoutMillis = stopTimeoutMillis,
        initialValue = initialValue,
        resetValue = resetValue,
    )

@OptIn(ExperimentalForInheritanceCoroutinesApi::class)
private class ResettingOnUnsubscribeStateFlow<T>(
    private val upstream: Flow<T>,
    scope: CoroutineScope,
    private val stopTimeoutMillis: Long,
    initialValue: T,
    private val resetValue: T,
) : StateFlow<T> {
    private val backing = MutableStateFlow(initialValue)
    private val activeCollectors = AtomicInteger(0)
    private val sessionGeneration = AtomicLong(0L)
    private val lifecycleEvents = MutableStateFlow(0L)

    override val value: T
        get() = if (activeCollectors.get() > 0) backing.value else resetValue

    override val replayCache: List<T>
        get() = listOf(value)

    init {
        scope.launch {
            var upstreamJob: Job? = null
            var stopJob: Job? = null
            var runningGen = -1L
            lifecycleEvents.collect {
                val hasCollectors = activeCollectors.get() > 0
                if (hasCollectors) {
                    stopJob?.cancel()
                    stopJob = null
                    val targetGen = sessionGeneration.get()
                    if (
                        upstreamJob == null ||
                            upstreamJob?.isActive != true ||
                            runningGen != targetGen
                    ) {
                        upstreamJob?.cancel()
                        runningGen = targetGen
                        upstreamJob = launch {
                            upstream.collect { emitted ->
                                if (
                                    activeCollectors.get() > 0 &&
                                        sessionGeneration.get() == targetGen
                                ) {
                                    backing.value = emitted
                                }
                            }
                        }
                    }
                } else {
                    backing.value = resetValue
                    stopJob?.cancel()
                    if (stopTimeoutMillis > 0L) {
                        stopJob = launch {
                            delay(stopTimeoutMillis)
                            if (activeCollectors.get() == 0) {
                                upstreamJob?.cancel()
                                upstreamJob = null
                                runningGen = -1L
                                backing.value = resetValue
                            }
                        }
                    } else {
                        upstreamJob?.cancel()
                        upstreamJob = null
                        runningGen = -1L
                    }
                }
            }
        }
    }

    override suspend fun collect(collector: FlowCollector<T>): Nothing {
        val newCount = activeCollectors.incrementAndGet()
        if (newCount == 1) {
            sessionGeneration.incrementAndGet()
            backing.value = resetValue
            lifecycleEvents.update { it + 1L }
        }
        try {
            backing.collect(collector)
        } finally {
            val remaining = activeCollectors.decrementAndGet()
            if (remaining == 0) {
                backing.value = resetValue
                lifecycleEvents.update { it + 1L }
            }
        }
    }
}
