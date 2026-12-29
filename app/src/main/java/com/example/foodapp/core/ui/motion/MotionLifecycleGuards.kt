package com.example.foodapp.core.ui.motion

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

/**
 * Identifies the authenticated or guest owner and monotonic session generation for UI transitions.
 * Matches the `(ownerKey, sessionGeneration)` isolation contract established across Tasks 5–9.
 */
data class MotionSessionKey(val ownerKey: String, val sessionGeneration: Long) {
    fun isSameSession(other: MotionSessionKey?): Boolean = other != null && this == other
}

/**
 * Governs whether a UI state transition may animate or must perform an immediate cut.
 *
 * Security / privacy invariant (TC30, TC33): whenever account ownership or session generation
 * changes (e.g. `Customer A -> Customer B`, `Customer -> Guest`, `Admin -> Customer`, or same-UID
 * re-login), transitions MUST resolve to [INSTANT_CUT] so prior-session data is never retained on
 * screen to play an exit animation.
 */
enum class MotionTransitionPlan {
    INSTANT_CUT,
    ANIMATE,
}

fun resolveSessionTransitionPlan(
    previousSession: MotionSessionKey?,
    currentSession: MotionSessionKey,
    motionConfig: FoodAppMotionConfig,
): MotionTransitionPlan {
    if (!motionConfig.isMotionEnabled) return MotionTransitionPlan.INSTANT_CUT
    if (previousSession == null) return MotionTransitionPlan.INSTANT_CUT
    return if (currentSession.isSameSession(previousSession)) {
        MotionTransitionPlan.ANIMATE
    } else {
        MotionTransitionPlan.INSTANT_CUT
    }
}

enum class OneShotMotionDecision {
    /** No event key is present. */
    IDLE,

    /** First arrival of a new event key while motion is enabled; play animation once. */
    PLAY_ONCE,

    /**
     * First arrival of a new event key while motion is disabled; render final state immediately.
     */
    SHOW_FINAL_IMMEDIATELY,

    /**
     * Event key was already consumed before recomposition, rotation, or duplicate data emission.
     */
    ALREADY_CONSUMED,
}

/**
 * Persisted, Bundle-safe slice of one-shot motion state (strictly bounded by
 * [OneShotMotionDefaults.MAX_TRACKED_EVENTS] to prevent unbounded `SavedState` growth).
 */
internal data class OneShotMotionPersistedSnapshot(
    val sessionKey: MotionSessionKey? = null,
    val consumedEventKeys: List<String> = emptyList(),
)

object OneShotMotionDefaults {
    /** Minimum allowed tracked history window per scope/session. */
    const val MIN_TRACKED_EVENTS: Int = 1

    /**
     * Maximum number of recently consumed event keys retained per scope/session.
     *
     * Bounded uniformly across JVM ([OneShotMotionGate]) and Compose ([rememberOneShotMotionState]
     * + [OneShotPersistedSnapshotSaver]) so `SavedState` Bundles stay compact and state restoration
     *   never silently drops keys that were accepted in memory. Legitimate repeat user actions MUST
     *   supply a distinct event ID/nonce (e.g. `"order_123#2"` or a UUID).
     */
    const val MAX_TRACKED_EVENTS: Int = 32

    fun requireValidMaxTrackedEvents(maxTrackedEvents: Int) {
        require(maxTrackedEvents in MIN_TRACKED_EVENTS..MAX_TRACKED_EVENTS) {
            "maxTrackedEvents must be in $MIN_TRACKED_EVENTS..$MAX_TRACKED_EVENTS, was $maxTrackedEvents"
        }
    }
}

/**
 * Pure, immutable state machine shared by BOTH [OneShotMotionGate] (JVM) and
 * [rememberOneShotMotionState] (Compose) so JVM and Compose lifecycles follow identical rules:
 * - Event identity is tracked in a bounded FIFO set (`<= maxTrackedEvents`) per [MotionSessionKey],
 *   blocking duplicate replays including `A -> B -> A` sequences.
 * - Switching [sessionKey] (account change, logout, role revocation, or same-UID re-login with a
 *   new generation) immediately clears all prior-session keys and invalidates active callbacks.
 * - Every `PLAY_ONCE` activation mints a monotonic `playbackToken`; completion callbacks are bound
 *   to `(eventKey, playbackToken, sessionKey)` so late or stale completion callbacks are strict
 *   no-ops and can NEVER overwrite `consumedEventKeys` or re-arm another event.
 */
internal data class OneShotMotionRecord(
    val sessionKey: MotionSessionKey? = null,
    val consumedEventKeys: List<String> = emptyList(),
    val activeEventKey: String? = null,
    val activePlaybackToken: Long = 0L,
    val nextPlaybackToken: Long = 1L,
    val maxTrackedEvents: Int = OneShotMotionDefaults.MAX_TRACKED_EVENTS,
) {
    init {
        OneShotMotionDefaults.requireValidMaxTrackedEvents(maxTrackedEvents)
    }

    val lastConsumedEventKey: String?
        get() = consumedEventKeys.lastOrNull()

    fun scopeForSession(targetSessionKey: MotionSessionKey?): OneShotMotionRecord {
        if (targetSessionKey == sessionKey) return this
        return copy(
            sessionKey = targetSessionKey,
            consumedEventKeys = emptyList(),
            activeEventKey = null,
            activePlaybackToken = 0L,
            nextPlaybackToken = nextPlaybackToken + 1L,
        )
    }

    fun decisionFor(
        eventKey: String?,
        motionConfig: FoodAppMotionConfig,
        targetSessionKey: MotionSessionKey? = sessionKey,
    ): OneShotMotionDecision {
        val scoped = scopeForSession(targetSessionKey)
        val normalized = normalizeEventKey(eventKey) ?: return OneShotMotionDecision.IDLE
        if (scoped.activeEventKey == normalized && motionConfig.isMotionEnabled) {
            return OneShotMotionDecision.PLAY_ONCE
        }
        if (normalized in scoped.consumedEventKeys) {
            return OneShotMotionDecision.ALREADY_CONSUMED
        }
        return if (motionConfig.isMotionEnabled) {
            OneShotMotionDecision.PLAY_ONCE
        } else {
            OneShotMotionDecision.SHOW_FINAL_IMMEDIATELY
        }
    }

    fun boundPlaybackTokenFor(
        eventKey: String?,
        motionConfig: FoodAppMotionConfig,
        targetSessionKey: MotionSessionKey? = sessionKey,
    ): Long {
        val scoped = scopeForSession(targetSessionKey)
        val normalized = normalizeEventKey(eventKey) ?: return 0L
        if (!motionConfig.isMotionEnabled) return 0L
        return when {
            scoped.activeEventKey == normalized -> scoped.activePlaybackToken
            normalized in scoped.consumedEventKeys -> 0L
            else -> scoped.nextPlaybackToken
        }
    }

    fun evaluate(
        eventKey: String?,
        motionConfig: FoodAppMotionConfig,
        targetSessionKey: MotionSessionKey? = sessionKey,
        trackActivePlayback: Boolean = true,
    ): Pair<OneShotMotionDecision, OneShotMotionRecord> {
        val scoped = scopeForSession(targetSessionKey)
        val normalized = normalizeEventKey(eventKey)
        if (normalized == null) {
            return OneShotMotionDecision.IDLE to
                scoped.copy(activeEventKey = null, activePlaybackToken = 0L)
        }
        if (scoped.activeEventKey == normalized) {
            return if (motionConfig.isMotionEnabled) {
                OneShotMotionDecision.PLAY_ONCE to scoped
            } else {
                OneShotMotionDecision.ALREADY_CONSUMED to
                    scoped.copy(activeEventKey = null, activePlaybackToken = 0L)
            }
        }
        if (normalized in scoped.consumedEventKeys) {
            return OneShotMotionDecision.ALREADY_CONSUMED to
                scoped.copy(activeEventKey = null, activePlaybackToken = 0L)
        }
        val updatedConsumed =
            appendBoundedUnique(scoped.consumedEventKeys, normalized, scoped.maxTrackedEvents)
        return if (motionConfig.isMotionEnabled) {
            val token = scoped.nextPlaybackToken
            val nextRecord =
                if (trackActivePlayback) {
                    scoped.copy(
                        consumedEventKeys = updatedConsumed,
                        activeEventKey = normalized,
                        activePlaybackToken = token,
                        nextPlaybackToken = token + 1L,
                    )
                } else {
                    scoped.copy(
                        consumedEventKeys = updatedConsumed,
                        activeEventKey = null,
                        activePlaybackToken = 0L,
                        nextPlaybackToken = token + 1L,
                    )
                }
            OneShotMotionDecision.PLAY_ONCE to nextRecord
        } else {
            OneShotMotionDecision.SHOW_FINAL_IMMEDIATELY to
                scoped.copy(
                    consumedEventKeys = updatedConsumed,
                    activeEventKey = null,
                    activePlaybackToken = 0L,
                )
        }
    }

    fun complete(
        expectedEventKey: String?,
        expectedPlaybackToken: Long,
        expectedSessionKey: MotionSessionKey? = sessionKey,
    ): OneShotMotionRecord {
        val normalized = normalizeEventKey(expectedEventKey) ?: return this
        if (expectedPlaybackToken <= 0L) return this
        if (expectedSessionKey != sessionKey) return this
        if (activeEventKey != normalized || activePlaybackToken != expectedPlaybackToken) {
            return this
        }
        return copy(activeEventKey = null, activePlaybackToken = 0L)
    }

    fun toPersistedSnapshot(): OneShotMotionPersistedSnapshot =
        OneShotMotionPersistedSnapshot(
            sessionKey = sessionKey,
            consumedEventKeys = consumedEventKeys,
        )

    companion object {
        fun normalizeEventKey(rawKey: String?): String? = rawKey?.trim()?.takeIf { it.isNotEmpty() }

        fun fromPersisted(
            snapshot: OneShotMotionPersistedSnapshot,
            maxTrackedEvents: Int = OneShotMotionDefaults.MAX_TRACKED_EVENTS,
        ): OneShotMotionRecord =
            OneShotMotionRecord(
                sessionKey = snapshot.sessionKey,
                consumedEventKeys =
                    sanitizeTrackedKeys(snapshot.consumedEventKeys, maxTrackedEvents),
                activeEventKey = null,
                activePlaybackToken = 0L,
                nextPlaybackToken = 1L,
                maxTrackedEvents = maxTrackedEvents,
            )

        fun sanitizeTrackedKeys(keys: Collection<String>, maxTrackedEvents: Int): List<String> {
            OneShotMotionDefaults.requireValidMaxTrackedEvents(maxTrackedEvents)
            val result = ArrayList<String>(minOf(keys.size, maxTrackedEvents))
            for (raw in keys) {
                val normalized = normalizeEventKey(raw) ?: continue
                if (normalized !in result) {
                    result.add(normalized)
                }
            }
            return if (result.size > maxTrackedEvents) {
                result.subList(result.size - maxTrackedEvents, result.size).toList()
            } else {
                result
            }
        }

        private fun appendBoundedUnique(
            existing: List<String>,
            newKey: String,
            maxTrackedEvents: Int,
        ): List<String> {
            val updated = ArrayList<String>(minOf(existing.size + 1, maxTrackedEvents))
            val dropCount = (existing.size + 1 - maxTrackedEvents).coerceAtLeast(0)
            for (index in dropCount until existing.size) {
                updated.add(existing[index])
            }
            updated.add(newKey)
            return updated
        }
    }
}

/**
 * Snapshot returned by [rememberOneShotMotionState] and [OneShotMotionGate.evaluateHandle].
 * - [decision]: current rendering instruction for the active event key.
 * - [markCompleted]: call once the one-shot animation finishes; bound to the exact `(eventKey,
 *   playbackToken, sessionKey)` that started playback so late/stale callbacks are strict no-ops.
 */
data class OneShotMotionHandle(val decision: OneShotMotionDecision, val markCompleted: () -> Unit)

/**
 * Pure, JVM-testable state machine sharing the exact [OneShotMotionRecord] transitions used by
 * [rememberOneShotMotionState].
 *
 * Guarantees that one-shot motion events never replay across recomposition, `A -> B -> A` duplicate
 * emissions, stale completion callbacks, configuration changes, process recreation, or `OFF ->
 * FULL` transitions, while enforcing strict session isolation and bounded history size.
 */
class OneShotMotionGate(
    initialConsumedEventKeys: Collection<String> = emptyList(),
    maxTrackedEvents: Int = OneShotMotionDefaults.MAX_TRACKED_EVENTS,
    initialSessionKey: MotionSessionKey? = null,
) {
    constructor(
        initialConsumedEventKey: String?
    ) : this(
        initialConsumedEventKeys =
            listOfNotNull(OneShotMotionRecord.normalizeEventKey(initialConsumedEventKey))
    )

    init {
        OneShotMotionDefaults.requireValidMaxTrackedEvents(maxTrackedEvents)
    }

    private var record: OneShotMotionRecord =
        OneShotMotionRecord.fromPersisted(
            snapshot =
                OneShotMotionPersistedSnapshot(
                    sessionKey = initialSessionKey,
                    consumedEventKeys = initialConsumedEventKeys.toList(),
                ),
            maxTrackedEvents = maxTrackedEvents,
        )

    val lastConsumedEventKey: String?
        get() = record.lastConsumedEventKey

    val consumedEventKeys: List<String>
        get() = record.consumedEventKeys

    val activeEventKey: String?
        get() = record.activeEventKey

    val activeSessionKey: MotionSessionKey?
        get() = record.sessionKey

    fun evaluate(eventKey: String?, motionConfig: FoodAppMotionConfig): OneShotMotionDecision =
        evaluate(eventKey = eventKey, motionConfig = motionConfig, sessionKey = record.sessionKey)

    fun evaluate(
        eventKey: String?,
        motionConfig: FoodAppMotionConfig,
        sessionKey: MotionSessionKey?,
    ): OneShotMotionDecision {
        val (decision, updated) =
            record.evaluate(
                eventKey = eventKey,
                motionConfig = motionConfig,
                targetSessionKey = sessionKey,
                trackActivePlayback = false,
            )
        record = updated
        return decision
    }

    fun evaluateHandle(
        eventKey: String?,
        motionConfig: FoodAppMotionConfig,
        sessionKey: MotionSessionKey? = record.sessionKey,
    ): OneShotMotionHandle {
        val (decision, updated) =
            record.evaluate(
                eventKey = eventKey,
                motionConfig = motionConfig,
                targetSessionKey = sessionKey,
                trackActivePlayback = true,
            )
        record = updated
        val normalized = OneShotMotionRecord.normalizeEventKey(eventKey)
        val boundToken =
            if (
                decision == OneShotMotionDecision.PLAY_ONCE && updated.activeEventKey == normalized
            ) {
                updated.activePlaybackToken
            } else {
                0L
            }
        val boundSession = updated.sessionKey
        return OneShotMotionHandle(
            decision = decision,
            markCompleted = {
                record =
                    record.complete(
                        expectedEventKey = normalized,
                        expectedPlaybackToken = boundToken,
                        expectedSessionKey = boundSession,
                    )
            },
        )
    }

    /** Simulates configuration change / process state restoration from persisted keys only. */
    fun restorePersistedCopy(): OneShotMotionGate =
        OneShotMotionGate(
            initialConsumedEventKeys = record.consumedEventKeys,
            maxTrackedEvents = record.maxTrackedEvents,
            initialSessionKey = record.sessionKey,
        )
}

private val OneShotPersistedSnapshotSaver:
    Saver<OneShotMotionPersistedSnapshot, ArrayList<String>> =
    Saver(
        save = { snapshot ->
            val encoded = ArrayList<String>(snapshot.consumedEventKeys.size + 2)
            val session = snapshot.sessionKey
            if (session == null) {
                encoded.add("")
                encoded.add("0")
            } else {
                encoded.add("S:${session.ownerKey}")
                encoded.add(session.sessionGeneration.toString())
            }
            encoded.addAll(snapshot.consumedEventKeys)
            encoded
        },
        restore = { raw ->
            val session =
                if (raw.size >= 2 && raw[0].startsWith("S:")) {
                    val owner = raw[0].removePrefix("S:")
                    val generation = raw[1].toLongOrNull() ?: 0L
                    MotionSessionKey(ownerKey = owner, sessionGeneration = generation)
                } else {
                    null
                }
            val keys =
                if (raw.size > 2) {
                    OneShotMotionRecord.sanitizeTrackedKeys(
                        raw.subList(2, raw.size),
                        OneShotMotionDefaults.MAX_TRACKED_EVENTS,
                    )
                } else {
                    emptyList()
                }
            OneShotMotionPersistedSnapshot(sessionKey = session, consumedEventKeys = keys)
        },
    )

/**
 * Compose wrapper around the unified [OneShotMotionRecord] state machine backed by
 * [rememberSaveable].
 *
 * Zero state writes occur during composition (state transitions execute exclusively inside
 * [LaunchedEffect] and the scoped [OneShotMotionHandle.markCompleted] callback), avoiding backwards
 * writes while guaranteeing:
 * - Late completion callbacks for previous events (e.g. A finishing after B completed) are strict
 *   no-ops and never overwrite `consumedEventKeys` or re-arm B.
 * - Duplicate event keys including `A -> B -> A` never replay (within the bounded 32-key window).
 * - Legitimate repeat actions replay cleanly when given a fresh event ID/nonce.
 * - Changing [sessionKey] immediately drops prior-session state and invalidates stale callbacks.
 * - Rotation or process recreation restores persisted keys with `activeEventKey = null`, settling
 *   immediately on [OneShotMotionDecision.ALREADY_CONSUMED].
 * - Disabling motion (`OFF`/`REDUCED`) mid-playback or on arrival marks the event consumed so
 *   re-enabling motion (`FULL`) never replays stale events.
 */
@Composable
fun rememberOneShotMotionState(
    eventKey: String?,
    motionConfig: FoodAppMotionConfig = LocalFoodAppMotion.current,
    sessionKey: MotionSessionKey? = null,
    maxTrackedEvents: Int = OneShotMotionDefaults.MAX_TRACKED_EVENTS,
): OneShotMotionHandle {
    OneShotMotionDefaults.requireValidMaxTrackedEvents(maxTrackedEvents)
    val normalizedKey = OneShotMotionRecord.normalizeEventKey(eventKey)
    var persistedSnapshot by
        rememberSaveable(stateSaver = OneShotPersistedSnapshotSaver) {
            mutableStateOf(OneShotMotionPersistedSnapshot(sessionKey = sessionKey))
        }
    var liveRecord by
        remember(maxTrackedEvents) {
            mutableStateOf(
                OneShotMotionRecord.fromPersisted(
                    snapshot = persistedSnapshot,
                    maxTrackedEvents = maxTrackedEvents,
                )
            )
        }

    LaunchedEffect(normalizedKey, motionConfig.isMotionEnabled, sessionKey, maxTrackedEvents) {
        val (_, updated) =
            liveRecord.evaluate(
                eventKey = normalizedKey,
                motionConfig = motionConfig,
                targetSessionKey = sessionKey,
            )
        liveRecord = updated
        val nextPersisted = updated.toPersistedSnapshot()
        if (nextPersisted != persistedSnapshot) {
            persistedSnapshot = nextPersisted
        }
    }

    val decision =
        liveRecord.decisionFor(
            eventKey = normalizedKey,
            motionConfig = motionConfig,
            targetSessionKey = sessionKey,
        )
    val boundToken =
        liveRecord.boundPlaybackTokenFor(
            eventKey = normalizedKey,
            motionConfig = motionConfig,
            targetSessionKey = sessionKey,
        )

    val markCompleted =
        remember(normalizedKey, boundToken, sessionKey) {
            {
                if (normalizedKey != null && boundToken > 0L) {
                    val updated =
                        liveRecord.complete(
                            expectedEventKey = normalizedKey,
                            expectedPlaybackToken = boundToken,
                            expectedSessionKey = sessionKey,
                        )
                    if (updated !== liveRecord) {
                        liveRecord = updated
                    }
                }
            }
        }

    return remember(decision, markCompleted) {
        OneShotMotionHandle(decision = decision, markCompleted = markCompleted)
    }
}
