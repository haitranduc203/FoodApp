package com.example.foodapp.feature.order

import androidx.lifecycle.SavedStateHandle
import com.example.foodapp.R
import com.example.foodapp.core.navigation.Screen
import com.example.foodapp.domain.model.DeliveryAddressSnapshot
import com.example.foodapp.domain.model.Order
import com.example.foodapp.domain.model.OrderItem
import com.example.foodapp.domain.model.OrderRules
import com.example.foodapp.domain.model.OrderStatus
import com.example.foodapp.domain.model.OrderStatusEvent
import com.example.foodapp.domain.model.PaymentMethod
import com.example.foodapp.domain.model.PaymentStatus
import com.example.foodapp.domain.model.UserRole
import com.example.foodapp.domain.session.UserSessionManager
import com.example.foodapp.testutil.FakeAuthRepository
import com.example.foodapp.testutil.FakeCartRepository
import com.example.foodapp.testutil.FakeOrderRepository
import com.example.foodapp.testutil.FakeUserRepository
import com.example.foodapp.testutil.MainDispatcherRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OrderDetailViewModelTest {

    @get:Rule val mainDispatcherRule = MainDispatcherRule()

    private val orderId = "11111111-1111-4111-8111-111111111111"

    private fun sampleOrder(
        uid: String = "uid-a",
        status: OrderStatus = OrderStatus.PENDING,
    ): Order =
        Order(
            orderId = orderId,
            userId = uid,
            items =
                listOf(
                    OrderItem(
                        lineKey = "item_0",
                        foodId = "food_001",
                        foodName = "Pizza Margherita",
                        imagePath = "file:///android_asset/food/margherita.jpg",
                        unitPriceVnd = 89_000L,
                        quantity = 2,
                        note = "Ít cay",
                        lineTotalVnd = 178_000L,
                    )
                ),
            deliveryAddress =
                DeliveryAddressSnapshot(
                    addressId = "addr_1",
                    recipientName = "Nguyễn Văn A",
                    phone = "0901234567",
                    addressLine = "125 NTMK, Quận 1",
                ),
            note = "Giao giờ trưa",
            paymentMethod = PaymentMethod.COD,
            subtotalVnd = 178_000L,
            shippingFeeVnd = 0L,
            totalAmountVnd = 178_000L,
            status = status,
            paymentStatus = PaymentStatus.UNPAID,
            createdAt = 1_797_210_000_000L,
            statusHistory =
                listOf(
                    OrderStatusEvent(
                        eventId = OrderRules.INITIAL_STATUS_EVENT_ID,
                        status = OrderStatus.PENDING,
                        timestamp = 1_797_210_000_000L,
                        actorUid = uid,
                        actorRole = UserRole.CUSTOMER,
                        reason = "",
                    )
                ),
        )

    @Test
    fun observesOwnOrderRealtimeAndBlocksOtherCustomer() = runTest {
        val authRepo = FakeAuthRepository()
        val userRepo = FakeUserRepository()
        val cartRepo = FakeCartRepository()
        val orderRepo = FakeOrderRepository()
        val sessionManager = UserSessionManager(authRepo, userRepo, cartRepo, backgroundScope)
        userRepo.rolesByUid["uid-a"] = UserRole.CUSTOMER
        userRepo.rolesByUid["uid-b"] = UserRole.CUSTOMER
        authRepo.seedAccount(email = "a@example.com", password = "password123", uid = "uid-a")
        authRepo.seedAccount(email = "b@example.com", password = "password123", uid = "uid-b")
        sessionManager.signIn("a@example.com", "password123")
        advanceUntilIdle()

        orderRepo.seedServerOrder(sampleOrder("uid-a", OrderStatus.PENDING))

        val vm =
            OrderDetailViewModel(
                savedStateHandle =
                    SavedStateHandle(mapOf(Screen.OrderDetail.ARG_ORDER_ID to orderId)),
                userSessionManager = sessionManager,
                orderRepository = orderRepo,
            )

        val collector = backgroundScope.launch { vm.uiState.collect {} }
        advanceUntilIdle()
        val initial = vm.uiState.value
        assertTrue(initial is OrderDetailUiState.Content)
        assertEquals(OrderStatus.PENDING, (initial as OrderDetailUiState.Content).order.status)

        // Realtime update to CONFIRMED propagates immediately while keeping frozen snapshot prices
        orderRepo.seedServerOrder(sampleOrder("uid-a", OrderStatus.CONFIRMED))
        advanceUntilIdle()
        assertEquals(
            OrderStatus.CONFIRMED,
            (vm.uiState.value as OrderDetailUiState.Content).order.status,
        )
        assertEquals(
            89_000L,
            (vm.uiState.value as OrderDetailUiState.Content).order.items.single().unitPriceVnd,
        )

        // Switch to Customer B -> immediately blocked with permission error
        sessionManager.signOut()
        advanceUntilIdle()
        sessionManager.signIn("b@example.com", "password123")
        advanceUntilIdle()
        val blocked = vm.uiState.value
        assertTrue(blocked is OrderDetailUiState.Error)
        assertEquals(
            R.string.order_detail_permission_error,
            (blocked as OrderDetailUiState.Error).messageResId,
        )
        collector.cancel()
    }
}
