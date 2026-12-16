package com.example.foodapp.domain.usecase

import com.example.foodapp.di.ApplicationScope
import com.example.foodapp.domain.model.CartItem
import com.example.foodapp.domain.model.CartOwner
import com.example.foodapp.domain.model.CartTotalResult
import com.example.foodapp.domain.repository.CartRepository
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
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface ActiveGuestCartState {
    val activeOwner: CartOwner.Guest?
    val badgeQuantity: Int

    data class Loading(override val activeOwner: CartOwner.Guest? = null) : ActiveGuestCartState {
        override val badgeQuantity: Int = 0
    }

    data class Ready(
        override val activeOwner: CartOwner.Guest?,
        val items: List<CartItem>,
        val totalQuantity: Int,
        val subtotalVnd: Long,
        val hasCalculationError: Boolean,
    ) : ActiveGuestCartState {
        override val badgeQuantity: Int
            get() = totalQuantity.coerceAtLeast(0)
    }

    data class ReadError(val cause: Throwable, override val activeOwner: CartOwner.Guest? = null) :
        ActiveGuestCartState {
        override val badgeQuantity: Int = 0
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
 * Single shared reactive source for the active guest cart across Home, FoodDetail, and Cart.
 *
 * Uses `observeActiveGuestOwner()` + `flatMapLatest { observeCart(owner) }` backed by a single
 * shared Room subscription. Whenever the active guest session changes, the old owner's stream is
 * cancelled immediately and a `Loading(newOwner)` state (with badge 0 and empty items) is emitted
 * before the new owner's rows arrive so stale data from a previous guest session never leaks.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class ObserveActiveGuestCartUseCase
internal constructor(
    private val cartRepository: CartRepository,
    private val calculateCartTotalUseCase: CalculateCartTotalUseCase,
    @param:ApplicationScope private val applicationScope: CoroutineScope,
    stopTimeoutMillis: Long,
) {
    @Inject
    constructor(
        cartRepository: CartRepository,
        calculateCartTotalUseCase: CalculateCartTotalUseCase,
        @ApplicationScope applicationScope: CoroutineScope,
    ) : this(
        cartRepository = cartRepository,
        calculateCartTotalUseCase = calculateCartTotalUseCase,
        applicationScope = applicationScope,
        stopTimeoutMillis = DEFAULT_STOP_TIMEOUT_MILLIS,
    )

    private data class TaggedCartState(val triggerSeq: Long, val state: ActiveGuestCartState)

    private class OwnerVerificationReadFailedException(val causeError: Throwable) :
        CancellationException()

    private val retryTrigger = MutableStateFlow(0L)

    private val taggedCartState: StateFlow<TaggedCartState> =
        createTaggedCartStateFlow(retryTrigger)
            .stateInResettingOnStop(
                scope = applicationScope,
                stopTimeoutMillis = stopTimeoutMillis,
                initialValue =
                    TaggedCartState(
                        triggerSeq = INITIAL_UNSTARTED_SEQ,
                        state = ActiveGuestCartState.Loading(activeOwner = null),
                    ),
            )

    val cartState: StateFlow<ActiveGuestCartState> = MappedStateFlow(taggedCartState) { it.state }

    fun retry() {
        retryTrigger.update { it + 1L }
    }

    /**
     * Subscribes to the shared [cartState] while verifying the live active guest owner from
     * [CartRepository.getActiveGuestOwner] on collection start and on every explicit [retry]
     * trigger. Wrapping the verification pass in [retryTrigger] ensures that even when an initial
     * owner read fails with [ActiveGuestCartState.ReadError], clicking Retry restarts both owner
     * verification and the shared Room cart stream cleanly without duplicating Room listeners. Any
     * stale cached emission from an earlier retry generation or previous guest owner is suppressed
     * so returning collectors only observe safe [ActiveGuestCartState.Loading] followed by the
     * current owner's state.
     */
    fun observeCartStateVerifiedOnStart(): Flow<ActiveGuestCartState> = channelFlow {
        send(ActiveGuestCartState.Loading(activeOwner = null))
        val taggedUpdates = MutableStateFlow<TaggedCartState?>(null)
        val bridgeJob = launch {
            taggedCartState.collect { tagged -> taggedUpdates.value = tagged }
        }
        var isFirstTrigger = true
        try {
            retryTrigger.collectLatest { triggerSeq ->
                if (isFirstTrigger) {
                    isFirstTrigger = false
                } else {
                    send(ActiveGuestCartState.Loading(activeOwner = null))
                }
                val ownerAtStart =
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
                var syncedWithLiveOwner = false
                try {
                    taggedUpdates.filterNotNull().collect { tagged ->
                        if (tagged.triggerSeq < triggerSeq) {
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
                                val latestOwner =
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
        createTaggedCartStateFlow(trigger).map { it.state }

    private fun createTaggedCartStateFlow(trigger: Flow<Long>): Flow<TaggedCartState> =
        trigger.flatMapLatest { triggerSeq ->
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
                            .onStart { emit(ActiveGuestCartState.Loading(activeOwner = owner)) }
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
                .map { state -> TaggedCartState(triggerSeq = triggerSeq, state = state) }
        }

    private fun buildReadyState(
        owner: CartOwner.Guest,
        items: List<CartItem>,
    ): ActiveGuestCartState {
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

    internal companion object {
        const val DEFAULT_STOP_TIMEOUT_MILLIS = 5_000L
        private const val INITIAL_UNSTARTED_SEQ = -1L
        val LOGGER: Logger = Logger.getLogger(ObserveActiveGuestCartUseCase::class.java.simpleName)
    }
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
