package com.example.foodapp.feature.checkout

import androidx.lifecycle.SavedStateHandle
import com.example.foodapp.domain.model.CartOwner
import com.example.foodapp.domain.model.Category
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.Food
import com.example.foodapp.domain.model.StoreSettings
import com.example.foodapp.domain.model.UserAddress
import com.example.foodapp.domain.model.UserRole
import com.example.foodapp.domain.session.UserSessionManager
import com.example.foodapp.domain.usecase.CheckoutBlockReason
import com.example.foodapp.domain.usecase.CheckoutCoordinator
import com.example.foodapp.domain.usecase.QuoteChangeDetail
import com.example.foodapp.domain.usecase.ValidateCheckoutUseCase
import com.example.foodapp.testutil.FakeAuthRepository
import com.example.foodapp.testutil.FakeCartRepository
import com.example.foodapp.testutil.FakeFoodRepository
import com.example.foodapp.testutil.FakeOrderRepository
import com.example.foodapp.testutil.FakeUserRepository
import com.example.foodapp.testutil.MainDispatcherRule
import java.util.Calendar
import java.util.TimeZone
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CheckoutViewModelTest {

    @get:Rule val mainDispatcherRule = MainDispatcherRule()

    private val category = Category("cat_001", "Pizza", "")
    private val food1 =
        Food(
            id = "food_001",
            categoryId = "cat_001",
            name = "Pizza Margherita",
            description = "Desc",
            priceVnd = 89_000L,
            imagePath = "file:///android_asset/food/margherita.jpg",
            rating = 4.5,
            preparationTimeMinutes = 15,
            calories = 550,
            isActive = true,
            isAvailable = true,
            isFeatured = true,
            createdAt = 1L,
            updatedAt = 1L,
        )
    private val settings =
        StoreSettings(
            storeName = "Love Food",
            address = "125 NTMK",
            phone = "0901234567",
            isAcceptingOrders = true,
            openingTime = "08:00",
            closingTime = "22:00",
            timezone = "Asia/Ho_Chi_Minh",
            shippingFeeVnd = 15_000L,
            freeShippingThresholdVnd = 150_000L,
            minimumOrderVnd = 30_000L,
            estimatedPreparationMinutes = 20,
            updatedAt = 1L,
        )
    private val addrA =
        UserAddress(
            id = "addr_a",
            recipientName = "Nguyễn Văn A",
            phone = "0901234567",
            addressLine = "125 Nguyễn Thị Minh Khai, Quận 1",
            isDefault = true,
        )

    private fun noonVietnamMillis(): Long {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("Asia/Ho_Chi_Minh"))
        cal.set(2026, Calendar.DECEMBER, 18, 12, 0, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    @Test
    fun tc08_tc25_livePriceChangeRequiresConfirmationAndPlaceOrderEmitsOrderId() = runTest {
        val authRepo = FakeAuthRepository()
        val userRepo = FakeUserRepository()
        val cartRepo = FakeCartRepository()
        val foodRepo =
            FakeFoodRepository().apply {
                emitCategories(DataStreamState.Success(listOf(category)))
                emitFoods(DataStreamState.Success(listOf(food1)))
                emitStoreSettings(DataStreamState.Success(settings))
                setRtdbConnected(true)
                setServerTimeOffsetMillis(0L)
            }
        val orderRepo =
            FakeOrderRepository(cartRepository = cartRepo, clockMillis = ::noonVietnamMillis)
        val sessionManager = UserSessionManager(authRepo, userRepo, cartRepo, backgroundScope)
        userRepo.rolesByUid["uid-a"] = UserRole.CUSTOMER
        userRepo.addressesByUid.value = mapOf("uid-a" to listOf(addrA))
        authRepo.seedAccount(email = "a@example.com", password = "password123", uid = "uid-a")
        sessionManager.signIn("a@example.com", "password123")
        advanceUntilIdle()
        cartRepo.addItem(CartOwner.Account("uid-a"), food1, 1, "Ít cay")

        val coordinator =
            CheckoutCoordinator(
                orderRepository = orderRepo,
                cartRepository = cartRepo,
                foodRepository = foodRepo,
                userSessionManager = sessionManager,
                validateCheckoutUseCase = ValidateCheckoutUseCase(),
                orderIdGenerator = { "11111111-1111-4111-8111-111111111111" },
                clockMillis = ::noonVietnamMillis,
            )
        val vm =
            CheckoutViewModel(
                savedStateHandle = SavedStateHandle(),
                userSessionManager = sessionManager,
                cartRepository = cartRepo,
                foodRepository = foodRepo,
                userRepository = userRepo,
                orderRepository = orderRepo,
                validateCheckoutUseCase = ValidateCheckoutUseCase(),
                checkoutCoordinator = coordinator,
                clockMillis = ::noonVietnamMillis,
            )

        val collector = backgroundScope.launch { vm.uiState.collect {} }
        advanceUntilIdle()
        assertTrue(vm.uiState.value.canPlaceOrder)
        assertEquals(104_000L, vm.uiState.value.activeQuote?.totalAmountVnd)

        // Admin changes price live 89k -> 99k while customer is on Checkout (TC08 / TC25)
        foodRepo.emitFoods(DataStreamState.Success(listOf(food1.copy(priceVnd = 99_000L))))
        advanceUntilIdle()
        assertFalse(vm.uiState.value.canPlaceOrder)
        assertTrue(
            vm.uiState.value.quoteChangesRequiringConfirmation.any {
                it is QuoteChangeDetail.ItemPriceChanged &&
                    it.oldUnitPriceVnd == 89_000L &&
                    it.newUnitPriceVnd == 99_000L
            }
        )

        // Customer confirms new quote -> button re-enables and places order at new price
        vm.confirmQuoteChanges()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.canPlaceOrder)

        val completedEvents = mutableListOf<String>()
        val eventCollector =
            backgroundScope.launch { vm.orderCompletedEvents.collect { completedEvents.add(it) } }
        vm.placeOrder()
        advanceUntilIdle()

        assertEquals(listOf("11111111-1111-4111-8111-111111111111"), completedEvents)
        assertEquals(114_000L, orderRepo.allServerOrders().single().totalAmountVnd)
        collector.cancel()
        eventCollector.cancel()
    }

    @Test
    fun sessionSwitchClearsOrderNoteDraftAndSelectedAddress() = runTest {
        val authRepo = FakeAuthRepository()
        val userRepo = FakeUserRepository()
        val cartRepo = FakeCartRepository()
        val foodRepo =
            FakeFoodRepository().apply {
                emitCategories(DataStreamState.Success(listOf(category)))
                emitFoods(DataStreamState.Success(listOf(food1)))
                emitStoreSettings(DataStreamState.Success(settings))
            }
        val orderRepo =
            FakeOrderRepository(cartRepository = cartRepo, clockMillis = ::noonVietnamMillis)
        val sessionManager = UserSessionManager(authRepo, userRepo, cartRepo, backgroundScope)
        userRepo.rolesByUid["uid-a"] = UserRole.CUSTOMER
        userRepo.rolesByUid["uid-b"] = UserRole.CUSTOMER
        userRepo.addressesByUid.value = mapOf("uid-a" to listOf(addrA))
        authRepo.seedAccount(email = "a@example.com", password = "password123", uid = "uid-a")
        authRepo.seedAccount(email = "b@example.com", password = "password123", uid = "uid-b")
        sessionManager.signIn("a@example.com", "password123")
        advanceUntilIdle()
        cartRepo.addItem(CartOwner.Account("uid-a"), food1, 1, "")

        val savedState = SavedStateHandle()
        val coordinator =
            CheckoutCoordinator(
                orderRepository = orderRepo,
                cartRepository = cartRepo,
                foodRepository = foodRepo,
                userSessionManager = sessionManager,
                validateCheckoutUseCase = ValidateCheckoutUseCase(),
                orderIdGenerator = { "11111111-1111-4111-8111-111111111111" },
                clockMillis = ::noonVietnamMillis,
            )
        val vm =
            CheckoutViewModel(
                savedStateHandle = savedState,
                userSessionManager = sessionManager,
                cartRepository = cartRepo,
                foodRepository = foodRepo,
                userRepository = userRepo,
                orderRepository = orderRepo,
                validateCheckoutUseCase = ValidateCheckoutUseCase(),
                checkoutCoordinator = coordinator,
                clockMillis = ::noonVietnamMillis,
            )

        val collector = backgroundScope.launch { vm.uiState.collect {} }
        advanceUntilIdle()
        vm.updateOrderNote("PRIVATE_NOTE_A")
        advanceUntilIdle()
        assertEquals("PRIVATE_NOTE_A", vm.uiState.value.orderNote)

        // Switch A -> B: note draft MUST be wiped immediately
        sessionManager.signOut()
        advanceUntilIdle()
        sessionManager.signIn("b@example.com", "password123")
        advanceUntilIdle()
        assertEquals("", vm.uiState.value.orderNote)
        assertTrue(vm.uiState.value.blockingReasons.contains(CheckoutBlockReason.EmptyCart))
        collector.cancel()
    }
}
