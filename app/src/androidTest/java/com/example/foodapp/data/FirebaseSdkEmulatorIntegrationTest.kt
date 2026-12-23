package com.example.foodapp.data

import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.foodapp.BuildConfig
import com.example.foodapp.R
import com.example.foodapp.core.navigation.Screen
import com.example.foodapp.core.ui.StoreSettingsUiState
import com.example.foodapp.data.local.AppDatabase
import com.example.foodapp.data.mapper.SchemaMappingException
import com.example.foodapp.data.remote.dto.CategoryDto
import com.example.foodapp.data.remote.dto.FoodDto
import com.example.foodapp.data.remote.dto.StoreSettingsDto
import com.example.foodapp.data.repository.CartRepositoryImpl
import com.example.foodapp.data.repository.FoodRepositoryImpl
import com.example.foodapp.di.FirebaseModule
import com.example.foodapp.domain.model.CartOperationResult
import com.example.foodapp.domain.model.Category
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.Food
import com.example.foodapp.domain.model.FoodVerificationResult
import com.example.foodapp.domain.model.MenuFilters
import com.example.foodapp.domain.model.MenuSyncState
import com.example.foodapp.domain.model.StoreSettings
import com.example.foodapp.domain.model.UnverifiedReason
import com.example.foodapp.domain.usecase.CalculateCartEstimateUseCase
import com.example.foodapp.domain.usecase.CalculateCartTotalUseCase
import com.example.foodapp.domain.usecase.CartShippingEstimateStatus
import com.example.foodapp.domain.usecase.ObserveActiveGuestCartUseCase
import com.example.foodapp.feature.cart.CartContentState
import com.example.foodapp.feature.cart.CartLineAvailability
import com.example.foodapp.feature.cart.CartViewModel
import com.example.foodapp.feature.fooddetail.FoodDetailUiState
import com.example.foodapp.feature.fooddetail.FoodDetailViewModel
import com.example.foodapp.feature.home.HomeViewModel
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.FirebaseDatabase
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.util.UUID
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real Android Firebase SDK integration tests running against the local Firebase Realtime Database
 * Emulator.
 * - Read-only checks run against `demo-uilovefoodapp-default-rtdb`.
 * - Mutation checks (P2-01 fractional price `81234.75`, fractional StoreSettings fee, P3-01 scalar
 *   malformed nodes, P3-02 StoreSettings `false -> error -> false -> true`) run against a fresh,
 *   per-test isolated namespace `demo-uilovefoodapp-test-sdk-<id>-rtdb` on the local Emulator so
 *   parallel AVDs and development data are NEVER touched or raced.
 */
@RunWith(AndroidJUnit4::class)
class FirebaseSdkEmulatorIntegrationTest {

    @Test
    fun debugBuildConfig_targetsDedicatedEmulatorDemoNamespaceOnly() {
        assertTrue(
            "Debug build must target demo-uilovefoodapp-default-rtdb, got: ${BuildConfig.FIREBASE_DATABASE_URL}",
            BuildConfig.FIREBASE_DATABASE_URL.contains("demo-uilovefoodapp-default-rtdb"),
        )
        assertFalse(
            "Debug build must NEVER target production RTDB",
            BuildConfig.FIREBASE_DATABASE_URL.contains("foodapp-6ac14"),
        )
        assertTrue(BuildConfig.FIREBASE_EMULATOR_HOST.isNotBlank())
        assertTrue(BuildConfig.FIREBASE_EMULATOR_PORT in 1..65535)
    }

    @Test
    fun realFirebaseAndroidSdk_readsSeedFromEmulatorDeserializesBooleansAndOpensAll73Assets() =
        runBlocking {
            val database = FirebaseModule.provideFirebaseDatabase()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            try {
                val foodsSnapshot = readSingleSnapshot(database.getReference("Foods"))
                assertTrue("Expected /Foods node to exist on Emulator", foodsSnapshot.exists())
                val rawFoodDtos =
                    foodsSnapshot.children.associate { child ->
                        child.key.orEmpty() to child.getValue(FoodDto::class.java)
                    }
                assertEquals(64, rawFoodDtos.size)

                val activeFeaturedDto = rawFoodDtos["food_001"]
                assertNotNull(activeFeaturedDto)
                assertEquals(true, activeFeaturedDto?.isActive)
                assertEquals(true, activeFeaturedDto?.isAvailable)
                assertEquals(true, activeFeaturedDto?.isFeatured)
                assertEquals(89_000L, activeFeaturedDto?.priceVnd)

                val outOfStockDto = rawFoodDtos["food_014"]
                assertNotNull(outOfStockDto)
                assertEquals(true, outOfStockDto?.isActive)
                assertEquals(false, outOfStockDto?.isAvailable)
                assertEquals(false, outOfStockDto?.isFeatured)

                val hiddenDto = rawFoodDtos["food_027"]
                assertNotNull(hiddenDto)
                assertEquals(false, hiddenDto?.isActive)
                assertEquals(false, hiddenDto?.isAvailable)
                assertEquals(false, hiddenDto?.isFeatured)

                val categorySnapshot = readSingleSnapshot(database.getReference("Category"))
                val rawCategoryDtos =
                    categorySnapshot.children.mapNotNull { it.getValue(CategoryDto::class.java) }
                assertEquals(9, rawCategoryDtos.size)

                val settingsSnapshot = readSingleSnapshot(database.getReference("StoreSettings"))
                val rawSettingsDto = settingsSnapshot.getValue(StoreSettingsDto::class.java)
                assertNotNull(rawSettingsDto)
                assertEquals(true, rawSettingsDto?.isAcceptingOrders)
                assertEquals(15_000L, rawSettingsDto?.shippingFeeVnd)
                assertEquals(150_000L, rawSettingsDto?.freeShippingThresholdVnd)

                val repository = FoodRepositoryImpl(database, scope)
                val categories =
                    withTimeout(15_000L) {
                        repository.categoriesState
                            .filterIsInstance<DataStreamState.Success<List<Category>>>()
                            .first()
                            .data
                    }
                val foods =
                    withTimeout(15_000L) {
                        repository.foodsState
                            .filterIsInstance<DataStreamState.Success<List<Food>>>()
                            .first()
                            .data
                    }
                val settings =
                    withTimeout(15_000L) {
                        repository.storeSettingsState
                            .filterIsInstance<DataStreamState.Success<StoreSettings?>>()
                            .first()
                            .data
                    }

                assertEquals(9, categories.size)
                assertEquals(64, foods.size)
                assertNotNull(settings)

                val visible = MenuFilters.visibleFoods(foods, categories)
                val available = visible.filter { it.isAvailable }
                val outOfStock = visible.filter { !it.isAvailable }
                val hidden = foods.filter { !it.isActive }
                val featured = MenuFilters.featuredFoods(foods, categories)

                assertEquals(61, visible.size)
                assertEquals(56, available.size)
                assertEquals(5, outOfStock.size)
                assertEquals(3, hidden.size)
                assertEquals(12, featured.size)

                val assetManager = InstrumentationRegistry.getInstrumentation().targetContext.assets
                val allAssetPaths = (categories.map { it.imagePath } + foods.map { it.imagePath })
                assertEquals(73, allAssetPaths.size)

                var checkedSpecialSpace = false
                var checkedSpecialTildeN = false
                for (uri in allAssetPaths) {
                    assertTrue("Expected asset URI: $uri", uri.startsWith("file:///android_asset/"))
                    val encodedRel = uri.removePrefix("file:///android_asset/")
                    val decodedRel =
                        URLDecoder.decode(encodedRel.replace("+", "%2B"), Charsets.UTF_8.name())
                    if (decodedRel == "food/Meat Feast pizza.jpg") checkedSpecialSpace = true
                    if (decodedRel == "food/Spicy Jalapeño Burger.jpg") checkedSpecialTildeN = true
                    assetManager.open(decodedRel).use { stream ->
                        assertTrue("Asset file is empty: $decodedRel", stream.read() != -1)
                    }
                }
                assertTrue("Expected special-case asset Meat Feast pizza.jpg", checkedSpecialSpace)
                assertTrue(
                    "Expected special-char asset Spicy Jalapeño Burger.jpg",
                    checkedSpecialTildeN,
                )
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun unauthenticatedGuestWriteToMenu_isRejectedByEmulatorSecurityRules() = runBlocking {
        val database = FirebaseModule.provideFirebaseDatabase()
        val error =
            withTimeout(10_000L) {
                suspendCancellableCoroutine<DatabaseError?> { cont ->
                    database.getReference("Foods/food_001/priceVnd").setValue(1L) { dbError, _ ->
                        if (cont.isActive) cont.resume(dbError)
                    }
                }
            }
        assertNotNull("Expected Emulator Security Rules to reject unauthenticated write", error)
        assertEquals(DatabaseError.PERMISSION_DENIED, error?.code)
    }

    @Test
    fun p201_realFirebaseSdk_rejectsFractionalFoodPriceAndStoreSettingsFeeBlocksCartAndRecovers() =
        runBlocking {
            val testNs = createIsolatedTestNamespace("p201")
            val database = createIsolatedEmulatorDatabase(testNs)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val roomDb = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
            val cartRepo = CartRepositoryImpl(roomDb, roomDb.cartDao())
            val totalUseCase = CalculateCartTotalUseCase()
            val cartObserver = ObserveActiveGuestCartUseCase(cartRepo, totalUseCase, scope)

            try {
                // Seed clean minimal menu + StoreSettings into isolated test namespace
                emulatorAdminRequest(testNs, "/", "PUT", sampleIsolatedMenuJson())

                val repository =
                    FoodRepositoryImpl(
                        firebaseDatabase = database,
                        applicationScope = scope,
                        connectionController = FirebaseModule.provideFirebaseConnectionController(),
                    )
                val detailVm =
                    FoodDetailViewModel(
                        foodRepository = repository,
                        cartRepository = cartRepo,
                        observeActiveGuestCartUseCase = cartObserver,
                        savedStateHandle =
                            SavedStateHandle(mapOf(Screen.Detail.ARG_FOOD_ID to "food_001")),
                    )
                val cartVm =
                    CartViewModel(
                        cartRepository = cartRepo,
                        foodRepository = repository,
                        observeActiveGuestCartUseCase = cartObserver,
                        calculateCartEstimateUseCase = CalculateCartEstimateUseCase(totalUseCase),
                    )

                // Keep collectors active on real repository + ViewModel streams
                val detailJob = launch(Dispatchers.Default) { detailVm.foodDetailState.collect {} }
                val cartJob = launch(Dispatchers.Default) { cartVm.uiState.collect {} }
                val settingsJob =
                    launch(Dispatchers.Default) { repository.storeSettingsState.collect {} }

                try {
                    val initialDetail =
                        withTimeout(15_000L) {
                            detailVm.foodDetailState
                                .filterIsInstance<FoodDetailUiState.Success>()
                                .first()
                        }
                    withTimeout(15_000L) {
                        detailVm.menuSyncState.filterIsInstance<MenuSyncState.Verified>().first()
                        detailVm.storeSettingsState
                            .filterIsInstance<StoreSettingsUiState.Success>()
                            .first()
                        detailVm.isDraftSessionReady.first { it }
                    }
                    assertEquals(89_000L, initialDetail.food.priceVnd)
                    assertTrue(detailVm.canAddCurrentFoodToCart())

                    // Pre-populate Room cart with food_002 + food_001
                    val initialFoods = (repository.foodsState.value as DataStreamState.Success).data
                    val food001 = initialFoods.first { it.id == "food_001" }
                    val food002 = initialFoods.first { it.id == "food_002" }
                    val guest =
                        (cartRepo.getOrCreateActiveGuestOwner() as CartOperationResult.Success)
                            .value
                    assertTrue(cartRepo.addItem(guest, food002, 1) is CartOperationResult.Success)
                    assertTrue(cartRepo.addItem(guest, food001, 1) is CartOperationResult.Success)
                    val cartBeforeBadPrice = cartRepo.getCartSnapshot(guest)
                    assertEquals(2, cartBeforeBadPrice.size)

                    // Mutate food_001 priceVnd to 81234.75 on real RTDB Emulator
                    emulatorAdminRequest(testNs, "/Foods/food_001/priceVnd", "PUT", "81234.75")

                    // Confirm real Firebase Android SDK snapshot holds raw Double(81234.75)
                    val rawPriceSnap =
                        awaitMatchingSnapshot(
                            ref = database.getReference("Foods/food_001/priceVnd"),
                            timeoutMillis = 15_000L,
                        ) { snapshot ->
                            val raw = snapshot.value
                            raw is Double && raw == 81234.75
                        }
                    assertTrue(
                        "Expected raw Double without lossy cast, got ${rawPriceSnap.value?.javaClass?.name}=${rawPriceSnap.value}",
                        rawPriceSnap.value is Double,
                    )
                    assertEquals(81234.75, rawPriceSnap.value)

                    // Repository MUST skip food_001 (keep food_002) and record food_001 in
                    // invalidFoodIds; Detail becomes Unavailable; Cart marks food_001 InvalidData
                    val foodsAfterBad =
                        withTimeout(15_000L) {
                            repository.foodsState
                                .filterIsInstance<DataStreamState.Success<List<Food>>>()
                                .first { state -> state.data.none { it.id == "food_001" } }
                                .data
                        }
                    assertEquals(listOf("food_002"), foodsAfterBad.map { it.id })
                    assertTrue("food_001" in repository.invalidFoodIds.value)

                    withTimeout(15_000L) {
                        detailVm.foodDetailState
                            .filterIsInstance<FoodDetailUiState.Unavailable>()
                            .first()
                    }
                    assertNull(detailVm.currentOrderableFood())
                    assertFalse(detailVm.canAddCurrentFoodToCart())

                    val cartInvalidContent =
                        withTimeout(15_000L) {
                            cartVm.uiState
                                .first { state ->
                                    val c = state.contentState as? CartContentState.Content
                                    c != null &&
                                        c.items.any {
                                            it.foodId == "food_001" &&
                                                it.availability is CartLineAvailability.InvalidData
                                        }
                                }
                                .contentState as CartContentState.Content
                        }
                    assertEquals(
                        CartShippingEstimateStatus.UNVERIFIED_MENU_OR_ITEMS,
                        cartInvalidContent.estimate.shippingStatus,
                    )
                    assertNull(cartInvalidContent.estimate.estimatedTotalVnd)
                    assertEquals(cartBeforeBadPrice, cartRepo.getCartSnapshot(guest))

                    // Mutate StoreSettings/shippingFeeVnd to 15000.75 -> MUST emit Error
                    emulatorAdminRequest(testNs, "/StoreSettings/shippingFeeVnd", "PUT", "15000.75")
                    val settingsErr =
                        withTimeout(15_000L) {
                            repository.storeSettingsState
                                .filterIsInstance<DataStreamState.Error>()
                                .first()
                        }
                    assertTrue(settingsErr.cause is SchemaMappingException)

                    // Restore valid 89000 & 15000 -> live recovery on same listeners
                    emulatorAdminRequest(testNs, "/Foods/food_001/priceVnd", "PUT", "89000")
                    emulatorAdminRequest(testNs, "/StoreSettings/shippingFeeVnd", "PUT", "15000")

                    val recoveredDetail =
                        withTimeout(15_000L) {
                            detailVm.foodDetailState
                                .filterIsInstance<FoodDetailUiState.Success>()
                                .first()
                        }
                    assertEquals(89_000L, recoveredDetail.food.priceVnd)
                    val recoveredSettings =
                        withTimeout(15_000L) {
                            repository.storeSettingsState
                                .filterIsInstance<DataStreamState.Success<StoreSettings?>>()
                                .first { it.data?.shippingFeeVnd == 15_000L }
                                .data
                        }
                    assertEquals(15_000L, recoveredSettings?.shippingFeeVnd)

                    val orderable = detailVm.currentOrderableFood()
                    assertNotNull(orderable)
                    assertTrue(
                        cartRepo.addItem(guest, orderable!!, 2) is CartOperationResult.Success
                    )
                    val cartAfterRecover = cartRepo.getCartSnapshot(guest)
                    val addedFood001 = cartAfterRecover.first { it.foodId == "food_001" }
                    assertEquals(89_000L, addedFood001.unitPriceVnd)
                    assertEquals(3, addedFood001.quantity)
                    assertEquals(2, cartAfterRecover.size)
                } finally {
                    detailJob.cancel()
                    cartJob.cancel()
                    settingsJob.cancel()
                }
            } finally {
                roomDb.close()
                runCatching { emulatorAdminRequest(testNs, "/", "DELETE", null) }
                scope.cancel()
            }
        }

    @Test
    fun p301AndP302_realFirebaseSdk_malformedScalarNodesAndStoreSettingsTransitionsRecoverLive() =
        runBlocking {
            val testNs = createIsolatedTestNamespace("p301p302")
            val database = createIsolatedEmulatorDatabase(testNs)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

            val homeRoomDb =
                Room.inMemoryDatabaseBuilder(
                        InstrumentationRegistry.getInstrumentation().targetContext,
                        AppDatabase::class.java,
                    )
                    .build()
            val homeCartRepo = CartRepositoryImpl(homeRoomDb, homeRoomDb.cartDao())
            val homeCartObserver =
                ObserveActiveGuestCartUseCase(homeCartRepo, CalculateCartTotalUseCase(), scope)

            try {
                emulatorAdminRequest(
                    testNs,
                    "/",
                    "PUT",
                    sampleIsolatedMenuJson(isAcceptingOrders = false),
                )

                val repository = FoodRepositoryImpl(database, scope)
                val homeVm = HomeViewModel(repository, homeCartObserver)

                val catJob = launch(Dispatchers.Default) { repository.categoriesState.collect {} }
                val foodJob = launch(Dispatchers.Default) { repository.foodsState.collect {} }
                val settingsJob =
                    launch(Dispatchers.Default) { homeVm.storeSettingsState.collect {} }

                try {
                    // Initial valid paused state
                    val initialSettings =
                        withTimeout(15_000L) {
                            homeVm.storeSettingsState
                                .filterIsInstance<StoreSettingsUiState.Success>()
                                .first()
                        }
                    assertFalse(initialSettings.settings.isAcceptingOrders)

                    // P3-01: Delete /Foods -> Success(emptyList())
                    emulatorAdminRequest(testNs, "/Foods", "DELETE", null)
                    withTimeout(15_000L) {
                        repository.foodsState
                            .filterIsInstance<DataStreamState.Success<List<Food>>>()
                            .first { it.data.isEmpty() }
                    }

                    // P3-01: Put scalar string "invalid schema" at /Foods and boolean true at
                    // /Category -> SchemaMappingException Error
                    emulatorAdminRequest(testNs, "/Foods", "PUT", "\"invalid schema\"")
                    emulatorAdminRequest(testNs, "/Category", "PUT", "true")
                    val foodErr =
                        withTimeout(15_000L) {
                            repository.foodsState.filterIsInstance<DataStreamState.Error>().first()
                        }
                    val catErr =
                        withTimeout(15_000L) {
                            repository.categoriesState
                                .filterIsInstance<DataStreamState.Error>()
                                .first()
                        }
                    assertTrue(foodErr.cause is SchemaMappingException)
                    assertTrue(catErr.cause is SchemaMappingException)

                    // P3-01: Restore valid /Category and /Foods on same live listeners -> Success
                    emulatorAdminRequest(
                        testNs,
                        "/",
                        "PUT",
                        sampleIsolatedMenuJson(isAcceptingOrders = false),
                    )
                    withTimeout(15_000L) {
                        repository.foodsState
                            .filterIsInstance<DataStreamState.Success<List<Food>>>()
                            .first { it.data.size == 2 }
                    }
                    withTimeout(15_000L) {
                        repository.categoriesState
                            .filterIsInstance<DataStreamState.Success<List<Category>>>()
                            .first { it.data.size == 1 }
                    }

                    // P3-02: StoreSettings false -> shippingFeeVnd="oops" -> Error preserving stale
                    // paused while menu stays healthy
                    emulatorAdminRequest(testNs, "/StoreSettings/shippingFeeVnd", "PUT", "\"oops\"")
                    val settingsError =
                        withTimeout(15_000L) {
                            homeVm.storeSettingsState
                                .filterIsInstance<StoreSettingsUiState.Error>()
                                .first()
                        }
                    assertEquals(R.string.error_load_store_settings, settingsError.messageResId)
                    assertEquals(false, settingsError.lastKnownAcceptingOrders)
                    assertTrue(repository.foodsState.value is DataStreamState.Success)

                    // P3-02: Fix shippingFeeVnd=15000 (still paused false) -> recovers to
                    // Success(false)
                    emulatorAdminRequest(testNs, "/StoreSettings/shippingFeeVnd", "PUT", "15000")
                    val recoveredPaused =
                        withTimeout(15_000L) {
                            homeVm.storeSettingsState
                                .filterIsInstance<StoreSettingsUiState.Success>()
                                .first()
                        }
                    assertFalse(recoveredPaused.settings.isAcceptingOrders)

                    // P3-02: Reopen isAcceptingOrders=true -> transitions to Success(true)
                    emulatorAdminRequest(testNs, "/StoreSettings/isAcceptingOrders", "PUT", "true")
                    val recoveredOpen =
                        withTimeout(15_000L) {
                            homeVm.storeSettingsState
                                .filterIsInstance<StoreSettingsUiState.Success>()
                                .first { it.settings.isAcceptingOrders }
                        }
                    assertTrue(recoveredOpen.settings.isAcceptingOrders)
                } finally {
                    catJob.cancel()
                    foodJob.cancel()
                    settingsJob.cancel()
                }
            } finally {
                homeRoomDb.close()
                runCatching { emulatorAdminRequest(testNs, "/", "DELETE", null) }
                scope.cancel()
            }
        }

    @Test
    fun p201_realFirebaseSdk_controlledDisconnectRecoversOnSameRepoBlocksStaleOutOfStockAndVerifiesUnchangedReconnect() =
        runBlocking {
            val testNs = createIsolatedTestNamespace("p201rec")
            val database = createIsolatedEmulatorDatabase(testNs)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val roomDb = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
            val cartRepo = CartRepositoryImpl(roomDb, roomDb.cartDao())
            val totalUseCase = CalculateCartTotalUseCase()
            val cartObserver = ObserveActiveGuestCartUseCase(cartRepo, totalUseCase, scope)

            try {
                emulatorAdminRequest(testNs, "/", "PUT", sampleIsolatedMenuJson())

                val repository =
                    FoodRepositoryImpl(
                        firebaseDatabase = database,
                        applicationScope = scope,
                        connectionController = FirebaseModule.provideFirebaseConnectionController(),
                    )
                val detailVm =
                    FoodDetailViewModel(
                        foodRepository = repository,
                        cartRepository = cartRepo,
                        observeActiveGuestCartUseCase = cartObserver,
                        savedStateHandle =
                            SavedStateHandle(mapOf(Screen.Detail.ARG_FOOD_ID to "food_001")),
                    )

                val detailJob = launch(Dispatchers.Default) { detailVm.foodDetailState.collect {} }
                val syncJob = launch(Dispatchers.Default) { detailVm.menuSyncState.collect {} }
                val settingsJob =
                    launch(Dispatchers.Default) { detailVm.storeSettingsState.collect {} }

                try {
                    val initialVerified =
                        withTimeout(15_000L) {
                            detailVm.menuSyncState
                                .filterIsInstance<MenuSyncState.Verified>()
                                .first()
                        }
                    val initialDetail =
                        withTimeout(15_000L) {
                            detailVm.foodDetailState
                                .filterIsInstance<FoodDetailUiState.Success>()
                                .first()
                        }
                    withTimeout(15_000L) {
                        detailVm.storeSettingsState
                            .filterIsInstance<StoreSettingsUiState.Success>()
                            .first()
                        detailVm.isDraftSessionReady.first { it }
                    }
                    assertEquals(89_000L, initialDetail.food.priceVnd)
                    assertTrue(detailVm.canAddCurrentFoodToCart())

                    // 1. Controlled disconnect AFTER conn_0 handshake poisoned cachedHost
                    repository.onAppBackgrounded()
                    database.goOffline()

                    val unverifiedState =
                        withTimeout(15_000L) {
                            detailVm.menuSyncState
                                .filterIsInstance<MenuSyncState.Unverified>()
                                .first()
                        }
                    assertEquals(UnverifiedReason.DISCONNECTED, unverifiedState.reason)
                    assertTrue(detailVm.foodDetailState.value is FoodDetailUiState.Success)
                    assertFalse(detailVm.canAddCurrentFoodToCart())
                    assertNull(detailVm.currentOrderableFood())

                    // Mutate server Foods/food_001/isAvailable = false while offline
                    emulatorAdminRequest(testNs, "/Foods/food_001/isAvailable", "PUT", "false")

                    assertEquals(
                        FoodVerificationResult.Unverified(UnverifiedReason.DISCONNECTED),
                        repository.verifyOrderableFoodForCart("food_001"),
                    )
                    assertNull(cartRepo.getActiveGuestOwner())

                    // 2. Foreground recovery on the SAME FirebaseDatabase & Repository
                    repository.onAppForegrounded()

                    val recoveredAfterOos =
                        withTimeout(15_000L) {
                            detailVm.menuSyncState
                                .filterIsInstance<MenuSyncState.Verified>()
                                .first { it.syncGeneration > initialVerified.syncGeneration }
                        }
                    val detailOos =
                        withTimeout(15_000L) {
                            detailVm.foodDetailState
                                .filterIsInstance<FoodDetailUiState.Success>()
                                .first { !it.food.isAvailable }
                        }
                    assertFalse(detailOos.food.isAvailable)
                    assertFalse(detailVm.canAddCurrentFoodToCart())
                    assertTrue(
                        repository.verifyOrderableFoodForCart("food_001")
                            is FoodVerificationResult.OutOfStock
                    )
                    assertNull(cartRepo.getActiveGuestOwner())

                    // 3. Reconnect with NO data change
                    emulatorAdminRequest(testNs, "/Foods/food_001/isAvailable", "PUT", "true")
                    withTimeout(15_000L) {
                        detailVm.foodDetailState
                            .filterIsInstance<FoodDetailUiState.Success>()
                            .first { it.food.isAvailable }
                    }
                    val beforeNoChangeGen =
                        (detailVm.menuSyncState.value as MenuSyncState.Verified).syncGeneration

                    repository.onAppBackgrounded()
                    database.goOffline()
                    withTimeout(15_000L) {
                        detailVm.menuSyncState.filterIsInstance<MenuSyncState.Unverified>().first()
                    }
                    repository.onAppForegrounded()
                    val verifiedUnchanged =
                        withTimeout(15_000L) {
                            detailVm.menuSyncState
                                .filterIsInstance<MenuSyncState.Verified>()
                                .first { it.syncGeneration > beforeNoChangeGen }
                        }
                    assertTrue(verifiedUnchanged.syncGeneration > recoveredAfterOos.syncGeneration)

                    // 4. Fresh live verify succeeds and writes food_001 into Room exactly once
                    val verifiedOrderable = repository.verifyOrderableFoodForCart("food_001")
                    assertTrue(verifiedOrderable is FoodVerificationResult.Orderable)
                    val guest =
                        (cartRepo.getOrCreateActiveGuestOwner() as CartOperationResult.Success)
                            .value
                    assertTrue(
                        cartRepo.addItem(
                            owner = guest,
                            food = (verifiedOrderable as FoodVerificationResult.Orderable).food,
                            quantity = 2,
                        ) is CartOperationResult.Success
                    )
                    val cartItems = cartRepo.getCartSnapshot(guest)
                    assertEquals(1, cartItems.size)
                    assertEquals("food_001", cartItems[0].foodId)
                    assertEquals(89_000L, cartItems[0].unitPriceVnd)
                    assertEquals(2, cartItems[0].quantity)
                } finally {
                    detailJob.cancel()
                    syncJob.cancel()
                    settingsJob.cancel()
                }
            } finally {
                roomDb.close()
                runCatching { emulatorAdminRequest(testNs, "/", "DELETE", null) }
                scope.cancel()
            }
        }

    @Test
    fun p301_realFirebaseSdk_dualCategoryAndFoodsError_singleRetryWhileInvalidRecoversInAllOrdersAndSurvivesPast11Seconds() =
        runBlocking {
            val testNs = createIsolatedTestNamespace("p301retry")
            val database = createIsolatedEmulatorDatabase(testNs)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

            try {
                emulatorAdminRequest(testNs, "/", "PUT", sampleIsolatedMenuJson())

                val repository =
                    FoodRepositoryImpl(
                        firebaseDatabase = database,
                        applicationScope = scope,
                        stopTimeoutMillis = 5_000L,
                        initialConnectTimeoutMillis = 10_000L,
                        connectionController =
                            com.example.foodapp.di.FirebaseModule
                                .provideFirebaseConnectionController(),
                        observeConnectionStatus = true,
                    )

                val retryRoomDb =
                    Room.inMemoryDatabaseBuilder(
                            InstrumentationRegistry.getInstrumentation().targetContext,
                            AppDatabase::class.java,
                        )
                        .build()
                val retryCartRepo = CartRepositoryImpl(retryRoomDb, retryRoomDb.cartDao())
                val retryCartObserver =
                    ObserveActiveGuestCartUseCase(retryCartRepo, CalculateCartTotalUseCase(), scope)
                val detailVm =
                    FoodDetailViewModel(
                        foodRepository = repository,
                        cartRepository = retryCartRepo,
                        observeActiveGuestCartUseCase = retryCartObserver,
                        savedStateHandle =
                            SavedStateHandle(mapOf(Screen.Detail.ARG_FOOD_ID to "food_001")),
                    )

                val detailJob = scope.launch { detailVm.foodDetailState.collect {} }
                val syncJob = scope.launch { detailVm.menuSyncState.collect {} }
                try {
                    val initialDetail =
                        withTimeout(15_000L) {
                            detailVm.foodDetailState
                                .filterIsInstance<FoodDetailUiState.Success>()
                                .first()
                        }
                    val initialVerified =
                        withTimeout(15_000L) {
                            detailVm.menuSyncState
                                .filterIsInstance<MenuSyncState.Verified>()
                                .first()
                        }
                    withTimeout(15_000L) {
                        detailVm.storeSettingsState
                            .filterIsInstance<StoreSettingsUiState.Success>()
                            .first()
                        detailVm.isDraftSessionReady.first { it }
                    }
                    assertEquals("food_001", initialDetail.food.id)
                    detailVm.incrementQuantity() // qty = 2
                    assertEquals(2, detailVm.quantity.value)

                    // 1. Atomic PATCH corrupting BOTH Category=false and Foods="invalid schema"
                    emulatorAdminRequest(
                        testNs,
                        "/",
                        "PATCH",
                        """{"Category":false,"Foods":"invalid schema"}""",
                    )
                    withTimeout(15_000L) {
                        detailVm.foodDetailState.filterIsInstance<FoodDetailUiState.Error>().first()
                    }
                    withTimeout(15_000L) {
                        repository.categoriesState.filterIsInstance<DataStreamState.Error>().first()
                    }
                    withTimeout(15_000L) {
                        repository.foodsState.filterIsInstance<DataStreamState.Error>().first()
                    }
                    assertFalse(detailVm.canAddCurrentFoodToCart())

                    // 2. Tap Retry EXACTLY ONCE while data on RTDB is STILL invalid!
                    // Observe the actual retry Loading transition BEFORE calling retryFoodDetail()
                    // so we wait for the post-retry Error settlement rather than matching the
                    // pre-retry cached Error immediately and racing PUT /Category against Loading.
                    val retryStarted = kotlinx.coroutines.CompletableDeferred<Unit>()
                    val retryWatcher =
                        launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                            repository.foodsState.collect { state ->
                                if (state is DataStreamState.Loading) {
                                    retryStarted.complete(Unit)
                                }
                            }
                        }
                    detailVm.retryFoodDetail()
                    withTimeout(15_000L) { retryStarted.await() }
                    retryWatcher.cancel()
                    withTimeout(15_000L) {
                        repository.categoriesState.filterIsInstance<DataStreamState.Error>().first()
                        repository.foodsState.filterIsInstance<DataStreamState.Error>().first()
                        detailVm.foodDetailState.filterIsInstance<FoodDetailUiState.Error>().first()
                    }
                    assertTrue(detailVm.foodDetailState.value is FoodDetailUiState.Error)

                    // 3. Restore Category first, then Foods (NO second retry!) -> must recover &
                    //    survive past 11,000ms (> 10,000ms timeout!) without any late /Foods
                    // timeout!
                    emulatorAdminRequest(
                        testNs,
                        "/Category",
                        "PUT",
                        """{"cat_001":{"id":"cat_001","name":"Pizza","imagePath":"file:///android_asset/category/cat1.png"}}""",
                    )
                    withTimeout(15_000L) {
                        repository.categoriesState
                            .filterIsInstance<DataStreamState.Success<*>>()
                            .first()
                    }
                    assertTrue(detailVm.foodDetailState.value is FoodDetailUiState.Error)
                    assertFalse(detailVm.canAddCurrentFoodToCart())

                    emulatorAdminRequest(
                        testNs,
                        "/Foods",
                        "PUT",
                        """{"food_001":{"id":"food_001","categoryId":"cat_001","name":"Pizza phô mai Margherita","description":"Đế bánh mỏng giòn phủ phô mai mozzarella.","priceVnd":89000,"imagePath":"file:///android_asset/food/margherita.jpg","rating":4.5,"preparationTimeMinutes":15,"calories":550,"isActive":true,"isAvailable":true,"isFeatured":true,"createdAt":1794704400000,"updatedAt":1797159600000}}""",
                    )
                    val recoveredDetail =
                        withTimeout(15_000L) {
                            detailVm.foodDetailState
                                .filterIsInstance<FoodDetailUiState.Success>()
                                .first()
                        }
                    val recoveredVerified =
                        withTimeout(15_000L) {
                            detailVm.menuSyncState
                                .filterIsInstance<MenuSyncState.Verified>()
                                .first { it.syncGeneration > initialVerified.syncGeneration }
                        }
                    assertEquals("food_001", recoveredDetail.food.id)
                    assertEquals(2, detailVm.quantity.value)

                    // Wait past the 10,000ms initialConnectTimeoutMillis mark (11,200ms) -> MUST
                    // stay
                    // Success & Verified with ZERO late /Foods timeout!
                    kotlinx.coroutines.delay(11_200L)
                    assertTrue(detailVm.foodDetailState.value is FoodDetailUiState.Success)
                    assertEquals(recoveredVerified, detailVm.menuSyncState.value)
                    assertTrue(detailVm.canAddCurrentFoodToCart())

                    // 4. Also verify Foods-first recovery order after single retry while invalid
                    emulatorAdminRequest(
                        testNs,
                        "/",
                        "PATCH",
                        """{"Category":false,"Foods":"invalid schema"}""",
                    )
                    withTimeout(15_000L) {
                        detailVm.foodDetailState.filterIsInstance<FoodDetailUiState.Error>().first()
                    }
                    detailVm.retryFoodDetail()
                    kotlinx.coroutines.delay(400L)

                    emulatorAdminRequest(
                        testNs,
                        "/Foods",
                        "PUT",
                        """{"food_001":{"id":"food_001","categoryId":"cat_001","name":"Pizza phô mai Margherita","description":"Đế bánh mỏng giòn phủ phô mai mozzarella.","priceVnd":89000,"imagePath":"file:///android_asset/food/margherita.jpg","rating":4.5,"preparationTimeMinutes":15,"calories":550,"isActive":true,"isAvailable":true,"isFeatured":true,"createdAt":1794704400000,"updatedAt":1797159600000}}""",
                    )
                    withTimeout(15_000L) {
                        repository.foodsState.filterIsInstance<DataStreamState.Success<*>>().first()
                    }
                    assertTrue(detailVm.foodDetailState.value is FoodDetailUiState.Error)

                    emulatorAdminRequest(
                        testNs,
                        "/Category",
                        "PUT",
                        """{"cat_001":{"id":"cat_001","name":"Pizza","imagePath":"file:///android_asset/category/cat1.png"}}""",
                    )
                    withTimeout(15_000L) {
                        detailVm.foodDetailState
                            .filterIsInstance<FoodDetailUiState.Success>()
                            .first()
                    }
                    val verifiedFoodsFirst =
                        withTimeout(15_000L) {
                            detailVm.menuSyncState
                                .filterIsInstance<MenuSyncState.Verified>()
                                .first { it.syncGeneration > recoveredVerified.syncGeneration }
                        }
                    assertEquals(2, detailVm.quantity.value)
                    assertTrue(verifiedFoodsFirst.syncGeneration > recoveredVerified.syncGeneration)
                } finally {
                    detailJob.cancel()
                    syncJob.cancel()
                    retryRoomDb.close()
                }
            } finally {
                runCatching { emulatorAdminRequest(testNs, "/", "DELETE", null) }
                scope.cancel()
            }
        }

    @Test
    fun tc06_08_realFirebaseSdk_cartReconcilesPriceChangeOosHiddenPausedAndFeeChangesLive() =
        runBlocking {
            val testNs = createIsolatedTestNamespace("tc0608cart")
            val database = createIsolatedEmulatorDatabase(testNs)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val roomDb = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
            val cartRepo = CartRepositoryImpl(roomDb, roomDb.cartDao())
            val totalUseCase = CalculateCartTotalUseCase()
            val cartObserver = ObserveActiveGuestCartUseCase(cartRepo, totalUseCase, scope)

            try {
                emulatorAdminRequest(testNs, "/", "PUT", sampleIsolatedMenuJson())
                val repository =
                    FoodRepositoryImpl(
                        firebaseDatabase = database,
                        applicationScope = scope,
                        connectionController = FirebaseModule.provideFirebaseConnectionController(),
                    )
                val cartVm =
                    CartViewModel(
                        cartRepository = cartRepo,
                        foodRepository = repository,
                        observeActiveGuestCartUseCase = cartObserver,
                        calculateCartEstimateUseCase = CalculateCartEstimateUseCase(totalUseCase),
                    )
                val cartJob = launch(Dispatchers.Default) { cartVm.uiState.collect {} }
                try {
                    val foods =
                        withTimeout(15_000L) {
                            repository.foodsState
                                .filterIsInstance<DataStreamState.Success<List<Food>>>()
                                .first()
                                .data
                        }
                    val pizza = foods.first { it.id == "food_001" }
                    val guest =
                        (cartRepo.getOrCreateActiveGuestOwner() as CartOperationResult.Success)
                            .value
                    val addedLine =
                        (cartRepo.addItem(guest, pizza, 1, "Ít cay") as CartOperationResult.Success)
                            .value

                    val initialContent =
                        withTimeout(15_000L) {
                            cartVm.uiState
                                .first {
                                    val c = it.contentState as? CartContentState.Content
                                    c != null &&
                                        c.estimate.shippingStatus ==
                                            CartShippingEstimateStatus.VERIFIED
                                }
                                .contentState as CartContentState.Content
                        }
                    assertEquals(15_000L, initialContent.estimate.shippingFeeVnd)
                    assertEquals(104_000L, initialContent.estimate.estimatedTotalVnd)

                    // 1. Live shipping fee change (15k -> 20k) reflected immediately
                    emulatorAdminRequest(testNs, "/StoreSettings/shippingFeeVnd", "PUT", "20000")
                    val feeUpdated =
                        withTimeout(15_000L) {
                            cartVm.uiState
                                .first {
                                    (it.contentState as? CartContentState.Content)
                                        ?.estimate
                                        ?.shippingFeeVnd == 20_000L
                                }
                                .contentState as CartContentState.Content
                        }
                    assertEquals(109_000L, feeUpdated.estimate.estimatedTotalVnd)

                    // 2. Live price change (89k -> 95k) -> Room stays 89k, UI shows old vs new
                    emulatorAdminRequest(testNs, "/Foods/food_001/priceVnd", "PUT", "95000")
                    val priceChangedContent =
                        withTimeout(15_000L) {
                            cartVm.uiState
                                .first {
                                    val c = it.contentState as? CartContentState.Content
                                    c != null &&
                                        c.items.single().availability is
                                            CartLineAvailability.PriceChanged
                                }
                                .contentState as CartContentState.Content
                        }
                    assertTrue(priceChangedContent.estimate.hasPriceDifference)
                    assertEquals(89_000L, priceChangedContent.estimate.savedSubtotalVnd)
                    assertEquals(95_000L, priceChangedContent.estimate.liveSubtotalVnd)
                    assertFalse(priceChangedContent.items.single().canIncrement)

                    // User explicitly updates price -> Room updates in place preserving id/qty/note
                    cartVm.confirmUpdateItemPrice(addedLine.id)
                    withTimeout(15_000L) {
                        cartVm.uiState.first {
                            val c = it.contentState as? CartContentState.Content
                            c != null &&
                                c.items.single().storedUnitPriceVnd == 95_000L &&
                                c.items.single().availability is CartLineAvailability.Available
                        }
                    }
                    val roomLineAfterPrice = cartRepo.getCartSnapshot(guest).single()
                    assertEquals(addedLine.id, roomLineAfterPrice.id)
                    assertEquals(guest, roomLineAfterPrice.owner)
                    assertEquals(1, roomLineAfterPrice.quantity)
                    assertEquals("Ít cay", roomLineAfterPrice.note)
                    assertEquals(95_000L, roomLineAfterPrice.unitPriceVnd)

                    // 3. Out-of-stock -> Hidden -> Store paused -> Full recovery
                    emulatorAdminRequest(testNs, "/Foods/food_001/isAvailable", "PUT", "false")
                    withTimeout(15_000L) {
                        cartVm.uiState.first {
                            (it.contentState as? CartContentState.Content)
                                ?.items
                                ?.single()
                                ?.availability is CartLineAvailability.OutOfStock
                        }
                    }

                    emulatorAdminRequest(testNs, "/Foods/food_001/isActive", "PUT", "false")
                    withTimeout(15_000L) {
                        cartVm.uiState.first {
                            (it.contentState as? CartContentState.Content)
                                ?.items
                                ?.single()
                                ?.availability is CartLineAvailability.HiddenOrDeleted
                        }
                    }

                    emulatorAdminRequest(testNs, "/StoreSettings/isAcceptingOrders", "PUT", "false")
                    withTimeout(15_000L) { cartVm.uiState.first { it.isStorePaused } }

                    // Restore live -> Cart recovers cleanly with Room line intact
                    emulatorAdminRequest(testNs, "/Foods/food_001/isActive", "PUT", "true")
                    emulatorAdminRequest(testNs, "/Foods/food_001/isAvailable", "PUT", "true")
                    emulatorAdminRequest(testNs, "/StoreSettings/isAcceptingOrders", "PUT", "true")
                    val recovered =
                        withTimeout(15_000L) {
                            cartVm.uiState.first { state ->
                                val c = state.contentState as? CartContentState.Content
                                val isOpen = !state.isStorePaused
                                isOpen &&
                                    c != null &&
                                    c.items.single().availability is CartLineAvailability.Available
                            }
                        }
                    val recoveredContent = recovered.contentState as CartContentState.Content
                    assertEquals(115_000L, recoveredContent.estimate.estimatedTotalVnd)
                } finally {
                    cartJob.cancel()
                }
            } finally {
                roomDb.close()
                runCatching { emulatorAdminRequest(testNs, "/", "DELETE", null) }
                scope.cancel()
            }
        }

    @Test
    fun task413_p202_realFirebaseSdk_backgroundReconnectBeforeVerify_abortsStaleAddAndAllowsFreshRetry() =
        runBlocking {
            val testNs = createIsolatedTestNamespace("p202preverify")
            val database = createIsolatedEmulatorDatabase(testNs)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val roomDb = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
            val cartRepo = CartRepositoryImpl(roomDb, roomDb.cartDao())
            val totalUseCase = CalculateCartTotalUseCase()
            val cartObserver = ObserveActiveGuestCartUseCase(cartRepo, totalUseCase, scope)

            try {
                emulatorAdminRequest(testNs, "/", "PUT", sampleIsolatedMenuJson())
                val repository =
                    FoodRepositoryImpl(
                        firebaseDatabase = database,
                        applicationScope = scope,
                        connectionController = FirebaseModule.provideFirebaseConnectionController(),
                    )
                val foods =
                    withTimeout(15_000L) {
                        repository.foodsState
                            .filterIsInstance<DataStreamState.Success<List<Food>>>()
                            .first()
                            .data
                    }
                val pizza = foods.first { it.id == "food_001" }
                val guest =
                    (cartRepo.getOrCreateActiveGuestOwner() as CartOperationResult.Success).value
                assertTrue(
                    cartRepo.addItem(guest, pizza, 1, "Ít cay") is CartOperationResult.Success
                )

                var gateEnabled = false
                val ownerReadStarted = kotlinx.coroutines.CompletableDeferred<Unit>()
                val allowOwnerReadResume = kotlinx.coroutines.CompletableDeferred<Unit>()
                val gatedCartRepo =
                    object : com.example.foodapp.domain.repository.CartRepository by cartRepo {
                        override suspend fun getActiveGuestOwner():
                            com.example.foodapp.domain.model.CartOwner.Guest? {
                            if (gateEnabled) {
                                ownerReadStarted.complete(Unit)
                                allowOwnerReadResume.await()
                            }
                            return cartRepo.getActiveGuestOwner()
                        }
                    }

                val detailVm =
                    FoodDetailViewModel(
                        foodRepository = repository,
                        cartRepository = gatedCartRepo,
                        observeActiveGuestCartUseCase = cartObserver,
                        savedStateHandle =
                            SavedStateHandle(mapOf(Screen.Detail.ARG_FOOD_ID to pizza.id)),
                    )
                val foodJob = scope.launch { detailVm.foodDetailState.collect {} }
                val syncJob = scope.launch { detailVm.menuSyncState.collect {} }
                try {
                    withTimeout(15_000L) {
                        detailVm.foodDetailState.first { it is FoodDetailUiState.Success }
                        detailVm.menuSyncState.first { it is MenuSyncState.Verified }
                        detailVm.isDraftSessionReady.first { it }
                    }
                    val epochBeforeTap = repository.verificationEpoch
                    gateEnabled = true
                    kotlinx.coroutines.withContext(Dispatchers.Main) {
                        assertTrue(detailVm.canAddCurrentFoodToCart())
                        detailVm.updateNote("PRE_VERIFY")
                        detailVm.requestAddToCart()
                    }
                    withTimeout(5_000L) { ownerReadStarted.await() }

                    // Full background -> goOffline -> Unverified -> goOnline -> foreground ->
                    // Verified
                    repository.onAppBackgrounded()
                    database.goOffline()
                    withTimeout(10_000L) {
                        repository.menuSyncState.first { it is MenuSyncState.Unverified }
                    }
                    database.goOnline()
                    repository.onAppForegrounded()
                    withTimeout(15_000L) {
                        repository.menuSyncState.first { it is MenuSyncState.Verified }
                    }
                    assertTrue(repository.verificationEpoch > epochBeforeTap)

                    // Unblock stale pre-verify request -> MUST abort with zero Room write!
                    allowOwnerReadResume.complete(Unit)
                    withTimeout(15_000L) { detailVm.isVerifyingAddToCart.first { !it } }
                    assertEquals(listOf("Ít cay"), cartRepo.getCartSnapshot(guest).map { it.note })

                    // Fresh explicit retry by user succeeds cleanly ONCE!
                    gateEnabled = false
                    kotlinx.coroutines.withContext(Dispatchers.Main) {
                        detailVm.updateNote("FRESH_AFTER_RECONNECT")
                        detailVm.requestAddToCart()
                    }
                    withTimeout(15_000L) { detailVm.isVerifyingAddToCart.first { !it } }
                    assertEquals(
                        listOf("Ít cay", "FRESH_AFTER_RECONNECT"),
                        cartRepo.getCartSnapshot(guest).map { it.note },
                    )
                } finally {
                    foodJob.cancel()
                    syncJob.cancel()
                }
            } finally {
                roomDb.close()
                runCatching { emulatorAdminRequest(testNs, "/", "DELETE", null) }
                scope.cancel()
            }
        }

    private fun createIsolatedTestNamespace(tag: String): String =
        "demo-uilovefoodapp-test-$tag-${UUID.randomUUID().toString().replace("-", "").take(8)}-rtdb"

    private fun createIsolatedEmulatorDatabase(testNs: String): FirebaseDatabase {
        val host = BuildConfig.FIREBASE_EMULATOR_HOST
        val port = BuildConfig.FIREBASE_EMULATOR_PORT
        assertTrue(
            "Isolated SDK test must only target local emulator host, got $host",
            host == "10.0.2.2" || host == "127.0.0.1" || host == "localhost",
        )
        return FirebaseDatabase.getInstance("https://$testNs.firebaseio.com").apply {
            useEmulator(host, port)
            FirebaseModule.DebugEmulatorFirebaseConnectionController.installEmulatorCachedHostGuard(
                this
            )
            FirebaseModule.DebugEmulatorFirebaseConnectionController.installEmulatorCachedHostGuard(
                this
            )
        }
    }

    private fun emulatorAdminRequest(
        testNs: String,
        nodePath: String,
        method: String,
        jsonBody: String?,
    ): Int {
        assertTrue(
            "Refusing admin write outside isolated test namespace: $testNs",
            testNs.startsWith("demo-uilovefoodapp-test-"),
        )
        val host = BuildConfig.FIREBASE_EMULATOR_HOST
        val port = BuildConfig.FIREBASE_EMULATOR_PORT
        assertTrue(
            "Refusing admin write to non-local host: $host",
            host == "10.0.2.2" || host == "127.0.0.1" || host == "localhost",
        )
        val url = URL("http://$host:$port$nodePath.json?ns=$testNs")
        val conn =
            (url.openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = 5_000
                readTimeout = 5_000
                instanceFollowRedirects = false
                setRequestProperty("Authorization", "Bearer owner")
                if (jsonBody != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
            }
        return try {
            if (jsonBody != null) {
                conn.outputStream.use { it.write(jsonBody.toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            assertTrue("Emulator REST $method $nodePath failed with HTTP $code", code in 200..299)
            code
        } finally {
            conn.disconnect()
        }
    }

    private fun sampleIsolatedMenuJson(isAcceptingOrders: Boolean = true): String =
        """
        {
          "Category": {
            "cat_001": {
              "id": "cat_001",
              "name": "Pizza",
              "imagePath": "file:///android_asset/category/cat1.png"
            }
          },
          "Foods": {
            "food_001": {
              "id": "food_001",
              "categoryId": "cat_001",
              "name": "Pizza phô mai Margherita",
              "description": "Đế bánh mỏng giòn phủ phô mai mozzarella.",
              "priceVnd": 89000,
              "imagePath": "file:///android_asset/food/margherita.jpg",
              "rating": 4.5,
              "preparationTimeMinutes": 15,
              "calories": 550,
              "isActive": true,
              "isAvailable": true,
              "isFeatured": true,
              "createdAt": 1794704400000,
              "updatedAt": 1797159600000
            },
            "food_002": {
              "id": "food_002",
              "categoryId": "cat_001",
              "name": "Pizza xúc xích Pepperoni",
              "description": "Xúc xích pepperoni cay nhẹ cùng phô mai béo ngậy.",
              "priceVnd": 99000,
              "imagePath": "file:///android_asset/food/pepperoni.jpg",
              "rating": 4.7,
              "preparationTimeMinutes": 15,
              "calories": 620,
              "isActive": true,
              "isAvailable": true,
              "isFeatured": true,
              "createdAt": 1794704400000,
              "updatedAt": 1797159600000
            }
          },
          "StoreSettings": {
            "storeName": "Love Food Kitchen",
            "address": "125 Nguyễn Thị Minh Khai, Quận 1",
            "phone": "0901234567",
            "isAcceptingOrders": $isAcceptingOrders,
            "openingTime": "08:00",
            "closingTime": "22:00",
            "timezone": "Asia/Ho_Chi_Minh",
            "shippingFeeVnd": 15000,
            "freeShippingThresholdVnd": 150000,
            "minimumOrderVnd": 30000,
            "estimatedPreparationMinutes": 20,
            "updatedAt": 1797210000000
          }
        }
        """
            .trimIndent()

    // Single-read and conditional snapshot await helpers live in SnapshotAwaitHelper.kt.
}
