package com.jayesh.voltdex.viewmodel

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.jayesh.voltdex.data.admin.AdminCompanySummary
import com.jayesh.voltdex.data.admin.AdminDashboardSummary
import com.jayesh.voltdex.data.admin.AdminDiffRow
import com.jayesh.voltdex.data.admin.AdminImportHistoryItem
import com.jayesh.voltdex.data.admin.AdminImportPreview
import com.jayesh.voltdex.data.admin.AdminProductItem
import com.jayesh.voltdex.data.admin.AdminSharedAssetItem
import com.jayesh.voltdex.data.admin.AdminStorageUsage
import com.jayesh.voltdex.data.admin.AdminValidationErrorItem
import com.jayesh.voltdex.data.admin.BulkImageAssignment
import com.jayesh.voltdex.data.admin.ExcelWorkbookWriter
import com.jayesh.voltdex.data.admin.ProductImageProcessor
import com.jayesh.voltdex.data.local.CompanyLogoEntry
import com.jayesh.voltdex.data.local.VoltDexAppContainer
import com.jayesh.voltdex.data.supabase.SupabaseAccessDeniedException
import com.jayesh.voltdex.data.supabase.SupabaseAuthExpiredException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class AdminTab(val label: String) {
    OVERVIEW("Overview"),
    COMPANIES("Companies"),
    PRODUCTS("Products"),
    IMPORT("Import"),
    IMAGES("Images"),
    HISTORY("History")
}

data class BulkImageDraftItem(
    val id: String,
    val filename: String,
    val baseKey: String,
    val processed: ProductImageProcessor.ProcessedProductImage,
    val matchedVariant: AdminProductItem?,
    val isReplacement: Boolean
)

data class AdminUiState(
    val activeTab: AdminTab = AdminTab.OVERVIEW,
    val isLoading: Boolean = false,
    val isWorking: Boolean = false,
    val progressMessage: String? = null,
    val errorMessage: String? = null,
    val successMessage: String? = null,
    val accessRevoked: Boolean = false,
    val summary: AdminDashboardSummary? = null,
    val storageUsage: AdminStorageUsage? = null,
    val companies: List<AdminCompanySummary> = emptyList(),
    val companyLogos: Map<String, CompanyLogoEntry> = emptyMap(),
    val products: List<AdminProductItem> = emptyList(),
    val productsCompanyFilter: String? = null,
    val productsSearch: String = "",
    val productsImageFilter: Boolean? = null,
    val selectedProductIds: Set<String> = emptySet(),
    val importCompanyId: String? = null,
    val importPreview: AdminImportPreview? = null,
    val diffFilter: String = "CHANGES",
    val diffRows: List<AdminDiffRow> = emptyList(),
    val validationErrors: List<AdminValidationErrorItem> = emptyList(),
    val sharedAssets: List<AdminSharedAssetItem> = emptyList(),
    val bulkDrafts: List<BulkImageDraftItem> = emptyList(),
    val bulkCompanyId: String? = null,
    val history: List<AdminImportHistoryItem> = emptyList(),
    val historyCompanyFilter: String? = null
)

class AdminViewModel(application: Application) : AndroidViewModel(application) {
    private val container = VoltDexAppContainer.getInstance(application)
    private val adminRepo = container.adminRepository
    private val companyLogoStore = container.companyLogoStore
    private val companyLogoSyncManager = container.companyLogoSyncManager
    private val sessionManager = container.sessionManager
    private val contentResolver = application.contentResolver
    private var activeImportJob: Job? = null

    private val _uiState = MutableStateFlow(AdminUiState())
    val uiState: StateFlow<AdminUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            companyLogoStore.logos.collect { logos ->
                _uiState.update { it.copy(companyLogos = logos) }
            }
        }
    }

    fun selectTab(tab: AdminTab) {
        _uiState.update { it.copy(activeTab = tab, errorMessage = null, successMessage = null) }
        when (tab) {
            AdminTab.OVERVIEW -> loadOverview()
            AdminTab.COMPANIES -> loadCompanies()
            AdminTab.PRODUCTS -> loadProducts()
            AdminTab.IMPORT -> loadCompanies()
            AdminTab.IMAGES -> {
                loadCompanies()
                loadStorageAndSharedAssets()
            }
            AdminTab.HISTORY -> loadHistory()
        }
    }

    fun clearMessages() {
        _uiState.update { it.copy(errorMessage = null, successMessage = null) }
    }

    fun loadOverview() {
        launchGuarded {
            val summary = adminRepo.getDashboardSummary()
            val storage = adminRepo.getStorageUsage()
            val companies = adminRepo.listCompanies()
            _uiState.update {
                it.copy(
                    summary = summary,
                    storageUsage = storage,
                    companies = companies,
                    importCompanyId = it.importCompanyId ?: companies.firstOrNull { c -> c.active }?.id,
                    bulkCompanyId = it.bulkCompanyId ?: companies.firstOrNull { c -> c.active }?.id
                )
            }
        }
    }

    fun loadCompanies() {
        launchGuarded {
            val companies = adminRepo.listCompanies()
            _uiState.update {
                it.copy(
                    companies = companies,
                    importCompanyId = it.importCompanyId ?: companies.firstOrNull { c -> c.active }?.id,
                    bulkCompanyId = it.bulkCompanyId ?: companies.firstOrNull { c -> c.active }?.id
                )
            }
            companyLogoSyncManager.syncLogos(includeAdminInactive = true)
        }
    }

    fun createCompany(id: String, name: String, active: Boolean) {
        launchWork("Creating company...") {
            adminRepo.createCompany(id, name, active)
            val companies = adminRepo.listCompanies()
            _uiState.update {
                it.copy(
                    companies = companies,
                    successMessage = "Company '$name' created."
                )
            }
        }
    }

    fun updateCompany(id: String, name: String, active: Boolean) {
        launchWork("Updating company...") {
            adminRepo.updateCompany(id, name, active)
            val companies = adminRepo.listCompanies()
            _uiState.update {
                it.copy(
                    companies = companies,
                    successMessage = "Company '$name' updated."
                )
            }
        }
    }

    fun uploadCompanyLogo(company: AdminCompanySummary, uri: Uri) {
        launchWork("Uploading logo for ${company.displayName}...") {
            withContext(Dispatchers.IO) {
                contentResolver.openInputStream(uri)?.use { stream ->
                    companyLogoSyncManager.uploadCompanyLogo(company.id, stream)
                } ?: throw IllegalArgumentException("Could not open selected image.")
            }
            _uiState.update {
                it.copy(successMessage = "Logo uploaded and synced for ${company.displayName}.")
            }
        }
    }

    fun removeCompanyLogo(company: AdminCompanySummary) {
        launchWork("Removing logo for ${company.displayName}...") {
            companyLogoSyncManager.removeCompanyLogo(company.id)
            _uiState.update {
                it.copy(successMessage = "Logo removed for ${company.displayName}.")
            }
        }
    }

    fun setProductsFilters(companyId: String? = _uiState.value.productsCompanyFilter, search: String = _uiState.value.productsSearch, hasImage: Boolean? = _uiState.value.productsImageFilter) {
        _uiState.update {
            it.copy(
                productsCompanyFilter = companyId,
                productsSearch = search,
                productsImageFilter = hasImage,
                selectedProductIds = emptySet()
            )
        }
        loadProducts()
    }

    fun loadProducts() {
        val st = _uiState.value
        launchGuarded {
            val products = adminRepo.listProducts(
                companyId = st.productsCompanyFilter,
                search = st.productsSearch,
                hasImage = st.productsImageFilter,
                activeOnly = true,
                limit = 60,
                offset = 0
            )
            _uiState.update { it.copy(products = products) }
        }
    }

    fun toggleProductSelection(variantId: String) {
        _uiState.update { st ->
            val updated = st.selectedProductIds.toMutableSet()
            if (!updated.add(variantId)) updated.remove(variantId)
            st.copy(selectedProductIds = updated)
        }
    }

    fun clearProductSelection() {
        _uiState.update { it.copy(selectedProductIds = emptySet()) }
    }

    fun retireSelectedProducts(companyId: String, reason: String) {
        val ids = _uiState.value.selectedProductIds.toList()
        if (ids.isEmpty()) return
        launchWork("Retiring ${ids.size} product(s)...") {
            adminRepo.retireProducts(companyId, ids, reason)
            _uiState.update {
                it.copy(
                    selectedProductIds = emptySet(),
                    successMessage = "Retired ${ids.size} product variant(s)."
                )
            }
            loadProducts()
            loadOverview()
        }
    }

    // ------------------------------------------------------------------------
    // Excel Import & Export
    // ------------------------------------------------------------------------
    fun selectImportCompany(companyId: String) {
        _uiState.update { it.copy(importCompanyId = companyId) }
    }

    fun startExcelImport(uri: Uri) {
        val companyId = _uiState.value.importCompanyId ?: run {
            _uiState.update { it.copy(errorMessage = "Select a target company first.") }
            return
        }
        val filename = resolveDisplayName(uri) ?: "upload.xlsx"
        activeImportJob?.cancel()
        activeImportJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isWorking = true,
                    progressMessage = "Opening workbook...",
                    errorMessage = null,
                    successMessage = null
                )
            }
            try {
                val preview = withContext(Dispatchers.IO) {
                    contentResolver.openInputStream(uri)?.use { stream ->
                        adminRepo.stageExcelImport(
                            companyId = companyId,
                            originalFilename = filename,
                            inputStream = stream,
                            onStatus = { msg -> _uiState.update { it.copy(progressMessage = msg) } }
                        )
                    } ?: throw IllegalArgumentException("Could not open selected Excel file.")
                }
                val diffs = adminRepo.getImportPreviewDiffs(preview.previewId, filter = "CHANGES", limit = 50, offset = 0)
                val errs = if (preview.errorCount > 0) {
                    adminRepo.getImportPreviewErrors(preview.previewId, limit = 200, offset = 0).items
                } else {
                    emptyList()
                }
                _uiState.update {
                    it.copy(
                        isWorking = false,
                        progressMessage = null,
                        importPreview = preview,
                        diffFilter = "CHANGES",
                        diffRows = diffs.items,
                        validationErrors = errs
                    )
                }
            } catch (e: Exception) {
                handleException(e)
            }
        }
    }

    fun loadDiffFilter(filter: String) {
        val preview = _uiState.value.importPreview ?: return
        _uiState.update { it.copy(diffFilter = filter) }
        launchGuarded {
            val diffs = adminRepo.getImportPreviewDiffs(preview.previewId, filter = filter, limit = 50, offset = 0)
            _uiState.update { it.copy(diffRows = diffs.items) }
        }
    }

    fun publishCurrentPreview() {
        val preview = _uiState.value.importPreview ?: return
        launchWork("Publishing catalogue atomically...") {
            val result = adminRepo.publishImportPreview(preview.previewId)
            val msg = if (result.versionIncremented) {
                "Published v${result.catalogueVersion}: ${result.addedCount} added, ${result.updatedCount} updated."
            } else {
                "Recorded NO_CHANGES — catalogue remains at v${result.catalogueVersion}."
            }
            _uiState.update {
                it.copy(
                    importPreview = null,
                    diffRows = emptyList(),
                    validationErrors = emptyList(),
                    successMessage = msg
                )
            }
            loadOverview()
        }
    }

    fun cancelCurrentPreview() {
        val preview = _uiState.value.importPreview
        activeImportJob?.cancel()
        if (preview == null) {
            _uiState.update { it.copy(isWorking = false, progressMessage = null) }
            return
        }
        launchWork("Cancelling preview...") {
            adminRepo.cancelImportPreview(preview.previewId)
            _uiState.update {
                it.copy(
                    importPreview = null,
                    diffRows = emptyList(),
                    validationErrors = emptyList(),
                    successMessage = "Preview cancelled and staging data cleared."
                )
            }
        }
    }

    fun writeTemplateToUri(uri: Uri) = launchWork("Saving template...") {
        withContext(Dispatchers.IO) {
            contentResolver.openOutputStream(uri)?.use { ExcelWorkbookWriter.writeTemplate(it) }
                ?: error("Could not open destination file.")
        }
        _uiState.update { it.copy(successMessage = "Blank Excel template saved.") }
    }

    fun writeSyntheticExampleToUri(uri: Uri) = launchWork("Saving synthetic example...") {
        withContext(Dispatchers.IO) {
            contentResolver.openOutputStream(uri)?.use { ExcelWorkbookWriter.writeSyntheticExample(it) }
                ?: error("Could not open destination file.")
        }
        _uiState.update { it.copy(successMessage = "Synthetic example workbook saved.") }
    }

    fun exportCompanyToUri(companyId: String, uri: Uri) = launchWork("Exporting company catalogue...") {
        val rows = adminRepo.getExportRows(companyId)
        withContext(Dispatchers.IO) {
            contentResolver.openOutputStream(uri)?.use { ExcelWorkbookWriter.writeCatalogueExport(it, rows) }
                ?: error("Could not open destination file.")
        }
        _uiState.update { it.copy(successMessage = "Exported ${rows.size} active variant(s).") }
    }

    fun exportErrorReportToUri(uri: Uri) = launchWork("Saving error report...") {
        val preview = _uiState.value.importPreview ?: error("No preview available.")
        val allErrors = adminRepo.getImportPreviewErrors(preview.previewId, limit = 500, offset = 0).items
        withContext(Dispatchers.IO) {
            contentResolver.openOutputStream(uri)?.use { out ->
                ExcelWorkbookWriter.writeValidationReport(
                    out = out,
                    filename = preview.originalFilename,
                    errors = allErrors.map { Triple(it.rowNumber, it.columnName, it.message) }
                )
            } ?: error("Could not open destination file.")
        }
        _uiState.update { it.copy(successMessage = "Validation error report saved.") }
    }

    // ------------------------------------------------------------------------
    // Images: Single, Bulk, Shared, Remove, Orphan Cleanup
    // ------------------------------------------------------------------------
    fun uploadSingleImage(product: AdminProductItem, uri: Uri, confirmReplace: Boolean) {
        launchWork("Optimizing & uploading WebP image...") {
            adminRepo.uploadSingleProductImage(
                variantId = product.id,
                expectedAssetId = product.imageAssetId,
                expectedImageVersion = product.imageVersion,
                confirmReplace = confirmReplace,
                imageUri = uri
            )
            _uiState.update { it.copy(successMessage = "Image updated for ${product.variantKey}.") }
            loadProducts()
            loadStorageAndSharedAssets()
        }
    }

    fun removeSingleImage(product: AdminProductItem) {
        val assetId = product.imageAssetId ?: return
        launchWork("Removing image...") {
            adminRepo.removeProductImage(product.id, assetId, product.imageVersion)
            _uiState.update { it.copy(successMessage = "Image removed from ${product.variantKey}.") }
            loadProducts()
            loadStorageAndSharedAssets()
        }
    }

    fun selectBulkCompany(companyId: String) {
        _uiState.update { it.copy(bulkCompanyId = companyId, bulkDrafts = emptyList()) }
    }

    fun prepareBulkImages(uris: List<Uri>) {
        val companyId = _uiState.value.bulkCompanyId ?: run {
            _uiState.update { it.copy(errorMessage = "Select a company for bulk upload first.") }
            return
        }
        if (uris.isEmpty()) return
        if (uris.size > 100) {
            _uiState.update { it.copy(errorMessage = "Maximum 100 images per bulk batch.") }
            return
        }
        launchWork("Validating and optimizing ${uris.size} image(s)...") {
            val companyProducts = adminRepo.listProducts(companyId = companyId, activeOnly = true, limit = 100, offset = 0)
            val byKey = companyProducts.associateBy { it.variantKey.trim().lowercase() }
            val drafts = ArrayList<BulkImageDraftItem>()
            var totalBytes = 0L
            withContext(Dispatchers.IO) {
                uris.forEachIndexed { idx, uri ->
                    _uiState.update { it.copy(progressMessage = "Processing ${idx + 1} of ${uris.size}...") }
                    val name = resolveDisplayName(uri) ?: "image_${idx + 1}.jpg"
                    val baseKey = name.substringBeforeLast('.').trim()
                    val processed = contentResolver.openInputStream(uri)?.use {
                        ProductImageProcessor.process(it)
                    } ?: throw IllegalArgumentException("Could not open $name")
                    totalBytes += processed.originalBytes
                    if (totalBytes > 100L * 1024L * 1024L) {
                        throw IllegalArgumentException("Bulk batch exceeds 100 MB total input limit.")
                    }
                    val match = byKey[baseKey.lowercase()]
                    drafts.add(
                        BulkImageDraftItem(
                            id = "$idx-$baseKey",
                            filename = name,
                            baseKey = baseKey,
                            processed = processed,
                            matchedVariant = match,
                            isReplacement = match?.imageAssetId != null
                        )
                    )
                }
            }
            _uiState.update {
                it.copy(
                    bulkDrafts = drafts,
                    successMessage = "${drafts.count { d -> d.matchedVariant != null }} of ${drafts.size} matched by variant_key."
                )
            }
        }
    }

    fun assignBulkDraftVariant(draftId: String, variant: AdminProductItem?) {
        _uiState.update { st ->
            st.copy(
                bulkDrafts = st.bulkDrafts.map { d ->
                    if (d.id == draftId) {
                        d.copy(matchedVariant = variant, isReplacement = variant?.imageAssetId != null)
                    } else {
                        d
                    }
                }
            )
        }
    }

    fun publishBulkDrafts(confirmReplacements: Boolean) {
        val companyId = _uiState.value.bulkCompanyId ?: return
        val matched = _uiState.value.bulkDrafts.filter { it.matchedVariant != null }
        if (matched.isEmpty()) {
            _uiState.update { it.copy(errorMessage = "No matched images to publish.") }
            return
        }
        val duplicateTargets = matched.groupBy { it.matchedVariant!!.id }.filter { it.value.size > 1 }
        if (duplicateTargets.isNotEmpty()) {
            _uiState.update { it.copy(errorMessage = "Multiple images are mapped to the same variant. Resolve duplicates first.") }
            return
        }
        launchWork("Uploading & publishing ${matched.size} image(s)...") {
            val assignments = matched.map { d ->
                val v = d.matchedVariant!!
                BulkImageAssignment(
                    variantId = v.id,
                    expectedAssetId = v.imageAssetId,
                    expectedImageVersion = v.imageVersion,
                    processed = d.processed
                )
            }
            val result = adminRepo.uploadBulkImages(
                companyId = companyId,
                assignments = assignments,
                confirmReplacements = confirmReplacements,
                onStatus = { msg -> _uiState.update { it.copy(progressMessage = msg) } }
            )
            _uiState.update {
                it.copy(
                    bulkDrafts = emptyList(),
                    successMessage = "Published ${result.updatedCount} image(s) (${result.newAssetsStored} new unique asset(s))."
                )
            }
            loadStorageAndSharedAssets()
            loadOverview()
        }
    }

    fun clearBulkDrafts() {
        _uiState.update { it.copy(bulkDrafts = emptyList()) }
    }

    fun loadStorageAndSharedAssets(search: String? = null) {
        launchGuarded {
            val usage = adminRepo.getStorageUsage()
            val assets = adminRepo.listSharedAssets(search = search, limit = 40, offset = 0)
            _uiState.update { it.copy(storageUsage = usage, sharedAssets = assets.items) }
        }
    }

    fun assignSharedAssetToSelected(assetId: String, confirmReplace: Boolean) {
        val selectedIds = _uiState.value.selectedProductIds
        val targets = _uiState.value.products.filter { it.id in selectedIds }
        if (targets.isEmpty()) {
            _uiState.update { it.copy(errorMessage = "Select products in the Products tab first.") }
            return
        }
        launchWork("Assigning shared image...") {
            val result = adminRepo.assignSharedImage(assetId, targets, confirmReplace)
            _uiState.update {
                it.copy(
                    selectedProductIds = emptySet(),
                    successMessage = "Shared image assigned to ${result.updatedCount} product(s)."
                )
            }
            loadProducts()
            loadStorageAndSharedAssets()
        }
    }

    fun cleanupOrphans() {
        launchWork("Cleaning up unreferenced assets...") {
            val result = adminRepo.cleanupOrphanImages()
            _uiState.update {
                it.copy(
                    successMessage = "Removed ${result.dbRecordsRemoved} DB record(s) and ${result.storageFilesRemoved} file(s)."
                )
            }
            loadStorageAndSharedAssets()
            loadOverview()
        }
    }

    fun loadHistory(companyId: String? = _uiState.value.historyCompanyFilter) {
        _uiState.update { it.copy(historyCompanyFilter = companyId) }
        launchGuarded {
            val items = adminRepo.listImportHistory(companyId = companyId, limit = 50, offset = 0)
            _uiState.update { it.copy(history = items) }
        }
    }

    private fun resolveDisplayName(uri: Uri): String? = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    private fun launchGuarded(block: suspend () -> Unit) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                block()
                _uiState.update { it.copy(isLoading = false) }
            } catch (e: Exception) {
                handleException(e)
            }
        }
    }

    private fun launchWork(message: String, block: suspend () -> Unit) {
        viewModelScope.launch {
            _uiState.update { it.copy(isWorking = true, progressMessage = message, errorMessage = null, successMessage = null) }
            try {
                block()
                _uiState.update { it.copy(isWorking = false, progressMessage = null) }
            } catch (e: Exception) {
                handleException(e)
            }
        }
    }

    private fun handleException(error: Throwable) {
        // Session invalidation is owned strictly by the generation-aware SupabaseSessionManager
        // so delayed errors from a previous account can never clear a newly signed-in user.
        _uiState.update { reduceAdminError(it, error) }
    }
}

internal fun reduceAdminError(current: AdminUiState, error: Throwable): AdminUiState = when (error) {
    is SupabaseAuthExpiredException -> current.copy(
        isLoading = false,
        isWorking = false,
        progressMessage = null,
        errorMessage = error.message
    )
    is SupabaseAccessDeniedException -> current.copy(
        isLoading = false,
        isWorking = false,
        progressMessage = null,
        accessRevoked = true,
        errorMessage = error.message ?: "Owner access was revoked."
    )
    else -> current.copy(
        isLoading = false,
        isWorking = false,
        progressMessage = null,
        errorMessage = error.message ?: "Operation failed. Please try again."
    )
}
