package com.jayesh.voltdex.data.repository

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.jayesh.voltdex.domain.model.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

/**
 * Stores user-only preferences (theme, recent searches, personal favourites)
 * separately from the read-only catalogue Room database.
 */
class UserPreferencesRepository(
    private val dataStore: DataStore<Preferences>
) {

    private val safeData: Flow<Preferences> = dataStore.data.catch { exception ->
        if (exception is IOException) {
            emit(emptyPreferences())
        } else {
            throw exception
        }
    }

    val themeMode: Flow<ThemeMode> = safeData.map { prefs ->
        ThemeMode.fromStored(prefs[KEY_THEME_MODE])
    }

    val recentSearches: Flow<List<String>> = safeData.map { prefs ->
        decodeRecentSearches(prefs[KEY_RECENT_SEARCHES])
    }

    val favouriteProductIds: Flow<Set<Long>> = safeData.map { prefs ->
        decodeFavouriteIds(prefs[KEY_FAVOURITE_IDS])
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        dataStore.edit { prefs ->
            prefs[KEY_THEME_MODE] = mode.name
        }
    }

    suspend fun addRecentSearch(rawQuery: String) {
        val cleaned = rawQuery.trim().replace(Regex("""\s+"""), " ")
        if (cleaned.length < MIN_RECENT_SEARCH_LENGTH) return

        dataStore.edit { prefs ->
            val current = decodeRecentSearches(prefs[KEY_RECENT_SEARCHES])
            val updated = buildList {
                add(cleaned)
                current.filterNot { it.equals(cleaned, ignoreCase = true) }
                    .take(MAX_RECENT_SEARCHES - 1)
                    .forEach { add(it) }
            }
            prefs[KEY_RECENT_SEARCHES] = encodeRecentSearches(updated)
        }
    }

    suspend fun removeRecentSearch(query: String) {
        dataStore.edit { prefs ->
            val current = decodeRecentSearches(prefs[KEY_RECENT_SEARCHES])
            val updated = current.filterNot { it.equals(query, ignoreCase = true) }
            prefs[KEY_RECENT_SEARCHES] = encodeRecentSearches(updated)
        }
    }

    suspend fun clearRecentSearches() {
        dataStore.edit { prefs ->
            prefs.remove(KEY_RECENT_SEARCHES)
        }
    }

    suspend fun toggleFavourite(productId: Long) {
        dataStore.edit { prefs ->
            val current = decodeFavouriteIds(prefs[KEY_FAVOURITE_IDS]).toMutableList()
            if (current.contains(productId)) {
                current.remove(productId)
            } else {
                // Keep newly saved items first
                current.add(0, productId)
            }
            prefs[KEY_FAVOURITE_IDS] = encodeFavouriteIds(current)
        }
    }

    suspend fun removeFavourite(productId: Long) {
        dataStore.edit { prefs ->
            val current = decodeFavouriteIds(prefs[KEY_FAVOURITE_IDS]).toMutableList()
            if (current.remove(productId)) {
                prefs[KEY_FAVOURITE_IDS] = encodeFavouriteIds(current)
            }
        }
    }

    private fun decodeRecentSearches(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.split(LIST_SEPARATOR)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .take(MAX_RECENT_SEARCHES)
    }

    private fun encodeRecentSearches(items: List<String>): String =
        items.joinToString(LIST_SEPARATOR) { it.replace(LIST_SEPARATOR, " ") }

    private fun decodeFavouriteIds(raw: String?): Set<Long> {
        if (raw.isNullOrBlank()) return emptySet()
        val result = LinkedHashSet<Long>()
        raw.split(",").forEach { token ->
            token.trim().toLongOrNull()?.let { result.add(it) }
        }
        return result
    }

    private fun encodeFavouriteIds(ids: List<Long>): String =
        ids.joinToString(",")

    companion object {
        const val MAX_RECENT_SEARCHES = 10
        const val MIN_RECENT_SEARCH_LENGTH = 2
        private const val LIST_SEPARATOR = "\u001F"
        private val KEY_THEME_MODE = stringPreferencesKey("theme_mode")
        private val KEY_RECENT_SEARCHES = stringPreferencesKey("recent_searches")
        private val KEY_FAVOURITE_IDS = stringPreferencesKey("favourite_product_ids")
    }
}
