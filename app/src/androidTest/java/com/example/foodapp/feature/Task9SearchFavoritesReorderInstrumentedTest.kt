package com.example.foodapp.feature

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.unit.Density
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.SavedStateHandle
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
import com.example.foodapp.domain.model.PendingCheckout
import com.example.foodapp.domain.model.PendingCheckoutPrepareResult
import com.example.foodapp.domain.model.PendingCheckoutState
import com.example.foodapp.domain.model.PendingCheckoutStorageResult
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
import com.example.foodapp.feature.search.SearchRoute
import com.example.foodapp.feature.search.SearchScreen
import com.example.foodapp.feature.search.SearchSessionToken
import com.example.foodapp.feature.search.SearchViewModel
import dagger.hilt.android.EntryPointAccessors
import java.io.File
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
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

    @Test
    fun task91_p202_realRoomSqlite_atomicReorderVsPendingCheckout_bothOrdersAndConcurrentRace():
        Unit = runBlocking {
        val ep = debugEntryPoint()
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
                currentAuthUidProvider = { null },
                isRtdbConnectedProvider = { true },
            )
        val uid = "uid_t91_room_${UUID.randomUUID().toString().take(8)}"
        val owner = CartOwner.Account(uid)
        val foodA =
            Food(
                id = "food_001",
                categoryId = "cat_001",
                name = "Phở Bò",
                description = "Phở bò",
                priceVnd = 68_000L,
                imagePath = "file:///android_asset/food/margherita.jpg",
                rating = 4.8,
                preparationTimeMinutes = 15,
                calories = 500,
                isActive = true,
                isAvailable = true,
                isFeatured = true,
                createdAt = 1L,
                updatedAt = 1L,
            )
        val foodB = foodA.copy(id = "food_002", name = "Bánh Mì", priceVnd = 35_000L)

        fun buildPendingCheckout(orderId: String): PendingCheckout =
            PendingCheckout(
                orderId = orderId,
                uid = uid,
                ownerKey = owner.storageKey,
                requestId = "req_$orderId",
                state = PendingCheckoutState.SUBMITTING,
                deliveryAddress =
                    DeliveryAddressSnapshot("addr_1", "Khách Test", "0901234567", "123 Lê Lợi"),
                orderNote = "",
                paymentMethod = PaymentMethod.COD,
                subtotalVnd = 68_000L,
                shippingFeeVnd = 15_000L,
                totalAmountVnd = 83_000L,
                freeShippingThresholdVnd = 150_000L,
                minimumOrderVnd = 30_000L,
                contentFingerprint = "fp_$orderId",
                items = emptyList(),
                createdAt = System.currentTimeMillis(),
                updatedAt = System.currentTimeMillis(),
            )

        try {
            // Seed 1 baseline cart item
            assertTrue(
                isolatedCartRepo.addItem(owner, foodA, 1, "baseline") is CartOperationResult.Success
            )

            // Order 1: PendingCheckout commits BEFORE reorder -> Room transaction blocks reorder
            // atomically and commits 0 new/updated lines
            val pending1 = buildPendingCheckout("ord_p1_${UUID.randomUUID().toString().take(6)}")
            assertTrue(
                orderRepo.preparePendingCheckout(pending1) is PendingCheckoutPrepareResult.Created
            )
            val blockedRes =
                isolatedCartRepo.addReorderItemsAtomic(
                    owner = owner,
                    items =
                        listOf(
                            ReorderCartAddition(foodA, 2, "order1_a"),
                            ReorderCartAddition(foodB, 1, "order1_b"),
                        ),
                    isWriteStillValid = { true },
                )
            assertEquals(CartOperationResult.PendingCheckoutBlocked, blockedRes)
            val afterBlocked = isolatedCartRepo.getCartSnapshot(owner)
            assertEquals(1, afterBlocked.size)
            assertEquals("baseline", afterBlocked.first().note)

            // Cancel pending checkout -> Order 2: Reorder commits atomically BEFORE next checkout
            assertTrue(
                orderRepo.cancelUncreatedPendingCheckout(uid = uid, orderId = pending1.orderId)
                    is PendingCheckoutStorageResult.Success<*>
            )
            val committedRes =
                isolatedCartRepo.addReorderItemsAtomic(
                    owner = owner,
                    items =
                        listOf(
                            ReorderCartAddition(foodA, 2, "order2_a"),
                            ReorderCartAddition(foodB, 1, "order2_b"),
                        ),
                    isWriteStillValid = { true },
                )
            assertTrue(
                "Expected atomic reorder commit after pending cleared, got $committedRes",
                committedRes is CartOperationResult.Success,
            )
            val afterCommitted = isolatedCartRepo.getCartSnapshot(owner)
            assertEquals(3, afterCommitted.size)

            // Order 3: Concurrent race between preparePendingCheckout and addReorderItemsAtomic
            // across 8 rounds on the same real SQLite database -> zero deadlocks, zero partial
            // commits (either ALL 2 lines added OR PendingCheckoutBlocked with 0 lines added).
            for (round in 1..8) {
                val noteA = "race_${round}_a"
                val noteB = "race_${round}_b"
                val raceOrderId = "ord_race_${round}_${UUID.randomUUID().toString().take(6)}"
                val countBefore = isolatedCartRepo.getCartSnapshot(owner).size

                val checkoutDeferred =
                    async(Dispatchers.IO) {
                        orderRepo.preparePendingCheckout(buildPendingCheckout(raceOrderId))
                    }
                val reorderDeferred =
                    async(Dispatchers.IO) {
                        isolatedCartRepo.addReorderItemsAtomic(
                            owner = owner,
                            items =
                                listOf(
                                    ReorderCartAddition(foodA, 1, noteA),
                                    ReorderCartAddition(foodB, 1, noteB),
                                ),
                            isWriteStillValid = { true },
                        )
                    }

                val checkoutOutcome = checkoutDeferred.await()
                val reorderOutcome = reorderDeferred.await()
                assertTrue(
                    "Checkout round $round failed unexpectedly: $checkoutOutcome",
                    checkoutOutcome is PendingCheckoutPrepareResult.Created,
                )

                val cartSnapshot = isolatedCartRepo.getCartSnapshot(owner)
                val hasA = cartSnapshot.any { it.note == noteA }
                val hasB = cartSnapshot.any { it.note == noteB }
                when (reorderOutcome) {
                    is CartOperationResult.Success -> {
                        assertTrue(
                            "Round $round committed partial lines (A=$hasA B=$hasB)",
                            hasA && hasB,
                        )
                        assertEquals(countBefore + 2, cartSnapshot.size)
                    }
                    CartOperationResult.PendingCheckoutBlocked -> {
                        assertFalse("Round $round leaked line A after block", hasA)
                        assertFalse("Round $round leaked line B after block", hasB)
                        assertEquals(countBefore, cartSnapshot.size)
                    }
                    else ->
                        throw AssertionError(
                            "Unexpected reorder outcome in round $round: $reorderOutcome"
                        )
                }

                assertTrue(
                    orderRepo.cancelUncreatedPendingCheckout(uid = uid, orderId = raceOrderId)
                        is PendingCheckoutStorageResult.Success<*>
                )
            }
        } finally {
            isolatedDb.close()
        }
    }

    @Test
    fun task91_p203_composeUi_reorderDialog_displaysSimultaneousPriceChangeAndQuantityCapWarnings() {
        val repricedFood =
            Food(
                id = "food_cap_price",
                categoryId = "cat_001",
                name = "Bún Bò Huế Đặc Biệt",
                description = "Bún bò Huế",
                priceVnd = 68_000L,
                imagePath = "file:///android_asset/food/margherita.jpg",
                rating = 4.9,
                preparationTimeMinutes = 15,
                calories = 600,
                isActive = true,
                isAvailable = true,
                isFeatured = true,
                createdAt = 1L,
                updatedAt = 1L,
            )
        val preview =
            ReorderPreview(
                orderId = "ord_p203_ui",
                ownerUid = "uid_1",
                sessionGeneration = 1L,
                items =
                    listOf(
                        ReorderPreviewItem(
                            orderItem =
                                OrderItem(
                                    "item_0",
                                    "food_cap_price",
                                    "Bún Bò Huế Đặc Biệt",
                                    "",
                                    50_000L,
                                    3,
                                    "ít cay",
                                    150_000L,
                                ),
                            liveFood = repricedFood,
                            status = ReorderItemStatus.PRICE_CHANGED,
                            existingCartQuantity = 98,
                            addableQuantity = 1,
                            isPriceChanged = true,
                            isQuantityCapped = true,
                        )
                    ),
                hasExistingCartItems = true,
                hasActivePendingCheckout = false,
                verifiedMenuEpoch = 1L,
                foodMutationEpochs = emptyMap(),
            )

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = 1.5f)
            ) {
                FoodAppTheme {
                    ReorderPreviewDialog(
                        state =
                            ReorderUiState.Preview(
                                order =
                                    Order(
                                        orderId = "ord_p203_ui",
                                        userId = "uid_1",
                                        paymentMethod = PaymentMethod.COD,
                                        paymentStatus = PaymentStatus.PAID,
                                        status = OrderStatus.COMPLETED,
                                        subtotalVnd = 150_000L,
                                        shippingFeeVnd = 0L,
                                        totalAmountVnd = 150_000L,
                                        note = "",
                                        createdAt = 1L,
                                        deliveryAddress =
                                            DeliveryAddressSnapshot("a", "A", "0901234567", "Addr"),
                                        items = emptyList(),
                                        statusHistory = emptyList(),
                                    ),
                                preview = preview,
                            ),
                        onConfirm = {},
                        onDismiss = {},
                    )
                }
            }
        }

        composeRule
            .onNodeWithTag("reorder_item_price_warning_0")
            .assertIsDisplayed()
            .assertTextContains("50.000", substring = true)
            .assertTextContains("68.000", substring = true)
        composeRule
            .onNodeWithTag("reorder_item_cap_warning_0")
            .assertIsDisplayed()
            .assertTextContains("98", substring = true)
            .assertTextContains("1/3", substring = true)
        composeRule
            .onNodeWithTag("reorder_dialog_subtotal")
            .assertIsDisplayed()
            .assertTextContains("68.000", substring = true)
    }

    @Test
    fun task92_p201_p202_realDataStoreAndFirebase_searchViewModelIsolatesAfterWhileSubscribedStopAndInstantSubmit():
        Unit = runBlocking {
        val ep = debugEntryPoint()
        val sessionManager = ep.userSessionManager()
        val foodRepo = ep.foodRepository()
        val favRepo = ep.favoriteRepository()
        val toggleFav = ep.toggleFavoriteUseCase()

        val dsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val tmpFile = File(appContext.cacheDir, "t92_search_${UUID.randomUUID()}.preferences_pb")
        val dataStore =
            PreferenceDataStoreFactory.create(scope = dsScope, produceFile = { tmpFile })
        val historyStore = SearchHistoryDataStore(dataStore)
        val menuKeepers =
            listOf(
                dsScope.launch { foodRepo.isRtdbConnected.collect {} },
                dsScope.launch { foodRepo.menuSyncState.collect {} },
                dsScope.launch { foodRepo.categoriesState.collect {} },
                dsScope.launch { foodRepo.foodsState.collect {} },
            )

        val suffix = UUID.randomUUID().toString().take(8)
        val emailA = "t92a_$suffix@foodapp.test"
        val emailB = "t92b_$suffix@foodapp.test"
        val password = "Password1234"
        var uidA: String? = null
        var uidB: String? = null

        try {
            withTimeout(15_000L) {
                foodRepo.isRtdbConnected.first { it }
                foodRepo.menuSyncState.first { it is MenuSyncState.Verified }
            }
            sessionManager.signOut()
            withTimeout(15_000L) {
                sessionManager.sessionState.first { it is UserSessionState.Guest }
            }
            val regA = sessionManager.register("User 92A", emailA, "0901112233", password)
            assertTrue("Register A failed: $regA", regA is AuthResult.Success)
            val customerA =
                withTimeout(15_000L) {
                    sessionManager.sessionState.first {
                        it is UserSessionState.Customer &&
                            it.user.email.equals(emailA, ignoreCase = true)
                    } as UserSessionState.Customer
                }
            val resolvedUidA = customerA.user.uid
            uidA = resolvedUidA

            // Pre-register B, then re-sign in as A so both accounts exist
            sessionManager.signOut()
            withTimeout(15_000L) {
                sessionManager.sessionState.first { it is UserSessionState.Guest }
            }
            val regB = sessionManager.register("User 92B", emailB, "0902223344", password)
            assertTrue("Register B failed: $regB", regB is AuthResult.Success)
            val customerB =
                withTimeout(15_000L) {
                    sessionManager.sessionState.first {
                        it is UserSessionState.Customer &&
                            it.user.email.equals(emailB, ignoreCase = true)
                    } as UserSessionState.Customer
                }
            val resolvedUidB = customerB.user.uid
            uidB = resolvedUidB

            sessionManager.signOut()
            withTimeout(15_000L) {
                sessionManager.sessionState.first { it is UserSessionState.Guest }
            }
            val signInA = sessionManager.signIn(emailA, password)
            assertTrue("SignIn A failed: $signInA", signInA is AuthResult.Success)
            withTimeout(15_000L) {
                sessionManager.sessionState.first {
                    it is UserSessionState.Customer && it.user.uid == resolvedUidA
                }
            }

            val handle = SavedStateHandle()
            val vm =
                SearchViewModel(
                    foodRepository = foodRepo,
                    searchHistoryRepository = historyStore,
                    favoriteRepository = favRepo,
                    toggleFavoriteUseCase = toggleFav,
                    userSessionManager = sessionManager,
                    savedStateHandle = handle,
                )

            val histJob = launch(Dispatchers.Main) { vm.searchHistory.collect {} }
            val favJob = launch(Dispatchers.Main) { vm.favoriteFoodIds.collect {} }

            val tokenA = vm.currentSessionToken
            vm.submitSearch("Phở Bò Riêng Tư A", tokenA)
            withTimeout(10_000L) { vm.searchHistory.first { "Phở Bò Riêng Tư A" in it } }
            val favRes = toggleFav(foodId = "food_001", targetFavorite = true)
            assertTrue("Favorite A failed: $favRes", favRes is FavoriteWriteResult.Success)
            withTimeout(10_000L) { vm.favoriteFoodIds.first { "food_001" in it } }

            // Stop all UI collectors and wait past STOP_TIMEOUT_MILLIS (5000ms) on real Android
            // runtime so WhileSubscribed genuinely tears down upstream.
            histJob.cancel()
            favJob.cancel()
            delay(5_500L)

            // Switch session A -> B on real Firebase Auth Emulator
            sessionManager.signOut()
            withTimeout(15_000L) {
                sessionManager.sessionState.first { it is UserSessionState.Guest }
            }
            val signInB = sessionManager.signIn(emailB, password)
            assertTrue("SignIn B failed: $signInB", signInB is AuthResult.Success)
            withTimeout(15_000L) {
                sessionManager.sessionState.first {
                    it is UserSessionState.Customer && it.user.uid == resolvedUidB
                }
            }

            // Immediately inspect value, first emission, and stale submitSearch(tokenA) under B
            assertEquals("", vm.filterState.value.query)
            assertEquals(emptyList<String>(), vm.searchHistory.value)
            assertEquals(emptySet<String>(), vm.favoriteFoodIds.value)
            assertEquals(emptyList<String>(), vm.searchHistory.first())
            assertEquals(emptySet<String>(), vm.favoriteFoodIds.first())

            vm.submitSearch(expectedSession = tokenA)
            delay(300L)
            assertEquals(
                emptyList<String>(),
                historyStore
                    .observeHistory(SearchHistoryRepository.accountScopeKey(resolvedUidB))
                    .first(),
            )
            assertEquals(
                listOf("Phở Bò Riêng Tư A"),
                historyStore
                    .observeHistory(SearchHistoryRepository.accountScopeKey(resolvedUidA))
                    .first(),
            )

            // Process-death SavedStateHandle check: same owner B restores, different owner A scrubs
            vm.onQueryChange("Pizza B", vm.currentSessionToken)
            val savedSnapshot =
                SavedStateHandle(handle.keys().associateWith { handle.get<Any?>(it) })
            val sameOwnerRecreated =
                SearchViewModel(
                    foodRepo,
                    historyStore,
                    favRepo,
                    toggleFav,
                    sessionManager,
                    savedSnapshot,
                )
            assertEquals("Pizza B", sameOwnerRecreated.filterState.value.query)

            val savedForOther =
                SavedStateHandle(handle.keys().associateWith { handle.get<Any?>(it) })
            sessionManager.signOut()
            withTimeout(15_000L) {
                sessionManager.sessionState.first { it is UserSessionState.Guest }
            }
            assertTrue(sessionManager.signIn(emailA, password) is AuthResult.Success)
            withTimeout(15_000L) {
                sessionManager.sessionState.first {
                    it is UserSessionState.Customer && it.user.uid == resolvedUidA
                }
            }
            val diffOwnerRecreated =
                SearchViewModel(
                    foodRepo,
                    historyStore,
                    favRepo,
                    toggleFav,
                    sessionManager,
                    savedForOther,
                )
            assertEquals("", diffOwnerRecreated.filterState.value.query)
            assertEquals(null, savedForOther.get<String>("search_query"))
        } finally {
            sessionManager.signOut()
            uidA?.let {
                rtdbAdminRequest("Favorites/$it", null, "DELETE")
                rtdbAdminRequest("Users/$it", null, "DELETE")
                rtdbAdminRequest("Roles/$it", null, "DELETE")
            }
            uidB?.let {
                rtdbAdminRequest("Favorites/$it", null, "DELETE")
                rtdbAdminRequest("Users/$it", null, "DELETE")
                rtdbAdminRequest("Roles/$it", null, "DELETE")
            }
            menuKeepers.forEach { it.cancel() }
            dsScope.cancel()
            tmpFile.delete()
        }
    }

    @Test
    fun task93_p201_p301_realComposeAndDataStore_staleCallbackFromACannotMutateBAndResultsNeverReplay():
        Unit = runBlocking {
        val ep = debugEntryPoint()
        val sessionManager = ep.userSessionManager()
        val foodRepo = ep.foodRepository()
        val favRepo = ep.favoriteRepository()
        val toggleFav = ep.toggleFavoriteUseCase()

        val dsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val tmpFile = File(appContext.cacheDir, "t93_search_${UUID.randomUUID()}.preferences_pb")
        val dataStore =
            PreferenceDataStoreFactory.create(scope = dsScope, produceFile = { tmpFile })
        val historyStore = SearchHistoryDataStore(dataStore)
        val menuKeepers =
            listOf(
                dsScope.launch { foodRepo.isRtdbConnected.collect {} },
                dsScope.launch { foodRepo.menuSyncState.collect {} },
                dsScope.launch { foodRepo.categoriesState.collect {} },
                dsScope.launch { foodRepo.foodsState.collect {} },
            )

        val suffix = UUID.randomUUID().toString().take(8)
        val emailA = "t93a_$suffix@foodapp.test"
        val emailB = "t93b_$suffix@foodapp.test"
        val password = "Password1234"
        var uidA: String? = null
        var uidB: String? = null

        try {
            withTimeout(15_000L) {
                foodRepo.isRtdbConnected.first { it }
                foodRepo.menuSyncState.first { it is MenuSyncState.Verified }
            }
            sessionManager.signOut()
            withTimeout(15_000L) {
                sessionManager.sessionState.first { it is UserSessionState.Guest }
            }

            assertTrue(
                sessionManager.register("User 93A", emailA, "0903334455", password)
                    is AuthResult.Success
            )
            val customerA =
                withTimeout(15_000L) {
                    sessionManager.sessionState.first {
                        it is UserSessionState.Customer &&
                            it.user.email.equals(emailA, ignoreCase = true)
                    } as UserSessionState.Customer
                }
            val resolvedUidA = customerA.user.uid
            uidA = resolvedUidA

            sessionManager.signOut()
            withTimeout(15_000L) {
                sessionManager.sessionState.first { it is UserSessionState.Guest }
            }
            assertTrue(
                sessionManager.register("User 93B", emailB, "0904445566", password)
                    is AuthResult.Success
            )
            val customerB =
                withTimeout(15_000L) {
                    sessionManager.sessionState.first {
                        it is UserSessionState.Customer &&
                            it.user.email.equals(emailB, ignoreCase = true)
                    } as UserSessionState.Customer
                }
            val resolvedUidB = customerB.user.uid
            uidB = resolvedUidB

            sessionManager.signOut()
            withTimeout(15_000L) {
                sessionManager.sessionState.first { it is UserSessionState.Guest }
            }
            assertTrue(sessionManager.signIn(emailA, password) is AuthResult.Success)
            withTimeout(15_000L) {
                sessionManager.sessionState.first {
                    it is UserSessionState.Customer && it.user.uid == resolvedUidA
                }
            }

            val vm =
                SearchViewModel(
                    foodRepository = foodRepo,
                    searchHistoryRepository = historyStore,
                    favoriteRepository = favRepo,
                    toggleFavoriteUseCase = toggleFav,
                    userSessionManager = sessionManager,
                    savedStateHandle = SavedStateHandle(),
                )

            var showSearchRoute by mutableStateOf(true)
            composeRule.setContent {
                FoodAppTheme {
                    if (showSearchRoute) {
                        SearchRoute(
                            onBackClick = {},
                            onOpenDetail = {},
                            onRequireLoginForFavorite = {},
                            viewModel = vm,
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            // Phase A: Record "Phở Bò" and capture session-bound callbacks from A's rendered UI
            val tokenA =
                SearchSessionToken(
                    ownerKey = vm.historyUiState.value.ownerKey,
                    sessionGeneration = vm.historyUiState.value.sessionGeneration,
                )
            assertEquals(SearchHistoryRepository.accountScopeKey(resolvedUidA), tokenA.ownerKey)
            vm.submitSearch("Phở Bò", tokenA)
            withTimeout(10_000L) { vm.searchHistory.first { it == listOf("Phở Bò") } }
            composeRule.waitUntil(10_000L) {
                runCatching {
                        composeRule
                            .onNodeWithTag("search_results_list")
                            .performScrollToKey("history_section")
                        composeRule.onNodeWithTag("search_history_chip_Phở Bò").assertIsDisplayed()
                        true
                    }
                    .getOrDefault(false)
            }

            // Capture stale callbacks from A's composition snapshot
            val staleTapA = { vm.selectHistoryItem("Phở Bò", tokenA) }
            val staleRemoveA = { vm.removeHistoryItem("Phở Bò", tokenA) }
            val staleClearA = { vm.clearHistory(tokenA) }
            val staleQueryA = { vm.onQueryChange("Nháp Cũ A", tokenA) }
            val staleSubmitA = { vm.submitSearch("Món Cũ A", tokenA) }

            // Also put A's resultsState into NoResults before leaving Search
            vm.submitSearch("khong_ton_tai_93_a", tokenA)
            withTimeout(10_000L) { vm.resultsState.first { it == SearchResultsUiState.NoResults } }
            composeRule.waitUntil(10_000L) {
                runCatching {
                        composeRule
                            .onNodeWithTag("search_results_list")
                            .performScrollToKey("state_no_results")
                        composeRule.onNodeWithTag("search_no_results").assertIsDisplayed()
                        true
                    }
                    .getOrDefault(false)
            }

            // Leave SearchRoute & wait past WhileSubscribed(5000ms) on real Android runtime
            composeRule.runOnUiThread { showSearchRoute = false }
            composeRule.waitForIdle()
            delay(5_500L)

            // Switch A -> B on real Firebase Auth Emulator
            sessionManager.signOut()
            withTimeout(15_000L) {
                sessionManager.sessionState.first { it is UserSessionState.Guest }
            }
            assertTrue(sessionManager.signIn(emailB, password) is AuthResult.Success)
            withTimeout(15_000L) {
                sessionManager.sessionState.first {
                    it is UserSessionState.Customer && it.user.uid == resolvedUidB
                }
            }

            // P3-01 verification on real runtime: resultsState must NOT replay A's NoResults
            assertEquals(SearchFilterState(), vm.filterState.value)
            assertFalse(vm.resultsState.value == SearchResultsUiState.NoResults)
            assertFalse(vm.resultsState.first() == SearchResultsUiState.NoResults)

            // Re-enter SearchRoute under B and load normalized-equal history ["pizza", "pho bo"]
            composeRule.runOnUiThread { showSearchRoute = true }
            composeRule.waitForIdle()
            val tokenB = vm.currentSessionToken
            val scopeB = SearchHistoryRepository.accountScopeKey(resolvedUidB)
            assertEquals(scopeB, tokenB.ownerKey)

            // Register a persistent DataStore observer BEFORE mutating B so we never race a fresh
            // cold DataStore.data collector against an in-flight edit transaction.
            val observedStoreHistoryB = MutableStateFlow<List<String>?>(null)
            val storeCollectorB =
                dsScope.launch(start = CoroutineStart.UNDISPATCHED) {
                    historyStore.observeHistory(scopeB).collect { observedStoreHistoryB.value = it }
                }
            try {
                withTimeout(10_000L) { observedStoreHistoryB.first { it != null && it.isEmpty() } }

                vm.submitSearch("pho bo", tokenB)
                vm.submitSearch("pizza", tokenB)
                withTimeout(10_000L) {
                    vm.searchHistory.first { it == listOf("pizza", "pho bo") }
                    observedStoreHistoryB.first { it == listOf("pizza", "pho bo") }
                }
                assertEquals(listOf("pizza", "pho bo"), historyStore.observeHistory(scopeB).first())
                composeRule.waitUntil(10_000L) {
                    runCatching {
                            composeRule
                                .onNodeWithTag("search_results_list")
                                .performScrollToKey("history_section")
                            composeRule
                                .onNodeWithTag("search_history_chip_pizza")
                                .assertIsDisplayed()
                            composeRule
                                .onNodeWithTag("search_history_chip_pho bo")
                                .assertIsDisplayed()
                            true
                        }
                        .getOrDefault(false)
                }

                // P2-01 verification: fire ALL stale callbacks retained from A after B is fully
                // loaded
                staleTapA()
                staleRemoveA()
                staleClearA()
                staleQueryA()
                staleSubmitA()
                delay(400L)
                composeRule.waitForIdle()

                // Both Compose UI and persistent DataStore for B must remain completely untouched
                assertEquals("pizza", vm.filterState.value.query)
                assertEquals(listOf("pizza", "pho bo"), vm.searchHistory.value)
                assertEquals(listOf("pizza", "pho bo"), observedStoreHistoryB.value)
                assertEquals(listOf("pizza", "pho bo"), historyStore.observeHistory(scopeB).first())
                composeRule.onNodeWithTag("search_history_chip_pizza").assertIsDisplayed()
                composeRule.onNodeWithTag("search_history_chip_pho bo").assertIsDisplayed()
                composeRule.onNodeWithTag("search_history_chip_Phở Bò").assertDoesNotExist()

                // Legitimate Compose UI interactions by B must still work end-to-end
                composeRule.onNodeWithTag("search_history_chip_pho bo").performClick()
                withTimeout(10_000L) {
                    observedStoreHistoryB.first { it == listOf("pho bo", "pizza") }
                    vm.searchHistory.first { it == listOf("pho bo", "pizza") }
                }
                assertEquals("pho bo", vm.filterState.value.query)
                assertEquals(listOf("pho bo", "pizza"), historyStore.observeHistory(scopeB).first())

                composeRule.onNodeWithTag("search_history_remove_pizza").performClick()
                withTimeout(10_000L) {
                    observedStoreHistoryB.first { it == listOf("pho bo") }
                    vm.searchHistory.first { it == listOf("pho bo") }
                }
                composeRule.waitUntil(10_000L) {
                    runCatching {
                            composeRule
                                .onNodeWithTag("search_history_chip_pizza")
                                .assertDoesNotExist()
                            composeRule
                                .onNodeWithTag("search_history_chip_pho bo")
                                .assertIsDisplayed()
                            true
                        }
                        .getOrDefault(false)
                }
                assertEquals(listOf("pho bo"), historyStore.observeHistory(scopeB).first())
            } finally {
                storeCollectorB.cancel()
            }
        } finally {
            sessionManager.signOut()
            uidA?.let {
                rtdbAdminRequest("Favorites/$it", null, "DELETE")
                rtdbAdminRequest("Users/$it", null, "DELETE")
                rtdbAdminRequest("Roles/$it", null, "DELETE")
            }
            uidB?.let {
                rtdbAdminRequest("Favorites/$it", null, "DELETE")
                rtdbAdminRequest("Users/$it", null, "DELETE")
                rtdbAdminRequest("Roles/$it", null, "DELETE")
            }
            menuKeepers.forEach { it.cancel() }
            dsScope.cancel()
            tmpFile.delete()
        }
    }

    @Test
    fun task1101_p301_consecutiveSubmitSearch_preservesWriteOrderInViewModelAndDataStore(): Unit =
        runBlocking {
            val ep = debugEntryPoint()
            val sessionManager = ep.userSessionManager()
            val foodRepo = ep.foodRepository()
            val favRepo = ep.favoriteRepository()
            val toggleFav = ep.toggleFavoriteUseCase()

            val dsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val tmpFile =
                File(appContext.cacheDir, "t1101_search_order_${UUID.randomUUID()}.preferences_pb")
            val dataStore =
                PreferenceDataStoreFactory.create(scope = dsScope, produceFile = { tmpFile })
            val historyStore = SearchHistoryDataStore(dataStore)

            try {
                sessionManager.signOut()
                withTimeout(15_000L) {
                    sessionManager.sessionState.first { it is UserSessionState.Guest }
                }

                val vm =
                    SearchViewModel(
                        foodRepository = foodRepo,
                        searchHistoryRepository = historyStore,
                        favoriteRepository = favRepo,
                        toggleFavoriteUseCase = toggleFav,
                        userSessionManager = sessionManager,
                        savedStateHandle = SavedStateHandle(),
                    )

                val guestScope = SearchHistoryRepository.GUEST_SCOPE_KEY
                val observedStore = MutableStateFlow<List<String>?>(null)
                val observedVm = MutableStateFlow<List<String>?>(null)
                val storeJob =
                    dsScope.launch(start = CoroutineStart.UNDISPATCHED) {
                        historyStore.observeHistory(guestScope).collect { observedStore.value = it }
                    }
                val vmJob =
                    dsScope.launch(start = CoroutineStart.UNDISPATCHED) {
                        vm.searchHistory.collect { observedVm.value = it }
                    }

                try {
                    withTimeout(10_000L) {
                        observedStore.first { it != null && it.isEmpty() }
                        observedVm.first { it != null && it.isEmpty() }
                    }

                    val token = vm.currentSessionToken
                    assertEquals(guestScope, token.ownerKey)

                    // Issue 4 consecutive back-to-back submitSearch writes and verify strict order.
                    vm.submitSearch("bún chả", token)
                    vm.submitSearch("phở bò", token)
                    vm.submitSearch("bánh mì", token)
                    vm.submitSearch("pizza", token)

                    val expectedOrder = listOf("pizza", "bánh mì", "phở bò", "bún chả")
                    withTimeout(10_000L) {
                        observedStore.first { it == expectedOrder }
                        observedVm.first { it == expectedOrder }
                    }
                    assertEquals(expectedOrder, historyStore.observeHistory(guestScope).first())

                    // Re-submitting an accent-folded duplicate promotes it to the front.
                    vm.submitSearch("bun cha", token)
                    val expectedPromoted = listOf("bun cha", "pizza", "bánh mì", "phở bò")
                    withTimeout(10_000L) {
                        observedStore.first { it == expectedPromoted }
                        observedVm.first { it == expectedPromoted }
                    }
                    assertEquals(expectedPromoted, historyStore.observeHistory(guestScope).first())
                } finally {
                    storeJob.cancel()
                    vmJob.cancel()
                }
            } finally {
                dsScope.cancel()
                tmpFile.delete()
            }
        }
}
