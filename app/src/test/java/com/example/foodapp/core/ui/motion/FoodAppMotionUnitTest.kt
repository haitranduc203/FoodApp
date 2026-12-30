package com.example.foodapp.core.ui.motion

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.SnapSpec
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TweenSpec
import com.example.foodapp.core.navigation.Screen
import com.example.foodapp.core.navigation.resolveCustomerBottomTab
import com.example.foodapp.core.ui.StoreSettingsUiState
import com.example.foodapp.core.ui.UiState
import com.example.foodapp.domain.model.StoreSettings
import com.example.foodapp.domain.usecase.CartEstimateSummary
import com.example.foodapp.domain.usecase.CartShippingEstimateStatus
import com.example.foodapp.feature.cart.resolveFreeShippingProgress
import com.example.foodapp.feature.home.BOTTOM_NAV_CART
import com.example.foodapp.feature.home.BOTTOM_NAV_FAVORITE
import com.example.foodapp.feature.home.BOTTOM_NAV_HOME
import com.example.foodapp.feature.home.BOTTOM_NAV_ORDER
import com.example.foodapp.feature.home.BOTTOM_NAV_PROFILE
import com.example.foodapp.feature.home.HomeRefreshCache
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FoodAppMotionUnitTest {

    @Test
    fun durationTokens_matchDevelopmentPlanRanges() {
        assertTrue(
            FoodAppMotionDurations.PRESS_FEEDBACK_MS in
                FoodAppMotionDurations.PRESS_FEEDBACK_MIN_MS..FoodAppMotionDurations
                        .PRESS_FEEDBACK_MAX_MS
        )
        assertTrue(
            FoodAppMotionDurations.SELECTION_MS in
                FoodAppMotionDurations.SELECTION_MIN_MS..FoodAppMotionDurations.SELECTION_MAX_MS
        )
        assertTrue(
            FoodAppMotionDurations.CONTENT_TRANSITION_MS in
                FoodAppMotionDurations.CONTENT_TRANSITION_MIN_MS..FoodAppMotionDurations
                        .CONTENT_TRANSITION_MAX_MS
        )
        assertTrue(
            FoodAppMotionDurations.NAVIGATION_MS in
                FoodAppMotionDurations.NAVIGATION_MIN_MS..FoodAppMotionDurations.NAVIGATION_MAX_MS
        )
        assertTrue(
            FoodAppMotionDurations.SHARED_IMAGE_MS in
                FoodAppMotionDurations.SHARED_IMAGE_MIN_MS..FoodAppMotionDurations
                        .SHARED_IMAGE_MAX_MS
        )
        assertTrue(
            FoodAppMotionDurations.FLY_TO_CART_MS in
                FoodAppMotionDurations.FLY_TO_CART_MIN_MS..FoodAppMotionDurations.FLY_TO_CART_MAX_MS
        )
        assertTrue(
            FoodAppMotionDurations.SUCCESS_FEEDBACK_MS in
                FoodAppMotionDurations.SUCCESS_FEEDBACK_MIN_MS..FoodAppMotionDurations
                        .SUCCESS_FEEDBACK_MAX_MS
        )
    }

    @Test
    fun motionConfig_enabledScale_returnsTweenSpringAndFadeTransitions() {
        val config = FoodAppMotionConfig(animatorDurationScale = 1f, reduceMotionPreferred = false)

        assertTrue(config.isMotionEnabled)
        assertEquals(MotionPolicy.FULL, config.policy)
        assertEquals(250, config.effectiveDurationMillis(250))
        assertEquals(250, config.scaledDurationMillis(250))

        val tweenSpec = config.tweenSpec<Float>(durationMillis = 300, delayMillis = 20)
        assertTrue(tweenSpec is TweenSpec<Float>)
        assertEquals(300, (tweenSpec as TweenSpec<Float>).durationMillis)
        assertEquals(20, tweenSpec.delay)

        val springSpec = config.springSpec<Float>(FoodAppMotionSprings.ResponsivePress)
        assertTrue(springSpec is SpringSpec<Float>)
        assertEquals(
            FoodAppMotionSprings.ResponsivePress.dampingRatio,
            (springSpec as SpringSpec<Float>).dampingRatio,
            0.0001f,
        )
        assertEquals(FoodAppMotionSprings.ResponsivePress.stiffness, springSpec.stiffness, 0.0001f)

        assertNotEquals(EnterTransition.None, config.fadeEnter())
        assertNotEquals(ExitTransition.None, config.fadeExit())
    }

    @Test
    fun motionConfig_zeroScaleOrReduceMotion_snapsImmediatelyWithZeroDuration() {
        val disabledConfigs =
            listOf(
                FoodAppMotionConfig.Disabled,
                FoodAppMotionConfig(animatorDurationScale = -1f),
                FoodAppMotionConfig.Reduced,
                FoodAppMotionConfig(animatorDurationScale = 2f, reduceMotionPreferred = true),
            )

        disabledConfigs.forEach { config ->
            assertFalse(config.isMotionEnabled)
            assertEquals(0, config.effectiveDurationMillis(FoodAppMotionDurations.NAVIGATION_MS))
            assertEquals(0, config.scaledDurationMillis(FoodAppMotionDurations.FLY_TO_CART_MS))

            val tweenSpec =
                config.tweenSpec<Float>(
                    durationMillis = FoodAppMotionDurations.CONTENT_TRANSITION_MS,
                    delayMillis = 100,
                )
            assertTrue(tweenSpec is SnapSpec<Float>)
            assertEquals(0, (tweenSpec as SnapSpec<Float>).delay)

            val springSpec = config.springSpec<Float>(FoodAppMotionSprings.SubtleBounce)
            assertTrue(springSpec is SnapSpec<Float>)

            assertEquals(EnterTransition.None, config.fadeEnter())
            assertEquals(ExitTransition.None, config.fadeExit())
        }
    }

    @Test
    fun motionConfig_sanitizesNonFiniteAndScalesPositiveAnimatorScale() {
        assertEquals(
            1f,
            FoodAppMotionConfig(animatorDurationScale = Float.NaN).sanitizedAnimatorScale,
            0f,
        )
        assertEquals(
            1f,
            FoodAppMotionConfig(animatorDurationScale = Float.POSITIVE_INFINITY)
                .sanitizedAnimatorScale,
            0f,
        )
        assertEquals(
            0f,
            FoodAppMotionConfig(animatorDurationScale = -2.5f).sanitizedAnimatorScale,
            0f,
        )

        val halfSpeed = FoodAppMotionConfig(animatorDurationScale = 0.5f)
        assertEquals(MotionPolicy.FULL, halfSpeed.policy)
        assertEquals(200, halfSpeed.effectiveDurationMillis(200))
        assertEquals(100, halfSpeed.scaledDurationMillis(200))
        assertEquals(
            1,
            FoodAppMotionConfig(animatorDurationScale = 0.001f).scaledDurationMillis(10),
        )
    }

    @Test
    fun sessionTransitionPlan_cutsImmediatelyOnAccountChangeGenerationChangeOrReducedMotion() {
        val customerA1 = MotionSessionKey(ownerKey = "uid_a", sessionGeneration = 1L)
        val customerA2 = MotionSessionKey(ownerKey = "uid_a", sessionGeneration = 2L)
        val customerB1 = MotionSessionKey(ownerKey = "uid_b", sessionGeneration = 1L)
        val guest1 = MotionSessionKey(ownerKey = "guest_1", sessionGeneration = 1L)

        // First render has no previous session -> instant cut.
        assertEquals(
            MotionTransitionPlan.INSTANT_CUT,
            resolveSessionTransitionPlan(null, customerA1, FoodAppMotionConfig.Default),
        )
        // Same session + motion enabled -> animate.
        assertEquals(
            MotionTransitionPlan.ANIMATE,
            resolveSessionTransitionPlan(customerA1, customerA1, FoodAppMotionConfig.Default),
        )
        // Same UID after logout/login (generation bumped) -> instant cut.
        assertEquals(
            MotionTransitionPlan.INSTANT_CUT,
            resolveSessionTransitionPlan(customerA1, customerA2, FoodAppMotionConfig.Default),
        )
        // Account switch A -> B or A -> Guest -> instant cut (never keep old data for exit
        // animation).
        assertEquals(
            MotionTransitionPlan.INSTANT_CUT,
            resolveSessionTransitionPlan(customerA1, customerB1, FoodAppMotionConfig.Default),
        )
        assertEquals(
            MotionTransitionPlan.INSTANT_CUT,
            resolveSessionTransitionPlan(customerA1, guest1, FoodAppMotionConfig.Default),
        )
        // Same session but reduced/disabled motion -> instant cut.
        assertEquals(
            MotionTransitionPlan.INSTANT_CUT,
            resolveSessionTransitionPlan(customerA1, customerA1, FoodAppMotionConfig.Disabled),
        )
        assertEquals(
            MotionTransitionPlan.INSTANT_CUT,
            resolveSessionTransitionPlan(customerA1, customerA1, FoodAppMotionConfig.Reduced),
        )
    }

    @Test
    fun oneShotMotionGate_neverReplaysSameEventAndRespectsReducedMotion() {
        val gate = OneShotMotionGate()
        assertNull(gate.lastConsumedEventKey)
        assertEquals(OneShotMotionDecision.IDLE, gate.evaluate(null, FoodAppMotionConfig.Default))
        assertEquals(OneShotMotionDecision.IDLE, gate.evaluate("   ", FoodAppMotionConfig.Default))

        // First arrival with motion enabled -> plays once.
        assertEquals(
            OneShotMotionDecision.PLAY_ONCE,
            gate.evaluate("order_001", FoodAppMotionConfig.Default),
        )
        // Duplicate emission / recomposition / re-sync -> already consumed.
        assertEquals(
            OneShotMotionDecision.ALREADY_CONSUMED,
            gate.evaluate("order_001", FoodAppMotionConfig.Default),
        )
        // Brief null blip then same event -> still already consumed.
        assertEquals(OneShotMotionDecision.IDLE, gate.evaluate(null, FoodAppMotionConfig.Default))
        assertEquals(
            OneShotMotionDecision.ALREADY_CONSUMED,
            gate.evaluate("order_001", FoodAppMotionConfig.Default),
        )

        // New event while motion disabled -> immediate final state and marked consumed.
        assertEquals(
            OneShotMotionDecision.SHOW_FINAL_IMMEDIATELY,
            gate.evaluate("order_002", FoodAppMotionConfig.Disabled),
        )
        // Re-enabling motion does NOT replay an already consumed event.
        assertEquals(
            OneShotMotionDecision.ALREADY_CONSUMED,
            gate.evaluate("order_002", FoodAppMotionConfig.Default),
        )

        // Recreated gate restored from SavedState does not replay consumed key.
        val restoredGate = OneShotMotionGate(initialConsumedEventKey = gate.lastConsumedEventKey)
        assertEquals(
            OneShotMotionDecision.ALREADY_CONSUMED,
            restoredGate.evaluate("order_002", FoodAppMotionConfig.Default),
        )
    }

    @Test
    fun oneShotMotionGate_preventsABAAndLateCompletionNeverReArmsNewerEvent() {
        val gate = OneShotMotionGate()

        // Start A, capture its completion handle, move to B, complete B, then fire late A callback.
        val handleA = gate.evaluateHandle("order_A", FoodAppMotionConfig.Default)
        assertEquals(OneShotMotionDecision.PLAY_ONCE, handleA.decision)

        val handleB = gate.evaluateHandle("order_B", FoodAppMotionConfig.Default)
        assertEquals(OneShotMotionDecision.PLAY_ONCE, handleB.decision)
        handleB.markCompleted()
        assertEquals(
            OneShotMotionDecision.ALREADY_CONSUMED,
            gate.evaluate("order_B", FoodAppMotionConfig.Default),
        )

        // Stale completion of A must be a strict no-op and must NOT re-arm B.
        handleA.markCompleted()
        assertEquals("order_B", gate.lastConsumedEventKey)
        assertEquals(
            OneShotMotionDecision.ALREADY_CONSUMED,
            gate.evaluate("order_B", FoodAppMotionConfig.Default),
        )

        // Returning to A after B (A -> B -> A) must NOT replay A.
        assertEquals(
            OneShotMotionDecision.ALREADY_CONSUMED,
            gate.evaluate("order_A", FoodAppMotionConfig.Default),
        )
        assertEquals("order_B", gate.lastConsumedEventKey)

        // A legitimate repeat action with a distinct nonce MUST play once.
        val repeatNonce = gate.evaluateHandle("order_A#retry2", FoodAppMotionConfig.Default)
        assertEquals(OneShotMotionDecision.PLAY_ONCE, repeatNonce.decision)
        repeatNonce.markCompleted()
        assertEquals(
            OneShotMotionDecision.ALREADY_CONSUMED,
            gate.evaluate("order_A#retry2", FoodAppMotionConfig.Default),
        )

        // Restoring from lastConsumedEventKey or full persisted copy never replays consumed events.
        val restoredFull = gate.restorePersistedCopy()
        assertEquals(
            OneShotMotionDecision.ALREADY_CONSUMED,
            restoredFull.evaluate("order_A", FoodAppMotionConfig.Default),
        )
        assertEquals(
            OneShotMotionDecision.ALREADY_CONSUMED,
            restoredFull.evaluate("order_B", FoodAppMotionConfig.Default),
        )
    }

    @Test
    fun oneShotMotionGate_enforcesBoundedHistoryAndSessionIsolation() {
        val sessionA = MotionSessionKey(ownerKey = "uid_a", sessionGeneration = 1L)
        val sessionB = MotionSessionKey(ownerKey = "uid_b", sessionGeneration = 2L)
        val gate = OneShotMotionGate(maxTrackedEvents = 3, initialSessionKey = sessionA)

        val handleA1 = gate.evaluateHandle("ev_1", FoodAppMotionConfig.Default, sessionA)
        assertEquals(OneShotMotionDecision.PLAY_ONCE, handleA1.decision)
        assertEquals(
            OneShotMotionDecision.PLAY_ONCE,
            gate.evaluate("ev_2", FoodAppMotionConfig.Default, sessionA),
        )
        assertEquals(
            OneShotMotionDecision.PLAY_ONCE,
            gate.evaluate("ev_3", FoodAppMotionConfig.Default, sessionA),
        )
        assertEquals(listOf("ev_1", "ev_2", "ev_3"), gate.consumedEventKeys)

        // Adding a 4th event evicts oldest ("ev_1") so SavedState stays bounded at
        // maxTrackedEvents.
        assertEquals(
            OneShotMotionDecision.PLAY_ONCE,
            gate.evaluate("ev_4", FoodAppMotionConfig.Default, sessionA),
        )
        assertEquals(listOf("ev_2", "ev_3", "ev_4"), gate.consumedEventKeys)

        // Switching to session B scrubs all of A's consumed keys and rejects A's late callback.
        val handleB = gate.evaluateHandle("ev_b1", FoodAppMotionConfig.Default, sessionB)
        assertEquals(OneShotMotionDecision.PLAY_ONCE, handleB.decision)
        assertEquals(listOf("ev_b1"), gate.consumedEventKeys)
        assertEquals(sessionB, gate.activeSessionKey)

        // Late callback from session A must NOT complete or corrupt session B's active playback.
        handleA1.markCompleted()
        assertEquals("ev_b1", gate.activeEventKey)
        assertEquals(
            OneShotMotionDecision.PLAY_ONCE,
            gate.evaluate("ev_b1", FoodAppMotionConfig.Default, sessionB),
        )

        // Disabling motion mid-play stops playback and re-enabling does not replay.
        assertEquals(
            OneShotMotionDecision.ALREADY_CONSUMED,
            gate.evaluate("ev_b1", FoodAppMotionConfig.Disabled, sessionB),
        )
        assertEquals(
            OneShotMotionDecision.ALREADY_CONSUMED,
            gate.evaluate("ev_b1", FoodAppMotionConfig.Default, sessionB),
        )
    }

    @Test
    fun oneShotMotionGate_enforcesUnified1To32CapacityBoundsAndPreservesWindowOnRestore() {
        // Boundary 0 and negative values MUST be rejected uniformly.
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            OneShotMotionGate(maxTrackedEvents = 0)
        }
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            OneShotMotionGate(maxTrackedEvents = -1)
        }

        // Boundary 33 (> MAX_TRACKED_EVENTS = 32) MUST be rejected so RAM and Saver never diverge.
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            OneShotMotionGate(maxTrackedEvents = 33)
        }

        // Boundary 1: retains exactly 1 event before & after restore; stale callback after eviction
        // cannot finish a fresh playback of the re-introduced key.
        val session = MotionSessionKey(ownerKey = "guest_cap", sessionGeneration = 1L)
        val gate1 = OneShotMotionGate(maxTrackedEvents = 1, initialSessionKey = session)
        val firstHandleA = gate1.evaluateHandle("eventA", FoodAppMotionConfig.Default, session)
        assertEquals(OneShotMotionDecision.PLAY_ONCE, firstHandleA.decision)

        // Evict eventA with eventB in a 1-slot window.
        val handleB = gate1.evaluateHandle("eventB", FoodAppMotionConfig.Default, session)
        assertEquals(OneShotMotionDecision.PLAY_ONCE, handleB.decision)
        handleB.markCompleted()
        val restored1 = gate1.restorePersistedCopy()
        assertEquals(
            OneShotMotionDecision.ALREADY_CONSUMED,
            restored1.evaluate("eventB", FoodAppMotionConfig.Default, session),
        )

        // Re-introducing eventA after eviction mints a new playbackToken; stale callback from the
        // first playback must NOT complete the new active playback.
        val secondHandleA = gate1.evaluateHandle("eventA", FoodAppMotionConfig.Default, session)
        assertEquals(OneShotMotionDecision.PLAY_ONCE, secondHandleA.decision)
        firstHandleA.markCompleted()
        assertEquals("eventA", gate1.activeEventKey)
        secondHandleA.markCompleted()
        assertNull(gate1.activeEventKey)

        // Boundary 32: retains all 32 keys both before AND after state restoration.
        val gate32 = OneShotMotionGate(maxTrackedEvents = 32, initialSessionKey = session)
        for (i in 0 until 32) {
            val h = gate32.evaluateHandle("event$i", FoodAppMotionConfig.Default, session)
            assertEquals(OneShotMotionDecision.PLAY_ONCE, h.decision)
            h.markCompleted()
        }
        assertEquals(32, gate32.consumedEventKeys.size)
        assertEquals(
            OneShotMotionDecision.ALREADY_CONSUMED,
            gate32.evaluate("event0", FoodAppMotionConfig.Default, session),
        )
        val restored32 = gate32.restorePersistedCopy()
        for (i in 0 until 32) {
            assertEquals(
                "Expected event$i preserved after restore at capacity 32",
                OneShotMotionDecision.ALREADY_CONSUMED,
                restored32.evaluate("event$i", FoodAppMotionConfig.Default, session),
            )
        }
    }

    @Test
    fun homeRefreshCache_keepsSuccessOnlyOnDirectRefreshAndClearsOnEmptyOrError() {
        val cache = HomeRefreshCache<String>()

        assertEquals(UiState.Loading, cache.resolve(UiState.Loading))

        val firstList = listOf("food_001", "food_002")
        assertEquals(UiState.Success(firstList), cache.resolve(UiState.Success(firstList)))
        assertEquals(UiState.Success(firstList), cache.resolve(UiState.Loading))

        assertEquals(UiState.Empty, cache.resolve(UiState.Empty))
        assertEquals(UiState.Loading, cache.resolve(UiState.Loading))

        val secondList = listOf("food_003")
        assertEquals(UiState.Success(secondList), cache.resolve(UiState.Success(secondList)))
        val err = UiState.Error(android.R.string.unknownName)
        assertEquals(err, cache.resolve(err))
        assertEquals(UiState.Loading, cache.resolve(UiState.Loading))
    }

    @Test
    fun resolveCustomerBottomTab_mapsAllCustomerRoutesDeterministically() {
        assertEquals(BOTTOM_NAV_HOME, resolveCustomerBottomTab(Screen.Home.route))
        assertEquals(BOTTOM_NAV_CART, resolveCustomerBottomTab(Screen.Cart.route))
        assertEquals(BOTTOM_NAV_FAVORITE, resolveCustomerBottomTab(Screen.Favorites.route))
        assertEquals(BOTTOM_NAV_ORDER, resolveCustomerBottomTab(Screen.Orders.route))
        assertEquals(BOTTOM_NAV_PROFILE, resolveCustomerBottomTab(Screen.Profile.route))
        assertEquals(BOTTOM_NAV_HOME, resolveCustomerBottomTab(Screen.Search.route))
        assertEquals(BOTTOM_NAV_HOME, resolveCustomerBottomTab(null))
    }

    @Test
    fun foodSharedImageKey_isDeterministicAndDistinctPerOriginAndFoodId() {
        assertEquals("food_image_default_food_001", foodSharedImageKey("food_001"))
        assertEquals(
            "food_image_home_best_selling_food_001",
            foodSharedImageKey("food_001", FoodSharedImageOrigin.HOME_BEST_SELLING),
        )
        assertEquals(
            "food_image_home_featured_food_001",
            foodSharedImageKey("food_001", FoodSharedImageOrigin.HOME_FEATURED),
        )
        // Same foodId displayed in both Home sections never collides on shared-element key.
        assertNotEquals(
            foodSharedImageKey("food_001", FoodSharedImageOrigin.HOME_BEST_SELLING),
            foodSharedImageKey("food_001", FoodSharedImageOrigin.HOME_FEATURED),
        )
        assertNotEquals(
            foodSharedImageKey("food_001", FoodSharedImageOrigin.SEARCH),
            foodSharedImageKey("food_001", FoodSharedImageOrigin.FAVORITES),
        )
        assertNotEquals(foodSharedImageKey("food_001"), foodSharedImageKey("food_002"))
        // Blank origin normalizes cleanly to default.
        assertEquals(
            foodSharedImageKey("food_001", FoodSharedImageOrigin.DEFAULT),
            foodSharedImageKey("food_001", "   "),
        )
        // Screen.Detail encodes optional origin cleanly while preserving default calls.
        assertEquals("detail/food_001?origin=default", Screen.Detail.path("food_001"))
        assertEquals(
            "detail/food_001?origin=home_best_selling",
            Screen.Detail.path("food_001", FoodSharedImageOrigin.HOME_BEST_SELLING),
        )
    }

    @Test
    fun shouldEnableFoodSharedElement_gatesOnCoilReadinessVisibilityMotionPolicyAndValidUri() {
        val validUri = "file:///android_asset/food/food_008_four_cheese_pizza.jpg"
        // Ready + visible + FULL + scopes -> enabled
        assertTrue(
            shouldEnableFoodSharedElement(
                motionConfig = FoodAppMotionConfig.Default,
                hasSharedScopes = true,
                foodId = "food_008",
                safeImageUri = validUri,
                isImageReady = true,
                deferUntilVisible = true,
                isVisibleInViewport = true,
            )
        )
        // Loading / Error / placeholder (isImageReady == false) -> strictly disabled
        assertFalse(
            shouldEnableFoodSharedElement(
                motionConfig = FoodAppMotionConfig.Default,
                hasSharedScopes = true,
                foodId = "food_008",
                safeImageUri = validUri,
                isImageReady = false,
                deferUntilVisible = false,
                isVisibleInViewport = true,
            )
        )
        // Null or blank safeImageUri -> disabled
        assertFalse(
            shouldEnableFoodSharedElement(
                motionConfig = FoodAppMotionConfig.Default,
                hasSharedScopes = true,
                foodId = "food_008",
                safeImageUri = null,
                isImageReady = true,
                deferUntilVisible = false,
                isVisibleInViewport = true,
            )
        )
        // Off-viewport card when deferred -> disabled
        assertFalse(
            shouldEnableFoodSharedElement(
                motionConfig = FoodAppMotionConfig.Default,
                hasSharedScopes = true,
                foodId = "food_008",
                safeImageUri = validUri,
                isImageReady = true,
                deferUntilVisible = true,
                isVisibleInViewport = false,
            )
        )
        // REDUCED and OFF motion policies -> strictly disabled
        assertFalse(
            shouldEnableFoodSharedElement(
                motionConfig = FoodAppMotionConfig(reduceMotionPreferred = true),
                hasSharedScopes = true,
                foodId = "food_008",
                safeImageUri = validUri,
                isImageReady = true,
                deferUntilVisible = false,
                isVisibleInViewport = true,
            )
        )
        assertFalse(
            shouldEnableFoodSharedElement(
                motionConfig = FoodAppMotionConfig.Disabled,
                hasSharedScopes = true,
                foodId = "food_008",
                safeImageUri = validUri,
                isImageReady = true,
                deferUntilVisible = false,
                isVisibleInViewport = true,
            )
        )
        // Missing shared transition / animated visibility scopes -> disabled
        assertFalse(
            shouldEnableFoodSharedElement(
                motionConfig = FoodAppMotionConfig.Default,
                hasSharedScopes = false,
                foodId = "food_008",
                safeImageUri = validUri,
                isImageReady = true,
                deferUntilVisible = false,
                isVisibleInViewport = true,
            )
        )
    }

    @Test
    fun resolveFreeShippingProgress_requiresVerifiedSettingsAndApplicableThreshold() {
        val verifiedSettings =
            StoreSettings(
                storeName = "Love Food",
                address = "125 NTMK",
                phone = "0901234567",
                isAcceptingOrders = true,
                openingTime = "08:00",
                closingTime = "22:00",
                timezone = "Asia/Ho_Chi_Minh",
                shippingFeeVnd = 15_000L,
                freeShippingThresholdVnd = 150_000L,
                minimumOrderVnd = 30_000L,
                estimatedPreparationMinutes = 20,
                updatedAt = 1L,
            )
        val baseEstimate =
            CartEstimateSummary(
                lineCount = 1,
                totalQuantity = 1,
                savedSubtotalVnd = 75_000L,
                liveSubtotalVnd = 75_000L,
                hasPriceDifference = false,
                hasOverflow = false,
                shippingStatus = CartShippingEstimateStatus.VERIFIED,
                shippingFeeVnd = 15_000L,
                estimatedTotalVnd = 90_000L,
                isFreeShippingApplied = false,
                amountToFreeShippingVnd = 75_000L,
                freeShippingThresholdVnd = 150_000L,
                amountToMinimumOrderVnd = 0L,
                minimumOrderVnd = 30_000L,
            )

        // Partial progress (50%)
        val partial =
            resolveFreeShippingProgress(
                estimate = baseEstimate,
                storeSettingsState = StoreSettingsUiState.Success(verifiedSettings),
            )
        assertEquals(0.5f, partial!!.progress, 0.001f)
        assertEquals(50, partial.percent)
        assertEquals(75_000L, partial.remainingVnd)
        assertFalse(partial.isAchieved)

        // Achieved (100%)
        val achieved =
            resolveFreeShippingProgress(
                estimate =
                    baseEstimate.copy(
                        savedSubtotalVnd = 180_000L,
                        liveSubtotalVnd = 180_000L,
                        shippingFeeVnd = 0L,
                        estimatedTotalVnd = 180_000L,
                        isFreeShippingApplied = true,
                        amountToFreeShippingVnd = 0L,
                    ),
                storeSettingsState = StoreSettingsUiState.Success(verifiedSettings),
            )
        assertEquals(1f, achieved!!.progress, 0.001f)
        assertEquals(100, achieved.percent)
        assertEquals(0L, achieved.remainingVnd)
        assertTrue(achieved.isAchieved)

        // Hidden whenever settings or menu/items are unverified, loading, error, missing, or
        // shipping is already unconditionally free / threshold disabled / overflowed
        assertNull(resolveFreeShippingProgress(baseEstimate, StoreSettingsUiState.Loading))
        assertNull(resolveFreeShippingProgress(baseEstimate, StoreSettingsUiState.Empty))
        assertNull(
            resolveFreeShippingProgress(
                baseEstimate,
                StoreSettingsUiState.Error(android.R.string.unknownName),
            )
        )
        assertNull(
            resolveFreeShippingProgress(
                baseEstimate.copy(
                    shippingStatus = CartShippingEstimateStatus.UNVERIFIED_MENU_OR_ITEMS
                ),
                StoreSettingsUiState.Success(verifiedSettings),
            )
        )
        assertNull(
            resolveFreeShippingProgress(
                baseEstimate.copy(hasOverflow = true),
                StoreSettingsUiState.Success(verifiedSettings),
            )
        )
        assertNull(
            resolveFreeShippingProgress(
                baseEstimate,
                StoreSettingsUiState.Success(verifiedSettings.copy(shippingFeeVnd = 0L)),
            )
        )
        assertNull(
            resolveFreeShippingProgress(
                baseEstimate,
                StoreSettingsUiState.Success(verifiedSettings.copy(freeShippingThresholdVnd = 0L)),
            )
        )
    }
}
