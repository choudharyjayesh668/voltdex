package com.jayesh.voltdex.domain.model

data class ProductDetail(
    val product: Product,
    val priceListEffectiveDate: String
) {
    val isDemoData: Boolean
        get() = product.priceType.contains("DEMO", ignoreCase = true)
}
