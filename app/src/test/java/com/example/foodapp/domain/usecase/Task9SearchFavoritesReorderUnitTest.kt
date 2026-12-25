package com.example.foodapp.domain.usecase

import androidx.lifecycle.SavedStateHandle
import com.example.foodapp.core.navigation.Screen
import com.example.foodapp.domain.model.AuthUser
import com.example.foodapp.domain.model.CartOwner
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.DeliveryAddressSnapshot
import com.example.foodapp.domain.model.FavoriteRecord
import com.example.foodapp.domain.model.FavoriteWriteResult
import com.example.foodapp.domain.model.FoodAvailabilityFilter
import com.example.foodapp.domain.model.FoodSortOption
import com.example.foodapp.domain.model.FoodVerificationResult
import com.example.foodapp.domain.model.MenuSearchEngine
import com.example.foodapp.domain.model.MenuSyncState
import com.example.foodapp.domain.model.Order
import com.example.foodapp.domain.model.OrderItem
import com.example.foodapp.domain.model.OrderStatus
import com.example.foodapp.domain.model.PaymentMethod
import com.example.foodapp.domain.model.PaymentStatus
import com.example.foodapp.domain.model.PendingCheckout
import com.example.foodapp.domain.model.PendingCheckoutState
import com.example.foodapp.domain.model.PriceRangeFilter
import com.example.foodapp.domain.model.ReorderExecutionResult
import com.example.foodapp.domain.model.ReorderItemStatus
import com.example.foodapp.domain.model.ReorderPreviewResult
import com.example.foodapp.domain.model.SearchFilterState
import com.example.foodapp.domain.model.UserProfile
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.repository.FavoriteRepository
import com.example.foodapp.domain.repository.SearchHistoryRepository
import com.example.foodapp.domain.session.CartIsolationState
import com.example.foodapp.domain.session.UserSessionManager
import com.example.foodapp.feature.favorite.FavoritesUiState
import com.example.foodapp.feature.favorite.FavoritesViewModel
import com.example.foodapp.feature.fooddetail.FoodDetailViewModel
import com.example.foodapp.feature.home.HomeViewModel
import com.example.foodapp.feature.order.CustomerOrdersEvent
import com.example.foodapp.feature.order.CustomerOrdersViewModel
import com.example.foodapp.feature.order.OrderDetailViewModel
import com.example.foodapp.feature.order.ReorderUiState
import com.example.foodapp.feature.search.SearchEvent
import com.example.foodapp.feature.search.SearchResultsUiState
import com.example.foodapp.feature.search.SearchSessionToken
import com.example.foodapp.feature.search.SearchViewModel
import com.example.foodapp.testutil.FakeCartRepository
import com.example.foodapp.testutil.FakeFavoriteRepository
import com.example.foodapp.testutil.FakeFoodRepository
import com.example.foodapp.testutil.FakeOrderRepository
import com.example.foodapp.testutil.FakeSearchHistoryRepository
import com.example.foodapp.testutil.MainDispatcherRule
import com.example.foodapp.testutil.TestMenuFixtures
import io.mockk.every
import io.mockk.mockk
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class Task9SearchFavoritesReorderUnitTest {

    @get:Rule val mainDispatcherRule = MainDispatcherRule()

    private fun makeSessionManager(
        initialSession: UserSessionState = UserSessionState.Guest,
        initialGen: Long = 1L,
    ): Pair<UserSessionManager, Pair<MutableStateFlow<UserSessionState>, MutableStateFlow<Long>>> {
        val stateFlow = MutableStateFlow(initialSession)
        val genFlow = MutableStateFlow(initialGen)
        val isolationFlow = MutableStateFlow<CartIsolationState>(CartIsolationState.Clear)
        val manager = mockk<UserSessionManager>(relaxed = true)
        every { manager.sessionState } returns stateFlow
        every { manager.sessionGenerationFlow } returns genFlow
        every { manager.cartIsolationState } returns isolationFlow
        every { manager.currentSessionGeneration } answers { genFlow.value }
        return manager to (stateFlow to genFlow)
    }

    private fun customerSession(
        uid: String,
        email: String = "$uid@example.com",
    ): UserSessionState.Customer =
        UserSessionState.Customer(
            user = AuthUser(uid = uid, email = email, displayName = "User $uid"),
            profile =
                UserProfile(
                    uid = uid,
                    fullName = "User $uid",
                    email = email,
                    phone = "0901234567",
                    createdAt = 1_797_000_000_000L,
                ),
        )

    private fun adminSession(uid: String = "admin_1"): UserSessionState.Admin =
        UserSessionState.Admin(
            user = AuthUser(uid = uid, email = "admin@example.com", displayName = "Admin"),
            profile =
                UserProfile(
                    uid = uid,
                    fullName = "Admin",
                    email = "admin@example.com",
                    phone = "0900000000",
                    createdAt = 1_797_000_000_000L,
                ),
        )

    private fun sampleOrder(
        orderId: String = "ord_001",
        userId: String = "uid_a",
        items: List<OrderItem>,
    ): Order {
        val subtotal = items.sumOf { it.lineTotalVnd }
        return Order(
            orderId = orderId,
            userId = userId,
            paymentMethod = PaymentMethod.COD,
            paymentStatus = PaymentStatus.PAID,
            status = OrderStatus.COMPLETED,
            subtotalVnd = subtotal,
            shippingFeeVnd = 15_000L,
            totalAmountVnd = subtotal + 15_000L,
            note = "Giao nhanh",
            createdAt = 1_797_200_000_000L,
            paidAt = 1_797_205_000_000L,
            completedAt = 1_797_205_000_000L,
            deliveryAddress =
                DeliveryAddressSnapshot(
                    addressId = "addr_1",
                    recipientName = "Nguyen Van A",
                    phone = "0901234567",
                    addressLine = "123 Le Loi, Q1",
                ),
            items = items,
            statusHistory = emptyList(),
        )
    }

    @Test
    fun searchEngine_vietnameseAccentInsensitive_dBar_whitespace_andHiddenExclusion() {
        val cats = listOf(TestMenuFixtures.category("cat_1", "Món Việt"))
        val foods =
            listOf(
                TestMenuFixtures.food(
                    id = "f1",
                    categoryId = "cat_1",
                    name = "Phở Bò Đặc Biệt",
                    priceVnd = 65_000L,
                    isActive = true,
                    isAvailable = true,
                ),
                TestMenuFixtures.food(
                    id = "f2",
                    categoryId = "cat_1",
                    name = "Bánh Mì Thịt Đầy Đủ",
                    priceVnd = 35_000L,
                    isActive = true,
                    isAvailable = true,
                ),
                TestMenuFixtures.food(
                    id = "f3",
                    categoryId = "cat_1",
                    name = "Phở Gà Đã Ẩn",
                    priceVnd = 55_000L,
                    isActive = false,
                    isAvailable = true,
                ),
            )

        assertEquals(
            listOf("f1"),
            MenuSearchEngine.filterAndSort(
                    foods,
                    cats,
                    SearchFilterState(query = "  pho   bo DAC biet "),
                )
                .map { it.id },
        )
        assertEquals(
            listOf("f2"),
            MenuSearchEngine.filterAndSort(foods, cats, SearchFilterState(query = "BANH mi day du"))
                .map { it.id },
        )
        // Hidden food must NEVER appear even on exact accented search
        assertTrue(
            MenuSearchEngine.filterAndSort(foods, cats, SearchFilterState(query = "Phở Gà Đã Ẩn"))
                .isEmpty()
        )
    }

    @Test
    fun searchEngine_combinedFilters_andPopularSortWithFallback() {
        val cats =
            listOf(
                TestMenuFixtures.category("cat_1", "Pizza"),
                TestMenuFixtures.category("cat_2", "Burger"),
            )
        val foods =
            listOf(
                TestMenuFixtures.food(
                    id = "f_cheap",
                    categoryId = "cat_1",
                    name = "Pizza Mini",
                    priceVnd = 45_000L,
                    rating = 4.2,
                    isFeatured = false,
                    isAvailable = true,
                ),
                TestMenuFixtures.food(
                    id = "f_mid",
                    categoryId = "cat_1",
                    name = "Pizza Hải Sản",
                    priceVnd = 85_000L,
                    rating = 4.9,
                    isFeatured = true,
                    isAvailable = true,
                ),
                TestMenuFixtures.food(
                    id = "f_oos",
                    categoryId = "cat_1",
                    name = "Pizza Phô Mai",
                    priceVnd = 95_000L,
                    rating = 4.8,
                    isFeatured = true,
                    isAvailable = false,
                ),
                TestMenuFixtures.food(
                    id = "f_exp",
                    categoryId = "cat_2",
                    name = "Burger Wagyu",
                    priceVnd = 145_000L,
                    rating = 4.6,
                    isFeatured = false,
                    isAvailable = true,
                ),
            )

        // Combined category + price 50k..100k + available only
        val combined =
            MenuSearchEngine.filterAndSort(
                foods = foods,
                categories = cats,
                filter =
                    SearchFilterState(
                        categoryId = "cat_1",
                        priceRange = PriceRangeFilter.FROM_50K_TO_100K,
                        availability = FoodAvailabilityFilter.AVAILABLE_ONLY,
                    ),
            )
        assertEquals(listOf("f_mid"), combined.map { it.id })

        // Price ASC & DESC
        assertEquals(
            listOf("f_cheap", "f_mid", "f_oos", "f_exp"),
            MenuSearchEngine.filterAndSort(
                    foods,
                    cats,
                    SearchFilterState(sortOption = FoodSortOption.PRICE_ASC),
                )
                .map { it.id },
        )
        assertEquals(
            listOf("f_exp", "f_oos", "f_mid", "f_cheap"),
            MenuSearchEngine.filterAndSort(
                    foods,
                    cats,
                    SearchFilterState(sortOption = FoodSortOption.PRICE_DESC),
                )
                .map { it.id },
        )

        // POPULAR with BestSelling stats overrides isFeatured
        val withStats =
            MenuSearchEngine.filterAndSort(
                foods = foods,
                categories = cats,
                filter = SearchFilterState(sortOption = FoodSortOption.POPULAR),
                bestSellingCounts = mapOf("f_exp" to 99L, "f_cheap" to 50L),
            )
        assertEquals(listOf("f_exp", "f_cheap", "f_mid", "f_oos"), withStats.map { it.id })

        // POPULAR fallback when BestSelling is empty: isFeatured -> rating -> id
        val fallback =
            MenuSearchEngine.filterAndSort(
                foods = foods,
                categories = cats,
                filter = SearchFilterState(sortOption = FoodSortOption.POPULAR),
                bestSellingCounts = emptyMap(),
            )
        assertEquals(listOf("f_mid", "f_oos", "f_exp", "f_cheap"), fallback.map { it.id })
    }

    @Test
    fun searchViewModel_historyDedupMax10_guestAccountIsolation_andProcessDeathRestore() = runTest {
        val foodRepo = FakeFoodRepository()
        val cat = TestMenuFixtures.category("cat_1", "Pizza")
        val f1 =
            TestMenuFixtures.food(
                id = "food_1",
                categoryId = "cat_1",
                name = "Phở Bò",
                priceVnd = 75_000L,
            )
        foodRepo.emitCategories(DataStreamState.Success(listOf(cat)))
        foodRepo.emitFoods(DataStreamState.Success(listOf(f1)))

        val historyRepo = FakeSearchHistoryRepository()
        val favRepo = FakeFavoriteRepository()
        val (sessionMgr, flows) = makeSessionManager(UserSessionState.Guest, 1L)
        val (sessionFlow, genFlow) = flows
        val toggleFav = ToggleFavoriteUseCase(favRepo, sessionMgr)
        val handle = SavedStateHandle()

        val vm = SearchViewModel(foodRepo, historyRepo, favRepo, toggleFav, sessionMgr, handle)
        val histJob =
            launch(UnconfinedTestDispatcher(testScheduler)) { vm.searchHistory.collect {} }
        val resJob = launch(UnconfinedTestDispatcher(testScheduler)) { vm.resultsState.collect {} }

        // Guest records 12 queries + duplicate normalized query
        val guestToken = vm.currentSessionToken
        for (i in 1..11) {
            vm.submitSearch("Món số $i", guestToken)
        }
        vm.submitSearch("mon so 1", guestToken) // dedupes "Món số 1" and moves to top
        advanceUntilIdle()
        assertEquals(10, vm.searchHistory.value.size)
        assertEquals("mon so 1", vm.searchHistory.value.first())

        // Guest favorite triggers login redirect event
        vm.toggleFavorite("food_1", guestToken)
        assertEquals(SearchEvent.RequireLoginForFavorite, vm.events.first())

        // Switch to Customer A: history is isolated from Guest
        genFlow.value = 2L
        sessionFlow.value = customerSession("uid_a")
        advanceUntilIdle()
        assertTrue(vm.searchHistory.value.isEmpty())

        val tokenA = vm.currentSessionToken
        vm.submitSearch("Phở Bò", tokenA)
        advanceUntilIdle()
        assertEquals(listOf("Phở Bò"), vm.searchHistory.value)

        // Switch to Customer B: cannot see A's history
        genFlow.value = 3L
        sessionFlow.value = customerSession("uid_b")
        advanceUntilIdle()
        assertTrue(vm.searchHistory.value.isEmpty())

        // Process death simulation: filters survive via SavedStateHandle
        val tokenB = vm.currentSessionToken
        vm.onQueryChange("pho", tokenB)
        vm.selectCategory("cat_1", tokenB)
        vm.selectPriceRange(PriceRangeFilter.FROM_50K_TO_100K, tokenB)
        vm.selectSortOption(FoodSortOption.PRICE_DESC, tokenB)
        val recreatedVm =
            SearchViewModel(foodRepo, historyRepo, favRepo, toggleFav, sessionMgr, handle)
        assertEquals("pho", recreatedVm.filterState.value.query)
        assertEquals("cat_1", recreatedVm.filterState.value.categoryId)
        assertEquals(PriceRangeFilter.FROM_50K_TO_100K, recreatedVm.filterState.value.priceRange)
        assertEquals(FoodSortOption.PRICE_DESC, recreatedVm.filterState.value.sortOption)

        // Realtime Admin hide removes item from search immediately
        foodRepo.emitFoods(DataStreamState.Success(listOf(f1.copy(isActive = false))))
        advanceUntilIdle()
        assertEquals(SearchResultsUiState.EmptyMenu, vm.resultsState.value)

        histJob.cancel()
        resJob.cancel()
    }

    @Test
    fun toggleFavorite_doubleTapGuard_offline_adminBlock_andSessionSwitchAbort() = runTest {
        val favRepo = FakeFavoriteRepository()
        val (sessionMgr, flows) = makeSessionManager(customerSession("uid_a"), 10L)
        val (sessionFlow, genFlow) = flows
        val useCase = ToggleFavoriteUseCase(favRepo, sessionMgr)

        // 1. Concurrent double-tap guard
        val gate = CompletableDeferred<Unit>()
        favRepo.onBeforeSetFavorite = { _, _, _ -> gate.await() }
        val firstCall = async { useCase("food_1", targetFavorite = true) }
        advanceUntilIdle()
        val secondCall = useCase("food_1", targetFavorite = true)
        assertEquals(FavoriteWriteResult.AlreadyInProgress, secondCall)
        gate.complete(Unit)
        val firstResult = firstCall.await()
        assertTrue(firstResult is FavoriteWriteResult.Success && firstResult.isFavorite)
        assertEquals(1, favRepo.setFavoriteCallCount)

        // 2. Session switch mid-flight aborts write
        val gate2 = CompletableDeferred<Unit>()
        favRepo.onBeforeSetFavorite = { _, _, _ -> gate2.await() }
        val switchedCall = async { useCase("food_2", targetFavorite = true) }
        advanceUntilIdle()
        genFlow.value = 11L
        sessionFlow.value = customerSession("uid_b")
        gate2.complete(Unit)
        assertEquals(FavoriteWriteResult.Unauthorized, switchedCall.await())
        assertFalse(favRepo.currentFavorites("uid_a").any { it.foodId == "food_2" })
        assertFalse(favRepo.currentFavorites("uid_b").any { it.foodId == "food_2" })

        // 3. Offline returns NetworkError
        favRepo.onBeforeSetFavorite = null
        favRepo.isOnline = false
        assertEquals(FavoriteWriteResult.NetworkError, useCase("food_3", targetFavorite = true))

        // 4. Admin blocked from favoriting
        favRepo.isOnline = true
        genFlow.value = 12L
        sessionFlow.value = adminSession()
        assertEquals(FavoriteWriteResult.Unauthorized, useCase("food_3", targetFavorite = true))

        // 5. Guest returns Unauthenticated
        genFlow.value = 13L
        sessionFlow.value = UserSessionState.Guest
        assertEquals(FavoriteWriteResult.Unauthenticated, useCase("food_3", targetFavorite = true))
    }

    @Test
    fun favoritesViewModel_handlesOosAndHiddenItems_andAllowsRemovingHiddenFavorite() = runTest {
        val foodRepo = FakeFoodRepository()
        val cat = TestMenuFixtures.category("cat_1", "Pizza")
        val fActiveOos =
            TestMenuFixtures.food(
                id = "food_oos",
                categoryId = "cat_1",
                name = "Pizza Hết",
                priceVnd = 80_000L,
                isAvailable = false,
            )
        val fHidden =
            TestMenuFixtures.food(
                id = "food_hidden",
                categoryId = "cat_1",
                name = "Pizza Ẩn",
                priceVnd = 90_000L,
                isActive = false,
            )
        foodRepo.emitCategories(DataStreamState.Success(listOf(cat)))
        foodRepo.emitFoods(DataStreamState.Success(listOf(fActiveOos, fHidden)))

        val favRepo = FakeFavoriteRepository()
        favRepo.seedFavorites(
            "uid_a",
            listOf(FavoriteRecord("food_oos", 2000L), FavoriteRecord("food_hidden", 1000L)),
        )
        val (sessionMgr, _) = makeSessionManager(customerSession("uid_a"), 1L)
        val toggleFav = ToggleFavoriteUseCase(favRepo, sessionMgr)
        val vm = FavoritesViewModel(favRepo, foodRepo, toggleFav, sessionMgr)
        val job = launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        advanceUntilIdle()

        val content = vm.uiState.value as FavoritesUiState.Content
        assertEquals(listOf("food_oos"), content.activeItems.map { it.food.id })
        assertFalse(content.activeItems.first().food.isAvailable)
        assertEquals(listOf("food_hidden"), content.unavailableItems.map { it.foodId })

        // Owner can remove hidden favorite
        vm.removeFavorite("food_hidden")
        advanceUntilIdle()
        val updated = vm.uiState.value as FavoritesUiState.Content
        assertTrue(updated.unavailableItems.isEmpty())
        assertEquals(1, updated.activeItems.size)
        job.cancel()
    }

    @Test
    fun reorderUseCases_reconcilesPriceOosHiddenCap_mergesAtomically_andBlocksPendingOrMidFlightChange() =
        runTest {
            val foodRepo = FakeFoodRepository()
            val cartRepo = FakeCartRepository()
            val orderRepo = FakeOrderRepository()
            val (sessionMgr, flows) = makeSessionManager(customerSession("uid_a"), 5L)
            val (sessionFlow, genFlow) = flows

            val cat = TestMenuFixtures.category("cat_1", "Pizza")
            val fAvail =
                TestMenuFixtures.food(
                    id = "f_avail",
                    categoryId = "cat_1",
                    name = "Pizza A",
                    priceVnd = 80_000L,
                )
            val fRepriced =
                TestMenuFixtures.food(
                    id = "f_price",
                    categoryId = "cat_1",
                    name = "Pizza B",
                    priceVnd = 95_000L,
                )
            val fOos =
                TestMenuFixtures.food(
                    id = "f_oos",
                    categoryId = "cat_1",
                    name = "Pizza C",
                    priceVnd = 70_000L,
                    isAvailable = false,
                )
            val fHidden =
                TestMenuFixtures.food(
                    id = "f_hide",
                    categoryId = "cat_1",
                    name = "Pizza D",
                    priceVnd = 60_000L,
                    isActive = false,
                )
            val fCap =
                TestMenuFixtures.food(
                    id = "f_cap",
                    categoryId = "cat_1",
                    name = "Pizza E",
                    priceVnd = 50_000L,
                )
            foodRepo.emitCategories(DataStreamState.Success(listOf(cat)))
            foodRepo.emitFoods(
                DataStreamState.Success(listOf(fAvail, fRepriced, fOos, fHidden, fCap))
            )
            foodRepo.emitMenuSyncState(MenuSyncState.Verified(1L))

            // Seed existing account cart: 1 existing line + 98 qty of fCap (cap is 99 -> only 1
            // addable)
            val ownerA = CartOwner.Account("uid_a")
            cartRepo.addItem(ownerA, fAvail, 1, "ít cay")
            cartRepo.addItem(ownerA, fCap, 98, "")

            val oldOrder =
                sampleOrder(
                    orderId = "ord_hist_1",
                    userId = "uid_a",
                    items =
                        listOf(
                            OrderItem(
                                "item_0",
                                "f_avail",
                                "Pizza A",
                                "",
                                80_000L,
                                2,
                                "  ít cay ",
                                160_000L,
                            ),
                            OrderItem(
                                "item_1",
                                "f_price",
                                "Pizza B Old",
                                "",
                                89_000L,
                                1,
                                "nhiều phô mai",
                                89_000L,
                            ),
                            OrderItem("item_2", "f_oos", "Pizza C", "", 70_000L, 1, "", 70_000L),
                            OrderItem("item_3", "f_hide", "Pizza D", "", 60_000L, 1, "", 60_000L),
                            OrderItem("item_4", "f_cap", "Pizza E", "", 50_000L, 3, "", 150_000L),
                        ),
                )

            val buildPreview = BuildReorderPreviewUseCase(foodRepo, cartRepo, orderRepo, sessionMgr)
            val confirmReorder =
                ConfirmReorderUseCase(foodRepo, cartRepo, orderRepo, sessionMgr, buildPreview)

            val previewRes = buildPreview(oldOrder) as ReorderPreviewResult.Ready
            val preview = previewRes.preview
            assertTrue(preview.hasExistingCartItems)
            assertFalse(preview.hasActivePendingCheckout)
            assertEquals(ReorderItemStatus.AVAILABLE, preview.items[0].status)
            assertEquals(ReorderItemStatus.PRICE_CHANGED, preview.items[1].status)
            assertEquals(95_000L, preview.items[1].effectiveUnitPriceVnd)
            assertEquals(ReorderItemStatus.OUT_OF_STOCK, preview.items[2].status)
            assertEquals(ReorderItemStatus.HIDDEN_OR_REMOVED, preview.items[3].status)
            assertEquals(ReorderItemStatus.QUANTITY_CAPPED, preview.items[4].status)
            assertEquals(1, preview.items[4].addableQuantity)

            // Menu price changes mid-dialog -> confirm returns MenuChangedNeedsReview and does NOT
            // mutate cart
            foodRepo.emitFoods(
                DataStreamState.Success(
                    listOf(fAvail, fRepriced.copy(priceVnd = 99_000L), fOos, fHidden, fCap)
                )
            )
            val changedRes = confirmReorder(oldOrder, preview)
            assertTrue(changedRes is ReorderExecutionResult.MenuChangedNeedsReview)
            assertEquals(2, cartRepo.getCartSnapshot(ownerA).size) // unchanged!

            // Confirm refreshed preview -> merges atomically into existing cart!
            val refreshedPreview =
                (changedRes as ReorderExecutionResult.MenuChangedNeedsReview).refreshedPreview
            val commitRes =
                confirmReorder(oldOrder, refreshedPreview) as ReorderExecutionResult.Success
            assertEquals(3, commitRes.summary.addedLineCount)
            assertEquals(4, commitRes.summary.addedTotalQuantity) // 2 + 1 + 1

            val finalCart = cartRepo.getCartSnapshot(ownerA)
            assertEquals(
                3,
                finalCart.first { it.foodId == "f_avail" && it.note == "ít cay" }.quantity,
            )
            assertEquals(99_000L, finalCart.first { it.foodId == "f_price" }.unitPriceVnd)
            assertEquals("nhiều phô mai", finalCart.first { it.foodId == "f_price" }.note)
            assertEquals(99, finalCart.first { it.foodId == "f_cap" }.quantity)
            assertFalse(finalCart.any { it.foodId == "f_oos" || it.foodId == "f_hide" })
            // Old order snapshot remains untouched
            assertEquals(89_000L, oldOrder.items[1].unitPriceVnd)

            // Active PendingCheckout blocks reorder
            orderRepo.preparePendingCheckout(
                PendingCheckout(
                    orderId = "pending_1",
                    uid = "uid_a",
                    ownerKey = ownerA.storageKey,
                    requestId = "req_1",
                    state = PendingCheckoutState.SUBMITTING,
                    deliveryAddress =
                        DeliveryAddressSnapshot(
                            addressId = "addr_1",
                            recipientName = "A",
                            phone = "0901234567",
                            addressLine = "Addr",
                        ),
                    orderNote = "",
                    paymentMethod = PaymentMethod.COD,
                    subtotalVnd = 80_000L,
                    shippingFeeVnd = 15_000L,
                    totalAmountVnd = 95_000L,
                    freeShippingThresholdVnd = 150_000L,
                    minimumOrderVnd = 30_000L,
                    contentFingerprint = "fp",
                    items = emptyList(),
                    createdAt = 1L,
                    updatedAt = 1L,
                )
            )
            val blockedPreview = (buildPreview(oldOrder) as ReorderPreviewResult.Ready).preview
            assertTrue(blockedPreview.hasActivePendingCheckout)
            assertFalse(blockedPreview.canConfirm)
            assertEquals(
                ReorderExecutionResult.PendingCheckoutBlocked,
                confirmReorder(oldOrder, blockedPreview),
            )

            // Session switch to User B blocks reorder of A's order
            genFlow.value = 6L
            sessionFlow.value = customerSession("uid_b")
            assertEquals(ReorderPreviewResult.Unauthorized, buildPreview(oldOrder))
        }

    @Test
    fun customerOrdersAndOrderDetailViewModel_reorderNavigatesToCart_andBlocksAdmin() = runTest {
        val foodRepo = FakeFoodRepository()
        val cartRepo = FakeCartRepository()
        val orderRepo = FakeOrderRepository()
        val (sessionMgr, flows) = makeSessionManager(customerSession("uid_a"), 1L)
        val (sessionFlow, genFlow) = flows

        val cat = TestMenuFixtures.category("cat_1", "Pizza")
        val f1 =
            TestMenuFixtures.food(
                id = "f1",
                categoryId = "cat_1",
                name = "Pizza A",
                priceVnd = 89_000L,
            )
        foodRepo.emitCategories(DataStreamState.Success(listOf(cat)))
        foodRepo.emitFoods(DataStreamState.Success(listOf(f1)))
        val order =
            sampleOrder(
                orderId = "ord_vm_1",
                userId = "uid_a",
                items = listOf(OrderItem("item_0", "f1", "Pizza A", "", 89_000L, 2, "", 178_000L)),
            )
        orderRepo.seedServerOrder(order)

        val buildPreview = BuildReorderPreviewUseCase(foodRepo, cartRepo, orderRepo, sessionMgr)
        val confirmReorder =
            ConfirmReorderUseCase(foodRepo, cartRepo, orderRepo, sessionMgr, buildPreview)
        val ordersVm = CustomerOrdersViewModel(sessionMgr, orderRepo, buildPreview, confirmReorder)

        ordersVm.requestReorder(order)
        advanceUntilIdle()
        assertTrue(ordersVm.reorderUiState.value is ReorderUiState.Preview)

        ordersVm.confirmReorder()
        advanceUntilIdle()
        val event = ordersVm.events.first()
        assertTrue(event is CustomerOrdersEvent.NavigateToCart)
        assertEquals(2, cartRepo.getCartSnapshot(CartOwner.Account("uid_a")).first().quantity)

        // Admin on OrderDetailViewModel cannot trigger reorder
        genFlow.value = 2L
        sessionFlow.value = adminSession()
        val detailVm =
            OrderDetailViewModel(
                savedStateHandle = SavedStateHandle(mapOf("orderId" to "ord_vm_1")),
                userSessionManager = sessionMgr,
                orderRepository = orderRepo,
                foodRepository = foodRepo,
                updateOrderStatusUseCase = UpdateOrderStatusUseCase(orderRepo, sessionMgr),
                buildReorderPreviewUseCase = buildPreview,
                confirmReorderUseCase = confirmReorder,
            )
        val detailJob =
            launch(UnconfinedTestDispatcher(testScheduler)) { detailVm.uiState.collect {} }
        advanceUntilIdle()
        detailVm.requestReorder()
        advanceUntilIdle()
        assertEquals(ReorderUiState.Idle, detailVm.reorderUiState.value)
        detailJob.cancel()
    }

    @Test
    fun task91_p201_searchViewModel_isolatesQueryAndSavedStateAcrossSessionsAndZeroCollectors() =
        runTest {
            val foodRepo = FakeFoodRepository()
            val historyRepo = FakeSearchHistoryRepository()
            val favRepo = FakeFavoriteRepository()
            val (sessionMgr, flows) = makeSessionManager(UserSessionState.Guest, 1L)
            val (sessionFlow, genFlow) = flows
            val toggleFav = ToggleFavoriteUseCase(favRepo, sessionMgr)
            val handle = SavedStateHandle()

            // Zero UI collectors attached!
            val vm = SearchViewModel(foodRepo, historyRepo, favRepo, toggleFav, sessionMgr, handle)
            advanceUntilIdle()

            // 1. Guest sets query & filter -> Guest -> Customer A must reset immediately
            val guestToken = vm.currentSessionToken
            vm.onQueryChange("guest_secret", guestToken)
            vm.selectCategory("cat_guest", guestToken)
            assertEquals("guest_secret", vm.filterState.value.query)
            assertEquals("guest_secret", handle.get<String>(SearchViewModel.KEY_QUERY))

            genFlow.value = 2L
            sessionFlow.value = customerSession("uid_a")
            advanceUntilIdle()
            assertEquals("", vm.filterState.value.query)
            assertEquals(null, vm.filterState.value.categoryId)
            assertEquals(null, handle.get<String>(SearchViewModel.KEY_QUERY))

            // 2. Customer A sets query -> switch to Customer B must scrub both flow & handle
            val tokenA1 = vm.currentSessionToken
            vm.onQueryChange("private_query_a", tokenA1)
            vm.selectPriceRange(PriceRangeFilter.OVER_100K, tokenA1)
            assertEquals("private_query_a", vm.filterState.value.query)

            genFlow.value = 3L
            sessionFlow.value = customerSession("uid_b")
            advanceUntilIdle()
            assertEquals("", vm.filterState.value.query)
            assertEquals(PriceRangeFilter.ALL, vm.filterState.value.priceRange)
            assertEquals(null, handle.get<String>(SearchViewModel.KEY_QUERY))

            // 3. Customer B -> Guest must scrub
            val tokenB = vm.currentSessionToken
            vm.onQueryChange("private_query_b", tokenB)
            genFlow.value = 4L
            sessionFlow.value = UserSessionState.Guest
            advanceUntilIdle()
            assertEquals("", vm.filterState.value.query)
            assertEquals(null, handle.get<String>(SearchViewModel.KEY_QUERY))

            // 4. Logout & re-login SAME UID (generation bumped) must NOT carry stale query
            genFlow.value = 5L
            sessionFlow.value = customerSession("uid_a")
            advanceUntilIdle()
            vm.onQueryChange("before_logout_a", vm.currentSessionToken)
            genFlow.value = 6L
            sessionFlow.value = UserSessionState.Guest
            advanceUntilIdle()
            assertEquals("", vm.filterState.value.query)
            genFlow.value = 7L
            sessionFlow.value = customerSession("uid_a")
            advanceUntilIdle()
            assertEquals("", vm.filterState.value.query)

            // 5. Process death recreation for SAME owner through Initializing -> VerifyingRole ->
            // A:
            // Must NOT replay A's query during Initializing/VerifyingRole, then restores once A
            // confirms!
            val tokenA2 = vm.currentSessionToken
            vm.onQueryChange("restore_me_a", tokenA2)
            vm.selectSortOption(FoodSortOption.PRICE_ASC, tokenA2)
            val savedSnapshot =
                SavedStateHandle(handle.keys().associateWith { handle.get<Any?>(it) })

            val (recreateMgr, recreateFlows) = makeSessionManager(UserSessionState.Initializing, 1L)
            val (recSession, recGen) = recreateFlows
            val recreatedSame =
                SearchViewModel(
                    foodRepo,
                    historyRepo,
                    favRepo,
                    ToggleFavoriteUseCase(favRepo, recreateMgr),
                    recreateMgr,
                    savedSnapshot,
                )
            // No StateFlow replay leak while unconfirmed
            assertEquals("", recreatedSame.filterState.value.query)
            recGen.value = 2L
            recSession.value =
                UserSessionState.VerifyingRole(AuthUser("uid_a", "uid_a@example.com", "User A"))
            advanceUntilIdle()
            assertEquals("", recreatedSame.filterState.value.query)
            // Once confirmed as same owner uid_a -> restores draft!
            recGen.value = 3L
            recSession.value = customerSession("uid_a")
            advanceUntilIdle()
            assertEquals("restore_me_a", recreatedSame.filterState.value.query)
            assertEquals(FoodSortOption.PRICE_ASC, recreatedSame.filterState.value.sortOption)

            // 6. Process death recreation where DIFFERENT owner uid_b logs in -> scrubbed!
            val savedForOther =
                SavedStateHandle(handle.keys().associateWith { handle.get<Any?>(it) })
            val (otherMgr, otherFlows) = makeSessionManager(UserSessionState.Initializing, 1L)
            val (otherSession, otherGen) = otherFlows
            val recreatedOther =
                SearchViewModel(
                    foodRepo,
                    historyRepo,
                    favRepo,
                    ToggleFavoriteUseCase(favRepo, otherMgr),
                    otherMgr,
                    savedForOther,
                )
            assertEquals("", recreatedOther.filterState.value.query)
            otherGen.value = 2L
            otherSession.value = customerSession("uid_b")
            advanceUntilIdle()
            assertEquals("", recreatedOther.filterState.value.query)
            assertEquals(null, savedForOther.get<String>(SearchViewModel.KEY_QUERY))

            // 7. Immediate recreation when already logged in as uid_b -> scrubbed synchronously!
            val immediateHandle =
                SavedStateHandle(handle.keys().associateWith { handle.get<Any?>(it) })
            val (bMgr, _) = makeSessionManager(customerSession("uid_b"), 10L)
            val immediateVm =
                SearchViewModel(
                    foodRepo,
                    historyRepo,
                    favRepo,
                    ToggleFavoriteUseCase(favRepo, bMgr),
                    bMgr,
                    immediateHandle,
                )
            assertEquals("", immediateVm.filterState.value.query)
            assertEquals(null, immediateHandle.get<String>(SearchViewModel.KEY_QUERY))
        }

    @Test
    fun task91_p202_confirmReorder_blocksWhenPendingCheckoutAppearsDuringVerify() = runTest {
        val foodRepo = FakeFoodRepository()
        val cartRepo = FakeCartRepository()
        val orderRepo = FakeOrderRepository()
        val (sessionMgr, _) = makeSessionManager(customerSession("uid_a"), 1L)

        val cat = TestMenuFixtures.category("cat_1", "Pizza")
        val f1 =
            TestMenuFixtures.food(
                id = "f1",
                categoryId = "cat_1",
                name = "Pizza A",
                priceVnd = 80_000L,
            )
        foodRepo.emitCategories(DataStreamState.Success(listOf(cat)))
        foodRepo.emitFoods(DataStreamState.Success(listOf(f1)))
        foodRepo.emitMenuSyncState(MenuSyncState.Verified(1L))

        val order =
            sampleOrder(
                orderId = "ord_mid_pending",
                userId = "uid_a",
                items =
                    listOf(
                        OrderItem("item_0", "f1", "Pizza A", "", 80_000L, 3, "không hành", 240_000L)
                    ),
            )
        val buildPreview = BuildReorderPreviewUseCase(foodRepo, cartRepo, orderRepo, sessionMgr)
        val confirmReorder =
            ConfirmReorderUseCase(foodRepo, cartRepo, orderRepo, sessionMgr, buildPreview)

        val preview = (buildPreview(order) as ReorderPreviewResult.Ready).preview
        assertFalse(preview.hasActivePendingCheckout)

        // Simulate a PendingCheckout(SUBMITTING) created while verifyOrderableFoodForCart is in
        // flight
        foodRepo.onVerifyFoodForCart = { _ ->
            orderRepo.preparePendingCheckout(
                PendingCheckout(
                    orderId = "pending_mid_1",
                    uid = "uid_a",
                    ownerKey = CartOwner.Account("uid_a").storageKey,
                    requestId = "req_mid_1",
                    state = PendingCheckoutState.SUBMITTING,
                    deliveryAddress = DeliveryAddressSnapshot("a1", "A", "0901234567", "Addr"),
                    orderNote = "",
                    paymentMethod = PaymentMethod.COD,
                    subtotalVnd = 80_000L,
                    shippingFeeVnd = 15_000L,
                    totalAmountVnd = 95_000L,
                    freeShippingThresholdVnd = 150_000L,
                    minimumOrderVnd = 30_000L,
                    contentFingerprint = "fp_mid",
                    items = emptyList(),
                    createdAt = 1L,
                    updatedAt = 1L,
                )
            )
            FoodVerificationResult.Orderable(
                food = f1,
                verifiedSyncGeneration = 1L,
                verificationEpoch = foodRepo.verificationEpoch,
                foodMutationEpoch = foodRepo.foodMutationEpoch("f1"),
            )
        }

        val result = confirmReorder(order, preview)
        assertEquals(ReorderExecutionResult.PendingCheckoutBlocked, result)
        assertTrue(cartRepo.getCartSnapshot(CartOwner.Account("uid_a")).isEmpty())
    }

    @Test
    fun task91_p203_reorderPreview_preservesSimultaneousPriceChangeAndQuantityCapAndEdgeCases() =
        runTest {
            val foodRepo = FakeFoodRepository()
            val cartRepo = FakeCartRepository()
            val orderRepo = FakeOrderRepository()
            val (sessionMgr, _) = makeSessionManager(customerSession("uid_a"), 1L)

            val cat = TestMenuFixtures.category("cat_1", "Món Việt")
            val fCapRepriced =
                TestMenuFixtures.food(
                    id = "f_cap_price",
                    categoryId = "cat_1",
                    name = "Bún Bò Huế",
                    priceVnd = 68_000L,
                )
            val fFullRepriced =
                TestMenuFixtures.food(
                    id = "f_full_price",
                    categoryId = "cat_1",
                    name = "Phở Bò",
                    priceVnd = 75_000L,
                )
            foodRepo.emitCategories(DataStreamState.Success(listOf(cat)))
            foodRepo.emitFoods(DataStreamState.Success(listOf(fCapRepriced, fFullRepriced)))
            foodRepo.emitMenuSyncState(MenuSyncState.Verified(1L))

            val owner = CartOwner.Account("uid_a")
            // Cart has 98 of fCapRepriced (cap=99 -> addable=1) and 99 of fFullRepriced
            // (limit reached -> addable=0)
            cartRepo.addItem(owner, fCapRepriced.copy(priceVnd = 50_000L), 98, "")
            cartRepo.addItem(owner, fFullRepriced.copy(priceVnd = 60_000L), 99, "")

            val order =
                sampleOrder(
                    orderId = "ord_p203_dual",
                    userId = "uid_a",
                    items =
                        listOf(
                            OrderItem(
                                "item_0",
                                "f_cap_price",
                                "Bún Bò Huế",
                                "",
                                50_000L,
                                3,
                                "",
                                150_000L,
                            ),
                            OrderItem(
                                "item_1",
                                "f_full_price",
                                "Phở Bò",
                                "",
                                60_000L,
                                2,
                                "",
                                120_000L,
                            ),
                        ),
                )

            val buildPreview = BuildReorderPreviewUseCase(foodRepo, cartRepo, orderRepo, sessionMgr)
            val confirmReorder =
                ConfirmReorderUseCase(foodRepo, cartRepo, orderRepo, sessionMgr, buildPreview)

            val preview = (buildPreview(order) as ReorderPreviewResult.Ready).preview
            val item0 = preview.items[0]
            assertTrue(item0.isPriceChanged)
            assertTrue(item0.isQuantityCapped)
            assertEquals(ReorderItemStatus.PRICE_CHANGED, item0.status)
            assertEquals(98, item0.existingCartQuantity)
            assertEquals(1, item0.addableQuantity)
            assertEquals(68_000L, item0.effectiveUnitPriceVnd)
            assertEquals(1, preview.quantityCappedItems.size)
            assertEquals(2, preview.priceChangedItems.size)
            assertEquals(68_000L, preview.estimatedAdditionSubtotalVnd)

            val item1 = preview.items[1]
            assertEquals(ReorderItemStatus.QUANTITY_LIMIT_REACHED, item1.status)
            assertTrue(item1.isPriceChanged)
            assertFalse(item1.isQuantityCapped)
            assertEquals(0, item1.addableQuantity)

            // Cart must remain untouched before user confirms
            assertEquals(
                98,
                cartRepo.getCartSnapshot(owner).first { it.foodId == "f_cap_price" }.quantity,
            )

            // Further mid-dialog price change -> MenuChangedNeedsReview, cart untouched
            foodRepo.emitFoods(
                DataStreamState.Success(
                    listOf(fCapRepriced.copy(priceVnd = 72_000L), fFullRepriced)
                )
            )
            val midChanged = confirmReorder(order, preview)
            assertTrue(midChanged is ReorderExecutionResult.MenuChangedNeedsReview)
            assertEquals(
                98,
                cartRepo.getCartSnapshot(owner).first { it.foodId == "f_cap_price" }.quantity,
            )

            // Confirm refreshed preview -> adds exactly 1 at 72.000đ -> cart reaches 99!
            val refreshed =
                (midChanged as ReorderExecutionResult.MenuChangedNeedsReview).refreshedPreview
            assertEquals(72_000L, refreshed.estimatedAdditionSubtotalVnd)
            val commit = confirmReorder(order, refreshed) as ReorderExecutionResult.Success
            assertEquals(1, commit.summary.addedLineCount)
            assertEquals(1, commit.summary.addedTotalQuantity)
            val lineAfter = cartRepo.getCartSnapshot(owner).first { it.foodId == "f_cap_price" }
            assertEquals(99, lineAfter.quantity)
            assertEquals(72_000L, lineAfter.unitPriceVnd)
        }

    @Test
    fun task92_p201_searchViewModel_zeroCollectorReplayAfter15s_delayedDataStore_andSameOwnerContinuity() =
        runTest {
            val foodRepo = FakeFoodRepository()
            val cat = TestMenuFixtures.category("cat_1", "Món Việt")
            val f1 =
                TestMenuFixtures.food(
                    id = "food_1",
                    categoryId = "cat_1",
                    name = "Phở Bò",
                    priceVnd = 75_000L,
                )
            val f2 =
                TestMenuFixtures.food(
                    id = "food_2",
                    categoryId = "cat_1",
                    name = "Bún Chả",
                    priceVnd = 65_000L,
                )
            foodRepo.emitCategories(DataStreamState.Success(listOf(cat)))
            foodRepo.emitFoods(DataStreamState.Success(listOf(f1, f2)))

            val historyDelegate = FakeSearchHistoryRepository()
            val historySubscribeCount = AtomicInteger(0)
            var delayHistoryScope: String? = null
            val historyRepo =
                object : SearchHistoryRepository by historyDelegate {
                    override fun observeHistory(scopeKey: String): Flow<List<String>> = flow {
                        historySubscribeCount.incrementAndGet()
                        if (scopeKey == delayHistoryScope) delay(500L)
                        historyDelegate.observeHistory(scopeKey).collect { emit(it) }
                    }
                }

            val favDelegate = FakeFavoriteRepository()
            val favSubscribeCount = AtomicInteger(0)
            var delayFavUid: String? = null
            val favRepo =
                object : FavoriteRepository by favDelegate {
                    override fun observeFavorites(
                        uid: String
                    ): Flow<DataStreamState<List<FavoriteRecord>>> = flow {
                        favSubscribeCount.incrementAndGet()
                        if (uid == delayFavUid) delay(500L)
                        favDelegate.observeFavorites(uid).collect { emit(it) }
                    }

                    override fun observeFavoriteIds(uid: String): Flow<Set<String>> =
                        observeFavorites(uid).map { state ->
                            if (state is DataStreamState.Success) {
                                state.data.mapTo(LinkedHashSet()) { it.foodId }
                            } else {
                                emptySet()
                            }
                        }
                }

            val (sessionMgr, flows) = makeSessionManager(customerSession("uid_a"), 1L)
            val (sessionFlow, genFlow) = flows
            val vm =
                SearchViewModel(
                    foodRepo,
                    historyRepo,
                    favRepo,
                    ToggleFavoriteUseCase(favRepo, sessionMgr),
                    sessionMgr,
                    SavedStateHandle(),
                )

            // 1. Customer A builds history & favorite while collected
            val histJob1 =
                launch(UnconfinedTestDispatcher(testScheduler)) { vm.searchHistory.collect {} }
            val favJob1 =
                launch(UnconfinedTestDispatcher(testScheduler)) { vm.favoriteFoodIds.collect {} }
            advanceUntilIdle()
            val tokenA = vm.currentSessionToken
            vm.submitSearch("Phở Bò", tokenA)
            vm.toggleFavorite("food_1", tokenA)
            advanceUntilIdle()
            assertEquals(listOf("Phở Bò"), vm.searchHistory.value)
            assertEquals(setOf("food_1"), vm.favoriteFoodIds.value)
            val initialHistSubs = historySubscribeCount.get()
            val initialFavSubs = favSubscribeCount.get()

            // 2. Short resubscription (<5s) for SAME owner/generation keeps valid data without
            // spawning extra listeners
            histJob1.cancel()
            favJob1.cancel()
            advanceTimeBy(1_000L)
            val histJobSame =
                launch(UnconfinedTestDispatcher(testScheduler)) { vm.searchHistory.collect {} }
            val favJobSame =
                launch(UnconfinedTestDispatcher(testScheduler)) { vm.favoriteFoodIds.collect {} }
            advanceUntilIdle()
            assertEquals(listOf("Phở Bò"), vm.searchHistory.value)
            assertEquals(setOf("food_1"), vm.favoriteFoodIds.value)
            assertEquals(initialHistSubs, historySubscribeCount.get())
            assertEquals(initialFavSubs, favSubscribeCount.get())

            // 3. Stop all collectors for 15s (> WhileSubscribed 5s), then switch A -> B:
            // Both .value (before advanceUntilIdle) and .first() must NEVER replay A's data!
            histJobSame.cancel()
            favJobSame.cancel()
            advanceTimeBy(15_000L)
            advanceUntilIdle()

            historyDelegate.recordQuery("user_uid_b", "Bún Chả")
            favDelegate.seedFavorites("uid_b", listOf(FavoriteRecord("food_2", 2_000L)))
            delayHistoryScope = "user_uid_b"
            delayFavUid = "uid_b"

            genFlow.value = 2L
            sessionFlow.value = customerSession("uid_b")
            // Synchronous check BEFORE any coroutine runs
            assertEquals("", vm.filterState.value.query)
            assertEquals(emptyList<String>(), vm.searchHistory.value)
            assertEquals(emptySet<String>(), vm.favoriteFoodIds.value)
            advanceUntilIdle()
            assertEquals(emptyList<String>(), vm.searchHistory.first())
            assertEquals(emptySet<String>(), vm.favoriteFoodIds.first())

            // 4. Delayed DataStore/RTDB read (500ms) while collectors are active:
            // Must emit safe empty state at t=0..100ms, never A's data, then B's data at t=500ms
            val collectedHist = mutableListOf<List<String>>()
            val collectedFavs = mutableListOf<Set<String>>()
            val histJobB =
                launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.searchHistory.collect { collectedHist.add(it) }
                }
            val favJobB =
                launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.favoriteFoodIds.collect { collectedFavs.add(it) }
                }
            advanceTimeBy(100L)
            assertEquals(emptyList<String>(), vm.searchHistory.value)
            assertEquals(emptySet<String>(), vm.favoriteFoodIds.value)
            assertTrue(collectedHist.none { "Phở Bò" in it })
            assertTrue(collectedFavs.none { "food_1" in it })

            advanceTimeBy(500L)
            advanceUntilIdle()
            assertEquals(listOf("Bún Chả"), vm.searchHistory.value)
            assertEquals(setOf("food_2"), vm.favoriteFoodIds.value)
            assertTrue(collectedHist.none { "Phở Bò" in it })
            assertTrue(collectedFavs.none { "food_1" in it })

            // 5. Logout & re-login SAME UID (uid_b gen=2 -> Guest gen=3 -> uid_b gen=4) after 15s
            // idle must NOT replay pre-logout cached state on first emission
            histJobB.cancel()
            favJobB.cancel()
            advanceTimeBy(15_000L)
            advanceUntilIdle()
            genFlow.value = 3L
            sessionFlow.value = UserSessionState.Guest
            advanceUntilIdle()
            genFlow.value = 4L
            sessionFlow.value = customerSession("uid_b")
            assertEquals(emptyList<String>(), vm.searchHistory.value)
            assertEquals(emptySet<String>(), vm.favoriteFoodIds.value)
            assertEquals(emptyList<String>(), vm.searchHistory.first())
            assertEquals(emptySet<String>(), vm.favoriteFoodIds.first())
        }

    @Test
    fun task92_p202_searchViewModel_blocksInstantSubmitAndStaleHistoryCallbacksAcrossRapidSwitches() =
        runTest {
            val foodRepo = FakeFoodRepository()
            val cat = TestMenuFixtures.category("cat_1", "Món Việt")
            val f1 =
                TestMenuFixtures.food(
                    id = "food_1",
                    categoryId = "cat_1",
                    name = "Phở Bò",
                    priceVnd = 75_000L,
                )
            foodRepo.emitCategories(DataStreamState.Success(listOf(cat)))
            foodRepo.emitFoods(DataStreamState.Success(listOf(f1)))

            val historyRepo = FakeSearchHistoryRepository()
            val favRepo = FakeFavoriteRepository()
            val (sessionMgr, flows) = makeSessionManager(customerSession("uid_a"), 1L)
            val (sessionFlow, genFlow) = flows
            val handle = SavedStateHandle()
            val vm =
                SearchViewModel(
                    foodRepo,
                    historyRepo,
                    favRepo,
                    ToggleFavoriteUseCase(favRepo, sessionMgr),
                    sessionMgr,
                    handle,
                )
            val histJob =
                launch(UnconfinedTestDispatcher(testScheduler)) { vm.searchHistory.collect {} }
            advanceUntilIdle()

            // Customer A submits "Phở Bò"
            val tokenA1 = vm.currentSessionToken
            vm.submitSearch("Phở Bò", tokenA1)
            advanceUntilIdle()
            assertEquals("Phở Bò", vm.filterState.value.query)
            assertEquals(listOf("Phở Bò"), vm.searchHistory.value)

            // Seed B's own legitimate history in storage
            historyRepo.recordQuery("user_uid_b", "Sushi Cá Hồi")

            // 1. Instant switch A -> B WITHOUT advanceUntilIdle(): stale submitSearch(tokenA1) must
            // NOT read A's query or record it into B
            genFlow.value = 2L
            sessionFlow.value = customerSession("uid_b")
            vm.submitSearch(expectedSession = tokenA1)
            advanceUntilIdle()
            assertEquals("", vm.filterState.value.query)
            assertEquals(listOf("Sushi Cá Hồi"), historyRepo.observeHistory("user_uid_b").first())

            // 2. Stale explicit submit / onQueryChange / selectHistoryItem / removeHistoryItem /
            // clearHistory right on rapid switch without advanceUntilIdle() are all rejected
            genFlow.value = 3L
            sessionFlow.value = customerSession("uid_a")
            advanceUntilIdle()
            val tokenA3 = vm.currentSessionToken
            vm.onQueryChange("Bún Bò Riêng Tư A", tokenA3)

            genFlow.value = 4L
            sessionFlow.value = customerSession("uid_b")
            // Stale call carrying tokenA3 detects transition, scrubs draft, and is rejected
            vm.onQueryChange("Bún Bò Riêng Tư A+", tokenA3)
            assertEquals("", vm.filterState.value.query)

            // Switch back to A -> rapid switch to B -> stale clearHistory(tokenA5) must NOT wipe
            // B's
            // history
            genFlow.value = 5L
            sessionFlow.value = customerSession("uid_a")
            advanceUntilIdle()
            val tokenA5 = vm.currentSessionToken
            genFlow.value = 6L
            sessionFlow.value = customerSession("uid_b")
            vm.clearHistory(tokenA5)
            advanceUntilIdle()
            assertEquals(listOf("Sushi Cá Hồi"), historyRepo.observeHistory("user_uid_b").first())

            // 3. Post-collector stale UI lambda tapping A's old chip "Phở Bò" while under B
            // must be rejected both by session token and live history check
            vm.selectHistoryItem("Phở Bò", tokenA5)
            vm.removeHistoryItem("Phở Bò", tokenA5)
            advanceUntilIdle()
            assertEquals("", vm.filterState.value.query)
            assertEquals(listOf("Sushi Cá Hồi"), historyRepo.observeHistory("user_uid_b").first())

            // 4. Legitimate B actions with live tokenB6 work normally
            val tokenB6 = vm.currentSessionToken
            vm.selectHistoryItem("Sushi Cá Hồi", tokenB6)
            advanceUntilIdle()
            assertEquals("Sushi Cá Hồi", vm.filterState.value.query)
            vm.onQueryChange("Mì Ý", tokenB6)
            vm.submitSearch(expectedSession = tokenB6)
            advanceUntilIdle()
            assertEquals(
                listOf("Mì Ý", "Sushi Cá Hồi"),
                historyRepo.observeHistory("user_uid_b").first(),
            )
            vm.removeHistoryItem("Mì Ý", tokenB6)
            advanceUntilIdle()
            assertEquals(listOf("Sushi Cá Hồi"), historyRepo.observeHistory("user_uid_b").first())
            vm.clearHistory(tokenB6)
            advanceUntilIdle()
            assertEquals(emptyList<String>(), historyRepo.observeHistory("user_uid_b").first())

            histJob.cancel()
        }

    @Test
    fun task92_p201_homeFoodDetailAndFavoritesViewModels_neverReplayPreviousOwnerFavorites() =
        runTest {
            val foodRepo = FakeFoodRepository()
            val cat = TestMenuFixtures.category("cat_1", "Pizza")
            val f1 =
                TestMenuFixtures.food(
                    id = "food_1",
                    categoryId = "cat_1",
                    name = "Pizza A",
                    priceVnd = 89_000L,
                )
            val f2 =
                TestMenuFixtures.food(
                    id = "food_2",
                    categoryId = "cat_1",
                    name = "Pizza B",
                    priceVnd = 99_000L,
                )
            foodRepo.emitCategories(DataStreamState.Success(listOf(cat)))
            foodRepo.emitFoods(DataStreamState.Success(listOf(f1, f2)))

            val favDelegate = FakeFavoriteRepository()
            favDelegate.seedFavorites("uid_a", listOf(FavoriteRecord("food_1", 1_000L)))
            favDelegate.seedFavorites("uid_b", listOf(FavoriteRecord("food_2", 2_000L)))
            var delayedUid: String? = null
            val favRepo =
                object : FavoriteRepository by favDelegate {
                    override fun observeFavorites(
                        uid: String
                    ): Flow<DataStreamState<List<FavoriteRecord>>> = flow {
                        if (uid == delayedUid) delay(500L)
                        favDelegate.observeFavorites(uid).collect { emit(it) }
                    }

                    override fun observeFavoriteIds(uid: String): Flow<Set<String>> =
                        observeFavorites(uid).map { state ->
                            if (state is DataStreamState.Success) {
                                state.data.mapTo(LinkedHashSet()) { it.foodId }
                            } else {
                                emptySet()
                            }
                        }
                }

            val cartRepo = FakeCartRepository()
            val (sessionMgr, flows) = makeSessionManager(customerSession("uid_a"), 1L)
            val (sessionFlow, genFlow) = flows
            val toggleFav = ToggleFavoriteUseCase(favRepo, sessionMgr)
            val observeCart =
                ObserveActiveGuestCartUseCase(
                    cartRepo,
                    CalculateCartTotalUseCase(),
                    backgroundScope,
                    sessionMgr,
                )

            val homeVm = HomeViewModel(foodRepo, observeCart, favRepo, toggleFav, sessionMgr)
            val detailVm =
                FoodDetailViewModel(
                    foodRepository = foodRepo,
                    cartRepository = cartRepo,
                    observeActiveGuestCartUseCase = observeCart,
                    savedStateHandle =
                        SavedStateHandle(mapOf(Screen.Detail.ARG_FOOD_ID to "food_1")),
                    favoriteRepository = favRepo,
                    toggleFavoriteUseCase = toggleFav,
                    userSessionManager = sessionMgr,
                )
            val favVm = FavoritesViewModel(favRepo, foodRepo, toggleFav, sessionMgr)

            val homeJob =
                launch(UnconfinedTestDispatcher(testScheduler)) {
                    homeVm.favoriteFoodIds.collect {}
                }
            val detailJob =
                launch(UnconfinedTestDispatcher(testScheduler)) { detailVm.isFavorite.collect {} }
            val favJob =
                launch(UnconfinedTestDispatcher(testScheduler)) { favVm.uiState.collect {} }
            advanceUntilIdle()

            assertEquals(setOf("food_1"), homeVm.favoriteFoodIds.value)
            assertTrue(detailVm.isFavorite.value)
            val contentA = favVm.uiState.value as FavoritesUiState.Content
            assertEquals(listOf("food_1"), contentA.activeItems.map { it.food.id })

            // Stop all collectors for 15s (> WhileSubscribed 5s), then switch A -> B with 500ms
            // delayed B stream
            homeJob.cancel()
            detailJob.cancel()
            favJob.cancel()
            advanceTimeBy(15_000L)
            advanceUntilIdle()

            delayedUid = "uid_b"
            genFlow.value = 2L
            sessionFlow.value = customerSession("uid_b")

            // Zero-collector & first-emission checks must immediately return safe state
            assertEquals(emptySet<String>(), homeVm.favoriteFoodIds.value)
            assertFalse(detailVm.isFavorite.value)
            assertEquals(FavoritesUiState.Loading, favVm.uiState.value)
            assertEquals(emptySet<String>(), homeVm.favoriteFoodIds.first())
            assertFalse(detailVm.isFavorite.first())
            assertEquals(FavoritesUiState.Loading, favVm.uiState.first())

            // Re-collect while B is delayed 500ms: safe state at t=100ms, B's real favorites at
            // t=500ms
            val homeJobB =
                launch(UnconfinedTestDispatcher(testScheduler)) {
                    homeVm.favoriteFoodIds.collect {}
                }
            val detailJobB =
                launch(UnconfinedTestDispatcher(testScheduler)) { detailVm.isFavorite.collect {} }
            val favJobB =
                launch(UnconfinedTestDispatcher(testScheduler)) { favVm.uiState.collect {} }
            advanceTimeBy(100L)
            assertEquals(emptySet<String>(), homeVm.favoriteFoodIds.value)
            assertFalse(detailVm.isFavorite.value)
            assertEquals(FavoritesUiState.Loading, favVm.uiState.value)

            advanceTimeBy(500L)
            advanceUntilIdle()
            assertEquals(setOf("food_2"), homeVm.favoriteFoodIds.value)
            assertFalse(detailVm.isFavorite.value)
            val contentB = favVm.uiState.value as FavoritesUiState.Content
            assertEquals(listOf("food_2"), contentB.activeItems.map { it.food.id })

            // Guest switch clears all favorite views immediately
            genFlow.value = 3L
            sessionFlow.value = UserSessionState.Guest
            advanceUntilIdle()
            assertEquals(emptySet<String>(), homeVm.favoriteFoodIds.value)
            assertFalse(detailVm.isFavorite.value)
            assertEquals(FavoritesUiState.Empty, favVm.uiState.value)

            homeJobB.cancel()
            detailJobB.cancel()
            favJobB.cancel()
        }

    @Test
    fun task93_p201_staleCallbacksBoundToPreviousSession_neverMutateNewOwnerHistoryOrFilters() =
        runTest {
            val foodRepo = FakeFoodRepository()
            val cat = TestMenuFixtures.category("cat_1", "Món Việt")
            val f1 =
                TestMenuFixtures.food(
                    id = "food_1",
                    categoryId = "cat_1",
                    name = "Phở Bò",
                    priceVnd = 75_000L,
                )
            foodRepo.emitCategories(DataStreamState.Success(listOf(cat)))
            foodRepo.emitFoods(DataStreamState.Success(listOf(f1)))

            val historyDelegate = FakeSearchHistoryRepository()
            var blockWriteGate: CompletableDeferred<Unit>? = null
            var blockedWriteScope: String? = null
            val historyRepo =
                object : SearchHistoryRepository by historyDelegate {
                    override suspend fun recordQuery(scopeKey: String, rawQuery: String) {
                        val gate = blockWriteGate
                        if (gate != null && scopeKey == blockedWriteScope) {
                            gate.await()
                        }
                        historyDelegate.recordQuery(scopeKey, rawQuery)
                    }
                }
            val favRepo = FakeFavoriteRepository()
            val (sessionMgr, flows) = makeSessionManager(customerSession("uid_a"), 2L)
            val (sessionFlow, genFlow) = flows
            val vm =
                SearchViewModel(
                    foodRepo,
                    historyRepo,
                    favRepo,
                    ToggleFavoriteUseCase(favRepo, sessionMgr),
                    sessionMgr,
                    SavedStateHandle(),
                )

            val histJobA =
                launch(UnconfinedTestDispatcher(testScheduler)) { vm.historyUiState.collect {} }
            advanceUntilIdle()

            // A records "Phở Bò" and UI captures callbacks bound to A's snapshot token
            val tokenA =
                SearchSessionToken(
                    ownerKey = vm.historyUiState.value.ownerKey,
                    sessionGeneration = vm.historyUiState.value.sessionGeneration,
                )
            vm.submitSearch("Phở Bò", tokenA)
            advanceUntilIdle()
            assertEquals(listOf("Phở Bò"), vm.searchHistory.value)
            val oldQueryA = vm.searchHistory.value.single()

            val clickA = { vm.selectHistoryItem(oldQueryA, tokenA) }
            val removeA = { vm.removeHistoryItem(oldQueryA, tokenA) }
            val clearA = { vm.clearHistory(tokenA) }
            val submitA = { vm.submitSearch("Món Cũ A", tokenA) }
            val queryA = { vm.onQueryChange("Nháp Cũ A", tokenA) }
            val catA = { vm.selectCategory("cat_1", tokenA) }
            val priceA = { vm.selectPriceRange(PriceRangeFilter.OVER_100K, tokenA) }
            val availA = { vm.selectAvailability(FoodAvailabilityFilter.OUT_OF_STOCK_ONLY, tokenA) }
            val sortA = { vm.selectSortOption(FoodSortOption.PRICE_DESC, tokenA) }
            val resetA = { vm.resetFilters(tokenA) }
            val favA = { vm.toggleFavorite("food_1", tokenA) }

            // 1. Stop collector for 15s, switch A -> B, sync collector & give B normalized-equal
            // history ["pizza", "pho bo"]
            histJobA.cancel()
            advanceTimeBy(15_000L)
            advanceUntilIdle()

            genFlow.value = 3L
            sessionFlow.value = customerSession("uid_b")
            advanceUntilIdle()

            val histJobB =
                launch(UnconfinedTestDispatcher(testScheduler)) { vm.searchHistory.collect {} }
            val tokenB = vm.currentSessionToken
            vm.submitSearch("pho bo", tokenB)
            vm.submitSearch("pizza", tokenB)
            advanceUntilIdle()
            assertEquals(listOf("pizza", "pho bo"), vm.searchHistory.value)

            // Invoke EVERY stale callback captured from A AFTER B has fully synced
            clickA()
            removeA()
            clearA()
            submitA()
            queryA()
            catA()
            priceA()
            availA()
            sortA()
            resetA()
            favA()
            advanceUntilIdle()

            assertEquals(listOf("pizza", "pho bo"), vm.searchHistory.value)
            assertEquals(
                listOf("pizza", "pho bo"),
                historyDelegate.observeHistory("user_uid_b").first(),
            )
            assertEquals("pizza", vm.filterState.value.query)
            assertEquals(null, vm.filterState.value.categoryId)
            assertEquals(PriceRangeFilter.ALL, vm.filterState.value.priceRange)
            assertEquals(FoodAvailabilityFilter.ALL, vm.filterState.value.availability)
            assertEquals(FoodSortOption.POPULAR, vm.filterState.value.sortOption)
            assertTrue(favRepo.currentFavorites("uid_b").isEmpty())

            // 2. A -> Guest -> B: both A's token and Guest's token are rejected under B
            genFlow.value = 4L
            sessionFlow.value = UserSessionState.Guest
            advanceUntilIdle()
            val guestToken = vm.currentSessionToken
            vm.submitSearch("pho bo", guestToken)
            advanceUntilIdle()
            val guestClear = { vm.clearHistory(guestToken) }
            val guestRemove = { vm.removeHistoryItem("pho bo", guestToken) }

            genFlow.value = 5L
            sessionFlow.value = customerSession("uid_b")
            advanceUntilIdle()
            assertEquals(listOf("pizza", "pho bo"), vm.searchHistory.value)
            clickA()
            clearA()
            guestClear()
            guestRemove()
            advanceUntilIdle()
            assertEquals(listOf("pizza", "pho bo"), vm.searchHistory.value)

            // 3. Logout & re-login SAME UID (uid_a gen=2 -> uid_a gen=6): stale gen=2 callbacks
            // must be rejected even though uid_a's history contains exact "Phở Bò"!
            genFlow.value = 6L
            sessionFlow.value = customerSession("uid_a")
            advanceUntilIdle()
            assertEquals(listOf("Phở Bò"), vm.searchHistory.value)
            removeA()
            clearA()
            queryA()
            advanceUntilIdle()
            assertEquals(listOf("Phở Bò"), vm.searchHistory.value)
            assertEquals("", vm.filterState.value.query)

            // 4. Session switch while a write is suspended/pending cancels the stale in-flight
            // write so it never mutates storage after the session changes
            val tokenA6 = vm.currentSessionToken
            val gate = CompletableDeferred<Unit>()
            blockWriteGate = gate
            blockedWriteScope = "user_uid_a"
            vm.submitSearch("Pending A1", tokenA6)
            vm.submitSearch("Pending A2", tokenA6)
            // Switch to B before the suspended write completes
            genFlow.value = 7L
            sessionFlow.value = customerSession("uid_b")
            advanceUntilIdle()
            gate.complete(Unit)
            blockWriteGate = null
            advanceUntilIdle()
            assertEquals(listOf("Phở Bò"), historyDelegate.observeHistory("user_uid_a").first())
            assertEquals(
                listOf("pizza", "pho bo"),
                historyDelegate.observeHistory("user_uid_b").first(),
            )

            // 5. Legitimate actions under B (tokenB7) continue to work normally
            val tokenB7 = vm.currentSessionToken
            vm.selectHistoryItem("pho bo", tokenB7)
            advanceUntilIdle()
            assertEquals("pho bo", vm.filterState.value.query)
            assertEquals(listOf("pho bo", "pizza"), vm.searchHistory.value)
            vm.removeHistoryItem("pizza", tokenB7)
            advanceUntilIdle()
            assertEquals(listOf("pho bo"), vm.searchHistory.value)
            vm.clearHistory(tokenB7)
            advanceUntilIdle()
            assertEquals(emptyList<String>(), vm.searchHistory.value)

            histJobB.cancel()
        }

    @Test
    fun task93_p301_resultsState_neverReplaysPreviousSessionResultsAcrossIdleAndResubscribe() =
        runTest {
            val foodRepo = FakeFoodRepository()
            val cat = TestMenuFixtures.category("cat_1", "Món Việt")
            val f1 =
                TestMenuFixtures.food(
                    id = "food_1",
                    categoryId = "cat_1",
                    name = "Phở Bò",
                    priceVnd = 75_000L,
                )
            val f2 =
                TestMenuFixtures.food(
                    id = "food_2",
                    categoryId = "cat_1",
                    name = "Bún Chả",
                    priceVnd = 65_000L,
                )
            foodRepo.emitCategories(DataStreamState.Success(listOf(cat)))
            foodRepo.emitFoods(DataStreamState.Success(listOf(f1, f2)))

            val historyRepo = FakeSearchHistoryRepository()
            val favRepo = FakeFavoriteRepository()
            val (sessionMgr, flows) = makeSessionManager(customerSession("uid_a"), 2L)
            val (sessionFlow, genFlow) = flows
            val vm =
                SearchViewModel(
                    foodRepo,
                    historyRepo,
                    favRepo,
                    ToggleFavoriteUseCase(favRepo, sessionMgr),
                    sessionMgr,
                    SavedStateHandle(),
                )

            val resJobA =
                launch(UnconfinedTestDispatcher(testScheduler)) { vm.resultsState.collect {} }
            advanceUntilIdle()
            assertTrue(vm.resultsState.value is SearchResultsUiState.Success)

            // 1. A searches a non-existent keyword -> NoResults
            val tokenA = vm.currentSessionToken
            vm.submitSearch("secret_not_in_menu", tokenA)
            advanceUntilIdle()
            assertEquals(SearchResultsUiState.NoResults, vm.resultsState.value)

            // 2. Same owner & same generation short resubscribe (<5s) preserves NoResults without
            // flickering to Loading
            resJobA.cancel()
            advanceTimeBy(1_000L)
            val emissionsSameOwner = mutableListOf<SearchResultsUiState>()
            val resJobASame =
                launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.resultsState.collect { emissionsSameOwner.add(it) }
                }
            advanceUntilIdle()
            assertEquals(SearchResultsUiState.NoResults, vm.resultsState.value)
            assertFalse(SearchResultsUiState.Loading in emissionsSameOwner)

            // 3. Stop collector for 15s (> WhileSubscribed 5s), then switch A -> B:
            // .value, .replayCache, and .first() MUST NOT replay A's NoResults!
            resJobASame.cancel()
            advanceTimeBy(15_000L)
            advanceUntilIdle()

            genFlow.value = 3L
            sessionFlow.value = customerSession("uid_b")
            advanceUntilIdle()
            assertEquals(SearchFilterState(), vm.filterState.value)
            assertEquals(SearchResultsUiState.Loading, vm.resultsState.value)
            assertEquals(listOf(SearchResultsUiState.Loading), vm.resultsState.replayCache)
            assertFalse(vm.resultsState.first() == SearchResultsUiState.NoResults)

            // 4. Active collector under B resolves to full menu results for B's empty filter
            val collectedB = mutableListOf<SearchResultsUiState>()
            val resJobB =
                launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.resultsState.collect { collectedB.add(it) }
                }
            advanceUntilIdle()
            assertTrue(collectedB.none { it == SearchResultsUiState.NoResults })
            val successB = vm.resultsState.value as SearchResultsUiState.Success
            assertEquals(2, successB.foods.size)

            // 5. Logout & re-login SAME UID (uid_b gen=3 -> Guest gen=4 -> uid_b gen=5) after 15s
            // idle must not replay pre-logout NoResults
            vm.submitSearch("khong_co_mon_b", vm.currentSessionToken)
            advanceUntilIdle()
            assertEquals(SearchResultsUiState.NoResults, vm.resultsState.value)
            resJobB.cancel()
            advanceTimeBy(15_000L)
            advanceUntilIdle()

            genFlow.value = 4L
            sessionFlow.value = UserSessionState.Guest
            advanceUntilIdle()
            genFlow.value = 5L
            sessionFlow.value = customerSession("uid_b")
            advanceUntilIdle()
            assertEquals(SearchResultsUiState.Loading, vm.resultsState.value)
            assertFalse(vm.resultsState.first() == SearchResultsUiState.NoResults)
        }
}
