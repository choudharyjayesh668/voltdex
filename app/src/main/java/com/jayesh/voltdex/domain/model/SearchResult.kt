package com.jayesh.voltdex.domain.model

data class SearchResult(
    val query: String,
    val products: List<Product>,
    val executionTimeMs: Long
)
