package com.jayesh.voltdex.data.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "staging_companies")
data class StagingCompanyEntity(
    @PrimaryKey
    @ColumnInfo(name = "remote_id")
    val remoteId: String,
    @ColumnInfo(name = "display_name")
    val displayName: String,
    val active: Boolean,
    @ColumnInfo(name = "updated_at_epoch_ms")
    val updatedAtEpochMs: Long
)

@Entity(tableName = "staging_products")
data class StagingProductEntity(
    @PrimaryKey
    @ColumnInfo(name = "remote_id")
    val remoteId: String,
    @ColumnInfo(name = "company_remote_id")
    val companyRemoteId: String,
    @ColumnInfo(name = "company_name")
    val companyName: String,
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
    @ColumnInfo(name = "thumbnail_url")
    val thumbnailUrl: String?,
    @ColumnInfo(name = "image_url")
    val imageUrl: String?,
    @ColumnInfo(name = "image_version")
    val imageVersion: Int,
    val active: Boolean,
    @ColumnInfo(name = "catalogue_version")
    val catalogueVersion: Long,
    @ColumnInfo(name = "updated_at_epoch_ms")
    val updatedAtEpochMs: Long
)
