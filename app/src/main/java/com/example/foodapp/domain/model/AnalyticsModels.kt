package com.example.foodapp.domain.model

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

enum class AnalyticsTimeRange {
    TODAY,
    LAST_7_DAYS,
    THIS_WEEK,
    THIS_MONTH,
    ALL_TIME,
}

data class DailyRevenuePoint(
    val dayStartMillis: Long,
    val dayEndExclusiveMillis: Long,
    val labelDdMm: String,
    val revenueVnd: Long,
    val completedOrderCount: Int,
)

data class RankedBestSellingFood(
    val rank: Int,
    val foodId: String,
    val foodName: String,
    val imagePath: String,
    val soldCount: Long,
    val revenueContributionVnd: Long,
    val isCurrentlyActive: Boolean,
    val isCurrentlyAvailable: Boolean,
)

data class PublicBestSellingEvaluation(
    val bestSellingMap: Map<String, Long>,
    val invalidOrderCount: Int,
    val eligibleOrderCount: Int,
)

data class AdminDashboardSnapshot(
    val todayRevenueVnd: Long,
    val todayCompletedPaidOrders: Int,
    val todayTotalOrders: Int,
    val totalOrdersAllTime: Int,
    val statusCounts: Map<OrderStatus, Int>,
    val outOfStockFoodCount: Int,
    val top5BestSelling: List<RankedBestSellingFood>,
    val skippedMalformedOrderCount: Int,
)

data class AdminAnalyticsSnapshot(
    val selectedRange: AnalyticsTimeRange,
    val todayRevenueVnd: Long,
    val todayCompletedPaidOrders: Int,
    val weekRevenueVnd: Long,
    val weekCompletedPaidOrders: Int,
    val monthRevenueVnd: Long,
    val monthCompletedPaidOrders: Int,
    val last7DaysRevenue: List<DailyRevenuePoint>,
    val rangeRevenueVnd: Long,
    val rangeCompletedPaidOrders: Int,
    val rangeAverageOrderValueVnd: Long,
    val rangeTotalOperationalOrders: Int,
    val rangeCancelledOrders: Int,
    val rangeRejectedOrders: Int,
    val rangeDeliveryFailedOrders: Int,
    val rangeCancellationRatePercent: Double,
    val rangeStatusCounts: Map<OrderStatus, Int>,
    val rangeBestSellingFoods: List<RankedBestSellingFood>,
    val skippedMalformedOrderCount: Int,
)

/**
 * Pure Kotlin, API 24-compatible (`java.util.Calendar` + `java.util.TimeZone`) analytics and
 * BestSelling aggregation engine anchored strictly to `Asia/Ho_Chi_Minh` (UTC+7).
 *
 * Key invariants:
 * - Revenue & BestSelling strictly include ONLY deduplicated orders where `status == COMPLETED` and
 *   `paymentStatus == PAID` with valid `completedAt > 0`, `paidAt > 0`, valid totals, and valid
 *   line items, grouped by `completedAt`.
 * - Operational metrics (total orders, status breakdown, cancellation rate) include deduplicated
 *   valid orders across all 8 [OrderStatus] values, grouped by `createdAt`.
 * - All VND sums use overflow-safe saturating `Long` addition; division by zero returns `0L`/`0.0`.
 */
object AdminAnalyticsEngine {
    const val VIETNAM_TIMEZONE_ID: String = "Asia/Ho_Chi_Minh"
    private val FIREBASE_FORBIDDEN_KEY_CHARS = Regex("[.\$#\\[\\]/\\u0000-\\u001F\\u007F]")
    private const val MAX_FIREBASE_KEY_LENGTH = 100
    private const val DAYS_IN_REVENUE_CHART = 7
    private const val TOP_DASHBOARD_LIMIT = 5

    internal data class TimeWindow(val startInclusive: Long, val endExclusive: Long) {
        fun contains(timestampMillis: Long): Boolean =
            timestampMillis in startInclusive until endExclusive
    }

    internal data class DeduplicatedOrders(
        val validOperationalOrders: List<Order>,
        val skippedMalformedCount: Int,
    )

    fun addSaturatingVnd(a: Long, b: Long): Long {
        if (b <= 0L) return a.coerceAtLeast(0L)
        if (a <= 0L) return b
        return if (a > Long.MAX_VALUE - b) Long.MAX_VALUE else a + b
    }

    fun averageOrderValueVnd(totalRevenueVnd: Long, completedOrderCount: Int): Long {
        if (completedOrderCount <= 0 || totalRevenueVnd <= 0L) return 0L
        val count = completedOrderCount.toLong()
        val quotient = totalRevenueVnd / count
        val remainder = totalRevenueVnd % count
        return if (remainder >= count - remainder && quotient < Long.MAX_VALUE) {
            quotient + 1L
        } else {
            quotient
        }
    }

    fun cancellationRatePercent(cancelledCount: Int, totalOperationalCount: Int): Double {
        if (totalOperationalCount <= 0 || cancelledCount <= 0) return 0.0
        val raw = (cancelledCount.toDouble() * 100.0) / totalOperationalCount.toDouble()
        return raw.coerceIn(0.0, 100.0)
    }

    fun isValidFirebaseFoodKey(foodId: String): Boolean {
        val clean = foodId.trim()
        return clean.isNotEmpty() &&
            clean.length <= MAX_FIREBASE_KEY_LENGTH &&
            !FIREBASE_FORBIDDEN_KEY_CHARS.containsMatchIn(clean)
    }

    fun isValidOrderItem(item: OrderItem): Boolean {
        if (!isValidFirebaseFoodKey(item.foodId)) return false
        if (item.foodName.trim().isEmpty()) return false
        if (item.unitPriceVnd <= 0L) return false
        if (!CartRules.isValidLineQuantity(item.quantity)) return false
        val expectedLine =
            CartRules.multiplyExactVndOrNull(item.unitPriceVnd, item.quantity) ?: return false
        return item.lineTotalVnd == expectedLine
    }

    /**
     * Computes the exact sum of `item.lineTotalVnd` across all items using overflow-checked `Long`
     * arithmetic (`CartRules.addExactVndOrNull`). Returns `null` if [items] is empty, any item is
     * invalid, or the sum overflows `Long.MAX_VALUE` (never saturates during validation).
     */
    fun computeExactItemsSubtotalOrNull(items: List<OrderItem>): Long? {
        if (items.isEmpty()) return null
        var computedSubtotal = 0L
        for (item in items) {
            if (!isValidOrderItem(item)) return null
            computedSubtotal =
                CartRules.addExactVndOrNull(computedSubtotal, item.lineTotalVnd) ?: return null
        }
        return computedSubtotal.takeIf { it > 0L }
    }

    /**
     * Single source of truth for order monetary integrity across both Data (`OrderSnapshotMapper`)
     * and Domain (`AdminAnalyticsEngine`):
     * - `items` non-empty and every item satisfies [isValidOrderItem]
     * - `subtotalVnd == sum(item.lineTotalVnd)` (exact `Long`, no overflow)
     * - `shippingFeeVnd >= 0L`
     * - `totalAmountVnd == subtotalVnd + shippingFeeVnd` (exact `Long`, no overflow)
     */
    fun isValidOrderMoneyAndItems(
        subtotalVnd: Long,
        shippingFeeVnd: Long,
        totalAmountVnd: Long,
        items: List<OrderItem>,
    ): Boolean {
        if (subtotalVnd <= 0L || shippingFeeVnd < 0L || totalAmountVnd <= 0L) return false
        val computedSubtotal = computeExactItemsSubtotalOrNull(items) ?: return false
        if (computedSubtotal != subtotalVnd) return false
        val expectedTotal = CartRules.addExactVndOrNull(subtotalVnd, shippingFeeVnd) ?: return false
        return expectedTotal == totalAmountVnd
    }

    /**
     * Single source of truth for payment/status/timestamp consistency across Data and Domain:
     * - `createdAt > 0L`; any non-null `paidAt`/`completedAt` must be `> 0L`.
     * - `COMPLETED` requires `completedAt != null`, `paymentStatus == PAID`, and `paidAt != null`.
     *     - For COD: requires `createdAt <= paidAt <= completedAt` (accepts `paidAt < completedAt`
     *       and `paidAt == completedAt`, while rejecting completion before creation or payment
     *       after completion).
     *     - For non-COD prepaid methods: requires `createdAt <= completedAt && paidAt <=
     *       completedAt` (preserving valid prepaid flows without imposing premature
     *       payment-before-create rules).
     * - Non-`COMPLETED` statuses must have `completedAt == null`; for COD they must be `UNPAID`
     *   with `paidAt == null`, while prepaid non-COD methods must be `PAID` with `paidAt != null`.
     */
    fun isConsistentOrderPaymentAndTimestamps(
        status: OrderStatus,
        paymentMethod: PaymentMethod,
        paymentStatus: PaymentStatus,
        createdAt: Long,
        paidAt: Long?,
        completedAt: Long?,
    ): Boolean {
        if (createdAt <= 0L) return false
        if (paidAt != null && paidAt <= 0L) return false
        if (completedAt != null && completedAt <= 0L) return false
        return if (status == OrderStatus.COMPLETED) {
            if (completedAt == null || paymentStatus != PaymentStatus.PAID || paidAt == null) {
                false
            } else if (paymentMethod == PaymentMethod.COD) {
                createdAt <= paidAt && paidAt <= completedAt
            } else {
                createdAt <= completedAt && paidAt <= completedAt
            }
        } else {
            if (completedAt != null) return false
            if (paymentMethod == PaymentMethod.COD) {
                paymentStatus == PaymentStatus.UNPAID && paidAt == null
            } else {
                paymentStatus == PaymentStatus.PAID && paidAt != null
            }
        }
    }

    fun isValidOperationalOrder(order: Order): Boolean {
        val cleanId = order.orderId.trim()
        if (cleanId.isEmpty() || order.userId.trim().isEmpty()) return false
        if (
            !isConsistentOrderPaymentAndTimestamps(
                status = order.status,
                paymentMethod = order.paymentMethod,
                paymentStatus = order.paymentStatus,
                createdAt = order.createdAt,
                paidAt = order.paidAt,
                completedAt = order.completedAt,
            )
        ) {
            return false
        }
        return isValidOrderMoneyAndItems(
            subtotalVnd = order.subtotalVnd,
            shippingFeeVnd = order.shippingFeeVnd,
            totalAmountVnd = order.totalAmountVnd,
            items = order.items,
        )
    }

    fun isRevenueEligibleOrder(order: Order): Boolean {
        if (!isValidOperationalOrder(order)) return false
        if (order.status != OrderStatus.COMPLETED) return false
        if (order.paymentStatus != PaymentStatus.PAID) return false
        val completedAt = order.completedAt ?: return false
        val paidAt = order.paidAt ?: return false
        return completedAt > 0L && paidAt > 0L && order.totalAmountVnd > 0L
    }

    internal fun deduplicateAndValidate(orders: List<Order>): DeduplicatedOrders {
        val seenIds = HashSet<String>(orders.size)
        val valid = ArrayList<Order>(orders.size)
        var skipped = 0
        for (order in orders) {
            val cleanId = order.orderId.trim()
            if (cleanId.isEmpty()) {
                skipped++
                continue
            }
            if (!seenIds.add(cleanId)) {
                // Defensive deduplication: never double-count the same orderId.
                continue
            }
            if (isValidOperationalOrder(order)) {
                valid.add(order)
            } else {
                skipped++
            }
        }
        return DeduplicatedOrders(validOperationalOrders = valid, skippedMalformedCount = skipped)
    }

    /**
     * Evaluates the full server order set for `PublicStats/BestSelling` synchronization, returning
     * both the aggregated `{ foodId -> soldCount }` map and
     * [PublicBestSellingEvaluation.invalidOrderCount] so callers can distinguish:
     * - Clean valid dataset with eligible orders -> safe to replace table
     * - Clean valid dataset with 0 eligible orders and `invalidOrderCount == 0` -> safe to clear
     * - Any malformed, inconsistent, or missing-timestamp record (`invalidOrderCount > 0`), even
     *   when mixed with valid orders -> MUST preserve previous table and report error for retry.
     */
    fun evaluatePublicBestSelling(orders: List<Order>): PublicBestSellingEvaluation {
        val dedup = deduplicateAndValidate(orders)
        val revenueOrders = dedup.validOperationalOrders.filter(::isRevenueEligibleOrder)
        if (revenueOrders.isEmpty()) {
            return PublicBestSellingEvaluation(
                bestSellingMap = emptyMap(),
                invalidOrderCount = dedup.skippedMalformedCount,
                eligibleOrderCount = 0,
            )
        }

        val totals = HashMap<String, Long>()
        for (order in revenueOrders) {
            for (item in order.items) {
                val foodId = item.foodId.trim()
                if (!isValidFirebaseFoodKey(foodId)) continue
                val prev = totals[foodId] ?: 0L
                totals[foodId] = addSaturatingVnd(prev, item.quantity.toLong())
            }
        }
        val sortedEntries =
            totals.entries
                .filter { it.value > 0L }
                .sortedWith(
                    compareByDescending<Map.Entry<String, Long>> { it.value }.thenBy { it.key }
                )
        val ordered = LinkedHashMap<String, Long>(sortedEntries.size)
        for ((foodId, soldCount) in sortedEntries) {
            ordered[foodId] = soldCount
        }
        return PublicBestSellingEvaluation(
            bestSellingMap = ordered,
            invalidOrderCount = dedup.skippedMalformedCount,
            eligibleOrderCount = revenueOrders.size,
        )
    }

    /**
     * Computes the authoritative all-time `PublicStats/BestSelling` map `{ foodId -> soldCount }`
     * strictly from revenue-eligible (`COMPLETED + PAID`) deduplicated orders across all time,
     * summing quantities across every line (including multiple lines with different notes).
     *
     * Never affected by Analytics time range filters.
     */
    fun computePublicBestSellingMap(orders: List<Order>): Map<String, Long> =
        evaluatePublicBestSelling(orders).bestSellingMap

    fun countOutOfStockFoods(foods: List<Food>, categories: List<Category>): Int {
        if (foods.isEmpty()) return 0
        val validCategoryIds = categories.mapTo(HashSet(categories.size)) { it.id }
        return foods.count { food ->
            food.isActive &&
                !food.isAvailable &&
                (validCategoryIds.isEmpty() || food.categoryId in validCategoryIds)
        }
    }

    fun computeDashboard(
        orders: List<Order>,
        foods: List<Food>,
        categories: List<Category>,
        nowMillis: Long,
        timeZoneId: String = VIETNAM_TIMEZONE_ID,
    ): AdminDashboardSnapshot {
        val tz = resolveTimeZone(timeZoneId)
        val todayWindow = todayWindow(nowMillis, tz)
        val dedup = deduplicateAndValidate(orders)
        val operational = dedup.validOperationalOrders
        val revenueEligible = operational.filter(::isRevenueEligibleOrder)

        var todayRevenueVnd = 0L
        var todayCompletedPaidOrders = 0
        for (order in revenueEligible) {
            val completedAt = order.completedAt ?: continue
            if (todayWindow.contains(completedAt)) {
                todayRevenueVnd = addSaturatingVnd(todayRevenueVnd, order.totalAmountVnd)
                todayCompletedPaidOrders++
            }
        }

        val todayTotalOrders = operational.count { todayWindow.contains(it.createdAt) }
        val statusCounts = buildStatusCountMap(operational)
        val outOfStockCount = countOutOfStockFoods(foods = foods, categories = categories)
        val top5 =
            rankBestSellingFoods(revenueOrders = revenueEligible, foods = foods)
                .take(TOP_DASHBOARD_LIMIT)

        return AdminDashboardSnapshot(
            todayRevenueVnd = todayRevenueVnd,
            todayCompletedPaidOrders = todayCompletedPaidOrders,
            todayTotalOrders = todayTotalOrders,
            totalOrdersAllTime = operational.size,
            statusCounts = statusCounts,
            outOfStockFoodCount = outOfStockCount,
            top5BestSelling = top5,
            skippedMalformedOrderCount = dedup.skippedMalformedCount,
        )
    }

    fun computeAnalytics(
        orders: List<Order>,
        foods: List<Food>,
        selectedRange: AnalyticsTimeRange,
        nowMillis: Long,
        timeZoneId: String = VIETNAM_TIMEZONE_ID,
    ): AdminAnalyticsSnapshot {
        val tz = resolveTimeZone(timeZoneId)
        val todayWin = todayWindow(nowMillis, tz)
        val weekWin = thisWeekWindow(nowMillis, tz)
        val monthWin = thisMonthWindow(nowMillis, tz)
        val rangeWin = windowForRange(selectedRange, nowMillis, tz)
        val sevenDayWindows = last7DayWindows(nowMillis, tz)

        val dedup = deduplicateAndValidate(orders)
        val operational = dedup.validOperationalOrders
        val revenueEligible = operational.filter(::isRevenueEligibleOrder)

        var todayRevenue = 0L
        var todayPaidCount = 0
        var weekRevenue = 0L
        var weekPaidCount = 0
        var monthRevenue = 0L
        var monthPaidCount = 0
        var rangeRevenue = 0L
        var rangePaidCount = 0

        val dayRevenues = LongArray(DAYS_IN_REVENUE_CHART)
        val dayCounts = IntArray(DAYS_IN_REVENUE_CHART)
        val rangeRevenueOrders = ArrayList<Order>()

        for (order in revenueEligible) {
            val completedAt = order.completedAt ?: continue
            if (todayWin.contains(completedAt)) {
                todayRevenue = addSaturatingVnd(todayRevenue, order.totalAmountVnd)
                todayPaidCount++
            }
            if (weekWin.contains(completedAt)) {
                weekRevenue = addSaturatingVnd(weekRevenue, order.totalAmountVnd)
                weekPaidCount++
            }
            if (monthWin.contains(completedAt)) {
                monthRevenue = addSaturatingVnd(monthRevenue, order.totalAmountVnd)
                monthPaidCount++
            }
            if (rangeWin == null || rangeWin.contains(completedAt)) {
                rangeRevenue = addSaturatingVnd(rangeRevenue, order.totalAmountVnd)
                rangePaidCount++
                rangeRevenueOrders.add(order)
            }
            for (idx in sevenDayWindows.indices) {
                if (sevenDayWindows[idx].contains(completedAt)) {
                    dayRevenues[idx] = addSaturatingVnd(dayRevenues[idx], order.totalAmountVnd)
                    dayCounts[idx]++
                    break
                }
            }
        }

        val labelFormatter = SimpleDateFormat("dd/MM", Locale.US).apply { timeZone = tz }
        val last7Days =
            sevenDayWindows.mapIndexed { idx, win ->
                DailyRevenuePoint(
                    dayStartMillis = win.startInclusive,
                    dayEndExclusiveMillis = win.endExclusive,
                    labelDdMm = labelFormatter.format(Date(win.startInclusive)),
                    revenueVnd = dayRevenues[idx],
                    completedOrderCount = dayCounts[idx],
                )
            }

        val rangeOperational =
            if (rangeWin == null) {
                operational
            } else {
                operational.filter { rangeWin.contains(it.createdAt) }
            }
        val rangeStatusCounts = buildStatusCountMap(rangeOperational)
        val cancelled = rangeStatusCounts[OrderStatus.CANCELLED] ?: 0
        val rejected = rangeStatusCounts[OrderStatus.REJECTED] ?: 0
        val deliveryFailed = rangeStatusCounts[OrderStatus.DELIVERY_FAILED] ?: 0

        val aov = averageOrderValueVnd(rangeRevenue, rangePaidCount)
        val cancelRate = cancellationRatePercent(cancelled, rangeOperational.size)
        val rangeBestSelling =
            rankBestSellingFoods(revenueOrders = rangeRevenueOrders, foods = foods)

        return AdminAnalyticsSnapshot(
            selectedRange = selectedRange,
            todayRevenueVnd = todayRevenue,
            todayCompletedPaidOrders = todayPaidCount,
            weekRevenueVnd = weekRevenue,
            weekCompletedPaidOrders = weekPaidCount,
            monthRevenueVnd = monthRevenue,
            monthCompletedPaidOrders = monthPaidCount,
            last7DaysRevenue = last7Days,
            rangeRevenueVnd = rangeRevenue,
            rangeCompletedPaidOrders = rangePaidCount,
            rangeAverageOrderValueVnd = aov,
            rangeTotalOperationalOrders = rangeOperational.size,
            rangeCancelledOrders = cancelled,
            rangeRejectedOrders = rejected,
            rangeDeliveryFailedOrders = deliveryFailed,
            rangeCancellationRatePercent = cancelRate,
            rangeStatusCounts = rangeStatusCounts,
            rangeBestSellingFoods = rangeBestSelling,
            skippedMalformedOrderCount = dedup.skippedMalformedCount,
        )
    }

    internal fun rankBestSellingFoods(
        revenueOrders: List<Order>,
        foods: List<Food>,
    ): List<RankedBestSellingFood> {
        if (revenueOrders.isEmpty()) return emptyList()
        val liveFoodById = foods.associateBy { it.id.trim() }

        class Accumulator(
            var soldCount: Long = 0L,
            var revenueVnd: Long = 0L,
            var latestCompletedAt: Long = -1L,
            var fallbackName: String = "",
            var fallbackImagePath: String = "",
        )

        val accMap = HashMap<String, Accumulator>()
        for (order in revenueOrders) {
            val completedAt = order.completedAt ?: 0L
            for (item in order.items) {
                val foodId = item.foodId.trim()
                if (!isValidFirebaseFoodKey(foodId)) continue
                val acc = accMap.getOrPut(foodId) { Accumulator() }
                acc.soldCount = addSaturatingVnd(acc.soldCount, item.quantity.toLong())
                acc.revenueVnd = addSaturatingVnd(acc.revenueVnd, item.lineTotalVnd)
                if (completedAt >= acc.latestCompletedAt) {
                    acc.latestCompletedAt = completedAt
                    acc.fallbackName = item.foodName
                    acc.fallbackImagePath = item.imagePath
                }
            }
        }

        val sorted =
            accMap.entries
                .filter { it.value.soldCount > 0L }
                .sortedWith(
                    compareByDescending<Map.Entry<String, Accumulator>> { it.value.soldCount }
                        .thenByDescending { it.value.revenueVnd }
                        .thenBy { it.key }
                )

        return sorted.mapIndexed { index, (foodId, acc) ->
            val liveFood = liveFoodById[foodId]
            RankedBestSellingFood(
                rank = index + 1,
                foodId = foodId,
                foodName = liveFood?.name?.takeIf { it.isNotBlank() } ?: acc.fallbackName,
                imagePath =
                    liveFood?.imagePath?.takeIf { it.isNotBlank() } ?: acc.fallbackImagePath,
                soldCount = acc.soldCount,
                revenueContributionVnd = acc.revenueVnd,
                isCurrentlyActive = liveFood?.isActive ?: false,
                isCurrentlyAvailable = liveFood?.isAvailable ?: false,
            )
        }
    }

    private fun buildStatusCountMap(orders: List<Order>): Map<OrderStatus, Int> {
        val counts = LinkedHashMap<OrderStatus, Int>(OrderStatus.entries.size)
        for (status in OrderStatus.entries) {
            counts[status] = 0
        }
        for (order in orders) {
            counts[order.status] = (counts[order.status] ?: 0) + 1
        }
        return counts
    }

    internal fun resolveTimeZone(timeZoneId: String): TimeZone {
        val clean = timeZoneId.trim().ifEmpty { VIETNAM_TIMEZONE_ID }
        val tz = TimeZone.getTimeZone(clean)
        return if (tz.id == "GMT" && clean != "GMT" && clean != "UTC") {
            TimeZone.getTimeZone(VIETNAM_TIMEZONE_ID)
        } else {
            tz
        }
    }

    private fun startOfDayCalendar(nowMillis: Long, tz: TimeZone): Calendar =
        Calendar.getInstance(tz).apply {
            firstDayOfWeek = Calendar.MONDAY
            minimalDaysInFirstWeek = 4
            timeInMillis = nowMillis.coerceAtLeast(0L)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }

    fun todayStartMillis(nowMillis: Long, timeZoneId: String = VIETNAM_TIMEZONE_ID): Long =
        todayWindow(nowMillis, resolveTimeZone(timeZoneId)).startInclusive

    /**
     * Returns the exact positive delay in milliseconds from [nowMillis] until the next
     * `00:00:00.000` calendar midnight in [timeZoneId] (defaults to `Asia/Ho_Chi_Minh`). Handles
     * day, week, month (28/29/30/31), and year boundaries using `java.util.Calendar`.
     */
    fun millisUntilNextMidnight(nowMillis: Long, timeZoneId: String = VIETNAM_TIMEZONE_ID): Long {
        val tz = resolveTimeZone(timeZoneId)
        val nextMidnight = todayWindow(nowMillis, tz).endExclusive
        return (nextMidnight - nowMillis).coerceAtLeast(1L)
    }

    internal fun todayWindow(nowMillis: Long, tz: TimeZone): TimeWindow {
        val cal = startOfDayCalendar(nowMillis, tz)
        val start = cal.timeInMillis
        cal.add(Calendar.DAY_OF_MONTH, 1)
        val end = cal.timeInMillis
        return TimeWindow(start, end)
    }

    internal fun thisWeekWindow(nowMillis: Long, tz: TimeZone): TimeWindow {
        val cal = startOfDayCalendar(nowMillis, tz)
        val dayOfWeek = cal.get(Calendar.DAY_OF_WEEK)
        val daysSinceMonday =
            when (dayOfWeek) {
                Calendar.MONDAY -> 0
                Calendar.TUESDAY -> 1
                Calendar.WEDNESDAY -> 2
                Calendar.THURSDAY -> 3
                Calendar.FRIDAY -> 4
                Calendar.SATURDAY -> 5
                Calendar.SUNDAY -> 6
                else -> 0
            }
        cal.add(Calendar.DAY_OF_MONTH, -daysSinceMonday)
        val start = cal.timeInMillis
        cal.add(Calendar.DAY_OF_MONTH, 7)
        val end = cal.timeInMillis
        return TimeWindow(start, end)
    }

    internal fun thisMonthWindow(nowMillis: Long, tz: TimeZone): TimeWindow {
        val cal = startOfDayCalendar(nowMillis, tz)
        cal.set(Calendar.DAY_OF_MONTH, 1)
        val start = cal.timeInMillis
        cal.add(Calendar.MONTH, 1)
        val end = cal.timeInMillis
        return TimeWindow(start, end)
    }

    internal fun last7DaysWindow(nowMillis: Long, tz: TimeZone): TimeWindow {
        val cal = startOfDayCalendar(nowMillis, tz)
        val todayCal = cal.clone() as Calendar
        todayCal.add(Calendar.DAY_OF_MONTH, 1)
        val end = todayCal.timeInMillis
        cal.add(Calendar.DAY_OF_MONTH, -(DAYS_IN_REVENUE_CHART - 1))
        val start = cal.timeInMillis
        return TimeWindow(start, end)
    }

    internal fun last7DayWindows(nowMillis: Long, tz: TimeZone): List<TimeWindow> {
        val cal = startOfDayCalendar(nowMillis, tz)
        cal.add(Calendar.DAY_OF_MONTH, -(DAYS_IN_REVENUE_CHART - 1))
        val result = ArrayList<TimeWindow>(DAYS_IN_REVENUE_CHART)
        repeat(DAYS_IN_REVENUE_CHART) {
            val dayStart = cal.timeInMillis
            cal.add(Calendar.DAY_OF_MONTH, 1)
            val dayEnd = cal.timeInMillis
            result.add(TimeWindow(dayStart, dayEnd))
        }
        return result
    }

    private fun windowForRange(
        range: AnalyticsTimeRange,
        nowMillis: Long,
        tz: TimeZone,
    ): TimeWindow? =
        when (range) {
            AnalyticsTimeRange.TODAY -> todayWindow(nowMillis, tz)
            AnalyticsTimeRange.LAST_7_DAYS -> last7DaysWindow(nowMillis, tz)
            AnalyticsTimeRange.THIS_WEEK -> thisWeekWindow(nowMillis, tz)
            AnalyticsTimeRange.THIS_MONTH -> thisMonthWindow(nowMillis, tz)
            AnalyticsTimeRange.ALL_TIME -> null
        }
}
