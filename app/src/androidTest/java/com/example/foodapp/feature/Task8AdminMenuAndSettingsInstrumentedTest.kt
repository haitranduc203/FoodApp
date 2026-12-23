package com.example.foodapp.feature

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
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
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
                val createdFood =
                    withTimeout(15_000L) {
                        foodRepo.foodsState
                            .first { state ->
                                state is DataStreamState.Success &&
                                    state.data.any { it.id == foodId && it.priceVnd == 65_000L }
                            }
                            .let {
                                (it as DataStreamState.Success).data.first { f -> f.id == foodId }
                            }
                    }
                assertTrue(
                    createdFood.isActive && createdFood.isAvailable && createdFood.isFeatured
                )
                assertTrue("createdAt must be server-populated", createdFood.createdAt > 0L)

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

                // Customer adds foodId (72k) and places COD order (shippingFee=20k, total=92k)
                val latestFood =
                    withTimeout(15_000L) {
                        foodRepo.foodsState
                            .first { state ->
                                state is DataStreamState.Success &&
                                    state.data.any { it.id == foodId && it.isAvailable }
                            }
                            .let {
                                (it as DataStreamState.Success).data.first { f -> f.id == foodId }
                            }
                    }
                cartRepo.addItem(
                    owner = CartOwner.Account(custUid),
                    food = latestFood,
                    quantity = 1,
                    note = "Không hành",
                )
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
}
