package com.example.foodapp.domain.repository

import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.FavoriteRecord
import com.example.foodapp.domain.model.FavoriteWriteResult
import com.example.foodapp.domain.model.SessionWriteGuard
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

interface FavoriteRepository {
    /**
     * Observes the authenticated customer's favorites at `Favorites/{uid}` using a single shared
     * Firebase listener per UID.
     */
    fun observeFavorites(uid: String): Flow<DataStreamState<List<FavoriteRecord>>>

    fun observeFavoriteIds(uid: String): Flow<Set<String>> =
        observeFavorites(uid).map { state ->
            if (state is DataStreamState.Success) {
                state.data.mapTo(LinkedHashSet()) { it.foodId }
            } else {
                emptySet()
            }
        }

    fun retryFavorites(uid: String)

    suspend fun setFavorite(
        uid: String,
        foodId: String,
        favorite: Boolean,
        sessionWriteGuard: SessionWriteGuard,
    ): FavoriteWriteResult
}
