package com.example.foodapp.data

import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.ValueEventListener
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout

internal interface SnapshotCallback<T> {
    fun onValue(value: T)

    fun onError(error: Throwable)
}

/**
 * Waits up to [timeoutMillis] for the first emitted snapshot satisfying [predicate], skipping stale
 * cached callbacks. Guarantees:
 * - Never resumes the continuation more than once (`AtomicBoolean` guard).
 * - Unregisters the exact listener instance on match, predicate failure, `onError`, timeout, or
 *   external coroutine cancellation.
 */
internal suspend fun <T, L> awaitMatchingValue(
    timeoutMillis: Long = 15_000L,
    register: (SnapshotCallback<T>) -> L,
    unregister: (L) -> Unit,
    predicate: (T) -> Boolean,
): T {
    require(timeoutMillis > 0L) { "timeoutMillis must be positive, got $timeoutMillis" }
    return withTimeout(timeoutMillis) {
        suspendCancellableCoroutine { cont ->
            val completed = AtomicBoolean(false)
            val unregistered = AtomicBoolean(false)
            val registration = AtomicReference<L?>(null)

            fun safeUnregister() {
                val handle = registration.get() ?: return
                if (unregistered.compareAndSet(false, true)) {
                    unregister(handle)
                }
            }

            val callback =
                object : SnapshotCallback<T> {
                    override fun onValue(value: T) {
                        if (completed.get()) return
                        val matched =
                            try {
                                predicate(value)
                            } catch (t: Throwable) {
                                if (t is CancellationException) throw t
                                if (completed.compareAndSet(false, true)) {
                                    safeUnregister()
                                    if (cont.isActive) cont.resumeWithException(t)
                                }
                                return
                            }
                        if (matched && completed.compareAndSet(false, true)) {
                            safeUnregister()
                            if (cont.isActive) cont.resume(value)
                        }
                    }

                    override fun onError(error: Throwable) {
                        if (completed.compareAndSet(false, true)) {
                            safeUnregister()
                            if (cont.isActive) cont.resumeWithException(error)
                        }
                    }
                }

            val handle = register(callback)
            registration.set(handle)
            if (completed.get()) {
                safeUnregister()
            }
            cont.invokeOnCancellation {
                completed.set(true)
                safeUnregister()
            }
        }
    }
}

internal suspend fun awaitMatchingSnapshot(
    ref: DatabaseReference,
    timeoutMillis: Long = 15_000L,
    predicate: (DataSnapshot) -> Boolean,
): DataSnapshot =
    awaitMatchingValue(
        timeoutMillis = timeoutMillis,
        register = { callback ->
            val listener =
                object : ValueEventListener {
                    override fun onDataChange(snapshot: DataSnapshot) {
                        callback.onValue(snapshot)
                    }

                    override fun onCancelled(error: DatabaseError) {
                        callback.onError(error.toException())
                    }
                }
            ref.addValueEventListener(listener)
            listener
        },
        unregister = { listener -> ref.removeEventListener(listener) },
        predicate = predicate,
    )

internal suspend fun readSingleSnapshot(
    ref: DatabaseReference,
    timeoutMillis: Long = 15_000L,
): DataSnapshot = awaitMatchingSnapshot(ref = ref, timeoutMillis = timeoutMillis) { true }
