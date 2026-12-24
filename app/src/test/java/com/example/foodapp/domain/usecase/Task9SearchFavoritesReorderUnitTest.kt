package com.example.foodapp.domain.usecase

import androidx.lifecycle.SavedStateHandle
import com.example.foodapp.domain.model.AuthUser
import com.example.foodapp.domain.model.CartOwner
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.DeliveryAddressSnapshot
import com.example.foodapp.domain.model.FavoriteRecord
import com.example.foodapp.domain.model.FavoriteWriteResult
import com.example.foodapp.domain.model.FoodAvailabilityFilter
import com.example.foodapp.domain.model.FoodSortOption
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
import com.example.foodapp.domain.session.UserSessionManager
import com.example.foodapp.feature.favorite.FavoritesUiState
import com.example.foodapp.feature.favorite.FavoritesViewModel
import com.example.foodapp.feature.order.CustomerOrdersEvent
import com.example.foodapp.feature.order.CustomerOrdersViewModel
import com.example.foodapp.feature.order.OrderDetailViewModel
import com.example.foodapp.feature.order.ReorderUiState
import com.example.foodapp.feature.search.SearchEvent
import com.example.foodapp.feature.search.SearchResultsUiState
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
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
        val manager = mockk<UserSessionManager>(relaxed = true)
        every { manager.sessionState } returns stateFlow
        every { manager.sessionGenerationFlow } returns genFlow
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
        for (i in 1..11) {
            vm.submitSearch("Món số $i")
        }
        vm.submitSearch("mon so 1") // dedupes "Món số 1" and moves to top
        advanceUntilIdle()
        assertEquals(10, vm.searchHistory.value.size)
        assertEquals("mon so 1", vm.searchHistory.value.first())

        // Guest favorite triggers login redirect event
        vm.toggleFavorite("food_1")
        assertEquals(SearchEvent.RequireLoginForFavorite, vm.events.first())

        // Switch to Customer A: history is isolated from Guest
        genFlow.value = 2L
        sessionFlow.value = customerSession("uid_a")
        advanceUntilIdle()
        assertTrue(vm.searchHistory.value.isEmpty())

        vm.submitSearch("Phở Bò")
        advanceUntilIdle()
        assertEquals(listOf("Phở Bò"), vm.searchHistory.value)

        // Switch to Customer B: cannot see A's history
        genFlow.value = 3L
        sessionFlow.value = customerSession("uid_b")
        advanceUntilIdle()
        assertTrue(vm.searchHistory.value.isEmpty())

        // Process death simulation: filters survive via SavedStateHandle
        vm.onQueryChange("pho")
        vm.selectCategory("cat_1")
        vm.selectPriceRange(PriceRangeFilter.FROM_50K_TO_100K)
        vm.selectSortOption(FoodSortOption.PRICE_DESC)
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
}
