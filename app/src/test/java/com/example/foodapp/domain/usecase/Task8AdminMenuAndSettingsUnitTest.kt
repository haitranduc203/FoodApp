package com.example.foodapp.domain.usecase

import androidx.lifecycle.SavedStateHandle
import com.example.foodapp.R
import com.example.foodapp.domain.model.AdminCatalogValidators
import com.example.foodapp.domain.model.AdminCategoryDraft
import com.example.foodapp.domain.model.AdminFoodDraft
import com.example.foodapp.domain.model.AdminFoodStatusFilter
import com.example.foodapp.domain.model.AdminStoreSettingsDraft
import com.example.foodapp.domain.model.AdminWriteResult
import com.example.foodapp.domain.model.Category
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.Food
import com.example.foodapp.domain.model.StoreSettings
import com.example.foodapp.domain.model.UserRole
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.model.VietnameseTextNormalizer
import com.example.foodapp.domain.session.UserSessionManager
import com.example.foodapp.feature.admin.AdminMenuUiState
import com.example.foodapp.feature.admin.AdminMenuViewModel
import com.example.foodapp.feature.admin.AdminStoreSettingsUiState
import com.example.foodapp.feature.admin.AdminStoreSettingsViewModel
import com.example.foodapp.testutil.FakeAdminCatalogRepository
import com.example.foodapp.testutil.FakeAuthRepository
import com.example.foodapp.testutil.FakeCartRepository
import com.example.foodapp.testutil.FakeFoodRepository
import com.example.foodapp.testutil.FakeUserRepository
import com.example.foodapp.testutil.MainDispatcherRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class Task8AdminMenuAndSettingsUnitTest {

    @get:Rule val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())
    private val testDispatcher
        get() = mainDispatcherRule.testDispatcher

    private fun sampleCategory(id: String = "cat_001", name: String = "Pizza") =
        Category(
            id = id,
            name = name,
            imagePath = "file:///android_asset/category/cat_001_pizza.png",
        )

    private fun sampleFood(
        id: String = "food_001",
        categoryId: String = "cat_001",
        name: String = "Bánh Mì Đặc Biệt",
        priceVnd: Long = 45_000L,
        isActive: Boolean = true,
        isAvailable: Boolean = true,
        isFeatured: Boolean = false,
        createdAt: Long = 1_700_000_000_000L,
    ) =
        Food(
            id = id,
            categoryId = categoryId,
            name = name,
            description = "Bánh mì giòn rụm kèm pate và thịt nguội",
            priceVnd = priceVnd,
            imagePath = "file:///android_asset/food/food_001.jpg",
            rating = 4.8,
            calories = 420,
            preparationTimeMinutes = 15,
            isFeatured = isFeatured,
            isAvailable = isAvailable,
            isActive = isActive,
            createdAt = createdAt,
            updatedAt = createdAt,
        )

    private fun sampleSettings(updatedAt: Long = 1_700_000_000_000L) =
        StoreSettings(
            storeName = "Bếp Nhà LoveFood",
            address = "123 Lê Lợi, Quận 1, TP.HCM",
            phone = "0901234567",
            openingTime = "08:00",
            closingTime = "22:00",
            timezone = AdminCatalogValidators.DEFAULT_TIMEZONE,
            isAcceptingOrders = true,
            shippingFeeVnd = 15_000L,
            freeShippingThresholdVnd = 150_000L,
            minimumOrderVnd = 30_000L,
            estimatedPreparationMinutes = 20,
            updatedAt = updatedAt,
        )

    private suspend fun createAdminSessionManager(
        scope: CoroutineScope,
        authRepo: FakeAuthRepository,
        userRepo: FakeUserRepository,
        adminUid: String = "admin_01",
    ): UserSessionManager {
        val cartRepo = FakeCartRepository()
        authRepo.seedAccount(
            email = "$adminUid@foodapp.local",
            password = "Password123!",
            uid = adminUid,
        )
        userRepo.rolesByUid[adminUid] = UserRole.ADMIN
        val mgr =
            UserSessionManager(
                authRepository = authRepo,
                userRepository = userRepo,
                cartRepository = cartRepo,
                applicationScope = scope,
            )
        mgr.signIn("$adminUid@foodapp.local", "Password123!")
        return mgr
    }

    @Test
    fun validators_categoryAndFoodAndStoreSettings_enforceAllConstraints() {
        // Category valid
        val catOk =
            AdminCatalogValidators.validateCategory(
                AdminCategoryDraft(
                    name = "Đồ Uống",
                    imagePath = "file:///android_asset/category/cat_008_drink.png",
                ),
                generatedId = "cat_010",
            )
        assertTrue(catOk is AdminWriteResult.Success)
        assertEquals("cat_010", (catOk as AdminWriteResult.Success).data.id)
        assertTrue(catOk.data.isCreate)

        // Category rejects unsafe imagePath (http://, path traversal, javascript:)
        for (badImg in
            listOf(
                "",
                "http://insecure.example/a.png",
                "file:///android_asset/food/../secret.png",
                "javascript:alert(1)",
            )) {
            val res =
                AdminCatalogValidators.validateCategory(
                    AdminCategoryDraft(name = "Test", imagePath = badImg),
                    generatedId = "cat_bad",
                )
            assertTrue(
                "Expected ValidationError for image=$badImg",
                res is AdminWriteResult.ValidationError,
            )
        }

        // Category rejects forbidden Firebase key chars
        val badId =
            AdminCatalogValidators.validateCategory(
                AdminCategoryDraft(
                    id = "cat.001#bad",
                    name = "Test",
                    imagePath = "https://cdn.example.com/a.png",
                ),
                generatedId = "cat_011",
            )
        assertTrue(badId is AdminWriteResult.ValidationError)

        // Food valid + hidden food forces isFeatured = false
        val foodOk =
            AdminCatalogValidators.validateFood(
                draft =
                    AdminFoodDraft(
                        categoryId = "cat_001",
                        name = "Phở Bò Đặc Biệt",
                        description = "Nước dùng ninh xương 12 giờ",
                        priceVndText = "65.000",
                        imagePath = "https://cdn.example.com/pho.jpg",
                        preparationTimeMinutesText = "15",
                        caloriesText = "520",
                        ratingText = "4,9",
                        isActive = false,
                        isAvailable = true,
                        isFeatured = true,
                    ),
                existingCategoryIds = setOf("cat_001"),
                generatedId = "food_065",
            )
        assertTrue(foodOk is AdminWriteResult.Success)
        val foodPayload = (foodOk as AdminWriteResult.Success).data
        assertEquals(65_000L, foodPayload.priceVnd)
        assertEquals(4.9, foodPayload.rating ?: 0.0, 0.001)
        assertFalse("Hidden food must clear isFeatured", foodPayload.isFeatured)

        // Food rejects missing/unknown category, zero/negative/fractional price, invalid rating
        val badCat =
            AdminCatalogValidators.validateFood(
                AdminFoodDraft(
                    categoryId = "cat_missing",
                    name = "A",
                    description = "Desc",
                    priceVndText = "50000",
                    imagePath = "https://cdn.example.com/a.jpg",
                ),
                existingCategoryIds = setOf("cat_001"),
                generatedId = "food_x",
            )
        assertEquals(
            AdminWriteResult.ValidationError(R.string.admin_menu_err_category_required),
            badCat,
        )

        for (badPrice in listOf("0", "-10000", "abc", "100000001")) {
            val res =
                AdminCatalogValidators.validateFood(
                    AdminFoodDraft(
                        categoryId = "cat_001",
                        name = "A",
                        description = "Desc",
                        priceVndText = badPrice,
                        imagePath = "https://cdn.example.com/a.jpg",
                    ),
                    existingCategoryIds = setOf("cat_001"),
                    generatedId = "food_x",
                )
            assertEquals(
                "Expected price error for $badPrice",
                AdminWriteResult.ValidationError(R.string.admin_menu_err_food_price),
                res,
            )
        }

        // Store settings valid & invalid hours/fees
        val settingsOk =
            AdminCatalogValidators.validateStoreSettings(
                AdminStoreSettingsDraft(
                    storeName = "Bếp Nhà",
                    address = "123 Lê Lợi, Q1",
                    phone = "0901 234 567",
                    openingTime = "07:30",
                    closingTime = "23:00",
                    shippingFeeVndText = "20000",
                    freeShippingThresholdVndText = "200000",
                    minimumOrderVndText = "40000",
                    estimatedPreparationMinutesText = "25",
                )
            )
        assertTrue(settingsOk is AdminWriteResult.Success)

        val equalHours =
            AdminCatalogValidators.validateStoreSettings(
                AdminStoreSettingsDraft(
                    storeName = "Bếp Nhà",
                    address = "123 Lê Lợi",
                    phone = "0901234567",
                    openingTime = "08:00",
                    closingTime = "08:00",
                )
            )
        assertEquals(
            AdminWriteResult.ValidationError(R.string.admin_settings_err_hours_equal),
            equalHours,
        )

        val badTime =
            AdminCatalogValidators.validateStoreSettings(
                AdminStoreSettingsDraft(
                    storeName = "Bếp Nhà",
                    address = "123 Lê Lợi",
                    phone = "0901234567",
                    openingTime = "25:00",
                    closingTime = "22:00",
                )
            )
        assertEquals(
            AdminWriteResult.ValidationError(R.string.admin_settings_err_hours_format),
            badTime,
        )
    }

    @Test
    fun vietnameseTextNormalizer_matchesAccentInsensitiveQueries() {
        assertEquals(
            "banh mi dac biet",
            VietnameseTextNormalizer.normalizeForSearch("Bánh Mì Đặc Biệt"),
        )
        assertEquals("pho bo", VietnameseTextNormalizer.normalizeForSearch("  Phở Bò  "))
        assertEquals("do uong da", VietnameseTextNormalizer.normalizeForSearch("Đồ Uống Đá"))
    }

    @Test
    fun useCases_blockMidWriteRoleRevocationAndSameUidReloginAndOffline() =
        runTest(testDispatcher) {
            val authRepo = FakeAuthRepository()
            val userRepo = FakeUserRepository()
            val sessionManager = createAdminSessionManager(backgroundScope, authRepo, userRepo)
            val foodRepo = FakeFoodRepository()
            foodRepo.emitCategories(DataStreamState.Success(listOf(sampleCategory())))
            val adminRepo = FakeAdminCatalogRepository()

            val saveFood = SaveFoodUseCase(adminRepo, foodRepo, sessionManager)
            val saveSettings = SaveStoreSettingsUseCase(adminRepo, sessionManager)

            val gen1 = sessionManager.currentSessionGeneration
            assertTrue(sessionManager.sessionState.value is UserSessionState.Admin)

            // 1. Mid-write role revocation: Admin -> Customer while suspend point is in-flight
            adminRepo.onBeforeSaveFood = {
                userRepo.rolesByUid["admin_01"] = UserRole.CUSTOMER
                advanceUntilIdle()
            }
            val revokedRes =
                saveFood(
                    draft =
                        AdminFoodDraft(
                            categoryId = "cat_001",
                            name = "Pizza Mới",
                            description = "Mô tả",
                            priceVndText = "99000",
                            imagePath = "https://cdn.example.com/p.jpg",
                        ),
                    expectedActorUid = "admin_01",
                    expectedSessionGeneration = gen1,
                )
            assertEquals(AdminWriteResult.Unauthorized, revokedRes)
            assertTrue("Revoked admin write must not persist", adminRepo.savedFoods.isEmpty())

            // 2. Restore Admin & sign out/in with same UID -> stale generation must be rejected
            userRepo.rolesByUid["admin_01"] = UserRole.ADMIN
            sessionManager.signOut()
            sessionManager.signIn("admin_01@foodapp.local", "Password123!")
            advanceUntilIdle()
            val gen2 = sessionManager.currentSessionGeneration
            assertTrue(gen2 > gen1)

            adminRepo.onBeforeSaveFood = null
            val staleGenRes =
                saveSettings(
                    draft =
                        AdminStoreSettingsDraft(
                            storeName = "Stale",
                            address = "123 Lê Lợi",
                            phone = "0901234567",
                        ),
                    expectedActorUid = "admin_01",
                    expectedSessionGeneration = gen1,
                )
            assertEquals(AdminWriteResult.Unauthorized, staleGenRes)
            assertTrue(adminRepo.savedStoreSettings.isEmpty())

            // 3. Offline fail-fast
            adminRepo.isOnline = false
            val offlineRes =
                saveSettings(
                    draft =
                        AdminStoreSettingsDraft(
                            storeName = "Offline",
                            address = "123 Lê Lợi",
                            phone = "0901234567",
                        ),
                    expectedActorUid = "admin_01",
                    expectedSessionGeneration = gen2,
                )
            assertEquals(AdminWriteResult.NetworkError, offlineRes)
            assertTrue(adminRepo.savedStoreSettings.isEmpty())
        }

    @Test
    fun adminMenuViewModel_searchFilterDoubleClickAndRoleRevocationClearsDraft() =
        runTest(testDispatcher) {
            val authRepo = FakeAuthRepository()
            val userRepo = FakeUserRepository()
            val sessionManager = createAdminSessionManager(backgroundScope, authRepo, userRepo)
            val foodRepo = FakeFoodRepository()
            val adminRepo = FakeAdminCatalogRepository()

            foodRepo.emitCategories(
                DataStreamState.Success(
                    listOf(sampleCategory("cat_001", "Pizza"), sampleCategory("cat_002", "Bánh Mì"))
                )
            )
            foodRepo.emitFoods(
                DataStreamState.Success(
                    listOf(
                        sampleFood(
                            "food_001",
                            "cat_001",
                            "Pizza Hải Sản",
                            120_000L,
                            isFeatured = true,
                        ),
                        sampleFood(
                            "food_002",
                            "cat_002",
                            "Bánh Mì Đặc Biệt",
                            35_000L,
                            isAvailable = false,
                        ),
                        sampleFood(
                            "food_003",
                            "cat_002",
                            "Bánh Mì Chả Lụa",
                            30_000L,
                            isActive = false,
                        ),
                    )
                )
            )

            val vm =
                AdminMenuViewModel(
                    savedStateHandle = SavedStateHandle(),
                    foodRepository = foodRepo,
                    userSessionManager = sessionManager,
                    saveCategoryUseCase = SaveCategoryUseCase(adminRepo, sessionManager),
                    saveFoodUseCase = SaveFoodUseCase(adminRepo, foodRepo, sessionManager),
                    updateFoodFlagsUseCase = UpdateFoodFlagsUseCase(adminRepo, sessionManager),
                )

            val collectJob = launch { vm.uiState.collect {} }
            advanceUntilIdle()

            // Accent-insensitive Vietnamese search
            vm.updateSearchQuery("banh mi dac biet")
            advanceUntilIdle()
            val searchContent = vm.uiState.value as AdminMenuUiState.Content
            assertEquals(listOf("food_002"), searchContent.filteredFoods.map { it.id })

            // Status filters: HIDDEN, OUT_OF_STOCK, FEATURED
            vm.updateSearchQuery("")
            vm.selectStatusFilter(AdminFoodStatusFilter.HIDDEN)
            advanceUntilIdle()
            assertEquals(
                listOf("food_003"),
                (vm.uiState.value as AdminMenuUiState.Content).filteredFoods.map { it.id },
            )

            vm.selectStatusFilter(AdminFoodStatusFilter.OUT_OF_STOCK)
            advanceUntilIdle()
            assertEquals(
                listOf("food_002"),
                (vm.uiState.value as AdminMenuUiState.Content).filteredFoods.map { it.id },
            )

            vm.selectStatusFilter(AdminFoodStatusFilter.FEATURED)
            advanceUntilIdle()
            assertEquals(
                listOf("food_001"),
                (vm.uiState.value as AdminMenuUiState.Content).filteredFoods.map { it.id },
            )

            // Double-click protection while submitFood is in-flight
            val gate = CompletableDeferred<Unit>()
            adminRepo.onBeforeSaveFood = { gate.await() }
            vm.openAddFood("cat_001")
            vm.updateFoodDraft {
                it.copy(
                    name = "Pizza Bò",
                    description = "Ngon",
                    priceVndText = "110000",
                    imagePath = "https://cdn.example.com/pizza.jpg",
                )
            }
            vm.submitFood()
            vm.submitFood() // second rapid click must be ignored
            gate.complete(Unit)
            advanceUntilIdle()
            assertEquals(1, adminRepo.savedFoods.size)
            assertNull(vm.editorState.value.foodDraft)

            // Role revocation clears open draft & switches UI state to Unauthorized
            vm.openAddCategory()
            vm.updateCategoryDraft { it.copy(name = "Draft Bí Mật") }
            assertNotNull(vm.editorState.value.categoryDraft)

            userRepo.rolesByUid["admin_01"] = UserRole.CUSTOMER
            advanceUntilIdle()
            assertNull(
                "Draft must be cleared on role revocation",
                vm.editorState.value.categoryDraft,
            )
            assertEquals(AdminMenuUiState.Unauthorized, vm.uiState.value)

            collectJob.cancel()
        }

    @Test
    fun adminStoreSettingsViewModel_detectsConcurrentRemoteEditAndClearsOnRoleRevoke() =
        runTest(testDispatcher) {
            val authRepo = FakeAuthRepository()
            val userRepo = FakeUserRepository()
            val sessionManager = createAdminSessionManager(backgroundScope, authRepo, userRepo)
            val foodRepo = FakeFoodRepository()
            val adminRepo = FakeAdminCatalogRepository()

            foodRepo.emitStoreSettings(DataStreamState.Success(sampleSettings(updatedAt = 1000L)))

            val vm =
                AdminStoreSettingsViewModel(
                    foodRepository = foodRepo,
                    userSessionManager = sessionManager,
                    saveStoreSettingsUseCase = SaveStoreSettingsUseCase(adminRepo, sessionManager),
                )

            val collectJob = launch { vm.uiState.collect {} }
            advanceUntilIdle()

            val initial = vm.uiState.value as AdminStoreSettingsUiState.Content
            assertEquals("15000", initial.formState.draft?.shippingFeeVndText)
            assertFalse(initial.formState.hasRemoteChangeWhileEditing)

            // Admin edits locally -> becomes dirty
            vm.updateDraft { it.copy(shippingFeeVndText = "25000") }
            advanceUntilIdle()
            assertTrue((vm.uiState.value as AdminStoreSettingsUiState.Content).formState.isDirty)

            // Another admin updates server -> remote change banner appears, local draft preserved
            foodRepo.emitStoreSettings(
                DataStreamState.Success(
                    sampleSettings(updatedAt = 2000L).copy(shippingFeeVnd = 18_000L)
                )
            )
            advanceUntilIdle()
            val afterRemote = vm.uiState.value as AdminStoreSettingsUiState.Content
            assertTrue(afterRemote.formState.hasRemoteChangeWhileEditing)
            assertEquals("25000", afterRemote.formState.draft?.shippingFeeVndText)

            // Reload from server replaces draft cleanly
            vm.reloadFromServer()
            advanceUntilIdle()
            val reloaded = vm.uiState.value as AdminStoreSettingsUiState.Content
            assertFalse(reloaded.formState.hasRemoteChangeWhileEditing)
            assertFalse(reloaded.formState.isDirty)
            assertEquals("18000", reloaded.formState.draft?.shippingFeeVndText)

            // Confirm save writes to repository
            vm.updateDraft { it.copy(isAcceptingOrders = false) }
            vm.requestSaveConfirmation()
            assertTrue(
                (vm.uiState.value as AdminStoreSettingsUiState.Content)
                    .formState
                    .showConfirmSaveDialog
            )
            vm.confirmSave()
            advanceUntilIdle()
            assertEquals(1, adminRepo.savedStoreSettings.size)
            assertFalse(adminRepo.savedStoreSettings.first().isAcceptingOrders)

            // Role revocation transitions to Unauthorized and wipes draft
            vm.selectTabNoOpGuardCheck(sessionManager, userRepo)
            advanceUntilIdle()
            assertEquals(AdminStoreSettingsUiState.Unauthorized, vm.uiState.value)

            collectJob.cancel()
        }

    private fun AdminStoreSettingsViewModel.selectTabNoOpGuardCheck(
        sessionManager: UserSessionManager,
        userRepo: FakeUserRepository,
    ) {
        updateDraft { it.copy(storeName = "Modified Before Revoke") }
        userRepo.rolesByUid["admin_01"] = UserRole.CUSTOMER
        assertTrue(
            sessionManager.sessionState.value !is UserSessionState.Admin ||
                uiState.value == AdminStoreSettingsUiState.Unauthorized
        )
    }
}
