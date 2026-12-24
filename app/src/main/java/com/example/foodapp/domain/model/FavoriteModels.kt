package com.example.foodapp.domain.model

data class FavoriteRecord(val foodId: String, val createdAt: Long)

sealed interface FavoriteWriteResult {
    data class Success(val foodId: String, val isFavorite: Boolean) : FavoriteWriteResult

    data object Unauthenticated : FavoriteWriteResult

    data object Unauthorized : FavoriteWriteResult

    data object FoodUnavailable : FavoriteWriteResult

    data object NetworkError : FavoriteWriteResult

    data object AlreadyInProgress : FavoriteWriteResult

    data class StorageError(val message: String? = null) : FavoriteWriteResult
}
