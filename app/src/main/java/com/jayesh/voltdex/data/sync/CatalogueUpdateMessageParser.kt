package com.jayesh.voltdex.data.sync

/**
 * Strict validator for silent FCM data-only catalogue update hints.
 *
 * Expected contract (all values are strings):
 * ```json
 * {
 *   "type": "catalogue_updated",
 *   "catalogueVersion": "17",
 *   "schemaVersion": "1"
 * }
 * ```
 *
 * The message is strictly a version hint; authoritative catalogue data is always
 * fetched from the configured VoltDex backend.
 */
object CatalogueUpdateMessageParser {
    const val KEY_TYPE = "type"
    const val KEY_CATALOGUE_VERSION = "catalogueVersion"
    const val KEY_SCHEMA_VERSION = "schemaVersion"

    const val EXPECTED_TYPE = "catalogue_updated"
    const val SUPPORTED_SCHEMA_VERSION = 1

    private val ALLOWED_KEYS = setOf(KEY_TYPE, KEY_CATALOGUE_VERSION, KEY_SCHEMA_VERSION)
    private val CANONICAL_NON_NEGATIVE_LONG = Regex("^(0|[1-9][0-9]*)$")

    sealed interface Result {
        data class Valid(val catalogueVersion: Long, val schemaVersion: Int) : Result
        data class Rejected(val reason: String) : Result
    }

    fun parse(data: Map<String, String>): Result {
        if (data.isEmpty()) {
            return Result.Rejected("Empty data payload")
        }

        val unexpectedKey = data.keys.firstOrNull { it !in ALLOWED_KEYS }
        if (unexpectedKey != null) {
            return Result.Rejected("Unexpected payload key")
        }

        val type = data[KEY_TYPE] ?: return Result.Rejected("Missing type")
        if (type != EXPECTED_TYPE) {
            return Result.Rejected("Unsupported message type")
        }

        val rawSchemaVersion = data[KEY_SCHEMA_VERSION]
            ?: return Result.Rejected("Missing schemaVersion")
        if (!CANONICAL_NON_NEGATIVE_LONG.matches(rawSchemaVersion)) {
            return Result.Rejected("Malformed schemaVersion")
        }
        val schemaVersion = rawSchemaVersion.toIntOrNull()
            ?: return Result.Rejected("Overflowing schemaVersion")
        if (schemaVersion != SUPPORTED_SCHEMA_VERSION) {
            return Result.Rejected("Unsupported schemaVersion")
        }

        val rawCatalogueVersion = data[KEY_CATALOGUE_VERSION]
            ?: return Result.Rejected("Missing catalogueVersion")
        if (!CANONICAL_NON_NEGATIVE_LONG.matches(rawCatalogueVersion)) {
            return Result.Rejected("Malformed catalogueVersion")
        }
        val catalogueVersion = rawCatalogueVersion.toLongOrNull()
            ?: return Result.Rejected("Overflowing catalogueVersion")
        if (catalogueVersion < 0L) {
            return Result.Rejected("Negative catalogueVersion")
        }

        return Result.Valid(
            catalogueVersion = catalogueVersion,
            schemaVersion = schemaVersion
        )
    }
}
