package com.example.foodapp.feature.order

import androidx.annotation.StringRes
import com.example.foodapp.domain.model.Order
import com.example.foodapp.domain.model.OrderRefundInfo
import com.example.foodapp.domain.model.OrderRefundState
import com.example.foodapp.domain.model.OrderStatus
import com.example.foodapp.domain.model.UserRole

sealed interface OrderDetailUiState {
    data object Loading : OrderDetailUiState

    data class Content(
        val order: Order,
        val viewerRole: UserRole = UserRole.CUSTOMER,
        val allowedActions: List<OrderStatus> = emptyList(),
        val storePhone: String = "",
        val isTransitioning: Boolean = false,
        @get:StringRes @param:StringRes val feedbackMessageResId: Int? = null,
        val isFeedbackError: Boolean = false,
        val viewerUid: String = "",
        val sessionGeneration: Long = 0L,
        val refundState: OrderRefundState = OrderRefundState.NotRequested,
        val isRefundBusy: Boolean = false,
    ) : OrderDetailUiState {
        val refundInfo: OrderRefundInfo?
            get() = (refundState as? OrderRefundState.Loaded)?.info
    }

    data object NotFound : OrderDetailUiState

    data class Error(@get:StringRes @param:StringRes val messageResId: Int) : OrderDetailUiState
}
