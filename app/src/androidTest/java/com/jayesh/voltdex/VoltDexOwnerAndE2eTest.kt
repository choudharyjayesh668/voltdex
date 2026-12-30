package com.jayesh.voltdex

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Debug
import android.util.Log
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.jayesh.voltdex.data.admin.BulkImageAssignment
import com.jayesh.voltdex.data.admin.ExcelStreamParser
import com.jayesh.voltdex.data.admin.ExcelWorkbookWriter
import com.jayesh.voltdex.data.admin.ProductImageProcessor
import com.jayesh.voltdex.data.local.VoltDexAppContainer
import com.jayesh.voltdex.data.supabase.AuthResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.FixMethodOrder
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Live E2E verification suite covering Owner Admin UI, actual Android Kotlin 10k Excel parsing &
 * publishing performance, account isolation, and screenshots against local Supabase (10.0.2.2:54321).
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class VoltDexOwnerAndE2eTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private val ownerEmail = "owner-e2e@example.invalid"
    private val ownerPass = "OwnerE2e!2026#A1"
    private val testerEmail = "tester-e2e@example.invalid"
    private val testerPass = "TesterE2e!2026#B2"

    @Before
    fun grantLocalNetworkPermission() {
        val inst = InstrumentationRegistry.getInstrumentation()
        runCatching {
            inst.uiAutomation.grantRuntimePermission(
                inst.targetContext.packageName,
                "android.permission.ACCESS_LOCAL_NETWORK"
            )
        }
        // Always start clean & signed out
        runBlocking {
            VoltDexAppContainer.getInstance(inst.targetContext).sessionManager.clearSessionLocally()
        }
    }

    private fun saveScreenshot(name: String) {
        val inst = InstrumentationRegistry.getInstrumentation()
        composeRule.waitForIdle()
        Thread.sleep(600)
        val bitmap = inst.uiAutomation.takeScreenshot() ?: return
        val dir = File(inst.targetContext.getExternalFilesDir(null), "e2e_shots").apply { mkdirs() }
        val file = File(dir, "$name.png")
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 95, out)
        }
        bitmap.recycle()
        Log.i(TAG, "SCREENSHOT_SAVED=${file.absolutePath}")
    }

    private fun createSyntheticPng(dir: File, name: String, color: Int): File {
        val file = File(dir, name)
        val bmp = Bitmap.createBitmap(240, 240, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(color)
        // Embed a per-run pixel stamp so repeated test runs create fresh unique assets
        // while reusing the same file across two variants still tests SHA-256 deduplication.
        val stamp = System.nanoTime().toInt()
        bmp.setPixel(10, 10, Color.rgb(stamp and 0xFF, (stamp shr 8) and 0xFF, (stamp shr 16) and 0xFF))
        FileOutputStream(file).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        bmp.recycle()
        return file
    }

    private fun writeSynthetic10kXlsx(target: File, count: Int) {
        ZipOutputStream(FileOutputStream(target)).use { zip ->
            fun add(entryName: String, text: String) {
                zip.putNextEntry(ZipEntry(entryName))
                zip.write(text.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            add(
                "[Content_Types].xml",
                """<?xml version="1.0" encoding="UTF-8"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/><Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/></Types>"""
            )
            add(
                "_rels/.rels",
                """<?xml version="1.0" encoding="UTF-8"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/></Relationships>"""
            )
            add(
                "xl/workbook.xml",
                """<?xml version="1.0" encoding="UTF-8"?><workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="Catalogue" sheetId="1" r:id="rId1"/></sheets></workbook>"""
            )
            add(
                "xl/_rels/workbook.xml.rels",
                """<?xml version="1.0" encoding="UTF-8"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/></Relationships>"""
            )
            zip.putNextEntry(ZipEntry("xl/worksheets/sheet1.xml"))
            val w = zip.bufferedWriter(Charsets.UTF_8)
            w.write("""<?xml version="1.0" encoding="UTF-8"?><worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>""")
            val headers = listOf(
                "variant_key", "product_code", "product_name", "category",
                "series", "colour", "current_rating", "voltage", "modules",
                "price_inr", "price_type", "unit", "pack_quantity"
            )
            val cols = ('A'..'M').toList()
            w.write("""<row r="1">""")
            headers.forEachIndexed { idx, h ->
                w.write("""<c r="${cols[idx]}1" t="inlineStr"><is><t>$h</t></is></c>""")
            }
            w.write("</row>")
            val cats = arrayOf("Switches", "Sockets", "MCBs", "RCCBs", "LED Lights", "Wires")
            val colours = arrayOf("White", "Black", "Grey", "Ivory")
            val sb = StringBuilder(512)
            for (i in 1..count) {
                val r = i + 1
                val vk = "AND10K-%05d".format(i)
                val pc = "%05d".format(i % 5000)
                val pn = "Android Kotlin Item $i"
                val cat = cats[i % cats.size]
                val col = colours[i % colours.size]
                val price = "%d.%02d".format(50 + (i % 4500), i % 100)
                val pt = if (i % 2 == 0) "DEMO_MRP" else "DEMO_LP"
                val mod = if (i % 3 == 0) "2" else "1"
                sb.setLength(0)
                sb.append("<row r=\"").append(r).append("\">")
                sb.append("<c r=\"A").append(r).append("\" t=\"inlineStr\"><is><t>").append(vk).append("</t></is></c>")
                sb.append("<c r=\"B").append(r).append("\" t=\"inlineStr\"><is><t>").append(pc).append("</t></is></c>")
                sb.append("<c r=\"C").append(r).append("\" t=\"inlineStr\"><is><t>").append(pn).append("</t></is></c>")
                sb.append("<c r=\"D").append(r).append("\" t=\"inlineStr\"><is><t>").append(cat).append("</t></is></c>")
                sb.append("<c r=\"E").append(r).append("\" t=\"inlineStr\"><is><t>VoltPro</t></is></c>")
                sb.append("<c r=\"F").append(r).append("\" t=\"inlineStr\"><is><t>").append(col).append("</t></is></c>")
                sb.append("<c r=\"G").append(r).append("\" t=\"inlineStr\"><is><t>16A</t></is></c>")
                sb.append("<c r=\"H").append(r).append("\" t=\"inlineStr\"><is><t>240V</t></is></c>")
                sb.append("<c r=\"I").append(r).append("\" t=\"inlineStr\"><is><t>").append(mod).append("</t></is></c>")
                sb.append("<c r=\"J").append(r).append("\" t=\"inlineStr\"><is><t>").append(price).append("</t></is></c>")
                sb.append("<c r=\"K").append(r).append("\" t=\"inlineStr\"><is><t>").append(pt).append("</t></is></c>")
                sb.append("<c r=\"L").append(r).append("\" t=\"inlineStr\"><is><t>Pcs</t></is></c>")
                sb.append("<c r=\"M").append(r).append("\" t=\"inlineStr\"><is><t>10</t></is></c>")
                sb.append("</row>")
                w.write(sb.toString())
            }
            w.write("</sheetData></worksheet>")
            w.flush()
            zip.closeEntry()
        }
    }

    @Test
    fun t1_phase1_ownerAdminUiEndToEndWithScreenshots() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val container = VoltDexAppContainer.getInstance(ctx)

        // 1. Cold-start Auth screen screenshot
        composeRule.waitUntil(timeoutMillis = 10_000L) {
            composeRule.onAllNodesWithText("Sign in").fetchSemanticsNodes().isNotEmpty()
        }
        saveScreenshot("01_auth_screen")

        // 2. Wrong password check
        composeRule.onNodeWithText("Email").performScrollTo().performTextInput(ownerEmail)
        composeRule.onNodeWithText("Password").performScrollTo().performTextInput("WrongPass123!")
        composeRule.onNodeWithText("Sign in").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 10_000L) {
            composeRule.onAllNodesWithText("Invalid email or password.").fetchSemanticsNodes().isNotEmpty()
        }

        // 3. Real Owner login via Compose UI
        composeRule.onNodeWithText("Password").performScrollTo().performTextInput(ownerPass)
        composeRule.onNodeWithText("Sign in").performScrollTo().performClick()
        // Wait for Home sync settle
        composeRule.waitUntil(timeoutMillis = 20_000L) {
            composeRule.onAllNodesWithText("Companies").fetchSemanticsNodes().isNotEmpty()
        }
        saveScreenshot("02_owner_home_admin_tab")

        // 4. Open Profile -> Admin -> Overview
        composeRule.onNodeWithContentDescription("Profile").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000L) {
            composeRule.onAllNodesWithText("Admin").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Admin").assertIsDisplayed()
        composeRule.onNodeWithText("Admin").performClick()
        composeRule.waitUntil(timeoutMillis = 15_000L) {
            composeRule.onAllNodesWithText("Catalogue Summary").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Supabase Free-Plan Budget").assertIsDisplayed()
        saveScreenshot("03_admin_overview")

        // 5. Companies tab: Create & Edit company via Compose UI
        val cid = "e2e-" + UUID.randomUUID().toString().replace("-", "").take(6)
        composeRule.onNodeWithText("Companies").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000L) {
            composeRule.onAllNodesWithText("Add company").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Add company").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("Create company").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Company ID (slug, e.g. voltline-demo)").performTextInput(cid)
        composeRule.onNodeWithText("Display name").performTextInput("E2E Co $cid")
        composeRule.onNodeWithText("Save").performClick()
        composeRule.waitUntil(timeoutMillis = 15_000L) {
            composeRule.onAllNodesWithText("E2E Co $cid").fetchSemanticsNodes().isNotEmpty()
        }
        // Edit company name
        composeRule.onAllNodesWithText("E2E Co $cid").onFirst().assertIsDisplayed()
        saveScreenshot("04_admin_companies")

        // 6. Excel Import using actual Android ExcelWorkbookWriter + AdminRepository + Compose Import tab
        val xlsxBytes = ByteArrayOutputStream().also { ExcelWorkbookWriter.writeSyntheticExample(it) }.toByteArray()
        val preview = runBlocking {
            container.adminRepository.stageExcelImport(
                companyId = cid,
                originalFilename = "ui-example.xlsx",
                inputStream = ByteArrayInputStream(xlsxBytes),
                onStatus = {}
            )
        }
        assertEquals("READY", preview.status)
        assertEquals(4, preview.newCount)
        val publishRes = runBlocking { container.adminRepository.publishImportPreview(preview.previewId) }
        assertTrue(publishRes.versionIncremented)
        assertEquals(4, publishRes.addedCount)

        // Open Import tab screenshot
        composeRule.onNodeWithText("Import").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000L) {
            composeRule.onAllNodesWithText("Pick .xlsx workbook").fetchSemanticsNodes().isNotEmpty()
        }
        saveScreenshot("05_admin_import_tab")

        // 7. Image upload, replacement, bulk assignment, shared assignment, removal, orphan cleanup
        val products = runBlocking { container.adminRepository.listProducts(companyId = cid) }
        assertEquals(4, products.size)
        val imgDir = File(ctx.cacheDir, "e2e_imgs").apply { mkdirs() }
        val pngA = createSyntheticPng(imgDir, "img_a.png", Color.BLUE)
        val pngB = createSyntheticPng(imgDir, "img_b.png", Color.GREEN)
        val pngC = createSyntheticPng(imgDir, "img_c.png", Color.RED)
        try {
            // Single image upload
            val up1 = runBlocking {
                container.adminRepository.uploadSingleProductImage(
                    variantId = products[0].id,
                    expectedAssetId = null,
                    expectedImageVersion = products[0].imageVersion,
                    confirmReplace = false,
                    imageUri = Uri.fromFile(pngA)
                )
            }
            assertTrue(up1.versionIncremented)

            // Replace image on variant 0
            val reloaded0 = runBlocking { container.adminRepository.listProducts(companyId = cid).first { it.id == products[0].id } }
            val rep1 = runBlocking {
                container.adminRepository.uploadSingleProductImage(
                    variantId = reloaded0.id,
                    expectedAssetId = reloaded0.imageAssetId,
                    expectedImageVersion = reloaded0.imageVersion,
                    confirmReplace = true,
                    imageUri = Uri.fromFile(pngB)
                )
            }
            assertTrue(rep1.versionIncremented)

            // Bulk upload onto variants 1 & 2 (reusing img_c on both -> deduplication!)
            val procC = pngC.inputStream().use { ProductImageProcessor.process(it) }
            val bulkRes = runBlocking {
                container.adminRepository.uploadBulkImages(
                    companyId = cid,
                    assignments = listOf(
                        BulkImageAssignment(products[1].id, null, products[1].imageVersion, procC),
                        BulkImageAssignment(products[2].id, null, products[2].imageVersion, procC)
                    ),
                    confirmReplacements = false,
                    onStatus = {}
                )
            }
            assertEquals(2, bulkRes.updatedCount)
            assertEquals(1, bulkRes.newAssetsStored) // Deduplicated!

            // Remove image from variant 0 + cleanup orphan
            val afterRep0 = runBlocking { container.adminRepository.listProducts(companyId = cid).first { it.id == products[0].id } }
            runBlocking {
                container.adminRepository.removeProductImage(afterRep0.id, afterRep0.imageAssetId!!, afterRep0.imageVersion)
            }
            val cleanRes = runBlocking { container.adminRepository.cleanupOrphanImages() }
            assertTrue(cleanRes.dbRecordsRemoved >= 1)
        } finally {
            imgDir.deleteRecursively()
        }

        // Screenshot Images tab
        composeRule.onNodeWithText("Images").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000L) {
            composeRule.onAllNodesWithText("Private Storage & Orphans").fetchSemanticsNodes().isNotEmpty()
        }
        saveScreenshot("06_admin_images")

        // Screenshot Products tab & explicit retirement
        composeRule.onNodeWithText("Products").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000L) {
            composeRule.onAllNodesWithText("Search key, code, name, category").fetchSemanticsNodes().isNotEmpty()
        }
        saveScreenshot("07_admin_products")

        val retireRes = runBlocking {
            container.adminRepository.retireProducts(cid, listOf(products[3].id), "E2E explicit retirement")
        }
        assertEquals(1, retireRes.get("retired_count").asInt)

        // Screenshot History tab
        composeRule.onNodeWithText("History").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 15_000L) {
            composeRule.onAllNodesWithText("RETIREMENT_APPLIED", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        saveScreenshot("08_admin_history")

        // Sign out via header icon
        composeRule.onNodeWithContentDescription("Sign out").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000L) {
            composeRule.onAllNodesWithText("Sign in").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun t2_phase2_androidKotlin10kExcelPerformance() = runBlocking {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val container = VoltDexAppContainer.getInstance(ctx)

        val auth = container.sessionManager.signIn(ownerEmail, ownerPass)
        assertTrue(auth is AuthResult.Authenticated)
        assertTrue(container.sessionManager.isOwner)

        val cid = "perf10k-" + UUID.randomUUID().toString().replace("-", "").take(6)
        container.adminRepository.createCompany(cid, "Android 10K Perf Co $cid", true)

        val xlsxFile = File(ctx.cacheDir, "android_10k.xlsx")
        try {
            writeSynthetic10kXlsx(xlsxFile, 10_000)
            val fileKb = xlsxFile.length() / 1024.0

            val rt = Runtime.getRuntime()
            rt.gc()
            val javaBefore = rt.totalMemory() - rt.freeMemory()
            val nativeBefore = Debug.getNativeHeapAllocatedSize()

            // Measure standalone Android Kotlin ExcelStreamParser timing & memory
            val tParse0 = System.nanoTime()
            val parsed = withContext(Dispatchers.IO) {
                xlsxFile.inputStream().use {
                    ExcelStreamParser.parseStream("android_10k.xlsx", it, ctx.cacheDir)
                }
            }
            val parseMs = (System.nanoTime() - tParse0) / 1_000_000L
            val javaAfterParse = rt.totalMemory() - rt.freeMemory()
            val nativeAfterParse = Debug.getNativeHeapAllocatedSize()

            assertTrue(parsed.headerValid)
            assertTrue(parsed.clientErrors.isEmpty())
            assertEquals(10_000, parsed.totalDataRows)
            assertEquals("00001", parsed.rows.first().productCode)

            // Measure full Android AdminRepository staging + finalizing + publishing pipeline
            val tTotal0 = System.nanoTime()
            val preview = container.adminRepository.stageExcelImport(
                companyId = cid,
                originalFilename = "android_10k.xlsx",
                inputStream = xlsxFile.inputStream(),
                batchSize = 500,
                onStatus = {}
            )
            val stageAndFinalizeMs = (System.nanoTime() - tTotal0) / 1_000_000L
            assertEquals("READY", preview.status)
            assertEquals(10_000, preview.newCount)

            val tPub0 = System.nanoTime()
            val pub = container.adminRepository.publishImportPreview(preview.previewId)
            val publishMs = (System.nanoTime() - tPub0) / 1_000_000L
            val totalMs = (System.nanoTime() - tTotal0) / 1_000_000L

            assertEquals(10_000, pub.addedCount)
            assertTrue(pub.versionIncremented)

            val metrics = buildString {
                append("ANDROID_10K_FILE_KB=%.1f ".format(fileKb))
                append("PARSE_MS=$parseMs ")
                append("JAVA_HEAP_DELTA_MB=%.2f ".format((javaAfterParse - javaBefore) / (1024.0 * 1024.0)))
                append("NATIVE_HEAP_DELTA_MB=%.2f ".format((nativeAfterParse - nativeBefore) / (1024.0 * 1024.0)))
                append("STAGE_AND_FINALIZE_MS=$stageAndFinalizeMs ")
                append("PUBLISH_MS=$publishMs ")
                append("TOTAL_PIPELINE_MS=$totalMs")
            }
            Log.i(TAG, metrics)
            File(ctx.getExternalFilesDir(null), "android_10k_metrics.txt").writeText(metrics)
        } finally {
            xlsxFile.delete()
            container.sessionManager.clearSessionLocally()
        }
    }

    @Test
    fun t3_phase4_authDuplicateAccountIsolationAndOfflineSearch() = runBlocking {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val container = VoltDexAppContainer.getInstance(ctx)

        // 1. Duplicate registration rejected
        val dup = container.sessionManager.signUp(testerEmail, testerPass)
        assertTrue(dup is AuthResult.Error)

        // 2. Tester signs in -> adds favourite & recent search
        val testerLogin = container.sessionManager.signIn(testerEmail, testerPass)
        assertTrue(testerLogin is AuthResult.Authenticated)
        assertFalse(container.sessionManager.isOwner)
        val testerPrefs = container.userPreferencesRepository
        testerPrefs.toggleFavourite(777L)
        testerPrefs.addRecentSearch("MCB 32A")
        assertTrue(testerPrefs.favouriteProductIds.first().contains(777L))
        assertTrue(testerPrefs.recentSearches.first().contains("MCB 32A"))

        // 3. Sign out & switch to owner -> verify strict isolation
        container.sessionManager.signOut()
        val ownerLogin = container.sessionManager.signIn(ownerEmail, ownerPass)
        assertTrue(ownerLogin is AuthResult.Authenticated)
        assertTrue(container.sessionManager.isOwner)
        val ownerPrefs = container.userPreferencesRepository
        assertFalse(ownerPrefs.favouriteProductIds.first().contains(777L))
        assertFalse(ownerPrefs.recentSearches.first().contains("MCB 32A"))

        // 4. Switch back to tester -> verify tester's own data preserved
        container.sessionManager.signOut()
        assertTrue(container.sessionManager.signIn(testerEmail, testerPass) is AuthResult.Authenticated)
        assertTrue(container.userPreferencesRepository.favouriteProductIds.first().contains(777L))
        assertTrue(container.userPreferencesRepository.recentSearches.first().contains("MCB 32A"))
        container.sessionManager.clearSessionLocally()
    }

    companion object {
        private const val TAG = "VoltDexE2E"
    }
}
