package com.example.foodapp.core.ui.motion

import androidx.activity.ComponentActivity
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.foodapp.core.ui.theme.FoodAppTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FoodAppMotionInstrumentedTest {

    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun foodAppTheme_readsRealSystemAnimatorDurationScale() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val expectedScale = SystemMotionSettings.readAnimatorDurationScale(context)
        val expectedPolicy = if (expectedScale <= 0f) MotionPolicy.OFF else MotionPolicy.FULL

        var observedConfig: FoodAppMotionConfig? = null
        composeRule.setContent {
            FoodAppTheme {
                observedConfig = LocalFoodAppMotion.current
                Text(
                    text = observedConfig?.policy?.name.orEmpty(),
                    modifier = Modifier.testTag("motion_policy_text"),
                )
            }
        }

        composeRule.waitForIdle()
        assertEquals(expectedScale, observedConfig?.sanitizedAnimatorScale ?: -1f, 0.001f)
        assertEquals(expectedPolicy, observedConfig?.policy)
        composeRule.onNodeWithTag("motion_policy_text").assertTextEquals(expectedPolicy.name)
    }

    @Test
    fun disabledMotion_snapsImmediatelyToFinalStateWhileEnabledMotionInterpolates() {
        var expandedDisabled by mutableStateOf(false)
        var expandedEnabled by mutableStateOf(false)
        composeRule.mainClock.autoAdvance = false

        composeRule.setContent {
            FoodAppTheme(motionConfigOverride = FoodAppMotionConfig.Disabled) {
                val motion = LocalFoodAppMotion.current
                val progressDisabled by
                    animateFloatAsState(
                        targetValue = if (expandedDisabled) 1f else 0f,
                        animationSpec =
                            motion.tweenSpec(durationMillis = FoodAppMotionDurations.NAVIGATION_MS),
                        label = "test_progress_disabled",
                    )
                Text(
                    text = "disabled=${"%.2f".format(java.util.Locale.US, progressDisabled)}",
                    modifier = Modifier.testTag("progress_disabled_text"),
                )
            }
            FoodAppTheme(motionConfigOverride = FoodAppMotionConfig.Default) {
                val motion = LocalFoodAppMotion.current
                val progressEnabled by
                    animateFloatAsState(
                        targetValue = if (expandedEnabled) 1f else 0f,
                        animationSpec =
                            motion.tweenSpec(durationMillis = FoodAppMotionDurations.NAVIGATION_MS),
                        label = "test_progress_enabled",
                    )
                Text(
                    text = "enabled=${"%.2f".format(java.util.Locale.US, progressEnabled)}",
                    modifier = Modifier.testTag("progress_enabled_text"),
                )
            }
        }

        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithTag("progress_disabled_text").assertTextEquals("disabled=0.00")
        composeRule.onNodeWithTag("progress_enabled_text").assertTextEquals("enabled=0.00")

        composeRule.runOnIdle {
            expandedDisabled = true
            expandedEnabled = true
        }
        // Frame 1 recomposes and dispatches target to animateFloatAsState's internal channel;
        // Frame 2 ticks the animation spec: Disabled (snap(0)) hits 1.00 immediately while
        // Default (300ms tween) is still near the start.
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithTag("progress_disabled_text").assertTextEquals("disabled=1.00")
        val enabledMidText =
            composeRule
                .onNodeWithTag("progress_enabled_text")
                .fetchSemanticsNode()
                .config[androidx.compose.ui.semantics.SemanticsProperties.Text]
                .first()
                .text
        val enabledMidValue = enabledMidText.removePrefix("enabled=").toFloat()
        org.junit.Assert.assertTrue(
            "Expected enabled 300ms tween to still be mid-flight after 2 frames, got $enabledMidValue",
            enabledMidValue < 0.5f,
        )

        composeRule.mainClock.advanceTimeBy(400L)
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithTag("progress_enabled_text").assertTextEquals("enabled=1.00")
    }

    @Test
    fun oneShotMotionState_doesNotReplayOnRecompositionOrStateRestoration() {
        val restorationTester = StateRestorationTester(composeRule)
        var recompositionTick by mutableIntStateOf(0)
        var observedEventKey by mutableStateOf<String?>("order_1001")
        val observedDecisions = mutableListOf<OneShotMotionDecision>()

        restorationTester.setContent {
            FoodAppTheme(motionConfigOverride = FoodAppMotionConfig.Default) {
                // Force recomposition dependency.
                val tick = recompositionTick
                val handle = rememberOneShotMotionState(eventKey = observedEventKey)
                observedDecisions.add(handle.decision)
                OneShotProbeUi(
                    tick = tick,
                    decision = handle.decision,
                    onComplete = handle.markCompleted,
                )
            }
        }

        composeRule.waitForIdle()
        composeRule
            .onNodeWithTag("oneshot_decision")
            .assertTextEquals(OneShotMotionDecision.PLAY_ONCE.name)

        // Recomposition while active must not break state; once completed, further recompositions
        // stay ALREADY_CONSUMED.
        composeRule.onNodeWithTag("oneshot_complete").performClick()
        composeRule.waitForIdle()
        composeRule
            .onNodeWithTag("oneshot_decision")
            .assertTextEquals(OneShotMotionDecision.ALREADY_CONSUMED.name)

        composeRule.runOnIdle { recompositionTick += 1 }
        composeRule.waitForIdle()
        composeRule
            .onNodeWithTag("oneshot_decision")
            .assertTextEquals(OneShotMotionDecision.ALREADY_CONSUMED.name)

        // Simulate configuration change / process state restoration with the same eventKey.
        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()
        composeRule
            .onNodeWithTag("oneshot_decision")
            .assertTextEquals(OneShotMotionDecision.ALREADY_CONSUMED.name)

        // A genuinely new eventKey triggers PLAY_ONCE again.
        composeRule.runOnIdle { observedEventKey = "order_1002" }
        composeRule.waitForIdle()
        composeRule
            .onNodeWithTag("oneshot_decision")
            .assertTextEquals(OneShotMotionDecision.PLAY_ONCE.name)
    }

    @Test
    fun oneShotMotionState_disabledMotion_showsFinalImmediatelyAndNeverReplaysWhenReEnabled() {
        var motionConfig by mutableStateOf(FoodAppMotionConfig.Disabled)

        composeRule.setContent {
            FoodAppTheme(motionConfigOverride = motionConfig) {
                val handle = rememberOneShotMotionState(eventKey = "order_disabled_1")
                Text(
                    text = handle.decision.name,
                    modifier = Modifier.testTag("disabled_oneshot_decision"),
                )
            }
        }

        composeRule.waitForIdle()
        composeRule
            .onNodeWithTag("disabled_oneshot_decision")
            .assertTextEquals(OneShotMotionDecision.ALREADY_CONSUMED.name)

        // Re-enabling animations later must NOT replay the previously consumed event.
        composeRule.runOnIdle { motionConfig = FoodAppMotionConfig.Default }
        composeRule.waitForIdle()
        composeRule
            .onNodeWithTag("disabled_oneshot_decision")
            .assertTextEquals(OneShotMotionDecision.ALREADY_CONSUMED.name)
    }

    @Test
    fun sessionTransitionPlan_cutsImmediatelyWhenAccountSwitches() {
        var previousSession by mutableStateOf<MotionSessionKey?>(MotionSessionKey("uid_a", 1L))
        var currentSession by mutableStateOf(MotionSessionKey("uid_a", 1L))

        composeRule.setContent {
            FoodAppTheme(motionConfigOverride = FoodAppMotionConfig.Default) {
                val plan =
                    resolveSessionTransitionPlan(
                        previousSession = previousSession,
                        currentSession = currentSession,
                        motionConfig = LocalFoodAppMotion.current,
                    )
                Text(text = plan.name, modifier = Modifier.testTag("session_plan_text"))
            }
        }

        composeRule.waitForIdle()
        composeRule
            .onNodeWithTag("session_plan_text")
            .assertTextEquals(MotionTransitionPlan.ANIMATE.name)

        composeRule.runOnIdle { currentSession = MotionSessionKey("uid_b", 2L) }
        composeRule.waitForIdle()
        composeRule
            .onNodeWithTag("session_plan_text")
            .assertTextEquals(MotionTransitionPlan.INSTANT_CUT.name)
    }

    @Test
    fun oneShotMotionState_lateCompletionOfAAndABASequenceNeverReplayCompletedBOrA() {
        var eventKey by mutableStateOf("order_A")
        lateinit var currentHandle: OneShotMotionHandle

        composeRule.setContent {
            FoodAppTheme(motionConfigOverride = FoodAppMotionConfig.Default) {
                currentHandle = rememberOneShotMotionState(eventKey = eventKey)
                Text(
                    text = currentHandle.decision.name,
                    modifier = Modifier.testTag("p201_decision"),
                )
            }
        }

        composeRule.waitForIdle()
        composeRule
            .onNodeWithTag("p201_decision")
            .assertTextEquals(OneShotMotionDecision.PLAY_ONCE.name)
        val staleCompletionA = composeRule.runOnIdle { currentHandle.markCompleted }

        // Transition to B and finish B cleanly.
        composeRule.runOnIdle { eventKey = "order_B" }
        composeRule.waitForIdle()
        composeRule
            .onNodeWithTag("p201_decision")
            .assertTextEquals(OneShotMotionDecision.PLAY_ONCE.name)
        composeRule.runOnIdle { currentHandle.markCompleted() }
        composeRule.waitForIdle()
        composeRule
            .onNodeWithTag("p201_decision")
            .assertTextEquals(OneShotMotionDecision.ALREADY_CONSUMED.name)

        // Fire stale callback from A -> B must stay ALREADY_CONSUMED (must NOT re-arm PLAY_ONCE).
        composeRule.runOnIdle { staleCompletionA() }
        composeRule.waitForIdle()
        composeRule
            .onNodeWithTag("p201_decision")
            .assertTextEquals(OneShotMotionDecision.ALREADY_CONSUMED.name)

        // Return to A (A -> B -> A) -> A is still in bounded consumed history, must NOT replay.
        composeRule.runOnIdle { eventKey = "order_A" }
        composeRule.waitForIdle()
        composeRule
            .onNodeWithTag("p201_decision")
            .assertTextEquals(OneShotMotionDecision.ALREADY_CONSUMED.name)

        // Distinct nonce for legitimate repeat action -> plays once.
        composeRule.runOnIdle { eventKey = "order_A#2" }
        composeRule.waitForIdle()
        composeRule
            .onNodeWithTag("p201_decision")
            .assertTextEquals(OneShotMotionDecision.PLAY_ONCE.name)
    }

    @Test
    fun oneShotMotionState_sessionSwitchClearsPriorAccountStateAndIgnoresStaleCallbacks() {
        val sessionA = MotionSessionKey(ownerKey = "uid_a", sessionGeneration = 1L)
        val sessionB = MotionSessionKey(ownerKey = "uid_b", sessionGeneration = 2L)
        var sessionKey by mutableStateOf(sessionA)
        var eventKey by mutableStateOf<String?>("order_shared_1")
        lateinit var currentHandle: OneShotMotionHandle

        composeRule.setContent {
            FoodAppTheme(motionConfigOverride = FoodAppMotionConfig.Default) {
                currentHandle =
                    rememberOneShotMotionState(eventKey = eventKey, sessionKey = sessionKey)
                Text(
                    text = currentHandle.decision.name,
                    modifier = Modifier.testTag("session_oneshot_decision"),
                )
            }
        }

        composeRule.waitForIdle()
        composeRule
            .onNodeWithTag("session_oneshot_decision")
            .assertTextEquals(OneShotMotionDecision.PLAY_ONCE.name)
        val staleCallbackA = composeRule.runOnIdle { currentHandle.markCompleted }

        // Switch account A -> B with null event first (clears prior session state immediately).
        composeRule.runOnIdle {
            sessionKey = sessionB
            eventKey = null
        }
        composeRule.waitForIdle()
        composeRule
            .onNodeWithTag("session_oneshot_decision")
            .assertTextEquals(OneShotMotionDecision.IDLE.name)

        // New event in B starts cleanly; stale callback from A cannot affect B.
        composeRule.runOnIdle { eventKey = "order_shared_1" }
        composeRule.waitForIdle()
        composeRule
            .onNodeWithTag("session_oneshot_decision")
            .assertTextEquals(OneShotMotionDecision.PLAY_ONCE.name)
        composeRule.runOnIdle { staleCallbackA() }
        composeRule.waitForIdle()
        composeRule
            .onNodeWithTag("session_oneshot_decision")
            .assertTextEquals(OneShotMotionDecision.PLAY_ONCE.name)

        // B's own callback completes B cleanly.
        composeRule.runOnIdle { currentHandle.markCompleted() }
        composeRule.waitForIdle()
        composeRule
            .onNodeWithTag("session_oneshot_decision")
            .assertTextEquals(OneShotMotionDecision.ALREADY_CONSUMED.name)
    }

    @Test
    fun oneShotMotionState_restoreMidPlaybackAndToggleMotionOffOnNeverReplay() {
        val restorationTester = StateRestorationTester(composeRule)
        var motionConfig by mutableStateOf(FoodAppMotionConfig.Default)
        var eventKey by mutableStateOf("order_restore_1")
        lateinit var currentHandle: OneShotMotionHandle

        restorationTester.setContent {
            FoodAppTheme(motionConfigOverride = motionConfig) {
                currentHandle = rememberOneShotMotionState(eventKey = eventKey)
                Text(
                    text = currentHandle.decision.name,
                    modifier = Modifier.testTag("restore_midplay_decision"),
                )
            }
        }

        composeRule.waitForIdle()
        composeRule
            .onNodeWithTag("restore_midplay_decision")
            .assertTextEquals(OneShotMotionDecision.PLAY_ONCE.name)

        // Rotate / recreate mid-playback (without calling markCompleted) -> settles on
        // ALREADY_CONSUMED.
        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()
        composeRule
            .onNodeWithTag("restore_midplay_decision")
            .assertTextEquals(OneShotMotionDecision.ALREADY_CONSUMED.name)

        // New event starts playing, then motion is toggled OFF mid-play and back ON -> must NOT
        // replay.
        composeRule.runOnIdle { eventKey = "order_restore_2" }
        composeRule.waitForIdle()
        composeRule
            .onNodeWithTag("restore_midplay_decision")
            .assertTextEquals(OneShotMotionDecision.PLAY_ONCE.name)

        composeRule.runOnIdle { motionConfig = FoodAppMotionConfig.Disabled }
        composeRule.waitForIdle()
        composeRule
            .onNodeWithTag("restore_midplay_decision")
            .assertTextEquals(OneShotMotionDecision.ALREADY_CONSUMED.name)

        composeRule.runOnIdle { motionConfig = FoodAppMotionConfig.Default }
        composeRule.waitForIdle()
        composeRule
            .onNodeWithTag("restore_midplay_decision")
            .assertTextEquals(OneShotMotionDecision.ALREADY_CONSUMED.name)
    }

    @Test
    fun oneShotMotionState_rejectsZeroCapacity() {
        var thrown: Throwable? = null
        try {
            composeRule.setContent {
                rememberOneShotMotionState(
                    eventKey = "probe0",
                    motionConfig = FoodAppMotionConfig.Default,
                    sessionKey = MotionSessionKey("guest_bounds", 1L),
                    maxTrackedEvents = 0,
                )
            }
            composeRule.waitForIdle()
        } catch (error: Throwable) {
            thrown = error
        }
        val rootCause =
            generateSequence(thrown) { it.cause }.firstOrNull { it is IllegalArgumentException }
        org.junit.Assert.assertTrue(
            "Expected IllegalArgumentException for maxTrackedEvents=0, got $thrown",
            rootCause is IllegalArgumentException,
        )
    }

    @Test
    fun oneShotMotionState_rejectsCapacityOver32() {
        var thrown: Throwable? = null
        try {
            composeRule.setContent {
                rememberOneShotMotionState(
                    eventKey = "probe33",
                    motionConfig = FoodAppMotionConfig.Default,
                    sessionKey = MotionSessionKey("guest_bounds", 2L),
                    maxTrackedEvents = 33,
                )
            }
            composeRule.waitForIdle()
        } catch (error: Throwable) {
            thrown = error
        }
        val rootCause =
            generateSequence(thrown) { it.cause }.firstOrNull { it is IllegalArgumentException }
        org.junit.Assert.assertTrue(
            "Expected IllegalArgumentException for maxTrackedEvents=33, got $thrown",
            rootCause is IllegalArgumentException,
        )
    }

    @Test
    fun oneShotMotionState_preservesCapacity1And32AcrossStateRestoration() {
        // 1. Boundary 1 + stale callback after key eviction cannot finish new playback.
        val tester1 = StateRestorationTester(composeRule)
        val session1 = MotionSessionKey("guest_bounds_1", 3L)
        var eventId1 by mutableStateOf("event0")
        lateinit var handle1: OneShotMotionHandle

        tester1.setContent {
            handle1 =
                rememberOneShotMotionState(
                    eventKey = eventId1,
                    motionConfig = FoodAppMotionConfig.Default,
                    sessionKey = session1,
                    maxTrackedEvents = 1,
                )
        }

        composeRule.waitForIdle()
        val staleEvent0Callback = composeRule.runOnIdle { handle1.markCompleted }
        composeRule.runOnIdle { eventId1 = "event1" }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            assertEquals(OneShotMotionDecision.PLAY_ONCE, handle1.decision)
            handle1.markCompleted()
        }
        composeRule.waitForIdle()
        tester1.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            assertEquals(OneShotMotionDecision.ALREADY_CONSUMED, handle1.decision)
        }

        // Re-introduce event0 (evicted when limit=1) -> stale callback must NOT finish new playback
        composeRule.runOnIdle { eventId1 = "event0" }
        composeRule.waitForIdle()
        composeRule.runOnIdle { staleEvent0Callback() }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            assertEquals(OneShotMotionDecision.PLAY_ONCE, handle1.decision)
            handle1.markCompleted()
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            assertEquals(OneShotMotionDecision.ALREADY_CONSUMED, handle1.decision)
        }
    }

    @Test
    fun oneShotMotionState_preservesFullCapacity32AcrossStateRestoration() {
        val tester32 = StateRestorationTester(composeRule)
        val session32 = MotionSessionKey("guest_bounds_32", 4L)
        var id32 by mutableStateOf("ev0")
        lateinit var handle32: OneShotMotionHandle
        tester32.setContent {
            handle32 =
                rememberOneShotMotionState(
                    eventKey = id32,
                    motionConfig = FoodAppMotionConfig.Default,
                    sessionKey = session32,
                    maxTrackedEvents = 32,
                )
        }
        composeRule.waitForIdle()
        for (index in 0 until 32) {
            composeRule.runOnIdle { id32 = "ev$index" }
            composeRule.waitForIdle()
            composeRule.runOnIdle {
                assertEquals(OneShotMotionDecision.PLAY_ONCE, handle32.decision)
                handle32.markCompleted()
            }
            composeRule.waitForIdle()
        }
        composeRule.runOnIdle { id32 = "ev0" }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            assertEquals(OneShotMotionDecision.ALREADY_CONSUMED, handle32.decision)
        }
        tester32.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            assertEquals(OneShotMotionDecision.ALREADY_CONSUMED, handle32.decision)
        }
    }
}

@Composable
private fun OneShotProbeUi(tick: Int, decision: OneShotMotionDecision, onComplete: () -> Unit) {
    Text(text = "tick=$tick", modifier = Modifier.testTag("oneshot_tick"))
    Text(text = decision.name, modifier = Modifier.testTag("oneshot_decision"))
    Button(onClick = onComplete, modifier = Modifier.testTag("oneshot_complete")) {
        Text("Complete")
    }
}
