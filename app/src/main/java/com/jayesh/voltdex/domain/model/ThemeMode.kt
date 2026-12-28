package com.jayesh.voltdex.domain.model

enum class ThemeMode(val label: String) {
    SYSTEM("System default"),
    LIGHT("Light"),
    DARK("Dark");

    companion object {
        fun fromStored(value: String?): ThemeMode =
            entries.firstOrNull { it.name == value } ?: SYSTEM
    }
}

data class CatalogueInfo(
    val totalProducts: Int,
    val totalCompanies: Int,
    val datasetType: String,
    val effectiveDates: List<String>,
    val catalogueVersion: Long? = null,
    val lastSyncTimestampMs: Long? = null,
    val lastPublishedAt: String? = null,
    val isRealCatalogue: Boolean = false
)
