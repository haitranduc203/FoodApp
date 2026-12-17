package com.example.foodapp.feature.cart

import androidx.lifecycle.SavedStateHandle
import com.example.foodapp.core.navigation.Screen
import com.example.foodapp.data.local.dao.CartDao
import com.example.foodapp.data.local.entity.CartEntity
import com.example.foodapp.data.local.entity.GuestSessionEntity
import com.example.foodapp.data.repository.CartRepositoryImpl
import com.example.foodapp.data.repository.CartTransactionRunner
import com.example.foodapp.domain.model.AuthUser
import com.example.foodapp.domain.model.CartMergeResult
import com.example.foodapp.domain.model.CartOperationResult
import com.example.foodapp.domain.model.CartOwner
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.FoodVerificationResult
import com.example.foodapp.domain.model.GuestCartMergeStatus
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.usecase.CalculateCartEstimateUseCase
import com.example.foodapp.domain.usecase.CalculateCartTotalUseCase
import com.example.foodapp.domain.usecase.ObserveActiveGuestCartUseCase
import com.example.foodapp.feature.fooddetail.FoodDetailViewModel
import com.example.foodapp.testutil.FakeCartRepository
import com.example.foodapp.testutil.FakeFoodRepository
import com.example.foodapp.testutil.FakeSessionStateProvider
import com.example.foodapp.testutil.MainDispatcherRule
import com.example.foodapp.testutil.TestMenuFixtures
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SessionCartIsolationTest {

    @get:Rule val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    @Test
    fun switchingGuestToCustomerAToCustomerBToAdmin_isolatesBadgeDraftSavedStateAndBlocksInFlightWrites() =
        runTest(mainDispatcherRule.testDispatcher) {
            val food = TestMenuFixtures.food(id = "food_001", name = "Pizza", priceVnd = 89_000L)
            val foodRepo = FakeFoodRepository()
            foodRepo.emitCategories(DataStreamState.Success(listOf(TestMenuFixtures.category())))
            foodRepo.emitFoods(DataStreamState.Success(listOf(food)))
            foodRepo.emitStoreSettings(DataStreamState.Success(TestMenuFixtures.storeSettings()))

            val cartRepo = FakeCartRepository()
            val guest = (cartRepo.startNewGuestSession() as CartOperationResult.Success).value
            cartRepo.addItem(guest, food, 2, "Ghi chú Guest")
            cartRepo.addItem(CartOwner.Account("uid_a"), food, 5, "Ghi chú A")
            cartRepo.addItem(CartOwner.Account("uid_b"), food, 1, "Ghi chú B")

            val sessionProvider = FakeSessionStateProvider(UserSessionState.Guest)
            val observer =
                ObserveActiveGuestCartUseCase(
                    cartRepository = cartRepo,
                    calculateCartTotalUseCase = CalculateCartTotalUseCase(),
                    applicationScope = backgroundScope,
                    stopTimeoutMillis = 5_000L,
                    sessionStateProvider = sessionProvider,
                )

            val savedState = SavedStateHandle(mapOf(Screen.Detail.ARG_FOOD_ID to food.id))
            val detailVm = FoodDetailViewModel(foodRepo, cartRepo, observer, savedState)
            val cartVm =
                CartViewModel(
                    cartRepository = cartRepo,
                    foodRepository = foodRepo,
                    observeActiveGuestCartUseCase = observer,
                    calculateCartEstimateUseCase =
                        CalculateCartEstimateUseCase(CalculateCartTotalUseCase()),
                )

            val badgeJob = launch { detailVm.cartBadgeCount.collect {} }
            val cartJob = launch { cartVm.uiState.collect {} }
            runCurrent()

            // Guest active: badge = 2, note edited
            assertEquals(2, detailVm.cartBadgeCount.value)
            detailVm.updateNote("PRIVATE_GUEST_NOTE")
            detailVm.incrementQuantity()
            assertEquals("PRIVATE_GUEST_NOTE", detailVm.note.value)
            assertEquals(2, detailVm.quantity.value)

            // Start an add-to-cart suspended on live verification, then switch to Customer A!
            val verifyGate = CompletableDeferred<Unit>()
            foodRepo.onVerifyFoodForCart = {
                verifyGate.await()
                FoodVerificationResult.Orderable(food = food, verifiedSyncGeneration = 1L)
            }
            detailVm.requestAddToCart()
            runCurrent()

            // Switch to Customer A -> in-flight guest write cancelled, draft cleared, badge
            // switches to 5
            sessionProvider.mutableState.value =
                UserSessionState.Customer(user = AuthUser("uid_a", "a@lovefood.vn"))
            verifyGate.complete(Unit)
            foodRepo.onVerifyFoodForCart = null
            runCurrent()

            assertEquals(5, detailVm.cartBadgeCount.value)
            assertEquals("", detailVm.note.value)
            assertEquals(1, detailVm.quantity.value)
            assertEquals("", savedState.get<String>(FoodDetailViewModel.KEY_NOTE))
            // Guest item count stays 2 (in-flight write never wrote to guest OR customer A)
            assertEquals(2, cartRepo.getCartSnapshot(guest).single().quantity)
            assertEquals(5, cartRepo.getCartSnapshot(CartOwner.Account("uid_a")).single().quantity)

            // Customer A edits draft, then switches to Customer B -> zero leak
            detailVm.updateNote("PRIVATE_CUSTOMER_A")
            assertEquals("PRIVATE_CUSTOMER_A", detailVm.note.value)

            sessionProvider.mutableState.value =
                UserSessionState.Customer(user = AuthUser("uid_b", "b@lovefood.vn"))
            runCurrent()
            assertEquals(1, detailVm.cartBadgeCount.value)
            assertEquals("", detailVm.note.value)
            assertEquals(
                1,
                (cartVm.uiState.value.contentState as CartContentState.Content)
                    .items
                    .single()
                    .quantity,
            )

            // Merging state locks draft & resets badge to 0
            sessionProvider.mutableState.value =
                UserSessionState.Customer(
                    user = AuthUser("uid_b", "b@lovefood.vn"),
                    mergeStatus = GuestCartMergeStatus.Merging,
                )
            runCurrent()
            assertEquals(0, detailVm.cartBadgeCount.value)
            assertFalse(detailVm.isDraftSessionReady.value)
            assertFalse(detailVm.canAddCurrentFoodToCart())

            // Admin state keeps cart unavailable (badge 0, draft locked)
            sessionProvider.mutableState.value =
                UserSessionState.Admin(user = AuthUser("admin_1", "admin@lovefood.vn"))
            runCurrent()
            assertEquals(0, detailVm.cartBadgeCount.value)
            assertFalse(detailVm.isDraftSessionReady.value)
            assertTrue(cartVm.uiState.value.contentState is CartContentState.Loading)

            badgeJob.cancel()
            cartJob.cancel()
        }

    @Test
    fun cartRepositoryImpl_mergeRejectsPriceConflictAtomicallyWithoutDeletingGuestRows() = runTest {
        val dao = mockk<CartDao>(relaxed = true)
        val passthroughTx =
            object : CartTransactionRunner {
                override suspend fun <T> run(block: suspend () -> T): T = block()
            }
        val repo = CartRepositoryImpl(dao, passthroughTx, { 5_000L })
        val guestId = "sess_price_conflict"
        val account = CartOwner.Account("uid_a")

        coEvery { dao.findGuestMergeReceipt(guestId) } returns null
        coEvery { dao.findGuestSession(guestId) } returns
            GuestSessionEntity(guestId, GuestSessionEntity.STATE_ACTIVE, 1, 1_000L, null)
        coEvery { dao.getByOwner(CartOwner.Guest(guestId).storageKey) } returns
            listOf(
                CartEntity(
                    id = 10L,
                    ownerKey = CartOwner.Guest(guestId).storageKey,
                    foodId = "food_001",
                    foodName = "Pizza",
                    imagePath = "file:///android_asset/food/margherita.jpg",
                    unitPriceVnd = 95_000L,
                    quantity = 2,
                    normalizedNote = "",
                    createdAt = 2_000L,
                    updatedAt = 2_000L,
                )
            )
        coEvery { dao.findByOwnerFoodAndNote(account.storageKey, "food_001", "") } returns
            CartEntity(
                id = 20L,
                ownerKey = account.storageKey,
                foodId = "food_001",
                foodName = "Pizza",
                imagePath = "file:///android_asset/food/margherita.jpg",
                unitPriceVnd = 89_000L,
                quantity = 1,
                normalizedNote = "",
                createdAt = 1_000L,
                updatedAt = 1_000L,
            )

        val conflictRes =
            repo.mergeGuestCartToAccount(
                guestSessionId = guestId,
                targetOwner = account,
                rejectOnPriceConflict = true,
            )
        assertEquals(
            CartMergeResult.PriceChangedConflict(
                foodId = "food_001",
                normalizedNote = "",
                existingAccountUnitPriceVnd = 89_000L,
                guestUnitPriceVnd = 95_000L,
            ),
            conflictRes,
        )
        coVerify(exactly = 0) { dao.update(any()) }
        coVerify(exactly = 0) { dao.deleteAllByOwner(any()) }
        coVerify(exactly = 0) { dao.markGuestSessionMerged(any(), any(), any()) }
        coVerify(exactly = 0) { dao.insertGuestMergeReceipt(any()) }
    }
}
