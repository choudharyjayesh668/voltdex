package com.jayesh.voltdex.data.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "products",
    foreignKeys = [
        ForeignKey(
            entity = CompanyEntity::class,
            parentColumns = ["id"],
            childColumns = ["company_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["company_id"]),
        Index(value = ["product_code"]),
        Index(value = ["category"]),
        Index(value = ["company_id", "product_code", "colour"]),
        Index(value = ["remote_id"], unique = true),
        Index(value = ["active"]),
        Index(value = ["is_demo"])
    ]
)
data class ProductEntity(
    @PrimaryKey
    val id: Long,
    @ColumnInfo(name = "company_id")
    val companyId: Long,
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
    @ColumnInfo(name = "image_version", defaultValue = "1")
    val imageVersion: Int = 1,
    @ColumnInfo(name = "remote_id")
    val remoteId: String? = null,
    @ColumnInfo(name = "active", defaultValue = "1")
    val active: Boolean = true,
    @ColumnInfo(name = "is_demo", defaultValue = "0")
    val isDemo: Boolean = false,
    @ColumnInfo(name = "catalogue_version", defaultValue = "0")
    val catalogueVersion: Long = 0L,
    @ColumnInfo(name = "updated_at_epoch_ms", defaultValue = "0")
    val updatedAtEpochMs: Long = 0L
)
