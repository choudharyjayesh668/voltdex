package com.jayesh.voltdex

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jayesh.voltdex.data.local.VoltDexDatabase
import com.jayesh.voltdex.data.remote.VoltDexNetworkFactory
import com.jayesh.voltdex.data.repository.ProductRepository
import com.jayesh.voltdex.data.sync.CatalogueUpdateMessageParser
import com.jayesh.voltdex.data.sync.CoalescedWorkerOutcome
import com.jayesh.voltdex.data.sync.FirebaseSyncManager
import com.jayesh.voltdex.data.sync.FirebaseSyncStatus
import com.jayesh.voltdex.data.sync.SharedPrefsPendingSyncHintStore
import com.jayesh.voltdex.data.sync.SyncHintCoordinator
import com.jayesh.voltdex.data.sync.SyncResult
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

@RunWith(AndroidJUnit4::class)
class Phase11FirebaseSyncIntegrationTest {

    private lateinit var context: Context
    private lateinit var server: MockWebServer
    private lateinit var db: VoltDexDatabase
    private lateinit var repo: ProductRepository
    private lateinit var hintStore: SharedPrefsPendingSyncHintStore

    private val uuidA = "11111111-1111-4111-8111-111111111111"

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("voltdex_pending_sync_hints", Context.MODE_PRIVATE)
            .edit().clear().commit()
        hintStore = SharedPrefsPendingSyncHintStore(context)
        server = MockWebServer()
        server.start()
        db = Room.inMemoryDatabaseBuilder(context, VoltDexDatabase::class.java).build()
        repo = ProductRepository(db)
    }

    @After
    fun tearDown() {
        db.close()
        server.shutdown()
        context.getSharedPreferences("voltdex_pending_sync_hints", Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    private fun variantJson(price: String, version: Long): String = """
        {
          "id": "$uuidA",
          "companyId": "anchor",
          "companyName": "Anchor",
          "productCode": "A101",
          "productName": "6A Switch",
          "category": "Switches",
          "series": "Roma",
          "description": "Modular switch",
          "colour": "White",
          "currentRating": "6A",
          "voltage": "240V",
          "modules": 1,
          "priceInr": $price,
          "priceType": "MRP",
          "unit": "Pcs",
          "packQuantity": 10,
          "thumbnailUrl": null,
          "imageUrl": null,
          "imageVersion": 1,
          "active": true,
          "catalogueVersion": $version,
          "createdAt": "2026-12-28T08:00:00Z",
          "updatedAt": "2026-12-28T08:00:00Z"
        }
    """.trimIndent()

    private fun configureBackend(backendVersion: AtomicLong, priceByVersion: Map<Long, String>) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                val version = backendVersion.get()
                val price = priceByVersion[version] ?: "100.00"
                return when {
                    path.startsWith("/api/v1/catalogue/version") -> MockResponse().setBody(
                        """{"version":$version,"publishedAt":"2026-12-28T08:0$version:00Z","changeSummary":"v$version"}"""
                    )
                    path.startsWith("/api/v1/companies") -> MockResponse().setBody(
                        """[{"id":"anchor","displayName":"Anchor","active":true,"createdAt":"2026-12-28T08:00:00Z","updatedAt":"2026-12-28T08:00:00Z"}]"""
                    )
                    path.startsWith("/api/v1/products/changes") -> {
                        val since = request.requestUrl?.queryParameter("sinceVersion")?.toLongOrNull() ?: 0L
                        MockResponse().setBody(
                            """
                            {
                              "sinceVersion": $since,
                              "currentVersion": $version,
                              "page": 0,
                              "size": 100,
                              "totalElements": 1,
                              "totalPages": 1,
                              "hasNext": false,
                              "changes": [
                                {
                                  "changeType": "UPSERT",
                                  "version": $version,
                                  "variant": ${variantJson(price, version)}
                                }
                              ]
                            }
                            """.trimIndent()
                        )
                    }
                    path.startsWith("/api/v1/products") -> MockResponse().setBody(
                        """
                        {
                          "items": [${variantJson(price, version)}],
                          "page": 0,
                          "size": 100,
                          "totalElements": 1,
                          "totalPages": 1,
                          "hasNext": false
                        }
                        """.trimIndent()
                    )
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
    }

    @Test
    fun hintTriggersAuthoritativeBackendSyncAndConvergesAcrossMidSyncUpdate() = runTest {
        val backendVersion = AtomicLong(1L)
        configureBackend(backendVersion, mapOf(1L to "100.00", 2L to "145.50"))

        val engine = com.jayesh.voltdex.data.sync.CatalogueSyncEngine(
            database = db,
            apiProvider = { VoltDexNetworkFactory.createApi(server.url("/")) },
            configuredBackendUrl = server.url("/").toString(),
            allowLocalHttp = true,
            retryDelayMs = { 0L }
        )

        // Step 1: Parse a valid silent FCM payload hinting version 1.
        val parsed1 = CatalogueUpdateMessageParser.parse(
            mapOf("type" to "catalogue_updated", "catalogueVersion" to "1", "schemaVersion" to "1")
        ) as CatalogueUpdateMessageParser.Result.Valid

        val coordinator = SyncHintCoordinator(
            store = hintStore,
            knownLocalVersion = { engine.syncState.value.catalogueVersion },
            enqueueOneTimeSync = {},
            scheduleFollowUpSync = {}
        )
        coordinator.onVersionHint(parsed1.catalogueVersion)

        // Step 2: Simulate v2 hint arriving while v1 sync is running.
        val runs = AtomicInteger(0)
        val outcome = coordinator.runCoalescedSync(runAttemptCount = 0) {
            val result = engine.sync(isManualTrigger = false)
            if (runs.incrementAndGet() == 1) {
                backendVersion.set(2L)
                coordinator.onVersionHint(2L)
            }
            result
        }

        assertEquals(CoalescedWorkerOutcome.SUCCESS, outcome)
        assertEquals(2, runs.get())
        assertFalse(hintStore.read().hasPendingWork)

        // Offline FTS search now reflects authoritative v2 price (₹145.50 = 14550 paise).
        val searchResult = repo.search("6a switch", limit = 10)
        assertEquals(1, searchResult.products.size)
        assertEquals(14550L, searchResult.products.first().pricePaise)
        assertEquals(uuidA, searchResult.products.first().remoteId)
        assertEquals(2L, db.syncDao().getMetadata()?.catalogueVersion)
    }

    @Test
    fun persistedHintSurvivesCoordinatorRecreationAndBackendRemainsAuthoritative() = runTest {
        val backendVersion = AtomicLong(2L)
        configureBackend(backendVersion, mapOf(2L to "220.00"))

        val engine = com.jayesh.voltdex.data.sync.CatalogueSyncEngine(
            database = db,
            apiProvider = { VoltDexNetworkFactory.createApi(server.url("/")) },
            configuredBackendUrl = server.url("/").toString(),
            allowLocalHttp = true,
            retryDelayMs = { 0L }
        )

        // Store a higher version hint (e.g. v50) while backend is actually at v2.
        val beforeRestart = SyncHintCoordinator(
            store = hintStore,
            knownLocalVersion = { null },
            enqueueOneTimeSync = {},
            scheduleFollowUpSync = {},
            maxFutureHintAttempts = 2
        )
        beforeRestart.onVersionHint(50L)

        // Recreate store + coordinator to simulate process restart.
        val afterRestartStore = SharedPrefsPendingSyncHintStore(context)
        assertEquals(50L, afterRestartStore.read().versionHint)

        val afterRestart = SyncHintCoordinator(
            store = afterRestartStore,
            knownLocalVersion = { null },
            enqueueOneTimeSync = {},
            scheduleFollowUpSync = {},
            maxFutureHintAttempts = 2
        )

        // First run syncs authoritative v2 data, sees v2 < hint 50 -> bounded retry.
        assertEquals(
            CoalescedWorkerOutcome.RETRY,
            afterRestart.runCoalescedSync(runAttemptCount = 0) { engine.sync(isManualTrigger = false) }
        )
        // Second run still sees v2 < hint 50 -> clears hint cleanly instead of looping forever.
        assertEquals(
            CoalescedWorkerOutcome.SUCCESS,
            afterRestart.runCoalescedSync(runAttemptCount = 1) { engine.sync(isManualTrigger = false) }
        )
        assertFalse(afterRestartStore.read().hasPendingWork)

        val searchResult = repo.search("anchor", limit = 10)
        assertEquals(1, searchResult.products.size)
        assertEquals(22000L, searchResult.products.first().pricePaise)
        assertEquals(2L, db.syncDao().getMetadata()?.catalogueVersion)
    }

    @Test
    fun offlineFailureRetainsPendingHintForRecovery() = runTest {
        val engine = com.jayesh.voltdex.data.sync.CatalogueSyncEngine(
            database = db,
            apiProvider = { VoltDexNetworkFactory.createApi(server.url("/")) },
            configuredBackendUrl = server.url("/").toString(),
            allowLocalHttp = true,
            retryDelayMs = { 0L }
        )

        val coordinator = SyncHintCoordinator(
            store = hintStore,
            knownLocalVersion = { null },
            enqueueOneTimeSync = {},
            scheduleFollowUpSync = {}
        )
        coordinator.onVersionHint(5L)

        val outcome = coordinator.runCoalescedSync(runAttemptCount = 0) {
            SyncResult.Offline("network unavailable")
        }

        assertEquals(CoalescedWorkerOutcome.RETRY, outcome)
        assertTrue(SharedPrefsPendingSyncHintStore(context).read().hasPendingWork)
        assertEquals(5L, SharedPrefsPendingSyncHintStore(context).read().versionHint)

        // Unconfigured/optional Firebase check on current build never crashes.
        val manager = FirebaseSyncManager(context)
        val initialized = manager.initializeIfConfigured()
        if (!BuildConfig.FCM_CONFIGURED) {
            assertFalse(initialized)
            assertEquals(FirebaseSyncStatus.DISABLED, manager.status)
        }
        assertEquals("voltdex-catalogue-dev-v1", BuildConfig.FCM_TOPIC)
    }
}
