package com.example.foodapp.feature.cart

import com.example.foodapp.R
import com.example.foodapp.core.ui.StoreSettingsUiState
import com.example.foodapp.data.mapper.SchemaMappingException
import com.example.foodapp.domain.model.AuthUser
import com.example.foodapp.domain.model.CartOwner
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.FoodVerificationResult
import com.example.foodapp.domain.model.MenuSyncState
import com.example.foodapp.domain.model.UnverifiedReason
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.repository.CartRepository
import com.example.foodapp.domain.session.SessionStateProvider
import com.example.foodapp.domain.usecase.CalculateCartEstimateUseCase
import com.example.foodapp.domain.usecase.CalculateCartTotalUseCase
import com.example.foodapp.domain.usecase.CartShippingEstimateStatus
import com.example.foodapp.domain.usecase.ObserveActiveGuestCartUseCase
import com.example.foodapp.testutil.FakeCartRepository
import com.example.foodapp.testutil.FakeFoodRepository
import com.example.foodapp.testutil.MainDispatcherRule
import com.example.foodapp.testutil.TestMenuFixtures
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CartViewModelTest {

    @get:Rule val mainDispatcherRule = MainDispatcherRule()

    private fun TestScope.createViewModel(
        cartRepo: CartRepository,
        foodRepo: FakeFoodRepository,
        session: SessionStateProvider? = null,
    ): CartViewModel {
        val totalUseCase = CalculateCartTotalUseCase()
        val observer =
            if (session != null) {
                ObserveActiveGuestCartUseCase(
                    cartRepository = cartRepo,
                    calculateCartTotalUseCase = totalUseCase,
                    applicationScope = backgroundScope,
                    stopTimeoutMillis = 0L,
                    sessionStateProvider = session,
                )
            } else {
                ObserveActiveGuestCartUseCase(
                    cartRepository = cartRepo,
                    calculateCartTotalUseCase = totalUseCase,
                    applicationScope = backgroundScope,
                    stopTimeoutMillis = 0L,
                )
            }
        return CartViewModel(
            cartRepository = cartRepo,
            foodRepository = foodRepo,
            observeActiveGuestCartUseCase = observer,
            calculateCartEstimateUseCase = CalculateCartEstimateUseCase(totalUseCase),
        )
    }

    private fun verifiedFoodRepo(
        vararg foods: com.example.foodapp.domain.model.Food
    ): FakeFoodRepository =
        FakeFoodRepository().apply {
            emitCategories(DataStreamState.Success(listOf(TestMenuFixtures.category("cat_001"))))
            emitFoods(DataStreamState.Success(foods.toList()))
            emitStoreSettings(DataStreamState.Success(TestMenuFixtures.storeSettings()))
            emitMenuSyncState(MenuSyncState.Verified(1L))
        }

    @Test
    fun tc03_04_addTrimmedAndDistinctNotes_thenEditNoteToMerge_preservesBadgeAndTotals() =
        runTest(mainDispatcherRule.testDispatcher) {
            val pizza = TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L)
            val foodRepo = verifiedFoodRepo(pizza)
            val cartRepo = FakeCartRepository()
            val guest = cartRepo.setActiveGuestDirect("guest_tc03")

            // Add twice with trimmed-equal note -> 1 line qty 2; once with different note -> 2
            // lines,
            // total qty 3, subtotal 267.000 ₫ (>= 150.000 free shipping)
            cartRepo.addItem(guest, pizza, 1, "  Ít cay  ")
            cartRepo.addItem(guest, pizza, 1, "Ít cay")
            val secondLine =
                (cartRepo.addItem(guest, pizza, 1, "Không hành")
                        as com.example.foodapp.domain.model.CartOperationResult.Success)
                    .value

            val vm = createViewModel(cartRepo, foodRepo)
            val collectJob =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.uiState.collect {}
                }
            runCurrent()

            val beforeMerge = vm.uiState.value.contentState as CartContentState.Content
            assertEquals(2, beforeMerge.items.size)
            assertEquals(3, vm.uiState.value.totalBadgeQuantity)
            assertEquals(267_000L, beforeMerge.estimate.savedSubtotalVnd)
            assertEquals(0L, beforeMerge.estimate.shippingFeeVnd)
            assertEquals(267_000L, beforeMerge.estimate.estimatedTotalVnd)

            // Edit second line note to collide with "Ít cay" -> merges into 1 line qty 3, badge
            // still 3
            vm.openEditNoteDialog(secondLine.id)
            vm.updateDraftNote("  Ít cay ")
            vm.saveEditedNote()
            runCurrent()

            val afterMerge = vm.uiState.value.contentState as CartContentState.Content
            assertEquals(1, afterMerge.items.size)
            assertEquals(3, afterMerge.items.single().quantity)
            assertEquals("Ít cay", afterMerge.items.single().note)
            assertEquals(3, vm.uiState.value.totalBadgeQuantity)
            assertEquals(267_000L, afterMerge.estimate.savedSubtotalVnd)
            assertEquals(
                CartActionMessage.Resource(R.string.cart_note_merged_message),
                vm.uiState.value.actionMessage,
            )

            collectJob.cancel()
        }

    @Test
    fun limits_rapidTaps_decrementAt1_andClearAllConfirmCancel_preserveGuestSession() =
        runTest(mainDispatcherRule.testDispatcher) {
            val pizza = TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L)
            val foodRepo = verifiedFoodRepo(pizza)
            val cartRepo = FakeCartRepository()
            val guest = cartRepo.setActiveGuestDirect("guest_limits")
            val line98 = cartRepo.seedItem(guest, pizza, quantity = 98, note = "Gốc")
            val line2 = cartRepo.seedItem(guest, pizza, quantity = 2, note = "Khác")

            val vm = createViewModel(cartRepo, foodRepo)
            val collectJob =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.uiState.collect {}
                }
            runCurrent()

            // Colliding merge 98 + 2 = 100 -> rejected, both lines stay intact
            vm.openEditNoteDialog(line2.id)
            vm.updateDraftNote("Gốc")
            vm.saveEditedNote()
            runCurrent()
            val afterBlockedMerge = vm.uiState.value.contentState as CartContentState.Content
            assertEquals(2, afterBlockedMerge.items.size)
            assertTrue(vm.uiState.value.actionMessage is CartActionMessage.QuantityLimitExceeded)

            // 98 + 1 -> 99; rapid 2nd increment while in-flight is locked
            val gate = CompletableDeferred<Unit>()
            cartRepo.onUpdateQuantityHook = { gate.await() }
            vm.incrementQuantity(line98.id)
            runCurrent()
            vm.incrementQuantity(line98.id) // dropped because line98 is busy
            gate.complete(Unit)
            runCurrent()
            cartRepo.onUpdateQuantityHook = null

            assertEquals(1, cartRepo.updateQuantityCallCount)
            assertEquals(
                99,
                (vm.uiState.value.contentState as CartContentState.Content)
                    .items
                    .first { it.cartItemId == line98.id }
                    .quantity,
            )

            // At 99, increment is blocked
            vm.incrementQuantity(line98.id)
            runCurrent()
            assertEquals(1, cartRepo.updateQuantityCallCount)

            // Decrement line2 (2 -> 1), then at 1 decrement never writes 0
            vm.decrementQuantity(line2.id)
            runCurrent()
            assertEquals(2, cartRepo.updateQuantityCallCount)
            vm.decrementQuantity(line2.id)
            runCurrent()
            assertEquals(2, cartRepo.updateQuantityCallCount)
            assertEquals(
                1,
                (vm.uiState.value.contentState as CartContentState.Content)
                    .items
                    .first { it.cartItemId == line2.id }
                    .quantity,
            )

            // Cancel Clear All dialog leaves items intact
            vm.requestClearAllConfirmation()
            runCurrent()
            assertTrue(vm.uiState.value.dialogState is CartDialogState.ConfirmClearAll)
            vm.dismissDialog()
            runCurrent()
            assertEquals(CartDialogState.None, vm.uiState.value.dialogState)
            assertEquals(0, cartRepo.clearCartCallCount)

            // Confirm Clear All empties cart via clearCart(owner) WITHOUT rotating guest session
            vm.requestClearAllConfirmation()
            runCurrent()
            vm.confirmClearAll()
            runCurrent()
            assertEquals(1, cartRepo.clearCartCallCount)
            assertEquals(0, cartRepo.startNewGuestSessionCount)
            assertEquals(guest, cartRepo.getActiveGuestOwner())
            assertEquals(CartContentState.Empty, vm.uiState.value.contentState)
            assertEquals(0, vm.uiState.value.totalBadgeQuantity)

            collectJob.cancel()
        }

    @Test
    fun priceChange_blocksSilentMergeAndIncrease_andReconfirmsIfPriceChangesSecondTime() =
        runTest(mainDispatcherRule.testDispatcher) {
            val pizzaOld = TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L)
            val pizzaNew = pizzaOld.copy(priceVnd = 95_000L)
            val pizzaNewer = pizzaOld.copy(priceVnd = 99_000L)
            val foodRepo = verifiedFoodRepo(pizzaNew)
            val cartRepo = FakeCartRepository()
            val guest = cartRepo.setActiveGuestDirect("guest_price")
            val line1 = cartRepo.seedItem(guest, pizzaOld, quantity = 2, note = "Ít cay")
            val line2 = cartRepo.seedItem(guest, pizzaOld, quantity = 1, note = "Không hành")

            val vm = createViewModel(cartRepo, foodRepo)
            val collectJob =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.uiState.collect {}
                }
            runCurrent()

            val content = vm.uiState.value.contentState as CartContentState.Content
            assertTrue(content.estimate.hasPriceDifference)
            assertEquals(267_000L, content.estimate.savedSubtotalVnd)
            assertEquals(285_000L, content.estimate.liveSubtotalVnd)
            assertFalse(content.items.first { it.cartItemId == line1.id }.canIncrement)

            // Colliding note merge is blocked while price is unacknowledged
            vm.openEditNoteDialog(line2.id)
            vm.updateDraftNote("Ít cay")
            vm.saveEditedNote()
            runCurrent()
            assertEquals(0, cartRepo.updateNoteCallCount)
            assertEquals(
                CartActionMessage.Resource(R.string.cart_error_merge_price_mismatch),
                vm.uiState.value.actionMessage,
            )

            // Price changes a SECOND time (95k -> 99k) during confirmation -> aborts write & asks
            // again
            foodRepo.onVerifyFoodForCart = {
                foodRepo.emitFoods(DataStreamState.Success(listOf(pizzaNewer)))
                FoodVerificationResult.Orderable(pizzaNewer)
            }
            vm.confirmUpdateItemPrice(line1.id)
            runCurrent()
            assertEquals(0, cartRepo.updatePriceSnapshotCallCount)
            assertEquals(
                CartActionMessage.PriceChangedAgain(pizzaNewer.name, 99_000L),
                vm.uiState.value.actionMessage,
            )
            assertEquals(
                89_000L,
                cartRepo.getCartSnapshot(guest).first { it.id == line1.id }.unitPriceVnd,
            )

            // User confirms again at stable 99k -> conditional in-place update succeeds preserving
            // id/qty/note
            foodRepo.onVerifyFoodForCart = { FoodVerificationResult.Orderable(pizzaNewer) }
            vm.confirmUpdateItemPrice(line1.id)
            runCurrent()
            assertEquals(1, cartRepo.updatePriceSnapshotCallCount)
            val updatedLine1 = cartRepo.getCartSnapshot(guest).first { it.id == line1.id }
            assertEquals(line1.id, updatedLine1.id)
            assertEquals(guest, updatedLine1.owner)
            assertEquals(2, updatedLine1.quantity)
            assertEquals("Ít cay", updatedLine1.note)
            assertEquals(99_000L, updatedLine1.unitPriceVnd)

            collectJob.cancel()
        }

    @Test
    fun availabilityStates_outOfStock_hidden_invalidData_offline_andStoreSettingsError() =
        runTest(mainDispatcherRule.testDispatcher) {
            val oosFood =
                TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L, isAvailable = false)
            val hiddenFood =
                TestMenuFixtures.food(id = "food_002", priceVnd = 79_000L, isActive = false)
            val corruptFood = TestMenuFixtures.food(id = "food_003", priceVnd = 81_000L)
            val okFood = TestMenuFixtures.food(id = "food_004", priceVnd = 60_000L)

            val foodRepo = verifiedFoodRepo(oosFood, hiddenFood, okFood)
            foodRepo.emitInvalidFoodIds(setOf("food_003")) // e.g. fractional 81234.75 skipped
            foodRepo.emitStoreSettings(
                DataStreamState.Success(TestMenuFixtures.storeSettings(isAcceptingOrders = false))
            )

            val cartRepo = FakeCartRepository()
            val guest = cartRepo.setActiveGuestDirect("guest_states")
            val lOos = cartRepo.seedItem(guest, oosFood, quantity = 2)
            val lHidden = cartRepo.seedItem(guest, hiddenFood, quantity = 2)
            val lCorrupt = cartRepo.seedItem(guest, corruptFood, quantity = 2)

            val vm = createViewModel(cartRepo, foodRepo)
            val collectJob =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.uiState.collect {}
                }
            runCurrent()

            val content = vm.uiState.value.contentState as CartContentState.Content
            assertTrue(vm.uiState.value.isStorePaused)
            assertEquals(
                CartLineAvailability.OutOfStock,
                content.items.first { it.cartItemId == lOos.id }.availability,
            )
            assertEquals(
                CartLineAvailability.HiddenOrDeleted,
                content.items.first { it.cartItemId == lHidden.id }.availability,
            )
            assertEquals(
                CartLineAvailability.InvalidData,
                content.items.first { it.cartItemId == lCorrupt.id }.availability,
            )
            assertEquals(
                CartShippingEstimateStatus.UNVERIFIED_MENU_OR_ITEMS,
                content.estimate.shippingStatus,
            )
            assertNull(content.estimate.shippingFeeVnd)
            assertNull(content.estimate.estimatedTotalVnd)

            // Increment blocked on invalid items, decrement & remove still allowed
            vm.incrementQuantity(lOos.id)
            runCurrent()
            assertEquals(0, cartRepo.updateQuantityCallCount)

            vm.decrementQuantity(lOos.id)
            runCurrent()
            assertEquals(1, cartRepo.updateQuantityCallCount)

            vm.removeItem(lHidden.id)
            vm.removeItem(lCorrupt.id)
            vm.removeItem(lOos.id)
            runCurrent()

            // Add available item & simulate StoreSettings error + offline recovery
            val lOk = cartRepo.seedItem(guest, okFood, quantity = 2)
            foodRepo.emitStoreSettings(
                DataStreamState.Error(SchemaMappingException("shippingFeeVnd=bad"))
            )
            runCurrent()
            val settingsErrorContent = vm.uiState.value.contentState as CartContentState.Content
            assertTrue(vm.uiState.value.storeSettingsState is StoreSettingsUiState.Error)
            assertEquals(
                CartShippingEstimateStatus.UNVERIFIED_STORE_SETTINGS_ERROR,
                settingsErrorContent.estimate.shippingStatus,
            )
            assertNull(settingsErrorContent.estimate.shippingFeeVnd)

            // Independent StoreSettings retry does not touch menu
            vm.retryStoreSettings()
            assertEquals(1, foodRepo.storeSettingsRetryCount)
            assertEquals(0, foodRepo.menuSyncRetryCount)

            // Offline shows Room cart with Unverified status, never converts to Empty
            foodRepo.emitMenuSyncState(MenuSyncState.Unverified(UnverifiedReason.DISCONNECTED))
            runCurrent()
            val offlineContent = vm.uiState.value.contentState as CartContentState.Content
            assertEquals(1, offlineContent.items.size)
            assertEquals(
                CartLineAvailability.Unverified,
                offlineContent.items.single { it.cartItemId == lOk.id }.availability,
            )
            assertFalse(offlineContent.items.single().canIncrement)
            assertNull(offlineContent.estimate.estimatedTotalVnd)

            collectJob.cancel()
        }

    @Test
    fun ownerSwitchWhileDialogOpenAndMutationInFlight_closesDialogCancelsOpAndNeverLeaks() =
        runTest(mainDispatcherRule.testDispatcher) {
            val pizza = TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L)
            val burger = TestMenuFixtures.food(id = "food_002", priceVnd = 75_000L)
            val foodRepo = verifiedFoodRepo(pizza, burger)
            val cartRepo = FakeCartRepository()
            val guest1 = cartRepo.setActiveGuestDirect("guest_1")
            val g1Line = cartRepo.seedItem(guest1, pizza, quantity = 2, note = "G1")

            val vm = createViewModel(cartRepo, foodRepo)
            val collectJob =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.uiState.collect {}
                }
            runCurrent()

            // Open EditNote dialog on guest_1 AND start a gated mutation
            val mutationEntered = CompletableDeferred<Unit>()
            val releaseMutation = CompletableDeferred<Unit>()
            cartRepo.onUpdateQuantityHook = {
                mutationEntered.complete(Unit)
                releaseMutation.await()
            }
            vm.openEditNoteDialog(g1Line.id)
            runCurrent()
            assertTrue(vm.uiState.value.dialogState is CartDialogState.EditNote)
            vm.incrementQuantity(g1Line.id)
            runCurrent()
            mutationEntered.await()

            // Switch active guest session to guest_2 with a different cart item
            val guest2 = cartRepo.setActiveGuestDirect("guest_2")
            cartRepo.seedItem(guest2, burger, quantity = 1, note = "G2")
            releaseMutation.complete(Unit)
            runCurrent()

            // Dialog closed, guest_2 items cleanly shown, guest_2 untouched by stale guest_1 op
            assertEquals(CartDialogState.None, vm.uiState.value.dialogState)
            val g2Content = vm.uiState.value.contentState as CartContentState.Content
            assertEquals(guest2, g2Content.activeOwner)
            assertEquals(1, g2Content.items.size)
            assertEquals("food_002", g2Content.items.single().foodId)
            assertEquals(1, g2Content.items.single().quantity)
            assertEquals(1, vm.uiState.value.totalBadgeQuantity)

            collectJob.cancel()
        }

    @Test
    fun roomReadError_isDistinctFromEmpty_andRecoversOnRetry() =
        runTest(mainDispatcherRule.testDispatcher) {
            val foodRepo = verifiedFoodRepo(TestMenuFixtures.food())
            val cartRepo = FakeCartRepository()
            cartRepo.observeError = IllegalStateException("Simulated SQLite read failure")

            val vm = createViewModel(cartRepo, foodRepo)
            val collectJob =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.uiState.collect {}
                }
            runCurrent()

            assertEquals(
                CartContentState.ReadError(R.string.cart_error_read_db),
                vm.uiState.value.contentState,
            )
            assertEquals(0, vm.uiState.value.totalBadgeQuantity)

            cartRepo.observeError = null
            vm.retryCartRead()
            runCurrent()

            assertEquals(CartContentState.Empty, vm.uiState.value.contentState)
            collectJob.cancel()
        }

    @Test
    fun p201_incrementQuantity_verifiesLiveFoodBeforeWriting_blocksStaleOosPriceChangeAndAllowsOfflineDecrement() =
        runTest(mainDispatcherRule.testDispatcher) {
            val pizza = TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L)
            val foodRepo = verifiedFoodRepo(pizza)
            val cartRepo = FakeCartRepository()
            val guest = cartRepo.setActiveGuestDirect("guest_stale_inc")
            val line = cartRepo.seedItem(guest, pizza, quantity = 1)

            val vm = createViewModel(cartRepo, foodRepo)
            val collectJob =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.uiState.collect {}
                }
            runCurrent()
            val initialContent = vm.uiState.value.contentState as CartContentState.Content
            assertTrue(initialContent.items.single().availability is CartLineAvailability.Available)

            // Emit Disconnected + OOS BEFORE combine updates UI, then immediately tap increment ->
            // rejected synchronously at tap time against live state without calling verify or Room!
            foodRepo.emitMenuSyncState(MenuSyncState.Unverified(UnverifiedReason.DISCONNECTED))
            foodRepo.emitFoods(DataStreamState.Success(listOf(pizza.copy(isAvailable = false))))
            vm.incrementQuantity(line.id)
            runCurrent()

            assertEquals(0, foodRepo.verifyFoodCallCount)
            assertEquals(0, cartRepo.updateQuantityCallCount)
            assertEquals(1, cartRepo.getCartSnapshot(guest).single().quantity)
            assertEquals(1, vm.uiState.value.totalBadgeQuantity)

            // Recover to verified with changed price 97k -> increment blocked with
            // PriceChangedAgain
            val pizza97k = pizza.copy(priceVnd = 97_000L)
            foodRepo.emitFoods(DataStreamState.Success(listOf(pizza)))
            foodRepo.emitMenuSyncState(MenuSyncState.Verified(2L))
            runCurrent()
            foodRepo.emitFoods(DataStreamState.Success(listOf(pizza97k)))
            vm.incrementQuantity(line.id)
            runCurrent()
            assertEquals(1, cartRepo.getCartSnapshot(guest).single().quantity)
            assertEquals(
                CartActionMessage.PriceChangedAgain(pizza97k.name, 97_000L),
                vm.uiState.value.actionMessage,
            )

            // Recover stable 89k -> increment succeeds; rapid double-tap while verify in-flight
            // only
            // increments once
            foodRepo.emitFoods(DataStreamState.Success(listOf(pizza)))
            foodRepo.emitMenuSyncState(MenuSyncState.Verified(3L))
            runCurrent()
            val verifyGate = CompletableDeferred<FoodVerificationResult>()
            foodRepo.onVerifyFoodForCart = { verifyGate.await() }
            vm.incrementQuantity(line.id)
            vm.incrementQuantity(line.id)
            runCurrent()
            verifyGate.complete(
                FoodVerificationResult.Orderable(pizza, verifiedSyncGeneration = 3L)
            )
            runCurrent()
            assertEquals(1, foodRepo.verifyFoodCallCount)
            assertEquals(2, cartRepo.getCartSnapshot(guest).single().quantity)
            assertEquals(2, vm.uiState.value.totalBadgeQuantity)

            // Offline / OOS decrement and remove remain allowed
            foodRepo.onVerifyFoodForCart = null
            foodRepo.emitMenuSyncState(MenuSyncState.Unverified(UnverifiedReason.DISCONNECTED))
            foodRepo.emitFoods(DataStreamState.Success(listOf(pizza.copy(isAvailable = false))))
            runCurrent()
            vm.decrementQuantity(line.id)
            runCurrent()
            assertEquals(1, cartRepo.getCartSnapshot(guest).single().quantity)
            vm.removeItem(line.id)
            runCurrent()
            assertTrue(cartRepo.getCartSnapshot(guest).isEmpty())

            collectJob.cancel()
        }

    @Test
    fun p202_incrementAndPriceUpdate_lostVerificationOrSecondPriceChangeAfterAwait_abortWithoutRoomMutation() =
        runTest(mainDispatcherRule.testDispatcher) {
            val pizza89k = TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L)
            val pizza95k = pizza89k.copy(priceVnd = 95_000L)
            val pizza99k = pizza89k.copy(priceVnd = 99_000L)
            val foodRepo = verifiedFoodRepo(pizza89k)
            val backingCart = FakeCartRepository()
            val guest = backingCart.setActiveGuestDirect("guest_await_loss")
            val line = backingCart.seedItem(guest, pizza89k, quantity = 1)

            var onOwnerRead: (() -> Unit)? = null
            val gatedCart =
                object : CartRepository by backingCart {
                    override suspend fun getActiveGuestOwner(): CartOwner.Guest? {
                        onOwnerRead?.invoke()
                        return backingCart.getActiveGuestOwner()
                    }
                }

            val vm = createViewModel(gatedCart, foodRepo)
            val collectJob =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.uiState.collect {}
                }
            runCurrent()

            // Increment verifies Orderable, then app backgrounds during getActiveGuestOwner() ->
            // must abort without incrementing
            onOwnerRead = { foodRepo.onAppBackgrounded() }
            vm.incrementQuantity(line.id)
            runCurrent()
            assertEquals(1, backingCart.getCartSnapshot(guest).single().quantity)
            assertEquals(0, backingCart.updateQuantityCallCount)

            // Return to foreground, price changes to 95k -> user taps confirmUpdateItemPrice, then
            // price changes a 2nd time to 99k during getActiveGuestOwner() -> must abort & keep 89k
            onOwnerRead = null
            foodRepo.onAppForegrounded()
            foodRepo.emitFoods(DataStreamState.Success(listOf(pizza95k)))
            foodRepo.emitMenuSyncState(MenuSyncState.Verified(2L))
            runCurrent()

            onOwnerRead = { foodRepo.emitFoods(DataStreamState.Success(listOf(pizza99k))) }
            vm.confirmUpdateItemPrice(line.id)
            runCurrent()
            assertEquals(0, backingCart.updatePriceSnapshotCallCount)
            assertEquals(89_000L, backingCart.getCartSnapshot(guest).single().unitPriceVnd)
            assertEquals(
                CartActionMessage.PriceChangedAgain(pizza99k.name, 99_000L),
                vm.uiState.value.actionMessage,
            )

            // Stable 99k in foreground -> user confirms again -> succeeds once in place
            onOwnerRead = null
            vm.confirmUpdateItemPrice(line.id)
            runCurrent()
            assertEquals(1, backingCart.updatePriceSnapshotCallCount)
            assertEquals(99_000L, backingCart.getCartSnapshot(guest).single().unitPriceVnd)

            collectJob.cancel()
        }

    @Test
    fun p203_replayAfterOwnerSwitch_afterAndBeforeTimeout_viaNoSession_andWhileSharedObserverActive_neverLeaksPreviousGuest() =
        runTest(mainDispatcherRule.testDispatcher) {
            val pizza = TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L)
            val foodRepo = verifiedFoodRepo(pizza)
            val cartRepo = FakeCartRepository()
            val guestA = cartRepo.setActiveGuestDirect("a")
            val lineA = cartRepo.seedItem(guestA, pizza, quantity = 2, note = "OLD_PRIVATE")

            val totalUseCase = CalculateCartTotalUseCase()
            val sharedObserver =
                ObserveActiveGuestCartUseCase(
                    cartRepository = cartRepo,
                    calculateCartTotalUseCase = totalUseCase,
                    applicationScope = backgroundScope,
                    stopTimeoutMillis = 0L,
                )
            val vm =
                CartViewModel(
                    cartRepository = cartRepo,
                    foodRepository = foodRepo,
                    observeActiveGuestCartUseCase = sharedObserver,
                    calculateCartEstimateUseCase = CalculateCartEstimateUseCase(totalUseCase),
                )

            // 1. Collect A, open EditNote dialog, stop > 15s, switch A -> B -> first & all
            // emissions
            // never leak A
            val firstCollector =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.uiState.collect {}
                }
            runCurrent()
            vm.openEditNoteDialog(lineA.id)
            runCurrent()
            assertTrue(vm.uiState.value.dialogState is CartDialogState.EditNote)
            firstCollector.cancel()
            runCurrent()
            advanceTimeBy(15_000L)
            runCurrent()

            val guestB = cartRepo.setActiveGuestDirect("b")
            val lineB = cartRepo.seedItem(guestB, pizza, quantity = 1, note = "NEW_B")
            runCurrent()

            val firstAfterTimeout = vm.uiState.first()
            assertEquals(0, firstAfterTimeout.totalBadgeQuantity)
            assertEquals(CartDialogState.None, firstAfterTimeout.dialogState)
            assertEquals(CartContentState.Loading, firstAfterTimeout.contentState)
            assertFalse(firstAfterTimeout.toString().contains("OLD_PRIVATE"))

            val emissionsB = mutableListOf<CartScreenUiState>()
            val collectorB =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.uiState.collect { emissionsB.add(it) }
                }
            runCurrent()
            assertTrue(
                emissionsB.none { state ->
                    state.totalBadgeQuantity == 2 ||
                        state.toString().contains("OLD_PRIVATE") ||
                        (state.dialogState as? CartDialogState.EditNote)?.ownerKey ==
                            guestA.storageKey
                }
            )
            assertEquals(1, vm.uiState.value.totalBadgeQuantity)
            assertEquals(
                "NEW_B",
                (vm.uiState.value.contentState as CartContentState.Content).items.single().note,
            )

            // 2. Same owner B returns after > 15s with EditNote open -> valid dialog preserved
            // without leaking during Loading
            vm.openEditNoteDialog(lineB.id)
            runCurrent()
            collectorB.cancel()
            runCurrent()
            advanceTimeBy(15_000L)
            runCurrent()
            assertEquals(CartDialogState.None, vm.uiState.first().dialogState)
            val collectorBSame =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.uiState.collect {}
                }
            runCurrent()
            assertTrue(vm.uiState.value.dialogState is CartDialogState.EditNote)
            assertEquals(
                "NEW_B",
                (vm.uiState.value.dialogState as CartDialogState.EditNote).draftNote,
            )

            // 3. Another screen keeps sharedObserver alive while CartViewModel stops > 15s and
            // switches B -> no session -> C
            val otherScreenCollector =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    sharedObserver.cartState.collect {}
                }
            vm.requestClearAllConfirmation()
            runCurrent()
            collectorBSame.cancel()
            runCurrent()
            advanceTimeBy(15_000L)
            runCurrent()

            cartRepo.endGuestSession(guestB, clearItems = true)
            runCurrent()
            val guestC = cartRepo.setActiveGuestDirect("c")
            cartRepo.seedItem(guestC, pizza, quantity = 4, note = "GUEST_C")
            runCurrent()

            val firstC = vm.uiState.first()
            assertEquals(0, firstC.totalBadgeQuantity)
            assertEquals(CartDialogState.None, firstC.dialogState)
            assertFalse(firstC.toString().contains("NEW_B"))

            val emissionsC = mutableListOf<CartScreenUiState>()
            val collectorC =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.uiState.collect { emissionsC.add(it) }
                }
            runCurrent()
            assertTrue(emissionsC.none { it.toString().contains("NEW_B") })
            assertEquals(4, vm.uiState.value.totalBadgeQuantity)
            assertEquals(CartDialogState.None, vm.uiState.value.dialogState)

            // 4. Switch C -> D BEFORE 5s timeout -> immediate cleanup, zero C data on first()
            vm.openEditNoteDialog(cartRepo.getCartSnapshot(guestC).single().id)
            runCurrent()
            collectorC.cancel()
            advanceTimeBy(1_000L)
            val guestD = cartRepo.setActiveGuestDirect("d")
            cartRepo.seedItem(guestD, pizza, quantity = 3, note = "GUEST_D")
            runCurrent()

            val firstD = vm.uiState.first()
            assertEquals(0, firstD.totalBadgeQuantity)
            assertEquals(CartDialogState.None, firstD.dialogState)
            assertEquals(CartContentState.Loading, firstD.contentState)
            assertFalse(firstD.toString().contains("GUEST_C"))

            val emissionsD = mutableListOf<CartScreenUiState>()
            val collectorD =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.uiState.collect { emissionsD.add(it) }
                }
            runCurrent()
            assertTrue(emissionsD.none { it.toString().contains("GUEST_C") })
            assertEquals(3, vm.uiState.value.totalBadgeQuantity)
            assertEquals(CartDialogState.None, vm.uiState.value.dialogState)

            collectorD.cancel()
            otherScreenCollector.cancel()
        }

    @Test
    fun task412_p203_incrementAndPriceUpdate_abortAfterReconnectOosOrPriceBounce_andSucceedOnFreshRetry() =
        runTest(mainDispatcherRule.testDispatcher) {
            val pizza89k = TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L)
            val pizza97k = pizza89k.copy(priceVnd = 97_000L)
            val foodRepo = verifiedFoodRepo(pizza89k)
            val cartRepo = FakeCartRepository()
            val guestA = cartRepo.setActiveGuestDirect("guest_203")
            val line = cartRepo.seedItem(guestA, pizza89k, quantity = 1)
            val vm = createViewModel(cartRepo, foodRepo)
            val collectJob =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.uiState.collect {}
                }
            runCurrent()

            var gen = 1L
            suspend fun bounceDisconnectReconnect() {
                foodRepo.onAppBackgrounded()
                foodRepo.emitMenuSyncState(MenuSyncState.Unverified(UnverifiedReason.DISCONNECTED))
                kotlinx.coroutines.yield()
                foodRepo.onAppForegrounded()
                foodRepo.emitMenuSyncState(MenuSyncState.Verified(++gen))
                kotlinx.coroutines.yield()
            }

            // 1. Increment blocked after disconnect + full reconnect with newer gen & same price
            cartRepo.onUpdateQuantityHook = { bounceDisconnectReconnect() }
            vm.incrementQuantity(line.id)
            runCurrent()
            assertEquals(1, cartRepo.getCartSnapshot(guestA).single().quantity)

            // 2. Increment blocked after OOS -> Available bounce while queued
            cartRepo.onUpdateQuantityHook = {
                foodRepo.emitFoods(
                    DataStreamState.Success(listOf(pizza89k.copy(isAvailable = false)))
                )
                foodRepo.emitFoods(
                    DataStreamState.Success(listOf(pizza89k.copy(isAvailable = true)))
                )
            }
            vm.incrementQuantity(line.id)
            runCurrent()
            assertEquals(1, cartRepo.getCartSnapshot(guestA).single().quantity)

            // 3. Increment blocked after 89k -> 97k -> 89k price bounce while queued
            cartRepo.onUpdateQuantityHook = {
                foodRepo.emitFoods(DataStreamState.Success(listOf(pizza97k)))
                foodRepo.emitFoods(DataStreamState.Success(listOf(pizza89k)))
            }
            vm.incrementQuantity(line.id)
            runCurrent()
            assertEquals(1, cartRepo.getCartSnapshot(guestA).single().quantity)

            // 4. Price update blocked after disconnect + full reconnect with newer gen & same 97k
            foodRepo.emitFoods(DataStreamState.Success(listOf(pizza97k)))
            runCurrent()
            cartRepo.onUpdatePriceHook = { bounceDisconnectReconnect() }
            vm.confirmUpdateItemPrice(line.id)
            runCurrent()
            assertEquals(89_000L, cartRepo.getCartSnapshot(guestA).single().unitPriceVnd)

            // 5. Price update blocked after 97k -> 105k -> 97k second price bounce while queued
            val pizza105k = pizza89k.copy(priceVnd = 105_000L)
            cartRepo.onUpdatePriceHook = {
                foodRepo.emitFoods(DataStreamState.Success(listOf(pizza105k)))
                foodRepo.emitFoods(DataStreamState.Success(listOf(pizza97k)))
            }
            vm.confirmUpdateItemPrice(line.id)
            runCurrent()
            assertEquals(89_000L, cartRepo.getCartSnapshot(guestA).single().unitPriceVnd)

            // 6. Fresh explicit user retry succeeds cleanly once for BOTH price update & increment
            cartRepo.onUpdatePriceHook = null
            cartRepo.onUpdateQuantityHook = null
            vm.confirmUpdateItemPrice(line.id)
            runCurrent()
            assertEquals(97_000L, cartRepo.getCartSnapshot(guestA).single().unitPriceVnd)

            vm.incrementQuantity(line.id)
            runCurrent()
            assertEquals(2, cartRepo.getCartSnapshot(guestA).single().quantity)

            collectJob.cancel()
        }

    @Test
    fun task412_p301_resumeBeforeAtAndAfterTimeoutWithoutRunCurrent_withAndWithoutOtherCollector_neverLeaksGuestA() =
        runTest(mainDispatcherRule.testDispatcher) {
            val pizza = TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L)
            val foodRepo = verifiedFoodRepo(pizza)

            // Subcase A: No other collector — 0ms, 1000ms, 4999ms, 5000ms without runCurrent()
            for (gapMs in listOf(0L, 1_000L, 4_999L, 5_000L)) {
                val cartRepo = FakeCartRepository()
                val guestA = cartRepo.setActiveGuestDirect("a_$gapMs")
                val lineA =
                    cartRepo.seedItem(guestA, pizza, quantity = 2, note = "PRIVATE_A_$gapMs")
                val observer =
                    ObserveActiveGuestCartUseCase(
                        cartRepository = cartRepo,
                        calculateCartTotalUseCase = CalculateCartTotalUseCase(),
                        applicationScope = backgroundScope,
                        stopTimeoutMillis = 5_000L,
                    )
                val vm =
                    CartViewModel(
                        cartRepository = cartRepo,
                        foodRepository = foodRepo,
                        observeActiveGuestCartUseCase = observer,
                        calculateCartEstimateUseCase =
                            CalculateCartEstimateUseCase(CalculateCartTotalUseCase()),
                    )
                val j1 =
                    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                        vm.uiState.collect {}
                    }
                runCurrent()
                vm.openEditNoteDialog(lineA.id)
                runCurrent()
                j1.cancel()
                if (gapMs > 0L) advanceTimeBy(gapMs)

                val guestB = cartRepo.setActiveGuestDirect("b_$gapMs")
                cartRepo.seedItem(guestB, pizza, quantity = 1, note = "B_$gapMs")
                // NO runCurrent() before first()!
                val first = vm.uiState.first()
                assertFalse(
                    "gapMs=$gapMs leaked A in first(): $first",
                    first.toString().contains("PRIVATE_A_$gapMs"),
                )
                assertEquals("gapMs=$gapMs", 0, first.totalBadgeQuantity)
                assertEquals("gapMs=$gapMs", CartDialogState.None, first.dialogState)
                assertEquals("gapMs=$gapMs", CartContentState.Loading, first.contentState)

                val emissions = mutableListOf<CartScreenUiState>()
                val j2 =
                    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                        vm.uiState.collect { emissions.add(it) }
                    }
                runCurrent()
                assertTrue(
                    "gapMs=$gapMs leaked A in stream: $emissions",
                    emissions.none {
                        it.toString().contains("PRIVATE_A_$gapMs") ||
                            it.totalBadgeQuantity == 2 ||
                            it.dialogState != CartDialogState.None
                    },
                )
                assertEquals(1, vm.uiState.value.totalBadgeQuantity)
                val contentB = vm.uiState.value.contentState as CartContentState.Content
                assertEquals(guestB, contentB.activeOwner)
                assertEquals("B_$gapMs", contentB.items.single().note)
                j2.cancel()
            }

            // Subcase B: Another screen STILL collects shared ObserveActiveGuestCartUseCase!
            // Cart stops for 1s, A -> B happens WITHOUT runCurrent(), Cart resumes immediately.
            val sharedCart = FakeCartRepository()
            val guestA = sharedCart.setActiveGuestDirect("shared_a")
            val lineA = sharedCart.seedItem(guestA, pizza, quantity = 2, note = "SHARED_PRIVATE_A")
            val sharedObserver =
                ObserveActiveGuestCartUseCase(
                    cartRepository = sharedCart,
                    calculateCartTotalUseCase = CalculateCartTotalUseCase(),
                    applicationScope = backgroundScope,
                    stopTimeoutMillis = 5_000L,
                )
            val otherScreenJob =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    sharedObserver.cartState.collect {}
                }
            val sharedVm =
                CartViewModel(
                    cartRepository = sharedCart,
                    foodRepository = foodRepo,
                    observeActiveGuestCartUseCase = sharedObserver,
                    calculateCartEstimateUseCase =
                        CalculateCartEstimateUseCase(CalculateCartTotalUseCase()),
                )
            val cartJob1 =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    sharedVm.uiState.collect {}
                }
            runCurrent()
            sharedVm.openEditNoteDialog(lineA.id)
            runCurrent()
            cartJob1.cancel()
            advanceTimeBy(1_000L)

            val guestB = sharedCart.setActiveGuestDirect("shared_b")
            sharedCart.seedItem(guestB, pizza, quantity = 1, note = "SHARED_B")
            // NO runCurrent() before collecting!
            val sharedEmissions = mutableListOf<CartScreenUiState>()
            val cartJob2 =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    sharedVm.uiState.collect { sharedEmissions.add(it) }
                }
            val firstShared = sharedEmissions.first()
            assertFalse(firstShared.toString().contains("SHARED_PRIVATE_A"))
            assertEquals(0, firstShared.totalBadgeQuantity)
            runCurrent()
            assertTrue(
                sharedEmissions.none {
                    it.toString().contains("SHARED_PRIVATE_A") ||
                        it.totalBadgeQuantity == 2 ||
                        it.dialogState != CartDialogState.None
                }
            )
            assertEquals(1, sharedVm.uiState.value.totalBadgeQuantity)

            // Subcase C: Same owner B returns (rotation within 5s) -> preserves B's open dialog &
            // data!
            val lineB = sharedCart.getCartSnapshot(guestB).single()
            sharedVm.openEditNoteDialog(lineB.id)
            runCurrent()
            cartJob2.cancel()
            advanceTimeBy(500L)
            val cartJobRotate =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    sharedVm.uiState.collect {}
                }
            runCurrent()
            assertEquals(1, sharedVm.uiState.value.totalBadgeQuantity)
            assertTrue(sharedVm.uiState.value.dialogState is CartDialogState.EditNote)

            cartJobRotate.cancel()
            otherScreenJob.cancel()
        }

    @Test
    fun task413_p202_incrementAndPriceUpdate_invalidatedBeforeOrDuringVerify_abortCleanlyAndAllowConcurrentDistinctFoods() =
        runTest(mainDispatcherRule.testDispatcher) {
            val pizza89k = TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L)
            val burger75k =
                TestMenuFixtures.food(id = "food_002", name = "Burger bò", priceVnd = 75_000L)
            val foodRepo = verifiedFoodRepo(pizza89k, burger75k)
            val cartRepo = FakeCartRepository()
            val guest = cartRepo.setActiveGuestDirect("p202_cart_a")
            val pizzaLine = cartRepo.seedItem(guest, pizza89k, quantity = 1)
            val burgerLine = cartRepo.seedItem(guest, burger75k, quantity = 1)

            val vm = createViewModel(cartRepo, foodRepo)
            val collectJob =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.uiState.collect {}
                }
            runCurrent()

            // 1. Increment: queued before coroutine/verify starts -> background + disconnect +
            //    foreground + Verified(2) happens BEFORE coroutine resumes -> aborted with 0 verify
            vm.incrementQuantity(pizzaLine.id)
            // Note: StandardTestDispatcher has NOT dispatched the launched coroutine yet!
            foodRepo.onAppBackgrounded()
            foodRepo.emitMenuSyncState(MenuSyncState.Unverified(UnverifiedReason.DISCONNECTED))
            foodRepo.onAppForegrounded()
            foodRepo.emitMenuSyncState(MenuSyncState.Verified(2L))
            runCurrent()

            assertEquals(0, foodRepo.verifyFoodCallCount)
            assertEquals(
                1,
                cartRepo.getCartSnapshot(guest).first { it.id == pizzaLine.id }.quantity,
            )
            val contentAfterIncAbort = vm.uiState.value.contentState as CartContentState.Content
            assertFalse(contentAfterIncAbort.items.first { it.cartItemId == pizzaLine.id }.isBusy)

            // 2. Increment: background/reconnect happens WHILE waiting inside verify (e.g., mutex)
            //    even if fake verify returns Orderable with new epoch -> rejected, no write!
            val verifyGateInc = CompletableDeferred<FoodVerificationResult>()
            foodRepo.onVerifyFoodForCart = { verifyGateInc.await() }
            vm.incrementQuantity(pizzaLine.id)
            runCurrent()
            foodRepo.onAppBackgrounded()
            foodRepo.emitMenuSyncState(MenuSyncState.Unverified(UnverifiedReason.DISCONNECTED))
            foodRepo.onAppForegrounded()
            foodRepo.emitMenuSyncState(MenuSyncState.Verified(3L))
            verifyGateInc.complete(
                FoodVerificationResult.Orderable(
                    food = pizza89k,
                    verifiedSyncGeneration = 3L,
                    verificationEpoch = foodRepo.verificationEpoch,
                    foodMutationEpoch = foodRepo.foodMutationEpoch(pizza89k.id),
                )
            )
            runCurrent()
            assertEquals(
                1,
                cartRepo.getCartSnapshot(guest).first { it.id == pizzaLine.id }.quantity,
            )

            // 3. Price update: queued before coroutine starts -> disconnect/reconnect happens
            //    before verify -> aborted with 0 write & busy cleared!
            val pizza97k = pizza89k.copy(priceVnd = 97_000L)
            foodRepo.onVerifyFoodForCart = null
            foodRepo.emitFoods(DataStreamState.Success(listOf(pizza97k, burger75k)))
            runCurrent()
            val verifyCountBeforePrice = foodRepo.verifyFoodCallCount
            vm.confirmUpdateItemPrice(pizzaLine.id)
            foodRepo.onAppBackgrounded()
            foodRepo.emitMenuSyncState(MenuSyncState.Unverified(UnverifiedReason.DISCONNECTED))
            foodRepo.onAppForegrounded()
            foodRepo.emitMenuSyncState(MenuSyncState.Verified(4L))
            runCurrent()

            assertEquals(verifyCountBeforePrice, foodRepo.verifyFoodCallCount)
            assertEquals(
                89_000L,
                cartRepo.getCartSnapshot(guest).first { it.id == pizzaLine.id }.unitPriceVnd,
            )

            // 4. Price update: invalidated while waiting in verify (mutex) -> aborted!
            val verifyGatePrice = CompletableDeferred<FoodVerificationResult>()
            foodRepo.onVerifyFoodForCart = { verifyGatePrice.await() }
            vm.confirmUpdateItemPrice(pizzaLine.id)
            runCurrent()
            foodRepo.onAppBackgrounded()
            foodRepo.emitMenuSyncState(MenuSyncState.Unverified(UnverifiedReason.DISCONNECTED))
            foodRepo.onAppForegrounded()
            foodRepo.emitMenuSyncState(MenuSyncState.Verified(5L))
            verifyGatePrice.complete(
                FoodVerificationResult.Orderable(
                    food = pizza97k,
                    verifiedSyncGeneration = 5L,
                    verificationEpoch = foodRepo.verificationEpoch,
                    foodMutationEpoch = foodRepo.foodMutationEpoch(pizza97k.id),
                )
            )
            runCurrent()
            assertEquals(
                89_000L,
                cartRepo.getCartSnapshot(guest).first { it.id == pizzaLine.id }.unitPriceVnd,
            )

            // 5. Fresh explicit user actions on TWO DISTINCT foods concurrently BOTH succeed!
            val pizzaGate = CompletableDeferred<Unit>()
            val burgerGate = CompletableDeferred<Unit>()
            foodRepo.onVerifyFoodForCart = { targetId ->
                if (targetId == pizza97k.id) {
                    pizzaGate.await()
                    FoodVerificationResult.Orderable(
                        food = pizza97k,
                        verifiedSyncGeneration = 6L,
                        verificationEpoch = foodRepo.verificationEpoch,
                        foodMutationEpoch = foodRepo.foodMutationEpoch(pizza97k.id),
                    )
                } else {
                    burgerGate.await()
                    FoodVerificationResult.Orderable(
                        food = burger75k,
                        verifiedSyncGeneration = 7L,
                        verificationEpoch = foodRepo.verificationEpoch,
                        foodMutationEpoch = foodRepo.foodMutationEpoch(burger75k.id),
                    )
                }
            }
            vm.confirmUpdateItemPrice(pizzaLine.id)
            vm.incrementQuantity(burgerLine.id)
            runCurrent()
            foodRepo.emitMenuSyncState(MenuSyncState.Verified(7L))
            burgerGate.complete(Unit)
            pizzaGate.complete(Unit)
            runCurrent()

            val finalRows = cartRepo.getCartSnapshot(guest).associateBy { it.id }
            assertEquals(97_000L, finalRows[pizzaLine.id]!!.unitPriceVnd)
            assertEquals(1, finalRows[pizzaLine.id]!!.quantity)
            assertEquals(2, finalRows[burgerLine.id]!!.quantity)
            assertEquals(3, vm.uiState.value.totalBadgeQuantity)

            collectJob.cancel()
        }

    @Test
    fun task413_p301_initialOwnerReadError_retriesCleanlyAcrossConsecutiveErrorsOwnerSwitchAndMultipleCollectors() =
        runTest(mainDispatcherRule.testDispatcher) {
            val pizza = TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L)
            val foodRepo = verifiedFoodRepo(pizza)
            val cartRepo = FakeCartRepository()
            val guestA = cartRepo.setActiveGuestDirect("p301_retry_a")
            val lineA = cartRepo.seedItem(guestA, pizza, quantity = 3, note = "PRIVATE_A")

            var shouldFailOwnerRead = false
            var ownerReadCalls = 0
            var activeOwnerFlowSubscribers = 0
            var maxOwnerFlowSubscribers = 0
            val trackedRepo =
                object : CartRepository by cartRepo {
                    override suspend fun getActiveGuestOwner(): CartOwner.Guest? {
                        ownerReadCalls++
                        if (shouldFailOwnerRead) {
                            throw IllegalStateException(
                                "Simulated transient owner read #$ownerReadCalls"
                            )
                        }
                        return cartRepo.getActiveGuestOwner()
                    }

                    override fun observeActiveGuestOwner() =
                        kotlinx.coroutines.flow.flow {
                            activeOwnerFlowSubscribers++
                            if (activeOwnerFlowSubscribers > maxOwnerFlowSubscribers) {
                                maxOwnerFlowSubscribers = activeOwnerFlowSubscribers
                            }
                            try {
                                cartRepo.observeActiveGuestOwner().collect { emit(it) }
                            } finally {
                                activeOwnerFlowSubscribers--
                            }
                        }
                }

            val totalUseCase = CalculateCartTotalUseCase()
            val sharedObserver =
                ObserveActiveGuestCartUseCase(
                    cartRepository = trackedRepo,
                    calculateCartTotalUseCase = totalUseCase,
                    applicationScope = backgroundScope,
                    stopTimeoutMillis = 5_000L,
                )
            val cartVm =
                CartViewModel(
                    cartRepository = trackedRepo,
                    foodRepository = foodRepo,
                    observeActiveGuestCartUseCase = sharedObserver,
                    calculateCartEstimateUseCase = CalculateCartEstimateUseCase(totalUseCase),
                )
            val homeVm =
                com.example.foodapp.feature.home.HomeViewModel(
                    foodRepository = foodRepo,
                    observeActiveGuestCartUseCase = sharedObserver,
                )

            // Step 1: Guest A opens EditNote dialog -> stop -> switch A -> B -> fail TWO
            // consecutive
            // initial owner reads on resume -> verify A's dialog/note never leak!
            val jInitial =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    cartVm.uiState.collect {}
                }
            runCurrent()
            cartVm.openEditNoteDialog(lineA.id)
            runCurrent()
            assertTrue(cartVm.uiState.value.dialogState is CartDialogState.EditNote)
            jInitial.cancel()
            runCurrent()

            val guestB = cartRepo.setActiveGuestDirect("p301_retry_b")
            cartRepo.seedItem(guestB, pizza, quantity = 2, note = "B_ITEM")

            ownerReadCalls = 0
            shouldFailOwnerRead = true
            val emissions = mutableListOf<CartScreenUiState>()
            val jCart =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    cartVm.uiState.collect { emissions.add(it) }
                }
            val jHome =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    homeVm.cartBadgeCount.collect {}
                }
            runCurrent()

            // Attempt 1 failed -> ReadError, safe badge 0, no dialog A, menu/settings NOT retried
            assertTrue(cartVm.uiState.value.contentState is CartContentState.ReadError)
            assertEquals(0, cartVm.uiState.value.totalBadgeQuantity)
            assertEquals(0, homeVm.cartBadgeCount.value)
            assertEquals(CartDialogState.None, cartVm.uiState.value.dialogState)
            assertTrue(emissions.none { it.toString().contains("PRIVATE_A") })

            // Step 2: Retry #1 hits consecutive error -> stays ReadError (never leaks A),
            // transitions cleanly through Loading!
            val callsAfterFirstFail = ownerReadCalls
            cartVm.retryCartRead()
            runCurrent()
            assertTrue(ownerReadCalls > callsAfterFirstFail)
            assertTrue(cartVm.uiState.value.contentState is CartContentState.ReadError)
            assertEquals(0, cartVm.uiState.value.totalBadgeQuantity)
            assertTrue(emissions.none { it.toString().contains("PRIVATE_A") })

            // Step 3: Rapid double retry -> succeeds cleanly, recovers Cart B (badge 2) AND Home
            // badge (2), with at most 1 shared Room owner observer!
            shouldFailOwnerRead = false
            cartVm.retryCartRead()
            cartVm.retryCartRead()
            runCurrent()

            val recoveredContent = cartVm.uiState.value.contentState as CartContentState.Content
            assertEquals(guestB, recoveredContent.activeOwner)
            assertEquals(2, cartVm.uiState.value.totalBadgeQuantity)
            assertEquals(2, homeVm.cartBadgeCount.value)
            assertEquals(listOf("B_ITEM"), recoveredContent.items.map { it.note })
            assertEquals(CartDialogState.None, cartVm.uiState.value.dialogState)
            assertTrue(emissions.none { it.toString().contains("PRIVATE_A") })
            assertEquals(1, maxOwnerFlowSubscribers)

            // Step 4: Live Room updates continue arriving after retry recovery!
            cartRepo.seedItem(guestB, pizza, quantity = 1, note = "B_AFTER_RETRY")
            runCurrent()
            assertEquals(3, cartVm.uiState.value.totalBadgeQuantity)
            assertEquals(3, homeVm.cartBadgeCount.value)

            // Step 5: Cart retry was 100% independent of menu & StoreSettings retries!
            assertEquals(0, foodRepo.categoriesRetryCount)
            assertEquals(0, foodRepo.foodsRetryCount)
            assertEquals(0, foodRepo.menuSyncRetryCount)
            assertEquals(0, foodRepo.storeSettingsRetryCount)

            jCart.cancel()
            jHome.cancel()
        }

    @Test
    fun task413_p301_observeCartStateVerifiedOnStart_propagatesCancellationWithoutEmittingReadError() =
        runTest(mainDispatcherRule.testDispatcher) {
            val cartRepo = FakeCartRepository()
            val ownerReadEntered = CompletableDeferred<Unit>()
            val neverResumes = CompletableDeferred<Unit>()
            val cancellingRepo =
                object : CartRepository by cartRepo {
                    override suspend fun getActiveGuestOwner(): CartOwner.Guest? {
                        ownerReadEntered.complete(Unit)
                        neverResumes.await()
                        return cartRepo.getActiveGuestOwner()
                    }
                }
            val observer =
                ObserveActiveGuestCartUseCase(
                    cartRepository = cancellingRepo,
                    calculateCartTotalUseCase = CalculateCartTotalUseCase(),
                    applicationScope = backgroundScope,
                    stopTimeoutMillis = 0L,
                )
            val emitted = mutableListOf<com.example.foodapp.domain.usecase.ActiveGuestCartState>()
            var caughtCancellation = false
            val collectJob =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    try {
                        observer.observeCartStateVerifiedOnStart().collect { emitted.add(it) }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        caughtCancellation = true
                        throw e
                    }
                }
            runCurrent()
            assertTrue(ownerReadEntered.isCompleted)
            collectJob.cancel()
            runCurrent()
            assertTrue(caughtCancellation && collectJob.isCancelled)
            assertTrue(
                "CancellationException must never be swallowed into ReadError: $emitted",
                emitted.none {
                    it is com.example.foodapp.domain.usecase.ActiveGuestCartState.ReadError
                },
            )
        }

    @Test
    fun task112_removeItem_emitsUndoCandidate_andUndoRestoresItemInSameSession() =
        runTest(mainDispatcherRule.testDispatcher) {
            val pizza = TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L)
            val foodRepo = verifiedFoodRepo(pizza)
            val cartRepo = FakeCartRepository()
            val guest = cartRepo.setActiveGuestDirect("guest_undo_ok")
            val line = cartRepo.seedItem(guest, pizza, quantity = 2, note = "Ít cay")

            val vm = createViewModel(cartRepo, foodRepo)
            val events = mutableListOf<CartEvent>()
            val uiJob =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.uiState.collect {}
                }
            val eventJob =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.events.collect { events.add(it) }
                }
            runCurrent()

            // Remove single item -> Cart moves to Empty and emits ItemRemovedUndoable
            vm.removeItem(line.id)
            runCurrent()
            assertEquals(CartContentState.Empty, vm.uiState.value.contentState)
            assertEquals(0, vm.uiState.value.totalBadgeQuantity)
            val undoEvent = events.filterIsInstance<CartEvent.ItemRemovedUndoable>().single()
            assertEquals(guest, undoEvent.candidate.owner)
            assertEquals(pizza.id, undoEvent.candidate.foodId)
            assertEquals(2, undoEvent.candidate.quantity)
            assertEquals("Ít cay", undoEvent.candidate.note)

            // Undo in same session -> re-verifies live food and restores exact quantity & note
            vm.undoRemoveItem(undoEvent.candidate)
            runCurrent()
            val restored = vm.uiState.value.contentState as CartContentState.Content
            assertEquals(1, restored.items.size)
            assertEquals(2, restored.items.single().quantity)
            assertEquals("Ít cay", restored.items.single().note)
            assertEquals(2, vm.uiState.value.totalBadgeQuantity)
            assertEquals(CartActionMessage.UndoRestored(pizza.name), vm.uiState.value.actionMessage)

            uiJob.cancel()
            eventJob.cancel()
        }

    @Test
    fun task112_undoRemoveItem_blockedOnOwnerOrSessionChange_andDoubleTapIsIdempotent() =
        runTest(mainDispatcherRule.testDispatcher) {
            val pizza = TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L)
            val burger = TestMenuFixtures.food(id = "food_002", priceVnd = 75_000L)
            val foodRepo = verifiedFoodRepo(pizza, burger)
            val cartRepo = FakeCartRepository()
            val guestA = cartRepo.setActiveGuestDirect("guest_undo_a")
            val lineA = cartRepo.seedItem(guestA, pizza, quantity = 2, note = "PRIVATE_A")

            val vm = createViewModel(cartRepo, foodRepo)
            val events = mutableListOf<CartEvent>()
            val uiJob =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.uiState.collect {}
                }
            val eventJob =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.events.collect { events.add(it) }
                }
            runCurrent()

            vm.removeItem(lineA.id)
            runCurrent()
            val candidateA =
                events.filterIsInstance<CartEvent.ItemRemovedUndoable>().single().candidate

            // Switch to guest B -> DismissUndoSnackbar emitted; calling stale Undo for A writes
            // ZERO rows to A or B
            val guestB = cartRepo.setActiveGuestDirect("guest_undo_b")
            cartRepo.seedItem(guestB, burger, quantity = 1, note = "ONLY_B")
            runCurrent()
            assertTrue(events.any { it is CartEvent.DismissUndoSnackbar })

            vm.undoRemoveItem(candidateA)
            runCurrent()
            assertTrue(cartRepo.getCartSnapshot(guestA).isEmpty())
            val bItems = cartRepo.getCartSnapshot(guestB)
            assertEquals(1, bItems.size)
            assertEquals("food_002", bItems.single().foodId)
            assertEquals("ONLY_B", bItems.single().note)

            // Double-tap Undo on guest B is strictly idempotent (restores only once)
            val lineB = bItems.single()
            vm.removeItem(lineB.id)
            runCurrent()
            val candidateB =
                events.filterIsInstance<CartEvent.ItemRemovedUndoable>().last().candidate

            val verifyGate = CompletableDeferred<FoodVerificationResult>()
            foodRepo.onVerifyFoodForCart = { verifyGate.await() }
            vm.undoRemoveItem(candidateB)
            vm.undoRemoveItem(candidateB) // second rapid tap dropped by atomic CAS
            runCurrent()
            verifyGate.complete(FoodVerificationResult.Orderable(burger))
            runCurrent()
            foodRepo.onVerifyFoodForCart = null

            assertEquals(1, cartRepo.getCartSnapshot(guestB).size)
            assertEquals(1, cartRepo.getCartSnapshot(guestB).single().quantity)

            uiJob.cancel()
            eventJob.cancel()
        }

    @Test
    fun task112_undoRemoveItem_blockedWhenOutOfStock_priceChanged_unverified_orExceedsMax99() =
        runTest(mainDispatcherRule.testDispatcher) {
            val pizza = TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L)
            val foodRepo = verifiedFoodRepo(pizza)
            val cartRepo = FakeCartRepository()
            val guest = cartRepo.setActiveGuestDirect("guest_undo_guards")

            val vm = createViewModel(cartRepo, foodRepo)
            val events = mutableListOf<CartEvent>()
            val uiJob =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.uiState.collect {}
                }
            val eventJob =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.events.collect { events.add(it) }
                }
            runCurrent()

            // 1. Out of stock blocks Undo
            val l1 = cartRepo.seedItem(guest, pizza, quantity = 1, note = "N1")
            runCurrent()
            vm.removeItem(l1.id)
            runCurrent()
            val c1 = events.filterIsInstance<CartEvent.ItemRemovedUndoable>().last().candidate
            foodRepo.emitFoods(DataStreamState.Success(listOf(pizza.copy(isAvailable = false))))
            runCurrent()
            vm.undoRemoveItem(c1)
            runCurrent()
            assertTrue(cartRepo.getCartSnapshot(guest).isEmpty())
            assertEquals(
                CartActionMessage.Resource(R.string.cart_undo_blocked_unavailable),
                vm.uiState.value.actionMessage,
            )

            // 2. Price changed blocks Undo with UndoPriceChanged
            foodRepo.emitFoods(DataStreamState.Success(listOf(pizza)))
            runCurrent()
            val l2 = cartRepo.seedItem(guest, pizza, quantity = 1, note = "N2")
            runCurrent()
            vm.removeItem(l2.id)
            runCurrent()
            val c2 = events.filterIsInstance<CartEvent.ItemRemovedUndoable>().last().candidate
            val pizza99k = pizza.copy(priceVnd = 99_000L)
            foodRepo.emitFoods(DataStreamState.Success(listOf(pizza99k)))
            runCurrent()
            vm.undoRemoveItem(c2)
            runCurrent()
            assertTrue(cartRepo.getCartSnapshot(guest).isEmpty())
            assertEquals(
                CartActionMessage.UndoPriceChanged(pizza99k.name, 99_000L),
                vm.uiState.value.actionMessage,
            )

            // 3. Offline / Unverified menu blocks Undo
            foodRepo.emitFoods(DataStreamState.Success(listOf(pizza)))
            runCurrent()
            val l3 = cartRepo.seedItem(guest, pizza, quantity = 1, note = "N3")
            runCurrent()
            vm.removeItem(l3.id)
            runCurrent()
            val c3 = events.filterIsInstance<CartEvent.ItemRemovedUndoable>().last().candidate
            foodRepo.emitMenuSyncState(MenuSyncState.Unverified(UnverifiedReason.DISCONNECTED))
            runCurrent()
            vm.undoRemoveItem(c3)
            runCurrent()
            assertTrue(cartRepo.getCartSnapshot(guest).isEmpty())
            assertEquals(
                CartActionMessage.Resource(R.string.cart_undo_blocked_unverified),
                vm.uiState.value.actionMessage,
            )

            // 4. Quantity cap > 99 when merging back into an existing line blocks Undo
            foodRepo.emitMenuSyncState(MenuSyncState.Verified(5L))
            runCurrent()
            val l4 = cartRepo.seedItem(guest, pizza, quantity = 5, note = "CAP")
            runCurrent()
            vm.removeItem(l4.id)
            runCurrent()
            val c4 = events.filterIsInstance<CartEvent.ItemRemovedUndoable>().last().candidate
            cartRepo.seedItem(guest, pizza, quantity = 96, note = "CAP")
            runCurrent()
            vm.undoRemoveItem(c4)
            runCurrent()
            assertEquals(96, cartRepo.getCartSnapshot(guest).single().quantity)
            assertTrue(vm.uiState.value.actionMessage is CartActionMessage.QuantityLimitExceeded)

            uiJob.cancel()
            eventJob.cancel()
        }

    @Test
    fun task1121_p201_undoRestoresActualDeletedSnapshot_afterConcurrentQuantityNoteAndPriceMutation() =
        runTest(mainDispatcherRule.testDispatcher) {
            val pizza89k = TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L)
            val pizza95k = pizza89k.copy(priceVnd = 95_000L)
            val foodRepo = verifiedFoodRepo(pizza89k)
            val cartRepo = FakeCartRepository()
            val guest = cartRepo.setActiveGuestDirect("guest_p201")
            val line = cartRepo.seedItem(guest, pizza89k, quantity = 2, note = "Ít cay")
            cartRepo.seedItem(guest, pizza89k, quantity = 1, note = "Second")

            val vm = createViewModel(cartRepo, foodRepo)
            val events = mutableListOf<CartEvent>()
            val uiJob =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.uiState.collect {}
                }
            val eventJob =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.events.collect { events.add(it) }
                }
            runCurrent()

            // Concurrent storage updates happen BEFORE removeItem executes its transaction
            // while uiState still reflects stale quantity=2, note="Ít cay", price=89_000.
            cartRepo.adjustItemQuantity(guest, line.id, -1, null, null) { true }
            cartRepo.updateItemNote(guest, line.id, "Không hành", rejectIfMergedPriceDiffers = true)
            cartRepo.updateItemPriceSnapshot(guest, line.id, 89_000L, pizza95k) { true }
            foodRepo.emitFoods(DataStreamState.Success(listOf(pizza95k)))

            vm.removeItem(line.id)
            runCurrent()

            val candidate =
                events.filterIsInstance<CartEvent.ItemRemovedUndoable>().single().candidate
            assertEquals(1, candidate.quantity)
            assertEquals("Không hành", candidate.note)
            assertEquals(95_000L, candidate.expectedUnitPriceVnd)
            assertEquals(guest, candidate.owner)

            vm.undoRemoveItem(candidate)
            runCurrent()

            val restored = cartRepo.getCartSnapshot(guest).single { it.note == "Không hành" }
            assertEquals(1, restored.quantity)
            assertEquals(95_000L, restored.unitPriceVnd)
            assertEquals(guest, restored.owner)

            uiJob.cancel()
            eventJob.cancel()
        }

    @Test
    fun task1121_p202_clearAllInvalidatesPendingCandidate_inFlightUndo_andConcurrentRemove() =
        runTest(mainDispatcherRule.testDispatcher) {
            val pizza = TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L)
            val foodRepo = verifiedFoodRepo(pizza)
            val cartRepo = FakeCartRepository()
            val guest = cartRepo.setActiveGuestDirect("guest_p202")
            val lineA = cartRepo.seedItem(guest, pizza, quantity = 2, note = "A")
            cartRepo.seedItem(guest, pizza, quantity = 1, note = "B")

            val vm = createViewModel(cartRepo, foodRepo)
            val events = mutableListOf<CartEvent>()
            val uiJob =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.uiState.collect {}
                }
            val eventJob =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.events.collect { events.add(it) }
                }
            runCurrent()

            // Case 1: Undo suspended at Firebase verify -> Clear All succeeds -> late verify
            // returns
            vm.removeItem(lineA.id)
            runCurrent()
            val c1 = events.filterIsInstance<CartEvent.ItemRemovedUndoable>().last().candidate
            val verifyGate = CompletableDeferred<FoodVerificationResult>()
            foodRepo.onVerifyFoodForCart = { verifyGate.await() }
            vm.undoRemoveItem(c1)
            runCurrent()
            assertEquals(1, foodRepo.verifyFoodCallCount)

            vm.requestClearAllConfirmation()
            vm.confirmClearAll()
            runCurrent()
            assertEquals(0, vm.uiState.value.totalBadgeQuantity)
            assertTrue(events.any { it is CartEvent.DismissUndoSnackbar })

            verifyGate.complete(FoodVerificationResult.Orderable(pizza))
            runCurrent()
            assertEquals(0, vm.uiState.value.totalBadgeQuantity)
            assertTrue(cartRepo.getCartSnapshot(guest).isEmpty())

            // Case 2: Undo already past Firebase verify, paused right inside storage addItem ->
            // Clear All runs -> addItem isWriteStillValid aborts!
            foodRepo.onVerifyFoodForCart = null
            val lineC = cartRepo.seedItem(guest, pizza, quantity = 3, note = "C")
            cartRepo.seedItem(guest, pizza, quantity = 1, note = "D")
            runCurrent()
            vm.removeItem(lineC.id)
            runCurrent()
            val c2 = events.filterIsInstance<CartEvent.ItemRemovedUndoable>().last().candidate

            val addGate = CompletableDeferred<Unit>()
            cartRepo.onAddItemHook = { addGate.await() }
            vm.undoRemoveItem(c2)
            runCurrent()

            vm.requestClearAllConfirmation()
            vm.confirmClearAll()
            runCurrent()
            addGate.complete(Unit)
            runCurrent()
            cartRepo.onAddItemHook = null
            assertEquals(0, vm.uiState.value.totalBadgeQuantity)
            assertTrue(cartRepo.getCartSnapshot(guest).isEmpty())

            // Case 3: Pending candidate (not tapped yet) + Clear All -> late undo callback ignored
            val lineE = cartRepo.seedItem(guest, pizza, quantity = 2, note = "E")
            cartRepo.seedItem(guest, pizza, quantity = 1, note = "F")
            runCurrent()
            vm.removeItem(lineE.id)
            runCurrent()
            val c3 = events.filterIsInstance<CartEvent.ItemRemovedUndoable>().last().candidate
            vm.requestClearAllConfirmation()
            vm.confirmClearAll()
            runCurrent()
            vm.undoRemoveItem(c3)
            runCurrent()
            assertEquals(0, vm.uiState.value.totalBadgeQuantity)
            assertTrue(cartRepo.getCartSnapshot(guest).isEmpty())

            // Case 4: Concurrent removeItem paused in storage when Clear All executes must NOT
            // publish a post-clear Undo candidate.
            val lineG = cartRepo.seedItem(guest, pizza, quantity = 2, note = "G")
            cartRepo.seedItem(guest, pizza, quantity = 1, note = "H")
            runCurrent()
            val undoCountBefore = events.count { it is CartEvent.ItemRemovedUndoable }
            val removeGate = CompletableDeferred<Unit>()
            cartRepo.onRemoveItemHook = { removeGate.await() }
            vm.removeItem(lineG.id)
            runCurrent()
            vm.requestClearAllConfirmation()
            vm.confirmClearAll()
            runCurrent()
            removeGate.complete(Unit)
            runCurrent()
            cartRepo.onRemoveItemHook = null
            assertEquals(undoCountBefore, events.count { it is CartEvent.ItemRemovedUndoable })
            assertTrue(cartRepo.getCartSnapshot(guest).isEmpty())

            uiJob.cancel()
            eventJob.cancel()
        }

    @Test
    fun task1121_p203_undoInvalidatedAcrossUnavailable_sameUidRelogin_guestSwitch_andStoppedCollector() =
        runTest(mainDispatcherRule.testDispatcher) {
            val pizza = TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L)
            val foodRepo = verifiedFoodRepo(pizza)
            val cartRepo = FakeCartRepository()
            val customerA = UserSessionState.Customer(AuthUser("uid_a", "a@example.test"))
            val customerB = UserSessionState.Customer(AuthUser("uid_b", "b@example.test"))
            val sessionFlow = MutableStateFlow<UserSessionState>(customerA)
            val genFlow = MutableStateFlow(1L)
            val sessionProvider =
                object : SessionStateProvider {
                    override val sessionState = sessionFlow
                    override val sessionGenerationFlow = genFlow
                }

            val line1 = cartRepo.seedItem(customerA.cartOwner, pizza, quantity = 2, note = "N1")
            val line2 = cartRepo.seedItem(customerA.cartOwner, pizza, quantity = 1, note = "Keep")

            val vm = createViewModel(cartRepo, foodRepo, sessionProvider)
            val events = mutableListOf<CartEvent>()
            var uiJob =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.uiState.collect {}
                }
            val eventJob =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.events.collect { events.add(it) }
                }
            runCurrent()

            // 1. A -> VerifyingRole -> A blocks BOTH stale candidate and in-flight Undo
            vm.removeItem(line1.id)
            runCurrent()
            val staleAfterUnavailable =
                events.filterIsInstance<CartEvent.ItemRemovedUndoable>().last().candidate
            val gate1 = CompletableDeferred<FoodVerificationResult>()
            foodRepo.onVerifyFoodForCart = { gate1.await() }
            vm.undoRemoveItem(staleAfterUnavailable)
            runCurrent()

            sessionFlow.value = UserSessionState.VerifyingRole(customerA.user)
            runCurrent()
            assertEquals(0, vm.uiState.value.totalBadgeQuantity)
            sessionFlow.value = customerA
            runCurrent()
            assertEquals(1, vm.uiState.value.totalBadgeQuantity)

            gate1.complete(FoodVerificationResult.Orderable(pizza))
            vm.undoRemoveItem(staleAfterUnavailable) // double-tap / stale callback
            runCurrent()
            assertEquals(1, vm.uiState.value.totalBadgeQuantity)
            assertEquals(
                listOf(line2.id),
                cartRepo.getCartSnapshot(customerA.cartOwner).map { it.id },
            )

            // 2. Fresh remove + undo on new verified session A works, then same-UID re-login
            // (sessionGenerationFlow 1 -> 2) while UI collector is STOPPED blocks stale Undo!
            foodRepo.onVerifyFoodForCart = null
            val line3 = cartRepo.seedItem(customerA.cartOwner, pizza, quantity = 2, note = "N3")
            runCurrent()
            vm.removeItem(line3.id)
            runCurrent()
            val cBeforeRelogin =
                events.filterIsInstance<CartEvent.ItemRemovedUndoable>().last().candidate

            // Stop UI collector (simulates backgrounding) while session re-authenticates same UID
            uiJob.cancel()
            runCurrent()
            genFlow.value = 2L
            runCurrent()

            uiJob =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.uiState.collect {}
                }
            runCurrent()
            vm.undoRemoveItem(cBeforeRelogin)
            runCurrent()
            assertEquals(1, vm.uiState.value.totalBadgeQuantity)

            // 3. A -> Guest -> B blocks stale candidate from A and leaves B clean
            val line4 = cartRepo.seedItem(customerA.cartOwner, pizza, quantity = 2, note = "N4")
            runCurrent()
            vm.removeItem(line4.id)
            runCurrent()
            val cFromA = events.filterIsInstance<CartEvent.ItemRemovedUndoable>().last().candidate
            sessionFlow.value = UserSessionState.Guest
            genFlow.value = 3L
            runCurrent()
            sessionFlow.value = customerB
            genFlow.value = 4L
            runCurrent()
            vm.undoRemoveItem(cFromA)
            runCurrent()
            assertTrue(cartRepo.getCartSnapshot(customerB.cartOwner).isEmpty())
            assertEquals(1, cartRepo.getCartSnapshot(customerA.cartOwner).size)

            uiJob.cancel()
            eventJob.cancel()
        }
}
