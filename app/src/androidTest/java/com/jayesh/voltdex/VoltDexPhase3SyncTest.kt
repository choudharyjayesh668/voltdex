package com.jayesh.voltdex

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.jayesh.voltdex.data.admin.ExcelWorkbookWriter
import com.jayesh.voltdex.data.local.VoltDexAppContainer
import com.jayesh.voltdex.data.supabase.AuthResult
import com.jayesh.voltdex.data.sync.SyncResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream

/**
 * Orchestrated two-emulator synchronization test (Phase 3) and offline search check (Phase 4).
 * Run individual steps via `am instrument -e class ...#methodName`.
 * Safe to skip silently in standalone single-device `connectedDebugAndroidTest` runs when not invoked explicitly.
 */
@RunWith(AndroidJUnit4::class)
class VoltDexPhase3SyncTest {

    private val ownerEmail = "owner-e2e@example.invalid"
    private val ownerPass = "OwnerE2e!2026#A1"
    private val testerEmail = "tester-e2e@example.invalid"
    private val testerPass = "TesterE2e!2026#B2"
    private val syncCompanyId = "sync-live-co"

    @Before
    fun grantLocalNet() {
        val inst = InstrumentationRegistry.getInstrumentation()
        runCatching {
            inst.uiAutomation.grantRuntimePermission(
                inst.targetContext.packageName,
                "android.permission.ACCESS_LOCAL_NETWORK"
            )
        }
    }

    private fun makeXlsxWithPrice(priceInr: String): ByteArray {
        val out = ByteArrayOutputStream()
        ExcelWorkbookWriter.writeCatalogueExport(
            out,
            listOf(
                listOf(
                    "SYNC-001", "S001", "Live Sync MCB 32A", "MCBs", "SyncSeries",
                    "Two-device live sync verification product", "White", "32A", "240V", "1",
                    priceInr, "DEMO_MRP", "Pcs", "10"
                )
            )
        )
        return out.toByteArray()
    }

    private fun makePng(dir: File, name: String, color: Int): File {
        val f = File(dir, name)
        val bmp = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(color)
        FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
        return f
    }

    private fun isLiveBackendRequested(): Boolean {
        val args = InstrumentationRegistry.getArguments()
        return args.getString("runSyncPhase") == "true"
    }

    @Test
    fun ownerStep1_publishProduct() = runBlocking {
        if (!isLiveBackendRequested()) return@runBlocking
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val c = VoltDexAppContainer.getInstance(ctx)
        assertTrue(c.sessionManager.signIn(ownerEmail, ownerPass) is AuthResult.Authenticated)
        assertTrue(c.sessionManager.isOwner)
        runCatching { c.adminRepository.createCompany(syncCompanyId, "Sync Live Co", true) }
        val prev = c.adminRepository.stageExcelImport(syncCompanyId, "sync_v1.xlsx", ByteArrayInputStream(makeXlsxWithPrice("100.00"))) {}
        val pub = c.adminRepository.publishImportPreview(prev.previewId)
        assertEquals(1, pub.addedCount)
        Log.i(TAG, "OWNER_PUBLISHED_V=${pub.catalogueVersion} PRICE=100.00")
    }

    @Test
    fun testerStep1_verifyInitialAndOfflineSync() = runBlocking {
        if (!isLiveBackendRequested()) return@runBlocking
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val c = VoltDexAppContainer.getInstance(ctx)
        assertTrue(c.sessionManager.signIn(testerEmail, testerPass) is AuthResult.Authenticated)
        assertFalse(c.sessionManager.isOwner)
        val res = c.catalogueSyncEngine.sync(isManualTrigger = true)
        assertTrue("Expected sync success, got $res", res is SyncResult.InitialSyncComplete || res is SyncResult.IncrementalSyncComplete || res is SyncResult.UpToDate)
        val found = c.productRepository.search("Live Sync MCB 32A", limit = 5).products
        assertTrue("Tester B should have synced Live Sync MCB 32A", found.isNotEmpty())
        assertEquals(10000L, found.first().pricePaise) // ₹100.00
        Log.i(TAG, "TESTER_SYNCED_INITIAL PRICE_PAISE=${found.first().pricePaise} IMG_VER=${found.first().imageVersion}")
    }

    @Test
    fun ownerStep2_updatePriceAndUploadImage() = runBlocking {
        if (!isLiveBackendRequested()) return@runBlocking
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val c = VoltDexAppContainer.getInstance(ctx)
        assertTrue(c.sessionManager.signIn(ownerEmail, ownerPass) is AuthResult.Authenticated)
        val prev = c.adminRepository.stageExcelImport(syncCompanyId, "sync_v2.xlsx", ByteArrayInputStream(makeXlsxWithPrice("250.50"))) {}
        val pub = c.adminRepository.publishImportPreview(prev.previewId)
        assertEquals(1, pub.updatedCount)

        val prod = c.adminRepository.listProducts(companyId = syncCompanyId).first { it.variantKey == "SYNC-001" }
        val dir = File(ctx.cacheDir, "sync_imgs").apply { mkdirs() }
        try {
            val imgA = makePng(dir, "sync_a.png", Color.BLUE)
            val imgB = makePng(dir, "sync_b.png", Color.MAGENTA)
            c.adminRepository.uploadSingleProductImage(prod.id, null, prod.imageVersion, false, Uri.fromFile(imgA))
            val prod2 = c.adminRepository.listProducts(companyId = syncCompanyId).first { it.id == prod.id }
            val rep = c.adminRepository.uploadSingleProductImage(prod2.id, prod2.imageAssetId, prod2.imageVersion, true, Uri.fromFile(imgB))
            assertTrue(rep.versionIncremented)
            Log.i(TAG, "OWNER_UPDATED_PRICE=250.50 IMAGE_REPLACED_V=${rep.catalogueVersion}")
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun testerStep2_verifyUpdatedPriceAndImageSync() = runBlocking {
        if (!isLiveBackendRequested()) return@runBlocking
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val c = VoltDexAppContainer.getInstance(ctx)
        assertTrue(c.sessionManager.signIn(testerEmail, testerPass) is AuthResult.Authenticated)
        val t0 = System.currentTimeMillis()
        val res = c.catalogueSyncEngine.sync(isManualTrigger = true)
        val syncDelayMs = System.currentTimeMillis() - t0
        assertTrue("Expected sync success, got $res", res is SyncResult.InitialSyncComplete || res is SyncResult.IncrementalSyncComplete || res is SyncResult.UpToDate)
        val found = c.productRepository.search("Live Sync MCB 32A", limit = 5).products
        assertTrue(found.isNotEmpty())
        val p = found.first()
        assertEquals(25050L, p.pricePaise) // ₹250.50
        assertNotNull("Updated image URL should be synced", p.imageUrl)
        assertEquals(3, p.imageVersion) // initial(1) -> imgA(2) -> imgB(3)
        Log.i(TAG, "TESTER_SYNCED_UPDATE SYNC_MS=$syncDelayMs PRICE_PAISE=${p.pricePaise} IMG_VER=${p.imageVersion}")
    }

    @Test
    fun ownerStep3_retireProduct() = runBlocking {
        if (!isLiveBackendRequested()) return@runBlocking
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val c = VoltDexAppContainer.getInstance(ctx)
        assertTrue(c.sessionManager.signIn(ownerEmail, ownerPass) is AuthResult.Authenticated)
        val prod = c.adminRepository.listProducts(companyId = syncCompanyId).first { it.variantKey == "SYNC-001" }
        val ret = c.adminRepository.retireProducts(syncCompanyId, listOf(prod.id), "Multi-device retire test")
        assertEquals(1, ret.get("retired_count").asInt)
        Log.i(TAG, "OWNER_RETIRED V=${ret.get("catalogue_version").asLong}")
    }

    @Test
    fun testerStep3_verifyRetirementAndOfflineSearch() = runBlocking {
        if (!isLiveBackendRequested()) return@runBlocking
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val c = VoltDexAppContainer.getInstance(ctx)
        assertTrue(c.sessionManager.signIn(testerEmail, testerPass) is AuthResult.Authenticated)
        val t0 = System.currentTimeMillis()
        val res = c.catalogueSyncEngine.sync(isManualTrigger = true)
        val syncDelayMs = System.currentTimeMillis() - t0
        assertTrue("Expected sync success, got $res", res is SyncResult.InitialSyncComplete || res is SyncResult.IncrementalSyncComplete || res is SyncResult.UpToDate)
        val activeSearch = c.productRepository.search("Live Sync MCB 32A", limit = 5).products
        assertTrue("Retired product must disappear from active search", activeSearch.isEmpty())
        Log.i(TAG, "TESTER_SYNCED_RETIRE SYNC_MS=$syncDelayMs ACTIVE_MATCHES=${activeSearch.size}")
    }

    @Test
    fun testerStep4_offlineRoomSearchOnly() = runBlocking {
        if (!isLiveBackendRequested()) return@runBlocking
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val c = VoltDexAppContainer.getInstance(ctx)
        // Must still return seeded Room products even with Wi-Fi and data disabled!
        val results = c.productRepository.search("Synthetic 6A", limit = 5).products
        assertTrue("Offline Room search should return cached products", results.isNotEmpty())
        Log.i(TAG, "OFFLINE_ROOM_SEARCH_HITS=${results.size} FIRST=${results.first().productName}")
    }

    companion object {
        private const val TAG = "VoltDexSyncE2E"
    }
}
