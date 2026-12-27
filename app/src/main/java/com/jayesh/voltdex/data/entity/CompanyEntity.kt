package com.jayesh.voltdex.data.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "companies",
    indices = [Index(value = ["name"], unique = true)]
)
data class CompanyEntity(
    @PrimaryKey
    val id: Long,
    val name: String,
    @ColumnInfo(name = "price_list_effective_date")
    val priceListEffectiveDate: String,
    @ColumnInfo(name = "last_updated_timestamp")
    val lastUpdatedTimestamp: Long
)
