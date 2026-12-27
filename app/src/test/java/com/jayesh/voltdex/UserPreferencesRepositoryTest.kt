package com.jayesh.voltdex

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.jayesh.voltdex.data.repository.UserPreferencesRepository
import com.jayesh.voltdex.domain.model.ThemeMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class UserPreferencesRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun createRepository(
        file: File,
        scope: CoroutineScope
    ): UserPreferencesRepository {
        val dataStore = PreferenceDataStoreFactory.create(
            scope = scope,
            produceFile = { file }
        )
        return UserPreferencesRepository(dataStore)
    }

    @Test
    fun themeModeDefaultsToSystemAndPersistsUpdates() = runTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val file = File(tempFolder.root, "theme_test.preferences_pb")
            val repo = createRepository(file, scope)

            assertEquals(ThemeMode.SYSTEM, repo.themeMode.first())

            repo.setThemeMode(ThemeMode.DARK)
            assertEquals(ThemeMode.DARK, repo.themeMode.first())

            repo.setThemeMode(ThemeMode.LIGHT)
            assertEquals(ThemeMode.LIGHT, repo.themeMode.first())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun recentSearchesIgnoreShortQueriesDeduplicateAndCapAtTen() = runTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val file = File(tempFolder.root, "recent_test.preferences_pb")
            val repo = createRepository(file, scope)

            // Short or blank queries must not be saved
            repo.addRecentSearch("")
            repo.addRecentSearch("   ")
            repo.addRecentSearch("a")
            assertTrue(repo.recentSearches.first().isEmpty())

            // Add 12 distinct searches -> only latest 10 retained
            for (i in 1..12) {
                repo.addRecentSearch("query $i")
            }
            val latestTen = repo.recentSearches.first()
            assertEquals(10, latestTen.size)
            assertEquals("query 12", latestTen.first())
            assertEquals("query 3", latestTen.last())

            // Re-adding an existing search moves it to top without duplicating
            repo.addRecentSearch("QUERY 5")
            val reordered = repo.recentSearches.first()
            assertEquals(10, reordered.size)
            assertEquals("QUERY 5", reordered.first())

            // Removing one and clearing all
            repo.removeRecentSearch("query 5")
            assertFalse(repo.recentSearches.first().any { it.equals("query 5", ignoreCase = true) })

            repo.clearRecentSearches()
            assertTrue(repo.recentSearches.first().isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun favouritesToggleAndRemoveCorrectly() = runTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val file = File(tempFolder.root, "fav_test.preferences_pb")
            val repo = createRepository(file, scope)

            assertTrue(repo.favouriteProductIds.first().isEmpty())

            repo.toggleFavourite(101L)
            repo.toggleFavourite(202L)
            assertEquals(listOf(202L, 101L), repo.favouriteProductIds.first().toList())

            // Toggling again removes
            repo.toggleFavourite(101L)
            assertEquals(setOf(202L), repo.favouriteProductIds.first())

            repo.removeFavourite(202L)
            assertTrue(repo.favouriteProductIds.first().isEmpty())
        } finally {
            scope.cancel()
        }
    }
}
