package com.jayesh.voltdex.data.admin

import com.google.gson.annotations.SerializedName
import java.math.BigDecimal

data class AdminDashboardSummary(
    @SerializedName("catalogue_version") val catalogueVersion: Long = 0L,
    @SerializedName("last_published_at") val lastPublishedAt: String? = null,
    @SerializedName("total_companies") val totalCompanies: Long = 0L,
    @SerializedName("active_companies") val activeCompanies: Long = 0L,
    @SerializedName("active_variants") val activeVariants: Long = 0L,
    @SerializedName("retired_variants") val retiredVariants: Long = 0L,
    @SerializedName("image_asset_count") val imageAssetCount: Long = 0L,
    @SerializedName("image_storage_bytes") val imageStorageBytes: Long = 0L,
    @SerializedName("orphan_image_count") val orphanImageCount: Long = 0L,
    @SerializedName("fcm_enabled") val fcmEnabled: Boolean = false,
    @SerializedName("fcm_pending_count") val fcmPendingCount: Long = 0L,
    @SerializedName("fcm_failed_count") val fcmFailedCount: Long = 0L,
    @SerializedName("fcm_latest_dispatched_version") val fcmLatestDispatchedVersion: Long? = null,
    @SerializedName("recent_imports") val recentImports: List<AdminImportHistoryItem> = emptyList()
)

data class AdminCompanySummary(
    @SerializedName("id") val id: String = "",
    @SerializedName("display_name") val displayName: String = "",
    @SerializedName("active") val active: Boolean = true,
    @SerializedName("active_product_count") val activeProductCount: Long = 0L,
    @SerializedName("retired_product_count") val retiredProductCount: Long = 0L,
    @SerializedName("last_catalogue_updated_at") val lastCatalogueUpdatedAt: String? = null,
    @SerializedName("updated_at") val updatedAt: String? = null
)

data class AdminProductItem(
    @SerializedName("id") val id: String = "",
    @SerializedName("company_id") val companyId: String = "",
    @SerializedName("company_name") val companyName: String = "",
    @SerializedName("variant_key") val variantKey: String = "",
    @SerializedName("product_code") val productCode: String = "",
    @SerializedName("product_name") val productName: String = "",
    @SerializedName("category") val category: String = "",
    @SerializedName("colour") val colour: String? = null,
    @SerializedName("price_inr") val priceInr: BigDecimal = BigDecimal.ZERO,
    @SerializedName("price_type") val priceType: String = "",
    @SerializedName("unit") val unit: String = "",
    @SerializedName("pack_quantity") val packQuantity: Int = 1,
    @SerializedName("image_asset_id") val imageAssetId: String? = null,
    @SerializedName("thumbnail_url") val thumbnailUrl: String? = null,
    @SerializedName("image_url") val imageUrl: String? = null,
    @SerializedName("image_version") val imageVersion: Int = 1,
    @SerializedName("active") val active: Boolean = true,
    @SerializedName("catalogue_version") val catalogueVersion: Long = 0L,
    @SerializedName("updated_at") val updatedAt: String? = null,
    @SerializedName("total_count") val totalCount: Long = 0L
)

data class AdminImageMeta(
    @SerializedName("id") val id: String = "",
    @SerializedName("thumb_storage_key") val thumbStorageKey: String = "",
    @SerializedName("detail_storage_key") val detailStorageKey: String = "",
    @SerializedName("thumb_bytes") val thumbBytes: Int = 0,
    @SerializedName("detail_bytes") val detailBytes: Int = 0,
    @SerializedName("original_bytes") val originalBytes: Int = 0,
    @SerializedName("original_format") val originalFormat: String = "",
    @SerializedName("source_width") val sourceWidth: Int = 0,
    @SerializedName("source_height") val sourceHeight: Int = 0,
    @SerializedName("thumb_width") val thumbWidth: Int = 0,
    @SerializedName("thumb_height") val thumbHeight: Int = 0,
    @SerializedName("detail_width") val detailWidth: Int = 0,
    @SerializedName("detail_height") val detailHeight: Int = 0,
    @SerializedName("has_alpha") val hasAlpha: Boolean = false,
    @SerializedName("ref_count") val refCount: Int = 0
)

data class AdminProductDetail(
    @SerializedName("id") val id: String = "",
    @SerializedName("company_id") val companyId: String = "",
    @SerializedName("company_name") val companyName: String = "",
    @SerializedName("variant_key") val variantKey: String = "",
    @SerializedName("product_code") val productCode: String = "",
    @SerializedName("product_name") val productName: String = "",
    @SerializedName("category") val category: String = "",
    @SerializedName("colour") val colour: String? = null,
    @SerializedName("price_inr") val priceInr: BigDecimal = BigDecimal.ZERO,
    @SerializedName("price_type") val priceType: String = "",
    @SerializedName("unit") val unit: String = "",
    @SerializedName("pack_quantity") val packQuantity: Int = 1,
    @SerializedName("image_asset_id") val imageAssetId: String? = null,
    @SerializedName("thumbnail_url") val thumbnailUrl: String? = null,
    @SerializedName("image_url") val imageUrl: String? = null,
    @SerializedName("image_version") val imageVersion: Int = 1,
    @SerializedName("active") val active: Boolean = true,
    @SerializedName("catalogue_version") val catalogueVersion: Long = 0L,
    @SerializedName("image_meta") val imageMeta: AdminImageMeta? = null
)

data class AdminImportHistoryItem(
    @SerializedName("id") val id: String = "",
    @SerializedName("company_id") val companyId: String = "",
    @SerializedName("company_name") val companyName: String = "",
    @SerializedName("original_filename") val originalFilename: String = "",
    @SerializedName("imported_at") val importedAt: String = "",
    @SerializedName("catalogue_version") val catalogueVersion: Long? = null,
    @SerializedName("added_count") val addedCount: Int = 0,
    @SerializedName("updated_count") val updatedCount: Int = 0,
    @SerializedName("unchanged_count") val unchangedCount: Int = 0,
    @SerializedName("retired_count") val retiredCount: Int = 0,
    @SerializedName("status") val status: String = "",
    @SerializedName("change_summary") val changeSummary: String? = null,
    @SerializedName("total_count") val totalCount: Long = 0L
)

data class AdminImportPreview(
    @SerializedName("preview_id") val previewId: String = "",
    @SerializedName("company_id") val companyId: String = "",
    @SerializedName("company_display_name") val companyDisplayName: String = "",
    @SerializedName("original_filename") val originalFilename: String = "",
    @SerializedName("file_sha256") val fileSha256: String = "",
    @SerializedName("base_catalogue_version") val baseCatalogueVersion: Long = 0L,
    @SerializedName("total_data_rows") val totalDataRows: Int = 0,
    @SerializedName("new_count") val newCount: Int = 0,
    @SerializedName("updated_count") val updatedCount: Int = 0,
    @SerializedName("unchanged_count") val unchangedCount: Int = 0,
    @SerializedName("missing_count") val missingCount: Int = 0,
    @SerializedName("invalid_row_count") val invalidRowCount: Int = 0,
    @SerializedName("error_count") val errorCount: Int = 0,
    @SerializedName("large_price_change_count") val largePriceChangeCount: Int = 0,
    @SerializedName("previous_duplicate_import_at") val previousDuplicateImportAt: String? = null,
    @SerializedName("status") val status: String = "",
    @SerializedName("expires_at") val expiresAt: String = ""
)

data class AdminDiffRow(
    @SerializedName("kind") val kind: String = "",
    @SerializedName("existing_variant_id") val existingVariantId: String? = null,
    @SerializedName("row_number") val rowNumber: Int = 0,
    @SerializedName("variant_key") val variantKey: String = "",
    @SerializedName("product_code") val productCode: String = "",
    @SerializedName("product_name") val productName: String = "",
    @SerializedName("category") val category: String = "",
    @SerializedName("colour") val colour: String? = null,
    @SerializedName("old_price_inr") val oldPriceInr: BigDecimal? = null,
    @SerializedName("new_price_inr") val newPriceInr: BigDecimal? = null,
    @SerializedName("price_change_percent") val priceChangePercent: BigDecimal? = null,
    @SerializedName("large_price_change") val largePriceChange: Boolean = false,
    @SerializedName("reactivated") val reactivated: Boolean = false
)

data class AdminDiffPage(
    @SerializedName("items") val items: List<AdminDiffRow> = emptyList(),
    @SerializedName("total_elements") val totalElements: Long = 0L
)

data class AdminValidationErrorItem(
    @SerializedName("row_number") val rowNumber: Int = 0,
    @SerializedName("column_name") val columnName: String = "",
    @SerializedName("message") val message: String = ""
)

data class AdminErrorPage(
    @SerializedName("items") val items: List<AdminValidationErrorItem> = emptyList(),
    @SerializedName("total_elements") val totalElements: Long = 0L
)

data class AdminPublishResult(
    @SerializedName("was_replay") val wasReplay: Boolean = false,
    @SerializedName("version_incremented") val versionIncremented: Boolean = false,
    @SerializedName("catalogue_version") val catalogueVersion: Long = 0L,
    @SerializedName("added_count") val addedCount: Int = 0,
    @SerializedName("updated_count") val updatedCount: Int = 0,
    @SerializedName("unchanged_count") val unchangedCount: Int = 0,
    @SerializedName("skipped_identical_count") val skippedIdenticalCount: Int = 0,
    @SerializedName("missing_count") val missingCount: Int = 0,
    @SerializedName("history_id") val historyId: String? = null,
    @SerializedName("new_assets_stored") val newAssetsStored: Int = 0
)

data class AdminSharedAssetItem(
    @SerializedName("id") val id: String = "",
    @SerializedName("thumb_storage_key") val thumbStorageKey: String = "",
    @SerializedName("detail_storage_key") val detailStorageKey: String = "",
    @SerializedName("thumb_bytes") val thumbBytes: Int = 0,
    @SerializedName("detail_bytes") val detailBytes: Int = 0,
    @SerializedName("ref_count") val refCount: Int = 0,
    @SerializedName("sample_product_name") val sampleProductName: String? = null,
    @SerializedName("companies") val companies: List<String> = emptyList()
)

data class AdminSharedAssetsPage(
    @SerializedName("items") val items: List<AdminSharedAssetItem> = emptyList(),
    @SerializedName("total_elements") val totalElements: Long = 0L
)

data class AdminStorageUsage(
    @SerializedName("asset_count") val assetCount: Long = 0L,
    @SerializedName("thumb_bytes") val thumbBytes: Long = 0L,
    @SerializedName("detail_bytes") val detailBytes: Long = 0L,
    @SerializedName("total_image_bytes") val totalImageBytes: Long = 0L,
    @SerializedName("orphan_count") val orphanCount: Long = 0L,
    @SerializedName("storage_quota_bytes") val storageQuotaBytes: Long = 1073741824L,
    @SerializedName("database_size_bytes") val databaseSizeBytes: Long = 0L,
    @SerializedName("database_quota_bytes") val databaseQuotaBytes: Long = 524288000L
)

data class AdminOrphanCleanupResult(
    val dbRecordsRemoved: Int,
    val storageFilesRemoved: Int,
    val storageFilesFailed: Int
)
