package com.jayesh.voltdex.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile
import com.jayesh.voltdex.data.repository.UserPreferencesRepository
import java.util.concurrent.ConcurrentHashMap

/**
 * Isolates personal bookmarks and recent searches per authenticated Supabase user ID
 * so two accounts signing in on the same device never see each other's saved items
 * or search history.
 *
 * Legacy pre-migration bookmarks in `voltdex_user_preferences` are left untouched on disk
 * and never exposed silently to a newly signed-in account.
 * Device theme preference stays in a separate non-sensitive device DataStore.
 */
class AccountPreferencesManager(
    context: Context
) {
    private val appContext = context.applicationContext
    private val storeCache = ConcurrentHashMap<String, DataStore<Preferences>>()

    val deviceThemeRepository: UserPreferencesRepository by lazy {
        UserPreferencesRepository(getOrCreateStore("voltdex_device_theme"))
    }

    fun repositoryForAccount(userId: String): UserPreferencesRepository {
        val sanitized = sanitizeAccountKey(userId)
        return UserPreferencesRepository(getOrCreateStore("voltdex_account_$sanitized"))
    }

    private fun getOrCreateStore(name: String): DataStore<Preferences> {
        return storeCache.getOrPut(name) {
            PreferenceDataStoreFactory.create(
                produceFile = { appContext.preferencesDataStoreFile(name) }
            )
        }
    }

    companion object {
        private val SAFE_KEY_REGEX = Regex("[^a-zA-Z0-9_-]")

        internal fun sanitizeAccountKey(userId: String): String {
            val cleaned = userId.trim().lowercase().replace(SAFE_KEY_REGEX, "_")
            require(cleaned.isNotEmpty()) { "Account ID cannot be blank" }
            return cleaned.take(64)
        }
    }
}
