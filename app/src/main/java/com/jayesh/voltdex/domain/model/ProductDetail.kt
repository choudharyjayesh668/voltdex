package com.jayesh.voltdex.domain.model

data class ProductDetail(
    val product: Product,
    val priceListEffectiveDate: String
) {
    val isDemoData: Boolean
        get() = product.isDemoData

    val isAvailable: Boolean
        get() = product.isAvailable
}
