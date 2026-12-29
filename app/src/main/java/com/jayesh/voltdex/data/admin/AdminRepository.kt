package com.jayesh.voltdex.data.admin

import android.content.Context
import android.net.Uri
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.reflect.TypeToken
import com.jayesh.voltdex.data.supabase.SupabaseAccessDeniedException
import com.jayesh.voltdex.data.supabase.SupabaseHttpFactory
import com.jayesh.voltdex.data.supabase.SupabaseRpcClient
import com.jayesh.voltdex.data.supabase.SupabaseSessionManager
import com.jayesh.voltdex.utils.ProductImageResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID

/**
 * Owner-only repository bridging the native Android Admin UI to Supabase RPCs and private Storage.
 * Rechecks ownership live via `verifyOwnerLive()` before privileged mutations.
 */
class AdminRepository(
    private val appContext: Context,
    private val rpcClient: SupabaseRpcClient,
    private val sessionManager: SupabaseSessionManager,
    private val gson: Gson = SupabaseHttpFactory.createGson(),
    private val onCatalogueMutated: (() -> Unit)? = null
) {
    private suspend fun ensureOwnerLive() {
        val ok = sessionManager.verifyOwnerLive()
        if (!ok) {
            throw SupabaseAccessDeniedException("Owner permission could not be verified.")
        }
    }

    suspend fun getDashboardSummary(): AdminDashboardSummary {
        ensureOwnerLive()
        val raw = rpcClient.callRpcJson("admin_get_dashboard_summary")
        return gson.fromJson(raw, AdminDashboardSummary::class.java)
    }

    suspend fun listCompanies(): List<AdminCompanySummary> {
        ensureOwnerLive()
        val type = object : TypeToken<List<AdminCompanySummary>>() {}.type
        return rpcClient.callRpc("admin_list_companies", JsonObject(), type)
    }

    suspend fun createCompany(id: String, displayName: String, active: Boolean = true) {
        ensureOwnerLive()
        val params = JsonObject().apply {
            addProperty("p_id", id.trim().lowercase())
            addProperty("p_display_name", displayName.trim())
            addProperty("p_active", active)
        }
        rpcClient.callRpcJson("admin_create_company", params)
        onCatalogueMutated?.invoke()
    }

    suspend fun updateCompany(id: String, displayName: String, active: Boolean) {
        ensureOwnerLive()
        val params = JsonObject().apply {
            addProperty("p_id", id)
            addProperty("p_display_name", displayName.trim())
            addProperty("p_active", active)
        }
        rpcClient.callRpcJson("admin_update_company", params)
        onCatalogueMutated?.invoke()
    }

    suspend fun listProducts(
        companyId: String? = null,
        search: String? = null,
        hasImage: Boolean? = null,
        activeOnly: Boolean = true,
        limit: Int = 40,
        offset: Int = 0
    ): List<AdminProductItem> {
        ensureOwnerLive()
        val params = JsonObject().apply {
            if (!companyId.isNullOrBlank()) addProperty("p_company_id", companyId)
            if (!search.isNullOrBlank()) addProperty("p_search", search.trim())
            if (hasImage != null) addProperty("p_has_image", hasImage)
            addProperty("p_active_only", activeOnly)
            addProperty("p_limit", limit.coerceIn(1, 100))
            addProperty("p_offset", offset.coerceAtLeast(0))
        }
        val type = object : TypeToken<List<AdminProductItem>>() {}.type
        return rpcClient.callRpc("admin_list_products", params, type)
    }

    suspend fun getProductDetail(variantId: String): AdminProductDetail {
        ensureOwnerLive()
        val params = JsonObject().apply { addProperty("p_variant_id", variantId) }
        val raw = rpcClient.callRpcJson("admin_get_product_detail", params)
        return gson.fromJson(raw, AdminProductDetail::class.java)
    }

    suspend fun listImportHistory(companyId: String? = null, limit: Int = 40, offset: Int = 0): List<AdminImportHistoryItem> {
        ensureOwnerLive()
        val params = JsonObject().apply {
            if (!companyId.isNullOrBlank()) addProperty("p_company_id", companyId)
            addProperty("p_limit", limit.coerceIn(1, 100))
            addProperty("p_offset", offset.coerceAtLeast(0))
        }
        val type = object : TypeToken<List<AdminImportHistoryItem>>() {}.type
        return rpcClient.callRpc("admin_list_import_history", params, type)
    }

    suspend fun retireProducts(companyId: String, variantIds: List<String>, reason: String): JsonObject {
        ensureOwnerLive()
        val idsArray = JsonArray().apply { variantIds.forEach { add(it) } }
        val params = JsonObject().apply {
            addProperty("p_company_id", companyId)
            add("p_variant_ids", idsArray)
            addProperty("p_reason", reason.trim())
        }
        val raw = rpcClient.callRpcJson("admin_retire_products", params)
        onCatalogueMutated?.invoke()
        return gson.fromJson(raw, JsonObject::class.java)
    }

    suspend fun getExportRows(companyId: String): List<List<String>> {
        ensureOwnerLive()
        val result = ArrayList<List<String>>()
        var afterId: String? = null
        val type = object : TypeToken<List<JsonObject>>() {}.type
        while (true) {
            val params = JsonObject().apply {
                addProperty("p_company_id", companyId)
                if (afterId != null) addProperty("p_after_id", afterId)
                addProperty("p_limit", 500)
            }
            val batch: List<JsonObject> = rpcClient.callRpc("admin_get_export_rows_cursor", params, type)
            if (batch.isEmpty()) break
            for (row in batch) {
                fun str(key: String) = row.get(key)?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                result.add(
                    listOf(
                        str("variant_key"),
                        str("product_code"),
                        str("product_name"),
                        str("category"),
                        str("series"),
                        str("description"),
                        str("colour"),
                        str("current_rating"),
                        str("voltage"),
                        str("modules"),
                        str("price_inr"),
                        str("price_type"),
                        str("unit"),
                        str("pack_quantity")
                    )
                )
            }
            afterId = batch.last().get("id")?.takeIf { !it.isJsonNull }?.asString
            if (batch.size < 500 || afterId == null) break
        }
        return result
    }

    /**
     * Streams, validates, stages in retry-safe batches, and finalizes an `.xlsx` import preview.
     * Raw `.xlsx` files are deleted immediately after parsing.
     */
    suspend fun stageExcelImport(
        companyId: String,
        originalFilename: String,
        inputStream: InputStream,
        batchSize: Int = 500,
        onStatus: (String) -> Unit
    ): AdminImportPreview = withContext(Dispatchers.IO) {
        ensureOwnerLive()
        onStatus("Parsing workbook safely...")
        val parsed = ExcelStreamParser.parseStream(
            originalFilename = originalFilename,
            inputStream = inputStream,
            tempDir = appContext.cacheDir,
            onProgress = { rows -> onStatus("Parsed $rows rows...") }
        )

        if (!parsed.headerValid || parsed.clientErrors.isNotEmpty()) {
            val firstErrors = parsed.clientErrors.take(5).joinToString("\n") {
                "Row ${it.rowNumber} (${it.columnName}): ${it.message}"
            }
            throw IllegalArgumentException(
                "Workbook has ${parsed.clientErrors.size} structure/formula error(s):\n$firstErrors"
            )
        }

        val chunks = parsed.rows.chunked(batchSize.coerceIn(1, 500))
        val optArray = JsonArray().apply { parsed.presentOptionalColumns.forEach { add(it) } }

        onStatus("Creating staged preview...")
        val startParams = JsonObject().apply {
            addProperty("p_company_id", companyId)
            addProperty("p_original_filename", originalFilename)
            addProperty("p_file_sha256", parsed.fileSha256)
            add("p_present_optional_columns", optArray)
            addProperty("p_expected_batch_count", chunks.size)
        }
        val startRaw = rpcClient.callRpcJson("admin_start_import_preview", startParams)
        val previewId = gson.fromJson(startRaw, JsonObject::class.java).get("preview_id").asString

        try {
            chunks.forEachIndexed { idx, batch ->
                onStatus("Uploading batch ${idx + 1} of ${chunks.size}...")
                val rowsJson = JsonArray().apply {
                    batch.forEach { r ->
                        add(
                            JsonObject().apply {
                                addProperty("row_number", r.rowNumber)
                                r.variantKey?.let { addProperty("variant_key", it) }
                                r.productCode?.let { addProperty("product_code", it) }
                                r.productName?.let { addProperty("product_name", it) }
                                r.category?.let { addProperty("category", it) }
                                r.series?.let { addProperty("series", it) }
                                r.description?.let { addProperty("description", it) }
                                r.colour?.let { addProperty("colour", it) }
                                r.currentRating?.let { addProperty("current_rating", it) }
                                r.voltage?.let { addProperty("voltage", it) }
                                r.modules?.let { addProperty("modules", it) }
                                r.priceInr?.let { addProperty("price_inr", it) }
                                r.priceType?.let { addProperty("price_type", it) }
                                r.unit?.let { addProperty("unit", it) }
                                r.packQuantity?.let { addProperty("pack_quantity", it) }
                            }
                        )
                    }
                }
                val batchString = rowsJson.toString()
                val batchSha = sha256Hex(batchString.toByteArray(Charsets.UTF_8))
                val batchParams = JsonObject().apply {
                    addProperty("p_preview_id", previewId)
                    addProperty("p_batch_index", idx)
                    addProperty("p_batch_sha256", batchSha)
                    add("p_rows", rowsJson)
                }
                // Retry once safely on transient failure; server checks batch_sha256 idempotently.
                try {
                    rpcClient.callRpcJson("admin_stage_import_batch", batchParams)
                } catch (_: java.io.IOException) {
                    rpcClient.callRpcJson("admin_stage_import_batch", batchParams)
                }
            }

            onStatus("Computing server-side diff...")
            val finParams = JsonObject().apply { addProperty("p_preview_id", previewId) }
            val finRaw = rpcClient.callRpcJson("admin_finalize_import_preview", finParams)
            gson.fromJson(finRaw, AdminImportPreview::class.java)
        } catch (e: Exception) {
            runCatching { cancelImportPreview(previewId) }
            throw e
        }
    }

    suspend fun getImportPreviewDiffs(
        previewId: String,
        filter: String = "CHANGES",
        limit: Int = 50,
        offset: Int = 0
    ): AdminDiffPage {
        ensureOwnerLive()
        val params = JsonObject().apply {
            addProperty("p_preview_id", previewId)
            addProperty("p_filter", filter)
            addProperty("p_limit", limit)
            addProperty("p_offset", offset)
        }
        val raw = rpcClient.callRpcJson("admin_get_import_preview_diffs", params)
        return gson.fromJson(raw, AdminDiffPage::class.java)
    }

    suspend fun getImportPreviewErrors(
        previewId: String,
        limit: Int = 200,
        offset: Int = 0
    ): AdminErrorPage {
        ensureOwnerLive()
        val params = JsonObject().apply {
            addProperty("p_preview_id", previewId)
            addProperty("p_limit", limit)
            addProperty("p_offset", offset)
        }
        val raw = rpcClient.callRpcJson("admin_get_import_preview_errors", params)
        return gson.fromJson(raw, AdminErrorPage::class.java)
    }

    suspend fun publishImportPreview(previewId: String, publishToken: String = UUID.randomUUID().toString()): AdminPublishResult {
        ensureOwnerLive()
        val params = JsonObject().apply {
            addProperty("p_preview_id", previewId)
            addProperty("p_publish_token", publishToken)
        }
        val raw = rpcClient.callRpcJson("admin_publish_import_preview", params)
        val result = gson.fromJson(raw, AdminPublishResult::class.java)
        onCatalogueMutated?.invoke()
        return result
    }

    suspend fun cancelImportPreview(previewId: String) {
        val params = JsonObject().apply { addProperty("p_preview_id", previewId) }
        rpcClient.callRpcJson("admin_cancel_import_preview", params)
    }

    // ------------------------------------------------------------------------
    // Image Management (Single, Bulk, Shared, Remove, Orphan Cleanup)
    // ------------------------------------------------------------------------
    suspend fun uploadSingleProductImage(
        variantId: String,
        expectedAssetId: String?,
        expectedImageVersion: Int,
        confirmReplace: Boolean,
        imageUri: Uri
    ): AdminPublishResult = withContext(Dispatchers.IO) {
        ensureOwnerLive()
        val processed = appContext.contentResolver.openInputStream(imageUri)?.use { stream ->
            ProductImageProcessor.process(stream)
        } ?: throw IllegalArgumentException("Could not open selected image.")

        val uploadedKeys = ArrayList<String>()
        try {
            val assetMeta = ensureAssetUploaded(processed, uploadedKeys)
            val params = JsonObject().apply {
                addProperty("p_variant_id", variantId)
                if (!expectedAssetId.isNullOrBlank()) {
                    addProperty("p_expected_image_asset_id", expectedAssetId)
                } else {
                    add("p_expected_image_asset_id", JsonNull.INSTANCE)
                }
                addProperty("p_expected_image_version", expectedImageVersion)
                addProperty("p_confirm_replace", confirmReplace)
                add("p_asset_meta", assetMeta)
            }
            val raw = rpcClient.callRpcJson("admin_publish_single_image", params)
            val result = gson.fromJson(raw, AdminPublishResult::class.java)
            onCatalogueMutated?.invoke()
            result
        } catch (e: Exception) {
            uploadedKeys.forEach { key ->
                runCatching { rpcClient.deleteStorageObject(ProductImageResolver.PRODUCT_IMAGES_BUCKET, key) }
            }
            throw e
        }
    }

    suspend fun uploadBulkImages(
        companyId: String,
        assignments: List<BulkImageAssignment>,
        confirmReplacements: Boolean,
        onStatus: (String) -> Unit
    ): AdminPublishResult = withContext(Dispatchers.IO) {
        ensureOwnerLive()
        val uploadedKeys = ArrayList<String>()
        val itemsJson = JsonArray()
        try {
            assignments.forEachIndexed { idx, a ->
                onStatus("Processing & uploading image ${idx + 1} of ${assignments.size}...")
                val assetMeta = ensureAssetUploaded(a.processed, uploadedKeys)
                itemsJson.add(
                    JsonObject().apply {
                        addProperty("variant_id", a.variantId)
                        a.expectedAssetId?.let { addProperty("expected_image_asset_id", it) }
                        addProperty("expected_image_version", a.expectedImageVersion)
                        add("asset_meta", assetMeta)
                    }
                )
            }
            onStatus("Publishing batch atomically...")
            val params = JsonObject().apply {
                addProperty("p_company_id", companyId)
                add("p_items", itemsJson)
                addProperty("p_confirm_replacements", confirmReplacements)
            }
            val raw = rpcClient.callRpcJson("admin_publish_bulk_images", params)
            val result = gson.fromJson(raw, AdminPublishResult::class.java)
            onCatalogueMutated?.invoke()
            result
        } catch (e: Exception) {
            uploadedKeys.forEach { key ->
                runCatching { rpcClient.deleteStorageObject(ProductImageResolver.PRODUCT_IMAGES_BUCKET, key) }
            }
            throw e
        }
    }

    suspend fun removeProductImage(
        variantId: String,
        expectedAssetId: String,
        expectedImageVersion: Int
    ) {
        ensureOwnerLive()
        val params = JsonObject().apply {
            addProperty("p_variant_id", variantId)
            addProperty("p_expected_image_asset_id", expectedAssetId)
            addProperty("p_expected_image_version", expectedImageVersion)
        }
        rpcClient.callRpcJson("admin_remove_product_image", params)
        onCatalogueMutated?.invoke()
    }

    suspend fun listSharedAssets(search: String? = null, limit: Int = 40, offset: Int = 0): AdminSharedAssetsPage {
        ensureOwnerLive()
        val params = JsonObject().apply {
            if (!search.isNullOrBlank()) addProperty("p_search", search.trim())
            addProperty("p_limit", limit.coerceIn(1, 100))
            addProperty("p_offset", offset.coerceAtLeast(0))
        }
        val raw = rpcClient.callRpcJson("admin_list_shared_assets", params)
        return gson.fromJson(raw, AdminSharedAssetsPage::class.java)
    }

    suspend fun assignSharedImage(
        assetId: String,
        targets: List<AdminProductItem>,
        confirmReplace: Boolean
    ): AdminPublishResult {
        ensureOwnerLive()
        val targetsJson = JsonArray().apply {
            targets.forEach { t ->
                add(
                    JsonObject().apply {
                        addProperty("variant_id", t.id)
                        t.imageAssetId?.let { addProperty("expected_image_asset_id", it) }
                        addProperty("expected_image_version", t.imageVersion)
                    }
                )
            }
        }
        val params = JsonObject().apply {
            addProperty("p_asset_id", assetId)
            add("p_targets", targetsJson)
            addProperty("p_confirm_replace", confirmReplace)
        }
        val raw = rpcClient.callRpcJson("admin_assign_shared_image", params)
        val result = gson.fromJson(raw, AdminPublishResult::class.java)
        onCatalogueMutated?.invoke()
        return result
    }

    suspend fun getStorageUsage(): AdminStorageUsage {
        ensureOwnerLive()
        val raw = rpcClient.callRpcJson("admin_get_storage_usage")
        return gson.fromJson(raw, AdminStorageUsage::class.java)
    }

    suspend fun cleanupOrphanImages(): AdminOrphanCleanupResult {
        ensureOwnerLive()
        val raw = rpcClient.callRpcJson("admin_cleanup_orphan_image_records")
        val obj = gson.fromJson(raw, JsonObject::class.java)
        val dbRemoved = obj.get("db_records_removed")?.asInt ?: 0
        val keysToDelete = LinkedHashSet<String>()
        obj.getAsJsonArray("storage_keys_to_delete")?.forEach { keysToDelete.add(it.asString) }

        // Also scan bucket for stray objects not in product_images.
        val liveType = object : TypeToken<List<JsonObject>>() {}.type
        val liveRows: List<JsonObject> = rpcClient.callRpc("admin_list_live_storage_keys", JsonObject(), liveType)
        val liveSet = liveRows.mapNotNull { it.get("storage_key")?.asString }.toSet()
        runCatching {
            rpcClient.listStorageKeysRecursive(ProductImageResolver.PRODUCT_IMAGES_BUCKET).forEach { key ->
                if (key !in liveSet) keysToDelete.add(key)
            }
        }

        var deleted = 0
        var failed = 0
        keysToDelete.forEach { key ->
            try {
                rpcClient.deleteStorageObject(ProductImageResolver.PRODUCT_IMAGES_BUCKET, key)
                deleted++
            } catch (_: Exception) {
                failed++
            }
        }
        return AdminOrphanCleanupResult(
            dbRecordsRemoved = dbRemoved,
            storageFilesRemoved = deleted,
            storageFilesFailed = failed
        )
    }

    private suspend fun ensureAssetUploaded(
        processed: ProductImageProcessor.ProcessedProductImage,
        newlyUploadedKeys: MutableList<String>
    ): JsonObject {
        val checkParams = JsonObject().apply { addProperty("p_sha256", processed.contentSha256) }
        val checkRaw = rpcClient.callRpcJson("admin_check_image_sha256", checkParams)
        val existing = gson.fromJson(checkRaw, JsonObject::class.java)
        if (existing.get("exists")?.asBoolean == true) {
            return JsonObject().apply {
                addProperty("asset_id", existing.get("id").asString)
                addProperty("content_sha256", processed.contentSha256)
                addProperty("thumb_storage_key", existing.get("thumb_storage_key").asString)
                addProperty("detail_storage_key", existing.get("detail_storage_key").asString)
                addProperty("thumb_bytes", processed.thumbBytes.size)
                addProperty("detail_bytes", processed.detailBytes.size)
                addProperty("original_bytes", processed.originalBytes)
                addProperty("original_format", processed.originalFormat)
                addProperty("source_width", processed.sourceWidth)
                addProperty("source_height", processed.sourceHeight)
                addProperty("thumb_width", processed.thumbWidth)
                addProperty("thumb_height", processed.thumbHeight)
                addProperty("detail_width", processed.detailWidth)
                addProperty("detail_height", processed.detailHeight)
                addProperty("has_alpha", processed.hasAlpha)
            }
        }

        val assetId = UUID.randomUUID().toString()
        val p1 = assetId.substring(0, 2)
        val p2 = assetId.substring(2, 4)
        val thumbKey = "$p1/$p2/$assetId-thumb.webp"
        val detailKey = "$p1/$p2/$assetId-detail.webp"

        rpcClient.uploadStorageObject(ProductImageResolver.PRODUCT_IMAGES_BUCKET, thumbKey, processed.thumbBytes, "image/webp")
        newlyUploadedKeys.add(thumbKey)
        rpcClient.uploadStorageObject(ProductImageResolver.PRODUCT_IMAGES_BUCKET, detailKey, processed.detailBytes, "image/webp")
        newlyUploadedKeys.add(detailKey)

        return JsonObject().apply {
            addProperty("asset_id", assetId)
            addProperty("content_sha256", processed.contentSha256)
            addProperty("thumb_storage_key", thumbKey)
            addProperty("detail_storage_key", detailKey)
            addProperty("thumb_bytes", processed.thumbBytes.size)
            addProperty("detail_bytes", processed.detailBytes.size)
            addProperty("original_bytes", processed.originalBytes)
            addProperty("original_format", processed.originalFormat)
            addProperty("source_width", processed.sourceWidth)
            addProperty("source_height", processed.sourceHeight)
            addProperty("thumb_width", processed.thumbWidth)
            addProperty("thumb_height", processed.thumbHeight)
            addProperty("detail_width", processed.detailWidth)
            addProperty("detail_height", processed.detailHeight)
            addProperty("has_alpha", processed.hasAlpha)
        }
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val md = MessageDigest.getInstance("SHA-256")
        return md.digest(bytes).joinToString("") { "%02x".format(it) }
    }
}

data class BulkImageAssignment(
    val variantId: String,
    val expectedAssetId: String?,
    val expectedImageVersion: Int,
    val processed: ProductImageProcessor.ProcessedProductImage
)
