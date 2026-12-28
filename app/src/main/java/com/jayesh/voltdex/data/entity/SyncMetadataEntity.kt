package com.jayesh.voltdex.data.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "sync_metadata")
data class SyncMetadataEntity(
    @PrimaryKey
    val id: Int = SINGLETON_ID,
    @ColumnInfo(name = "catalogue_version")
    val catalogueVersion: Long = -1L,
    @ColumnInfo(name = "last_sync_timestamp_ms")
    val lastSyncTimestampMs: Long? = null,
    @ColumnInfo(name = "last_published_at")
    val lastPublishedAt: String? = null,
    @ColumnInfo(name = "last_change_summary")
    val lastChangeSummary: String? = null,
    @ColumnInfo(name = "real_catalogue_activated")
    val realCatalogueActivated: Boolean = false,
    @ColumnInfo(name = "synced_backend_url")
    val syncedBackendUrl: String? = null,
    @ColumnInfo(name = "last_error_message")
    val lastErrorMessage: String? = null,
    @ColumnInfo(name = "last_attempt_timestamp_ms")
    val lastAttemptTimestampMs: Long? = null,
    @ColumnInfo(name = "last_company_sync_timestamp_ms")
    val lastCompanySyncTimestampMs: Long? = null
) {
    companion object {
        const val SINGLETON_ID = 1
    }
}
