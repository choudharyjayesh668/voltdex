package com.jayesh.voltdex

import com.jayesh.voltdex.data.local.CompanyLogoStore
import com.jayesh.voltdex.data.supabase.CompanyLogoSyncManager
import com.jayesh.voltdex.data.supabase.CompanyLogoSyncResult
import com.jayesh.voltdex.data.supabase.SupabaseAccessDeniedException
import com.jayesh.voltdex.data.supabase.SupabaseAuthClient
import com.jayesh.voltdex.data.supabase.SupabaseRpcClient
import com.jayesh.voltdex.data.supabase.SupabaseSessionManager
import com.jayesh.voltdex.data.supabase.SupabaseSessionStore
import com.jayesh.voltdex.data.supabase.StoredSupabaseSession
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class CompanyLogoSyncTest {
    private lateinit var server: MockWebServer
    private lateinit var logoDir: File
    private lateinit var logoStore: CompanyLogoStore
    private lateinit var sessionManager: SupabaseSessionManager
    private lateinit var rpcClient: SupabaseRpcClient
    private lateinit var testHttpClient: OkHttpClient
    private val isOwnerResponse = AtomicReference("false")
    private var appHandler: (RecordedRequest) -> MockResponse = { MockResponse().setResponseCode(404) }

    private val v1Bytes = "fake-webp-logo-v1".toByteArray()
    private val v1Sha = CompanyLogoStore.sha256Hex(v1Bytes)
    private val v2Bytes = "fake-webp-logo-v2-updated".toByteArray()
    private val v2Sha = CompanyLogoStore.sha256Hex(v2Bytes)

    @Before
    fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.path) {
                    "/rest/v1/rpc/is_current_user_owner" -> {
                        val body = isOwnerResponse.get()
                        if (body == "500") {
                            MockResponse().setResponseCode(500).setBody("""{"message":"transient"}""")
                        } else {
                            MockResponse().setResponseCode(200).setBody(body)
                        }
                    }
                    "/auth/v1/user" ->
                        MockResponse().setResponseCode(200).setBody(
                            """{"id":"bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb","email":"user@example.invalid"}"""
                        )
                    else -> appHandler(request)
                }
            }
        }
        server.start()
        logoDir = Files.createTempDirectory("voltdex-logo-sync-test").toFile()
        logoStore = CompanyLogoStore(logoDir)
        testHttpClient = OkHttpClient.Builder()
            .connectTimeout(2, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(2, java.util.concurrent.TimeUnit.SECONDS)
            .build()

        val baseUrl = server.url("/").toString().trimEnd('/')
        val origin = StoredSupabaseSession.normalizeOrigin(server.url("/"))
        val fakeStore = object : SupabaseSessionStore {
            override fun load(): StoredSupabaseSession = StoredSupabaseSession(
                accessToken = "test-access-token",
                refreshToken = "test-refresh-token",
                userId = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb",
                email = "user@example.invalid",
                expiresAtEpochSec = Instant.now().epochSecond + 3600L,
                backendOrigin = origin
            )
            override fun save(session: StoredSupabaseSession): Boolean = true
            override fun clear(): Boolean = true
        }
        sessionManager = SupabaseSessionManager(
            rawUrl = baseUrl,
            rawPublishableKey = "sb_publishable_test_key_123456",
            allowLocalHttp = true,
            authClient = SupabaseAuthClient(testHttpClient),
            sessionStore = fakeStore
        )
        runTest { sessionManager.restoreSessionIfNeeded() }
        rpcClient = SupabaseRpcClient(sessionManager, testHttpClient)
    }

    @After
    fun tearDown() {
        runCatching { testHttpClient.connectionPool.evictAll() }
        runCatching { testHttpClient.dispatcher.executorService.shutdownNow() }
        runCatching { server.shutdown() }
        logoDir.deleteRecursively()
    }

    @Test
    fun syncLogos_downloadsNew_skipsUnchanged_updatesReplaced_andRemovesDeleted() = runTest {
        val downloadCount = AtomicInteger(0)
        val mode = AtomicReference("v1")

        appHandler = { request ->
            when (request.path) {
                    "/rest/v1/rpc/list_active_company_logos" -> when (mode.get()) {
                        "v1" -> MockResponse().setResponseCode(200).setBody(
                            """[{"company_id":"anchor","logo_storage_key":"anchor/v1-a.webp","logo_version":1,"logo_sha256":"$v1Sha"}]"""
                        )
                        "v2" -> MockResponse().setResponseCode(200).setBody(
                            """[{"company_id":"anchor","logo_storage_key":"anchor/v2-b.webp","logo_version":2,"logo_sha256":"$v2Sha"}]"""
                        )
                        else -> MockResponse().setResponseCode(200).setBody("[]")
                    }
                    "/storage/v1/object/authenticated/company-logos/anchor/v1-a.webp" -> {
                        downloadCount.incrementAndGet()
                        MockResponse().setResponseCode(200).setBody(Buffer().write(v1Bytes))
                    }
                    "/storage/v1/object/authenticated/company-logos/anchor/v2-b.webp" -> {
                        downloadCount.incrementAndGet()
                        MockResponse().setResponseCode(200).setBody(Buffer().write(v2Bytes))
                    }
                    else -> MockResponse().setResponseCode(404)
            }
        }

        val manager = CompanyLogoSyncManager(
            rpcClient = rpcClient,
            logoStore = logoStore,
            isAuthenticatedProvider = { true },
            isOwnerProvider = { false },
            verifyOwnerLive = { false }
        )

        // 1. Initial download of v1
        val r1 = manager.syncLogos() as CompanyLogoSyncResult.Success
        assertEquals(1, r1.downloaded)
        assertEquals(0, r1.failed)
        assertArrayEquals(v1Bytes, logoStore.getEntry("anchor")!!.file.readBytes())
        assertEquals(1, logoStore.getEntry("anchor")!!.version)

        // 2. Unchanged v1 skipped (no duplicate download)
        val r2 = manager.syncLogos() as CompanyLogoSyncResult.Success
        assertEquals(0, r2.downloaded)
        assertEquals(1, r2.skipped)
        assertEquals(1, downloadCount.get())

        // 3. Replaced with v2 -> downloads updated file
        mode.set("v2")
        val r3 = manager.syncLogos() as CompanyLogoSyncResult.Success
        assertEquals(1, r3.downloaded)
        assertArrayEquals(v2Bytes, logoStore.getEntry("anchor")!!.file.readBytes())
        assertEquals(2, logoStore.getEntry("anchor")!!.version)

        // 4. Removed on server -> cached file deleted for fallback UI
        mode.set("removed")
        val r4 = manager.syncLogos() as CompanyLogoSyncResult.Success
        assertEquals(1, r4.removed)
        assertNull(logoStore.getEntry("anchor"))
    }

    @Test
    fun syncLogos_corruptedDownloadAndStaleWritePreservePreviousLogo() = runTest {
        logoStore.writeRemoteLogoBytes("anchor", "anchor/v2.webp", 2, v2Sha, v2Bytes)
        // Stale v1 write is rejected
        assertFalse(logoStore.writeRemoteLogoBytes("anchor", "anchor/v1.webp", 1, v1Sha, v1Bytes))
        assertArrayEquals(v2Bytes, logoStore.getEntry("anchor")!!.file.readBytes())

        // Checksum mismatch for v3 rejects corrupt payload and keeps v2
        appHandler = { request ->
            when (request.path) {
                "/rest/v1/rpc/list_active_company_logos" -> MockResponse().setResponseCode(200).setBody(
                    """[{"company_id":"anchor","logo_storage_key":"anchor/v3.webp","logo_version":3,"logo_sha256":"${"0".repeat(64)}"}]"""
                )
                "/storage/v1/object/authenticated/company-logos/anchor/v3.webp" ->
                    MockResponse().setResponseCode(200).setBody(Buffer().write("corrupt".toByteArray()))
                else -> MockResponse().setResponseCode(404)
            }
        }
        val manager = CompanyLogoSyncManager(
            rpcClient = rpcClient,
            logoStore = logoStore,
            isAuthenticatedProvider = { true },
            isOwnerProvider = { false },
            verifyOwnerLive = { false }
        )
        val res = manager.syncLogos() as CompanyLogoSyncResult.Success
        assertEquals(1, res.failed)
        assertTrue(manager.needsReconnectSync)
        assertArrayEquals(v2Bytes, logoStore.getEntry("anchor")!!.file.readBytes())
        assertEquals(2, logoStore.getEntry("anchor")!!.version)
    }

    @Test
    fun upgradeFromV12_preservesLegacyLocalLogoAndOwnerMigratesOnlyWhenRemoteMissing() = runTest {
        // Simulate existing v1.2 logo file with no metadata.json
        val legacyFile = File(logoDir, "anchor.webp").apply { writeBytes(v1Bytes) }
        val legacyFile2 = File(logoDir, "havells.webp").apply { writeBytes(v1Bytes) }
        val upgradedStore = CompanyLogoStore(logoDir)
        assertTrue(upgradedStore.getEntry("anchor")!!.isPendingLocalMigration)
        assertTrue(upgradedStore.getEntry("havells")!!.isPendingLocalMigration)
        assertTrue(legacyFile.exists() && legacyFile2.exists())

        val uploadPaths = mutableListOf<String>()
        isOwnerResponse.set("true")
        appHandler = { request ->
            val path = request.path.orEmpty()
            when {
                path == "/rest/v1/rpc/list_active_company_logos" ||
                    path == "/rest/v1/rpc/admin_list_company_logos" -> MockResponse().setResponseCode(200).setBody(
                    // havells already has remote v2; anchor has no remote logo yet
                    """[{"company_id":"havells","logo_storage_key":"havells/v2.webp","logo_version":2,"logo_sha256":"$v2Sha"}]"""
                )
                path.startsWith("/storage/v1/object/company-logos/anchor/") && request.method == "POST" -> {
                    uploadPaths.add(path)
                    MockResponse().setResponseCode(200).setBody("{}")
                }
                path == "/rest/v1/rpc/admin_set_company_logo" -> {
                    val key = uploadPaths.last().removePrefix("/storage/v1/object/company-logos/")
                    MockResponse().setResponseCode(200).setBody(
                        """{"company_id":"anchor","logo_storage_key":"$key","logo_version":1,"logo_sha256":"$v1Sha"}"""
                    )
                }
                path == "/storage/v1/object/authenticated/company-logos/havells/v2.webp" ->
                    MockResponse().setResponseCode(200).setBody(Buffer().write(v2Bytes))
                else -> MockResponse().setResponseCode(404)
            }
        }

        val manager = CompanyLogoSyncManager(
            rpcClient = rpcClient,
            logoStore = upgradedStore,
            isAuthenticatedProvider = { true },
            isOwnerProvider = { true },
            verifyOwnerLive = { true }
        )
        val result = manager.syncLogos() as CompanyLogoSyncResult.Success
        assertEquals(1, result.migrated)
        assertEquals(1, result.downloaded)
        assertEquals(0, result.failed)
        // anchor migrated without overwriting havells remote v2
        assertEquals(1, uploadPaths.size)
        assertFalse(upgradedStore.getEntry("anchor")!!.isPendingLocalMigration)
        assertEquals(1, upgradedStore.getEntry("anchor")!!.version)
        assertArrayEquals(v2Bytes, upgradedStore.getEntry("havells")!!.file.readBytes())
        assertEquals(2, upgradedStore.getEntry("havells")!!.version)
    }

    @Test
    fun missingBackendRpc_returnsBackendNotReadyAndPreservesLocalCache() = runTest {
        logoStore.writeLogoBytes("anchor", v1Bytes)
        appHandler = {
            MockResponse().setResponseCode(404).setBody("""{"code":"PGRST202","message":"Could not find the function"}""")
        }
        val manager = CompanyLogoSyncManager(
            rpcClient = rpcClient,
            logoStore = logoStore,
            isAuthenticatedProvider = { true },
            isOwnerProvider = { false },
            verifyOwnerLive = { false }
        )
        val res = manager.syncLogos()
        assertEquals(CompanyLogoSyncResult.BackendNotReady, res)
        assertNotNull(logoStore.getEntry("anchor"))
    }

    @Test
    fun offlineFailure_preservesCachedLogoAndRecoversOnReconnect() = runTest {
        logoStore.writeRemoteLogoBytes("anchor", "anchor/v1.webp", 1, v1Sha, v1Bytes)
        val online = AtomicBoolean(false)

        appHandler = { request ->
            if (!online.get()) {
                MockResponse().setResponseCode(503).setBody("""{"message":"offline"}""")
            } else {
                when (request.path) {
                    "/rest/v1/rpc/list_active_company_logos" -> MockResponse().setResponseCode(200).setBody(
                        """[{"company_id":"anchor","logo_storage_key":"anchor/v2.webp","logo_version":2,"logo_sha256":"$v2Sha"}]"""
                    )
                    "/storage/v1/object/authenticated/company-logos/anchor/v2.webp" ->
                        MockResponse().setResponseCode(200).setBody(Buffer().write(v2Bytes))
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        val manager = CompanyLogoSyncManager(
            rpcClient = rpcClient,
            logoStore = logoStore,
            isAuthenticatedProvider = { true },
            isOwnerProvider = { false },
            verifyOwnerLive = { false }
        )

        val fail = manager.syncLogos()
        assertTrue(fail is CompanyLogoSyncResult.Failed)
        assertTrue(manager.needsReconnectSync)
        assertArrayEquals(v1Bytes, logoStore.getEntry("anchor")!!.file.readBytes())

        online.set(true)
        val ok = manager.syncLogos() as CompanyLogoSyncResult.Success
        assertEquals(1, ok.downloaded)
        assertFalse(manager.needsReconnectSync)
        assertArrayEquals(v2Bytes, logoStore.getEntry("anchor")!!.file.readBytes())
        assertEquals(2, logoStore.getEntry("anchor")!!.version)
    }

    @Test
    fun pendingV12LocalLogo_preservedWhenOwnerCheckIsTransientOrNonOwner() = runTest {
        File(logoDir, "anchor.webp").writeBytes(v1Bytes)
        val upgradedStore = CompanyLogoStore(logoDir)
        assertTrue(upgradedStore.getEntry("anchor")!!.isPendingLocalMigration)

        val uploadCount = AtomicInteger(0)
        appHandler = { request ->
            val path = request.path.orEmpty()
            when {
                path == "/rest/v1/rpc/list_active_company_logos" ->
                    MockResponse().setResponseCode(200).setBody("[]")
                path.startsWith("/storage/v1/object/company-logos/") -> {
                    uploadCount.incrementAndGet()
                    MockResponse().setResponseCode(200).setBody("{}")
                }
                else -> MockResponse().setResponseCode(404)
            }
        }

        val manager = CompanyLogoSyncManager(
            rpcClient = rpcClient,
            logoStore = upgradedStore,
            isAuthenticatedProvider = { true },
            isOwnerProvider = { true },
            verifyOwnerLive = { false }
        )

        // 1. Transient owner check error -> preserve local logo & mark reconnect needed
        isOwnerResponse.set("500")
        val r1 = manager.syncLogos() as CompanyLogoSyncResult.Success
        assertEquals(1, r1.failed)
        assertTrue(manager.needsReconnectSync)
        assertNotNull(upgradedStore.getEntry("anchor"))
        assertTrue(upgradedStore.getEntry("anchor")!!.isPendingLocalMigration)
        assertEquals(0, uploadCount.get())

        // 2. Non-owner check -> still preserve pending local logo and do not upload
        isOwnerResponse.set("false")
        val r2 = manager.syncLogos() as CompanyLogoSyncResult.Success
        assertEquals(0, r2.removed)
        assertNotNull(upgradedStore.getEntry("anchor"))
        assertTrue(upgradedStore.getEntry("anchor")!!.isPendingLocalMigration)
        assertEquals(0, uploadCount.get())
    }

    @Test
    fun ambiguousMigrationFailure_neverDeletesPublishedOrUnverifiedObject() = runTest {
        File(logoDir, "anchor.webp").writeBytes(v1Bytes)
        val upgradedStore = CompanyLogoStore(logoDir)
        isOwnerResponse.set("true")

        val uploadedKey = AtomicReference("")
        val deleteCalls = mutableListOf<String>()
        val adminListCalls = AtomicInteger(0)
        val scenario = AtomicReference("committed_on_server")

        appHandler = { request ->
            val path = request.path.orEmpty()
            when {
                path == "/rest/v1/rpc/list_active_company_logos" ->
                    MockResponse().setResponseCode(200).setBody("[]")
                path == "/rest/v1/rpc/admin_list_company_logos" -> {
                    val call = adminListCalls.incrementAndGet()
                    if (call == 1) {
                        MockResponse().setResponseCode(200).setBody("[]")
                    } else {
                        when (scenario.get()) {
                            "committed_on_server" -> MockResponse().setResponseCode(200).setBody(
                                """[{"company_id":"anchor","logo_storage_key":"${uploadedKey.get()}","logo_version":1,"logo_sha256":"$v1Sha"}]"""
                            )
                            "unreachable" -> MockResponse().setResponseCode(503).setBody("""{"message":"down"}""")
                            else -> MockResponse().setResponseCode(200).setBody("[]")
                        }
                    }
                }
                path.startsWith("/storage/v1/object/company-logos/anchor/") && request.method == "POST" -> {
                    uploadedKey.set(path.removePrefix("/storage/v1/object/company-logos/"))
                    MockResponse().setResponseCode(200).setBody("{}")
                }
                path.startsWith("/storage/v1/object/company-logos/") && request.method == "DELETE" -> {
                    deleteCalls.add(path)
                    MockResponse().setResponseCode(200).setBody("{}")
                }
                path == "/rest/v1/rpc/admin_set_company_logo" ->
                    MockResponse().setResponseCode(502).setBody("""{"message":"bad gateway"}""")
                else -> MockResponse().setResponseCode(404)
            }
        }

        val manager = CompanyLogoSyncManager(
            rpcClient = rpcClient,
            logoStore = upgradedStore,
            isAuthenticatedProvider = { true },
            isOwnerProvider = { true },
            verifyOwnerLive = { true }
        )

        // Scenario 1: Server actually committed despite 502 -> must NOT delete & marks migrated!
        val r1 = manager.syncLogos() as CompanyLogoSyncResult.Success
        assertEquals(1, r1.migrated)
        assertTrue(deleteCalls.isEmpty())
        assertFalse(upgradedStore.getEntry("anchor")!!.isPendingLocalMigration)
        assertEquals(1, upgradedStore.getEntry("anchor")!!.version)

        // Scenario 2: Reconcile unreachable (503) -> must NOT delete uploaded object!
        File(logoDir, "anchor.webp").writeBytes(v1Bytes)
        File(logoDir, "metadata.json").delete()
        upgradedStore.refresh()
        adminListCalls.set(0)
        deleteCalls.clear()
        scenario.set("unreachable")
        val r2 = manager.syncLogos() as CompanyLogoSyncResult.Success
        assertEquals(1, r2.failed)
        assertTrue(deleteCalls.isEmpty())
        assertTrue(upgradedStore.getEntry("anchor")!!.isPendingLocalMigration)

        // Scenario 3: Server conclusively unpublished -> orphan IS deleted cleanly.
        adminListCalls.set(0)
        deleteCalls.clear()
        scenario.set("unpublished")
        val r3 = manager.syncLogos() as CompanyLogoSyncResult.Success
        assertEquals(1, r3.failed)
        assertEquals(1, deleteCalls.size)
        assertTrue(deleteCalls.first().endsWith(uploadedKey.get()))
        assertTrue(upgradedStore.getEntry("anchor")!!.isPendingLocalMigration)
    }

    @Test
    fun concurrentSync_skipsWhenRemoveOrUploadHoldsSharedMutex() = runTest {
        logoStore.writeRemoteLogoBytes("anchor", "anchor/v1.webp", 1, v1Sha, v1Bytes)
        val enteredRemove = java.util.concurrent.CountDownLatch(1)
        val allowRemoveFinish = java.util.concurrent.CountDownLatch(1)

        appHandler = { request ->
            when (request.path) {
                "/rest/v1/rpc/admin_list_company_logos" -> {
                    enteredRemove.countDown()
                    allowRemoveFinish.await(3, java.util.concurrent.TimeUnit.SECONDS)
                    MockResponse().setResponseCode(200).setBody(
                        """[{"company_id":"anchor","logo_storage_key":"anchor/v1.webp","logo_version":1,"logo_sha256":"$v1Sha"}]"""
                    )
                }
                "/rest/v1/rpc/admin_remove_company_logo" ->
                    MockResponse().setResponseCode(200).setBody(
                        """{"company_id":"anchor","removed":true,"logo_version":2,"removed_storage_key":"anchor/v1.webp"}"""
                    )
                "/storage/v1/object/company-logos/anchor/v1.webp" ->
                    MockResponse().setResponseCode(200).setBody("{}")
                else -> MockResponse().setResponseCode(404)
            }
        }

        val manager = CompanyLogoSyncManager(
            rpcClient = rpcClient,
            logoStore = logoStore,
            isAuthenticatedProvider = { true },
            isOwnerProvider = { true },
            verifyOwnerLive = { true }
        )

        val removeResult = async(kotlinx.coroutines.Dispatchers.IO) {
            manager.removeCompanyLogo("anchor")
        }
        assertTrue(enteredRemove.await(3, java.util.concurrent.TimeUnit.SECONDS))
        // While remove holds operationMutex, syncLogos returns AlreadyRunning immediately.
        assertEquals(CompanyLogoSyncResult.AlreadyRunning, manager.syncLogos())
        allowRemoveFinish.countDown()
        removeResult.await()
        assertNull(logoStore.getEntry("anchor"))
    }

    @Test(expected = SupabaseAccessDeniedException::class)
    fun regularUser_cannotRemoveCompanyLogo() = runTest {
        val manager = CompanyLogoSyncManager(
            rpcClient = rpcClient,
            logoStore = logoStore,
            isAuthenticatedProvider = { true },
            isOwnerProvider = { false },
            verifyOwnerLive = { false }
        )
        manager.removeCompanyLogo("anchor")
    }
}
