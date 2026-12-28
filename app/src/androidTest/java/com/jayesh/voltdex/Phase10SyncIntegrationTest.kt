package com.jayesh.voltdex

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jayesh.voltdex.data.local.VoltDexDatabase
import com.jayesh.voltdex.data.remote.VoltDexNetworkFactory
import com.jayesh.voltdex.data.repository.ProductRepository
import com.jayesh.voltdex.data.repository.UserPreferencesRepository
import com.jayesh.voltdex.data.sync.CatalogueSyncEngine
import com.jayesh.voltdex.data.sync.SyncResult
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class Phase10SyncIntegrationTest {

    private lateinit var context: Context
    private lateinit var server: MockWebServer
    private lateinit var db: VoltDexDatabase
    private lateinit var repo: ProductRepository
    private lateinit var engine: CatalogueSyncEngine

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        server = MockWebServer()
        server.start()
        db = Room.inMemoryDatabaseBuilder(context, VoltDexDatabase::class.java).build()
        repo = ProductRepository(db)
        engine = CatalogueSyncEngine(
            database = db,
            apiProvider = { VoltDexNetworkFactory.createApi(server.url("/")) },
            configuredBackendUrl = server.url("/").toString(),
            allowLocalHttp = true,
            retryDelayMs = { 0L },
            pageSize = 2
        )
    }

    @After
    fun tearDown() {
        db.close()
        server.shutdown()
    }

    private val uuidA = "11111111-1111-4111-8111-111111111111"
    private val uuidB = "22222222-2222-4222-8222-222222222222"
    private val uuidC = "33333333-3333-4333-8333-333333333333"

    private fun variantJson(
        id: String,
        companyId: String = "demo-co",
        companyName: String = "Demo Co",
        code: String = "00101",
        name: String = "6A Switch",
        category: String = "Switches",
        currentRating: String = "6A",
        colour: String = "White",
        price: String = "125.00",
        priceType: String = "MRP",
        thumb: String? = null,
        image: String? = null,
        imageVersion: Int = 1,
        active: Boolean = true,
        version: Long = 1L
    ): String {
        val thumbVal = if (thumb == null) "null" else "\"$thumb\""
        val imgVal = if (image == null) "null" else "\"$image\""
        return """
            {
              "id": "$id",
              "companyId": "$companyId",
              "companyName": "$companyName",
              "productCode": "$code",
              "productName": "$name",
              "category": "$category",
              "series": "Series1",
              "description": "Test description",
              "colour": "$colour",
              "currentRating": "$currentRating",
              "voltage": "240V",
              "modules": 1,
              "priceInr": $price,
              "priceType": "$priceType",
              "unit": "Pcs",
              "packQuantity": 10,
              "thumbnailUrl": $thumbVal,
              "imageUrl": $imgVal,
              "imageVersion": $imageVersion,
              "active": $active,
              "catalogueVersion": $version,
              "createdAt": "2026-12-28T08:00:00Z",
              "updatedAt": "2026-12-28T08:00:00Z"
            }
        """.trimIndent()
    }

    private fun versionJson(version: Long, publishedAt: String = "2026-12-28T08:00:00Z"): String =
        """{"version":$version,"publishedAt":"$publishedAt","changeSummary":"v$version"}"""

    private fun companyJson(id: String = "demo-co", name: String = "Demo Co", active: Boolean = true): String =
        """[{"id":"$id","displayName":"$name","active":$active,"updatedAt":"2026-12-28T08:00:00Z"}]"""

    private fun productsPage(items: List<String>, page: Int, size: Int, total: Long, totalPages: Int, hasNext: Boolean): String =
        """{"items":[${items.joinToString(",")}],"page":$page,"size":$size,"totalElements":$total,"totalPages":$totalPages,"hasNext":$hasNext}"""

    private fun changesPage(since: Long, current: Long, items: List<String>, page: Int, size: Int, total: Long, totalPages: Int, hasNext: Boolean): String =
        """{"sinceVersion":$since,"currentVersion":$current,"changes":[${items.joinToString(",")}],"page":$page,"size":$size,"totalElements":$total,"totalPages":$totalPages,"hasNext":$hasNext}"""

    @Test
    fun initialSyncReplacesDemoNeverReseedsAndNeverCollidesDemoFavourites() = runTest {
        // Seed demo data first and save demo product #1
        repo.ensureSeeded()
        assertEquals(10_000, repo.getCounts().first)

        val prefsFile = File(context.cacheDir, "prefs_p10_${System.currentTimeMillis()}.preferences_pb")
        val prefs = UserPreferencesRepository(
            PreferenceDataStoreFactory.create(produceFile = { prefsFile })
        )
        prefs.toggleFavourite(1L) // legacy demo favourite

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path == "/api/v1/catalogue/version" -> MockResponse().setBody(versionJson(1))
                request.path == "/api/v1/companies" -> MockResponse().setBody(companyJson())
                request.path == "/api/v1/products?page=0&size=2" -> MockResponse().setBody(
                    productsPage(
                        listOf(
                            variantJson(uuidA, colour = "White", price = "125.00"),
                            variantJson(uuidB, colour = "Black", price = "130.50")
                        ),
                        page = 0, size = 2, total = 3, totalPages = 2, hasNext = true
                    )
                )
                request.path == "/api/v1/products?page=1&size=2" -> MockResponse().setBody(
                    productsPage(
                        listOf(
                            variantJson(
                                uuidC,
                                code = "00201",
                                name = "16A Socket",
                                category = "Sockets",
                                currentRating = "16A",
                                price = "240.25"
                            )
                        ),
                        page = 1, size = 2, total = 3, totalPages = 2, hasNext = false
                    )
                )
                else -> MockResponse().setResponseCode(404)
            }
        }

        val result = engine.sync()
        assertTrue(result is SyncResult.InitialSyncComplete)
        assertEquals(3, (result as SyncResult.InitialSyncComplete).productCount)
        assertEquals(3, repo.getCounts().first)
        assertEquals(3, db.productDao().ftsCount())
        assertEquals(0, db.productDao().countDemoProducts())

        // Calling ensureSeeded again MUST NOT reseed demo data
        repo.ensureSeeded()
        assertEquals(3, repo.getCounts().first)

        // Real IDs are strictly above demo ID range so legacy demo favourite #1 never maps to a real product
        val realProducts = repo.search("").products
        assertTrue(realProducts.all { it.id > 100_000L })
        assertTrue(repo.getSavedProducts(prefs.favouriteProductIds.first()).isEmpty())

        // Two colour variants sharing product_code "00101" are preserved separately
        val switches = repo.search("6a switch").products
        assertEquals(2, switches.size)
        assertEquals(setOf("White", "Black"), switches.map { it.colour }.toSet())
        assertTrue(switches.all { it.productCode == "00101" })

        prefsFile.delete()
    }

    @Test
    fun incrementalSyncHandlesUpsertImageUpdateRemovalRetireReactivateAndCompanyChanges() = runTest {
        // Initial v1 sync with uuidA and uuidB
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path == "/api/v1/catalogue/version" -> MockResponse().setBody(versionJson(1))
                request.path == "/api/v1/companies" -> MockResponse().setBody(companyJson(name = "Alpha Electrical"))
                request.path == "/api/v1/products?page=0&size=2" -> MockResponse().setBody(
                    productsPage(
                        listOf(
                            variantJson(uuidA, companyName = "Alpha Electrical", price = "100.00", thumb = "/api/v1/images/img1/thumb?v=1", imageVersion = 1),
                            variantJson(uuidB, companyName = "Alpha Electrical", colour = "Black", price = "110.00")
                        ),
                        0, 2, 2, 1, false
                    )
                )
                else -> MockResponse().setResponseCode(404)
            }
        }
        assertTrue(engine.sync() is SyncResult.InitialSyncComplete)
        val initialA = db.productDao().getByRemoteId(uuidA)!!
        val initialB = db.productDao().getByRemoteId(uuidB)!!

        // Save uuidB as a favourite before retiring it
        val prefsFile = File(context.cacheDir, "prefs_fav_${System.currentTimeMillis()}.preferences_pb")
        val prefs = UserPreferencesRepository(PreferenceDataStoreFactory.create(produceFile = { prefsFile }))
        prefs.toggleFavourite(initialB.id, uuidB)

        // Incremental v2: uuidA updated price + image removed; uuidB RETIRED
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path == "/api/v1/catalogue/version" -> MockResponse().setBody(versionJson(2, "2026-12-28T09:00:00Z"))
                request.path == "/api/v1/companies" -> MockResponse().setBody(companyJson(name = "Alpha Renamed"))
                request.path == "/api/v1/products/changes?sinceVersion=1&page=0&size=2" -> MockResponse().setBody(
                    changesPage(
                        1, 2,
                        listOf(
                            """{"changeType":"UPSERT","version":2,"variant":${variantJson(uuidA, companyName = "Alpha Renamed", price = "155.75", thumb = null, imageVersion = 2, version = 2)}}""",
                            """{"changeType":"RETIRED","version":2,"variant":${variantJson(uuidB, companyName = "Alpha Renamed", colour = "Black", price = "110.00", active = false, version = 2)}}"""
                        ),
                        0, 2, 2, 1, false
                    )
                )
                else -> MockResponse().setResponseCode(404)
            }
        }
        val incResult = engine.sync()
        assertTrue(incResult is SyncResult.IncrementalSyncComplete)

        // Local IDs preserved; image removed; price updated; company rename searchable in FTS
        val updatedA = db.productDao().getByRemoteId(uuidA)!!
        assertEquals(initialA.id, updatedA.id)
        assertEquals(15575L, updatedA.pricePaise)
        assertNull(updatedA.thumbnailUrl)
        assertEquals(2, updatedA.imageVersion)
        assertEquals(1, repo.search("alpha renamed").products.size)
        assertEquals(0, repo.search("alpha electrical").products.size)

        // Retired uuidB absent from active search & counts, but still returned gracefully in Saved with isAvailable=false
        assertEquals(1, repo.getCounts().first)
        assertEquals(1, db.productDao().ftsCount())
        val savedAfterRetire = repo.getSavedProducts(
            savedIds = prefs.favouriteProductIds.first(),
            savedRemoteUuids = prefs.favouriteProductUuids.first()
        )
        assertEquals(1, savedAfterRetire.size)
        assertFalse(savedAfterRetire.single().isAvailable)

        // Duplicate sync at v2 is UpToDate (no products/changes call)
        val duplicate = engine.sync()
        assertTrue(duplicate is SyncResult.UpToDate)

        // v3: Company deactivated independently (no active companies returned)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path == "/api/v1/catalogue/version" -> MockResponse().setBody(versionJson(2, "2026-12-28T09:00:00Z"))
                request.path == "/api/v1/companies" -> MockResponse().setBody("[]")
                else -> MockResponse().setResponseCode(404)
            }
        }
        assertTrue(engine.sync() is SyncResult.UpToDate)
        assertEquals(0, repo.getCounts().first)
        assertEquals(0, db.productDao().ftsCount())

        // v4: Company reactivated AND uuidB reactivated with UPSERT
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path == "/api/v1/catalogue/version" -> MockResponse().setBody(versionJson(3, "2026-12-28T10:00:00Z"))
                request.path == "/api/v1/companies" -> MockResponse().setBody(companyJson(name = "Alpha Back", active = true))
                request.path == "/api/v1/products/changes?sinceVersion=2&page=0&size=2" -> MockResponse().setBody(
                    changesPage(
                        2, 3,
                        listOf("""{"changeType":"UPSERT","version":3,"variant":${variantJson(uuidB, companyName = "Alpha Back", colour = "Black", price = "199.00", active = true, version = 3)}}"""),
                        0, 2, 1, 1, false
                    )
                )
                else -> MockResponse().setResponseCode(404)
            }
        }
        assertTrue(engine.sync() is SyncResult.IncrementalSyncComplete)
        assertEquals(2, repo.getCounts().first)
        assertEquals(2, db.productDao().ftsCount())
        val savedAfterReactivate = repo.getSavedProducts(
            savedIds = prefs.favouriteProductIds.first(),
            savedRemoteUuids = prefs.favouriteProductUuids.first()
        )
        assertEquals(1, savedAfterReactivate.size)
        assertTrue(savedAfterReactivate.single().isAvailable)
        assertEquals(19900L, savedAfterReactivate.single().pricePaise)

        prefsFile.delete()
    }

    @Test
    fun interruptedDownloadAndInvalidResponseRetainPreviousCatalogueAndVersion() = runTest {
        // Seed valid v1 first
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path == "/api/v1/catalogue/version" -> MockResponse().setBody(versionJson(1))
                request.path == "/api/v1/companies" -> MockResponse().setBody(companyJson())
                request.path == "/api/v1/products?page=0&size=2" -> MockResponse().setBody(
                    productsPage(listOf(variantJson(uuidA, price = "100.00")), 0, 2, 1, 1, false)
                )
                else -> MockResponse().setResponseCode(404)
            }
        }
        assertTrue(engine.sync() is SyncResult.InitialSyncComplete)

        // v2 fails halfway on page 1 (HTTP 500)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path == "/api/v1/catalogue/version" -> MockResponse().setBody(versionJson(2, "2026-12-28T09:00:00Z"))
                request.path == "/api/v1/companies" -> MockResponse().setBody(companyJson())
                request.path == "/api/v1/products/changes?sinceVersion=1&page=0&size=2" -> MockResponse().setBody(
                    changesPage(
                        1, 2,
                        listOf(
                            """{"changeType":"UPSERT","version":2,"variant":${variantJson(uuidA, price = "500.00", version = 2)}}""",
                            """{"changeType":"UPSERT","version":2,"variant":${variantJson(uuidB, version = 2)}}"""
                        ),
                        0, 2, 3, 2, true
                    )
                )
                request.path == "/api/v1/products/changes?sinceVersion=1&page=1&size=2" -> MockResponse().setResponseCode(500)
                else -> MockResponse().setResponseCode(404)
            }
        }
        val failed = engine.sync()
        assertTrue(failed is SyncResult.Failed)
        // Version MUST remain 1 and previous price MUST remain 100.00
        assertEquals(1L, db.syncDao().getMetadata()?.catalogueVersion)
        assertEquals(1, repo.getCounts().first)
        assertEquals(10000L, db.productDao().getByRemoteId(uuidA)!!.pricePaise)

        // Invalid JSON response at v3 must also fail safely without touching v1
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path == "/api/v1/catalogue/version" -> MockResponse().setBody(versionJson(3, "2026-12-28T10:00:00Z"))
                request.path == "/api/v1/companies" -> MockResponse().setBody(companyJson())
                request.path == "/api/v1/products/changes?sinceVersion=1&page=0&size=2" -> MockResponse().setBody("{invalid")
                else -> MockResponse().setResponseCode(404)
            }
        }
        assertTrue(engine.sync() is SyncResult.Failed)
        assertEquals(1L, db.syncDao().getMetadata()?.catalogueVersion)
        assertEquals(10000L, db.productDao().getByRemoteId(uuidA)!!.pricePaise)
    }

    @Test
    fun versionRollbackTriggersFullResyncAndPreservesProductLocalIds() = runTest {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path == "/api/v1/catalogue/version" -> MockResponse().setBody(versionJson(10))
                request.path == "/api/v1/companies" -> MockResponse().setBody(companyJson())
                request.path == "/api/v1/products?page=0&size=2" -> MockResponse().setBody(
                    productsPage(listOf(variantJson(uuidA, price = "100.00", version = 10)), 0, 2, 1, 1, false)
                )
                else -> MockResponse().setResponseCode(404)
            }
        }
        assertTrue(engine.sync() is SyncResult.InitialSyncComplete)
        val originalId = db.productDao().getByRemoteId(uuidA)!!.id

        // Backend rolled back to version 4
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path == "/api/v1/catalogue/version" -> MockResponse().setBody(versionJson(4, "2026-12-28T11:00:00Z"))
                request.path == "/api/v1/companies" -> MockResponse().setBody(companyJson())
                request.path == "/api/v1/products?page=0&size=2" -> MockResponse().setBody(
                    productsPage(listOf(variantJson(uuidA, price = "95.00", version = 4)), 0, 2, 1, 1, false)
                )
                else -> MockResponse().setResponseCode(404)
            }
        }
        val res = engine.sync()
        assertTrue(res is SyncResult.InitialSyncComplete)
        assertEquals(4L, db.syncDao().getMetadata()?.catalogueVersion)
        assertEquals(originalId, db.productDao().getByRemoteId(uuidA)!!.id)
        assertEquals(9500L, db.productDao().getByRemoteId(uuidA)!!.pricePaise)
    }

    @Test
    fun detectsPublicationDuringPaginationAndRetriesCleanly() = runTest {
        val versionCalls = AtomicInteger(0)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path == "/api/v1/catalogue/version" -> {
                    val call = versionCalls.incrementAndGet()
                    // Call 1: v1; Call 2 (after paging): v2 (changed mid-download!); Call 3+: stable v2
                    val v = if (call == 1) 1L else 2L
                    MockResponse().setBody(versionJson(v, "2026-12-28T0${v}:00:00Z"))
                }
                request.path == "/api/v1/companies" -> MockResponse().setBody(companyJson())
                request.path == "/api/v1/products?page=0&size=2" -> {
                    if (versionCalls.get() == 1) {
                        MockResponse().setBody(productsPage(listOf(variantJson(uuidA, price = "100.00", version = 1)), 0, 2, 1, 1, false))
                    } else {
                        MockResponse().setBody(productsPage(listOf(variantJson(uuidA, price = "200.00", version = 2)), 0, 2, 1, 1, false))
                    }
                }
                else -> MockResponse().setResponseCode(404)
            }
        }

        val res = engine.sync()
        assertTrue(res is SyncResult.InitialSyncComplete)
        assertEquals(2L, db.syncDao().getMetadata()?.catalogueVersion)
        assertEquals(20000L, db.productDao().getByRemoteId(uuidA)!!.pricePaise)
        assertTrue(versionCalls.get() >= 3)
    }

    @Test
    fun preventsConcurrentSyncAndAllowsSearchDuringDownload() = runTest {
        // Seed initial catalogue so we can search during sync
        repo.ensureSeeded()

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path == "/api/v1/catalogue/version" -> MockResponse()
                    .setBodyDelay(250, TimeUnit.MILLISECONDS)
                    .setBody(versionJson(1))
                request.path == "/api/v1/companies" -> MockResponse().setBody(companyJson())
                request.path == "/api/v1/products?page=0&size=2" -> MockResponse()
                    .setBodyDelay(250, TimeUnit.MILLISECONDS)
                    .setBody(productsPage(listOf(variantJson(uuidA)), 0, 2, 1, 1, false))
                else -> MockResponse().setResponseCode(404)
            }
        }

        coroutineScope {
            val first = async { engine.sync() }
            val second = async { engine.sync() }
            val searchDuring = async { repo.search("6a switch") }

            val r1 = first.await()
            val r2 = second.await()
            val searchRes = searchDuring.await()

            assertTrue(searchRes.products.isNotEmpty())
            val outcomes = listOf(r1, r2)
            assertTrue(outcomes.any { it is SyncResult.AlreadyRunning })
            assertTrue(outcomes.any { it is SyncResult.InitialSyncComplete })
        }
    }

    @Test
    fun syncStatePersistsAcrossDatabaseReopenAndHandlesOfflineStartup() = runTest {
        val dbName = "voltdex_persist_test_${System.currentTimeMillis()}.db"
        var fileDb = Room.databaseBuilder(context, VoltDexDatabase::class.java, dbName)
            .addMigrations(*VoltDexDatabase.ALL_MIGRATIONS)
            .build()
        try {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when {
                    request.path == "/api/v1/catalogue/version" -> MockResponse().setBody(versionJson(5))
                    request.path == "/api/v1/companies" -> MockResponse().setBody(companyJson())
                    request.path == "/api/v1/products?page=0&size=2" -> MockResponse().setBody(
                        productsPage(listOf(variantJson(uuidA, price = "325.50", version = 5)), 0, 2, 1, 1, false)
                    )
                    else -> MockResponse().setResponseCode(404)
                }
            }
            val fileEngine = CatalogueSyncEngine(
                database = fileDb,
                apiProvider = { VoltDexNetworkFactory.createApi(server.url("/")) },
                configuredBackendUrl = server.url("/").toString(),
                allowLocalHttp = true,
                retryDelayMs = { 0L },
                pageSize = 2
            )
            assertTrue(fileEngine.sync() is SyncResult.InitialSyncComplete)
            fileDb.close()

            // Reopen database & shut down server to simulate offline app restart
            server.shutdown()
            fileDb = Room.databaseBuilder(context, VoltDexDatabase::class.java, dbName)
                .addMigrations(*VoltDexDatabase.ALL_MIGRATIONS)
                .build()
            val restartedRepo = ProductRepository(fileDb)
            val restartedEngine = CatalogueSyncEngine(
                database = fileDb,
                apiProvider = { VoltDexNetworkFactory.createApi(server.url("/")) },
                configuredBackendUrl = server.url("/").toString(),
                allowLocalHttp = true,
                retryDelayMs = { 0L },
                maxRequestRetries = 1
            )

            assertTrue(restartedEngine.sync() is SyncResult.Offline)
            assertEquals(5L, fileDb.syncDao().getMetadata()?.catalogueVersion)
            val results = restartedRepo.search("6a switch").products
            assertEquals(1, results.size)
            assertEquals(32550L, results.single().pricePaise)
            assertNotNull(fileDb.productDao().getByRemoteId(uuidA))
        } finally {
            fileDb.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun rejectsDuplicateUuidsAcrossPagesAndPreservesEffectiveDatesAndPreviousVersion() = runTest {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path == "/api/v1/catalogue/version" -> MockResponse().setBody(versionJson(1, "2026-12-28T08:00:00Z"))
                request.path == "/api/v1/companies" -> MockResponse().setBody(companyJson())
                request.path == "/api/v1/products?page=0&size=2" -> MockResponse().setBody(
                    productsPage(
                        listOf(
                            variantJson(uuidA, price = "100.00", version = 1),
                            variantJson(uuidB, colour = "Black", price = "110.00", version = 1)
                        ),
                        0, 2, 2, 1, false
                    )
                )
                else -> MockResponse().setResponseCode(404)
            }
        }
        assertTrue(engine.sync() is SyncResult.InitialSyncComplete)

        // Effective date must NOT be fabricated from publishedAt
        val company = repo.getCompanies().single()
        assertEquals("", company.priceListEffectiveDate)
        val info = repo.getCatalogueInfo()
        assertEquals("2026-12-28T08:00:00Z", info.lastPublishedAt)
        assertNotNull(info.lastSyncTimestampMs)
        assertTrue(info.effectiveDates.isEmpty())

        // Incremental v2 returns duplicate uuidA across page 0 and page 1 (totalElements=3)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path == "/api/v1/catalogue/version" -> MockResponse().setBody(versionJson(2, "2026-12-28T09:00:00Z"))
                request.path == "/api/v1/companies" -> MockResponse().setBody(companyJson())
                request.path == "/api/v1/products/changes?sinceVersion=1&page=0&size=2" -> MockResponse().setBody(
                    changesPage(
                        1, 2,
                        listOf(
                            """{"changeType":"UPSERT","version":2,"variant":${variantJson(uuidA, price = "500.00", version = 2)}}""",
                            """{"changeType":"UPSERT","version":2,"variant":${variantJson(uuidB, colour = "Black", price = "510.00", version = 2)}}"""
                        ),
                        0, 2, 3, 2, true
                    )
                )
                request.path == "/api/v1/products/changes?sinceVersion=1&page=1&size=2" -> MockResponse().setBody(
                    changesPage(
                        1, 2,
                        listOf(
                            """{"changeType":"UPSERT","version":2,"variant":${variantJson(uuidA, price = "520.00", version = 2)}}"""
                        ),
                        1, 2, 3, 2, false
                    )
                )
                else -> MockResponse().setResponseCode(404)
            }
        }

        val dupResult = engine.sync()
        assertTrue(dupResult is SyncResult.ConflictRetryLater)
        assertEquals(1L, db.syncDao().getMetadata()?.catalogueVersion)
        assertEquals(10000L, db.productDao().getByRemoteId(uuidA)!!.pricePaise)
        assertEquals(0, db.syncDao().countStagingProducts())
        assertFalse(engine.syncState.value.isSyncing)
    }

    @Test
    fun rejectsInconsistentVersionRangeUnknownCompanyAndBadPaginationMetadata() = runTest {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path == "/api/v1/catalogue/version" -> MockResponse().setBody(versionJson(1))
                request.path == "/api/v1/companies" -> MockResponse().setBody(companyJson())
                request.path == "/api/v1/products?page=0&size=2" -> MockResponse().setBody(
                    productsPage(listOf(variantJson(uuidA, price = "100.00", version = 1)), 0, 2, 1, 1, false)
                )
                else -> MockResponse().setResponseCode(404)
            }
        }
        assertTrue(engine.sync() is SyncResult.InitialSyncComplete)

        // 1. Mismatched sinceVersion in changes response
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path == "/api/v1/catalogue/version" -> MockResponse().setBody(versionJson(2, "2026-12-28T09:00:00Z"))
                request.path == "/api/v1/companies" -> MockResponse().setBody(companyJson())
                request.path == "/api/v1/products/changes?sinceVersion=1&page=0&size=2" -> MockResponse().setBody(
                    changesPage(
                        0, 2,
                        listOf("""{"changeType":"UPSERT","version":2,"variant":${variantJson(uuidA, price = "120.00", version = 2)}}"""),
                        0, 2, 1, 1, false
                    )
                )
                else -> MockResponse().setResponseCode(404)
            }
        }
        assertTrue(engine.sync() is SyncResult.Failed)
        assertEquals(1L, db.syncDao().getMetadata()?.catalogueVersion)

        // 2. Active UPSERT referencing unknown company
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path == "/api/v1/catalogue/version" -> MockResponse().setBody(versionJson(2, "2026-12-28T09:00:00Z"))
                request.path == "/api/v1/companies" -> MockResponse().setBody(companyJson())
                request.path == "/api/v1/products/changes?sinceVersion=1&page=0&size=2" -> MockResponse().setBody(
                    changesPage(
                        1, 2,
                        listOf("""{"changeType":"UPSERT","version":2,"variant":${variantJson(uuidB, companyId = "missing-co", version = 2)}}"""),
                        0, 2, 1, 1, false
                    )
                )
                else -> MockResponse().setResponseCode(404)
            }
        }
        assertTrue(engine.sync() is SyncResult.Failed)
        assertEquals(1L, db.syncDao().getMetadata()?.catalogueVersion)

        // 3. Inconsistent hasNext flag (hasNext=true when totalPages=1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path == "/api/v1/catalogue/version" -> MockResponse().setBody(versionJson(2, "2026-12-28T09:00:00Z"))
                request.path == "/api/v1/companies" -> MockResponse().setBody(companyJson())
                request.path == "/api/v1/products/changes?sinceVersion=1&page=0&size=2" -> MockResponse().setBody(
                    changesPage(
                        1, 2,
                        listOf("""{"changeType":"UPSERT","version":2,"variant":${variantJson(uuidA, price = "130.00", version = 2)}}"""),
                        0, 2, 1, 1, true
                    )
                )
                else -> MockResponse().setResponseCode(404)
            }
        }
        assertTrue(engine.sync() is SyncResult.Failed)
        assertEquals(1L, db.syncDao().getMetadata()?.catalogueVersion)
        assertEquals(10000L, db.productDao().getByRemoteId(uuidA)!!.pricePaise)
    }

    @Test
    fun fullResyncRetiresProductsMissingFromSnapshotViaSqlAndCancellationClearsLoadingState() = runTest {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path == "/api/v1/catalogue/version" -> MockResponse().setBody(versionJson(5))
                request.path == "/api/v1/companies" -> MockResponse().setBody(companyJson())
                request.path == "/api/v1/products?page=0&size=2" -> MockResponse().setBody(
                    productsPage(
                        listOf(
                            variantJson(uuidA, version = 5),
                            variantJson(uuidB, colour = "Black", version = 5)
                        ),
                        0, 2, 2, 1, false
                    )
                )
                else -> MockResponse().setResponseCode(404)
            }
        }
        assertTrue(engine.sync() is SyncResult.InitialSyncComplete)
        assertEquals(2, repo.getCounts().first)
        assertEquals(2, db.productDao().ftsCount())

        // Rollback to v3 with only uuidA -> uuidB must be retired in DB and removed from FTS
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path == "/api/v1/catalogue/version" -> MockResponse().setBody(versionJson(3, "2026-12-28T10:00:00Z"))
                request.path == "/api/v1/companies" -> MockResponse().setBody(companyJson())
                request.path == "/api/v1/products?page=0&size=2" -> MockResponse().setBody(
                    productsPage(listOf(variantJson(uuidA, version = 3)), 0, 2, 1, 1, false)
                )
                else -> MockResponse().setResponseCode(404)
            }
        }
        assertTrue(engine.sync() is SyncResult.InitialSyncComplete)
        assertEquals(1, repo.getCounts().first)
        assertEquals(1, db.productDao().ftsCount())
        assertFalse(db.productDao().getByRemoteId(uuidB)!!.active)

        // Cancellation recovery: UI must never stay stuck in isSyncing=true
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                MockResponse().setBodyDelay(5, TimeUnit.SECONDS).setBody(versionJson(4))
        }
        val job = async { engine.sync() }
        delay(100)
        job.cancelAndJoin()
        assertFalse(engine.syncState.value.isSyncing)

        // Subsequent sync proceeds cleanly (mutex released!)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path == "/api/v1/catalogue/version" -> MockResponse().setBody(versionJson(3, "2026-12-28T10:00:00Z"))
                request.path == "/api/v1/companies" -> MockResponse().setBody(companyJson())
                else -> MockResponse().setResponseCode(404)
            }
        }
        assertTrue(engine.sync() is SyncResult.UpToDate)
    }

    @Test
    fun fullSyncDetectsPublicationDuringFinalCompanyRefreshAndRevalidatesCompanies() = runTest {
        val companyCalls = AtomicInteger(0)
        val versionCalls = AtomicInteger(0)

        // Multi-page (3 items, pageSize=2) triggers finalCompanies refresh before verifyVersion.
        // On attempt 1: finalCompanies (call 2) drops demo-co -> orphan product check discards staging and retries!
        // On attempt 2: finalCompanies (call 4) succeeds, then verifyVersion returns v2 -> discards and retries!
        // On attempt 3: stable v2 activates cleanly with v2 prices & company name.
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path == "/api/v1/catalogue/version" -> {
                    val call = versionCalls.incrementAndGet()
                    val v = if (call <= 2) 1L else 2L
                    MockResponse().setBody(versionJson(v, "2026-12-28T0${v}:00:00Z"))
                }
                request.path == "/api/v1/companies" -> {
                    val call = companyCalls.incrementAndGet()
                    when (call) {
                        2 -> MockResponse().setBody("[]") // company deactivated during final refresh of attempt 1
                        else -> MockResponse().setBody(companyJson(name = if (call >= 5) "Final Co v2" else "Co v1"))
                    }
                }
                request.path == "/api/v1/products?page=0&size=2" -> {
                    val v = if (versionCalls.get() <= 2) 1L else 2L
                    val p = if (v == 1L) "100.00" else "250.00"
                    val cn = if (v == 1L) "Co v1" else "Final Co v2"
                    MockResponse().setBody(
                        productsPage(
                            listOf(
                                variantJson(uuidA, companyName = cn, price = p, version = v),
                                variantJson(uuidB, companyName = cn, colour = "Black", price = p, version = v)
                            ),
                            0, 2, 3, 2, true
                        )
                    )
                }
                request.path == "/api/v1/products?page=1&size=2" -> {
                    val v = if (versionCalls.get() <= 2) 1L else 2L
                    val p = if (v == 1L) "100.00" else "250.00"
                    val cn = if (v == 1L) "Co v1" else "Final Co v2"
                    MockResponse().setBody(
                        productsPage(
                            listOf(variantJson(uuidC, companyName = cn, category = "Sockets", currentRating = "16A", price = p, version = v)),
                            1, 2, 3, 2, false
                        )
                    )
                }
                else -> MockResponse().setResponseCode(404)
            }
        }

        val res = engine.sync()
        assertTrue(res is SyncResult.InitialSyncComplete)
        assertEquals(2L, db.syncDao().getMetadata()?.catalogueVersion)
        assertEquals(3, repo.getCounts().first)
        assertEquals(25000L, db.productDao().getByRemoteId(uuidA)!!.pricePaise)
        assertEquals("Final Co v2", repo.getCompanies().single().name)
        assertEquals(0, db.syncDao().countStagingProducts())
    }

    @Test
    fun companyOnlyRefreshDetectsConcurrentPublicationAndNeverMarksStaleCatalogueUpToDate() = runTest {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path == "/api/v1/catalogue/version" -> MockResponse().setBody(versionJson(1, "2026-12-28T08:00:00Z"))
                request.path == "/api/v1/companies" -> MockResponse().setBody(companyJson(name = "Original Co"))
                request.path == "/api/v1/products?page=0&size=2" -> MockResponse().setBody(
                    productsPage(listOf(variantJson(uuidA, companyName = "Original Co", price = "100.00", version = 1)), 0, 2, 1, 1, false)
                )
                else -> MockResponse().setResponseCode(404)
            }
        }
        assertTrue(engine.sync() is SyncResult.InitialSyncComplete)

        val versionCalls = AtomicInteger(0)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path == "/api/v1/catalogue/version" -> {
                    // Call 1 sees v1; call 2 (after companies fetch) sees newly published v2!
                    val v = if (versionCalls.incrementAndGet() == 1) 1L else 2L
                    MockResponse().setBody(versionJson(v, "2026-12-28T0${v + 7}:00:00Z"))
                }
                request.path == "/api/v1/companies" -> {
                    MockResponse().setBody(companyJson(name = if (versionCalls.get() == 1) "Stale Co" else "Updated Co v2"))
                }
                request.path == "/api/v1/products/changes?sinceVersion=1&page=0&size=2" -> MockResponse().setBody(
                    changesPage(
                        1, 2,
                        listOf("""{"changeType":"UPSERT","version":2,"variant":${variantJson(uuidA, companyName = "Updated Co v2", price = "180.00", version = 2)}}"""),
                        0, 2, 1, 1, false
                    )
                )
                else -> MockResponse().setResponseCode(404)
            }
        }

        val outcome = engine.sync()
        // Must NOT claim UpToDate(1); must sync v2 cleanly!
        assertTrue(outcome is SyncResult.IncrementalSyncComplete)
        assertEquals(2L, db.syncDao().getMetadata()?.catalogueVersion)
        assertEquals(18000L, db.productDao().getByRemoteId(uuidA)!!.pricePaise)
        assertEquals("Updated Co v2", repo.getCompanies().single().name)
    }

    @Test
    fun cancellationMidDownloadClearsStagingTablesBeforeSubsequentSync() = kotlinx.coroutines.runBlocking {
        val page1Requested = java.util.concurrent.CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path == "/api/v1/catalogue/version" -> MockResponse().setBody(versionJson(1))
                request.path == "/api/v1/companies" -> MockResponse().setBody(companyJson())
                request.path == "/api/v1/products?page=0&size=2" -> MockResponse().setBody(
                    productsPage(
                        listOf(
                            variantJson(uuidA, version = 1),
                            variantJson(uuidB, colour = "Black", version = 1)
                        ),
                        0, 2, 3, 2, true
                    )
                )
                request.path == "/api/v1/products?page=1&size=2" -> {
                    page1Requested.countDown()
                    MockResponse()
                        .setBodyDelay(5, TimeUnit.SECONDS)
                        .setBody(
                            productsPage(
                                listOf(variantJson(uuidC, category = "Sockets", currentRating = "16A", version = 1)),
                                1, 2, 3, 2, false
                            )
                        )
                }
                else -> MockResponse().setResponseCode(404)
            }
        }

        val job = async(kotlinx.coroutines.Dispatchers.IO) { engine.sync() }
        // Page 1 is only requested AFTER page 0 has been committed to staging_products.
        assertTrue(page1Requested.await(5, TimeUnit.SECONDS))
        assertEquals(2, db.syncDao().countStagingProducts())
        job.cancelAndJoin()

        assertFalse(engine.syncState.value.isSyncing)
        assertEquals(0, db.syncDao().countStagingProducts())
        assertEquals(0, repo.getCounts().first)

        // Subsequent clean sync succeeds without duplicate-UUID conflicts from leftover staging
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path == "/api/v1/catalogue/version" -> MockResponse().setBody(versionJson(1))
                request.path == "/api/v1/companies" -> MockResponse().setBody(companyJson())
                request.path == "/api/v1/products?page=0&size=2" -> MockResponse().setBody(
                    productsPage(
                        listOf(
                            variantJson(uuidA, version = 1),
                            variantJson(uuidB, colour = "Black", version = 1)
                        ),
                        0, 2, 3, 2, true
                    )
                )
                request.path == "/api/v1/products?page=1&size=2" -> MockResponse().setBody(
                    productsPage(
                        listOf(variantJson(uuidC, category = "Sockets", currentRating = "16A", version = 1)),
                        1, 2, 3, 2, false
                    )
                )
                else -> MockResponse().setResponseCode(404)
            }
        }
        val second = engine.sync()
        assertTrue(second is SyncResult.InitialSyncComplete)
        assertEquals(3, repo.getCounts().first)
    }
}
