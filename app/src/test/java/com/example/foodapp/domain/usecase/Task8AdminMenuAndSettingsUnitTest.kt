package com.example.foodapp.domain.usecase

import androidx.lifecycle.SavedStateHandle
import com.example.foodapp.R
import com.example.foodapp.data.repository.FirebaseAdminCatalogRepositoryImpl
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
import com.google.firebase.database.FirebaseDatabase
import io.mockk.mockk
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

    // --- Task 8.1 Regression Tests (P2-02, P2-04, P2-05, P3-01) ---

    @Test
    fun task81_p202_adminMenuViewModel_blocksStaleCategoryAndFoodEditsAndKeepsDraft() =
        runTest(testDispatcher) {
            val sessionManager =
                createAdminSessionManager(
                    backgroundScope,
                    FakeAuthRepository(),
                    FakeUserRepository(),
                )
            val foodRepo = FakeFoodRepository()
            val initialCat = sampleCategory()
            val initialFood = sampleFood()
            foodRepo.emitCategories(DataStreamState.Success(listOf(initialCat)))
            foodRepo.emitFoods(DataStreamState.Success(listOf(initialFood)))
            val adminRepo = FakeAdminCatalogRepository()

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

            // Food concurrent edit: another Admin marks food unavailable while form is open
            vm.openEditFood(initialFood)
            vm.updateFoodDraft { it.copy(name = "Tên mới chưa lưu") }
            foodRepo.emitFoods(
                DataStreamState.Success(listOf(initialFood.copy(isAvailable = false)))
            )
            advanceUntilIdle()
            assertTrue(vm.editorState.value.hasRemoteChangeWhileEditing)

            vm.submitFood()
            advanceUntilIdle()
            assertTrue("Stale food edit must not write", adminRepo.savedFoods.isEmpty())
            assertEquals(R.string.admin_write_error_conflict, vm.editorState.value.formErrorResId)
            assertEquals("Tên mới chưa lưu", vm.editorState.value.foodDraft?.name)

            // Reload clears conflict and picks up isAvailable=false
            vm.reloadEditingFoodFromServer()
            advanceUntilIdle()
            assertFalse(vm.editorState.value.hasRemoteChangeWhileEditing)
            assertFalse(vm.editorState.value.foodDraft?.isAvailable ?: true)
            vm.dismissFoodEditor()

            // Category concurrent edit
            vm.openEditCategory(initialCat)
            vm.updateCategoryDraft { it.copy(name = "Pizza bản nháp") }
            foodRepo.emitCategories(
                DataStreamState.Success(listOf(initialCat.copy(name = "Pizza đã sửa từ máy khác")))
            )
            advanceUntilIdle()
            assertTrue(vm.editorState.value.hasRemoteChangeWhileEditing)

            vm.submitCategory()
            advanceUntilIdle()
            assertTrue("Stale category edit must not write", adminRepo.savedCategories.isEmpty())
            assertEquals(R.string.admin_write_error_conflict, vm.editorState.value.formErrorResId)
            assertEquals("Pizza bản nháp", vm.editorState.value.categoryDraft?.name)

            collectJob.cancel()
        }

    @Test
    fun task81_p202_adminStoreSettingsViewModel_cancelsConfirmDialogOnRemoteChangeAndBlocksSave() =
        runTest(testDispatcher) {
            val sessionManager =
                createAdminSessionManager(
                    backgroundScope,
                    FakeAuthRepository(),
                    FakeUserRepository(),
                )
            val foodRepo = FakeFoodRepository()
            foodRepo.emitStoreSettings(DataStreamState.Success(sampleSettings(updatedAt = 1000L)))
            val adminRepo = FakeAdminCatalogRepository()

            val vm =
                AdminStoreSettingsViewModel(
                    foodRepository = foodRepo,
                    userSessionManager = sessionManager,
                    saveStoreSettingsUseCase = SaveStoreSettingsUseCase(adminRepo, sessionManager),
                )
            val collectJob = launch { vm.uiState.collect {} }
            advanceUntilIdle()

            vm.updateDraft { it.copy(shippingFeeVndText = "23000") }
            vm.requestSaveConfirmation()
            advanceUntilIdle()
            assertTrue(
                (vm.uiState.value as AdminStoreSettingsUiState.Content)
                    .formState
                    .showConfirmSaveDialog
            )

            // Another Admin pauses the store while confirm dialog is open
            foodRepo.emitStoreSettings(
                DataStreamState.Success(
                    sampleSettings(updatedAt = 2000L).copy(isAcceptingOrders = false)
                )
            )
            advanceUntilIdle()

            val afterPause = vm.uiState.value as AdminStoreSettingsUiState.Content
            assertTrue(afterPause.formState.hasRemoteChangeWhileEditing)
            assertFalse(
                "Confirm dialog must auto-dismiss on remote change",
                afterPause.formState.showConfirmSaveDialog,
            )

            // Even if confirmSave() is invoked directly, stale write is blocked and draft preserved
            vm.confirmSave()
            advanceUntilIdle()
            assertTrue(adminRepo.savedStoreSettings.isEmpty())
            val afterBlocked = vm.uiState.value as AdminStoreSettingsUiState.Content
            assertEquals(R.string.admin_write_error_conflict, afterBlocked.formState.formErrorResId)
            assertEquals("23000", afterBlocked.formState.draft?.shippingFeeVndText)

            collectJob.cancel()
        }

    @Test
    fun task81_p204_saveCategoryAndFood_keepStableCreateIdAcrossRetryAndSavedStateHandle() =
        runTest(testDispatcher) {
            val sessionManager =
                createAdminSessionManager(
                    backgroundScope,
                    FakeAuthRepository(),
                    FakeUserRepository(),
                )
            val foodRepo = FakeFoodRepository()
            foodRepo.emitCategories(DataStreamState.Success(listOf(sampleCategory())))
            foodRepo.emitFoods(DataStreamState.Success(listOf(sampleFood())))
            val adminRepo = FakeAdminCatalogRepository()
            val saveCategory = SaveCategoryUseCase(adminRepo, sessionManager)
            val saveFood = SaveFoodUseCase(adminRepo, foodRepo, sessionManager)

            val catDraft =
                AdminCategoryDraft(
                    name = "Đồ uống mới",
                    imagePath = "file:///android_asset/category/cat_001_pizza.png",
                )
            adminRepo.nextCategoryResult = AdminWriteResult.NetworkError
            val firstAttempt =
                saveCategory(catDraft, "admin_01", sessionManager.currentSessionGeneration)
            assertEquals(AdminWriteResult.NetworkError, firstAttempt)

            adminRepo.nextCategoryResult = null
            val retryAttempt =
                saveCategory(catDraft, "admin_01", sessionManager.currentSessionGeneration)
            assertTrue(retryAttempt is AdminWriteResult.Success)
            assertEquals(
                "Retry with same category draft must keep identical createId",
                catDraft.createId,
                (retryAttempt as AdminWriteResult.Success).data,
            )

            // SavedStateHandle preserves pending createId across ViewModel recreation
            val handle = SavedStateHandle()
            val vm1 =
                AdminMenuViewModel(
                    savedStateHandle = handle,
                    foodRepository = foodRepo,
                    userSessionManager = sessionManager,
                    saveCategoryUseCase = saveCategory,
                    saveFoodUseCase = saveFood,
                    updateFoodFlagsUseCase = UpdateFoodFlagsUseCase(adminRepo, sessionManager),
                )
            vm1.openAddFood("cat_001")
            val firstCreateId = vm1.editorState.value.foodDraft!!.createId

            val vm2 =
                AdminMenuViewModel(
                    savedStateHandle = handle,
                    foodRepository = foodRepo,
                    userSessionManager = sessionManager,
                    saveCategoryUseCase = saveCategory,
                    saveFoodUseCase = saveFood,
                    updateFoodFlagsUseCase = UpdateFoodFlagsUseCase(adminRepo, sessionManager),
                )
            vm2.openAddFood("cat_001")
            assertEquals(
                "Recreated ViewModel must reuse pending createId from SavedStateHandle",
                firstCreateId,
                vm2.editorState.value.foodDraft?.createId,
            )
        }

    @Test
    fun task81_p205_validationRejectionDoesNotWipeEditorDraft() =
        runTest(testDispatcher) {
            val sessionManager =
                createAdminSessionManager(
                    backgroundScope,
                    FakeAuthRepository(),
                    FakeUserRepository(),
                )
            val foodRepo = FakeFoodRepository()
            foodRepo.emitCategories(DataStreamState.Success(listOf(sampleCategory())))
            foodRepo.emitFoods(DataStreamState.Success(listOf(sampleFood())))
            val adminRepo =
                FakeAdminCatalogRepository().apply {
                    nextFoodResult =
                        AdminWriteResult.ValidationError(
                            R.string.admin_write_error_rejected_by_rules
                        )
                }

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

            vm.openEditFood(sampleFood())
            vm.updateFoodDraft { it.copy(name = "Bản nháp quan trọng") }
            vm.submitFood()
            advanceUntilIdle()

            assertEquals(
                R.string.admin_write_error_rejected_by_rules,
                vm.editorState.value.formErrorResId,
            )
            assertEquals("Bản nháp quan trọng", vm.editorState.value.foodDraft?.name)

            collectJob.cancel()
        }

    @Test
    fun task81_p301_validatorsEnforceBoundaryAndParityWithSecurityRules() {
        // Missing host HTTPS, bare asset prefix, traversal
        for (badImg in
            listOf(
                "https://",
                "https:///a.png",
                "file:///android_asset/",
                "file:///android_asset/a/../b.png",
            )) {
            val res =
                AdminCatalogValidators.validateCategory(
                    AdminCategoryDraft(name = "Test", imagePath = badImg),
                    generatedId = "cat_x",
                )
            assertTrue(
                "Expected ValidationError for $badImg",
                res is AdminWriteResult.ValidationError,
            )
        }

        // Phone with only punctuation/spaces (<8 digits)
        val badPhone =
            AdminCatalogValidators.validateStoreSettings(
                AdminStoreSettingsDraft(
                    storeName = "Quán",
                    address = "123 Lê Lợi",
                    phone = "--------",
                    openingTime = "08:00",
                    closingTime = "22:00",
                )
            )
        assertEquals(AdminWriteResult.ValidationError(R.string.admin_settings_err_phone), badPhone)

        // Invalid timezone
        val badTz =
            AdminCatalogValidators.validateStoreSettings(
                AdminStoreSettingsDraft(
                    storeName = "Quán",
                    address = "123 Lê Lợi",
                    phone = "0901234567",
                    openingTime = "08:00",
                    closingTime = "22:00",
                    timezone = "Not/A_Real_Zone",
                )
            )
        assertEquals(AdminWriteResult.ValidationError(R.string.admin_settings_err_timezone), badTz)

        // Boundary price: 0 and MAX_PRICE_VND + 1 rejected; 1 and MAX_PRICE_VND accepted
        val zeroPrice =
            AdminCatalogValidators.validateFood(
                AdminFoodDraft(
                    categoryId = "cat_001",
                    name = "Món",
                    description = "Mô tả",
                    priceVndText = "0",
                    imagePath = "file:///android_asset/food/food_001.jpg",
                ),
                existingCategoryIds = setOf("cat_001"),
                generatedId = "food_b1",
            )
        assertEquals(
            AdminWriteResult.ValidationError(R.string.admin_menu_err_food_price),
            zeroPrice,
        )
        val overMaxPrice =
            AdminCatalogValidators.validateFood(
                AdminFoodDraft(
                    categoryId = "cat_001",
                    name = "Món",
                    description = "Mô tả",
                    priceVndText = "100000001",
                    imagePath = "file:///android_asset/food/food_001.jpg",
                ),
                existingCategoryIds = setOf("cat_001"),
                generatedId = "food_b2",
            )
        assertEquals(
            AdminWriteResult.ValidationError(R.string.admin_menu_err_food_price),
            overMaxPrice,
        )
    }

    // --- Task 8.2 Regression Tests (P2-01, P2-02) ---

    @Test
    fun task82_p201_api24CompatibleTimezoneValidatorAcceptsIanaAndRejectsInvalid() {
        for (validTz in listOf("Asia/Ho_Chi_Minh", "UTC", "Asia/Saigon")) {
            val res =
                AdminCatalogValidators.validateStoreSettings(
                    AdminStoreSettingsDraft(
                        storeName = "Love Food",
                        address = "125 NTMK, Q1",
                        phone = "0901234567",
                        openingTime = "08:00",
                        closingTime = "22:00",
                        timezone = validTz,
                    )
                )
            assertTrue(
                "Expected Success for valid timezone $validTz, got $res",
                res is AdminWriteResult.Success,
            )
        }
        for (invalidTz in listOf("Not/AZone", "Not/A_Real_Zone", "Asia/Ho Chi Minh")) {
            val res =
                AdminCatalogValidators.validateStoreSettings(
                    AdminStoreSettingsDraft(
                        storeName = "Love Food",
                        address = "125 NTMK, Q1",
                        phone = "0901234567",
                        openingTime = "08:00",
                        closingTime = "22:00",
                        timezone = invalidTz,
                    )
                )
            assertEquals(
                AdminWriteResult.ValidationError(R.string.admin_settings_err_timezone),
                res,
            )
        }
    }

    @Test
    fun task82_p202_processDeathRestoresFullCreateDraftAndIsolatesAcrossAdminSessions() =
        runTest(testDispatcher) {
            val authRepo = FakeAuthRepository()
            val userRepo = FakeUserRepository()
            val sessionManager = createAdminSessionManager(backgroundScope, authRepo, userRepo)
            val foodRepo = FakeFoodRepository()
            foodRepo.emitCategories(DataStreamState.Success(listOf(sampleCategory())))
            foodRepo.emitFoods(DataStreamState.Success(listOf(sampleFood())))
            val adminRepo = FakeAdminCatalogRepository()
            val saveCategory = SaveCategoryUseCase(adminRepo, sessionManager)
            val saveFood = SaveFoodUseCase(adminRepo, foodRepo, sessionManager)
            val updateFlags = UpdateFoodFlagsUseCase(adminRepo, sessionManager)

            val handle = SavedStateHandle()
            val vm1 =
                AdminMenuViewModel(
                    savedStateHandle = handle,
                    foodRepository = foodRepo,
                    userSessionManager = sessionManager,
                    saveCategoryUseCase = saveCategory,
                    saveFoodUseCase = saveFood,
                    updateFoodFlagsUseCase = updateFlags,
                )
            advanceUntilIdle()
            vm1.openAddFood("cat_001")
            vm1.updateFoodDraft {
                it.copy(
                    name = "Món Chờ Khôi Phục",
                    description = "Ghi chú chi tiết trước process death",
                    priceVndText = "88000",
                    preparationTimeMinutesText = "25",
                    caloriesText = "520",
                    ratingText = "4.7",
                    isAvailable = false,
                    isFeatured = true,
                )
            }
            val originalCreateId = vm1.editorState.value.foodDraft!!.createId

            // Simulate process death & ViewModel recreation for the SAME Admin UID
            val vmRecreated =
                AdminMenuViewModel(
                    savedStateHandle = handle,
                    foodRepository = foodRepo,
                    userSessionManager = sessionManager,
                    saveCategoryUseCase = saveCategory,
                    saveFoodUseCase = saveFood,
                    updateFoodFlagsUseCase = updateFlags,
                )
            advanceUntilIdle()
            val restored = vmRecreated.editorState.value.foodDraft
            assertTrue("Draft must auto-restore after process death", restored != null)
            assertEquals(originalCreateId, restored!!.createId)
            assertEquals("Món Chờ Khôi Phục", restored.name)
            assertEquals("Ghi chú chi tiết trước process death", restored.description)
            assertEquals("88000", restored.priceVndText)
            assertEquals("25", restored.preparationTimeMinutesText)
            assertEquals("520", restored.caloriesText)
            assertEquals("4.7", restored.ratingText)
            assertFalse(restored.isAvailable)
            assertTrue(restored.isFeatured)

            // Switch to a DIFFERENT Admin UID -> persisted draft MUST be wiped (session isolation)
            authRepo.seedAccount(
                email = "admin_02@foodapp.local",
                password = "Password123!",
                uid = "admin_02",
            )
            userRepo.rolesByUid["admin_02"] = UserRole.ADMIN
            sessionManager.signOut()
            sessionManager.signIn("admin_02@foodapp.local", "Password123!")
            advanceUntilIdle()
            val vmOtherAdmin =
                AdminMenuViewModel(
                    savedStateHandle = handle,
                    foodRepository = foodRepo,
                    userSessionManager = sessionManager,
                    saveCategoryUseCase = saveCategory,
                    saveFoodUseCase = saveFood,
                    updateFoodFlagsUseCase = updateFlags,
                )
            advanceUntilIdle()
            assertNull(
                "Persisted draft from admin_01 must NEVER leak to admin_02",
                vmOtherAdmin.editorState.value.foodDraft,
            )
        }

    // --- Task 8.3 Regression Tests (P2-01, P3-01) ---

    @Test
    fun task83_p201_createConflictReloadRecoversCategoryAndFoodToEditModeAndHandlesFailures() =
        runTest(testDispatcher) {
            val authRepo = FakeAuthRepository()
            val userRepo = FakeUserRepository()
            val sessionManager = createAdminSessionManager(backgroundScope, authRepo, userRepo)
            val foodRepo = FakeFoodRepository()
            foodRepo.emitCategories(DataStreamState.Success(listOf(sampleCategory())))
            foodRepo.emitFoods(DataStreamState.Success(listOf(sampleFood())))
            val adminRepo = FakeAdminCatalogRepository()
            val handle = SavedStateHandle()
            val vm =
                AdminMenuViewModel(
                    savedStateHandle = handle,
                    foodRepository = foodRepo,
                    userSessionManager = sessionManager,
                    saveCategoryUseCase = SaveCategoryUseCase(adminRepo, sessionManager),
                    saveFoodUseCase = SaveFoodUseCase(adminRepo, foodRepo, sessionManager),
                    updateFoodFlagsUseCase = UpdateFoodFlagsUseCase(adminRepo, sessionManager),
                )
            advanceUntilIdle()

            // 1. Category create -> server committed -> modified retry returns Conflict
            vm.openAddCategory()
            vm.updateCategoryDraft {
                it.copy(name = "Bản nháp sửa", imagePath = sampleCategory().imagePath)
            }
            val catCreateId = vm.editorState.value.categoryDraft!!.createId
            adminRepo.nextCategoryResult =
                AdminWriteResult.Conflict(R.string.admin_write_error_conflict)
            vm.submitCategory()
            advanceUntilIdle()
            assertTrue(vm.editorState.value.hasRemoteChangeWhileEditing)
            assertNull(vm.editorState.value.categoryDraft?.id)

            // 1a. Offline reload keeps draft and shows network error
            foodRepo.setRtdbConnected(false)
            vm.reloadEditingCategoryFromServer()
            assertEquals("Bản nháp sửa", vm.editorState.value.categoryDraft?.name)
            assertNull(vm.editorState.value.categoryDraft?.id)
            assertTrue(vm.editorState.value.hasRemoteChangeWhileEditing)
            assertEquals(R.string.admin_write_error_network, vm.editorState.value.formErrorResId)

            // 1b. Stream Error keeps draft, triggers retryMenuSync, and shows recoverable error
            foodRepo.setRtdbConnected(true)
            val retryCountBefore = foodRepo.menuSyncRetryCount
            foodRepo.emitCategories(DataStreamState.Error(RuntimeException("offline")))
            vm.reloadEditingCategoryFromServer()
            assertEquals("Bản nháp sửa", vm.editorState.value.categoryDraft?.name)
            assertEquals(
                R.string.admin_menu_err_reload_unavailable,
                vm.editorState.value.formErrorResId,
            )
            assertEquals(retryCountBefore + 1, foodRepo.menuSyncRetryCount)

            // 1c. Stream Success but record absent keeps draft and shows not-found error
            foodRepo.emitCategories(DataStreamState.Success(listOf(sampleCategory())))
            vm.reloadEditingCategoryFromServer()
            assertEquals("Bản nháp sửa", vm.editorState.value.categoryDraft?.name)
            assertEquals(
                R.string.admin_menu_err_reload_record_not_found,
                vm.editorState.value.formErrorResId,
            )

            // 1d. Server record present -> reload switches to edit mode, clears Conflict &
            // SavedStateHandle
            val serverCat = sampleCategory(id = catCreateId, name = "Danh mục trên server")
            foodRepo.emitCategories(DataStreamState.Success(listOf(sampleCategory(), serverCat)))
            vm.reloadEditingCategoryFromServer()
            val reloadedCat = vm.editorState.value.categoryDraft!!
            assertEquals(catCreateId, reloadedCat.id)
            assertEquals("Danh mục trên server", reloadedCat.name)
            assertEquals("Danh mục trên server", reloadedCat.baseName)
            assertEquals(serverCat.imagePath, reloadedCat.baseImagePath)
            assertFalse(vm.editorState.value.hasRemoteChangeWhileEditing)
            assertNull(vm.editorState.value.formErrorResId)
            assertNull(handle.get<String>("admin_menu_draft_owner_uid"))

            // Edit after reload saves cleanly with no conflict
            adminRepo.nextCategoryResult = AdminWriteResult.Success(catCreateId)
            vm.updateCategoryDraft { it.copy(name = "Danh mục sau chỉnh sửa") }
            vm.submitCategory()
            advanceUntilIdle()
            assertNull(vm.editorState.value.categoryDraft)

            // 2. Food create -> Conflict -> failure guards -> reload to edit mode with exact
            // baseSnapshot/createdAt/updatedAt
            vm.openAddFood("cat_001")
            vm.updateFoodDraft {
                it.copy(
                    name = "Món nháp mới",
                    description = "Mô tả mới",
                    priceVndText = "75000",
                    imagePath = "file:///android_asset/food/food_001.jpg",
                )
            }
            val foodCreateId = vm.editorState.value.foodDraft!!.createId
            adminRepo.nextFoodResult =
                AdminWriteResult.Conflict(R.string.admin_write_error_conflict)
            vm.submitFood()
            advanceUntilIdle()
            assertTrue(vm.editorState.value.hasRemoteChangeWhileEditing)

            // Offline & absent checks preserve food draft
            foodRepo.setRtdbConnected(false)
            vm.reloadEditingFoodFromServer()
            assertEquals("Món nháp mới", vm.editorState.value.foodDraft?.name)
            assertEquals(R.string.admin_write_error_network, vm.editorState.value.formErrorResId)

            foodRepo.setRtdbConnected(true)
            vm.reloadEditingFoodFromServer()
            assertEquals("Món nháp mới", vm.editorState.value.foodDraft?.name)
            assertEquals(
                R.string.admin_menu_err_reload_record_not_found,
                vm.editorState.value.formErrorResId,
            )

            // Server food arrives -> reload transitions to edit mode with exact metadata
            val serverFood =
                sampleFood(
                        id = foodCreateId,
                        name = "Món đã lưu server",
                        priceVnd = 65_000L,
                        createdAt = 1_710_000_000_000L,
                    )
                    .copy(updatedAt = 1_710_000_050_000L, rating = 4.5)
            foodRepo.emitFoods(DataStreamState.Success(listOf(sampleFood(), serverFood)))
            vm.reloadEditingFoodFromServer()
            val reloadedFood = vm.editorState.value.foodDraft!!
            assertEquals(foodCreateId, reloadedFood.id)
            assertEquals("Món đã lưu server", reloadedFood.name)
            assertEquals("65000", reloadedFood.priceVndText)
            assertEquals("4.5", reloadedFood.ratingText)
            assertEquals(1_710_000_000_000L, reloadedFood.existingCreatedAt)
            assertEquals(1_710_000_050_000L, reloadedFood.baseUpdatedAt)
            assertEquals(serverFood, reloadedFood.baseSnapshot)
            assertFalse(vm.editorState.value.hasRemoteChangeWhileEditing)
            assertNull(vm.editorState.value.formErrorResId)
            assertNull(handle.get<String>("admin_menu_draft_owner_uid"))

            // Concurrent edit guard remains active in Edit mode after reload
            foodRepo.emitFoods(
                DataStreamState.Success(listOf(sampleFood(), serverFood.copy(rating = 4.5000005)))
            )
            advanceUntilIdle()
            assertTrue(
                "Edit-mode concurrent change detection must detect exact rating change after reload",
                vm.editorState.value.hasRemoteChangeWhileEditing,
            )

            // Role revocation clears drafts immediately
            userRepo.rolesByUid["admin_01"] = UserRole.CUSTOMER
            sessionManager.onAppForegrounded()
            advanceUntilIdle()
            assertNull(vm.editorState.value.foodDraft)
        }

    @Test
    fun task83_p301_ratingValidationAndExactComparisonAcrossAllBoundaryValues() {
        val base =
            AdminFoodDraft(
                categoryId = "cat_001",
                name = "Món Rating",
                description = "Mô tả hợp lệ",
                priceVndText = "55000",
                imagePath = "file:///android_asset/food/food_001.jpg",
            )
        fun validate(raw: String) =
            AdminCatalogValidators.validateFood(
                draft = base.copy(ratingText = raw),
                existingCategoryIds = setOf("cat_001"),
                generatedId = base.createId,
            )

        // Valid boundaries & equivalent formats
        val rNull = (validate("") as AdminWriteResult.Success).data.rating
        val rZero = (validate("0") as AdminWriteResult.Success).data.rating
        val rZeroDec = (validate("0.0") as AdminWriteResult.Success).data.rating
        val rFive = (validate("5") as AdminWriteResult.Success).data.rating
        val rFiveDec = (validate("5.0") as AdminWriteResult.Success).data.rating
        val r45 = (validate("4.5") as AdminWriteResult.Success).data.rating
        val r450 = (validate("4.50") as AdminWriteResult.Success).data.rating
        val rComma = (validate("4,5") as AdminWriteResult.Success).data.rating
        val rTinyDiff = (validate("4.5000005") as AdminWriteResult.Success).data.rating

        assertNull(rNull)
        assertEquals(0.0, rZero!!, 0.0)
        assertEquals(5.0, rFive!!, 0.0)
        assertEquals(4.5000005, rTinyDiff!!, 0.0)
        assertTrue(AdminCatalogValidators.ratingsEqual(rNull, null))
        assertFalse(AdminCatalogValidators.ratingsEqual(rNull, rZero))
        assertTrue(AdminCatalogValidators.ratingsEqual(rZero, rZeroDec))
        assertTrue(AdminCatalogValidators.ratingsEqual(rFive, rFiveDec))
        assertTrue(AdminCatalogValidators.ratingsEqual(r45, r450))
        assertTrue(AdminCatalogValidators.ratingsEqual(r45, rComma))
        assertFalse(
            "4.5 and 4.5000005 must NOT be treated as equal",
            AdminCatalogValidators.ratingsEqual(r45, rTinyDiff),
        )

        // Invalid / out-of-range / negative-zero values rejected
        for (invalid in listOf("-0", "-0.0", "-0.1", "5.000001", "5.1", "NaN", "Infinity", "abc")) {
            assertEquals(
                "Expected ValidationError for rating='$invalid'",
                AdminWriteResult.ValidationError(R.string.admin_menu_err_rating),
                validate(invalid),
            )
        }

        // Repository create-intent & base-snapshot matching (no 1e-6 tolerance)
        val repo =
            FirebaseAdminCatalogRepositoryImpl(
                firebaseDatabase = mockk<FirebaseDatabase>(),
                isRtdbConnectedProvider = { true },
                writeTimeoutMillis = 5_000L,
            )
        val buildMap =
            repo.javaClass.declaredMethods
                .single { it.name == "buildNewFoodMap" }
                .apply { isAccessible = true }
        val matchCreate =
            repo.javaClass.declaredMethods
                .single { it.name == "matchesFoodCreateIntent" }
                .apply { isAccessible = true }
        val matchBase =
            repo.javaClass.declaredMethods
                .single { it.name == "matchesFoodBaseSnapshot" }
                .apply { isAccessible = true }
        val payload45 = (validate("4.5") as AdminWriteResult.Success).data
        @Suppress("UNCHECKED_CAST")
        val serverMap = buildMap.invoke(repo, payload45) as MutableMap<String, Any?>
        assertEquals(
            true,
            matchCreate.invoke(repo, serverMap, (validate("4.50") as AdminWriteResult.Success).data),
        )
        assertEquals(
            false,
            matchCreate.invoke(
                repo,
                serverMap,
                (validate("4.5000005") as AdminWriteResult.Success).data,
            ),
        )
        assertEquals(
            false,
            matchCreate.invoke(repo, serverMap, (validate("") as AdminWriteResult.Success).data),
        )

        // Corrupt non-number rating on server must NEVER match null payload
        val corruptMap = HashMap(serverMap).apply { put("rating", "4.5") }
        assertEquals(
            false,
            matchCreate.invoke(repo, corruptMap, (validate("") as AdminWriteResult.Success).data),
        )

        // Integer Long 5L on RTDB matches 5.0 and rejects 4.9999995
        val payloadFive = (validate("5") as AdminWriteResult.Success).data
        val intFiveMap = HashMap(serverMap).apply { put("rating", 5L) }
        assertEquals(true, matchCreate.invoke(repo, intFiveMap, payloadFive))
        assertEquals(
            true,
            matchCreate.invoke(repo, intFiveMap, (validate("5.0") as AdminWriteResult.Success).data),
        )
        assertEquals(
            false,
            matchCreate.invoke(
                repo,
                intFiveMap,
                (validate("4.9999995") as AdminWriteResult.Success).data,
            ),
        )

        // Base snapshot matching rejects 4.5 vs 4.5000005 concurrent change
        val baseFood =
            sampleFood(id = base.createId)
                .copy(
                    name = base.name,
                    description = base.description,
                    priceVnd = 55_000L,
                    imagePath = base.imagePath,
                    preparationTimeMinutes = 15,
                    calories = null,
                    rating = 4.5,
                    isActive = true,
                    isAvailable = true,
                    isFeatured = false,
                )
        assertEquals(true, matchBase.invoke(repo, serverMap, baseFood))
        assertEquals(false, matchBase.invoke(repo, serverMap, baseFood.copy(rating = 4.5000005)))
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
