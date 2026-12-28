package com.example.foodapp.domain.usecase

import androidx.lifecycle.SavedStateHandle
import com.example.foodapp.core.ui.VndFormatter
import com.example.foodapp.data.mapper.OrderSnapshotMapper
import com.example.foodapp.data.repository.FoodRepositoryImpl
import com.example.foodapp.domain.model.AdminAnalyticsEngine
import com.example.foodapp.domain.model.AnalyticsTimeRange
import com.example.foodapp.domain.model.Category
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.DeliveryAddressSnapshot
import com.example.foodapp.domain.model.Food
import com.example.foodapp.domain.model.MenuFilters
import com.example.foodapp.domain.model.Order
import com.example.foodapp.domain.model.OrderErrorCode
import com.example.foodapp.domain.model.OrderItem
import com.example.foodapp.domain.model.OrderStatus
import com.example.foodapp.domain.model.OrderStatusEvent
import com.example.foodapp.domain.model.OrderTransitionResult
import com.example.foodapp.domain.model.PaymentMethod
import com.example.foodapp.domain.model.PaymentStatus
import com.example.foodapp.domain.model.SessionWriteGuard
import com.example.foodapp.domain.model.UserRole
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.repository.BestSellingWriteResult
import com.example.foodapp.domain.repository.ServerAllOrdersFetchResult
import com.example.foodapp.domain.repository.StatisticsRepository
import com.example.foodapp.domain.session.UserSessionManager
import com.example.foodapp.feature.admin.AdminAnalyticsUiState
import com.example.foodapp.feature.admin.AdminAnalyticsViewModel
import com.example.foodapp.feature.admin.AdminDashboardUiState
import com.example.foodapp.feature.admin.AdminDashboardViewModel
import com.example.foodapp.feature.home.HomeViewModel
import com.example.foodapp.testutil.FakeAuthRepository
import com.example.foodapp.testutil.FakeCartRepository
import com.example.foodapp.testutil.FakeFoodRepository
import com.example.foodapp.testutil.FakeOrderRepository
import com.example.foodapp.testutil.FakeUserRepository
import com.example.foodapp.testutil.MainDispatcherRule
import java.util.Calendar
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class Task10AnalyticsAndBestSellingUnitTest {

    @get:Rule val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())
    private val testDispatcher
        get() = mainDispatcherRule.testDispatcher

    private val vnTz: TimeZone = TimeZone.getTimeZone("Asia/Ho_Chi_Minh")

    private fun vnMillis(
        year: Int,
        month1Based: Int,
        day: Int,
        hour: Int = 0,
        minute: Int = 0,
        second: Int = 0,
        millisecond: Int = 0,
    ): Long =
        Calendar.getInstance(vnTz)
            .apply {
                set(Calendar.YEAR, year)
                set(Calendar.MONTH, month1Based - 1)
                set(Calendar.DAY_OF_MONTH, day)
                set(Calendar.HOUR_OF_DAY, hour)
                set(Calendar.MINUTE, minute)
                set(Calendar.SECOND, second)
                set(Calendar.MILLISECOND, millisecond)
            }
            .timeInMillis

    private fun sampleCategory(id: String = "cat_001", name: String = "Pizza") =
        Category(id = id, name = name, imagePath = "file:///android_asset/category/cat1.png")

    private fun sampleFood(
        id: String,
        name: String,
        priceVnd: Long = 89_000L,
        categoryId: String = "cat_001",
        isActive: Boolean = true,
        isAvailable: Boolean = true,
        isFeatured: Boolean = false,
        rating: Double? = 4.5,
    ): Food =
        Food(
            id = id,
            categoryId = categoryId,
            name = name,
            description = "Mô tả $name",
            priceVnd = priceVnd,
            imagePath = "file:///android_asset/food/margherita.jpg",
            rating = rating,
            preparationTimeMinutes = 15,
            calories = 450,
            isActive = isActive,
            isAvailable = isAvailable,
            isFeatured = isFeatured,
            createdAt = 1_794_704_400_000L,
            updatedAt = 1_797_159_600_000L,
        )

    private fun sampleItem(
        lineKey: String,
        foodId: String,
        foodName: String,
        unitPriceVnd: Long,
        quantity: Int,
        note: String = "",
        lineTotalVnd: Long = unitPriceVnd * quantity.toLong(),
    ): OrderItem =
        OrderItem(
            lineKey = lineKey,
            foodId = foodId,
            foodName = foodName,
            imagePath = "file:///android_asset/food/margherita.jpg",
            unitPriceVnd = unitPriceVnd,
            quantity = quantity,
            note = note,
            lineTotalVnd = lineTotalVnd,
        )

    private fun sampleOrder(
        orderId: String,
        status: OrderStatus,
        paymentStatus: PaymentStatus,
        createdAt: Long,
        completedAt: Long? = null,
        paidAt: Long? = null,
        shippingFeeVnd: Long = 0L,
        items: List<OrderItem>,
        overrideSubtotal: Long? = null,
        overrideTotal: Long? = null,
        uid: String = "cust-1",
    ): Order {
        val subtotal = overrideSubtotal ?: items.sumOf { it.lineTotalVnd }
        val total = overrideTotal ?: (subtotal + shippingFeeVnd)
        return Order(
            orderId = orderId,
            userId = uid,
            items = items,
            deliveryAddress =
                DeliveryAddressSnapshot(
                    addressId = "addr_1",
                    recipientName = "Nguyễn Văn A",
                    phone = "0901234567",
                    addressLine = "125 NTMK, Q1",
                ),
            note = "",
            paymentMethod = PaymentMethod.COD,
            subtotalVnd = subtotal,
            shippingFeeVnd = shippingFeeVnd,
            totalAmountVnd = total,
            status = status,
            paymentStatus = paymentStatus,
            createdAt = createdAt,
            paidAt = paidAt,
            completedAt = completedAt,
            statusHistory =
                listOf(
                    OrderStatusEvent(
                        eventId = "evt_created",
                        status = OrderStatus.PENDING,
                        timestamp = createdAt,
                        actorUid = uid,
                        actorRole = UserRole.CUSTOMER,
                    )
                ),
        )
    }

    private class FakeStatisticsRepository : StatisticsRepository {
        var fetchHandler: suspend (String) -> ServerAllOrdersFetchResult = {
            ServerAllOrdersFetchResult.Success(emptyList(), malformedCount = 0)
        }
        var writeHandler:
            suspend (Map<String, Long>, String, SessionWriteGuard) -> BestSellingWriteResult =
            { counts, _, guard ->
                if (!guard.isWriteStillAuthorized()) {
                    BestSellingWriteResult.Unauthorized
                } else {
                    writtenHistory.add(LinkedHashMap(counts))
                    storedPublicBestSelling = if (counts.isEmpty()) null else LinkedHashMap(counts)
                    BestSellingWriteResult.Success(
                        writtenFoodCount = counts.size,
                        clearedTable = counts.isEmpty(),
                    )
                }
            }

        var storedPublicBestSelling: Map<String, Long>? = null
        val writtenHistory = mutableListOf<Map<String, Long>>()
        val fetchCount = AtomicInteger(0)

        override suspend fun fetchAllOrdersFromServer(
            expectedAdminUid: String
        ): ServerAllOrdersFetchResult {
            fetchCount.incrementAndGet()
            return fetchHandler(expectedAdminUid)
        }

        override suspend fun replaceBestSellingStats(
            bestSellingCounts: Map<String, Long>,
            expectedAdminUid: String,
            sessionWriteGuard: SessionWriteGuard,
        ): BestSellingWriteResult =
            writeHandler(bestSellingCounts, expectedAdminUid, sessionWriteGuard)
    }

    private class CoordinatorEnv(scope: CoroutineScope) {
        val authRepo = FakeAuthRepository()
        val userRepo = FakeUserRepository()
        val cartRepo = FakeCartRepository()
        val foodRepo = FakeFoodRepository()
        val orderRepo = FakeOrderRepository(cartRepository = cartRepo)
        val statsRepo = FakeStatisticsRepository()
        val sessionManager =
            UserSessionManager(
                authRepository = authRepo,
                userRepository = userRepo,
                cartRepository = cartRepo,
                applicationScope = scope,
            )
        var currentNowMillis: Long = 1_798_170_000_000L
        val coordinator =
            BestSellingSyncCoordinator(
                statisticsRepository = statsRepo,
                userSessionManager = sessionManager,
                authRepository = authRepo,
                foodRepository = foodRepo,
                applicationScope = scope,
                computationDispatcher = UnconfinedTestDispatcher(),
                clockMillis = { currentNowMillis },
            )
    }

    @Test
    fun analyticsEngine_handCalculatedSampleDataset_all8Statuses_boundaries_multiLine_tc15_tc20() {
        // Anchor: Friday 25/12/2026 14:30:00 Asia/Ho_Chi_Minh
        // Today: 25/12/2026 [00:00..26/12 00:00)
        // This week (Mon-Sun): Mon 21/12/2026 .. Sun 27/12/2026
        // Last 7 days: Sat 19/12 .. Fri 25/12
        // This month: 01/12/2026 .. 31/12/2026
        val now = vnMillis(2026, 12, 25, 14, 30, 0)

        // O1: Created yesterday 24/12 23:50, COMPLETED + PAID today 25/12 00:05 (VN midnight!)
        // Multi-line same food_001 with different notes: qty 2 + qty 1 = 3, plus food_002 qty 1
        // Subtotal = 89_000*2 + 89_000*1 + 65_000*1 = 332_000, shipping = 0 => total = 332_000
        val o1 =
            sampleOrder(
                orderId = "ord-01",
                status = OrderStatus.COMPLETED,
                paymentStatus = PaymentStatus.PAID,
                createdAt = vnMillis(2026, 12, 24, 23, 50),
                completedAt = vnMillis(2026, 12, 25, 0, 5),
                paidAt = vnMillis(2026, 12, 25, 0, 5),
                shippingFeeVnd = 0L,
                items =
                    listOf(
                        sampleItem(
                            "item_0",
                            "food_001",
                            "Pizza Old Name",
                            89_000L,
                            2,
                            note = "Ít cay",
                        ),
                        sampleItem(
                            "item_1",
                            "food_001",
                            "Pizza Old Name",
                            89_000L,
                            1,
                            note = "Thêm phô mai",
                        ),
                        sampleItem("item_2", "food_002", "Burger Bò", 65_000L, 1),
                    ),
            )
        // Duplicate of O1 (TC20 defensive check — must NOT double-count!)
        val o1Duplicate = o1.copy()

        // O2: Created & COMPLETED + PAID today 25/12 10:00
        // food_003 qty 2 * 50_000 = 100_000 + shipping 15_000 => total = 115_000
        val o2 =
            sampleOrder(
                orderId = "ord-02",
                status = OrderStatus.COMPLETED,
                paymentStatus = PaymentStatus.PAID,
                createdAt = vnMillis(2026, 12, 25, 9, 30),
                completedAt = vnMillis(2026, 12, 25, 10, 0),
                paidAt = vnMillis(2026, 12, 25, 10, 0),
                shippingFeeVnd = 15_000L,
                items = listOf(sampleItem("item_0", "food_003", "Gà rán", 50_000L, 2)),
            )

        // O3: Completed this week on Monday 21/12 00:00:00.000 (exact week start boundary!)
        // food_001 qty 2 * 80_000 (historical price!) = 160_000, shipping = 0 => total = 160_000
        val o3 =
            sampleOrder(
                orderId = "ord-03",
                status = OrderStatus.COMPLETED,
                paymentStatus = PaymentStatus.PAID,
                createdAt = vnMillis(2026, 12, 21, 0, 0, 0, 0),
                completedAt = vnMillis(2026, 12, 21, 0, 0, 0, 0),
                paidAt = vnMillis(2026, 12, 21, 0, 0, 0, 0),
                shippingFeeVnd = 0L,
                items = listOf(sampleItem("item_0", "food_001", "Pizza Old Price", 80_000L, 2)),
            )

        // O4: Completed Sunday 20/12 23:59:59.999 -> in LAST_7_DAYS & THIS_MONTH, NOT in THIS_WEEK!
        // food_004 qty 4 * 45_000 = 180_000
        val o4 =
            sampleOrder(
                orderId = "ord-04",
                status = OrderStatus.COMPLETED,
                paymentStatus = PaymentStatus.PAID,
                createdAt = vnMillis(2026, 12, 20, 22, 0),
                completedAt = vnMillis(2026, 12, 20, 23, 59, 59, 999),
                paidAt = vnMillis(2026, 12, 20, 23, 59, 59, 999),
                shippingFeeVnd = 0L,
                items = listOf(sampleItem("item_0", "food_004", "Sushi", 45_000L, 4)),
            )

        // O5: Completed earlier this month 05/12 -> in THIS_MONTH & ALL_TIME only
        // food_005 qty 1 * 200_000 = 200_000
        val o5 =
            sampleOrder(
                orderId = "ord-05",
                status = OrderStatus.COMPLETED,
                paymentStatus = PaymentStatus.PAID,
                createdAt = vnMillis(2026, 12, 5, 11, 0),
                completedAt = vnMillis(2026, 12, 5, 12, 0),
                paidAt = vnMillis(2026, 12, 5, 12, 0),
                shippingFeeVnd = 0L,
                items = listOf(sampleItem("item_0", "food_005", "Bít tết", 200_000L, 1)),
            )

        // O6: Completed previous month 30/11 23:59:59.999 -> ALL_TIME only!
        // food_006 qty 3 * 40_000 = 120_000
        val o6 =
            sampleOrder(
                orderId = "ord-06",
                status = OrderStatus.COMPLETED,
                paymentStatus = PaymentStatus.PAID,
                createdAt = vnMillis(2026, 11, 30, 22, 0),
                completedAt = vnMillis(2026, 11, 30, 23, 59, 59, 999),
                paidAt = vnMillis(2026, 11, 30, 23, 59, 59, 999),
                shippingFeeVnd = 0L,
                items = listOf(sampleItem("item_0", "food_006", "Hotdog", 40_000L, 3)),
            )

        // Non-revenue statuses created TODAY (25/12):
        val oPending =
            sampleOrder(
                orderId = "ord-pending",
                status = OrderStatus.PENDING,
                paymentStatus = PaymentStatus.UNPAID,
                createdAt = vnMillis(2026, 12, 25, 11, 0),
                items = listOf(sampleItem("item_0", "food_001", "Pizza", 99_000L, 5)),
            )
        val oConfirmed =
            sampleOrder(
                orderId = "ord-confirmed",
                status = OrderStatus.CONFIRMED,
                paymentStatus = PaymentStatus.UNPAID,
                createdAt = vnMillis(2026, 12, 25, 11, 10),
                items = listOf(sampleItem("item_0", "food_002", "Burger", 65_000L, 2)),
            )
        val oPreparing =
            sampleOrder(
                orderId = "ord-preparing",
                status = OrderStatus.PREPARING,
                paymentStatus = PaymentStatus.UNPAID,
                createdAt = vnMillis(2026, 12, 25, 11, 20),
                items = listOf(sampleItem("item_0", "food_002", "Burger", 65_000L, 2)),
            )
        val oDelivering =
            sampleOrder(
                orderId = "ord-delivering",
                status = OrderStatus.DELIVERING,
                paymentStatus = PaymentStatus.UNPAID,
                createdAt = vnMillis(2026, 12, 25, 11, 30),
                items = listOf(sampleItem("item_0", "food_002", "Burger", 65_000L, 2)),
            )
        val oCancelled =
            sampleOrder(
                orderId = "ord-cancelled",
                status = OrderStatus.CANCELLED,
                paymentStatus = PaymentStatus.UNPAID,
                createdAt = vnMillis(2026, 12, 25, 12, 0),
                items = listOf(sampleItem("item_0", "food_001", "Pizza", 89_000L, 9)),
            )
        val oRejected =
            sampleOrder(
                orderId = "ord-rejected",
                status = OrderStatus.REJECTED,
                paymentStatus = PaymentStatus.UNPAID,
                createdAt = vnMillis(2026, 12, 25, 12, 10),
                items = listOf(sampleItem("item_0", "food_001", "Pizza", 89_000L, 9)),
            )
        // TC15: DELIVERY_FAILED must contribute 0 VND to revenue and 0 to soldCount
        val oDeliveryFailed =
            sampleOrder(
                orderId = "ord-failed",
                status = OrderStatus.DELIVERY_FAILED,
                paymentStatus = PaymentStatus.UNPAID,
                createdAt = vnMillis(2026, 12, 25, 12, 20),
                items = listOf(sampleItem("item_0", "food_001", "Pizza", 89_000L, 9)),
            )
        // COMPLETED but UNPAID -> excluded from revenue & BestSelling!
        val oCompletedUnpaid =
            sampleOrder(
                orderId = "ord-completed-unpaid",
                status = OrderStatus.COMPLETED,
                paymentStatus = PaymentStatus.UNPAID,
                createdAt = vnMillis(2026, 12, 25, 12, 30),
                completedAt = vnMillis(2026, 12, 25, 12, 45),
                paidAt = null,
                items = listOf(sampleItem("item_0", "food_001", "Pizza", 89_000L, 10)),
            )
        // Malformed order (total != subtotal + shipping) -> skipped completely!
        val oMalformed =
            sampleOrder(
                orderId = "ord-malformed",
                status = OrderStatus.COMPLETED,
                paymentStatus = PaymentStatus.PAID,
                createdAt = vnMillis(2026, 12, 25, 13, 0),
                completedAt = vnMillis(2026, 12, 25, 13, 15),
                paidAt = vnMillis(2026, 12, 25, 13, 15),
                items = listOf(sampleItem("item_0", "food_001", "Pizza", 89_000L, 1)),
                overrideTotal = 999_999L,
            )

        val allOrders =
            listOf(
                o1,
                o1Duplicate,
                o2,
                o3,
                o4,
                o5,
                o6,
                oPending,
                oConfirmed,
                oPreparing,
                oDelivering,
                oCancelled,
                oRejected,
                oDeliveryFailed,
                oCompletedUnpaid,
                oMalformed,
            )

        // Note: food_001 price changed to 120_000L AFTER orders completed -> historical revenue
        // must NOT change!
        val categories = listOf(sampleCategory("cat_001", "Pizza"))
        val foods =
            listOf(
                sampleFood(
                    "food_001",
                    "Pizza Margherita Mới",
                    priceVnd = 120_000L,
                    isActive = true,
                    isAvailable = true,
                ),
                sampleFood(
                    "food_002",
                    "Burger Bò",
                    priceVnd = 65_000L,
                    isActive = true,
                    isAvailable = false,
                ), // OOS #1
                sampleFood(
                    "food_003",
                    "Gà rán",
                    priceVnd = 50_000L,
                    isActive = true,
                    isAvailable = false,
                ), // OOS #2
                sampleFood(
                    "food_004",
                    "Sushi",
                    priceVnd = 45_000L,
                    isActive = false,
                    isAvailable = false,
                ), // Hidden (NOT counted as OOS)
            )

        // 1. Verify Dashboard
        val dashboard =
            AdminAnalyticsEngine.computeDashboard(
                orders = allOrders,
                foods = foods,
                categories = categories,
                nowMillis = now,
            )
        // Today revenue = O1 (332_000) + O2 (115_000) = 447_000
        assertEquals(447_000L, dashboard.todayRevenueVnd)
        assertEquals(2, dashboard.todayCompletedPaidOrders)
        // Today operational orders (by createdAt): O2 + 7 non-revenue = 8 (O1 created yesterday;
        // oCompletedUnpaid & oMalformed rejected as inconsistent/malformed!)
        assertEquals(8, dashboard.todayTotalOrders)
        // All-time valid operational orders: 13 (16 input - 1 duplicate - 2 malformed/inconsistent)
        assertEquals(13, dashboard.totalOrdersAllTime)
        assertEquals(2, dashboard.skippedMalformedOrderCount)
        assertEquals(6, dashboard.statusCounts[OrderStatus.COMPLETED]) // O1..O6 only
        assertEquals(1, dashboard.statusCounts[OrderStatus.PENDING])
        assertEquals(1, dashboard.statusCounts[OrderStatus.CONFIRMED])
        assertEquals(1, dashboard.statusCounts[OrderStatus.PREPARING])
        assertEquals(1, dashboard.statusCounts[OrderStatus.DELIVERING])
        assertEquals(1, dashboard.statusCounts[OrderStatus.CANCELLED])
        assertEquals(1, dashboard.statusCounts[OrderStatus.REJECTED])
        assertEquals(1, dashboard.statusCounts[OrderStatus.DELIVERY_FAILED])
        assertEquals(2, dashboard.outOfStockFoodCount)

        // Top 5 all-time BestSelling:
        // food_001: 3 (O1) + 2 (O3) = 5
        // food_004: 4 (O4)
        // food_006: 3 (O6)
        // food_003: 2 (O2)
        // food_005: 1 (O5, rev 200k) vs food_002: 1 (O1, rev 65k) -> food_005 wins tiebreak on rev!
        assertEquals(5, dashboard.top5BestSelling.size)
        assertEquals("food_001", dashboard.top5BestSelling[0].foodId)
        assertEquals("Pizza Margherita Mới", dashboard.top5BestSelling[0].foodName)
        assertEquals(5L, dashboard.top5BestSelling[0].soldCount)
        assertEquals("food_004", dashboard.top5BestSelling[1].foodId)
        assertEquals(4L, dashboard.top5BestSelling[1].soldCount)
        assertEquals("food_006", dashboard.top5BestSelling[2].foodId)
        assertEquals(3L, dashboard.top5BestSelling[2].soldCount)
        assertEquals("food_003", dashboard.top5BestSelling[3].foodId)
        assertEquals(2L, dashboard.top5BestSelling[3].soldCount)
        assertEquals("food_005", dashboard.top5BestSelling[4].foodId)
        assertEquals(1L, dashboard.top5BestSelling[4].soldCount)

        // 2. Verify Analytics (TODAY vs THIS_WEEK vs LAST_7_DAYS vs THIS_MONTH vs ALL_TIME)
        val analyticsToday =
            AdminAnalyticsEngine.computeAnalytics(
                orders = allOrders,
                foods = foods,
                selectedRange = AnalyticsTimeRange.TODAY,
                nowMillis = now,
            )
        assertEquals(447_000L, analyticsToday.todayRevenueVnd)
        assertEquals(2, analyticsToday.todayCompletedPaidOrders)
        // Week (Mon 21/12 .. Sun 27/12): O1 (332k) + O2 (115k) + O3 (160k) = 607_000 (O4 on Sun
        // 20/12 excluded!)
        assertEquals(607_000L, analyticsToday.weekRevenueVnd)
        assertEquals(3, analyticsToday.weekCompletedPaidOrders)
        // Month (01/12..31/12): O1..O5 = 332k + 115k + 160k + 180k + 200k = 987_000 (O6 on 30/11
        // excluded!)
        assertEquals(987_000L, analyticsToday.monthRevenueVnd)
        assertEquals(5, analyticsToday.monthCompletedPaidOrders)

        // Range TODAY: revenue = 447_000, paid = 2 => AOV = 223_500
        assertEquals(447_000L, analyticsToday.rangeRevenueVnd)
        assertEquals(223_500L, analyticsToday.rangeAverageOrderValueVnd)
        // Operational TODAY = 8, cancelled = 1 => cancel rate = 1/8 * 100 = 12.5%
        assertEquals(8, analyticsToday.rangeTotalOperationalOrders)
        assertEquals(1, analyticsToday.rangeCancelledOrders)
        assertEquals(1, analyticsToday.rangeRejectedOrders)
        assertEquals(1, analyticsToday.rangeDeliveryFailedOrders)
        assertEquals(100.0 / 8.0, analyticsToday.rangeCancellationRatePercent, 0.0001)

        // 7-day chart: 19/12..25/12
        assertEquals(7, analyticsToday.last7DaysRevenue.size)
        assertEquals("19/12", analyticsToday.last7DaysRevenue[0].labelDdMm)
        assertEquals(0L, analyticsToday.last7DaysRevenue[0].revenueVnd)
        assertEquals("20/12", analyticsToday.last7DaysRevenue[1].labelDdMm)
        assertEquals(180_000L, analyticsToday.last7DaysRevenue[1].revenueVnd) // O4
        assertEquals("21/12", analyticsToday.last7DaysRevenue[2].labelDdMm)
        assertEquals(160_000L, analyticsToday.last7DaysRevenue[2].revenueVnd) // O3
        assertEquals("22/12", analyticsToday.last7DaysRevenue[3].labelDdMm)
        assertEquals(0L, analyticsToday.last7DaysRevenue[3].revenueVnd)
        assertEquals("25/12", analyticsToday.last7DaysRevenue[6].labelDdMm)
        assertEquals(447_000L, analyticsToday.last7DaysRevenue[6].revenueVnd) // O1 + O2

        // Range ALL_TIME: O1..O6 = 987_000 + 120_000 = 1_107_000, 6 orders => AOV = 184_500
        val analyticsAll =
            AdminAnalyticsEngine.computeAnalytics(
                orders = allOrders,
                foods = foods,
                selectedRange = AnalyticsTimeRange.ALL_TIME,
                nowMillis = now,
            )
        assertEquals(1_107_000L, analyticsAll.rangeRevenueVnd)
        assertEquals(6, analyticsAll.rangeCompletedPaidOrders)
        assertEquals(184_500L, analyticsAll.rangeAverageOrderValueVnd)

        // 3. Public BestSelling map MUST be all-time & unaffected by analytics filters
        val publicBestSelling = AdminAnalyticsEngine.computePublicBestSellingMap(allOrders)
        assertEquals(
            mapOf(
                "food_001" to 5L,
                "food_004" to 4L,
                "food_006" to 3L,
                "food_003" to 2L,
                "food_002" to 1L,
                "food_005" to 1L,
            ),
            publicBestSelling,
        )
    }

    @Test
    fun analyticsEngine_emptyDataset_divisionByZero_longOverflowSaturation_andYearBoundary() {
        val now = vnMillis(2027, 1, 1, 0, 1, 0)

        // Empty dataset -> zero division safe
        val emptyDash =
            AdminAnalyticsEngine.computeDashboard(
                orders = emptyList(),
                foods = emptyList(),
                categories = emptyList(),
                nowMillis = now,
            )
        assertEquals(0L, emptyDash.todayRevenueVnd)
        assertEquals(0, emptyDash.todayTotalOrders)
        assertTrue(emptyDash.top5BestSelling.isEmpty())

        val emptyAnalytics =
            AdminAnalyticsEngine.computeAnalytics(
                orders = emptyList(),
                foods = emptyList(),
                selectedRange = AnalyticsTimeRange.TODAY,
                nowMillis = now,
            )
        assertEquals(0L, emptyAnalytics.rangeAverageOrderValueVnd)
        assertEquals(0.0, emptyAnalytics.rangeCancellationRatePercent, 0.0)
        assertEquals(7, emptyAnalytics.last7DaysRevenue.size)
        assertEquals("26/12", emptyAnalytics.last7DaysRevenue[0].labelDdMm)
        assertEquals("01/01", emptyAnalytics.last7DaysRevenue[6].labelDdMm)

        // Saturating Long addition & overflow-safe AOV
        assertEquals(
            Long.MAX_VALUE,
            AdminAnalyticsEngine.addSaturatingVnd(Long.MAX_VALUE - 5L, 100L),
        )
        assertEquals(
            Long.MAX_VALUE / 2L + 1L,
            AdminAnalyticsEngine.averageOrderValueVnd(Long.MAX_VALUE, 2),
        )
        assertEquals(0L, AdminAnalyticsEngine.averageOrderValueVnd(100_000L, 0))
        assertEquals(0.0, AdminAnalyticsEngine.cancellationRatePercent(5, 0), 0.0)

        // Year boundary: 31/12/2026 23:59:59.999 VN is NOT in Jan 2027, 01/01/2027 00:00:00.000 IS!
        val dec31Order =
            sampleOrder(
                orderId = "ord-dec31",
                status = OrderStatus.COMPLETED,
                paymentStatus = PaymentStatus.PAID,
                createdAt = vnMillis(2026, 12, 31, 23, 0),
                completedAt = vnMillis(2026, 12, 31, 23, 59, 59, 999),
                paidAt = vnMillis(2026, 12, 31, 23, 59, 59, 999),
                items = listOf(sampleItem("item_0", "food_001", "Pizza", 50_000L, 1)),
            )
        val jan1Order =
            sampleOrder(
                orderId = "ord-jan1",
                status = OrderStatus.COMPLETED,
                paymentStatus = PaymentStatus.PAID,
                createdAt = vnMillis(2026, 12, 31, 23, 55),
                completedAt = vnMillis(2027, 1, 1, 0, 0, 0, 0),
                paidAt = vnMillis(2027, 1, 1, 0, 0, 0, 0),
                items = listOf(sampleItem("item_0", "food_002", "Burger", 70_000L, 1)),
            )
        val janAnalytics =
            AdminAnalyticsEngine.computeAnalytics(
                orders = listOf(dec31Order, jan1Order),
                foods = emptyList(),
                selectedRange = AnalyticsTimeRange.THIS_MONTH,
                nowMillis = now,
            )
        assertEquals(70_000L, janAnalytics.todayRevenueVnd)
        assertEquals(70_000L, janAnalytics.monthRevenueVnd)
        // Week containing Fri 01/01/2027 starts Mon 28/12/2026 -> includes BOTH Dec 31 and Jan 1!
        assertEquals(120_000L, janAnalytics.weekRevenueVnd)
        assertEquals(50_000L, janAnalytics.last7DaysRevenue[5].revenueVnd) // 31/12
        assertEquals(70_000L, janAnalytics.last7DaysRevenue[6].revenueVnd) // 01/01
    }

    @Test
    fun bestSellingSyncCoordinator_tc26_idempotent_preserveOnErrorMalformedOffline_clearWhenConfirmedEmpty() =
        runTest(testDispatcher) {
            val env = CoordinatorEnv(backgroundScope)
            env.authRepo.seedAccount(
                uid = "admin-1",
                email = "admin@food.vn",
                password = "Pass1234",
            )
            env.userRepo.rolesByUid["admin-1"] = UserRole.ADMIN
            env.sessionManager.signIn("admin@food.vn", "Pass1234")
            advanceUntilIdle()
            val gen = env.sessionManager.currentSessionGeneration

            val order1 =
                sampleOrder(
                    orderId = "ord-1",
                    status = OrderStatus.COMPLETED,
                    paymentStatus = PaymentStatus.PAID,
                    createdAt = 1_798_000_000_000L,
                    completedAt = 1_798_001_000_000L,
                    paidAt = 1_798_001_000_000L,
                    items =
                        listOf(
                            sampleItem("item_0", "food_001", "Pizza", 89_000L, 2, note = "A"),
                            sampleItem("item_1", "food_001", "Pizza", 89_000L, 3, note = "B"),
                            sampleItem("item_2", "food_002", "Burger", 65_000L, 1),
                        ),
                )
            env.statsRepo.fetchHandler = { ServerAllOrdersFetchResult.Success(listOf(order1), 0) }

            // Run 1 & Run 2 -> idempotent exact result, NOT incremental!
            val r1 = env.coordinator.syncNow("admin-1", gen, BestSellingSyncTrigger.ORDER_COMPLETED)
            val r2 = env.coordinator.syncNow("admin-1", gen, BestSellingSyncTrigger.MANUAL_REFRESH)
            assertTrue(r1 is BestSellingSyncResult.Synced)
            assertTrue(r2 is BestSellingSyncResult.Synced)
            assertEquals(
                mapOf("food_001" to 5L, "food_002" to 1L),
                env.statsRepo.storedPublicBestSelling,
            )

            // Offline -> preserves old table untouched!
            env.foodRepo.setRtdbConnected(false)
            val rOffline =
                env.coordinator.syncNow("admin-1", gen, BestSellingSyncTrigger.MANUAL_REFRESH)
            assertEquals(BestSellingSyncResult.Offline, rOffline)
            assertEquals(
                mapOf("food_001" to 5L, "food_002" to 1L),
                env.statsRepo.storedPublicBestSelling,
            )
            env.foodRepo.setRtdbConnected(true)

            // Server fetch error -> preserves old table untouched!
            env.statsRepo.fetchHandler = {
                ServerAllOrdersFetchResult.Error(OrderErrorCode.TIMEOUT, "timeout")
            }
            val rErr =
                env.coordinator.syncNow("admin-1", gen, BestSellingSyncTrigger.MANUAL_REFRESH)
            assertTrue(rErr is BestSellingSyncResult.Failed)
            assertEquals(
                mapOf("food_001" to 5L, "food_002" to 1L),
                env.statsRepo.storedPublicBestSelling,
            )

            // Server has malformed order child -> preserves old table untouched!
            env.statsRepo.fetchHandler = {
                ServerAllOrdersFetchResult.Success(orders = emptyList(), malformedCount = 1)
            }
            val rMalformed =
                env.coordinator.syncNow("admin-1", gen, BestSellingSyncTrigger.MANUAL_REFRESH)
            assertEquals(BestSellingSyncResult.SkippedMalformedData(1), rMalformed)
            assertEquals(
                mapOf("food_001" to 5L, "food_002" to 1L),
                env.statsRepo.storedPublicBestSelling,
            )

            // Server confirms genuinely empty valid order set (0 malformed) -> clears old table!
            env.statsRepo.fetchHandler = {
                ServerAllOrdersFetchResult.Success(orders = emptyList(), malformedCount = 0)
            }
            val rClear =
                env.coordinator.syncNow("admin-1", gen, BestSellingSyncTrigger.MANUAL_REFRESH)
            assertTrue(rClear is BestSellingSyncResult.Synced && rClear.clearedTable)
            assertNull(env.statsRepo.storedPublicBestSelling)
        }

    @Test
    fun bestSellingSyncCoordinator_concurrentSync_neverOverwritesNewerTotalsWithStaleFetch() =
        runTest(testDispatcher) {
            val env = CoordinatorEnv(backgroundScope)
            env.authRepo.seedAccount(
                uid = "admin-1",
                email = "admin@food.vn",
                password = "Pass1234",
            )
            env.userRepo.rolesByUid["admin-1"] = UserRole.ADMIN
            env.sessionManager.signIn("admin@food.vn", "Pass1234")
            advanceUntilIdle()
            val gen = env.sessionManager.currentSessionGeneration

            val order1 =
                sampleOrder(
                    orderId = "ord-1",
                    status = OrderStatus.COMPLETED,
                    paymentStatus = PaymentStatus.PAID,
                    createdAt = 1_798_000_000_000L,
                    completedAt = 1_798_001_000_000L,
                    paidAt = 1_798_001_000_000L,
                    items = listOf(sampleItem("item_0", "food_001", "Pizza", 89_000L, 2)),
                )
            val order2 =
                sampleOrder(
                    orderId = "ord-2",
                    status = OrderStatus.COMPLETED,
                    paymentStatus = PaymentStatus.PAID,
                    createdAt = 1_798_000_100_000L,
                    completedAt = 1_798_002_000_000L,
                    paidAt = 1_798_002_000_000L,
                    items = listOf(sampleItem("item_0", "food_001", "Pizza", 89_000L, 3)),
                )

            val firstFetchEntered = CompletableDeferred<Unit>()
            val releaseFirstFetch = CompletableDeferred<Unit>()
            val fetchIdx = AtomicInteger(0)

            env.statsRepo.fetchHandler = {
                val n = fetchIdx.incrementAndGet()
                if (n == 1) {
                    firstFetchEntered.complete(Unit)
                    releaseFirstFetch.await()
                    ServerAllOrdersFetchResult.Success(listOf(order1), 0) // Stale snapshot!
                } else {
                    ServerAllOrdersFetchResult.Success(listOf(order1, order2), 0) // Newer snapshot!
                }
            }

            // Launch first sync (will pause during fetch #1)
            val job1 = async {
                env.coordinator.syncNow("admin-1", gen, BestSellingSyncTrigger.ORDER_COMPLETED)
            }
            firstFetchEntered.await()

            // Launch second sync while fetch #1 is still in flight
            val job2 = async {
                env.coordinator.syncNow("admin-1", gen, BestSellingSyncTrigger.ORDER_COMPLETED)
            }
            advanceUntilIdle()

            // Now release fetch #1; coordinator MUST discard stale fetch #1 and re-fetch latest!
            releaseFirstFetch.complete(Unit)
            val res1 = job1.await()
            val res2 = job2.await()
            assertTrue(res1 is BestSellingSyncResult.Synced)
            assertTrue(res2 is BestSellingSyncResult.Synced)

            // Final stored value MUST be 5 (NOT overwritten by stale 2), and stale 2 was NEVER
            // written!
            assertEquals(mapOf("food_001" to 5L), env.statsRepo.storedPublicBestSelling)
            assertTrue(env.statsRepo.writtenHistory.all { it == mapOf("food_001" to 5L) })
        }

    @Test
    fun bestSellingSyncCoordinator_roleRevokedMidFetch_abortsWithoutWriting() =
        runTest(testDispatcher) {
            val env = CoordinatorEnv(backgroundScope)
            env.authRepo.seedAccount(
                uid = "admin-1",
                email = "admin@food.vn",
                password = "Pass1234",
            )
            env.userRepo.rolesByUid["admin-1"] = UserRole.ADMIN
            env.sessionManager.signIn("admin@food.vn", "Pass1234")
            advanceUntilIdle()
            val gen = env.sessionManager.currentSessionGeneration

            val fetchEntered = CompletableDeferred<Unit>()
            val releaseFetch = CompletableDeferred<Unit>()
            env.statsRepo.storedPublicBestSelling = mapOf("food_999" to 1L)
            env.statsRepo.fetchHandler = {
                fetchEntered.complete(Unit)
                releaseFetch.await()
                ServerAllOrdersFetchResult.Success(emptyList(), 0)
            }

            val job = async {
                env.coordinator.syncNow("admin-1", gen, BestSellingSyncTrigger.MANUAL_REFRESH)
            }
            fetchEntered.await()

            // Revoke Admin role in real time while fetch is still in flight
            env.userRepo.rolesByUid["admin-1"] = UserRole.CUSTOMER
            advanceUntilIdle()
            assertTrue(env.sessionManager.sessionState.value is UserSessionState.Customer)

            releaseFetch.complete(Unit)
            val result = job.await()
            assertEquals(BestSellingSyncResult.Unauthorized, result)
            assertTrue(env.statsRepo.writtenHistory.isEmpty())
            assertEquals(mapOf("food_999" to 1L), env.statsRepo.storedPublicBestSelling)
        }

    @Test
    fun updateOrderStatusUseCase_completedTriggersSync_deliveryFailedDoesNot_syncErrorNeverMasksSuccess() =
        runTest(testDispatcher) {
            val env = CoordinatorEnv(backgroundScope)
            env.authRepo.seedAccount(
                uid = "admin-1",
                email = "admin@food.vn",
                password = "Pass1234",
            )
            env.userRepo.rolesByUid["admin-1"] = UserRole.ADMIN
            env.sessionManager.signIn("admin@food.vn", "Pass1234")
            advanceUntilIdle()
            val gen = env.sessionManager.currentSessionGeneration

            val delivering1 =
                sampleOrder(
                    orderId = "11111111-1111-4111-8111-111111111111",
                    status = OrderStatus.DELIVERING,
                    paymentStatus = PaymentStatus.UNPAID,
                    createdAt = 1_798_000_000_000L,
                    items = listOf(sampleItem("item_0", "food_001", "Pizza", 89_000L, 2)),
                )
            val delivering2 =
                sampleOrder(
                    orderId = "22222222-2222-4222-8222-222222222222",
                    status = OrderStatus.DELIVERING,
                    paymentStatus = PaymentStatus.UNPAID,
                    createdAt = 1_798_000_100_000L,
                    items = listOf(sampleItem("item_0", "food_002", "Burger", 65_000L, 1)),
                )
            env.orderRepo.seedServerOrder(delivering1)
            env.orderRepo.seedServerOrder(delivering2)

            val useCase =
                UpdateOrderStatusUseCase(
                    orderRepository = env.orderRepo,
                    userSessionManager = env.sessionManager,
                    bestSellingSyncCoordinator = env.coordinator,
                )

            // 1. DELIVERY_FAILED (TC15) MUST NOT trigger BestSelling sync
            val failedRes =
                useCase(
                    orderId = delivering2.orderId,
                    expectedFromStatus = OrderStatus.DELIVERING,
                    targetStatus = OrderStatus.DELIVERY_FAILED,
                    rawReason = "Khách không nghe máy",
                    expectedActorUid = "admin-1",
                    expectedActorRole = UserRole.ADMIN,
                    expectedSessionGeneration = gen,
                )
            assertTrue(failedRes is OrderTransitionResult.Success)
            assertEquals(0, env.statsRepo.fetchCount.get())

            // 2. COMPLETED + PAID triggers BestSelling sync — even if sync fails offline/timeout,
            //    order completion result MUST stay Success!
            env.statsRepo.fetchHandler = {
                ServerAllOrdersFetchResult.Error(OrderErrorCode.NETWORK_OR_OFFLINE, "dropped")
            }
            val completeRes =
                useCase(
                    orderId = delivering1.orderId,
                    expectedFromStatus = OrderStatus.DELIVERING,
                    targetStatus = OrderStatus.COMPLETED,
                    expectedActorUid = "admin-1",
                    expectedActorRole = UserRole.ADMIN,
                    expectedSessionGeneration = gen,
                )
            assertTrue(completeRes is OrderTransitionResult.Success)
            assertEquals(1, env.statsRepo.fetchCount.get())
        }

    @Test
    fun foodRepositoryBestSellingParser_andHomeBestSelling_handlePrimaryLegacyMalformedAndGuest() =
        runTest(testDispatcher) {
            // Parser strictness + legacy compatibility
            assertEquals(
                12L,
                FoodRepositoryImpl.parseBestSellingEntryCount(mapOf("soldCount" to 12L)),
            )
            assertEquals(7L, FoodRepositoryImpl.parseBestSellingEntryCount(mapOf("soldCount" to 7)))
            assertEquals(
                5L,
                FoodRepositoryImpl.parseBestSellingEntryCount(mapOf("totalQuantitySold" to 5L)),
            )
            assertEquals(3L, FoodRepositoryImpl.parseBestSellingEntryCount(mapOf("quantity" to 3L)))
            assertEquals(2L, FoodRepositoryImpl.parseBestSellingEntryCount(mapOf("count" to 2L)))
            assertEquals(9L, FoodRepositoryImpl.parseBestSellingEntryCount(9L))

            // Malformed / invalid values rejected
            assertNull(FoodRepositoryImpl.parseBestSellingEntryCount(mapOf("soldCount" to 0L)))
            assertNull(FoodRepositoryImpl.parseBestSellingEntryCount(mapOf("soldCount" to -3L)))
            assertNull(FoodRepositoryImpl.parseBestSellingEntryCount(mapOf("soldCount" to 4.5)))
            assertNull(FoodRepositoryImpl.parseBestSellingEntryCount(mapOf("soldCount" to "10")))
            assertNull(FoodRepositoryImpl.parseBestSellingEntryCount(mapOf("soldCount" to true)))
            assertNull(FoodRepositoryImpl.parseBestSellingEntryCount(Double.NaN))
            assertNull(FoodRepositoryImpl.parseBestSellingEntryCount("bad"))

            // HomeViewModel joins PublicStats/BestSelling with visible foods for Guest & excludes
            // hidden
            val foodRepo = FakeFoodRepository()
            val cartRepo = FakeCartRepository()
            val cat = sampleCategory("cat_001", "Pizza")
            val f1 = sampleFood("food_001", "Pizza A", isActive = true, isAvailable = true)
            val f2 = sampleFood("food_002", "Pizza B", isActive = true, isAvailable = true)
            val fHidden =
                sampleFood("food_003", "Pizza Hidden", isActive = false, isAvailable = false)
            foodRepo.emitCategories(DataStreamState.Success(listOf(cat)))
            foodRepo.emitFoods(DataStreamState.Success(listOf(f1, f2, fHidden)))
            foodRepo.emitBestSellingCounts(
                mapOf("food_002" to 10L, "food_001" to 4L, "food_003" to 99L)
            )

            val homeVm =
                HomeViewModel(
                    foodRepo,
                    ObserveActiveGuestCartUseCase(
                        cartRepository = cartRepo,
                        calculateCartTotalUseCase = CalculateCartTotalUseCase(),
                        applicationScope = backgroundScope,
                    ),
                )
            val bestSelling = homeVm.bestSellingFoodsState.first { it.isNotEmpty() }
            assertEquals(listOf("food_002", "food_001"), bestSelling.map { it.food.id })
            assertEquals(listOf(10L, 4L), bestSelling.map { it.soldCount })
            assertEquals("89.000 ₫", VndFormatter.format(f1.priceVnd))
            assertEquals(
                listOf("food_002", "food_001"),
                MenuFilters.bestSellingFoods(
                        listOf(f1, f2, fHidden),
                        listOf(cat),
                        mapOf("food_002" to 10L, "food_001" to 4L, "food_003" to 99L),
                    )
                    .map { it.food.id },
            )
        }

    @Test
    fun adminDashboardAndAnalyticsViewModels_isolateSessionsAndPersistRangePerAdminOwner() =
        runTest(testDispatcher) {
            val env = CoordinatorEnv(backgroundScope)
            val now = vnMillis(2026, 12, 25, 15, 0)
            env.authRepo.seedAccount(
                uid = "admin-1",
                email = "admin1@food.vn",
                password = "Pass1234",
            )
            env.authRepo.seedAccount(
                uid = "admin-2",
                email = "admin2@food.vn",
                password = "Pass1234",
            )
            env.userRepo.rolesByUid["admin-1"] = UserRole.ADMIN
            env.userRepo.rolesByUid["admin-2"] = UserRole.ADMIN
            env.sessionManager.signIn("admin1@food.vn", "Pass1234")
            advanceUntilIdle()

            val order =
                sampleOrder(
                    orderId = "ord-today",
                    status = OrderStatus.COMPLETED,
                    paymentStatus = PaymentStatus.PAID,
                    createdAt = vnMillis(2026, 12, 25, 10, 0),
                    completedAt = vnMillis(2026, 12, 25, 11, 0),
                    paidAt = vnMillis(2026, 12, 25, 11, 0),
                    items = listOf(sampleItem("item_0", "food_001", "Pizza", 89_000L, 2)),
                )
            env.orderRepo.seedServerOrder(order)
            env.foodRepo.emitCategories(DataStreamState.Success(listOf(sampleCategory())))
            env.foodRepo.emitFoods(
                DataStreamState.Success(
                    listOf(sampleFood("food_001", "Pizza", isActive = true, isAvailable = false))
                )
            )

            val savedHandle = SavedStateHandle()
            val dashVm =
                AdminDashboardViewModel(
                    userSessionManager = env.sessionManager,
                    orderRepository = env.orderRepo,
                    foodRepository = env.foodRepo,
                    bestSellingSyncCoordinator = env.coordinator,
                    computationDispatcher = testDispatcher,
                    clockMillis = { now },
                )
            val analyticsVm =
                AdminAnalyticsViewModel(
                    savedStateHandle = savedHandle,
                    userSessionManager = env.sessionManager,
                    orderRepository = env.orderRepo,
                    foodRepository = env.foodRepo,
                    bestSellingSyncCoordinator = env.coordinator,
                    computationDispatcher = testDispatcher,
                    clockMillis = { now },
                )

            val dashJob = launch { dashVm.uiState.collect {} }
            val analyticsJob = launch { analyticsVm.uiState.collect {} }
            advanceUntilIdle()

            val dashContent = dashVm.uiState.value as AdminDashboardUiState.Content
            assertEquals(178_000L, dashContent.snapshot.todayRevenueVnd)
            assertEquals(1, dashContent.snapshot.outOfStockFoodCount)

            analyticsVm.selectRange(AnalyticsTimeRange.THIS_MONTH)
            advanceUntilIdle()
            val analyticsContent = analyticsVm.uiState.value as AdminAnalyticsUiState.Content
            assertEquals(AnalyticsTimeRange.THIS_MONTH, analyticsContent.snapshot.selectedRange)

            // Recreating ViewModel for SAME admin restores THIS_MONTH from SavedStateHandle
            val recreatedSameAdmin =
                AdminAnalyticsViewModel(
                    savedStateHandle = savedHandle,
                    userSessionManager = env.sessionManager,
                    orderRepository = env.orderRepo,
                    foodRepository = env.foodRepo,
                    bestSellingSyncCoordinator = env.coordinator,
                    computationDispatcher = testDispatcher,
                    clockMillis = { now },
                )
            val recreatedJob = launch { recreatedSameAdmin.uiState.collect {} }
            advanceUntilIdle()
            assertEquals(
                AnalyticsTimeRange.THIS_MONTH,
                (recreatedSameAdmin.uiState.value as AdminAnalyticsUiState.Content)
                    .snapshot
                    .selectedRange,
            )

            // Revoke Admin role -> BOTH Dashboard and Analytics immediately become Unauthorized!
            env.userRepo.rolesByUid["admin-1"] = UserRole.CUSTOMER
            advanceUntilIdle()
            assertEquals(AdminDashboardUiState.Unauthorized, dashVm.uiState.value)
            assertEquals(AdminAnalyticsUiState.Unauthorized, analyticsVm.uiState.value)
            assertFalse(savedHandle.contains("admin_analytics_selected_range"))

            dashJob.cancel()
            analyticsJob.cancel()
            recreatedJob.cancel()
        }

    @Test
    fun task10_1_p2_01_subtotalItemsMismatchOverflowAndMapperDomainParity_rejectedEverywhere() {
        val now = vnMillis(2026, 12, 25, 14, 0)
        val validOrder =
            sampleOrder(
                orderId = "ord-valid",
                status = OrderStatus.COMPLETED,
                paymentStatus = PaymentStatus.PAID,
                createdAt = vnMillis(2026, 12, 25, 10, 0),
                completedAt = vnMillis(2026, 12, 25, 11, 0),
                paidAt = vnMillis(2026, 12, 25, 11, 0),
                shippingFeeVnd = 15_000L,
                items =
                    listOf(
                        sampleItem("item_0", "food_001", "Pizza", 89_000L, 2),
                        sampleItem("item_1", "food_002", "Burger", 65_000L, 1),
                    ),
            )
        assertTrue(AdminAnalyticsEngine.isValidOperationalOrder(validOrder))
        assertTrue(AdminAnalyticsEngine.isRevenueEligibleOrder(validOrder))

        // 1) Inflated subtotal (matches totalAmount = subtotal + shipping, but != sum(items))
        val badSubtotal =
            validOrder.copy(
                orderId = "ord-bad-sub",
                subtotalVnd = validOrder.subtotalVnd + 99_999L,
                totalAmountVnd = validOrder.totalAmountVnd + 99_999L,
            )
        assertFalse(AdminAnalyticsEngine.isValidOperationalOrder(badSubtotal))
        assertFalse(AdminAnalyticsEngine.isRevenueEligibleOrder(badSubtotal))

        // 2) Understated subtotal
        val lowSubtotal =
            validOrder.copy(
                orderId = "ord-low-sub",
                subtotalVnd = validOrder.subtotalVnd - 1_000L,
                totalAmountVnd = validOrder.totalAmountVnd - 1_000L,
            )
        assertFalse(AdminAnalyticsEngine.isValidOperationalOrder(lowSubtotal))
        assertFalse(AdminAnalyticsEngine.isRevenueEligibleOrder(lowSubtotal))

        // 3) Bad lineTotalVnd != unitPriceVnd * quantity
        val badLineTotal =
            validOrder.copy(
                orderId = "ord-bad-line",
                items =
                    listOf(
                        sampleItem(
                            "item_0",
                            "food_001",
                            "Pizza",
                            89_000L,
                            2,
                            lineTotalVnd = 100_000L,
                        )
                    ),
                subtotalVnd = 100_000L,
                shippingFeeVnd = 0L,
                totalAmountVnd = 100_000L,
            )
        assertFalse(AdminAnalyticsEngine.isValidOperationalOrder(badLineTotal))

        // 4) Exact Long overflow across sum(item.lineTotalVnd) MUST NOT saturate & pass validation
        val halfMaxPlus = (Long.MAX_VALUE / 2L) + 10L
        val overflowItemsOrder =
            validOrder.copy(
                orderId = "ord-overflow-items",
                items =
                    listOf(
                        sampleItem(
                            "item_0",
                            "food_001",
                            "A",
                            halfMaxPlus,
                            1,
                            lineTotalVnd = halfMaxPlus,
                        ),
                        sampleItem(
                            "item_1",
                            "food_002",
                            "B",
                            halfMaxPlus,
                            1,
                            lineTotalVnd = halfMaxPlus,
                        ),
                    ),
                subtotalVnd = Long.MAX_VALUE,
                shippingFeeVnd = 0L,
                totalAmountVnd = Long.MAX_VALUE,
            )
        assertNull(AdminAnalyticsEngine.computeExactItemsSubtotalOrNull(overflowItemsOrder.items))
        assertFalse(AdminAnalyticsEngine.isValidOperationalOrder(overflowItemsOrder))
        assertFalse(AdminAnalyticsEngine.isRevenueEligibleOrder(overflowItemsOrder))

        // 5) Negative shipping fee / zero quantity / negative price
        assertFalse(
            AdminAnalyticsEngine.isValidOperationalOrder(
                validOrder.copy(orderId = "ord-neg-ship", shippingFeeVnd = -1L)
            )
        )
        assertFalse(
            AdminAnalyticsEngine.isValidOperationalOrder(
                validOrder.copy(
                    orderId = "ord-zero-qty",
                    items =
                        listOf(
                            sampleItem("item_0", "food_001", "Pizza", 89_000L, 0, lineTotalVnd = 0L)
                        ),
                )
            )
        )

        // 6) OrderSnapshotMapper rejects the exact same bad subtotal raw RTDB map!
        val rawBadSubtotalMap =
            mapOf(
                "orderId" to "ord-raw-bad-sub",
                "userId" to "cust-1",
                "paymentMethod" to "COD",
                "paymentStatus" to "PAID",
                "status" to "COMPLETED",
                "subtotal" to 342_999L, // actual sum(items) = 243_000
                "shippingFee" to 15_000L,
                "totalAmount" to 357_999L,
                "createdAt" to vnMillis(2026, 12, 25, 10, 0),
                "paidAt" to vnMillis(2026, 12, 25, 11, 0),
                "completedAt" to vnMillis(2026, 12, 25, 11, 0),
                "deliveryAddress" to
                    mapOf(
                        "addressId" to "addr_1",
                        "recipientName" to "A",
                        "phone" to "0901234567",
                        "addressLine" to "125 NTMK",
                    ),
                "items" to
                    mapOf(
                        "item_0" to
                            mapOf(
                                "foodId" to "food_001",
                                "foodName" to "Pizza",
                                "imagePath" to "p.jpg",
                                "unitPriceVnd" to 89_000L,
                                "quantity" to 2,
                                "note" to "",
                                "lineTotalVnd" to 178_000L,
                            ),
                        "item_1" to
                            mapOf(
                                "foodId" to "food_002",
                                "foodName" to "Burger",
                                "imagePath" to "b.jpg",
                                "unitPriceVnd" to 65_000L,
                                "quantity" to 1,
                                "note" to "",
                                "lineTotalVnd" to 65_000L,
                            ),
                    ),
                "statusHistory" to
                    mapOf(
                        "evt_created" to
                            mapOf(
                                "eventId" to "evt_created",
                                "status" to "PENDING",
                                "timestamp" to vnMillis(2026, 12, 25, 10, 0),
                                "actorUid" to "cust-1",
                                "actorRole" to "CUSTOMER",
                                "reason" to "",
                            )
                    ),
            )
        assertNull(OrderSnapshotMapper.parseOrderMap("ord-raw-bad-sub", rawBadSubtotalMap))
        val rawValidMap =
            rawBadSubtotalMap + mapOf("subtotal" to 243_000L, "totalAmount" to 258_000L)
        assertNotNull(OrderSnapshotMapper.parseOrderMap("ord-raw-bad-sub", rawValidMap))

        // 7) Dashboard, Analytics, and BestSelling all exclude invalid orders completely
        val mixed = listOf(validOrder, badSubtotal, lowSubtotal, badLineTotal, overflowItemsOrder)
        val dash = AdminAnalyticsEngine.computeDashboard(mixed, emptyList(), emptyList(), now)
        val analytics =
            AdminAnalyticsEngine.computeAnalytics(
                mixed,
                emptyList(),
                AnalyticsTimeRange.ALL_TIME,
                now,
            )
        assertEquals(258_000L, dash.todayRevenueVnd)
        assertEquals(1, dash.todayCompletedPaidOrders)
        assertEquals(4, dash.skippedMalformedOrderCount)
        assertEquals(258_000L, analytics.rangeRevenueVnd)
        assertEquals(4, analytics.skippedMalformedOrderCount)
        val eval = AdminAnalyticsEngine.evaluatePublicBestSelling(mixed)
        assertEquals(4, eval.invalidOrderCount)
        assertEquals(mapOf("food_001" to 2L, "food_002" to 1L), eval.bestSellingMap)
    }

    @Test
    fun task10_1_p2_02_bestSellingPreservesOldTableOnMissingPaidAtMixedBadOrdersAndAllowsPrepaid() =
        runTest(testDispatcher) {
            val env = CoordinatorEnv(backgroundScope)
            env.authRepo.seedAccount(
                uid = "admin-1",
                email = "admin@food.vn",
                password = "Pass1234",
            )
            env.userRepo.rolesByUid["admin-1"] = UserRole.ADMIN
            env.sessionManager.signIn("admin@food.vn", "Pass1234")
            advanceUntilIdle()
            val gen = env.sessionManager.currentSessionGeneration

            val order1 =
                sampleOrder(
                    orderId = "ord-1",
                    status = OrderStatus.COMPLETED,
                    paymentStatus = PaymentStatus.PAID,
                    createdAt = 1_798_000_000_000L,
                    completedAt = 1_798_001_000_000L,
                    paidAt = 1_798_001_000_000L,
                    items =
                        listOf(
                            sampleItem("item_0", "food_001", "Pizza", 89_000L, 2, note = "A"),
                            sampleItem("item_1", "food_001", "Pizza", 89_000L, 3, note = "B"),
                            sampleItem("item_2", "food_002", "Burger", 65_000L, 1),
                        ),
                )
            env.statsRepo.fetchHandler = { ServerAllOrdersFetchResult.Success(listOf(order1), 0) }
            val initial =
                env.coordinator.syncNow("admin-1", gen, BestSellingSyncTrigger.MANUAL_REFRESH)
            assertTrue(initial is BestSellingSyncResult.Synced)
            val expectedOriginal = mapOf("food_001" to 5L, "food_002" to 1L)
            assertEquals(expectedOriginal, env.statsRepo.storedPublicBestSelling)
            val writesBefore = env.statsRepo.writtenHistory.size

            // Case A: COMPLETED + PAID missing paidAt -> MUST preserve old table & report
            // SkippedMalformedData!
            env.statsRepo.fetchHandler = {
                ServerAllOrdersFetchResult.Success(listOf(order1.copy(paidAt = null)), 0)
            }
            val missingPaidAtRes =
                env.coordinator.syncNow("admin-1", gen, BestSellingSyncTrigger.MANUAL_REFRESH)
            assertEquals(BestSellingSyncResult.SkippedMalformedData(1), missingPaidAtRes)
            assertEquals(expectedOriginal, env.statsRepo.storedPublicBestSelling)
            assertEquals(writesBefore, env.statsRepo.writtenHistory.size)
            assertEquals(
                BestSellingSyncUiState.Error(isMalformedData = true),
                env.coordinator.syncState.value,
            )

            // Case B: MIXED valid + corrupted order (bad subtotal) -> MUST NOT silently drop &
            // write partial table!
            val order2 =
                sampleOrder(
                    orderId = "ord-2",
                    status = OrderStatus.COMPLETED,
                    paymentStatus = PaymentStatus.PAID,
                    createdAt = 1_798_002_000_000L,
                    completedAt = 1_798_003_000_000L,
                    paidAt = 1_798_003_000_000L,
                    items = listOf(sampleItem("item_0", "food_003", "Gà rán", 50_000L, 2)),
                )
            val mixedBad =
                order1.copy(
                    orderId = "ord-bad-sub",
                    subtotalVnd = order1.subtotalVnd + 10_000L,
                    totalAmountVnd = order1.totalAmountVnd + 10_000L,
                )
            env.statsRepo.fetchHandler = {
                ServerAllOrdersFetchResult.Success(listOf(order2, mixedBad), 0)
            }
            val mixedRes =
                env.coordinator.syncNow("admin-1", gen, BestSellingSyncTrigger.MANUAL_REFRESH)
            assertEquals(BestSellingSyncResult.SkippedMalformedData(1), mixedRes)
            assertEquals(expectedOriginal, env.statsRepo.storedPublicBestSelling)
            assertEquals(writesBefore, env.statsRepo.writtenHistory.size)

            // Case C: Inconsistent COMPLETED + UNPAID -> MUST preserve old table!
            env.statsRepo.fetchHandler = {
                ServerAllOrdersFetchResult.Success(
                    listOf(order1.copy(paymentStatus = PaymentStatus.UNPAID, paidAt = null)),
                    0,
                )
            }
            val inconsistentRes =
                env.coordinator.syncNow("admin-1", gen, BestSellingSyncTrigger.MANUAL_REFRESH)
            assertEquals(BestSellingSyncResult.SkippedMalformedData(1), inconsistentRes)
            assertEquals(expectedOriginal, env.statsRepo.storedPublicBestSelling)

            // Case D: Prepaid-style order with paidAt < completedAt (ZaloPay-compatible) -> VALID &
            // replaces table!
            val prepaidOrder =
                order2.copy(
                    orderId = "ord-prepaid-compatible",
                    paidAt = 1_798_002_000_000L, // paid at creation
                    completedAt =
                        1_798_005_000_000L, // delivered 3000s later (paidAt != completedAt!)
                )
            assertTrue(AdminAnalyticsEngine.isRevenueEligibleOrder(prepaidOrder))
            env.statsRepo.fetchHandler = {
                ServerAllOrdersFetchResult.Success(listOf(order1, prepaidOrder), 0)
            }
            val recoveredRes =
                env.coordinator.syncNow("admin-1", gen, BestSellingSyncTrigger.MANUAL_REFRESH)
            assertTrue(recoveredRes is BestSellingSyncResult.Synced)
            assertEquals(
                mapOf("food_001" to 5L, "food_003" to 2L, "food_002" to 1L),
                env.statsRepo.storedPublicBestSelling,
            )

            // Case E: Clean valid dataset with only PENDING orders (0 eligible, 0 malformed) ->
            // clears table!
            val pendingOnly =
                sampleOrder(
                    orderId = "ord-pending",
                    status = OrderStatus.PENDING,
                    paymentStatus = PaymentStatus.UNPAID,
                    createdAt = 1_798_006_000_000L,
                    items = listOf(sampleItem("item_0", "food_001", "Pizza", 89_000L, 1)),
                )
            env.statsRepo.fetchHandler = {
                ServerAllOrdersFetchResult.Success(listOf(pendingOnly), 0)
            }
            val clearedRes =
                env.coordinator.syncNow("admin-1", gen, BestSellingSyncTrigger.MANUAL_REFRESH)
            assertTrue(clearedRes is BestSellingSyncResult.Synced && clearedRes.clearedTable)
            assertNull(env.statsRepo.storedPublicBestSelling)
        }

    @Test
    fun task10_1_p3_01_dashboardAndAnalyticsAutoRefreshAcrossVietnamMidnightWeekMonthYearAndOffset() =
        runTest(StandardTestDispatcher()) {
            val stdDispatcher = StandardTestDispatcher(testScheduler)
            val env = CoordinatorEnv(backgroundScope)
            env.authRepo.seedAccount(
                uid = "admin-1",
                email = "admin@food.vn",
                password = "Pass1234",
            )
            env.userRepo.rolesByUid["admin-1"] = UserRole.ADMIN
            env.sessionManager.signIn("admin@food.vn", "Pass1234")
            runCurrent()

            // Start 5 seconds before Vietnam New Year midnight: Thu 31/12/2026 23:59:55
            // Asia/Ho_Chi_Minh
            // Crossing 5s into Fri 01/01/2027 00:00:00 crosses BOTH day, month, and year
            // boundaries!
            val baseNow = vnMillis(2026, 12, 31, 23, 59, 55, 0)
            val dec31Order =
                sampleOrder(
                    orderId = "ord-dec31",
                    status = OrderStatus.COMPLETED,
                    paymentStatus = PaymentStatus.PAID,
                    createdAt = vnMillis(2026, 12, 31, 20, 0),
                    completedAt = vnMillis(2026, 12, 31, 21, 0),
                    paidAt = vnMillis(2026, 12, 31, 21, 0),
                    items = listOf(sampleItem("item_0", "food_001", "Pizza", 89_000L, 1)),
                )
            env.orderRepo.seedServerOrder(dec31Order)
            env.foodRepo.emitCategories(DataStreamState.Success(listOf(sampleCategory())))
            env.foodRepo.emitFoods(DataStreamState.Success(listOf(sampleFood("food_001", "Pizza"))))
            env.foodRepo.setServerTimeOffsetMillis(0L)

            val dashVm =
                AdminDashboardViewModel(
                    userSessionManager = env.sessionManager,
                    orderRepository = env.orderRepo,
                    foodRepository = env.foodRepo,
                    bestSellingSyncCoordinator = env.coordinator,
                    computationDispatcher = stdDispatcher,
                    clockMillis = { baseNow + testScheduler.currentTime },
                )
            val analyticsVm =
                AdminAnalyticsViewModel(
                    savedStateHandle = SavedStateHandle(),
                    userSessionManager = env.sessionManager,
                    orderRepository = env.orderRepo,
                    foodRepository = env.foodRepo,
                    bestSellingSyncCoordinator = env.coordinator,
                    computationDispatcher = stdDispatcher,
                    clockMillis = { baseNow + testScheduler.currentTime },
                )

            val dashEmissions = mutableListOf<AdminDashboardUiState>()
            val analyticsEmissions = mutableListOf<AdminAnalyticsUiState>()
            val dashJob = launch(stdDispatcher) { dashVm.uiState.collect { dashEmissions.add(it) } }
            val analyticsJob =
                launch(stdDispatcher) { analyticsVm.uiState.collect { analyticsEmissions.add(it) } }
            runCurrent()

            // Before midnight (31/12/2026 23:59:55): dec31Order is TODAY, THIS_WEEK, THIS_MONTH!
            val dashBefore = dashVm.uiState.value as AdminDashboardUiState.Content
            val analyticsBefore = analyticsVm.uiState.value as AdminAnalyticsUiState.Content
            assertEquals(89_000L, dashBefore.snapshot.todayRevenueVnd)
            assertEquals(1, dashBefore.snapshot.todayTotalOrders)
            assertEquals(89_000L, analyticsBefore.snapshot.todayRevenueVnd)
            assertEquals(89_000L, analyticsBefore.snapshot.monthRevenueVnd)
            assertEquals("31/12", analyticsBefore.snapshot.last7DaysRevenue.last().labelDdMm)

            // Same-day foreground resume or small offset jitter must NOT cause redundant emissions
            val countBeforeSameDay = dashEmissions.size
            env.foodRepo.onAppForegrounded()
            runCurrent()
            assertEquals(countBeforeSameDay, dashEmissions.size)

            // Advance virtual time 5 seconds across midnight -> 01/01/2027 00:00:00 (NO Firebase
            // emission!)
            advanceTimeBy(5_000L)
            runCurrent()

            val dashAfter = dashVm.uiState.value as AdminDashboardUiState.Content
            val analyticsAfter = analyticsVm.uiState.value as AdminAnalyticsUiState.Content
            assertEquals(0L, dashAfter.snapshot.todayRevenueVnd)
            assertEquals(0, dashAfter.snapshot.todayTotalOrders)
            assertEquals(0L, analyticsAfter.snapshot.todayRevenueVnd)
            // Month changed (Dec -> Jan), so monthRevenue resets to 0, while THIS_WEEK (Mon
            // 28/12..Sun 03/01) still has 89k!
            assertEquals(0L, analyticsAfter.snapshot.monthRevenueVnd)
            assertEquals(89_000L, analyticsAfter.snapshot.weekRevenueVnd)
            assertEquals("01/01", analyticsAfter.snapshot.last7DaysRevenue.last().labelDdMm)
            assertEquals(89_000L, analyticsAfter.snapshot.last7DaysRevenue[5].revenueVnd) // 31/12
            assertEquals(0L, analyticsAfter.snapshot.last7DaysRevenue[6].revenueVnd) // 01/01

            // Advance 3 full days to Monday 04/01/2027 00:00:00 -> crosses week boundary (Sun ->
            // Mon)!
            advanceTimeBy(3L * 24L * 60L * 60L * 1000L)
            runCurrent()
            val analyticsNewWeek = analyticsVm.uiState.value as AdminAnalyticsUiState.Content
            assertEquals(0L, analyticsNewWeek.snapshot.weekRevenueVnd)
            assertEquals("04/01", analyticsNewWeek.snapshot.last7DaysRevenue.last().labelDdMm)

            // Server time offset pushing clock forward by +24h -> immediately shifts to 05/01!
            env.foodRepo.setServerTimeOffsetMillis(24L * 60L * 60L * 1000L)
            runCurrent()
            val analyticsOffset = analyticsVm.uiState.value as AdminAnalyticsUiState.Content
            assertEquals("05/01", analyticsOffset.snapshot.last7DaysRevenue.last().labelDdMm)

            dashJob.cancel()
            analyticsJob.cancel()
        }

    @Test
    fun task10_2_p2_01_timestampChronologyRejectedAcrossMapperAnalyticsAndBestSelling() =
        runTest(testDispatcher) {
            val env = CoordinatorEnv(backgroundScope)
            env.authRepo.seedAccount(
                uid = "admin-1",
                email = "admin@food.vn",
                password = "Pass1234",
            )
            env.userRepo.rolesByUid["admin-1"] = UserRole.ADMIN
            env.sessionManager.signIn("admin@food.vn", "Pass1234")
            advanceUntilIdle()
            val gen = env.sessionManager.currentSessionGeneration

            val created = vnMillis(2026, 12, 25, 10, 0)
            val paid = vnMillis(2026, 12, 25, 10, 30)
            val completed = vnMillis(2026, 12, 25, 11, 0)

            val validOrder =
                sampleOrder(
                    orderId = "ord-valid-chrono",
                    status = OrderStatus.COMPLETED,
                    paymentStatus = PaymentStatus.PAID,
                    createdAt = created,
                    paidAt = paid,
                    completedAt = completed,
                    items =
                        listOf(
                            sampleItem("item_0", "food_001", "Pizza", 89_000L, 2),
                            sampleItem("item_1", "food_002", "Burger", 65_000L, 1),
                        ),
                )
            assertTrue(AdminAnalyticsEngine.isValidOperationalOrder(validOrder))
            assertTrue(AdminAnalyticsEngine.isRevenueEligibleOrder(validOrder))

            // 1. completedAt before createdAt
            val completedBeforeCreated =
                validOrder.copy(
                    orderId = "ord-comp-before-create",
                    paidAt = created - 1_000L,
                    completedAt = created - 1_000L,
                )
            assertFalse(AdminAnalyticsEngine.isValidOperationalOrder(completedBeforeCreated))
            assertFalse(AdminAnalyticsEngine.isRevenueEligibleOrder(completedBeforeCreated))

            // 2. paidAt before createdAt (for COD)
            val paidBeforeCreated =
                validOrder.copy(
                    orderId = "ord-paid-before-create",
                    paidAt = created - 1_000L,
                    completedAt = completed,
                )
            assertFalse(AdminAnalyticsEngine.isValidOperationalOrder(paidBeforeCreated))
            assertFalse(AdminAnalyticsEngine.isRevenueEligibleOrder(paidBeforeCreated))

            // 3. paidAt after completedAt
            val paidAfterCompleted =
                validOrder.copy(
                    orderId = "ord-paid-after-comp",
                    paidAt = completed + 1_000L,
                    completedAt = completed,
                )
            assertFalse(AdminAnalyticsEngine.isValidOperationalOrder(paidAfterCompleted))
            assertFalse(AdminAnalyticsEngine.isRevenueEligibleOrder(paidAfterCompleted))

            // 4. OrderSnapshotMapper rejects raw RTDB maps with invalid chronology
            val baseRawMap =
                mapOf(
                    "orderId" to "ord-raw-chrono",
                    "userId" to "cust-1",
                    "paymentMethod" to "COD",
                    "paymentStatus" to "PAID",
                    "status" to "COMPLETED",
                    "subtotal" to 243_000L,
                    "shippingFee" to 15_000L,
                    "totalAmount" to 258_000L,
                    "createdAt" to created,
                    "paidAt" to paid,
                    "completedAt" to completed,
                    "deliveryAddress" to
                        mapOf(
                            "addressId" to "addr_1",
                            "recipientName" to "A",
                            "phone" to "0901234567",
                            "addressLine" to "125 NTMK",
                        ),
                    "items" to
                        mapOf(
                            "item_0" to
                                mapOf(
                                    "foodId" to "food_001",
                                    "foodName" to "Pizza",
                                    "imagePath" to "p.jpg",
                                    "unitPriceVnd" to 89_000L,
                                    "quantity" to 2,
                                    "note" to "",
                                    "lineTotalVnd" to 178_000L,
                                ),
                            "item_1" to
                                mapOf(
                                    "foodId" to "food_002",
                                    "foodName" to "Burger",
                                    "imagePath" to "b.jpg",
                                    "unitPriceVnd" to 65_000L,
                                    "quantity" to 1,
                                    "note" to "",
                                    "lineTotalVnd" to 65_000L,
                                ),
                        ),
                    "statusHistory" to
                        mapOf(
                            "evt_created" to
                                mapOf(
                                    "eventId" to "evt_created",
                                    "status" to "PENDING",
                                    "timestamp" to created,
                                    "actorUid" to "cust-1",
                                    "actorRole" to "CUSTOMER",
                                    "reason" to "",
                                )
                        ),
                )
            assertNotNull(OrderSnapshotMapper.parseOrderMap("ord-raw-chrono", baseRawMap))
            assertNull(
                OrderSnapshotMapper.parseOrderMap(
                    "ord-raw-chrono",
                    baseRawMap +
                        mapOf(
                            "completedAt" to (created - 86_400_000L),
                            "paidAt" to (created - 86_400_000L),
                        ),
                )
            )
            assertNull(
                OrderSnapshotMapper.parseOrderMap(
                    "ord-raw-chrono",
                    baseRawMap + mapOf("paidAt" to (completed + 1_000L)),
                )
            )

            // 5. Dashboard & Analytics exclude all 3 invalid orders
            val mixedList =
                listOf(validOrder, completedBeforeCreated, paidBeforeCreated, paidAfterCompleted)
            val dash =
                AdminAnalyticsEngine.computeDashboard(
                    mixedList,
                    emptyList(),
                    emptyList(),
                    completed,
                )
            val analytics =
                AdminAnalyticsEngine.computeAnalytics(
                    mixedList,
                    emptyList(),
                    AnalyticsTimeRange.ALL_TIME,
                    completed,
                )
            assertEquals(243_000L, dash.todayRevenueVnd)
            assertEquals(1, dash.todayCompletedPaidOrders)
            assertEquals(3, dash.skippedMalformedOrderCount)
            assertEquals(243_000L, analytics.rangeRevenueVnd)
            assertEquals(3, analytics.skippedMalformedOrderCount)

            // 6. BestSellingSyncCoordinator preserves existing valid table on solo or mixed bad
            // timestamps and recovers after fixing data
            env.statsRepo.fetchHandler = {
                ServerAllOrdersFetchResult.Success(listOf(validOrder), 0)
            }
            val rInit =
                env.coordinator.syncNow("admin-1", gen, BestSellingSyncTrigger.MANUAL_REFRESH)
            assertTrue(rInit is BestSellingSyncResult.Synced)
            val originalTable = mapOf("food_001" to 2L, "food_002" to 1L)
            assertEquals(originalTable, env.statsRepo.storedPublicBestSelling)

            // Solo completedBeforeCreated -> preserved
            env.statsRepo.fetchHandler = {
                ServerAllOrdersFetchResult.Success(listOf(completedBeforeCreated), 0)
            }
            val rSolo =
                env.coordinator.syncNow("admin-1", gen, BestSellingSyncTrigger.MANUAL_REFRESH)
            assertEquals(BestSellingSyncResult.SkippedMalformedData(1), rSolo)
            assertEquals(originalTable, env.statsRepo.storedPublicBestSelling)

            // Mixed valid + paidAfterCompleted -> preserved (NOT partial overwrite!)
            val validOrder2 =
                validOrder.copy(
                    orderId = "ord-valid-2",
                    items = listOf(sampleItem("item_0", "food_003", "Gà rán", 50_000L, 4)),
                    subtotalVnd = 200_000L,
                    totalAmountVnd = 200_000L,
                )
            env.statsRepo.fetchHandler = {
                ServerAllOrdersFetchResult.Success(listOf(validOrder2, paidAfterCompleted), 0)
            }
            val rMixed =
                env.coordinator.syncNow("admin-1", gen, BestSellingSyncTrigger.MANUAL_REFRESH)
            assertEquals(BestSellingSyncResult.SkippedMalformedData(1), rMixed)
            assertEquals(originalTable, env.statsRepo.storedPublicBestSelling)

            // Fix data & retry -> succeeds with updated totals
            env.statsRepo.fetchHandler = {
                ServerAllOrdersFetchResult.Success(listOf(validOrder, validOrder2), 0)
            }
            val rFixed =
                env.coordinator.syncNow("admin-1", gen, BestSellingSyncTrigger.MANUAL_REFRESH)
            assertTrue(rFixed is BestSellingSyncResult.Synced)
            assertEquals(
                mapOf("food_003" to 4L, "food_001" to 2L, "food_002" to 1L),
                env.statsRepo.storedPublicBestSelling,
            )
        }
}
