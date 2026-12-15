package com.example.foodapp.domain.model

sealed interface DataStreamState<out T> {
    data object Loading : DataStreamState<Nothing>

    data class Success<T>(val data: T) : DataStreamState<T>

    data class Error(val cause: Throwable) : DataStreamState<Nothing>
}
