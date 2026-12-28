package com.jayesh.voltdex.data.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "companies",
    indices = [
        Index(value = ["name"]),
        Index(value = ["remote_id"], unique = true)
    ]
)
data class CompanyEntity(
    @PrimaryKey
    val id: Long,
    val name: String,
    @ColumnInfo(name = "price_list_effective_date")
    val priceListEffectiveDate: String,
    @ColumnInfo(name = "last_updated_timestamp")
    val lastUpdatedTimestamp: Long,
    @ColumnInfo(name = "remote_id")
    val remoteId: String? = null,
    @ColumnInfo(name = "active", defaultValue = "1")
    val active: Boolean = true,
    @ColumnInfo(name = "is_demo", defaultValue = "0")
    val isDemo: Boolean = false
)
