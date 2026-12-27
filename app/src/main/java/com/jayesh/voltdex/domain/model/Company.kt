package com.jayesh.voltdex.domain.model

data class Company(
    val id: Long,
    val name: String,
    val priceListEffectiveDate: String,
    val lastUpdatedTimestamp: Long
)
