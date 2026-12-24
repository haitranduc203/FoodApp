package com.example.foodapp.feature

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.foodapp.BuildConfig
import com.example.foodapp.core.ui.theme.FoodAppTheme
import com.example.foodapp.data.local.AppDatabase
import com.example.foodapp.data.local.SearchHistoryDataStore
import com.example.foodapp.data.repository.CartRepositoryImpl
import com.example.foodapp.data.repository.FirebaseFavoriteRepositoryImpl
import com.example.foodapp.data.repository.FirebaseOrderRepositoryImpl
import com.example.foodapp.data.repository.FoodRepositoryImpl
import com.example.foodapp.di.CartFoundationDebugEntryPoint
import com.example.foodapp.domain.model.AuthResult
import com.example.foodapp.domain.model.CartOperationResult
import com.example.foodapp.domain.model.CartOwner
import com.example.foodapp.domain.model.Category
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.DeliveryAddressSnapshot
import com.example.foodapp.domain.model.FavoriteWriteResult
import com.example.foodapp.domain.model.Food
import com.example.foodapp.domain.model.MenuSyncState
import com.example.foodapp.domain.model.Order
import com.example.foodapp.domain.model.OrderItem
import com.example.foodapp.domain.model.OrderStatus
import com.example.foodapp.domain.model.PaymentMethod
import com.example.foodapp.domain.model.PaymentStatus
import com.example.foodapp.domain.model.ReorderCartAddition
import com.example.foodapp.domain.model.ReorderExecutionResult
import com.example.foodapp.domain.model.ReorderItemStatus
import com.example.foodapp.domain.model.ReorderPreview
import com.example.foodapp.domain.model.ReorderPreviewItem
import com.example.foodapp.domain.model.ReorderPreviewResult
import com.example.foodapp.domain.model.SearchFilterState
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.repository.SearchHistoryRepository
import com.example.foodapp.domain.usecase.BuildReorderPreviewUseCase
import com.example.foodapp.domain.usecase.ConfirmReorderUseCase
import com.example.foodapp.domain.usecase.ToggleFavoriteUseCase
import com.example.foodapp.feature.favorite.FavoriteFoodItem
import com.example.foodapp.feature.favorite.FavoritesScreen
import com.example.foodapp.feature.favorite.FavoritesUiState
import com.example.foodapp.feature.favorite.UnavailableFavoriteItem
import com.example.foodapp.feature.order.ReorderPreviewDialog
import com.example.foodapp.feature.order.ReorderUiState
import com.example.foodapp.feature.search.SearchResultsUiState
import com.example.foodapp.feature.search.SearchScreen
import dagger.hilt.android.EntryPointAccessors
import java.io.File
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Task9SearchFavoritesReorderInstrumentedTest {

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
        return body
    }

    @Test
    fun task9_realDataStore_searchHistoryPersistenceDedupMax10AndGuestAccountIsolation() =
        runBlocking {
            val tempDir = File(appContext.cacheDir, "t9_ds_${UUID.randomUUID()}")
            tempDir.mkdirs()
            val dsFile = File(tempDir, "search_history.preferences_pb")
            val scope1 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            try {
                val ds1 = PreferenceDataStoreFactory.create(scope = scope1) { dsFile }
                val repo1 = SearchHistoryDataStore(ds1)

                val guestScope = SearchHistoryRepository.GUEST_SCOPE_KEY
                val userAScope = SearchHistoryRepository.accountScopeKey("uid_ds_a")
                val userBScope = SearchHistoryRepository.accountScopeKey("uid_ds_b")

                for (i in 1..12) {
                    repo1.recordQuery(guestScope, "Phở $i")
                }
                repo1.recordQuery(guestScope, "pho   3") // dedup accented "Phở 3" -> moves to top
                repo1.recordQuery(userAScope, "Bánh Mì Đặc Biệt")
                repo1.recordQuery(userBScope, "Trà Đào")

                val guestHist1 = repo1.observeHistory(guestScope).first()
                assertEquals(10, guestHist1.size)
                assertEquals("pho 3", guestHist1.first())
                assertEquals(listOf("Bánh Mì Đặc Biệt"), repo1.observeHistory(userAScope).first())
                assertEquals(listOf("Trà Đào"), repo1.observeHistory(userBScope).first())

                // Simulate process death by closing scope1 and opening fresh DataStore on same file
                scope1.cancel()
                val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
                try {
                    val ds2 = PreferenceDataStoreFactory.create(scope = scope2) { dsFile }
                    val repo2 = SearchHistoryDataStore(ds2)

                    val guestHist2 = repo2.observeHistory(guestScope).first()
                    assertEquals(10, guestHist2.size)
                    assertEquals("pho 3", guestHist2.first())
                    assertEquals(
                        listOf("Bánh Mì Đặc Biệt"),
                        repo2.observeHistory(userAScope).first(),
                    )
                    assertEquals(listOf("Trà Đào"), repo2.observeHistory(userBScope).first())

                    // Remove single item & clear all without affecting other scopes
                    repo2.removeQuery(guestScope, "Phở 3")
                    assertFalse(repo2.observeHistory(guestScope).first().any { it == "pho 3" })
                    repo2.clearHistory(guestScope)
                    assertTrue(repo2.observeHistory(guestScope).first().isEmpty())
                    assertEquals(
                        listOf("Bánh Mì Đặc Biệt"),
                        repo2.observeHistory(userAScope).first(),
                    )
                } finally {
                    scope2.cancel()
                }
            } finally {
                scope1.cancel()
                tempDir.deleteRecursively()
            }
        }

    @Test
    fun task9_realRtdbEmulator_favoritesRealtimeSyncDoubleTapHiddenAndUidIsolation(): Unit =
        runBlocking {
            val ep = debugEntryPoint()
            val sessionMgr = ep.userSessionManager()
            val testScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val foodRepo = FoodRepositoryImpl(ep.firebaseDatabase(), testScope)
            val favRepo =
                FirebaseFavoriteRepositoryImpl(
                    firebaseDatabase = ep.firebaseDatabase(),
                    applicationScope = testScope,
                    isRtdbConnectedProvider = { foodRepo.isRtdbConnected.value },
                )
            val toggleUseCase = ToggleFavoriteUseCase(favRepo, sessionMgr)

            val suffix = UUID.randomUUID().toString().take(8)
            val emailA = "t9_fav_a_$suffix@example.com"
            val emailB = "t9_fav_b_$suffix@example.com"
            val password = "Password123!"
            var uidA: String? = null
            var uidB: String? = null
            val secondDeviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val keepers =
                listOf(
                    testScope.launch { foodRepo.menuSyncState.collect {} },
                    testScope.launch { foodRepo.categoriesState.collect {} },
                    testScope.launch { foodRepo.foodsState.collect {} },
                )

            try {
                // Ensure menu synced first
                withTimeout(15_000L) {
                    foodRepo.isRtdbConnected.first { it }
                    foodRepo.menuSyncState.first { it is MenuSyncState.Verified }
                }

                sessionMgr.signOut()
                withTimeout(15_000L) {
                    sessionMgr.sessionState.first { it is UserSessionState.Guest }
                }

                // Register Customer A (fullName, email, phone, password)
                val regA = sessionMgr.register("Khach A", emailA, "0901111222", password)
                assertTrue("Register A failed: $regA", regA is AuthResult.Success)
                val customerA =
                    withTimeout(15_000L) {
                        sessionMgr.sessionState.first {
                            it is UserSessionState.Customer &&
                                it.user.email.equals(emailA, ignoreCase = true)
                        } as UserSessionState.Customer
                    }
                uidA = customerA.user.uid

                // Create a second independent FirebaseFavoriteRepositoryImpl to verify realtime
                // sync
                val secondDeviceRepo =
                    FirebaseFavoriteRepositoryImpl(
                        firebaseDatabase = ep.firebaseDatabase(),
                        applicationScope = secondDeviceScope,
                        isRtdbConnectedProvider = { foodRepo.isRtdbConnected.value },
                    )

                // Concurrent double-tap add food_001 -> succeeds cleanly without corruption
                val c1 = async { toggleUseCase("food_001", targetFavorite = true) }
                val c2 = async { toggleUseCase("food_001", targetFavorite = true) }
                val r1 = c1.await()
                val r2 = c2.await()
                assertTrue(
                    "Expected at least one Success: r1=$r1, r2=$r2",
                    r1 is FavoriteWriteResult.Success || r2 is FavoriteWriteResult.Success,
                )
                assertTrue(
                    "Second concurrent call must be AlreadyInProgress or Success: r1=$r1, r2=$r2",
                    (r1 is FavoriteWriteResult.AlreadyInProgress ||
                        r1 is FavoriteWriteResult.Success) &&
                        (r2 is FavoriteWriteResult.AlreadyInProgress ||
                            r2 is FavoriteWriteResult.Success),
                )

                // Second device observes food_001 in realtime
                val syncedA =
                    withTimeout(10_000L) {
                        secondDeviceRepo.observeFavorites(uidA).first { state ->
                            state is DataStreamState.Success &&
                                state.data.any { it.foodId == "food_001" }
                        } as DataStreamState.Success
                    }
                val createdAt1 = syncedA.data.first { it.foodId == "food_001" }.createdAt
                assertTrue("Server timestamp must be positive", createdAt1 > 0L)

                // Admin hides food_002 -> Customer A trying to favorite hidden food_002 is rejected
                // by Rules
                assertEquals(200, rtdbAdminRequest("/Foods/food_002/isActive", "false"))
                val hiddenAdd = toggleUseCase("food_002", targetFavorite = true)
                assertEquals(FavoriteWriteResult.FoodUnavailable, hiddenAdd)

                // Admin hides food_001 -> Owner A CAN still remove food_001 from Favorites
                assertEquals(200, rtdbAdminRequest("/Foods/food_001/isActive", "false"))
                val removeHidden = toggleUseCase("food_001", targetFavorite = false)
                assertTrue(
                    "Owner must be able to remove hidden favorite: $removeHidden",
                    removeHidden is FavoriteWriteResult.Success && !removeHidden.isFavorite,
                )
                withTimeout(10_000L) {
                    secondDeviceRepo.observeFavorites(uidA).first { state ->
                        state is DataStreamState.Success &&
                            state.data.none { it.foodId == "food_001" }
                    }
                }

                // Re-favorite food_003 for A, then switch to Customer B -> B sees 0 of A's
                // favorites
                assertTrue(
                    toggleUseCase("food_003", targetFavorite = true) is FavoriteWriteResult.Success
                )
                sessionMgr.signOut()
                withTimeout(10_000L) {
                    sessionMgr.sessionState.first { it is UserSessionState.Guest }
                }

                val regB = sessionMgr.register("Khach B", emailB, "0903333444", password)
                assertTrue("Register B failed: $regB", regB is AuthResult.Success)
                val customerB =
                    withTimeout(15_000L) {
                        sessionMgr.sessionState.first {
                            it is UserSessionState.Customer &&
                                it.user.email.equals(emailB, ignoreCase = true)
                        } as UserSessionState.Customer
                    }
                uidB = customerB.user.uid

                val favsB =
                    withTimeout(10_000L) {
                        favRepo.observeFavorites(uidB).first { it is DataStreamState.Success }
                            as DataStreamState.Success
                    }
                assertTrue("Customer B must NOT inherit Customer A favorites", favsB.data.isEmpty())
            } finally {
                keepers.forEach { it.cancel() }
                secondDeviceScope.cancel()
                testScope.cancel()
                rtdbAdminRequest("/Foods/food_001/isActive", "true")
                rtdbAdminRequest("/Foods/food_002/isActive", "true")
                uidA?.let {
                    rtdbAdminRequest("/Favorites/$it", null, "DELETE")
                    rtdbAdminRequest("/Users/$it", null, "DELETE")
                }
                uidB?.let {
                    rtdbAdminRequest("/Favorites/$it", null, "DELETE")
                    rtdbAdminRequest("/Users/$it", null, "DELETE")
                }
                sessionMgr.signOut()
            }
        }

    @Test
    fun task9_realRoomSqlite_atomicReorderMergeRollbackAndConcurrentDoubleTap(): Unit =
        runBlocking {
            val ep = debugEntryPoint()
            val sessionMgr = ep.userSessionManager()
            val testScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val foodRepo = FoodRepositoryImpl(ep.firebaseDatabase(), testScope)

            val suffix = UUID.randomUUID().toString().take(8)
            val email = "t9_reorder_$suffix@example.com"
            val password = "Password123!"
            var uid: String? = null
            val origPriceFood1 = rtdbAdminGet("/Foods/food_001/priceVnd").trim()
            val isolatedDb =
                Room.inMemoryDatabaseBuilder(appContext, AppDatabase::class.java)
                    .allowMainThreadQueries()
                    .build()
            val isolatedCartRepo =
                CartRepositoryImpl(database = isolatedDb, cartDao = isolatedDb.cartDao())
            val orderRepo =
                FirebaseOrderRepositoryImpl(
                    firebaseDatabase = ep.firebaseDatabase(),
                    database = isolatedDb,
                    currentAuthUidProvider = { ep.authRepository().currentUser()?.uid },
                    isRtdbConnectedProvider = { foodRepo.isRtdbConnected.value },
                )
            val keepers =
                listOf(
                    testScope.launch { foodRepo.menuSyncState.collect {} },
                    testScope.launch { foodRepo.categoriesState.collect {} },
                    testScope.launch { foodRepo.foodsState.collect {} },
                )

            try {
                withTimeout(15_000L) {
                    foodRepo.isRtdbConnected.first { it }
                    foodRepo.menuSyncState.first { it is MenuSyncState.Verified }
                    foodRepo.foodsState.first { it is DataStreamState.Success }
                    foodRepo.categoriesState.first { it is DataStreamState.Success }
                }

                sessionMgr.signOut()
                withTimeout(15_000L) {
                    sessionMgr.sessionState.first { it is UserSessionState.Guest }
                }

                val reg = sessionMgr.register("Khach Reorder", email, "0905555666", password)
                assertTrue("Register failed: $reg", reg is AuthResult.Success)
                val customer =
                    withTimeout(15_000L) {
                        sessionMgr.sessionState.first {
                            it is UserSessionState.Customer &&
                                it.user.email.equals(email, ignoreCase = true)
                        } as UserSessionState.Customer
                    }
                uid = customer.user.uid
                val owner = CartOwner.Account(uid)

                // Fetch live food_001 & food_002
                val liveFoods =
                    (foodRepo.foodsState.value as DataStreamState.Success).data.associateBy {
                        it.id
                    }
                val f1 = liveFoods["food_001"]!!
                val f3 = liveFoods["food_003"]!!

                // Seed existing item in Room cart so we verify merge without overwriting existing
                // lines
                val existingSeed = isolatedCartRepo.addItem(owner, f3, 1, "giữ nguyên")
                assertTrue(existingSeed is CartOperationResult.Success)

                // Update food_001 price on Emulator & mark food_002 OOS
                val newPrice1 = f1.priceVnd + 5_000L
                assertEquals(
                    200,
                    rtdbAdminRequest("/Foods/food_001/priceVnd", newPrice1.toString()),
                )
                assertEquals(200, rtdbAdminRequest("/Foods/food_002/isAvailable", "false"))
                withTimeout(10_000L) {
                    foodRepo.foodsState.first { state ->
                        state is DataStreamState.Success &&
                            state.data.any { it.id == "food_001" && it.priceVnd == newPrice1 } &&
                            state.data.any { it.id == "food_002" && !it.isAvailable }
                    }
                }

                val historicalOrder =
                    Order(
                        orderId = UUID.randomUUID().toString(),
                        userId = uid,
                        paymentMethod = PaymentMethod.COD,
                        paymentStatus = PaymentStatus.PAID,
                        status = OrderStatus.COMPLETED,
                        subtotalVnd = f1.priceVnd * 2 + 50_000L,
                        shippingFeeVnd = 15_000L,
                        totalAmountVnd = f1.priceVnd * 2 + 65_000L,
                        note = "",
                        createdAt = 1_797_200_000_000L,
                        paidAt = 1_797_205_000_000L,
                        completedAt = 1_797_205_000_000L,
                        deliveryAddress =
                            DeliveryAddressSnapshot("a1", "Khach", "0905555666", "123 Le Loi"),
                        items =
                            listOf(
                                OrderItem(
                                    "item_0",
                                    "food_001",
                                    f1.name,
                                    f1.imagePath,
                                    f1.priceVnd,
                                    2,
                                    "ít sốt",
                                    f1.priceVnd * 2,
                                ),
                                OrderItem(
                                    "item_1",
                                    "food_002",
                                    "Food 2",
                                    "",
                                    50_000L,
                                    1,
                                    "",
                                    50_000L,
                                ),
                            ),
                        statusHistory = emptyList(),
                    )

                val buildPreview =
                    BuildReorderPreviewUseCase(foodRepo, isolatedCartRepo, orderRepo, sessionMgr)
                val confirmReorder =
                    ConfirmReorderUseCase(
                        foodRepo,
                        isolatedCartRepo,
                        orderRepo,
                        sessionMgr,
                        buildPreview,
                    )

                val preview = (buildPreview(historicalOrder) as ReorderPreviewResult.Ready).preview
                assertEquals(ReorderItemStatus.PRICE_CHANGED, preview.items[0].status)
                assertEquals(newPrice1, preview.items[0].effectiveUnitPriceVnd)
                assertEquals(ReorderItemStatus.OUT_OF_STOCK, preview.items[1].status)
                assertTrue(preview.hasExistingCartItems)

                // Concurrent double-tap confirm -> only 1 succeeds, no double quantity!
                val a1 = async { confirmReorder(historicalOrder, preview) }
                val a2 = async { confirmReorder(historicalOrder, preview) }
                val res1 = a1.await()
                val res2 = a2.await()
                val successes =
                    listOf(res1, res2).filterIsInstance<ReorderExecutionResult.Success>()
                assertEquals(
                    "Exactly one confirm must succeed: r1=$res1 r2=$res2",
                    1,
                    successes.size,
                )

                val cartAfter = isolatedCartRepo.getCartSnapshot(owner)
                assertEquals(2, cartAfter.size)
                assertEquals(1, cartAfter.first { it.foodId == "food_003" }.quantity)
                val reorderedLine = cartAfter.first { it.foodId == "food_001" }
                assertEquals(2, reorderedLine.quantity)
                assertEquals(newPrice1, reorderedLine.unitPriceVnd)
                assertEquals("ít sốt", reorderedLine.note)

                // Atomic rollback verification: abort mid-transaction -> 0 partial items inserted!
                val allow = AtomicBoolean(true)
                var checkCalls = 0
                val abortRes =
                    isolatedCartRepo.addReorderItemsAtomic(
                        owner = owner,
                        items =
                            listOf(
                                ReorderCartAddition(f1.copy(priceVnd = newPrice1), 1, "rollback_1"),
                                ReorderCartAddition(f3, 1, "rollback_2"),
                            ),
                        isWriteStillValid = {
                            checkCalls++
                            if (checkCalls >= 3) allow.set(false)
                            allow.get()
                        },
                    )
                assertEquals(CartOperationResult.WriteAborted, abortRes)
                val cartAfterRollback = isolatedCartRepo.getCartSnapshot(owner)
                assertEquals(2, cartAfterRollback.size)
                assertFalse(cartAfterRollback.any { it.note.startsWith("rollback_") })
            } finally {
                keepers.forEach { it.cancel() }
                testScope.cancel()
                isolatedDb.close()
                if (origPriceFood1.isNotBlank() && origPriceFood1 != "null") {
                    rtdbAdminRequest("/Foods/food_001/priceVnd", origPriceFood1)
                }
                rtdbAdminRequest("/Foods/food_002/isAvailable", "true")
                uid?.let { rtdbAdminRequest("/Users/$it", null, "DELETE") }
                sessionMgr.signOut()
            }
        }

    @Test
    fun task9_composeUi_searchFavoritesAndReorderDialog_fontScale15Safe() {
        val sampleFood =
            Food(
                id = "food_001",
                categoryId = "cat_001",
                name = "Phở Bò Đặc Biệt",
                description = "Phở bò thơm ngon.",
                priceVnd = 85_000L,
                imagePath = "file:///android_asset/food/margherita.jpg",
                rating = 4.8,
                preparationTimeMinutes = 15,
                calories = 520,
                isActive = true,
                isAvailable = true,
                isFeatured = true,
                createdAt = 1L,
                updatedAt = 1L,
            )
        val preview =
            ReorderPreview(
                orderId = "ord_ui_1",
                ownerUid = "uid_1",
                sessionGeneration = 1L,
                items =
                    listOf(
                        ReorderPreviewItem(
                            orderItem =
                                OrderItem(
                                    "item_0",
                                    "food_001",
                                    "Phở Bò Đặc Biệt",
                                    "",
                                    79_000L,
                                    2,
                                    "không hành",
                                    158_000L,
                                ),
                            liveFood = sampleFood,
                            status = ReorderItemStatus.PRICE_CHANGED,
                            existingCartQuantity = 0,
                            addableQuantity = 2,
                        ),
                        ReorderPreviewItem(
                            orderItem =
                                OrderItem(
                                    "item_1",
                                    "food_002",
                                    "Trà Đào",
                                    "",
                                    35_000L,
                                    1,
                                    "",
                                    35_000L,
                                ),
                            liveFood = null,
                            status = ReorderItemStatus.HIDDEN_OR_REMOVED,
                            existingCartQuantity = 0,
                            addableQuantity = 0,
                        ),
                    ),
                hasExistingCartItems = true,
                hasActivePendingCheckout = false,
                verifiedMenuEpoch = 1L,
                foodMutationEpochs = emptyMap(),
            )
        var confirmed = false

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = 1.5f)
            ) {
                FoodAppTheme {
                    SearchScreen(
                        filterState = SearchFilterState(query = "pho bo"),
                        searchHistory = listOf("Phở Bò", "Pizza"),
                        categories = listOf(Category("cat_001", "Món Việt", "")),
                        resultsState = SearchResultsUiState.Success(listOf(sampleFood)),
                        favoriteFoodIds = setOf("food_001"),
                        onBackClick = {},
                        onQueryChange = {},
                        onSubmitSearch = {},
                        onSelectHistory = {},
                        onRemoveHistory = {},
                        onClearHistory = {},
                        onSelectCategory = {},
                        onSelectPriceRange = {},
                        onSelectAvailability = {},
                        onSelectSortOption = {},
                        onResetFilters = {},
                        onRetryMenu = {},
                        onOpenDetail = {},
                        onToggleFavorite = {},
                    )
                    ReorderPreviewDialog(
                        state =
                            ReorderUiState.Preview(
                                order =
                                    Order(
                                        orderId = "ord_ui_1",
                                        userId = "uid_1",
                                        paymentMethod = PaymentMethod.COD,
                                        paymentStatus = PaymentStatus.PAID,
                                        status = OrderStatus.COMPLETED,
                                        subtotalVnd = 193_000L,
                                        shippingFeeVnd = 0L,
                                        totalAmountVnd = 193_000L,
                                        note = "",
                                        createdAt = 1L,
                                        deliveryAddress =
                                            DeliveryAddressSnapshot("a", "A", "0901234567", "Addr"),
                                        items = emptyList(),
                                        statusHistory = emptyList(),
                                    ),
                                preview = preview,
                            ),
                        onConfirm = { confirmed = true },
                        onDismiss = {},
                    )
                }
            }
        }

        composeRule.onNodeWithTag("reorder_dialog_title").assertIsDisplayed()
        composeRule.onNodeWithTag("reorder_dialog_existing_cart_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("reorder_confirm_button").assertIsDisplayed().assertIsEnabled()
        composeRule.onNodeWithTag("reorder_confirm_button").performClick()
        assertTrue(confirmed)
    }

    @Test
    fun task9_composeUi_favoritesScreen_showsActiveAndUnavailableWithRemove() {
        var removedId: String? = null
        val sampleFood =
            Food(
                id = "food_001",
                categoryId = "cat_001",
                name = "Pizza Margherita",
                description = "Ngon",
                priceVnd = 89_000L,
                imagePath = "file:///android_asset/food/margherita.jpg",
                rating = 4.5,
                preparationTimeMinutes = 15,
                calories = 500,
                isActive = true,
                isAvailable = false,
                isFeatured = true,
                createdAt = 1L,
                updatedAt = 1L,
            )

        composeRule.setContent {
            FoodAppTheme {
                FavoritesScreen(
                    uiState =
                        FavoritesUiState.Content(
                            activeItems = listOf(FavoriteFoodItem(sampleFood, 2000L)),
                            unavailableItems =
                                listOf(UnavailableFavoriteItem("food_hidden", 1000L)),
                            isOnline = false,
                            busyFoodIds = emptySet(),
                        ),
                    onBackClick = {},
                    onOpenDetail = {},
                    onExploreMenu = {},
                    onRemoveFavorite = { removedId = it },
                    onRetry = {},
                )
            }
        }

        composeRule.onNodeWithTag("favorites_offline_banner").assertIsDisplayed()
        composeRule.onNodeWithText("Pizza Margherita").assertIsDisplayed()
        composeRule.onNodeWithTag("favorite_unavailable_card_food_hidden").assertIsDisplayed()
        composeRule.onNodeWithTag("favorite_remove_unavailable_btn_food_hidden").performClick()
        assertEquals("food_hidden", removedId)
    }
}
