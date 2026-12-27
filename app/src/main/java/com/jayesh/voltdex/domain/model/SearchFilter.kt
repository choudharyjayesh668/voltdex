package com.jayesh.voltdex.domain.model

enum class SortOption(val label: String) {
    DEFAULT("Relevance"),
    PRICE_LOW_TO_HIGH("Price: Low to High"),
    PRICE_HIGH_TO_LOW("Price: High to Low"),
    NAME_ASC("Name: A to Z")
}

enum class PriceRangePreset(
    val label: String,
    val minPaise: Long?,
    val maxPaise: Long?
) {
    UNDER_100("Under ₹100", null, 10_000L),
    FROM_100_TO_500("₹100 – ₹500", 10_000L, 50_000L),
    FROM_500_TO_1500("₹500 – ₹1,500", 50_000L, 150_000L),
    FROM_1500_TO_5000("₹1,500 – ₹5,000", 150_000L, 500_000L),
    ABOVE_5000("Above ₹5,000", 500_000L, null)
}

data class SearchFilter(
    val companyId: Long? = null,
    val companyName: String? = null,
    val category: String? = null,
    val colour: String? = null,
    val minPricePaise: Long? = null,
    val maxPricePaise: Long? = null,
    val pricePreset: PriceRangePreset? = null,
    val sortOption: SortOption = SortOption.DEFAULT
) {
    val effectiveMinPricePaise: Long?
        get() = pricePreset?.minPaise ?: minPricePaise

    val effectiveMaxPricePaise: Long?
        get() = pricePreset?.maxPaise ?: maxPricePaise

    val hasPriceFilter: Boolean
        get() = effectiveMinPricePaise != null || effectiveMaxPricePaise != null

    val hasActiveFilters: Boolean
        get() = companyId != null ||
            category != null ||
            colour != null ||
            hasPriceFilter ||
            sortOption != SortOption.DEFAULT

    val activeFilterCount: Int
        get() = listOf(
            companyId != null,
            category != null,
            colour != null,
            hasPriceFilter,
            sortOption != SortOption.DEFAULT
        ).count { it }
}

data class PagedSearchResult(
    val query: String,
    val products: List<Product>,
    val totalCount: Int,
    val hasMore: Boolean,
    val executionTimeMs: Long
)
