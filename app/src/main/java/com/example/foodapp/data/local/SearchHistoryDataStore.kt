package com.example.foodapp.data.local

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.example.foodapp.domain.model.MenuSearchEngine
import com.example.foodapp.domain.repository.SearchHistoryRepository
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

@Singleton
class SearchHistoryDataStore @Inject constructor(private val dataStore: DataStore<Preferences>) :
    SearchHistoryRepository {

    private val gson = Gson()
    private val listType = object : TypeToken<List<String>>() {}.type

    override fun observeHistory(scopeKey: String): Flow<List<String>> {
        val prefKey = keyForScope(scopeKey)
        return dataStore.data
            .catch { cause ->
                if (cause is IOException) {
                    emit(emptyPreferences())
                } else {
                    throw cause
                }
            }
            .map { prefs -> decodeList(prefs[prefKey]) }
            .distinctUntilChanged()
    }

    override suspend fun recordQuery(scopeKey: String, rawQuery: String) {
        val clean = MenuSearchEngine.sanitizeForHistory(rawQuery)
        val normalized = MenuSearchEngine.normalizeQuery(clean)
        if (clean.isEmpty() || normalized.isEmpty()) return
        val prefKey = keyForScope(scopeKey)
        dataStore.edit { prefs ->
            val current = decodeList(prefs[prefKey])
            val deduplicated =
                current.filterNot { existing ->
                    MenuSearchEngine.normalizeQuery(existing) == normalized
                }
            val updated = (listOf(clean) + deduplicated).take(MenuSearchEngine.MAX_HISTORY_ITEMS)
            prefs[prefKey] = gson.toJson(updated)
        }
    }

    override suspend fun removeQuery(scopeKey: String, query: String) {
        val normalizedTarget = MenuSearchEngine.normalizeQuery(query)
        if (normalizedTarget.isEmpty()) return
        val prefKey = keyForScope(scopeKey)
        dataStore.edit { prefs ->
            val current = decodeList(prefs[prefKey])
            val updated =
                current.filterNot { existing ->
                    MenuSearchEngine.normalizeQuery(existing) == normalizedTarget
                }
            if (updated.isEmpty()) {
                prefs.remove(prefKey)
            } else {
                prefs[prefKey] = gson.toJson(updated)
            }
        }
    }

    override suspend fun clearHistory(scopeKey: String) {
        val prefKey = keyForScope(scopeKey)
        dataStore.edit { prefs -> prefs.remove(prefKey) }
    }

    private fun keyForScope(scopeKey: String): Preferences.Key<String> {
        val safeScope =
            scopeKey.trim().ifEmpty { SearchHistoryRepository.GUEST_SCOPE_KEY }.replace(" ", "_")
        return stringPreferencesKey("search_history_$safeScope")
    }

    private fun decodeList(rawJson: String?): List<String> {
        if (rawJson.isNullOrBlank()) return emptyList()
        return runCatching {
                val parsed: List<String>? = gson.fromJson(rawJson, listType)
                parsed
                    ?.mapNotNull { entry ->
                        MenuSearchEngine.sanitizeForHistory(entry).takeIf { it.isNotEmpty() }
                    }
                    ?.take(MenuSearchEngine.MAX_HISTORY_ITEMS)
                    .orEmpty()
            }
            .getOrDefault(emptyList())
    }
}
