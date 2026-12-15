package com.example.foodapp.core.ui

import androidx.annotation.StringRes

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data object Empty : UiState<Nothing>
    data class Error(@get:StringRes @param:StringRes val messageResId: Int) : UiState<Nothing>
}

