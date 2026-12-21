package com.example.foodapp.feature.order

import androidx.annotation.StringRes
import com.example.foodapp.domain.model.Order

sealed interface OrderDetailUiState {
    data object Loading : OrderDetailUiState

    data class Content(val order: Order) : OrderDetailUiState

    data object NotFound : OrderDetailUiState

    data class Error(@get:StringRes @param:StringRes val messageResId: Int) : OrderDetailUiState
}
