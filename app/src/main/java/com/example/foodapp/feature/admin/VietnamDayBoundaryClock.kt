package com.example.foodapp.feature.admin

import com.example.foodapp.domain.model.AdminAnalyticsEngine
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow

/**
 * Lifecycle-aware, zero-polling flow of Vietnam (`Asia/Ho_Chi_Minh`) calendar day start timestamps
 * (`00:00:00.000`).
 * - Emits immediately for the current estimated server time (`clockMillis() + serverTimeOffset`).
 * - Suspends via `delay(millisUntilNextMidnight)` until the exact next Vietnam midnight rather than
 *   polling periodically.
 * - Re-evaluates immediately when [serverTimeOffsetMillis], [isAppInForeground], or
 *   [clockRefreshEpoch] (foreground resume or system clock/date/timezone change) updates.
 * - Deduplicates via [distinctUntilChanged] so same-day offset jitter or foreground resumes never
 *   trigger redundant recomputations or UI recompositions.
 * - Cancels automatically when upstream collection stops (e.g. `sessionScopedStateIn`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun observeVietnamDayBoundaryTicks(
    serverTimeOffsetMillis: StateFlow<Long?>,
    isAppInForeground: StateFlow<Boolean>,
    clockRefreshEpoch: StateFlow<Long>,
    clockMillis: () -> Long,
    timeZoneId: String = AdminAnalyticsEngine.VIETNAM_TIMEZONE_ID,
): Flow<Long> =
    combine(serverTimeOffsetMillis, isAppInForeground, clockRefreshEpoch) { offset, _, _ ->
            offset ?: 0L
        }
        .flatMapLatest { offsetMillis ->
            flow {
                while (true) {
                    val estimatedNow = clockMillis() + offsetMillis
                    val currentDayStart =
                        AdminAnalyticsEngine.todayStartMillis(
                            nowMillis = estimatedNow,
                            timeZoneId = timeZoneId,
                        )
                    emit(currentDayStart)
                    val waitMillis =
                        AdminAnalyticsEngine.millisUntilNextMidnight(
                            nowMillis = estimatedNow,
                            timeZoneId = timeZoneId,
                        )
                    delay(waitMillis)
                    val afterDelayNow = clockMillis() + offsetMillis
                    if (afterDelayNow <= estimatedNow) {
                        // Frozen clock (e.g., deterministic unit test with constant clockMillis):
                        // do not spin in advanceUntilIdle(); wait for offset/foreground/time
                        // signal.
                        break
                    }
                }
            }
        }
        .distinctUntilChanged()
