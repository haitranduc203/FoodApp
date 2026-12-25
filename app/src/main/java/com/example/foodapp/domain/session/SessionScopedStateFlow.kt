package com.example.foodapp.domain.session

import com.example.foodapp.domain.model.UserSessionState
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn

data class SessionScopedSnapshot<T>(
    val ownerKey: String?,
    val sessionGeneration: Long,
    val value: T,
)

internal class SessionScopedStateHolder<T>(
    val snapshot: StateFlow<SessionScopedSnapshot<T>>,
    val state: StateFlow<T>,
)

internal data class SessionScopeIdentity(val ownerKey: String?, val generation: Long)

private data class TaggedSessionValue<T>(val identity: SessionScopeIdentity, val value: T)

/**
 * Converts a session-owned flow factory into a [SessionScopedStateHolder] exposing both a
 * session-tagged [SessionScopedSnapshot] flow and a plain value [StateFlow] backed by a SINGLE
 * shared upstream `StateFlow` (`SharingStarted.WhileSubscribed(stopTimeoutMillis)`).
 *
 * Guarantees:
 * - On any owner or session-generation switch (including after `WhileSubscribed(stopTimeoutMillis)`
 *   has stopped upstream with zero collectors), [StateFlow.value], [StateFlow.replayCache], and the
 *   very first emission to any new/resumed collector immediately return [safeValueFor] tagged with
 *   the live `(ownerKey, sessionGeneration)` rather than replaying the previous owner's data.
 * - When switching owners while a collector is active and the new owner's async source (DataStore
 *   or Firebase RTDB) is delayed, [onStart] immediately emits [safeValueFor] tagged with the new
 *   identity so stale UI clears at `t = 0`.
 * - Late emissions from a previous owner/generation are dropped before reaching collectors.
 * - Keeps a single `SharingStarted.WhileSubscribed(stopTimeoutMillis)` upstream across both
 *   [SessionScopedStateHolder.snapshot] and [SessionScopedStateHolder.state] so Firebase/DataStore
 *   listeners are never multiplied and stop cleanly in background, while preserving valid
 *   same-owner state across resubscriptions without spurious flicker.
 */
@OptIn(ExperimentalCoroutinesApi::class, ExperimentalForInheritanceCoroutinesApi::class)
internal fun <T> UserSessionManager.sessionScopedStateHolder(
    scope: CoroutineScope,
    stopTimeoutMillis: Long,
    resolveOwnerKey: (UserSessionState) -> String?,
    safeValueFor: (UserSessionState) -> T,
    sourceForOwner: (ownerKey: String) -> Flow<T>,
): SessionScopedStateHolder<T> {
    fun currentLiveIdentity(session: UserSessionState = sessionState.value): SessionScopeIdentity =
        SessionScopeIdentity(
            ownerKey = resolveOwnerKey(session),
            generation = currentSessionGeneration,
        )

    val unboundIdentity = SessionScopeIdentity(ownerKey = null, generation = Long.MIN_VALUE)
    val initialSession = sessionState.value
    val lastCommittedIdentity = AtomicReference<SessionScopeIdentity?>(null)

    val sessionSnapshotFlow: Flow<Pair<UserSessionState, SessionScopeIdentity>> =
        combine(sessionState, sessionGenerationFlow) { session, generation ->
                session to
                    SessionScopeIdentity(
                        ownerKey = resolveOwnerKey(session),
                        generation = generation,
                    )
            }
            .distinctUntilChanged { old, new -> old.second == new.second }

    val taggedUpstream: StateFlow<TaggedSessionValue<T>> =
        sessionSnapshotFlow
            .flatMapLatest { (session, identity) ->
                val ownerKey = identity.ownerKey
                val isSameAsLastCommitted = lastCommittedIdentity.getAndSet(identity) == identity
                if (ownerKey == null) {
                    flowOf(TaggedSessionValue(identity, safeValueFor(session)))
                } else {
                    sourceForOwner(ownerKey)
                        .map { emitted -> TaggedSessionValue(identity, emitted) }
                        .onStart {
                            if (!isSameAsLastCommitted) {
                                emit(TaggedSessionValue(identity, safeValueFor(session)))
                            }
                        }
                }
            }
            .stateIn(
                scope = scope,
                started = SharingStarted.WhileSubscribed(stopTimeoutMillis),
                initialValue = TaggedSessionValue(unboundIdentity, safeValueFor(initialSession)),
            )

    fun projectSnapshot(tagged: TaggedSessionValue<T>): SessionScopedSnapshot<T> {
        val liveSession = sessionState.value
        val liveIdentity = currentLiveIdentity(liveSession)
        val safeOrLiveValue =
            if (liveIdentity.ownerKey != null && tagged.identity == liveIdentity) {
                tagged.value
            } else {
                safeValueFor(liveSession)
            }
        return SessionScopedSnapshot(
            ownerKey = liveIdentity.ownerKey,
            sessionGeneration = liveIdentity.generation,
            value = safeOrLiveValue,
        )
    }

    val snapshotFlow: StateFlow<SessionScopedSnapshot<T>> =
        object : StateFlow<SessionScopedSnapshot<T>> {
            override val value: SessionScopedSnapshot<T>
                get() = projectSnapshot(taggedUpstream.value)

            override val replayCache: List<SessionScopedSnapshot<T>>
                get() = listOf(value)

            override suspend fun collect(
                collector: FlowCollector<SessionScopedSnapshot<T>>
            ): Nothing {
                var hasEmitted = false
                var lastEmitted: SessionScopedSnapshot<T>? = null
                taggedUpstream.collect { tagged ->
                    val projected = projectSnapshot(tagged)
                    if (!hasEmitted || projected != lastEmitted) {
                        hasEmitted = true
                        lastEmitted = projected
                        collector.emit(projected)
                    }
                }
            }
        }

    val valueFlow: StateFlow<T> =
        object : StateFlow<T> {
            override val value: T
                get() = projectSnapshot(taggedUpstream.value).value

            override val replayCache: List<T>
                get() = listOf(value)

            override suspend fun collect(collector: FlowCollector<T>): Nothing {
                var hasEmitted = false
                var lastEmitted: Any? = null
                taggedUpstream.collect { tagged ->
                    val projected = projectSnapshot(tagged).value
                    if (!hasEmitted || projected != lastEmitted) {
                        hasEmitted = true
                        lastEmitted = projected
                        collector.emit(projected)
                    }
                }
            }
        }

    return SessionScopedStateHolder(snapshot = snapshotFlow, state = valueFlow)
}

/**
 * Convenience wrapper around [sessionScopedStateHolder] returning only the session-validated value
 * [StateFlow].
 */
internal fun <T> UserSessionManager.sessionScopedStateIn(
    scope: CoroutineScope,
    stopTimeoutMillis: Long,
    resolveOwnerKey: (UserSessionState) -> String?,
    safeValueFor: (UserSessionState) -> T,
    sourceForOwner: (ownerKey: String) -> Flow<T>,
): StateFlow<T> =
    sessionScopedStateHolder(
            scope = scope,
            stopTimeoutMillis = stopTimeoutMillis,
            resolveOwnerKey = resolveOwnerKey,
            safeValueFor = safeValueFor,
            sourceForOwner = sourceForOwner,
        )
        .state
