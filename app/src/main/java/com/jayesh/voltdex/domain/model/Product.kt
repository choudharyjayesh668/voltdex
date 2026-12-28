package com.jayesh.voltdex.domain.model

data class Product(
    val id: Long,
    val companyId: Long,
    val companyName: String,
    val productName: String,
    val productCode: String,
    val category: String,
    val series: String,
    val description: String,
    val colour: String,
    val currentRating: String,
    val voltage: String,
    val moduleCount: Int?,
    val pricePaise: Long,
    val priceType: String,
    val packingQuantity: Int,
    val unit: String,
    val lastUpdatedTimestamp: Long,
    val thumbnailUrl: String? = null,
    val imageUrl: String? = null,
    val imageVersion: Int = 1,
    val remoteId: String? = null,
    val isActive: Boolean = true,
    val isDemo: Boolean = false,
    val isCompanyActive: Boolean = true,
    val catalogueVersion: Long = 0L
) {
    val isDemoData: Boolean
        get() = isDemo || priceType.contains("DEMO", ignoreCase = true)

    val isAvailable: Boolean
        get() = isActive && isCompanyActive
}
