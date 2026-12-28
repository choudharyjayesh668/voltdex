package com.jayesh.voltdex.data.dao

import androidx.room.ColumnInfo

data class ProductIdMapping(
    val id: Long,
    @ColumnInfo(name = "remote_id")
    val remoteId: String
)

data class ProductSearchRow(
    val id: Long,
    @ColumnInfo(name = "company_id")
    val companyId: Long,
    @ColumnInfo(name = "company_name")
    val companyName: String,
    @ColumnInfo(name = "company_active")
    val companyActive: Boolean = true,
    @ColumnInfo(name = "product_name")
    val productName: String,
    @ColumnInfo(name = "product_code")
    val productCode: String,
    val category: String,
    val series: String,
    val description: String,
    val colour: String,
    @ColumnInfo(name = "current_rating")
    val currentRating: String,
    val voltage: String,
    @ColumnInfo(name = "module_count")
    val moduleCount: Int?,
    @ColumnInfo(name = "price_paise")
    val pricePaise: Long,
    @ColumnInfo(name = "price_type")
    val priceType: String,
    @ColumnInfo(name = "packing_quantity")
    val packingQuantity: Int,
    val unit: String,
    @ColumnInfo(name = "last_updated_timestamp")
    val lastUpdatedTimestamp: Long,
    @ColumnInfo(name = "thumbnail_url")
    val thumbnailUrl: String? = null,
    @ColumnInfo(name = "image_url")
    val imageUrl: String? = null,
    @ColumnInfo(name = "image_version")
    val imageVersion: Int = 1,
    @ColumnInfo(name = "remote_id")
    val remoteId: String? = null,
    val active: Boolean = true,
    @ColumnInfo(name = "is_demo")
    val isDemo: Boolean = false,
    @ColumnInfo(name = "catalogue_version")
    val catalogueVersion: Long = 0L
)

data class ProductDetailRow(
    val id: Long,
    @ColumnInfo(name = "company_id")
    val companyId: Long,
    @ColumnInfo(name = "company_name")
    val companyName: String,
    @ColumnInfo(name = "price_list_effective_date")
    val priceListEffectiveDate: String,
    @ColumnInfo(name = "company_active")
    val companyActive: Boolean = true,
    @ColumnInfo(name = "product_name")
    val productName: String,
    @ColumnInfo(name = "product_code")
    val productCode: String,
    val category: String,
    val series: String,
    val description: String,
    val colour: String,
    @ColumnInfo(name = "current_rating")
    val currentRating: String,
    val voltage: String,
    @ColumnInfo(name = "module_count")
    val moduleCount: Int?,
    @ColumnInfo(name = "price_paise")
    val pricePaise: Long,
    @ColumnInfo(name = "price_type")
    val priceType: String,
    @ColumnInfo(name = "packing_quantity")
    val packingQuantity: Int,
    val unit: String,
    @ColumnInfo(name = "last_updated_timestamp")
    val lastUpdatedTimestamp: Long,
    @ColumnInfo(name = "thumbnail_url")
    val thumbnailUrl: String? = null,
    @ColumnInfo(name = "image_url")
    val imageUrl: String? = null,
    @ColumnInfo(name = "image_version")
    val imageVersion: Int = 1,
    @ColumnInfo(name = "remote_id")
    val remoteId: String? = null,
    val active: Boolean = true,
    @ColumnInfo(name = "is_demo")
    val isDemo: Boolean = false,
    @ColumnInfo(name = "catalogue_version")
    val catalogueVersion: Long = 0L
)

data class CategoryCountRow(
    val category: String,
    @ColumnInfo(name = "product_count")
    val productCount: Int
)
