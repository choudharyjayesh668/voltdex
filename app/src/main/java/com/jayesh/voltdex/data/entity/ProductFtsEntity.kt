package com.jayesh.voltdex.data.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Fts4
import androidx.room.FtsOptions
import androidx.room.PrimaryKey

/**
 * Full-text search index table synchronized with [ProductEntity] and [CompanyEntity].
 * rowid matches ProductEntity.id for direct joins.
 */
@Fts4(tokenizer = FtsOptions.TOKENIZER_SIMPLE)
@Entity(tableName = "products_fts")
data class ProductFtsEntity(
    @PrimaryKey
    @ColumnInfo(name = "rowid")
    val rowId: Long,
    @ColumnInfo(name = "product_name")
    val productName: String,
    @ColumnInfo(name = "product_code")
    val productCode: String,
    @ColumnInfo(name = "company_name")
    val companyName: String,
    val category: String,
    val series: String,
    val description: String,
    val colour: String,
    @ColumnInfo(name = "current_rating")
    val currentRating: String,
    val voltage: String
)
