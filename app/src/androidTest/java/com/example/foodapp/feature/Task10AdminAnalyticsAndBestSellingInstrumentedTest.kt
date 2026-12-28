package com.example.foodapp.feature

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.foodapp.BuildConfig
import com.example.foodapp.core.ui.StoreSettingsUiState
import com.example.foodapp.core.ui.UiState
import com.example.foodapp.core.ui.theme.FoodAppTheme
import com.example.foodapp.di.CartFoundationDebugEntryPoint
import com.example.foodapp.domain.model.AdminAnalyticsEngine
import com.example.foodapp.domain.model.AnalyticsTimeRange
import com.example.foodapp.domain.model.AuthResult
import com.example.foodapp.domain.model.AuthUser
import com.example.foodapp.domain.model.BestSellingFoodItem
import com.example.foodapp.domain.model.Category
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.DeliveryAddressSnapshot
import com.example.foodapp.domain.model.Food
import com.example.foodapp.domain.model.Order
import com.example.foodapp.domain.model.OrderCreateTransactionResult
import com.example.foodapp.domain.model.OrderItem
import com.example.foodapp.domain.model.OrderRules
import com.example.foodapp.domain.model.OrderStatus
import com.example.foodapp.domain.model.OrderStatusEvent
import com.example.foodapp.domain.model.OrderTransitionResult
import com.example.foodapp.domain.model.PaymentMethod
import com.example.foodapp.domain.model.PaymentStatus
import com.example.foodapp.domain.model.PendingCheckout
import com.example.foodapp.domain.model.PendingCheckoutItem
import com.example.foodapp.domain.model.PendingCheckoutState
import com.example.foodapp.domain.model.StoreSettings
import com.example.foodapp.domain.model.UserRole
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.usecase.BestSellingSyncResult
import com.example.foodapp.domain.usecase.BestSellingSyncTrigger
import com.example.foodapp.domain.usecase.BestSellingSyncUiState
import com.example.foodapp.feature.admin.AdminAnalyticsScreen
import com.example.foodapp.feature.admin.AdminAnalyticsUiState
import com.example.foodapp.feature.admin.AdminDashboardScreen
import com.example.foodapp.feature.admin.AdminDashboardUiState
import com.example.foodapp.feature.admin.AdminNavTab
import com.example.foodapp.feature.home.HomeScreen
import dagger.hilt.android.EntryPointAccessors
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Task10AdminAnalyticsAndBestSellingInstrumentedTest {

    @get:Rule val composeRule = createComposeRule()

    private val appContext: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext

    private fun debugEntryPoint(): CartFoundationDebugEntryPoint =
        EntryPointAccessors.fromApplication(appContext, CartFoundationDebugEntryPoint::class.java)

    private fun rtdbAdminRequest(path: String, jsonBody: String?, method: String = "PUT"): Int {
        val cleanPath = path.trimStart('/')
        val url =
            URL(
                "http://${BuildConfig.FIREBASE_EMULATOR_HOST}:${BuildConfig.FIREBASE_EMULATOR_PORT}/$cleanPath.json?ns=demo-uilovefoodapp-default-rtdb"
            )
        val conn = (url.openConnection() as HttpURLConnection)
        conn.requestMethod = method
        conn.setRequestProperty("Authorization", "Bearer owner")
        conn.connectTimeout = 5_000
        conn.readTimeout = 5_000
        if (jsonBody != null) {
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(jsonBody) }
        }
        val code = conn.responseCode
        conn.disconnect()
        return code
    }

    private fun rtdbAdminGet(path: String): String {
        val cleanPath = path.trimStart('/')
        val url =
            URL(
                "http://${BuildConfig.FIREBASE_EMULATOR_HOST}:${BuildConfig.FIREBASE_EMULATOR_PORT}/$cleanPath.json?ns=demo-uilovefoodapp-default-rtdb"
            )
        val conn = (url.openConnection() as HttpURLConnection)
        conn.requestMethod = "GET"
        conn.setRequestProperty("Authorization", "Bearer owner")
        conn.connectTimeout = 5_000
        conn.readTimeout = 5_000
        val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        conn.disconnect()
        return body.trim()
    }

    private fun buildPendingCheckout(
        orderId: String,
        uid: String,
        items: List<PendingCheckoutItem>,
        shippingFeeVnd: Long,
    ): PendingCheckout {
        val subtotal = items.sumOf { it.lineTotalVnd }
        val total = subtotal + shippingFeeVnd
        val address =
            DeliveryAddressSnapshot(
                addressId = "addr_t10",
                recipientName = "Khách Task 10",
                phone = "0901234567",
                addressLine = "125 Nguyễn Thị Minh Khai, Quận 1",
                note = "Gọi trước khi giao",
            )
        val fp =
            OrderRules.computeContentFingerprint(
                uid = uid,
                deliveryAddress = address,
                orderNote = "Task 10 E2E",
                paymentMethod = PaymentMethod.COD,
                subtotalVnd = subtotal,
                shippingFeeVnd = shippingFeeVnd,
                totalAmountVnd = total,
                items =
                    items.map {
                        OrderRules.FingerprintItem(
                            foodId = it.foodId,
                            foodName = it.foodName,
                            unitPriceVnd = it.unitPriceVnd,
                            quantity = it.quantity,
                            note = it.normalizedNote,
                            lineTotalVnd = it.lineTotalVnd,
                        )
                    },
            )
        return PendingCheckout(
            orderId = orderId,
            uid = uid,
            ownerKey = "user:$uid",
            deliveryAddress = address,
            orderNote = "Task 10 E2E",
            paymentMethod = PaymentMethod.COD,
            subtotalVnd = subtotal,
            shippingFeeVnd = shippingFeeVnd,
            totalAmountVnd = total,
            freeShippingThresholdVnd = 150_000L,
            minimumOrderVnd = 30_000L,
            contentFingerprint = fp,
            state = PendingCheckoutState.PREPARED,
            createdAt = System.currentTimeMillis(),
            updatedAt = System.currentTimeMillis(),
            items = items,
        )
    }

    @Test
    fun task10_realFirebaseEmulator_tc15_tc20_tc26_bestSellingSync_concurrency_revocation_andEmptyClear() =
        runBlocking {
            val ep = debugEntryPoint()
            val sessionManager = ep.userSessionManager()
            val orderRepo = ep.orderRepository()
            val foodRepo = ep.foodRepository()
            val updateUseCase = ep.updateOrderStatusUseCase()
            val syncCoordinator = ep.bestSellingSyncCoordinator()

            val suffix = UUID.randomUUID().toString().take(8)
            val customerEmail = "t10cust_$suffix@foodapp.vn"
            val adminEmail = "t10admin_$suffix@foodapp.vn"
            val password = "Password123!"
            val orderId1 = UUID.randomUUID().toString()
            val orderId2 = UUID.randomUUID().toString()
            val orderIdFailed = UUID.randomUUID().toString()
            var customerUid = ""
            var adminUid = ""

            // Snapshot any pre-existing Orders so test operates cleanly and restores afterwards.
            val previousOrdersJson = rtdbAdminGet("Orders")
            val previousBestSellingJson = rtdbAdminGet("PublicStats/BestSelling")

            try {
                // Start from clean Orders & PublicStats/BestSelling on Emulator
                assertEquals(200, rtdbAdminRequest("Orders", null, "DELETE"))
                assertEquals(200, rtdbAdminRequest("PublicStats/BestSelling", null, "DELETE"))
                withTimeout(10_000L) { foodRepo.isRtdbConnected.first { it } }

                // 1. Register Customer and place 3 COD orders (multi-line food_001 + food_002 +
                // delivery failed)
                val regCust =
                    sessionManager.register("Khách T10", customerEmail, "0901234567", password)
                assertTrue("Customer register failed: $regCust", regCust is AuthResult.Success)
                val custSession =
                    withTimeout(10_000L) {
                        sessionManager.sessionState.first { it is UserSessionState.Customer }
                            as UserSessionState.Customer
                    }
                customerUid = custSession.user.uid

                val pending1 =
                    buildPendingCheckout(
                        orderId = orderId1,
                        uid = customerUid,
                        items =
                            listOf(
                                PendingCheckoutItem(
                                    lineIndex = 0,
                                    cartItemId = 1L,
                                    foodId = "food_001",
                                    foodName = "Pizza phô mai Margherita",
                                    imagePath = "file:///android_asset/food/margherita.jpg",
                                    unitPriceVnd = 89_000L,
                                    quantity = 2,
                                    normalizedNote = "Ít cay",
                                    lineTotalVnd = 178_000L,
                                ),
                                PendingCheckoutItem(
                                    lineIndex = 1,
                                    cartItemId = 2L,
                                    foodId = "food_001",
                                    foodName = "Pizza phô mai Margherita",
                                    imagePath = "file:///android_asset/food/margherita.jpg",
                                    unitPriceVnd = 89_000L,
                                    quantity = 1,
                                    normalizedNote = "Thêm phô mai",
                                    lineTotalVnd = 89_000L,
                                ),
                                PendingCheckoutItem(
                                    lineIndex = 2,
                                    cartItemId = 3L,
                                    foodId = "food_002",
                                    foodName = "Pizza xúc xích Pepperoni",
                                    imagePath = "file:///android_asset/food/pepperoni.jpg",
                                    unitPriceVnd = 115_000L,
                                    quantity = 1,
                                    normalizedNote = "",
                                    lineTotalVnd = 115_000L,
                                ),
                            ),
                        shippingFeeVnd = 0L,
                    )
                val pending2 =
                    buildPendingCheckout(
                        orderId = orderId2,
                        uid = customerUid,
                        items =
                            listOf(
                                PendingCheckoutItem(
                                    lineIndex = 0,
                                    cartItemId = 4L,
                                    foodId = "food_001",
                                    foodName = "Pizza phô mai Margherita",
                                    imagePath = "file:///android_asset/food/margherita.jpg",
                                    unitPriceVnd = 89_000L,
                                    quantity = 2,
                                    normalizedNote = "",
                                    lineTotalVnd = 178_000L,
                                )
                            ),
                        shippingFeeVnd = 0L,
                    )
                val pendingFailed =
                    buildPendingCheckout(
                        orderId = orderIdFailed,
                        uid = customerUid,
                        items =
                            listOf(
                                PendingCheckoutItem(
                                    lineIndex = 0,
                                    cartItemId = 5L,
                                    foodId = "food_002",
                                    foodName = "Pizza xúc xích Pepperoni",
                                    imagePath = "file:///android_asset/food/pepperoni.jpg",
                                    unitPriceVnd = 115_000L,
                                    quantity = 4,
                                    normalizedNote = "",
                                    lineTotalVnd = 460_000L,
                                )
                            ),
                        shippingFeeVnd = 0L,
                    )

                assertTrue(
                    orderRepo.submitOrderTransaction(pending1)
                        is OrderCreateTransactionResult.Created
                )
                assertTrue(
                    orderRepo.submitOrderTransaction(pending2)
                        is OrderCreateTransactionResult.Created
                )
                assertTrue(
                    orderRepo.submitOrderTransaction(pendingFailed)
                        is OrderCreateTransactionResult.Created
                )

                // 2. Register Admin, promote via RTDB Emulator, sign in as Admin
                sessionManager.signOut()
                val regAdmin =
                    sessionManager.register("Admin T10", adminEmail, "0909999999", password)
                assertTrue("Admin register failed: $regAdmin", regAdmin is AuthResult.Success)
                adminUid =
                    withTimeout(10_000L) {
                        (sessionManager.sessionState.first { it is UserSessionState.Customer }
                                as UserSessionState.Customer)
                            .user
                            .uid
                    }
                assertEquals(200, rtdbAdminRequest("Roles/$adminUid", "\"ADMIN\""))
                val adminSession =
                    withTimeout(10_000L) {
                        sessionManager.sessionState.first { it is UserSessionState.Admin }
                            as UserSessionState.Admin
                    }
                val adminGen = sessionManager.currentSessionGeneration

                suspend fun advanceToDelivering(oid: String) {
                    assertTrue(
                        updateUseCase(
                            oid,
                            OrderStatus.PENDING,
                            OrderStatus.CONFIRMED,
                            "",
                            adminSession.user.uid,
                            UserRole.ADMIN,
                            adminGen,
                        )
                            is OrderTransitionResult.Success
                    )
                    assertTrue(
                        updateUseCase(
                            oid,
                            OrderStatus.CONFIRMED,
                            OrderStatus.PREPARING,
                            "",
                            adminSession.user.uid,
                            UserRole.ADMIN,
                            adminGen,
                        )
                            is OrderTransitionResult.Success
                    )
                    assertTrue(
                        updateUseCase(
                            oid,
                            OrderStatus.PREPARING,
                            OrderStatus.DELIVERING,
                            "",
                            adminSession.user.uid,
                            UserRole.ADMIN,
                            adminGen,
                        )
                            is OrderTransitionResult.Success
                    )
                }

                // 3. Complete Order 1 & Order 2 (triggers PublicStats/BestSelling automatically)
                advanceToDelivering(orderId1)
                assertTrue(
                    updateUseCase(
                        orderId1,
                        OrderStatus.DELIVERING,
                        OrderStatus.COMPLETED,
                        "",
                        adminSession.user.uid,
                        UserRole.ADMIN,
                        adminGen,
                    )
                        is OrderTransitionResult.Success
                )
                // TC20: Duplicate completion MUST be Conflict and never double-count!
                val duplicateComplete =
                    updateUseCase(
                        orderId1,
                        OrderStatus.DELIVERING,
                        OrderStatus.COMPLETED,
                        "",
                        adminSession.user.uid,
                        UserRole.ADMIN,
                        adminGen,
                    )
                assertTrue(
                    "Expected Conflict on duplicate COD completion, got $duplicateComplete",
                    duplicateComplete is OrderTransitionResult.Conflict,
                )

                advanceToDelivering(orderId2)
                assertTrue(
                    updateUseCase(
                        orderId2,
                        OrderStatus.DELIVERING,
                        OrderStatus.COMPLETED,
                        "",
                        adminSession.user.uid,
                        UserRole.ADMIN,
                        adminGen,
                    )
                        is OrderTransitionResult.Success
                )

                // TC15: Mark Order 3 DELIVERY_FAILED -> must NOT contribute to revenue or
                // BestSelling!
                advanceToDelivering(orderIdFailed)
                assertTrue(
                    updateUseCase(
                        orderIdFailed,
                        OrderStatus.DELIVERING,
                        OrderStatus.DELIVERY_FAILED,
                        "Không liên lạc được khách",
                        adminSession.user.uid,
                        UserRole.ADMIN,
                        adminGen,
                    )
                        is OrderTransitionResult.Success
                )

                // 4. Concurrent sync triggers converge cleanly (TC26)
                val concurrentResults =
                    listOf(
                            async {
                                syncCoordinator.syncNow(
                                    adminUid,
                                    adminGen,
                                    BestSellingSyncTrigger.MANUAL_REFRESH,
                                )
                            },
                            async {
                                syncCoordinator.syncNow(
                                    adminUid,
                                    adminGen,
                                    BestSellingSyncTrigger.MANUAL_REFRESH,
                                )
                            },
                            async {
                                syncCoordinator.syncNow(
                                    adminUid,
                                    adminGen,
                                    BestSellingSyncTrigger.MANUAL_REFRESH,
                                )
                            },
                        )
                        .awaitAll()
                assertTrue(concurrentResults.all { it is BestSellingSyncResult.Synced })

                // Verify RTDB PublicStats/BestSelling directly:
                // food_001 = 2 + 1 (order1) + 2 (order2) = 5; food_002 = 1 (order1 only,
                // orderFailed excluded!)
                val liveCounts =
                    withTimeout(10_000L) {
                        foodRepo.bestSellingCountsState.first { state ->
                            state is DataStreamState.Success &&
                                state.data["food_001"] == 5L &&
                                state.data["food_002"] == 1L &&
                                state.data.size == 2
                        } as DataStreamState.Success
                    }
                assertEquals(mapOf("food_001" to 5L, "food_002" to 1L), liveCounts.data)

                // Verify AdminAnalyticsEngine against live RTDB orders
                val allLiveOrders =
                    withTimeout(10_000L) {
                            orderRepo.observeAllOrders().first {
                                it is DataStreamState.Success && it.data.size == 3
                            } as DataStreamState.Success
                        }
                        .data
                val analytics =
                    AdminAnalyticsEngine.computeAnalytics(
                        orders = allLiveOrders,
                        foods = emptyList(),
                        selectedRange = AnalyticsTimeRange.TODAY,
                        nowMillis =
                            System.currentTimeMillis() +
                                (foodRepo.serverTimeOffsetMillis.value ?: 0L),
                    )
                // Order1 (89k*3 + 115k = 382k) + Order2 (89k*2 = 178k) = 560_000 VND; OrderFailed =
                // 0 VND!
                assertEquals(560_000L, analytics.todayRevenueVnd)
                assertEquals(2, analytics.todayCompletedPaidOrders)
                assertEquals(280_000L, analytics.rangeAverageOrderValueVnd)
                assertEquals(1, analytics.rangeDeliveryFailedOrders)

                // 5. Malformed child order in /Orders -> BestSelling sync skips and PRESERVES old
                // table!
                assertEquals(200, rtdbAdminRequest("Orders/corrupt_node_t10", "{\"bad\":true}"))
                val malformedRes =
                    syncCoordinator.syncNow(
                        adminUid,
                        adminGen,
                        BestSellingSyncTrigger.MANUAL_REFRESH,
                    )
                assertTrue(
                    "Expected SkippedMalformedData, got $malformedRes",
                    malformedRes is BestSellingSyncResult.SkippedMalformedData,
                )
                assertTrue(rtdbAdminGet("PublicStats/BestSelling").contains("\"soldCount\":5"))
                assertEquals(200, rtdbAdminRequest("Orders/corrupt_node_t10", null, "DELETE"))

                // 6. Server confirms empty eligible set -> clears PublicStats/BestSelling!
                assertEquals(200, rtdbAdminRequest("Orders/$orderId1", null, "DELETE"))
                assertEquals(200, rtdbAdminRequest("Orders/$orderId2", null, "DELETE"))
                val emptyRes =
                    syncCoordinator.syncNow(
                        adminUid,
                        adminGen,
                        BestSellingSyncTrigger.MANUAL_REFRESH,
                    )
                assertTrue(
                    "Expected Synced(clearedTable=true), got $emptyRes",
                    emptyRes is BestSellingSyncResult.Synced && emptyRes.clearedTable,
                )
                assertEquals("null", rtdbAdminGet("PublicStats/BestSelling"))

                // 7. Revoking Admin role immediately blocks BestSelling sync!
                assertEquals(200, rtdbAdminRequest("Roles/$adminUid", "\"CUSTOMER\""))
                withTimeout(10_000L) {
                    sessionManager.sessionState.first { it is UserSessionState.Customer }
                }
                val revokedRes =
                    syncCoordinator.syncNow(
                        adminUid,
                        adminGen,
                        BestSellingSyncTrigger.MANUAL_REFRESH,
                    )
                assertEquals(BestSellingSyncResult.Unauthorized, revokedRes)

                // 8. Guest can read PublicStats/BestSelling via FoodRepositoryImpl
                sessionManager.signOut()
                withTimeout(10_000L) {
                    sessionManager.sessionState.first { it is UserSessionState.Guest }
                }
                assertEquals(
                    200,
                    rtdbAdminRequest("PublicStats/BestSelling", "{\"food_001\":{\"soldCount\":7}}"),
                )
                val guestCounts =
                    withTimeout(10_000L) {
                        foodRepo.bestSellingCountsState.first { state ->
                            state is DataStreamState.Success && state.data["food_001"] == 7L
                        } as DataStreamState.Success
                    }
                assertEquals(7L, guestCounts.data["food_001"])
            } finally {
                runCatching { sessionManager.signOut() }
                if (previousOrdersJson == "null") {
                    rtdbAdminRequest("Orders", null, "DELETE")
                } else {
                    rtdbAdminRequest("Orders", previousOrdersJson, "PUT")
                }
                if (previousBestSellingJson == "null") {
                    rtdbAdminRequest("PublicStats/BestSelling", null, "DELETE")
                } else {
                    rtdbAdminRequest("PublicStats/BestSelling", previousBestSellingJson, "PUT")
                }
                if (adminUid.isNotEmpty()) {
                    rtdbAdminRequest("Roles/$adminUid", null, "DELETE")
                    rtdbAdminRequest("Users/$adminUid", null, "DELETE")
                }
                if (customerUid.isNotEmpty()) {
                    rtdbAdminRequest("Roles/$customerUid", null, "DELETE")
                    rtdbAdminRequest("Users/$customerUid", null, "DELETE")
                }
            }
        }

    @Test
    fun task10_composeUi_dashboardAnalyticsChartFiltersHomeBestSelling_fontScale15xAndNavigation() {
        val now = 1_798_170_000_000L
        val food1 =
            Food(
                id = "food_001",
                categoryId = "cat_001",
                name = "Pizza phô mai Margherita",
                description = "Pizza phô mai",
                priceVnd = 89_000L,
                imagePath = "file:///android_asset/food/margherita.jpg",
                rating = 4.8,
                preparationTimeMinutes = 15,
                calories = 550,
                isActive = true,
                isAvailable = true,
                isFeatured = true,
                createdAt = now - 86_400_000L,
                updatedAt = now - 3_600_000L,
            )
        val food2 =
            food1.copy(
                id = "food_002",
                name = "Burger bò nướng",
                priceVnd = 65_000L,
                isAvailable = false,
            )
        val completedOrder =
            Order(
                orderId = "ord-ui-1",
                userId = "cust-1",
                items =
                    listOf(
                        OrderItem(
                            lineKey = "item_0",
                            foodId = "food_001",
                            foodName = "Pizza phô mai Margherita",
                            imagePath = food1.imagePath,
                            unitPriceVnd = 89_000L,
                            quantity = 3,
                            note = "",
                            lineTotalVnd = 267_000L,
                        )
                    ),
                deliveryAddress = DeliveryAddressSnapshot("a1", "Khách A", "0901234567", "Q1"),
                subtotalVnd = 267_000L,
                shippingFeeVnd = 0L,
                totalAmountVnd = 267_000L,
                status = OrderStatus.COMPLETED,
                paymentStatus = PaymentStatus.PAID,
                createdAt = now - 3_600_000L,
                paidAt = now - 1_800_000L,
                completedAt = now - 1_800_000L,
                statusHistory =
                    listOf(
                        OrderStatusEvent(
                            "evt_created",
                            OrderStatus.PENDING,
                            now - 3_600_000L,
                            "cust-1",
                            UserRole.CUSTOMER,
                        )
                    ),
            )
        val cancelledOrder =
            completedOrder.copy(
                orderId = "ord-ui-2",
                status = OrderStatus.CANCELLED,
                paymentStatus = PaymentStatus.UNPAID,
                paidAt = null,
                completedAt = null,
            )

        val orders = listOf(completedOrder, cancelledOrder)
        val categories =
            listOf(Category("cat_001", "Pizza", "file:///android_asset/category/cat1.png"))
        val foods = listOf(food1, food2)
        val dashSnapshot = AdminAnalyticsEngine.computeDashboard(orders, foods, categories, now)
        var selectedTab by mutableStateOf(AdminNavTab.DASHBOARD)
        var selectedRange by mutableStateOf(AnalyticsTimeRange.LAST_7_DAYS)
        var selectedDay by mutableStateOf(6)
        var showHome by mutableStateOf(false)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = 1.5f)
            ) {
                FoodAppTheme {
                    if (showHome) {
                        HomeScreen(
                            storeSettingsState =
                                StoreSettingsUiState.Success(
                                    StoreSettings(
                                        storeName = "Love Food Kitchen",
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
                                        updatedAt = now,
                                    )
                                ),
                            categoriesState = UiState.Success(categories),
                            featuredFoodsState = UiState.Success(listOf(food1)),
                            bestSellingFoods = listOf(BestSellingFoodItem(food1, 3L)),
                            onOpenItems = { _, _ -> },
                            onOpenDetail = {},
                            onRetryCategories = {},
                            onRetryFeaturedFoods = {},
                            onRetryStoreSettings = {},
                        )
                    } else if (selectedTab == AdminNavTab.DASHBOARD) {
                        AdminDashboardScreen(
                            adminSession =
                                UserSessionState.Admin(
                                    AuthUser("admin-1", "admin@food.vn", "Admin")
                                ),
                            isActionInProgress = false,
                            dashboardState =
                                AdminDashboardUiState.Content(
                                    adminUid = "admin-1",
                                    sessionGeneration = 1L,
                                    snapshot = dashSnapshot,
                                    isOnline = true,
                                    syncState = BestSellingSyncUiState.Synced(1, false, now),
                                ),
                            onOpenAnalytics = { selectedTab = AdminNavTab.ANALYTICS },
                            onOpenChangePassword = {},
                            onSignOut = {},
                            onSelectAdminTab = { selectedTab = it },
                        )
                    } else {
                        val analyticsSnapshot =
                            AdminAnalyticsEngine.computeAnalytics(orders, foods, selectedRange, now)
                        AdminAnalyticsScreen(
                            uiState =
                                AdminAnalyticsUiState.Content(
                                    adminUid = "admin-1",
                                    sessionGeneration = 1L,
                                    snapshot = analyticsSnapshot,
                                    selectedDayIndex = selectedDay,
                                    isOnline = true,
                                    syncState = BestSellingSyncUiState.Synced(1, false, now),
                                ),
                            onBackClick = { selectedTab = AdminNavTab.DASHBOARD },
                            onSelectRange = { selectedRange = it },
                            onSelectChartDay = { selectedDay = it },
                            onRetry = {},
                            onSyncBestSelling = {},
                            onSelectAdminTab = { selectedTab = it },
                        )
                    }
                }
            }
        }

        // 1. Verify Dashboard KPIs & Top 5 under 1.5x font scale
        composeRule.onNodeWithTag("admin_dashboard_root").performScrollToKey("kpi_grid")
        composeRule
            .onNodeWithTag("admin_kpi_today_revenue_value", useUnmergedTree = true)
            .assertTextContains("267.000 ₫")
        composeRule
            .onNodeWithTag("admin_kpi_out_of_stock_value", useUnmergedTree = true)
            .assertTextContains("1")
        composeRule
            .onNodeWithTag("admin_dashboard_root")
            .performScrollToKey("dashboard_top5_food_001")
        composeRule
            .onNodeWithTag("dashboard_top5_food_001_count", useUnmergedTree = true)
            .assertTextContains("Đã bán 3")

        // 2. Navigate via AdminBottomBar to Analytics tab
        composeRule.onNodeWithTag("admin_bottom_tab_analytics").performClick()
        composeRule.onNodeWithTag("admin_analytics_list").performScrollToKey("chart_7_days")
        composeRule.onNodeWithTag("admin_analytics_7day_chart").assertIsDisplayed()
        composeRule.onNodeWithTag("analytics_chart_bar_5").performClick()

        // 3. Switch Analytics filter chip & verify metrics (AOV 267.000 ₫, Cancel rate 50.0%)
        composeRule.onNodeWithTag("admin_analytics_list").performScrollToKey("filter_section")
        composeRule
            .onNodeWithTag("admin_analytics_range_row")
            .performScrollToKey(AnalyticsTimeRange.ALL_TIME.name)
        composeRule.onNodeWithTag("analytics_range_ALL_TIME").performClick()
        composeRule.onNodeWithTag("admin_analytics_list").performScrollToKey("period_kpis")
        composeRule
            .onNodeWithTag("analytics_metric_aov_value", useUnmergedTree = true)
            .assertTextContains("267.000 ₫")
        composeRule
            .onNodeWithTag("analytics_metric_cancel_rate_value", useUnmergedTree = true)
            .assertTextContains("50.0%")

        // 4. Verify Guest HomeScreen BestSelling section
        showHome = true
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_best_selling_section").assertIsDisplayed()
        composeRule
            .onNodeWithTag("home_best_selling_sold_food_001", useUnmergedTree = true)
            .assertTextContains("Đã bán 3")
    }

    @Test
    fun realFirebaseEmulator_task10_1_badSubtotalAndMissingPaidAtPreserveBestSellingAndRecover() =
        runBlocking {
            val ep = debugEntryPoint()
            val sessionManager = ep.userSessionManager()
            val orderRepo = ep.orderRepository()
            val foodRepo = ep.foodRepository()
            val syncCoordinator = ep.bestSellingSyncCoordinator()

            val tag = UUID.randomUUID().toString().take(8)
            val adminEmail = "t101_admin_$tag@foodapp.vn"
            val password = "AdminPass123!"
            val orderIdValid = UUID.randomUUID().toString()
            val orderIdBadSub = UUID.randomUUID().toString()

            val previousOrdersJson = rtdbAdminGet("Orders")
            val previousBestSellingJson = rtdbAdminGet("PublicStats/BestSelling")

            try {
                // 1. Seed clean valid COMPLETED + PAID order and sync PublicStats/BestSelling
                assertEquals(200, rtdbAdminRequest("Orders", null, "DELETE"))
                assertEquals(200, rtdbAdminRequest("PublicStats/BestSelling", null, "DELETE"))
                withTimeout(10_000L) { foodRepo.isRtdbConnected.first { it } }

                val regAdmin =
                    sessionManager.register("Admin T101", adminEmail, "0909888777", password)
                assertTrue("Admin register failed: $regAdmin", regAdmin is AuthResult.Success)
                val registeredSession =
                    withTimeout(10_000L) {
                        sessionManager.sessionState.first { it is UserSessionState.Customer }
                            as UserSessionState.Customer
                    }
                val adminUid = registeredSession.user.uid
                assertEquals(200, rtdbAdminRequest("Roles/$adminUid", "\"ADMIN\""))
                val adminSession =
                    withTimeout(10_000L) {
                        sessionManager.sessionState.first {
                            it is UserSessionState.Admin && it.user.uid == adminUid
                        } as UserSessionState.Admin
                    }
                val adminGen = sessionManager.currentSessionGeneration

                val now = System.currentTimeMillis()
                val validJson =
                    """
                    {
                      "orderId": "$orderIdValid",
                      "userId": "cust-$tag",
                      "paymentMethod": "COD",
                      "paymentStatus": "PAID",
                      "status": "COMPLETED",
                      "subtotal": 267000,
                      "shippingFee": 0,
                      "totalAmount": 267000,
                      "note": "",
                      "createdAt": ${now - 60_000L},
                      "paidAt": ${now - 30_000L},
                      "completedAt": ${now - 30_000L},
                      "deliveryAddress": {
                        "addressId": "addr_1",
                        "recipientName": "Khach T101",
                        "phone": "0901234567",
                        "addressLine": "125 NTMK, Q1",
                        "note": ""
                      },
                      "items": {
                        "item_0": {
                          "foodId": "food_001",
                          "foodName": "Pizza Margherita",
                          "imagePath": "file:///android_asset/food/margherita.jpg",
                          "unitPriceVnd": 89000,
                          "quantity": 3,
                          "note": "",
                          "lineTotalVnd": 267000
                        }
                      },
                      "statusHistory": {
                        "evt_created": {
                          "eventId": "evt_created",
                          "status": "PENDING",
                          "timestamp": ${now - 60_000L},
                          "actorUid": "cust-$tag",
                          "actorRole": "CUSTOMER",
                          "reason": ""
                        }
                      }
                    }
                    """
                        .trimIndent()
                assertEquals(200, rtdbAdminRequest("Orders/$orderIdValid", validJson))

                val initialSync =
                    syncCoordinator.syncNow(
                        adminSession.user.uid,
                        adminGen,
                        BestSellingSyncTrigger.MANUAL_REFRESH,
                    )
                assertTrue(
                    "Expected initial Synced, got $initialSync",
                    initialSync is BestSellingSyncResult.Synced,
                )
                assertTrue(rtdbAdminGet("PublicStats/BestSelling").contains("\"soldCount\":3"))

                // 2. P2-01 + P2-02 (Mixed dataset): add an order whose subtotal != sum(items)
                val badSubtotalJson =
                    validJson
                        .replace(orderIdValid, orderIdBadSub)
                        .replace("\"subtotal\": 267000", "\"subtotal\": 366999")
                        .replace("\"totalAmount\": 267000", "\"totalAmount\": 366999")
                assertEquals(200, rtdbAdminRequest("Orders/$orderIdBadSub", badSubtotalJson))

                val badSubSync =
                    syncCoordinator.syncNow(
                        adminSession.user.uid,
                        adminGen,
                        BestSellingSyncTrigger.MANUAL_REFRESH,
                    )
                assertTrue(
                    "Expected SkippedMalformedData on mixed bad-subtotal dataset, got $badSubSync",
                    badSubSync is BestSellingSyncResult.SkippedMalformedData,
                )
                assertTrue(rtdbAdminGet("PublicStats/BestSelling").contains("\"soldCount\":3"))

                // Live /Orders observer must also exclude bad-subtotal order from
                // Dashboard/Analytics
                val liveOrdersWithBadSub =
                    withTimeout(10_000L) {
                            orderRepo.observeAllOrders().first {
                                it is DataStreamState.Success &&
                                    it.data.any { o -> o.orderId == orderIdValid }
                            } as DataStreamState.Success
                        }
                        .data
                assertTrue(liveOrdersWithBadSub.none { it.orderId == orderIdBadSub })
                assertEquals(200, rtdbAdminRequest("Orders/$orderIdBadSub", null, "DELETE"))

                // 3. P2-02: Remove paidAt from COMPLETED + PAID order -> MUST preserve table (NOT
                // wipe!)
                assertEquals(200, rtdbAdminRequest("Orders/$orderIdValid/paidAt", null, "DELETE"))
                val missingPaidAtSync =
                    syncCoordinator.syncNow(
                        adminSession.user.uid,
                        adminGen,
                        BestSellingSyncTrigger.MANUAL_REFRESH,
                    )
                assertTrue(
                    "Expected SkippedMalformedData on missing paidAt, got $missingPaidAtSync",
                    missingPaidAtSync is BestSellingSyncResult.SkippedMalformedData,
                )
                assertTrue(
                    "PublicStats/BestSelling must be preserved on missing paidAt!",
                    rtdbAdminGet("PublicStats/BestSelling").contains("\"soldCount\":3"),
                )

                // 4. Restore paidAt (with prepaid-style paidAt < completedAt) -> retry succeeds!
                assertEquals(
                    200,
                    rtdbAdminRequest("Orders/$orderIdValid/paidAt", "${now - 50_000L}"),
                )
                val recoveredSync =
                    syncCoordinator.syncNow(
                        adminSession.user.uid,
                        adminGen,
                        BestSellingSyncTrigger.MANUAL_REFRESH,
                    )
                assertTrue(
                    "Expected Synced after restoring paidAt, got $recoveredSync",
                    recoveredSync is BestSellingSyncResult.Synced,
                )
                assertTrue(rtdbAdminGet("PublicStats/BestSelling").contains("\"soldCount\":3"))

                // 5. Task 10.2 P2-01: completedAt < createdAt & paidAt > completedAt (mixed with
                // valid) must preserve PublicStats/BestSelling and be excluded from /Orders stream
                val orderIdBadChrono = UUID.randomUUID().toString()
                val badCompletedBeforeCreatedJson =
                    validJson
                        .replace(orderIdValid, orderIdBadChrono)
                        .replace("\"paidAt\": ${now - 30_000L}", "\"paidAt\": ${now - 120_000L}")
                        .replace(
                            "\"completedAt\": ${now - 30_000L}",
                            "\"completedAt\": ${now - 120_000L}",
                        )
                assertEquals(
                    200,
                    rtdbAdminRequest("Orders/$orderIdBadChrono", badCompletedBeforeCreatedJson),
                )
                val badBeforeCreatedSync =
                    syncCoordinator.syncNow(
                        adminSession.user.uid,
                        adminGen,
                        BestSellingSyncTrigger.MANUAL_REFRESH,
                    )
                assertTrue(
                    "Expected SkippedMalformedData on completedAt < createdAt, got $badBeforeCreatedSync",
                    badBeforeCreatedSync is BestSellingSyncResult.SkippedMalformedData,
                )
                assertTrue(rtdbAdminGet("PublicStats/BestSelling").contains("\"soldCount\":3"))

                // paidAt > completedAt on mixed order -> also preserves PublicStats/BestSelling
                val badPaidAfterCompletedJson =
                    validJson
                        .replace(orderIdValid, orderIdBadChrono)
                        .replace("\"paidAt\": ${now - 30_000L}", "\"paidAt\": ${now - 10_000L}")
                        .replace(
                            "\"completedAt\": ${now - 30_000L}",
                            "\"completedAt\": ${now - 30_000L}",
                        )
                assertEquals(
                    200,
                    rtdbAdminRequest("Orders/$orderIdBadChrono", badPaidAfterCompletedJson),
                )
                val badPaidAfterSync =
                    syncCoordinator.syncNow(
                        adminSession.user.uid,
                        adminGen,
                        BestSellingSyncTrigger.MANUAL_REFRESH,
                    )
                assertTrue(
                    "Expected SkippedMalformedData on paidAt > completedAt, got $badPaidAfterSync",
                    badPaidAfterSync is BestSellingSyncResult.SkippedMalformedData,
                )
                assertTrue(rtdbAdminGet("PublicStats/BestSelling").contains("\"soldCount\":3"))

                // Live /Orders observer must exclude bad-chronology order
                val liveOrdersWithBadChrono =
                    withTimeout(10_000L) {
                            orderRepo.observeAllOrders().first {
                                it is DataStreamState.Success &&
                                    it.data.any { o -> o.orderId == orderIdValid }
                            } as DataStreamState.Success
                        }
                        .data
                assertTrue(liveOrdersWithBadChrono.none { it.orderId == orderIdBadChrono })

                // Fix bad chronology order -> retry succeeds and updates soldCount to 6!
                val fixedSecondOrderJson = validJson.replace(orderIdValid, orderIdBadChrono)
                assertEquals(
                    200,
                    rtdbAdminRequest("Orders/$orderIdBadChrono", fixedSecondOrderJson),
                )
                val recoveredChronoSync =
                    syncCoordinator.syncNow(
                        adminSession.user.uid,
                        adminGen,
                        BestSellingSyncTrigger.MANUAL_REFRESH,
                    )
                assertTrue(
                    "Expected Synced after fixing chronology, got $recoveredChronoSync",
                    recoveredChronoSync is BestSellingSyncResult.Synced,
                )
                assertTrue(rtdbAdminGet("PublicStats/BestSelling").contains("\"soldCount\":6"))
            } finally {
                runCatching { sessionManager.signOut() }
                runCatching {
                    if (previousOrdersJson == "null") {
                        rtdbAdminRequest("Orders", null, "DELETE")
                    } else {
                        rtdbAdminRequest("Orders", previousOrdersJson)
                    }
                }
                runCatching {
                    if (previousBestSellingJson == "null") {
                        rtdbAdminRequest("PublicStats/BestSelling", null, "DELETE")
                    } else {
                        rtdbAdminRequest("PublicStats/BestSelling", previousBestSellingJson)
                    }
                }
            }
        }
}
