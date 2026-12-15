package com.example.foodapp.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseException
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SnapshotAwaitHelperTest {

    private class FakeListenerHandle(val id: String)

    @Test
    fun awaitMatchingValue_skipsStaleLongThenResumesWithExactDoubleAndUnregistersOnce() =
        runBlocking {
            val registered = CopyOnWriteArrayList<FakeListenerHandle>()
            val unregistered = CopyOnWriteArrayList<FakeListenerHandle>()
            var activeCallback: SnapshotCallback<Any?>? = null

            val deferred =
                async(start = CoroutineStart.UNDISPATCHED) {
                    awaitMatchingValue<Any?, FakeListenerHandle>(
                        timeoutMillis = 2_000L,
                        register = { cb ->
                            activeCallback = cb
                            FakeListenerHandle("listener-1").also { registered.add(it) }
                        },
                        unregister = { handle -> unregistered.add(handle) },
                        predicate = { raw -> raw is Double && raw == 81234.75 },
                    )
                }

            assertEquals(1, registered.size)
            // Stale cached SyncTree callback arrives first (89000L Long) -> MUST be skipped!
            activeCallback!!.onValue(89_000L)
            assertTrue("Must remain waiting after stale 89000L", unregistered.isEmpty())
            // Truncated Long 81234L must NOT match fractional Double 81234.75!
            activeCallback!!.onValue(81_234L)
            assertTrue("Must not coerce Long to fractional Double", unregistered.isEmpty())

            // Server delta arrives with exact Double(81234.75)
            activeCallback!!.onValue(81234.75)
            val matched = deferred.await()
            assertTrue("Expected raw Double", matched is Double)
            assertEquals(81234.75, matched)

            // Extra late callback & error after completion MUST NOT double-resume or unregister
            // twice
            activeCallback!!.onValue(81234.75)
            activeCallback!!.onError(
                DatabaseError.fromCode(DatabaseError.PERMISSION_DENIED).toException()
            )

            assertEquals(1, unregistered.size)
            assertSame(registered.single(), unregistered.single())
        }

    @Test
    fun awaitMatchingValue_neverReceivesExpectedValue_timesOutAndUnregistersExactListener() =
        runBlocking {
            val registered = CopyOnWriteArrayList<FakeListenerHandle>()
            val unregistered = CopyOnWriteArrayList<FakeListenerHandle>()
            var activeCallback: SnapshotCallback<Any?>? = null

            try {
                awaitMatchingValue<Any?, FakeListenerHandle>(
                    timeoutMillis = 120L,
                    register = { cb ->
                        activeCallback = cb
                        FakeListenerHandle("listener-timeout").also { registered.add(it) }
                    },
                    unregister = { handle -> unregistered.add(handle) },
                    predicate = { raw -> raw is Double && raw == 81234.75 },
                )
                fail("Expected TimeoutCancellationException when matching value never arrives")
            } catch (_: TimeoutCancellationException) {
                // expected
            }

            // Late callbacks after timeout must be ignored
            activeCallback?.onValue(81234.75)
            assertEquals(1, registered.size)
            assertEquals(1, unregistered.size)
            assertSame(registered.single(), unregistered.single())
        }

    @Test
    fun awaitMatchingValue_onCancelledAfterStaleValue_propagatesDatabaseExceptionAndUnregisters() =
        runBlocking {
            val registered = CopyOnWriteArrayList<FakeListenerHandle>()
            val unregistered = CopyOnWriteArrayList<FakeListenerHandle>()
            var activeCallback: SnapshotCallback<Any?>? = null

            val deferred =
                async(start = CoroutineStart.UNDISPATCHED) {
                    runCatching {
                        awaitMatchingValue<Any?, FakeListenerHandle>(
                            timeoutMillis = 2_000L,
                            register = { cb ->
                                activeCallback = cb
                                FakeListenerHandle("listener-cancelled").also { registered.add(it) }
                            },
                            unregister = { handle -> unregistered.add(handle) },
                            predicate = { raw -> raw is Double && raw == 81234.75 },
                        )
                    }
                }

            activeCallback!!.onValue(89_000L)
            activeCallback!!.onError(
                DatabaseError.fromCode(DatabaseError.PERMISSION_DENIED).toException()
            )
            // Duplicate onCancelled / onValue must not crash or double-unregister
            activeCallback!!.onError(
                DatabaseError.fromCode(DatabaseError.DISCONNECTED).toException()
            )
            activeCallback!!.onValue(81234.75)

            val result = deferred.await()
            assertTrue(result.isFailure)
            assertTrue(result.exceptionOrNull() is DatabaseException)
            assertEquals(1, registered.size)
            assertEquals(1, unregistered.size)
            assertSame(registered.single(), unregistered.single())
        }

    @Test
    fun awaitMatchingValue_externalCoroutineCancellation_unregistersExactListener() = runBlocking {
        val registered = CopyOnWriteArrayList<FakeListenerHandle>()
        val unregistered = CopyOnWriteArrayList<FakeListenerHandle>()
        var activeCallback: SnapshotCallback<Any?>? = null
        var caughtCancel = false

        val job =
            launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    awaitMatchingValue<Any?, FakeListenerHandle>(
                        timeoutMillis = 5_000L,
                        register = { cb ->
                            activeCallback = cb
                            FakeListenerHandle("listener-ext-cancel").also { registered.add(it) }
                        },
                        unregister = { handle -> unregistered.add(handle) },
                        predicate = { raw -> raw is Double && raw == 81234.75 },
                    )
                } catch (_: CancellationException) {
                    caughtCancel = true
                }
            }

        activeCallback!!.onValue(89_000L)
        assertEquals(0, unregistered.size)

        job.cancel()
        job.join()
        delay(10L)

        // Late callback after cancellation must be ignored cleanly
        activeCallback!!.onValue(81234.75)

        assertTrue(caughtCancel)
        assertEquals(1, registered.size)
        assertEquals(1, unregistered.size)
        assertSame(registered.single(), unregistered.single())
    }
}
