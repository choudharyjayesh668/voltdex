package com.jayesh.voltdex.data.sync

/**
 * High-level synchronization state observed by Compose screens without blocking offline search.
 */
sealed interface SyncPhase {
    data object Idle : SyncPhase
    data object Checking : SyncPhase
    data class Downloading(
        val isInitial: Boolean,
        val downloadedCount: Int,
        val totalCount: Int?
    ) : SyncPhase
    data object Activating : SyncPhase
    data object UpToDate : SyncPhase
    data object Offline : SyncPhase
    data object NotConfigured : SyncPhase
    data class Failed(val message: String, val retryable: Boolean) : SyncPhase
}

data class SyncUiState(
    val phase: SyncPhase = SyncPhase.Idle,
    val catalogueVersion: Long? = null,
    val lastPublishedAt: String? = null,
    val lastSyncTimestampMs: Long? = null,
    val isRealCatalogue: Boolean = false,
    val lastErrorMessage: String? = null
) {
    val isSyncing: Boolean
        get() = phase is SyncPhase.Checking || phase is SyncPhase.Downloading || phase is SyncPhase.Activating
}

sealed interface SyncResult {
    data class InitialSyncComplete(val version: Long, val productCount: Int) : SyncResult
    data class IncrementalSyncComplete(val fromVersion: Long, val toVersion: Long, val appliedCount: Int) : SyncResult
    data class UpToDate(val version: Long) : SyncResult
    data class Offline(val reason: String) : SyncResult
    data class ConflictRetryLater(val reason: String) : SyncResult
    data class Failed(val reason: String, val retryable: Boolean) : SyncResult
    data object NotConfigured : SyncResult
    data object NotAuthenticated : SyncResult
    data object AlreadyRunning : SyncResult
}

/**
 * Extension point for push-based version hints (Firebase Cloud Messaging).
 */
interface CatalogueSyncTrigger {
    fun onRemoteVersionHint(versionHint: Long)
    fun onRemoteMessagesDeleted() {}
}
