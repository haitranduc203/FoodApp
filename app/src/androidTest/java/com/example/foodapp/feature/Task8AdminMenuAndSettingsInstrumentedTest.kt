package com.example.foodapp.feature

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.foodapp.BuildConfig
import com.example.foodapp.core.ui.theme.FoodAppTheme
import com.example.foodapp.data.local.AppDatabase
import com.example.foodapp.data.repository.CartRepositoryImpl
import com.example.foodapp.data.repository.FirebaseAdminCatalogRepositoryImpl
import com.example.foodapp.data.repository.FirebaseOrderRepositoryImpl
import com.example.foodapp.data.repository.FoodRepositoryImpl
import com.example.foodapp.di.CartFoundationDebugEntryPoint
import com.example.foodapp.domain.model.AdminCategoryDraft
import com.example.foodapp.domain.model.AdminFoodDraft
import com.example.foodapp.domain.model.AdminFoodStatusFilter
import com.example.foodapp.domain.model.AdminStoreSettingsDraft
import com.example.foodapp.domain.model.AdminWriteResult
import com.example.foodapp.domain.model.AuthResult
import com.example.foodapp.domain.model.CartOwner
import com.example.foodapp.domain.model.Category
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.Food
import com.example.foodapp.domain.model.MenuSyncState
import com.example.foodapp.domain.model.Order
import com.example.foodapp.domain.model.StoreSettings
import com.example.foodapp.domain.model.UserAddress
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.usecase.CheckoutCoordinator
import com.example.foodapp.domain.usecase.CheckoutSubmitOutcome
import com.example.foodapp.domain.usecase.SaveCategoryUseCase
import com.example.foodapp.domain.usecase.SaveFoodUseCase
import com.example.foodapp.domain.usecase.SaveStoreSettingsUseCase
import com.example.foodapp.domain.usecase.UpdateFoodFlagsUseCase
import com.example.foodapp.domain.usecase.ValidateCheckoutUseCase
import com.example.foodapp.feature.admin.AdminMenuEditorState
import com.example.foodapp.feature.admin.AdminMenuScreen
import com.example.foodapp.feature.admin.AdminMenuTab
import com.example.foodapp.feature.admin.AdminMenuUiState
import com.example.foodapp.feature.admin.AdminMenuViewModel
import com.example.foodapp.feature.admin.AdminStoreSettingsFormState
import com.example.foodapp.feature.admin.AdminStoreSettingsScreen
import com.example.foodapp.feature.admin.AdminStoreSettingsUiState
import dagger.hilt.android.EntryPointAccessors
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Task8AdminMenuAndSettingsInstrumentedTest {

    @get:Rule val composeRule = createComposeRule()

    private val appContext: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext

    private fun debugEntryPoint(): CartFoundationDebugEntryPoint =
        EntryPointAccessors.fromApplication(appContext, CartFoundationDebugEntryPoint::class.java)

    private fun noonVietnamMillis(): Long = 1_797_829_200_000L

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
    fun task8_realRtdbEmulator_adminCatalogAndStoreSettingsRealtimeSyncAndRoleRevocation(): Unit =
        runBlocking {
            val ep = debugEntryPoint()
            val firebaseDb = ep.firebaseDatabase()
            val authRepo = ep.authRepository()
            val sessionManager = ep.userSessionManager()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val foodRepo = FoodRepositoryImpl(firebaseDb, scope)
            val adminRepo =
                FirebaseAdminCatalogRepositoryImpl(
                    firebaseDatabase = firebaseDb,
                    isRtdbConnectedProvider = { foodRepo.isRtdbConnected.value },
                )
            val roomDb =
                Room.inMemoryDatabaseBuilder(appContext, AppDatabase::class.java)
                    .allowMainThreadQueries()
                    .build()
            val cartRepo = CartRepositoryImpl(roomDb, roomDb.cartDao())
            val orderRepo =
                FirebaseOrderRepositoryImpl(
                    firebaseDatabase = firebaseDb,
                    database = roomDb,
                    currentAuthUidProvider = { authRepo.currentUser()?.uid },
                    isRtdbConnectedProvider = { foodRepo.isRtdbConnected.value },
                    clockMillis = ::noonVietnamMillis,
                )

            val suffix = UUID.randomUUID().toString().replace("-", "").take(6)
            val adminEmail = "t8_admin_$suffix@foodapp.local"
            val custEmail = "t8_cust_$suffix@foodapp.local"
            val catId = "cat_t8_$suffix"
            val foodId = "food_t8_$suffix"
            val originalSettingsJson = rtdbAdminGet("StoreSettings")

            val keepers =
                listOf(
                    scope.launch { foodRepo.menuSyncState.collect {} },
                    scope.launch { foodRepo.categoriesState.collect {} },
                    scope.launch { foodRepo.foodsState.collect {} },
                    scope.launch { foodRepo.storeSettingsState.collect {} },
                    scope.launch { foodRepo.serverTimeOffsetMillis.collect {} },
                )

            try {
                // Ensure FoodRepository is connected and verified
                withTimeout(15_000L) {
                    foodRepo.isRtdbConnected.first { it }
                    foodRepo.menuSyncState.first { it is MenuSyncState.Verified }
                    foodRepo.categoriesState.first { it is DataStreamState.Success }
                    foodRepo.storeSettingsState.first { it is DataStreamState.Success }
                    foodRepo.serverTimeOffsetMillis.first { it != null }
                }

                // Register Admin and promote via RTDB admin endpoint
                sessionManager.signOut()
                withTimeout(15_000L) {
                    sessionManager.sessionState.first { it is UserSessionState.Guest }
                }
                val regAdmin =
                    sessionManager.register("Admin T8", adminEmail, "0901112233", "Password123!")
                assertTrue("Admin register failed: $regAdmin", regAdmin is AuthResult.Success)
                val adminUid =
                    withTimeout(15_000L) {
                        (sessionManager.sessionState.first {
                                (it is UserSessionState.Customer &&
                                    it.user.email.equals(adminEmail, ignoreCase = true)) ||
                                    (it is UserSessionState.Admin &&
                                        it.user.email.equals(adminEmail, ignoreCase = true))
                            })
                            .let {
                                when (it) {
                                    is UserSessionState.Customer -> it.user.uid
                                    is UserSessionState.Admin -> it.user.uid
                                    else -> error("unexpected")
                                }
                            }
                    }
                assertEquals(200, rtdbAdminRequest("Roles/$adminUid", "\"ADMIN\""))

                // Wait for realtime role promotion to Admin
                val adminSession =
                    withTimeout(15_000L) {
                        sessionManager.sessionState.first {
                            it is UserSessionState.Admin && it.user.uid == adminUid
                        } as UserSessionState.Admin
                    }
                val adminGen = sessionManager.currentSessionGeneration

                val saveCategory = SaveCategoryUseCase(adminRepo, sessionManager)
                val saveFood = SaveFoodUseCase(adminRepo, foodRepo, sessionManager)
                val updateFlags = UpdateFoodFlagsUseCase(adminRepo, sessionManager)
                val saveSettings = SaveStoreSettingsUseCase(adminRepo, sessionManager)

                // 1. Admin creates a new category & verifies realtime stream receives it
                val catRes =
                    saveCategory(
                        draft =
                            AdminCategoryDraft(
                                id = catId,
                                name = "Món Đặc Sản T8",
                                imagePath = "file:///android_asset/category/cat_001_pizza.png",
                            ),
                        expectedActorUid = adminUid,
                        expectedSessionGeneration = adminGen,
                    )
                assertEquals(AdminWriteResult.Success(catId), catRes)
                withTimeout(15_000L) {
                    foodRepo.categoriesState.first { state ->
                        state is DataStreamState.Success && state.data.any { it.id == catId }
                    }
                }

                // 2. Admin creates a new food in that category & verifies realtime propagation
                val foodRes =
                    saveFood(
                        draft =
                            AdminFoodDraft(
                                id = foodId,
                                categoryId = catId,
                                name = "Bún Bò Huế T8",
                                description = "Đậm vị sả ớt truyền thống",
                                priceVndText = "65000",
                                imagePath = "file:///android_asset/food/food_001.jpg",
                                preparationTimeMinutesText = "15",
                                caloriesText = "510",
                                ratingText = "4.8",
                                isActive = true,
                                isAvailable = true,
                                isFeatured = true,
                            ),
                        expectedActorUid = adminUid,
                        expectedSessionGeneration = adminGen,
                    )
                assertEquals(AdminWriteResult.Success(foodId), foodRes)
                val serverCreatedAt = rtdbAdminGet("Foods/$foodId/createdAt").trim().toLong()
                val createdFood =
                    withTimeout(15_000L) {
                        foodRepo.foodsState
                            .first { state ->
                                state is DataStreamState.Success &&
                                    state.data.any {
                                        it.id == foodId &&
                                            it.priceVnd == 65_000L &&
                                            it.createdAt == serverCreatedAt
                                    }
                            }
                            .let {
                                (it as DataStreamState.Success).data.first { f -> f.id == foodId }
                            }
                    }
                assertTrue(
                    createdFood.isActive && createdFood.isAvailable && createdFood.isFeatured
                )
                assertEquals(
                    "createdAt must match server timestamp",
                    serverCreatedAt,
                    createdFood.createdAt,
                )

                // 3. Admin updates price (65k -> 72k) and toggles out-of-stock -> realtime reflects
                // it
                val updatePriceRes =
                    saveFood(
                        draft =
                            AdminFoodDraft(
                                id = foodId,
                                categoryId = catId,
                                name = "Bún Bò Huế T8",
                                description = "Đậm vị sả ớt truyền thống",
                                priceVndText = "72000",
                                imagePath = "file:///android_asset/food/food_001.jpg",
                                preparationTimeMinutesText = "15",
                                caloriesText = "510",
                                ratingText = "4.8",
                                isActive = true,
                                isAvailable = false,
                                isFeatured = true,
                                existingCreatedAt = createdFood.createdAt,
                            ),
                        expectedActorUid = adminUid,
                        expectedSessionGeneration = adminGen,
                    )
                assertEquals(AdminWriteResult.Success(foodId), updatePriceRes)
                val updatedFood =
                    withTimeout(15_000L) {
                        foodRepo.foodsState
                            .first { state ->
                                state is DataStreamState.Success &&
                                    state.data.any {
                                        it.id == foodId && it.priceVnd == 72_000L && !it.isAvailable
                                    }
                            }
                            .let {
                                (it as DataStreamState.Success).data.first { f -> f.id == foodId }
                            }
                    }
                assertEquals(createdFood.createdAt, updatedFood.createdAt)

                // Re-enable availability, then update StoreSettings (pause orders, then resume with
                // new shipping fee)
                assertEquals(
                    AdminWriteResult.Success(Unit),
                    updateFlags(
                        foodId = foodId,
                        isAvailable = true,
                        expectedActorUid = adminUid,
                        expectedSessionGeneration = adminGen,
                    ),
                )
                withTimeout(15_000L) {
                    foodRepo.foodsState.first { state ->
                        state is DataStreamState.Success &&
                            state.data.any { it.id == foodId && it.isAvailable }
                    }
                }
                assertEquals(
                    AdminWriteResult.Success(Unit),
                    saveSettings(
                        draft =
                            AdminStoreSettingsDraft(
                                storeName = "Bếp Nhà LoveFood T8",
                                address = "123 Lê Lợi, Q1",
                                phone = "0909888777",
                                openingTime = "08:00",
                                closingTime = "22:00",
                                isAcceptingOrders = false,
                                shippingFeeVndText = "20000",
                                freeShippingThresholdVndText = "200000",
                                minimumOrderVndText = "50000",
                                estimatedPreparationMinutesText = "25",
                            ),
                        expectedActorUid = adminUid,
                        expectedSessionGeneration = adminGen,
                    ),
                )
                withTimeout(15_000L) {
                    foodRepo.storeSettingsState.first { state ->
                        state is DataStreamState.Success &&
                            state.data?.isAcceptingOrders == false &&
                            state.data.shippingFeeVnd == 20_000L
                    }
                }

                // 4. Revoke Admin role in RTDB -> SessionManager revokes to Customer -> write
                // blocked with Unauthorized
                assertEquals(200, rtdbAdminRequest("Roles/$adminUid", "\"CUSTOMER\""))
                withTimeout(15_000L) {
                    sessionManager.sessionState.first {
                        it is UserSessionState.Customer && it.user.uid == adminUid
                    }
                }
                val blockedAfterRevoke =
                    updateFlags(
                        foodId = foodId,
                        isActive = false,
                        expectedActorUid = adminUid,
                        expectedSessionGeneration = adminGen,
                    )
                assertEquals(AdminWriteResult.Unauthorized, blockedAfterRevoke)

                // 5. Re-open store via admin endpoint, place COD order as Customer, then change
                // food price & verify old order snapshot is immutable
                assertEquals(200, rtdbAdminRequest("StoreSettings/isAcceptingOrders", "true"))
                withTimeout(15_000L) {
                    foodRepo.storeSettingsState.first { state ->
                        state is DataStreamState.Success && state.data?.isAcceptingOrders == true
                    }
                }

                sessionManager.signOut()
                withTimeout(15_000L) {
                    sessionManager.sessionState.first { it is UserSessionState.Guest }
                }
                val regCust =
                    sessionManager.register("Khách T8", custEmail, "0908111222", "Password123!")
                assertTrue("Customer register failed: $regCust", regCust is AuthResult.Success)
                val custSession =
                    withTimeout(15_000L) {
                        sessionManager.sessionState.first {
                            it is UserSessionState.Customer &&
                                it.user.email.equals(custEmail, ignoreCase = true)
                        } as UserSessionState.Customer
                    }
                val custUid = custSession.user.uid

                // Customer cannot write Admin catalog even if bypassing UseCase guard directly to
                // repository
                val custBypassRes =
                    adminRepo.updateFoodFlags(
                        foodId = foodId,
                        isActive = false,
                        sessionWriteGuard = { true },
                    )
                assertEquals(AdminWriteResult.Unauthorized, custBypassRes)

                // Wait for Firebase SDK to finish rolling back the rejected optimistic local write
                // (isActive=false -> isActive=true) and verify exact food state before addItem.
                val latestFood =
                    withTimeout(15_000L) {
                        foodRepo.foodsState
                            .first { state ->
                                state is DataStreamState.Success &&
                                    state.data.any {
                                        it.id == foodId &&
                                            it.isActive &&
                                            it.isAvailable &&
                                            it.priceVnd == 72_000L
                                    }
                            }
                            .let {
                                (it as DataStreamState.Success).data.first { f -> f.id == foodId }
                            }
                    }
                val addResult =
                    cartRepo.addItem(
                        owner = CartOwner.Account(custUid),
                        food = latestFood,
                        quantity = 1,
                        note = "Không hành",
                    )
                assertTrue(
                    "Expected CartOperationResult.Success, got $addResult",
                    addResult is com.example.foodapp.domain.model.CartOperationResult.Success,
                )
                val cartSnapshot = cartRepo.getCartSnapshot(CartOwner.Account(custUid))
                assertEquals(
                    "Room cart snapshot must contain 1 item before checkout",
                    1,
                    cartSnapshot.size,
                )
                assertEquals(foodId, cartSnapshot.first().foodId)
                val createdOrderId = UUID.randomUUID().toString()
                val coordinator =
                    CheckoutCoordinator(
                        orderRepository = orderRepo,
                        cartRepository = cartRepo,
                        foodRepository = foodRepo,
                        userSessionManager = sessionManager,
                        validateCheckoutUseCase = ValidateCheckoutUseCase(),
                        orderIdGenerator = { createdOrderId },
                        clockMillis = ::noonVietnamMillis,
                    )
                val address =
                    UserAddress(
                        id = "addr_t8",
                        recipientName = "Khách T8",
                        phone = "0908111222",
                        addressLine = "456 Hai Bà Trưng, Q1",
                        note = "",
                        isDefault = true,
                    )
                val submitOutcome =
                    coordinator.placeOrder(
                        selectedAddress = address,
                        orderNote = "Giao giờ trưa",
                        acknowledgedQuote = null,
                        requestId = "req-t8-$suffix",
                    )
                assertTrue(
                    "Expected Success outcome, got $submitOutcome",
                    submitOutcome is CheckoutSubmitOutcome.Success,
                )

                // Now price changes to 95_000L on server -> existing Order snapshot MUST keep
                // 72_000L & 92_000L
                assertEquals(200, rtdbAdminRequest("Foods/$foodId/priceVnd", "95000"))
                val storedOrder =
                    withTimeout(15_000L) {
                        orderRepo.observeOrder(createdOrderId).first { state ->
                            state is DataStreamState.Success && state.data != null
                        }
                    }
                val order: Order? = (storedOrder as DataStreamState.Success).data
                assertNotNull(order)
                assertEquals(72_000L, order!!.items.first().unitPriceVnd)
                assertEquals(20_000L, order.shippingFeeVnd)
                assertEquals(92_000L, order.totalAmountVnd)

                // Clean up created order
                rtdbAdminRequest("Orders/$createdOrderId", null, "DELETE")
            } finally {
                keepers.forEach { it.cancel() }
                rtdbAdminRequest("Foods/$foodId", null, "DELETE")
                rtdbAdminRequest("Category/$catId", null, "DELETE")
                if (originalSettingsJson.isNotBlank() && originalSettingsJson != "null") {
                    rtdbAdminRequest("StoreSettings", originalSettingsJson, "PUT")
                }
                sessionManager.signOut()
                roomDb.close()
                scope.cancel()
            }
        }

    @Test
    fun task8_composeUi_adminMenuAndSettingsScreensRenderCleanlyAtLargeFontScale() {
        val sampleCats =
            listOf(Category("cat_001", "Pizza", "file:///android_asset/category/cat_001_pizza.png"))
        val sampleFoods =
            listOf(
                Food(
                    id = "food_001",
                    categoryId = "cat_001",
                    name = "Pizza Margherita",
                    description = "Phô mai tươi",
                    priceVnd = 89_000L,
                    imagePath = "file:///android_asset/food/food_001.jpg",
                    rating = 4.8,
                    calories = 520,
                    preparationTimeMinutes = 15,
                    isFeatured = true,
                    isAvailable = true,
                    isActive = true,
                    createdAt = 1_700_000_000_000L,
                    updatedAt = 1_700_000_000_000L,
                )
            )
        var addFoodClicked = false
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = 1.5f)
            ) {
                FoodAppTheme {
                    AdminMenuScreen(
                        uiState =
                            AdminMenuUiState.Content(
                                adminUid = "admin_1",
                                sessionGeneration = 1L,
                                selectedTab = AdminMenuTab.FOODS,
                                searchQuery = "",
                                selectedCategoryId = null,
                                statusFilter = AdminFoodStatusFilter.ALL,
                                categories = sampleCats,
                                allFoods = sampleFoods,
                                filteredFoods = sampleFoods,
                                foodCountByCategory = mapOf("cat_001" to 1),
                                isOnline = true,
                                editorState = AdminMenuEditorState(),
                            ),
                        snackbarHostState = androidx.compose.material3.SnackbarHostState(),
                        onBackClick = {},
                        onRetryLoad = {},
                        onSelectTab = {},
                        onSearchQueryChange = {},
                        onSelectCategoryFilter = {},
                        onSelectStatusFilter = {},
                        onOpenAddCategory = {},
                        onOpenEditCategory = {},
                        onUpdateCategoryDraft = {},
                        onDismissCategoryEditor = {},
                        onSubmitCategory = {},
                        onOpenAddFood = { addFoodClicked = true },
                        onOpenEditFood = {},
                        onUpdateFoodDraft = {},
                        onDismissFoodEditor = {},
                        onSubmitFood = {},
                        onRequestToggleActive = {},
                        onDismissHideFood = {},
                        onConfirmHideFood = {},
                        onToggleAvailable = {},
                        onToggleFeatured = {},
                    )
                }
            }
        }

        composeRule.onNodeWithTag("admin_menu_root").assertIsDisplayed()
        composeRule.onNodeWithTag("admin_food_card_food_001").assertIsDisplayed()
        composeRule.onNodeWithTag("admin_menu_add_food_button").performClick()
        assertTrue(addFoodClicked)
    }

    @Test
    fun task8_composeUi_adminStoreSettingsRemoteConflictBannerAndSaveDialog() {
        var reloadClicked = false
        var saveConfirmed = false
        val settings =
            StoreSettings(
                storeName = "Bếp Nhà LoveFood",
                address = "123 Lê Lợi, Q1",
                phone = "0901234567",
                openingTime = "08:00",
                closingTime = "22:00",
                timezone = "Asia/Ho_Chi_Minh",
                isAcceptingOrders = true,
                shippingFeeVnd = 15_000L,
                freeShippingThresholdVnd = 150_000L,
                minimumOrderVnd = 30_000L,
                estimatedPreparationMinutes = 20,
                updatedAt = 2000L,
            )
        composeRule.setContent {
            FoodAppTheme {
                AdminStoreSettingsScreen(
                    uiState =
                        AdminStoreSettingsUiState.Content(
                            adminUid = "admin_1",
                            sessionGeneration = 1L,
                            serverSettings = settings,
                            formState =
                                AdminStoreSettingsFormState(
                                    draft =
                                        AdminStoreSettingsDraft(
                                            storeName = settings.storeName,
                                            address = settings.address,
                                            phone = settings.phone,
                                        ),
                                    baseUpdatedAt = 1000L,
                                    isDirty = true,
                                    hasRemoteChangeWhileEditing = true,
                                    showConfirmSaveDialog = true,
                                ),
                            isOnline = true,
                        ),
                    snackbarHostState = androidx.compose.material3.SnackbarHostState(),
                    onBackClick = {},
                    onRetryLoad = {},
                    onUpdateDraft = {},
                    onReloadFromServer = { reloadClicked = true },
                    onRequestSave = {},
                    onDismissSaveDialog = {},
                    onConfirmSave = { saveConfirmed = true },
                )
            }
        }

        composeRule.onNodeWithTag("admin_settings_confirm_save_button").assertIsDisplayed()
        composeRule.onNodeWithTag("admin_settings_confirm_save_button").performClick()
        assertTrue(saveConfirmed)
        assertFalse(reloadClicked)
    }

    @Test
    fun task81_regression_p201_p202_p204_p205_endToEndOnRealEmulator(): Unit = runBlocking {
        val ep = debugEntryPoint()
        val firebaseDb = ep.firebaseDatabase()
        val authRepo = ep.authRepository()
        val sessionManager = ep.userSessionManager()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val foodRepo = FoodRepositoryImpl(firebaseDb, scope)
        val adminRepo =
            FirebaseAdminCatalogRepositoryImpl(
                firebaseDatabase = firebaseDb,
                isRtdbConnectedProvider = { foodRepo.isRtdbConnected.value },
            )
        val roomDb =
            Room.inMemoryDatabaseBuilder(appContext, AppDatabase::class.java)
                .allowMainThreadQueries()
                .build()
        val cartRepo = CartRepositoryImpl(roomDb, roomDb.cartDao())
        val orderRepo =
            FirebaseOrderRepositoryImpl(
                firebaseDatabase = firebaseDb,
                database = roomDb,
                currentAuthUidProvider = { authRepo.currentUser()?.uid },
                isRtdbConnectedProvider = { foodRepo.isRtdbConnected.value },
                clockMillis = ::noonVietnamMillis,
            )

        val suffix = UUID.randomUUID().toString().replace("-", "").take(6)
        val adminEmail = "t81_admin_$suffix@foodapp.local"
        val custEmail = "t81_cust_$suffix@foodapp.local"
        val catId = "cat_t81_$suffix"
        val foodId = "food_t81_$suffix"
        val originalSettingsJson = rtdbAdminGet("StoreSettings")
        val createdOrderId = UUID.randomUUID().toString()
        var retryCatId: String? = null

        val keepers =
            listOf(
                scope.launch { foodRepo.menuSyncState.collect {} },
                scope.launch { foodRepo.categoriesState.collect {} },
                scope.launch { foodRepo.foodsState.collect {} },
                scope.launch { foodRepo.storeSettingsState.collect {} },
                scope.launch { foodRepo.serverTimeOffsetMillis.collect {} },
            )

        try {
            withTimeout(15_000L) {
                foodRepo.isRtdbConnected.first { it }
                foodRepo.menuSyncState.first { it is MenuSyncState.Verified }
                foodRepo.categoriesState.first { it is DataStreamState.Success }
                foodRepo.storeSettingsState.first { it is DataStreamState.Success }
                foodRepo.serverTimeOffsetMillis.first { it != null }
            }

            // Promote Admin
            sessionManager.signOut()
            withTimeout(15_000L) {
                sessionManager.sessionState.first { it is UserSessionState.Guest }
            }
            assertTrue(
                sessionManager.register("Admin T81", adminEmail, "0901112233", "Password123!")
                    is AuthResult.Success
            )
            val adminUid =
                withTimeout(15_000L) {
                    (sessionManager.sessionState.first {
                            it is UserSessionState.Customer &&
                                it.user.email.equals(adminEmail, ignoreCase = true)
                        } as UserSessionState.Customer)
                        .user
                        .uid
                }
            assertEquals(200, rtdbAdminRequest("Roles/$adminUid", "\"ADMIN\""))
            withTimeout(15_000L) {
                sessionManager.sessionState.first {
                    it is UserSessionState.Admin && it.user.uid == adminUid
                }
            }
            val adminGen = sessionManager.currentSessionGeneration

            val saveCategory = SaveCategoryUseCase(adminRepo, sessionManager)
            val saveFood = SaveFoodUseCase(adminRepo, foodRepo, sessionManager)
            val updateFlags = UpdateFoodFlagsUseCase(adminRepo, sessionManager)
            val saveSettings = SaveStoreSettingsUseCase(adminRepo, sessionManager)

            // 1. P2-05: Create category + food and immediately update food without waiting for
            // server createdAt -> must succeed and preserve server-authoritative createdAt
            assertEquals(
                AdminWriteResult.Success(catId),
                saveCategory(
                    AdminCategoryDraft(
                        id = catId,
                        name = "Danh mục T81",
                        imagePath = "file:///android_asset/category/cat_001_pizza.png",
                    ),
                    adminUid,
                    adminGen,
                ),
            )
            withTimeout(15_000L) {
                foodRepo.categoriesState.first {
                    it is DataStreamState.Success && it.data.any { c -> c.id == catId }
                }
            }
            assertEquals(
                AdminWriteResult.Success(foodId),
                saveFood(
                    AdminFoodDraft(
                        id = foodId,
                        categoryId = catId,
                        name = "Phở T81",
                        description = "Mô tả T81",
                        priceVndText = "65000",
                        imagePath = "file:///android_asset/food/food_001.jpg",
                        isActive = true,
                        isAvailable = true,
                        isFeatured = true,
                    ),
                    adminUid,
                    adminGen,
                ),
            )
            val serverCreatedAt = rtdbAdminGet("Foods/$foodId/createdAt").trim().toLong()
            assertTrue(serverCreatedAt > 0L)
            // Deliberately pass a stale/different local existingCreatedAt -> transaction MUST keep
            // serverCreatedAt and succeed!
            val immediateUpdate =
                saveFood(
                    AdminFoodDraft(
                        id = foodId,
                        categoryId = catId,
                        name = "Phở T81 Đặc Biệt",
                        description = "Mô tả T81",
                        priceVndText = "72000",
                        imagePath = "file:///android_asset/food/food_001.jpg",
                        isActive = true,
                        isAvailable = true,
                        isFeatured = true,
                        existingCreatedAt = serverCreatedAt - 5_000L,
                    ),
                    adminUid,
                    adminGen,
                )
            assertEquals(AdminWriteResult.Success(foodId), immediateUpdate)
            assertEquals(serverCreatedAt, rtdbAdminGet("Foods/$foodId/createdAt").trim().toLong())

            // 2. P2-02: Concurrent edit on Food with baseSnapshot -> must return Conflict and NOT
            // revert isAvailable=false
            val baseFood =
                withTimeout(15_000L) {
                    foodRepo.foodsState
                        .first {
                            it is DataStreamState.Success &&
                                it.data.any { f -> f.id == foodId && f.priceVnd == 72_000L }
                        }
                        .let { (it as DataStreamState.Success).data.first { f -> f.id == foodId } }
                }
            assertEquals(
                AdminWriteResult.Success(Unit),
                updateFlags(
                    foodId = foodId,
                    isAvailable = false,
                    expectedActorUid = adminUid,
                    expectedSessionGeneration = adminGen,
                ),
            )
            val staleFoodUpdate =
                saveFood(
                    AdminFoodDraft(
                        id = foodId,
                        categoryId = catId,
                        name = "Ghi đè cũ",
                        description = "Mô tả T81",
                        priceVndText = "72000",
                        imagePath = "file:///android_asset/food/food_001.jpg",
                        isActive = true,
                        isAvailable = true,
                        isFeatured = true,
                        baseSnapshot = baseFood,
                    ),
                    adminUid,
                    adminGen,
                )
            assertTrue(
                "Expected Conflict, got $staleFoodUpdate",
                staleFoodUpdate is AdminWriteResult.Conflict,
            )
            assertEquals("false", rtdbAdminGet("Foods/$foodId/isAvailable").trim())

            // 3. P2-04: Retry same create draft -> idempotent single record, no duplicate
            val retryDraft =
                AdminCategoryDraft(
                    name = "Retry T81 $suffix",
                    imagePath = "file:///android_asset/category/cat_001_pizza.png",
                )
            retryCatId = retryDraft.createId
            assertEquals(
                AdminWriteResult.Success(retryDraft.createId),
                saveCategory(retryDraft, adminUid, adminGen),
            )
            assertEquals(
                AdminWriteResult.Success(retryDraft.createId),
                saveCategory(retryDraft, adminUid, adminGen),
            )

            // 4. P2-01: Store pauses between Room preparePendingCheckout and submitOrderTransaction
            // -> checkout blocked, no order created on server, cart untouched
            assertEquals(
                AdminWriteResult.Success(Unit),
                updateFlags(
                    foodId = foodId,
                    isAvailable = true,
                    expectedActorUid = adminUid,
                    expectedSessionGeneration = adminGen,
                ),
            )
            assertEquals(200, rtdbAdminRequest("StoreSettings/isAcceptingOrders", "true"))
            withTimeout(15_000L) {
                foodRepo.storeSettingsState.first {
                    it is DataStreamState.Success && it.data?.isAcceptingOrders == true
                }
            }
            sessionManager.signOut()
            withTimeout(15_000L) {
                sessionManager.sessionState.first { it is UserSessionState.Guest }
            }
            assertTrue(
                sessionManager.register("Khách T81", custEmail, "0908111222", "Password123!")
                    is AuthResult.Success
            )
            val custUid =
                withTimeout(15_000L) {
                    (sessionManager.sessionState.first {
                            it is UserSessionState.Customer &&
                                it.user.email.equals(custEmail, ignoreCase = true)
                        } as UserSessionState.Customer)
                        .user
                        .uid
                }
            val latestFood =
                withTimeout(15_000L) {
                    foodRepo.foodsState
                        .first {
                            it is DataStreamState.Success &&
                                it.data.any { f ->
                                    f.id == foodId &&
                                        f.isActive &&
                                        f.isAvailable &&
                                        f.priceVnd == 72_000L
                                }
                        }
                        .let { (it as DataStreamState.Success).data.first { f -> f.id == foodId } }
                }
            assertTrue(
                cartRepo.addItem(CartOwner.Account(custUid), latestFood, 1, "")
                    is com.example.foodapp.domain.model.CartOperationResult.Success
            )
            val racingOrderRepo =
                object : com.example.foodapp.domain.repository.OrderRepository by orderRepo {
                    override suspend fun preparePendingCheckout(
                        pendingCheckout: com.example.foodapp.domain.model.PendingCheckout
                    ): com.example.foodapp.domain.model.PendingCheckoutPrepareResult {
                        val res = orderRepo.preparePendingCheckout(pendingCheckout)
                        assertEquals(
                            200,
                            rtdbAdminRequest("StoreSettings/isAcceptingOrders", "false"),
                        )
                        withTimeout(15_000L) {
                            foodRepo.storeSettingsState.first {
                                it is DataStreamState.Success && it.data?.isAcceptingOrders == false
                            }
                        }
                        return res
                    }
                }
            val coordinator =
                CheckoutCoordinator(
                    orderRepository = racingOrderRepo,
                    cartRepository = cartRepo,
                    foodRepository = foodRepo,
                    userSessionManager = sessionManager,
                    validateCheckoutUseCase = ValidateCheckoutUseCase(),
                    orderIdGenerator = { createdOrderId },
                    clockMillis = ::noonVietnamMillis,
                )
            val outcome =
                coordinator.placeOrder(
                    selectedAddress =
                        UserAddress(
                            id = "addr_t81",
                            recipientName = "Khách T81",
                            phone = "0908111222",
                            addressLine = "456 Hai Bà Trưng, Q1",
                            note = "",
                            isDefault = true,
                        ),
                    orderNote = "",
                    acknowledgedQuote = null,
                    requestId = "req-t81-$suffix",
                )
            assertTrue(
                "Expected ValidationBlocked, got $outcome",
                outcome is CheckoutSubmitOutcome.ValidationBlocked,
            )
            assertEquals("null", rtdbAdminGet("Orders/$createdOrderId").trim())
            assertEquals(1, cartRepo.getCartSnapshot(CartOwner.Account(custUid)).size)
        } finally {
            keepers.forEach { it.cancel() }
            rtdbAdminRequest("Orders/$createdOrderId", null, "DELETE")
            rtdbAdminRequest("Foods/$foodId", null, "DELETE")
            rtdbAdminRequest("Category/$catId", null, "DELETE")
            retryCatId?.let { rtdbAdminRequest("Category/$it", null, "DELETE") }
            if (originalSettingsJson.isNotBlank() && originalSettingsJson != "null") {
                rtdbAdminRequest("StoreSettings", originalSettingsJson, "PUT")
            }
            sessionManager.signOut()
            roomDb.close()
            scope.cancel()
        }
    }

    @Test
    fun task82_p202_retrySameCreateIdRejectsChangedFieldsAndHandlesConcurrentCreate(): Unit =
        runBlocking {
            val ep = debugEntryPoint()
            val firebaseDb = ep.firebaseDatabase()
            val sessionManager = ep.userSessionManager()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val foodRepo = FoodRepositoryImpl(firebaseDb, scope)
            val adminRepo =
                FirebaseAdminCatalogRepositoryImpl(
                    firebaseDatabase = firebaseDb,
                    isRtdbConnectedProvider = { foodRepo.isRtdbConnected.value },
                )

            val suffix = UUID.randomUUID().toString().replace("-", "").take(6)
            val adminEmail = "t82_admin_$suffix@foodapp.local"
            val catId = "cat_t82_$suffix"
            val foodId = "food_t82_$suffix"
            val raceId = "food_t82_race_$suffix"

            val keepers =
                listOf(
                    scope.launch { foodRepo.menuSyncState.collect {} },
                    scope.launch { foodRepo.categoriesState.collect {} },
                    scope.launch { foodRepo.foodsState.collect {} },
                )

            try {
                withTimeout(15_000L) {
                    foodRepo.isRtdbConnected.first { it }
                    foodRepo.menuSyncState.first { it is MenuSyncState.Verified }
                    foodRepo.categoriesState.first { it is DataStreamState.Success }
                }

                sessionManager.signOut()
                withTimeout(15_000L) {
                    sessionManager.sessionState.first { it is UserSessionState.Guest }
                }
                assertTrue(
                    sessionManager.register("Admin T82", adminEmail, "0901112233", "Password123!")
                        is AuthResult.Success
                )
                val adminUid =
                    withTimeout(15_000L) {
                        (sessionManager.sessionState.first {
                                it is UserSessionState.Customer &&
                                    it.user.email.equals(adminEmail, ignoreCase = true)
                            } as UserSessionState.Customer)
                            .user
                            .uid
                    }
                assertEquals(200, rtdbAdminRequest("Roles/$adminUid", "\"ADMIN\""))
                withTimeout(15_000L) {
                    sessionManager.sessionState.first {
                        it is UserSessionState.Admin && it.user.uid == adminUid
                    }
                }
                val adminGen = sessionManager.currentSessionGeneration

                val saveCategory = SaveCategoryUseCase(adminRepo, sessionManager)
                val saveFood = SaveFoodUseCase(adminRepo, foodRepo, sessionManager)

                assertEquals(
                    AdminWriteResult.Success(catId),
                    saveCategory(
                        AdminCategoryDraft(
                            id = catId,
                            name = "Danh mục T82",
                            imagePath = "file:///android_asset/category/cat_001_pizza.png",
                        ),
                        adminUid,
                        adminGen,
                    ),
                )
                withTimeout(15_000L) {
                    foodRepo.categoriesState.first {
                        it is DataStreamState.Success && it.data.any { c -> c.id == catId }
                    }
                }

                // Create food with createId, retry identical -> Success idempotent
                val draft =
                    AdminFoodDraft(
                        createId = foodId,
                        categoryId = catId,
                        name = "Món T82",
                        description = "Mô tả T82",
                        priceVndText = "65000",
                        imagePath = "file:///android_asset/food/food_001.jpg",
                        preparationTimeMinutesText = "15",
                        caloriesText = "500",
                        ratingText = "4.5",
                        isActive = true,
                        isAvailable = true,
                        isFeatured = false,
                    )
                assertEquals(AdminWriteResult.Success(foodId), saveFood(draft, adminUid, adminGen))
                assertEquals(AdminWriteResult.Success(foodId), saveFood(draft, adminUid, adminGen))

                // Retry with modified isAvailable/prepTime/calories/rating/isFeatured -> Conflict!
                val modified =
                    draft.copy(
                        isAvailable = false,
                        preparationTimeMinutesText = "29",
                        caloriesText = "600",
                        ratingText = "4.9",
                        isFeatured = true,
                    )
                val conflictRes = saveFood(modified, adminUid, adminGen)
                assertTrue(
                    "Expected Conflict when retrying same createId with modified fields, got $conflictRes",
                    conflictRes is AdminWriteResult.Conflict,
                )
                assertEquals("true", rtdbAdminGet("Foods/$foodId/isAvailable").trim())
                assertEquals("15", rtdbAdminGet("Foods/$foodId/preparationTimeMinutes").trim())

                // Concurrent create with same createId & different payloads -> 1 Success, 1
                // Conflict
                val a =
                    async(Dispatchers.IO) {
                        saveFood(draft.copy(createId = raceId, name = "Món A"), adminUid, adminGen)
                    }
                val b =
                    async(Dispatchers.IO) {
                        saveFood(draft.copy(createId = raceId, name = "Món B"), adminUid, adminGen)
                    }
                val raceResults = listOf(a.await(), b.await())
                assertEquals(1, raceResults.count { it is AdminWriteResult.Success })
                assertEquals(1, raceResults.count { it is AdminWriteResult.Conflict })
            } finally {
                keepers.forEach { it.cancel() }
                rtdbAdminRequest("Foods/$foodId", null, "DELETE")
                rtdbAdminRequest("Foods/$raceId", null, "DELETE")
                rtdbAdminRequest("Category/$catId", null, "DELETE")
                sessionManager.signOut()
                scope.cancel()
            }
        }

    @Test
    fun task83_p201AndP301_realRtdbCreateConflictReloadToEditAndExactRatingRetry(): Unit =
        runBlocking {
            val ep = debugEntryPoint()
            val firebaseDb = ep.firebaseDatabase()
            val sessionManager = ep.userSessionManager()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val foodRepo = FoodRepositoryImpl(firebaseDb, scope)
            val adminRepo =
                FirebaseAdminCatalogRepositoryImpl(
                    firebaseDatabase = firebaseDb,
                    isRtdbConnectedProvider = { foodRepo.isRtdbConnected.value },
                )

            val suffix = UUID.randomUUID().toString().replace("-", "").take(6)
            val adminEmail = "t83_admin_$suffix@foodapp.local"
            val catCreateId = "cat_t83_$suffix"
            val foodCreateId = "food_t83_$suffix"
            val raceFoodId = "food_t83_race_$suffix"
            val nullFoodId = "food_t83_null_$suffix"
            val zeroFoodId = "food_t83_zero_$suffix"
            val fiveFoodId = "food_t83_five_$suffix"

            val keepers =
                listOf(
                    scope.launch { foodRepo.menuSyncState.collect {} },
                    scope.launch { foodRepo.categoriesState.collect {} },
                    scope.launch { foodRepo.foodsState.collect {} },
                )
            val viewModelStore = ViewModelStore()

            try {
                withTimeout(15_000L) {
                    foodRepo.isRtdbConnected.first { it }
                    foodRepo.menuSyncState.first { it is MenuSyncState.Verified }
                    foodRepo.categoriesState.first { it is DataStreamState.Success }
                    foodRepo.foodsState.first { it is DataStreamState.Success }
                }

                sessionManager.signOut()
                withTimeout(15_000L) {
                    sessionManager.sessionState.first { it is UserSessionState.Guest }
                }
                assertTrue(
                    sessionManager.register("Admin T83", adminEmail, "0901112233", "Password123!")
                        is AuthResult.Success
                )
                val adminUid =
                    withTimeout(15_000L) {
                        (sessionManager.sessionState.first {
                                it is UserSessionState.Customer &&
                                    it.user.email.equals(adminEmail, ignoreCase = true)
                            } as UserSessionState.Customer)
                            .user
                            .uid
                    }
                assertEquals(200, rtdbAdminRequest("Roles/$adminUid", "\"ADMIN\""))
                withTimeout(15_000L) {
                    sessionManager.sessionState.first {
                        it is UserSessionState.Admin && it.user.uid == adminUid
                    }
                }
                val adminGen = sessionManager.currentSessionGeneration

                val saveCategory = SaveCategoryUseCase(adminRepo, sessionManager)
                val saveFood = SaveFoodUseCase(adminRepo, foodRepo, sessionManager)
                val updateFlags = UpdateFoodFlagsUseCase(adminRepo, sessionManager)
                val handle = SavedStateHandle()
                val vm =
                    ViewModelProvider(
                        viewModelStore,
                        object : ViewModelProvider.Factory {
                            @Suppress("UNCHECKED_CAST")
                            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                                return AdminMenuViewModel(
                                    savedStateHandle = handle,
                                    foodRepository = foodRepo,
                                    userSessionManager = sessionManager,
                                    saveCategoryUseCase = saveCategory,
                                    saveFoodUseCase = saveFood,
                                    updateFoodFlagsUseCase = updateFlags,
                                )
                                    as T
                            }
                        },
                    )[AdminMenuViewModel::class.java]

                // 1. P2-01 Category: server committed under createId -> modified retry -> Conflict
                // -> reload -> Edit & Save with zero duplicates
                vm.openAddCategory()
                vm.updateCategoryDraft {
                    it.copy(
                        createId = catCreateId,
                        name = "Danh mục nháp sửa",
                        imagePath = "file:///android_asset/category/cat_001_pizza.png",
                    )
                }
                assertEquals(
                    AdminWriteResult.Success(catCreateId),
                    saveCategory(
                        AdminCategoryDraft(
                            createId = catCreateId,
                            name = "Danh mục server gốc",
                            imagePath = "file:///android_asset/category/cat_001_pizza.png",
                        ),
                        adminUid,
                        adminGen,
                    ),
                )
                withTimeout(15_000L) {
                    foodRepo.categoriesState.first {
                        it is DataStreamState.Success && it.data.any { c -> c.id == catCreateId }
                    }
                }
                vm.submitCategory()
                withTimeout(15_000L) {
                    vm.editorState.first { !it.isSubmitting && it.hasRemoteChangeWhileEditing }
                }
                assertNull(vm.editorState.value.categoryDraft?.id)
                vm.reloadEditingCategoryFromServer()
                val reloadedCat = vm.editorState.value.categoryDraft!!
                assertEquals(catCreateId, reloadedCat.id)
                assertEquals("Danh mục server gốc", reloadedCat.name)
                assertFalse(vm.editorState.value.hasRemoteChangeWhileEditing)
                assertNull(vm.editorState.value.formErrorResId)

                vm.updateCategoryDraft { it.copy(name = "Danh mục T83 đã sửa") }
                vm.submitCategory()
                withTimeout(15_000L) {
                    vm.editorState.first { !it.isSubmitting && it.categoryDraft == null }
                }
                withTimeout(15_000L) {
                    foodRepo.categoriesState.first {
                        it is DataStreamState.Success &&
                            it.data.count { c -> c.id == catCreateId } == 1 &&
                            it.data.first { c -> c.id == catCreateId }.name == "Danh mục T83 đã sửa"
                    }
                }

                // 2. P3-01 + P2-01 Food: create with rating 4.5 -> retry 4.50 Success -> retry
                // 4.5000005 Conflict -> reload -> Edit & Save exact 4.5000005
                val baseFoodDraft =
                    AdminFoodDraft(
                        createId = foodCreateId,
                        categoryId = catCreateId,
                        name = "Món T83 gốc",
                        description = "Mô tả T83",
                        priceVndText = "68000",
                        imagePath = "file:///android_asset/food/food_001.jpg",
                        preparationTimeMinutesText = "15",
                        caloriesText = "450",
                        ratingText = "4.5",
                        isActive = true,
                        isAvailable = true,
                        isFeatured = false,
                    )
                assertEquals(
                    AdminWriteResult.Success(foodCreateId),
                    saveFood(baseFoodDraft, adminUid, adminGen),
                )
                assertEquals(
                    "4.50 must match 4.5 idempotently",
                    AdminWriteResult.Success(foodCreateId),
                    saveFood(baseFoodDraft.copy(ratingText = "4.50"), adminUid, adminGen),
                )
                val serverCreatedAt = rtdbAdminGet("Foods/$foodCreateId/createdAt").trim().toLong()
                withTimeout(15_000L) {
                    foodRepo.foodsState.first {
                        it is DataStreamState.Success && it.data.any { f -> f.id == foodCreateId }
                    }
                }

                vm.openAddFood(catCreateId)
                vm.updateFoodDraft { baseFoodDraft.copy(ratingText = "4.5000005") }
                vm.submitFood()
                withTimeout(15_000L) {
                    vm.editorState.first { !it.isSubmitting && it.hasRemoteChangeWhileEditing }
                }
                assertEquals(
                    "4.5000005 must NOT falsely succeed against 4.5",
                    4.5,
                    rtdbAdminGet("Foods/$foodCreateId/rating").trim().toDouble(),
                    0.0,
                )

                vm.reloadEditingFoodFromServer()
                val reloadedFood = vm.editorState.value.foodDraft!!
                assertEquals(foodCreateId, reloadedFood.id)
                assertEquals(serverCreatedAt, reloadedFood.existingCreatedAt)
                assertEquals("4.5", reloadedFood.ratingText)
                assertFalse(vm.editorState.value.hasRemoteChangeWhileEditing)
                assertNull(vm.editorState.value.formErrorResId)

                vm.updateFoodDraft { it.copy(ratingText = "4.5000005", name = "Món T83 đã sửa") }
                vm.submitFood()
                withTimeout(15_000L) {
                    vm.editorState.first { !it.isSubmitting && it.foodDraft == null }
                }
                assertEquals(
                    4.5000005,
                    rtdbAdminGet("Foods/$foodCreateId/rating").trim().toDouble(),
                    0.0,
                )
                assertEquals(
                    serverCreatedAt,
                    rtdbAdminGet("Foods/$foodCreateId/createdAt").trim().toLong(),
                )

                // 3. P3-01: Boundary ratings (null, 0, 5) + concurrent retry (4.5 vs 4.5000005)
                assertEquals(
                    AdminWriteResult.Success(nullFoodId),
                    saveFood(
                        baseFoodDraft.copy(createId = nullFoodId, ratingText = ""),
                        adminUid,
                        adminGen,
                    ),
                )
                assertEquals(
                    AdminWriteResult.Success(nullFoodId),
                    saveFood(
                        baseFoodDraft.copy(createId = nullFoodId, ratingText = ""),
                        adminUid,
                        adminGen,
                    ),
                )
                assertTrue(
                    saveFood(
                        baseFoodDraft.copy(createId = nullFoodId, ratingText = "0"),
                        adminUid,
                        adminGen,
                    )
                        is AdminWriteResult.Conflict
                )
                assertEquals(
                    AdminWriteResult.Success(zeroFoodId),
                    saveFood(
                        baseFoodDraft.copy(createId = zeroFoodId, ratingText = "0"),
                        adminUid,
                        adminGen,
                    ),
                )
                assertEquals(
                    AdminWriteResult.Success(zeroFoodId),
                    saveFood(
                        baseFoodDraft.copy(createId = zeroFoodId, ratingText = "0.0"),
                        adminUid,
                        adminGen,
                    ),
                )
                assertEquals(
                    AdminWriteResult.Success(fiveFoodId),
                    saveFood(
                        baseFoodDraft.copy(createId = fiveFoodId, ratingText = "5"),
                        adminUid,
                        adminGen,
                    ),
                )
                assertEquals(
                    AdminWriteResult.Success(fiveFoodId),
                    saveFood(
                        baseFoodDraft.copy(createId = fiveFoodId, ratingText = "5.0"),
                        adminUid,
                        adminGen,
                    ),
                )

                val r1 =
                    async(Dispatchers.IO) {
                        saveFood(
                            baseFoodDraft.copy(createId = raceFoodId, ratingText = "4.5"),
                            adminUid,
                            adminGen,
                        )
                    }
                val r2 =
                    async(Dispatchers.IO) {
                        saveFood(
                            baseFoodDraft.copy(createId = raceFoodId, ratingText = "4.5000005"),
                            adminUid,
                            adminGen,
                        )
                    }
                val raceResults = listOf(r1.await(), r2.await())
                assertEquals(1, raceResults.count { it is AdminWriteResult.Success })
                assertEquals(1, raceResults.count { it is AdminWriteResult.Conflict })
            } finally {
                viewModelStore.clear()
                keepers.forEach { it.cancel() }
                rtdbAdminRequest("Foods/$foodCreateId", null, "DELETE")
                rtdbAdminRequest("Foods/$raceFoodId", null, "DELETE")
                rtdbAdminRequest("Foods/$nullFoodId", null, "DELETE")
                rtdbAdminRequest("Foods/$zeroFoodId", null, "DELETE")
                rtdbAdminRequest("Foods/$fiveFoodId", null, "DELETE")
                rtdbAdminRequest("Category/$catCreateId", null, "DELETE")
                sessionManager.signOut()
                scope.cancel()
            }
        }
}
