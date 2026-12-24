package com.example.foodapp.testutil

import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.FavoriteRecord
import com.example.foodapp.domain.model.FavoriteWriteResult
import com.example.foodapp.domain.model.MenuSearchEngine
import com.example.foodapp.domain.model.SessionWriteGuard
import com.example.foodapp.domain.repository.FavoriteRepository
import com.example.foodapp.domain.repository.SearchHistoryRepository
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

class FakeFavoriteRepository : FavoriteRepository {
    private val clock = AtomicLong(1_797_300_000_000L)
    private val streamsByUid =
        ConcurrentHashMap<String, MutableStateFlow<DataStreamState<List<FavoriteRecord>>>>()

    var isOnline: Boolean = true
    var forcedWriteResult: FavoriteWriteResult? = null
    var onBeforeSetFavorite: (suspend (uid: String, foodId: String, favorite: Boolean) -> Unit)? =
        null
    var setFavoriteCallCount: Int = 0
        private set

    private fun streamFor(uid: String): MutableStateFlow<DataStreamState<List<FavoriteRecord>>> =
        streamsByUid.computeIfAbsent(uid) { MutableStateFlow(DataStreamState.Success(emptyList())) }

    fun seedFavorites(uid: String, records: List<FavoriteRecord>) {
        streamFor(uid).value =
            DataStreamState.Success(
                records.sortedWith(
                    compareByDescending<FavoriteRecord> { it.createdAt }.thenBy { it.foodId }
                )
            )
    }

    fun emitError(uid: String, error: Throwable) {
        streamFor(uid).value = DataStreamState.Error(error)
    }

    fun currentFavorites(uid: String): List<FavoriteRecord> =
        (streamFor(uid).value as? DataStreamState.Success)?.data.orEmpty()

    override fun observeFavorites(uid: String): Flow<DataStreamState<List<FavoriteRecord>>> =
        streamFor(uid)

    override fun retryFavorites(uid: String) {
        val flow = streamFor(uid)
        if (flow.value is DataStreamState.Error) {
            flow.value = DataStreamState.Success(emptyList())
        }
    }

    override suspend fun setFavorite(
        uid: String,
        foodId: String,
        favorite: Boolean,
        sessionWriteGuard: SessionWriteGuard,
    ): FavoriteWriteResult {
        setFavoriteCallCount++
        onBeforeSetFavorite?.invoke(uid, foodId, favorite)
        if (!sessionWriteGuard.isWriteStillAuthorized()) {
            return FavoriteWriteResult.Unauthorized
        }
        forcedWriteResult?.let {
            return it
        }
        if (!isOnline) {
            return FavoriteWriteResult.NetworkError
        }
        val flow = streamFor(uid)
        val existing = (flow.value as? DataStreamState.Success)?.data.orEmpty()
        val updated =
            if (favorite) {
                if (existing.any { it.foodId == foodId }) {
                    existing
                } else {
                    (existing + FavoriteRecord(foodId = foodId, createdAt = clock.getAndAdd(100L)))
                        .sortedWith(
                            compareByDescending<FavoriteRecord> { it.createdAt }
                                .thenBy { it.foodId }
                        )
                }
            } else {
                existing.filterNot { it.foodId == foodId }
            }
        if (!sessionWriteGuard.isWriteStillAuthorized()) {
            return FavoriteWriteResult.Unauthorized
        }
        flow.value = DataStreamState.Success(updated)
        return FavoriteWriteResult.Success(foodId = foodId, isFavorite = favorite)
    }
}

class FakeSearchHistoryRepository : SearchHistoryRepository {
    private val store = MutableStateFlow<Map<String, List<String>>>(emptyMap())

    override fun observeHistory(scopeKey: String): Flow<List<String>> =
        store.map { it[scopeKey].orEmpty() }

    override suspend fun recordQuery(scopeKey: String, rawQuery: String) {
        val sanitized = MenuSearchEngine.sanitizeForHistory(rawQuery)
        val normalized = MenuSearchEngine.normalizeQuery(sanitized)
        if (normalized.isEmpty()) return
        store.update { map ->
            val current = map[scopeKey].orEmpty()
            val deduped = current.filterNot { MenuSearchEngine.normalizeQuery(it) == normalized }
            val next = (listOf(sanitized) + deduped).take(MenuSearchEngine.MAX_HISTORY_ITEMS)
            map + (scopeKey to next)
        }
    }

    override suspend fun removeQuery(scopeKey: String, query: String) {
        val targetNorm = MenuSearchEngine.normalizeQuery(query)
        if (targetNorm.isEmpty()) return
        store.update { map ->
            val current = map[scopeKey].orEmpty()
            map +
                (scopeKey to
                    current.filterNot { MenuSearchEngine.normalizeQuery(it) == targetNorm })
        }
    }

    override suspend fun clearHistory(scopeKey: String) {
        store.update { map -> map - scopeKey }
    }
}
