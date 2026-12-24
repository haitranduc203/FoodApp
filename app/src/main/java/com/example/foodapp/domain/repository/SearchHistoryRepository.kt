package com.example.foodapp.domain.repository

import kotlinx.coroutines.flow.Flow

interface SearchHistoryRepository {
    fun observeHistory(scopeKey: String): Flow<List<String>>

    suspend fun recordQuery(scopeKey: String, rawQuery: String)

    suspend fun removeQuery(scopeKey: String, query: String)

    suspend fun clearHistory(scopeKey: String)

    companion object {
        const val GUEST_SCOPE_KEY = "guest"

        fun accountScopeKey(uid: String): String = "user_${uid.trim()}"
    }
}
