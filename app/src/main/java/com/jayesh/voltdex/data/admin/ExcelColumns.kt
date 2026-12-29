package com.jayesh.voltdex.data.admin

import java.math.BigDecimal

/**
 * Exact header, limit, and enum definitions matching the legacy Spring Boot ExcelColumns contract.
 */
object ExcelColumns {
    const val CATALOGUE_SHEET_NAME = "Catalogue"
    const val INSTRUCTIONS_SHEET_NAME = "Instructions"

    const val VARIANT_KEY = "variant_key"
    const val PRODUCT_CODE = "product_code"
    const val PRODUCT_NAME = "product_name"
    const val CATEGORY = "category"
    const val SERIES = "series"
    const val DESCRIPTION = "description"
    const val COLOUR = "colour"
    const val CURRENT_RATING = "current_rating"
    const val VOLTAGE = "voltage"
    const val MODULES = "modules"
    const val PRICE_INR = "price_inr"
    const val PRICE_TYPE = "price_type"
    const val UNIT = "unit"
    const val PACK_QUANTITY = "pack_quantity"

    val ALL_COLUMNS = listOf(
        VARIANT_KEY, PRODUCT_CODE, PRODUCT_NAME, CATEGORY,
        SERIES, DESCRIPTION, COLOUR, CURRENT_RATING, VOLTAGE, MODULES,
        PRICE_INR, PRICE_TYPE, UNIT, PACK_QUANTITY
    )

    val REQUIRED_COLUMNS = setOf(
        VARIANT_KEY, PRODUCT_CODE, PRODUCT_NAME, CATEGORY,
        PRICE_INR, PRICE_TYPE, UNIT, PACK_QUANTITY
    )

    val OPTIONAL_COLUMNS = setOf(
        SERIES, DESCRIPTION, COLOUR, CURRENT_RATING, VOLTAGE, MODULES
    )

    val ALLOWED_PRICE_TYPES = setOf("MRP", "LP", "NET", "DEMO_MRP", "DEMO_LP")

    const val MAX_FILE_SIZE_BYTES = 25L * 1024L * 1024L
    const val MAX_ROWS = 60_000
    const val MAX_ZIP_ENTRIES = 2_000
    const val MAX_ZIP_ENTRY_BYTES = 100L * 1024L * 1024L
    const val MAX_TOTAL_UNCOMPRESSED_BYTES = 200L * 1024L * 1024L
    const val MIN_INFLATE_RATIO = 0.01

    const val MAX_VARIANT_KEY_LEN = 128
    const val MAX_PRODUCT_CODE_LEN = 100
    const val MAX_PRODUCT_NAME_LEN = 255
    const val MAX_CATEGORY_LEN = 120
    const val MAX_SERIES_LEN = 120
    const val MAX_DESCRIPTION_LEN = 10_000
    const val MAX_COLOUR_LEN = 80
    const val MAX_CURRENT_RATING_LEN = 40
    const val MAX_VOLTAGE_LEN = 40
    const val MAX_UNIT_LEN = 40
    val MAX_PRICE_INR = BigDecimal("9999999999.99")
}

data class ExcelNormalizedRow(
    val rowNumber: Int,
    val variantKey: String?,
    val productCode: String?,
    val productName: String?,
    val category: String?,
    val series: String?,
    val description: String?,
    val colour: String?,
    val currentRating: String?,
    val voltage: String?,
    val modules: String?,
    val priceInr: String?,
    val priceType: String?,
    val unit: String?,
    val packQuantity: String?
)

data class ExcelClientError(
    val rowNumber: Int,
    val columnName: String,
    val message: String
)

data class ExcelParseResult(
    val fileSha256: String,
    val presentOptionalColumns: List<String>,
    val totalDataRows: Int,
    val rows: List<ExcelNormalizedRow>,
    val clientErrors: List<ExcelClientError>,
    val headerValid: Boolean
)
