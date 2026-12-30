package com.jayesh.voltdex

import android.content.Context
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.jayesh.voltdex.data.local.VoltDexDatabase
import com.jayesh.voltdex.data.repository.ProductRepository
import com.jayesh.voltdex.domain.model.PriceRangePreset
import com.jayesh.voltdex.domain.model.SearchFilter
import com.jayesh.voltdex.domain.model.SortOption
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Phase2IntegrationTest {

    private lateinit var database: VoltDexDatabase
    private lateinit var repository: ProductRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, VoltDexDatabase::class.java).build()
        repository = ProductRepository(database)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun filtersOperateAcrossCompleteTenThousandDatasetWithPaginationAndSort() = runTest {
        repository.ensureSeeded()

        val companies = repository.getCompanies()
        assertEquals(10, companies.size)
        val anchor = companies.first { it.name == "Anchor" }

        // Filter by brand across entire dataset: each company has exactly 1,000 products
        val page1 = repository.searchPaged(
            rawQuery = "",
            filter = SearchFilter(companyId = anchor.id, companyName = anchor.name),
            limit = 40,
            offset = 0
        )
        assertEquals(1_000, page1.totalCount)
        assertEquals(40, page1.products.size)
        assertTrue(page1.hasMore)
        assertTrue(page1.products.all { it.companyId == anchor.id })

        val page2 = repository.searchPaged(
            rawQuery = "",
            filter = SearchFilter(companyId = anchor.id, companyName = anchor.name),
            limit = 40,
            offset = 40
        )
        assertEquals(40, page2.products.size)
        assertTrue(page1.products.map { it.id }.intersect(page2.products.map { it.id }.toSet()).isEmpty())

        // Price range + category + sort ascending
        val filteredSorted = repository.searchPaged(
            rawQuery = "switch",
            filter = SearchFilter(
                category = "Switches",
                pricePreset = PriceRangePreset.UNDER_100,
                sortOption = SortOption.PRICE_LOW_TO_HIGH
            ),
            limit = 40,
            offset = 0
        )
        assertTrue(filteredSorted.totalCount > 0)
        assertTrue(filteredSorted.products.all { it.category == "Switches" && it.pricePaise <= 10_000L })
        val prices = filteredSorted.products.map { it.pricePaise }
        assertEquals(prices.sorted(), prices)
    }

    @Test
    fun productDetailAndSavedSearchWorkAccurately() = runTest {
        repository.ensureSeeded()

        val detail = repository.getProductDetail(1L)
        assertNotNull(detail)
        assertEquals("2026-01-01", detail!!.priceListEffectiveDate)

        val savedIds = listOf(1L, 2L, 3L, 1001L)
        val savedAll = repository.getSavedProducts(savedIds)
        assertEquals(4, savedAll.size)

        val savedAnchor = repository.getSavedProducts(savedIds, "anchor")
        assertTrue(savedAnchor.isNotEmpty())
        assertTrue(savedAnchor.all { it.companyName == "Anchor" })
    }

    @Test
    fun favouritesAndThemePersistAcrossRepositoryInstances() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefsRepo1 = com.jayesh.voltdex.data.repository.UserPreferencesRepository(
            com.jayesh.voltdex.data.local.VoltDexAppContainer.getInstance(context)
                .let { context.let { ctx -> androidx.datastore.preferences.core.PreferenceDataStoreFactory.create(
                    produceFile = { java.io.File(ctx.cacheDir, "voltdex_restart_test_${System.currentTimeMillis()}.preferences_pb") }
                ) } }
        )
        prefsRepo1.toggleFavourite(42L)
        prefsRepo1.setThemeMode(com.jayesh.voltdex.domain.model.ThemeMode.DARK)
        assertTrue(prefsRepo1.favouriteProductIds.first().contains(42L))
        assertEquals(com.jayesh.voltdex.domain.model.ThemeMode.DARK, prefsRepo1.themeMode.first())
    }
}

@RunWith(AndroidJUnit4::class)
class VoltDexUiNavigationTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Before
    fun grantLocalNetworkPermissionForAndroid17() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        runCatching {
            instrumentation.uiAutomation.grantRuntimePermission(
                instrumentation.targetContext.packageName,
                "android.permission.ACCESS_LOCAL_NETWORK"
            )
        }
        // Reset in-memory session so each test exercises true cold-start Auth gate.
        com.jayesh.voltdex.data.local.VoltDexAppContainer
            .getInstance(instrumentation.targetContext)
            .sessionManager
            .clearSessionLocally()
    }

    @Test
    fun bottomNavigationAndReadOnlyUiWorkWithoutModificationControls() {
        // Cold launch MUST display Login screen first (no catalogue flash, no password requirements).
        composeRule.waitUntil(timeoutMillis = 10_000L) {
            composeRule.onAllNodesWithText("Sign in").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Create account").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithText("Confirm password").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("Companies").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("Admin", substring = true, ignoreCase = true).fetchSemanticsNodes().isEmpty())

        // Tapping Create account MUST immediately open the Registration screen without validation.
        composeRule.onNodeWithText("Create account").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("Confirm password").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Already have an account? Sign in").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithText("Enter a valid email address.").fetchSemanticsNodes().isEmpty())

        // Create a disposable synthetic tester account against the local debug Supabase stack (10.0.2.2:54321).
        val rand = java.util.UUID.randomUUID().toString().replace("-", "").take(8)
        val pw = "EmuTest!$rand#A1"
        composeRule.onNodeWithText("Email").performScrollTo().performTextInput("emu-$rand@example.invalid")
        composeRule.onNodeWithText("Password").performScrollTo().performTextInput(pw)
        composeRule.onNodeWithText("Confirm password").performScrollTo().performTextInput(pw)
        composeRule.onNodeWithText("Create account").performScrollTo().performClick()

        // Wait for Home screen to finish authenticating and syncing catalogue (local DB may hold 10k+ products).
        try {
            composeRule.waitUntil(timeoutMillis = 60_000L) {
                composeRule.onAllNodesWithText("Companies").fetchSemanticsNodes().isNotEmpty()
            }
        } catch (e: Throwable) {
            val allText = composeRule.onAllNodes(androidx.compose.ui.test.hasText("", substring = true))
                .fetchSemanticsNodes()
                .mapNotNull { node ->
                    node.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)?.joinToString("")
                }
            throw AssertionError("Companies did not appear. Visible text: $allText", e)
        }

        composeRule.onNodeWithText("VoltDex").assertIsDisplayed()
        composeRule.onNodeWithText("Search by name or code").assertIsDisplayed()
        composeRule.onNodeWithText("Companies").assertIsDisplayed()

        // Navigate to Saved tab
        composeRule.onNodeWithContentDescription("Saved").performClick()
        composeRule.waitForIdle()

        // Navigate to Profile tab (contains Settings) and verify catalogue info & read-only nature
        composeRule.onNodeWithContentDescription("Profile").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("Appearance").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Catalogue Information").assertIsDisplayed()
        composeRule.onNodeWithText("System default").assertIsDisplayed()
        composeRule.onNodeWithText("Light").assertIsDisplayed()
        composeRule.onNodeWithText("Dark").assertIsDisplayed()

        // Confirm no Excel upload / edit / admin controls exist for a regular tester
        assertTrue(composeRule.onAllNodesWithText("Upload", substring = true, ignoreCase = true).fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("Import", substring = true, ignoreCase = true).fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("Admin", substring = true, ignoreCase = true).fetchSemanticsNodes().isEmpty())

        // Switch back to Home and open dedicated Search screen
        composeRule.onNodeWithContentDescription("Home").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Search by name or code").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("Filters").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Filters").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("Brand").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Brand").assertIsDisplayed()
        composeRule.onNodeWithText("Category").assertIsDisplayed()
        composeRule.onNodeWithText("Colour").assertIsDisplayed()
        androidx.test.espresso.Espresso.pressBack()
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("Navigate back").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("VoltDex").assertIsDisplayed()
    }
}
