package com.jayesh.voltdex.data.sync

import android.util.Log
import androidx.room.withTransaction
import com.jayesh.voltdex.data.entity.CompanyEntity
import com.jayesh.voltdex.data.entity.ProductEntity
import com.jayesh.voltdex.data.entity.ProductFtsEntity
import com.jayesh.voltdex.data.entity.StagingCompanyEntity
import com.jayesh.voltdex.data.entity.StagingProductEntity
import com.jayesh.voltdex.data.entity.SyncMetadataEntity
import com.jayesh.voltdex.data.local.VoltDexDatabase
import com.jayesh.voltdex.data.remote.BackendUrlConfig
import com.jayesh.voltdex.data.remote.VoltDexCatalogueApi
import com.jayesh.voltdex.data.remote.dto.CatalogueVersionResponseDto
import com.jayesh.voltdex.data.supabase.SupabaseAuthExpiredException
import com.jayesh.voltdex.data.supabase.SupabaseCatalogueDataSource
import com.jayesh.voltdex.data.supabase.SupabaseTransientAuthException
import com.jayesh.voltdex.utils.FailedImageTracker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import retrofit2.HttpException
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class CatalogueSyncEngine(
    private val database: VoltDexDatabase,
    private val apiProvider: () -> VoltDexCatalogueApi?,
    private val configuredBackendUrl: String?,
    private val allowLocalHttp: Boolean,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val retryDelayMs: (attempt: Int) -> Long = { attempt -> 500L * (1L shl attempt) },
    private val pageSize: Int = VoltDexCatalogueApi.MAX_PAGE_SIZE,
    private val maxSnapshotRetries: Int = MAX_SNAPSHOT_RETRIES,
    private val maxRequestRetries: Int = MAX_REQUEST_RETRIES,
    private val onCatalogueChanged: (() -> Unit)? = null,
    private val supabaseDataSourceProvider: (() -> SupabaseCatalogueDataSource?)? = null,
    private val isAuthenticatedProvider: () -> Boolean = { true },
    private val onLogoSync: (suspend () -> Unit)? = null
) {
    private val companyDao = database.companyDao()
    private val productDao = database.productDao()
    private val syncDao = database.syncDao()
    private val syncMutex = Mutex()

    private val _syncState = MutableStateFlow(SyncUiState())
    val syncState: StateFlow<SyncUiState> = _syncState.asStateFlow()

    @Volatile
    private var lastAttemptFailedOffline = false

    val needsReconnectSync: Boolean
        get() = lastAttemptFailedOffline

    suspend fun hydrateStateFromDb() = withContext(Dispatchers.IO) {
        val meta = syncDao.getMetadata()
        _syncState.value = SyncUiState(
            phase = SyncPhase.Idle,
            catalogueVersion = meta?.catalogueVersion?.takeIf { it >= 0L },
            lastPublishedAt = meta?.lastPublishedAt,
            lastSyncTimestampMs = meta?.lastSyncTimestampMs,
            isRealCatalogue = meta?.realCatalogueActivated == true,
            lastErrorMessage = meta?.lastErrorMessage
        )
    }

    suspend fun sync(
        forceFullResync: Boolean = false,
        isManualTrigger: Boolean = false
    ): SyncResult = withContext(Dispatchers.IO) {
        if (!isAuthenticatedProvider()) {
            _syncState.update { it.copy(phase = SyncPhase.Idle) }
            return@withContext SyncResult.NotAuthenticated
        }

        val urlValidation = BackendUrlConfig.validate(configuredBackendUrl, allowLocalHttp)
        val normalizedBaseUrl = when (urlValidation) {
            is BackendUrlConfig.ValidationResult.Valid -> urlValidation.baseUrl.toString()
            is BackendUrlConfig.ValidationResult.NotConfigured -> {
                _syncState.update { it.copy(phase = SyncPhase.NotConfigured) }
                return@withContext SyncResult.NotConfigured
            }
            is BackendUrlConfig.ValidationResult.Invalid -> {
                recordFailure(urlValidation.reason, isOffline = false, retryable = false)
                return@withContext SyncResult.Failed(urlValidation.reason, retryable = false)
            }
        }

        val supabaseSource = supabaseDataSourceProvider?.invoke()
        val api = if (supabaseSource == null) apiProvider() else null
        if (supabaseSource == null && api == null) {
            _syncState.update { it.copy(phase = SyncPhase.NotConfigured) }
            return@withContext SyncResult.NotConfigured
        }

        if (!syncMutex.tryLock()) {
            return@withContext SyncResult.AlreadyRunning
        }

        try {
            if (isManualTrigger) {
                FailedImageTracker.clear()
            }

            val existingMeta = syncDao.getMetadata()
            _syncState.update {
                it.copy(
                    phase = SyncPhase.Checking,
                    catalogueVersion = existingMeta?.catalogueVersion?.takeIf { v -> v >= 0L },
                    lastPublishedAt = existingMeta?.lastPublishedAt,
                    lastSyncTimestampMs = existingMeta?.lastSyncTimestampMs,
                    isRealCatalogue = existingMeta?.realCatalogueActivated == true,
                    lastErrorMessage = null
                )
            }

            val remoteVersion = executeWithRetry("fetchVersion") {
                if (supabaseSource != null) supabaseSource.getCatalogueVersion() else api!!.getCatalogueVersion()
            }
            val targetVersion = remoteVersion.version
                ?: throw InvalidApiResponseException("Catalogue version response missing version")
            if (targetVersion < 0L) {
                throw InvalidApiResponseException("Catalogue version cannot be negative: $targetVersion")
            }

            val mustDoFullResync = forceFullResync ||
                existingMeta == null ||
                !existingMeta.realCatalogueActivated ||
                existingMeta.catalogueVersion < 0L ||
                existingMeta.syncedBackendUrl != normalizedBaseUrl ||
                targetVersion < existingMeta.catalogueVersion ||
                (targetVersion == existingMeta.catalogueVersion &&
                    existingMeta.lastPublishedAt != null &&
                    remoteVersion.publishedAt != null &&
                    existingMeta.lastPublishedAt != remoteVersion.publishedAt)

            val result = if (supabaseSource != null) {
                if (mustDoFullResync) {
                    runSupabaseFullSync(
                        source = supabaseSource,
                        normalizedBaseUrl = normalizedBaseUrl,
                        initialVersionInfo = remoteVersion,
                        isInitial = existingMeta?.realCatalogueActivated != true
                    )
                } else if (targetVersion == existingMeta!!.catalogueVersion) {
                    runSupabaseUpToDateCompanyCheck(supabaseSource, normalizedBaseUrl, existingMeta, remoteVersion)
                } else {
                    runSupabaseIncrementalSync(supabaseSource, normalizedBaseUrl, existingMeta, remoteVersion)
                }
            } else {
                if (mustDoFullResync) {
                    runFullSync(api!!, normalizedBaseUrl, remoteVersion, isInitial = existingMeta?.realCatalogueActivated != true)
                } else if (targetVersion == existingMeta!!.catalogueVersion) {
                    runUpToDateCompanyCheck(api!!, normalizedBaseUrl, existingMeta, remoteVersion)
                } else {
                    runIncrementalSync(api!!, normalizedBaseUrl, existingMeta, remoteVersion)
                }
            }

            if (result is SyncResult.InitialSyncComplete || result is SyncResult.IncrementalSyncComplete) {
                FailedImageTracker.clear()
                onCatalogueChanged?.invoke()
            }
            if (result is SyncResult.InitialSyncComplete ||
                result is SyncResult.IncrementalSyncComplete ||
                result is SyncResult.UpToDate
            ) {
                runCatching { onLogoSync?.invoke() }
            }
            result
        } catch (e: SupabaseAuthExpiredException) {
            withContext(NonCancellable) {
                runCatching { clearStagingTables() }
            }
            _syncState.update { it.copy(phase = SyncPhase.Idle) }
            SyncResult.NotAuthenticated
        } catch (e: CancellationException) {
            // Clear staging tables non-cancellably and reset UI out of loading phase on cancellation.
            withContext(NonCancellable) {
                runCatching { clearStagingTables() }
            }
            _syncState.update { state ->
                if (state.isSyncing) state.copy(phase = SyncPhase.Idle) else state
            }
            throw e
        } catch (e: SnapshotChangedException) {
            runCatching { clearStagingTables() }
            val message = e.message ?: "Catalogue updated during download; will retry shortly"
            recordFailure(message, isOffline = false, retryable = true)
            SyncResult.ConflictRetryLater(message)
        } catch (e: Exception) {
            runCatching { clearStagingTables() }
            val isOffline = isOfflineException(e)
            val retryable = isOffline || isTransientException(e)
            val message = sanitizeErrorMessage(e, isOffline)
            safeLogWarn("Catalogue sync failed (offline=$isOffline, retryable=$retryable): $message")
            recordFailure(message, isOffline = isOffline, retryable = retryable)
            if (isOffline) {
                SyncResult.Offline(message)
            } else {
                SyncResult.Failed(message, retryable = retryable)
            }
        } finally {
            _syncState.update { state ->
                if (state.isSyncing) state.copy(phase = SyncPhase.Idle) else state
            }
            syncMutex.unlock()
        }
    }

    private suspend fun runSupabaseFullSync(
        source: SupabaseCatalogueDataSource,
        normalizedBaseUrl: String,
        initialVersionInfo: CatalogueVersionResponseDto,
        isInitial: Boolean
    ): SyncResult {
        var versionBefore = initialVersionInfo
        val resolvedPageSize = pageSize.coerceIn(1, VoltDexCatalogueApi.MAX_PAGE_SIZE)

        repeat(maxSnapshotRetries) { attempt ->
            val targetVersion = versionBefore.version
                ?: throw InvalidApiResponseException("Catalogue version response missing version")

            val stagedCompanies = source.getActiveCompanies()
            val activeCompanyIds = stagedCompanies.filter { it.active }.map { it.remoteId }.toHashSet()
            clearStagingTables()
            stageCompaniesStrict(stagedCompanies)

            var downloadedCount = 0
            var expectedTotal = 0L
            if (targetVersion > 0L) {
                expectedTotal = source.getProductsCount()
                _syncState.update {
                    it.copy(
                        phase = SyncPhase.Downloading(
                            isInitial = isInitial,
                            downloadedCount = 0,
                            totalCount = expectedTotal.toInt()
                        )
                    )
                }

                var afterId: String? = null
                while (true) {
                    val batch = executeWithRetry("supabaseProducts") {
                        source.getProductsPage(afterId = afterId, limit = resolvedPageSize)
                    }
                    if (batch.isEmpty()) break

                    for (item in batch) {
                        if (item.companyRemoteId !in activeCompanyIds) {
                            throw InvalidApiResponseException(
                                "Active variant references unknown or inactive company: ${item.companyRemoteId}"
                            )
                        }
                    }
                    val unique = stageProductsRejectingDuplicates(batch, attempt)
                    if (!unique) {
                        clearStagingTables()
                        versionBefore = executeWithRetry("recheckVersion") { source.getCatalogueVersion() }
                        return@repeat
                    }
                    downloadedCount += batch.size
                    afterId = batch.last().remoteId
                    _syncState.update {
                        it.copy(
                            phase = SyncPhase.Downloading(
                                isInitial = isInitial,
                                downloadedCount = downloadedCount,
                                totalCount = expectedTotal.toInt()
                            )
                        )
                    }
                    if (batch.size < resolvedPageSize) break
                }
            }

            val stagedCount = syncDao.countStagingProducts()
            val versionAfter = executeWithRetry("verifyVersion") { source.getCatalogueVersion() }
            if (versionAfter.version != targetVersion || versionAfter.publishedAt != versionBefore.publishedAt) {
                clearStagingTables()
                if (attempt < maxSnapshotRetries - 1) {
                    versionBefore = versionAfter
                    return@repeat
                }
                throw SnapshotChangedException("Catalogue updated during download")
            }
            if (targetVersion > 0L && stagedCount.toLong() != expectedTotal) {
                clearStagingTables()
                if (attempt < maxSnapshotRetries - 1) {
                    versionBefore = versionAfter
                    return@repeat
                }
                throw SnapshotChangedException("Incomplete product snapshot ($stagedCount/$expectedTotal)")
            }

            _syncState.update { it.copy(phase = SyncPhase.Activating) }
            val now = clockMs()
            activateStagedCatalogueAtomically(
                isFullSnapshot = true,
                targetVersion = targetVersion,
                publishedAt = versionAfter.publishedAt,
                changeSummary = versionAfter.changeSummary,
                backendUrl = normalizedBaseUrl,
                nowMs = now,
                stagedCompanies = stagedCompanies
            )
            lastAttemptFailedOffline = false
            _syncState.update {
                it.copy(
                    phase = SyncPhase.UpToDate,
                    catalogueVersion = targetVersion,
                    lastPublishedAt = versionAfter.publishedAt,
                    lastSyncTimestampMs = now,
                    isRealCatalogue = true,
                    lastErrorMessage = null
                )
            }
            return SyncResult.InitialSyncComplete(version = targetVersion, productCount = stagedCount)
        }
        throw SnapshotChangedException("Catalogue kept changing during download; retry later")
    }

    private suspend fun runSupabaseIncrementalSync(
        source: SupabaseCatalogueDataSource,
        normalizedBaseUrl: String,
        existingMeta: SyncMetadataEntity,
        initialVersionInfo: CatalogueVersionResponseDto
    ): SyncResult {
        val sinceVersion = existingMeta.catalogueVersion
        var versionBefore = initialVersionInfo
        val resolvedPageSize = pageSize.coerceIn(1, VoltDexCatalogueApi.MAX_PAGE_SIZE)

        repeat(maxSnapshotRetries) { attempt ->
            val targetVersion = versionBefore.version
                ?: throw InvalidApiResponseException("Catalogue version response missing version")
            if (targetVersion < sinceVersion) {
                return runSupabaseFullSync(source, normalizedBaseUrl, versionBefore, isInitial = false)
            }

            clearStagingTables()
            val stagedCompanies = source.getActiveCompanies()
            val activeCompanyIds = stagedCompanies.filter { it.active }.map { it.remoteId }.toHashSet()
            stageCompaniesStrict(stagedCompanies)

            val expectedTotal = executeWithRetry("supabaseChangesCount") {
                source.getProductChangesCount(sinceVersion, targetVersion)
            }
            var afterVersion: Long? = null
            var afterId: String? = null
            var processed = 0
            _syncState.update {
                it.copy(
                    phase = SyncPhase.Downloading(
                        isInitial = false,
                        downloadedCount = 0,
                        totalCount = expectedTotal.toInt()
                    )
                )
            }

            while (true) {
                val batch = executeWithRetry("supabaseChanges") {
                    source.getProductChangesPage(
                        sinceVersion = sinceVersion,
                        upToVersion = targetVersion,
                        afterVersion = afterVersion,
                        afterId = afterId,
                        limit = resolvedPageSize
                    )
                }
                if (batch.isEmpty()) break
                for (item in batch) {
                    if (item.active && item.companyRemoteId !in activeCompanyIds) {
                        throw InvalidApiResponseException("UPSERT change references inactive company: ${item.companyRemoteId}")
                    }
                }
                val unique = stageProductsRejectingDuplicates(batch, attempt)
                if (!unique) {
                    clearStagingTables()
                    versionBefore = executeWithRetry("recheckVersion") { source.getCatalogueVersion() }
                    return@repeat
                }
                processed += batch.size
                val last = batch.last()
                afterVersion = last.catalogueVersion
                afterId = last.remoteId
                _syncState.update {
                    it.copy(
                        phase = SyncPhase.Downloading(
                            isInitial = false,
                            downloadedCount = processed,
                            totalCount = expectedTotal.toInt()
                        )
                    )
                }
                if (batch.size < resolvedPageSize) break
            }

            val uniqueStaged = syncDao.countStagingProducts()
            val versionAfter = executeWithRetry("verifyVersion") { source.getCatalogueVersion() }
            if (versionAfter.version != targetVersion || versionAfter.publishedAt != versionBefore.publishedAt) {
                clearStagingTables()
                if (attempt < maxSnapshotRetries - 1) {
                    versionBefore = versionAfter
                    return@repeat
                }
                throw SnapshotChangedException("Catalogue changed during incremental sync")
            }
            if (uniqueStaged.toLong() != expectedTotal) {
                clearStagingTables()
                if (attempt < maxSnapshotRetries - 1) {
                    versionBefore = versionAfter
                    return@repeat
                }
                throw SnapshotChangedException("Incomplete incremental change stream ($uniqueStaged/$expectedTotal)")
            }

            _syncState.update { it.copy(phase = SyncPhase.Activating) }
            val now = clockMs()
            val applied = activateStagedCatalogueAtomically(
                isFullSnapshot = false,
                targetVersion = targetVersion,
                publishedAt = versionAfter.publishedAt,
                changeSummary = versionAfter.changeSummary,
                backendUrl = normalizedBaseUrl,
                nowMs = now,
                stagedCompanies = stagedCompanies
            )
            lastAttemptFailedOffline = false
            _syncState.update {
                it.copy(
                    phase = SyncPhase.UpToDate,
                    catalogueVersion = targetVersion,
                    lastPublishedAt = versionAfter.publishedAt,
                    lastSyncTimestampMs = now,
                    isRealCatalogue = true,
                    lastErrorMessage = null
                )
            }
            return SyncResult.IncrementalSyncComplete(
                fromVersion = sinceVersion,
                toVersion = targetVersion,
                appliedCount = applied
            )
        }
        throw SnapshotChangedException("Catalogue kept changing during incremental sync; retry later")
    }

    private suspend fun runSupabaseUpToDateCompanyCheck(
        source: SupabaseCatalogueDataSource,
        normalizedBaseUrl: String,
        existingMeta: SyncMetadataEntity,
        initialRemoteVersion: CatalogueVersionResponseDto
    ): SyncResult {
        val targetVersion = initialRemoteVersion.version
            ?: throw InvalidApiResponseException("Catalogue version response missing version")
        val remoteCompanies = executeWithRetry("supabaseCompanies") { source.getActiveCompanies() }
        val versionAfter = executeWithRetry("verifyVersionAfterCompanies") { source.getCatalogueVersion() }
        val afterVersion = versionAfter.version
            ?: throw InvalidApiResponseException("Catalogue version response missing version")
        if (afterVersion != targetVersion || versionAfter.publishedAt != initialRemoteVersion.publishedAt) {
            return if (afterVersion < existingMeta.catalogueVersion) {
                runSupabaseFullSync(source, normalizedBaseUrl, versionAfter, isInitial = false)
            } else {
                runSupabaseIncrementalSync(source, normalizedBaseUrl, existingMeta, versionAfter)
            }
        }
        val companiesChanged = applyCompaniesSnapshot(remoteCompanies)
        val now = clockMs()
        syncDao.upsertMetadata(
            existingMeta.copy(
                lastSyncTimestampMs = now,
                lastPublishedAt = versionAfter.publishedAt ?: existingMeta.lastPublishedAt,
                lastAttemptTimestampMs = now,
                lastCompanySyncTimestampMs = now,
                lastErrorMessage = null,
                lastChangeSummary = versionAfter.changeSummary ?: existingMeta.lastChangeSummary
            )
        )
        lastAttemptFailedOffline = false
        _syncState.update {
            it.copy(
                phase = SyncPhase.UpToDate,
                catalogueVersion = targetVersion,
                lastPublishedAt = versionAfter.publishedAt ?: existingMeta.lastPublishedAt,
                lastSyncTimestampMs = now,
                isRealCatalogue = true,
                lastErrorMessage = null
            )
        }
        if (companiesChanged) {
            onCatalogueChanged?.invoke()
        }
        return SyncResult.UpToDate(targetVersion)
    }

    private suspend fun runFullSync(
        api: VoltDexCatalogueApi,
        normalizedBaseUrl: String,
        initialVersionInfo: CatalogueVersionResponseDto,
        isInitial: Boolean
    ): SyncResult {
        var versionBefore = initialVersionInfo
        val resolvedPageSize = pageSize.coerceIn(1, VoltDexCatalogueApi.MAX_PAGE_SIZE)

        repeat(maxSnapshotRetries) { attempt ->
            val targetVersion = versionBefore.version
                ?: throw InvalidApiResponseException("Catalogue version response missing version")

            val stagedCompanies = fetchAndValidateCompanies(api)
            val activeCompanyIds = stagedCompanies.filter { it.active }.map { it.remoteId }.toHashSet()

            clearStagingTables()
            stageCompaniesStrict(stagedCompanies)

            var expectedTotal = 0L
            var downloadedCount = 0

            if (targetVersion > 0L) {
                _syncState.update {
                    it.copy(
                        phase = SyncPhase.Downloading(
                            isInitial = isInitial,
                            downloadedCount = 0,
                            totalCount = null
                        )
                    )
                }

                var pageIndex = 0
                var expectedTotalPages = 0
                var hasNext = true

                while (hasNext) {
                    val page = executeWithRetry("fetchProducts:$pageIndex") {
                        api.getProducts(page = pageIndex, size = resolvedPageSize)
                    }
                    val items = page.items
                        ?: throw InvalidApiResponseException("Products response missing items array")
                    val reportedPage = page.page
                        ?: throw InvalidApiResponseException("Products response missing page number")
                    val reportedSize = page.size
                        ?: throw InvalidApiResponseException("Products response missing page size")
                    val reportedTotal = page.totalElements
                        ?: throw InvalidApiResponseException("Products response missing totalElements")
                    val reportedTotalPages = page.totalPages
                        ?: throw InvalidApiResponseException("Products response missing totalPages")
                    val reportedHasNext = page.hasNext
                        ?: throw InvalidApiResponseException("Products response missing hasNext flag")

                    if (reportedPage != pageIndex) {
                        throw InvalidApiResponseException("Expected page $pageIndex but got $reportedPage")
                    }
                    validatePaginationMetadata(
                        pageIndex = pageIndex,
                        reportedSize = reportedSize,
                        maxPageSize = resolvedPageSize,
                        reportedTotal = reportedTotal,
                        reportedTotalPages = reportedTotalPages,
                        reportedHasNext = reportedHasNext,
                        itemCount = items.size
                    )

                    if (pageIndex == 0) {
                        expectedTotal = reportedTotal
                        expectedTotalPages = reportedTotalPages
                    } else if (reportedTotal != expectedTotal || reportedTotalPages != expectedTotalPages) {
                        clearStagingTables()
                        if (attempt < maxSnapshotRetries - 1) {
                            versionBefore = executeWithRetry("recheckVersion") { api.getCatalogueVersion() }
                            return@repeat
                        }
                        throw SnapshotChangedException("Catalogue changed during full download")
                    }

                    if (items.isNotEmpty()) {
                        val mapped = items.map { dto ->
                            val entity = RemoteDtoMapper.mapProduct(dto, expectedActive = true)
                            if (entity.catalogueVersion > targetVersion) {
                                throw InvalidApiResponseException(
                                    "Variant version ${entity.catalogueVersion} exceeds snapshot version $targetVersion"
                                )
                            }
                            if (entity.companyRemoteId !in activeCompanyIds) {
                                throw InvalidApiResponseException(
                                    "Active variant references unknown or inactive company: ${entity.companyRemoteId}"
                                )
                            }
                            entity
                        }
                        val insertedUnique = stageProductsRejectingDuplicates(mapped, attempt)
                        if (!insertedUnique) {
                            clearStagingTables()
                            versionBefore = executeWithRetry("recheckVersion") { api.getCatalogueVersion() }
                            return@repeat
                        }
                        downloadedCount += mapped.size
                    }

                    _syncState.update {
                        it.copy(
                            phase = SyncPhase.Downloading(
                                isInitial = isInitial,
                                downloadedCount = downloadedCount,
                                totalCount = expectedTotal.toInt()
                            )
                        )
                    }

                    hasNext = reportedHasNext
                    pageIndex++
                }
            }

            // Verify unique staged row count equals expected totalElements before activation.
            val stagedCount = syncDao.countStagingProducts()
            if (targetVersion > 0L && stagedCount.toLong() != expectedTotal) {
                clearStagingTables()
                if (attempt < maxSnapshotRetries - 1) {
                    versionBefore = executeWithRetry("recheckVersion") { api.getCatalogueVersion() }
                    return@repeat
                }
                throw SnapshotChangedException(
                    "Incomplete product snapshot (expected $expectedTotal, got $stagedCount)"
                )
            }

            // Refresh companies on multi-page snapshots BEFORE final version validation so
            // no network read contributing to activation happens after verifyVersion.
            val finalCompanies = if (downloadedCount > resolvedPageSize) {
                val freshCompanies = fetchAndValidateCompanies(api)
                database.withTransaction {
                    syncDao.clearStagingCompanies()
                    stageCompaniesStrict(freshCompanies)
                }
                val orphanActiveProducts = syncDao.countActiveStagedProductsMissingActiveCompany()
                if (orphanActiveProducts > 0) {
                    clearStagingTables()
                    if (attempt < maxSnapshotRetries - 1) {
                        versionBefore = executeWithRetry("recheckVersion") { api.getCatalogueVersion() }
                        return@repeat
                    }
                    throw SnapshotChangedException(
                        "Final company snapshot no longer matches $orphanActiveProducts staged active product(s)"
                    )
                }
                freshCompanies
            } else {
                stagedCompanies
            }

            // Final version check strictly AFTER all network reads contributing to activation.
            val versionAfter = executeWithRetry("verifyVersion") { api.getCatalogueVersion() }
            if (versionAfter.version != targetVersion || versionAfter.publishedAt != versionBefore.publishedAt) {
                clearStagingTables()
                if (attempt < maxSnapshotRetries - 1) {
                    versionBefore = versionAfter
                    return@repeat
                }
                throw SnapshotChangedException("Catalogue version changed during download")
            }

            _syncState.update { it.copy(phase = SyncPhase.Activating) }
            val now = clockMs()
            activateStagedCatalogueAtomically(
                isFullSnapshot = true,
                targetVersion = targetVersion,
                publishedAt = versionAfter.publishedAt,
                changeSummary = versionAfter.changeSummary,
                backendUrl = normalizedBaseUrl,
                nowMs = now,
                stagedCompanies = finalCompanies
            )

            lastAttemptFailedOffline = false
            _syncState.update {
                it.copy(
                    phase = SyncPhase.UpToDate,
                    catalogueVersion = targetVersion,
                    lastPublishedAt = versionAfter.publishedAt,
                    lastSyncTimestampMs = now,
                    isRealCatalogue = true,
                    lastErrorMessage = null
                )
            }
            return SyncResult.InitialSyncComplete(version = targetVersion, productCount = stagedCount)
        }

        throw SnapshotChangedException("Catalogue kept changing during download; retry later")
    }

    private suspend fun runIncrementalSync(
        api: VoltDexCatalogueApi,
        normalizedBaseUrl: String,
        existingMeta: SyncMetadataEntity,
        initialVersionInfo: CatalogueVersionResponseDto
    ): SyncResult {
        val sinceVersion = existingMeta.catalogueVersion
        var versionBefore = initialVersionInfo
        val resolvedPageSize = pageSize.coerceIn(1, VoltDexCatalogueApi.MAX_PAGE_SIZE)

        repeat(maxSnapshotRetries) { attempt ->
            val targetVersion = versionBefore.version
                ?: throw InvalidApiResponseException("Catalogue version response missing version")

            if (targetVersion < sinceVersion) {
                return runFullSync(api, normalizedBaseUrl, versionBefore, isInitial = false)
            }

            clearStagingTables()
            val stagedCompanies = fetchAndValidateCompanies(api)
            val activeCompanyIds = stagedCompanies.filter { it.active }.map { it.remoteId }.toHashSet()
            stageCompaniesStrict(stagedCompanies)

            var pageIndex = 0
            var hasNext = true
            var expectedTotal = 0L
            var expectedTotalPages = 0
            var processedCount = 0

            _syncState.update {
                it.copy(
                    phase = SyncPhase.Downloading(
                        isInitial = false,
                        downloadedCount = 0,
                        totalCount = null
                    )
                )
            }

            while (hasNext) {
                val page = executeWithRetry("fetchChanges:$pageIndex") {
                    api.getProductChanges(
                        sinceVersion = sinceVersion,
                        page = pageIndex,
                        size = resolvedPageSize
                    )
                }
                val responseSinceVersion = page.sinceVersion
                    ?: throw InvalidApiResponseException("Changes response missing sinceVersion")
                if (responseSinceVersion != sinceVersion) {
                    throw InvalidApiResponseException(
                        "Changes sinceVersion ($responseSinceVersion) does not match requested ($sinceVersion)"
                    )
                }
                val responseCurrentVersion = page.currentVersion
                    ?: throw InvalidApiResponseException("Changes response missing currentVersion")
                if (responseCurrentVersion < sinceVersion) {
                    throw InvalidApiResponseException(
                        "Changes currentVersion ($responseCurrentVersion) is lower than sinceVersion ($sinceVersion)"
                    )
                }
                if (responseCurrentVersion != targetVersion) {
                    clearStagingTables()
                    if (attempt < maxSnapshotRetries - 1) {
                        versionBefore = executeWithRetry("recheckVersion") { api.getCatalogueVersion() }
                        return@repeat
                    }
                    throw SnapshotChangedException("Catalogue changed during incremental sync")
                }

                val reportedPage = page.page
                    ?: throw InvalidApiResponseException("Changes response missing page number")
                val reportedSize = page.size
                    ?: throw InvalidApiResponseException("Changes response missing page size")
                val reportedTotal = page.totalElements
                    ?: throw InvalidApiResponseException("Changes response missing totalElements")
                val reportedTotalPages = page.totalPages
                    ?: throw InvalidApiResponseException("Changes response missing totalPages")
                val reportedHasNext = page.hasNext
                    ?: throw InvalidApiResponseException("Changes response missing hasNext flag")
                val changes = page.changes
                    ?: throw InvalidApiResponseException("Changes response missing changes list")

                if (reportedPage != pageIndex) {
                    throw InvalidApiResponseException("Expected changes page $pageIndex but got $reportedPage")
                }
                validatePaginationMetadata(
                    pageIndex = pageIndex,
                    reportedSize = reportedSize,
                    maxPageSize = resolvedPageSize,
                    reportedTotal = reportedTotal,
                    reportedTotalPages = reportedTotalPages,
                    reportedHasNext = reportedHasNext,
                    itemCount = changes.size
                )

                if (pageIndex == 0) {
                    expectedTotal = reportedTotal
                    expectedTotalPages = reportedTotalPages
                } else if (reportedTotal != expectedTotal || reportedTotalPages != expectedTotalPages) {
                    clearStagingTables()
                    if (attempt < maxSnapshotRetries - 1) {
                        versionBefore = executeWithRetry("recheckVersion") { api.getCatalogueVersion() }
                        return@repeat
                    }
                    throw SnapshotChangedException("Change count shifted during pagination")
                }

                if (changes.isNotEmpty()) {
                    val mapped = changes.map { dto ->
                        val entity = RemoteDtoMapper.mapChange(
                            dto = dto,
                            sinceVersion = sinceVersion,
                            targetVersion = targetVersion
                        )
                        if (entity.active && entity.companyRemoteId !in activeCompanyIds) {
                            throw InvalidApiResponseException(
                                "UPSERT change references unknown or inactive company: ${entity.companyRemoteId}"
                            )
                        }
                        entity
                    }
                    val insertedUnique = stageProductsRejectingDuplicates(mapped, attempt)
                    if (!insertedUnique) {
                        clearStagingTables()
                        versionBefore = executeWithRetry("recheckVersion") { api.getCatalogueVersion() }
                        return@repeat
                    }
                    processedCount += mapped.size
                }

                _syncState.update {
                    it.copy(
                        phase = SyncPhase.Downloading(
                            isInitial = false,
                            downloadedCount = processedCount,
                            totalCount = expectedTotal.toInt()
                        )
                    )
                }

                hasNext = reportedHasNext
                pageIndex++
            }

            // Validate BOTH processed count and UNIQUE staged count to catch any duplicate UUIDs.
            val uniqueStagedCount = syncDao.countStagingProducts()
            if (processedCount.toLong() != expectedTotal || uniqueStagedCount.toLong() != expectedTotal) {
                clearStagingTables()
                if (attempt < maxSnapshotRetries - 1) {
                    versionBefore = executeWithRetry("recheckVersion") { api.getCatalogueVersion() }
                    return@repeat
                }
                throw SnapshotChangedException(
                    "Incomplete or inconsistent change stream (expected $expectedTotal, processed $processedCount, unique $uniqueStagedCount)"
                )
            }

            val versionAfter = executeWithRetry("verifyVersion") { api.getCatalogueVersion() }
            if (versionAfter.version != targetVersion || versionAfter.publishedAt != versionBefore.publishedAt) {
                clearStagingTables()
                if (attempt < maxSnapshotRetries - 1) {
                    versionBefore = versionAfter
                    return@repeat
                }
                throw SnapshotChangedException("Catalogue version changed during incremental sync")
            }

            _syncState.update { it.copy(phase = SyncPhase.Activating) }
            val now = clockMs()
            val appliedCount = activateStagedCatalogueAtomically(
                isFullSnapshot = false,
                targetVersion = targetVersion,
                publishedAt = versionAfter.publishedAt,
                changeSummary = versionAfter.changeSummary,
                backendUrl = normalizedBaseUrl,
                nowMs = now,
                stagedCompanies = stagedCompanies
            )

            lastAttemptFailedOffline = false
            _syncState.update {
                it.copy(
                    phase = SyncPhase.UpToDate,
                    catalogueVersion = targetVersion,
                    lastPublishedAt = versionAfter.publishedAt,
                    lastSyncTimestampMs = now,
                    isRealCatalogue = true,
                    lastErrorMessage = null
                )
            }
            return SyncResult.IncrementalSyncComplete(
                fromVersion = sinceVersion,
                toVersion = targetVersion,
                appliedCount = appliedCount
            )
        }

        throw SnapshotChangedException("Catalogue kept changing during incremental sync; retry later")
    }

    private suspend fun fetchAndValidateCompanies(api: VoltDexCatalogueApi): List<StagingCompanyEntity> {
        val mapped = executeWithRetry("fetchCompanies") { api.getCompanies() }
            .map { RemoteDtoMapper.mapCompany(it) }
        val seenIds = HashSet<String>(mapped.size)
        for (company in mapped) {
            if (!seenIds.add(company.remoteId)) {
                throw InvalidApiResponseException("Duplicate company id in response: ${company.remoteId}")
            }
        }
        return mapped
    }

    private suspend fun stageCompaniesStrict(companies: List<StagingCompanyEntity>) {
        if (companies.isEmpty()) return
        val results = syncDao.insertStagingCompanies(companies)
        if (results.any { it == -1L }) {
            throw InvalidApiResponseException("Duplicate company id detected while staging")
        }
    }

    /**
     * Stages a page of products while rejecting duplicate UUIDs both within the page and
     * across previously staged pages. Returns `false` when a caller should discard and retry
     * the snapshot due to cross-page duplication, or throws on exhausted retries.
     */
    private suspend fun stageProductsRejectingDuplicates(
        batch: List<StagingProductEntity>,
        attempt: Int
    ): Boolean {
        val seenInPage = HashSet<String>(batch.size)
        for (item in batch) {
            if (!seenInPage.add(item.remoteId)) {
                if (attempt < maxSnapshotRetries - 1) return false
                throw SnapshotChangedException("Duplicate product UUID within page: ${item.remoteId}")
            }
        }
        val results = database.withTransaction { syncDao.insertStagingProducts(batch) }
        if (results.any { it == -1L }) {
            if (attempt < maxSnapshotRetries - 1) return false
            throw SnapshotChangedException("Duplicate product UUID detected across pages")
        }
        return true
    }

    private fun validatePaginationMetadata(
        pageIndex: Int,
        reportedSize: Int,
        maxPageSize: Int,
        reportedTotal: Long,
        reportedTotalPages: Int,
        reportedHasNext: Boolean,
        itemCount: Int
    ) {
        if (reportedSize < 1 || reportedSize > maxPageSize) {
            throw InvalidApiResponseException("Invalid page size in response: $reportedSize")
        }
        if (reportedTotal < 0L || reportedTotalPages < 0) {
            throw InvalidApiResponseException("Negative pagination totals in response")
        }
        if (reportedTotal == 0L) {
            if (itemCount > 0 || reportedHasNext || pageIndex > 0) {
                throw InvalidApiResponseException("Inconsistent empty pagination response")
            }
            return
        }
        val expectedTotalPages = ((reportedTotal + reportedSize - 1) / reportedSize).toInt()
        if (reportedTotalPages != expectedTotalPages) {
            throw InvalidApiResponseException(
                "Inconsistent totalPages ($reportedTotalPages, expected $expectedTotalPages)"
            )
        }
        if (pageIndex >= reportedTotalPages) {
            throw InvalidApiResponseException("Page index $pageIndex out of bounds ($reportedTotalPages)")
        }
        val expectedHasNext = pageIndex + 1 < reportedTotalPages
        if (reportedHasNext != expectedHasNext) {
            throw InvalidApiResponseException(
                "Inconsistent hasNext ($reportedHasNext, expected $expectedHasNext)"
            )
        }
        if (itemCount == 0 || itemCount > reportedSize) {
            throw InvalidApiResponseException("Unexpected item count ($itemCount) for page $pageIndex")
        }
        if (reportedHasNext && itemCount < reportedSize) {
            throw InvalidApiResponseException("Short page ($itemCount < $reportedSize) while hasNext=true")
        }
    }

    /**
     * Atomically applies staged companies and products to live Room + FTS4 tables in batches.
     * Uses SQLite set operations (`NOT EXISTS` against `staging_products`) to retire missing
     * products without loading all product IDs into JVM heap memory.
     */
    private suspend fun activateStagedCatalogueAtomically(
        isFullSnapshot: Boolean,
        targetVersion: Long,
        publishedAt: String?,
        changeSummary: String?,
        backendUrl: String,
        nowMs: Long,
        stagedCompanies: List<StagingCompanyEntity>
    ): Int {
        var appliedProducts = 0
        database.withTransaction {
            val existingRealCompanies = companyDao.getAllReal()
                .filter { it.remoteId != null }
                .associateBy { it.remoteId!! }
            var nextCompanyId = maxOf(companyDao.getMaxId() ?: 0L, REAL_COMPANY_ID_FLOOR) + 1L
            var nextProductId = maxOf(productDao.getMaxId() ?: 0L, REAL_PRODUCT_ID_FLOOR) + 1L

            if (isFullSnapshot) {
                productDao.deleteDemoFtsEntries()
                productDao.deleteDemoProducts()
                companyDao.deleteDemoCompanies()
            }

            val companyIdByRemoteId = HashMap<String, Long>(stagedCompanies.size + existingRealCompanies.size)
            val companyByRemoteId = HashMap<String, CompanyEntity>(stagedCompanies.size + existingRealCompanies.size)
            val activeCompanyRemoteIds = HashSet<String>()
            val renamedActiveCompanyIds = ArrayList<Long>()
            val deactivatedCompanyIds = ArrayList<Long>()
            val reactivatedCompanyIds = ArrayList<Long>()

            val companiesToUpsert = ArrayList<CompanyEntity>(stagedCompanies.size)
            for (staged in stagedCompanies) {
                val existing = existingRealCompanies[staged.remoteId]
                val localId = existing?.id ?: nextCompanyId++
                // Do not conflate catalogue publication timestamp with manufacturer price-list effective date.
                val entity = CompanyEntity(
                    id = localId,
                    name = staged.displayName,
                    priceListEffectiveDate = "",
                    lastUpdatedTimestamp = staged.updatedAtEpochMs,
                    remoteId = staged.remoteId,
                    active = staged.active,
                    isDemo = false
                )
                companiesToUpsert.add(entity)
                companyIdByRemoteId[staged.remoteId] = localId
                companyByRemoteId[staged.remoteId] = entity
                if (staged.active) {
                    activeCompanyRemoteIds.add(staged.remoteId)
                    if (existing != null && !existing.active) {
                        reactivatedCompanyIds.add(localId)
                    } else if (existing != null && existing.name != staged.displayName) {
                        renamedActiveCompanyIds.add(localId)
                    }
                } else if (existing != null && existing.active) {
                    deactivatedCompanyIds.add(localId)
                }
            }

            // Companies missing from /api/v1/companies (active-only endpoint) are deactivated locally.
            existingRealCompanies.forEach { (remoteId, existing) ->
                if (remoteId !in activeCompanyRemoteIds) {
                    if (existing.active) {
                        companyDao.markInactiveById(existing.id)
                        deactivatedCompanyIds.add(existing.id)
                    }
                    companyIdByRemoteId[remoteId] = existing.id
                    companyByRemoteId[remoteId] = existing.copy(active = false)
                }
            }

            if (companiesToUpsert.isNotEmpty()) {
                companyDao.insertAll(companiesToUpsert)
            }

            var offset = 0
            while (true) {
                val batch = syncDao.getStagingProductsPage(ACTIVATION_BATCH_SIZE, offset)
                if (batch.isEmpty()) break

                val remoteIds = batch.map { it.remoteId }
                val existingIdByRemote = productDao.getIdMappingsByRemoteIds(remoteIds)
                    .associate { it.remoteId to it.id }

                val productsToInsert = ArrayList<ProductEntity>(batch.size)
                val ftsToInsert = ArrayList<ProductFtsEntity>(batch.size)
                val ftsToDelete = ArrayList<Long>()

                for (staged in batch) {
                    var companyEntity = companyByRemoteId[staged.companyRemoteId]
                    val companyLocalId = companyIdByRemoteId[staged.companyRemoteId] ?: run {
                        // Only RETIRED variants can legitimately reference an inactive company
                        // absent from /api/v1/companies; active references are rejected before staging.
                        val fallbackId = nextCompanyId++
                        val inactiveCompany = CompanyEntity(
                            id = fallbackId,
                            name = staged.companyName,
                            priceListEffectiveDate = "",
                            lastUpdatedTimestamp = staged.updatedAtEpochMs,
                            remoteId = staged.companyRemoteId,
                            active = false,
                            isDemo = false
                        )
                        companyDao.insertAll(listOf(inactiveCompany))
                        companyIdByRemoteId[staged.companyRemoteId] = fallbackId
                        companyByRemoteId[staged.companyRemoteId] = inactiveCompany
                        companyEntity = inactiveCompany
                        fallbackId
                    }

                    val localId = existingIdByRemote[staged.remoteId] ?: nextProductId++
                    val effectiveActive = staged.active && (companyEntity?.active == true)

                    val productEntity = ProductEntity(
                        id = localId,
                        companyId = companyLocalId,
                        productName = staged.productName,
                        productCode = staged.productCode,
                        category = staged.category,
                        series = staged.series,
                        description = staged.description,
                        colour = staged.colour,
                        currentRating = staged.currentRating,
                        voltage = staged.voltage,
                        moduleCount = staged.moduleCount,
                        pricePaise = staged.pricePaise,
                        priceType = staged.priceType,
                        packingQuantity = staged.packingQuantity,
                        unit = staged.unit,
                        lastUpdatedTimestamp = staged.updatedAtEpochMs,
                        thumbnailUrl = staged.thumbnailUrl,
                        imageUrl = staged.imageUrl,
                        imageVersion = staged.imageVersion,
                        remoteId = staged.remoteId,
                        active = staged.active,
                        isDemo = false,
                        catalogueVersion = staged.catalogueVersion,
                        updatedAtEpochMs = staged.updatedAtEpochMs
                    )
                    productsToInsert.add(productEntity)

                    if (effectiveActive) {
                        val effectiveCompanyName = companyEntity?.name ?: staged.companyName
                        ftsToInsert.add(
                            RemoteDtoMapper.buildFtsEntry(
                                rowId = localId,
                                productName = staged.productName,
                                productCode = staged.productCode,
                                companyName = effectiveCompanyName,
                                category = staged.category,
                                series = staged.series,
                                description = staged.description,
                                colour = staged.colour,
                                currentRating = staged.currentRating,
                                voltage = staged.voltage
                            )
                        )
                    } else {
                        ftsToDelete.add(localId)
                    }
                }

                if (productsToInsert.isNotEmpty()) {
                    productDao.insertProducts(productsToInsert)
                }
                if (ftsToDelete.isNotEmpty()) {
                    ftsToDelete.chunked(SQLITE_IN_CHUNK_SIZE).forEach { chunk ->
                        productDao.deleteFtsEntries(chunk)
                    }
                }
                if (ftsToInsert.isNotEmpty()) {
                    productDao.insertFtsEntries(ftsToInsert)
                }

                appliedProducts += batch.size
                offset += batch.size
            }

            if (isFullSnapshot) {
                // Retire previously active real products absent from the full snapshot in SQLite directly.
                productDao.deleteFtsForProductsMissingFromStaging()
                productDao.retireProductsMissingFromStaging()
            }

            deactivatedCompanyIds.distinct().forEach { cid ->
                productDao.deleteFtsEntriesForCompany(cid)
            }
            (renamedActiveCompanyIds + reactivatedCompanyIds).distinct().forEach { cid ->
                val companyName = companyByRemoteId.values.firstOrNull { it.id == cid }?.name ?: return@forEach
                rebuildFtsForCompany(cid, companyName)
            }

            syncDao.clearStagingProducts()
            syncDao.clearStagingCompanies()

            syncDao.upsertMetadata(
                SyncMetadataEntity(
                    id = SyncMetadataEntity.SINGLETON_ID,
                    catalogueVersion = targetVersion,
                    lastSyncTimestampMs = nowMs,
                    lastPublishedAt = publishedAt,
                    lastChangeSummary = changeSummary,
                    realCatalogueActivated = true,
                    syncedBackendUrl = backendUrl,
                    lastErrorMessage = null,
                    lastAttemptTimestampMs = nowMs,
                    lastCompanySyncTimestampMs = nowMs
                )
            )
        }
        return appliedProducts
    }

    /**
     * Independently refreshes active company metadata when `catalogueVersion` appears unchanged
     * (covers renames/deactivations/reactivations on companies with 0 active products).
     * Re-checks `catalogue/version` after fetching companies so a concurrent publication is
     * never masked as UpToDate and stale company metadata is never applied.
     */
    private suspend fun runUpToDateCompanyCheck(
        api: VoltDexCatalogueApi,
        normalizedBaseUrl: String,
        existingMeta: SyncMetadataEntity,
        initialRemoteVersion: CatalogueVersionResponseDto
    ): SyncResult {
        val targetVersion = initialRemoteVersion.version
            ?: throw InvalidApiResponseException("Catalogue version response missing version")
        val remoteCompanies = fetchAndValidateCompanies(api)
        val versionAfter = executeWithRetry("verifyVersionAfterCompanies") { api.getCatalogueVersion() }
        val afterVersion = versionAfter.version
            ?: throw InvalidApiResponseException("Catalogue version response missing version")

        if (afterVersion != targetVersion || versionAfter.publishedAt != initialRemoteVersion.publishedAt) {
            return when {
                afterVersion < existingMeta.catalogueVersion ||
                    (afterVersion == existingMeta.catalogueVersion &&
                        existingMeta.lastPublishedAt != null &&
                        versionAfter.publishedAt != null &&
                        existingMeta.lastPublishedAt != versionAfter.publishedAt) ->
                    runFullSync(api, normalizedBaseUrl, versionAfter, isInitial = false)
                afterVersion > existingMeta.catalogueVersion ->
                    runIncrementalSync(api, normalizedBaseUrl, existingMeta, versionAfter)
                else -> throw SnapshotChangedException("Catalogue changed during company refresh")
            }
        }

        val companiesChanged = applyCompaniesSnapshot(remoteCompanies)
        val now = clockMs()
        syncDao.upsertMetadata(
            existingMeta.copy(
                lastSyncTimestampMs = now,
                lastPublishedAt = versionAfter.publishedAt ?: existingMeta.lastPublishedAt,
                lastAttemptTimestampMs = now,
                lastCompanySyncTimestampMs = now,
                lastErrorMessage = null,
                lastChangeSummary = versionAfter.changeSummary ?: existingMeta.lastChangeSummary
            )
        )
        lastAttemptFailedOffline = false
        _syncState.update {
            it.copy(
                phase = SyncPhase.UpToDate,
                catalogueVersion = targetVersion,
                lastPublishedAt = versionAfter.publishedAt ?: existingMeta.lastPublishedAt,
                lastSyncTimestampMs = now,
                isRealCatalogue = true,
                lastErrorMessage = null
            )
        }
        if (companiesChanged) {
            onCatalogueChanged?.invoke()
        }
        return SyncResult.UpToDate(targetVersion)
    }

    private suspend fun applyCompaniesSnapshot(remoteCompanies: List<StagingCompanyEntity>): Boolean {
        var changed = false

        database.withTransaction {
            val existingReal = companyDao.getAllReal()
                .filter { it.remoteId != null }
                .associateBy { it.remoteId!! }
            var nextCompanyId = maxOf(companyDao.getMaxId() ?: 0L, REAL_COMPANY_ID_FLOOR) + 1L
            val activeRemoteIds = HashSet<String>(remoteCompanies.size)

            for (remote in remoteCompanies) {
                activeRemoteIds.add(remote.remoteId)
                val existing = existingReal[remote.remoteId]
                val localId = existing?.id ?: nextCompanyId++
                if (existing == null ||
                    existing.name != remote.displayName ||
                    existing.active != remote.active
                ) {
                    changed = true
                    companyDao.insertAll(
                        listOf(
                            CompanyEntity(
                                id = localId,
                                name = remote.displayName,
                                priceListEffectiveDate = "",
                                lastUpdatedTimestamp = remote.updatedAtEpochMs,
                                remoteId = remote.remoteId,
                                active = remote.active,
                                isDemo = false
                            )
                        )
                    )
                    if (existing != null) {
                        if (remote.active) {
                            rebuildFtsForCompany(localId, remote.displayName)
                        } else {
                            productDao.deleteFtsEntriesForCompany(localId)
                        }
                    }
                }
            }

            existingReal.forEach { (remoteId, existing) ->
                if (remoteId !in activeRemoteIds && existing.active) {
                    changed = true
                    companyDao.markInactiveById(existing.id)
                    productDao.deleteFtsEntriesForCompany(existing.id)
                }
            }
        }
        return changed
    }

    private suspend fun rebuildFtsForCompany(companyId: Long, companyName: String) {
        productDao.deleteFtsEntriesForCompany(companyId)
        var offset = 0
        while (true) {
            val page = productDao.getActiveRealProductsByCompanyPage(
                companyId = companyId,
                limit = ACTIVATION_BATCH_SIZE,
                offset = offset
            )
            if (page.isEmpty()) break
            val ftsEntries = page.map { p ->
                RemoteDtoMapper.buildFtsEntry(
                    rowId = p.id,
                    productName = p.productName,
                    productCode = p.productCode,
                    companyName = companyName,
                    category = p.category,
                    series = p.series,
                    description = p.description,
                    colour = p.colour,
                    currentRating = p.currentRating,
                    voltage = p.voltage
                )
            }
            productDao.insertFtsEntries(ftsEntries)
            offset += page.size
        }
    }

    private suspend fun clearStagingTables() {
        database.withTransaction {
            syncDao.clearStagingProducts()
            syncDao.clearStagingCompanies()
        }
    }

    private suspend fun <T> executeWithRetry(label: String, block: suspend () -> T): T {
        var lastError: Exception? = null
        repeat(maxRequestRetries) { attempt ->
            try {
                return block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e
                val shouldRetry = attempt < maxRequestRetries - 1 && isTransientException(e)
                if (!shouldRetry) throw e
                val delayMillis = retryDelayMs(attempt).coerceAtLeast(0L)
                safeLogWarn("Transient error on $label (attempt ${attempt + 1}/$maxRequestRetries), retrying in ${delayMillis}ms")
                if (delayMillis > 0L) delay(delayMillis)
            }
        }
        throw lastError ?: IOException("Request failed: $label")
    }

    private suspend fun recordFailure(message: String, isOffline: Boolean, retryable: Boolean) {
        lastAttemptFailedOffline = isOffline
        val now = clockMs()
        val existing = syncDao.getMetadata()
        if (existing != null) {
            syncDao.upsertMetadata(
                existing.copy(
                    lastErrorMessage = message,
                    lastAttemptTimestampMs = now
                )
            )
        } else {
            syncDao.upsertMetadata(
                SyncMetadataEntity(
                    id = SyncMetadataEntity.SINGLETON_ID,
                    catalogueVersion = -1L,
                    lastErrorMessage = message,
                    lastAttemptTimestampMs = now
                )
            )
        }
        _syncState.update {
            it.copy(
                phase = if (isOffline) SyncPhase.Offline else SyncPhase.Failed(message, retryable),
                lastErrorMessage = message
            )
        }
    }

    private fun isOfflineException(error: Throwable): Boolean =
        error is UnknownHostException ||
            error is ConnectException ||
            error is NoRouteToHostException ||
            error is SocketTimeoutException ||
            (error is SupabaseTransientAuthException && error.isOffline)

    private fun isTransientException(error: Throwable): Boolean = when (error) {
        is IOException -> true
        is HttpException -> error.code() == 429 || error.code() >= 500
        else -> false
    }

    private fun sanitizeErrorMessage(error: Throwable, isOffline: Boolean): String = when {
        isOffline -> "Offline — showing saved catalogue"
        error is HttpException -> "Server returned HTTP ${error.code()}"
        error is InvalidApiResponseException -> "Received invalid catalogue response"
        error is IOException -> "Network error while checking updates"
        else -> "Update failed — please try again"
    }

    private fun safeLogWarn(message: String) {
        try {
            Log.w(TAG, message)
        } catch (_: RuntimeException) {
            // Ignored in JVM unit tests
        }
    }

    private class SnapshotChangedException(message: String) : RuntimeException(message)

    companion object {
        private const val TAG = "VoltDexSync"
        private const val MAX_REQUEST_RETRIES = 3
        private const val MAX_SNAPSHOT_RETRIES = 3
        private const val ACTIVATION_BATCH_SIZE = 500
        private const val SQLITE_IN_CHUNK_SIZE = 500
        // Keep new real IDs strictly above synthetic demo IDs (1..10,000) so legacy demo favourites never collide.
        const val REAL_COMPANY_ID_FLOOR = 1_000L
        const val REAL_PRODUCT_ID_FLOOR = 100_000L
    }
}
