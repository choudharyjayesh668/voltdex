package com.jayesh.voltdex.data.remote.dto

import com.google.gson.annotations.SerializedName
import java.math.BigDecimal

data class HealthResponseDto(
    @SerializedName("status")
    val status: String?,
    @SerializedName("timestamp")
    val timestamp: String?
)

data class CatalogueVersionResponseDto(
    @SerializedName("version")
    val version: Long?,
    @SerializedName("publishedAt")
    val publishedAt: String?,
    @SerializedName("changeSummary")
    val changeSummary: String?
)

data class CompanyResponseDto(
    @SerializedName("id")
    val id: String?,
    @SerializedName("displayName")
    val displayName: String?,
    @SerializedName("active")
    val active: Boolean?,
    @SerializedName("updatedAt")
    val updatedAt: String?
)

data class ProductVariantResponseDto(
    @SerializedName("id")
    val id: String?,
    @SerializedName("companyId")
    val companyId: String?,
    @SerializedName("companyName")
    val companyName: String?,
    @SerializedName("productCode")
    val productCode: String?,
    @SerializedName("productName")
    val productName: String?,
    @SerializedName("category")
    val category: String?,
    @SerializedName("series")
    val series: String?,
    @SerializedName("description")
    val description: String?,
    @SerializedName("colour")
    val colour: String?,
    @SerializedName("currentRating")
    val currentRating: String?,
    @SerializedName("voltage")
    val voltage: String?,
    @SerializedName("modules")
    val modules: Int?,
    @SerializedName("priceInr")
    val priceInr: BigDecimal?,
    @SerializedName("priceType")
    val priceType: String?,
    @SerializedName("unit")
    val unit: String?,
    @SerializedName("packQuantity")
    val packQuantity: Int?,
    @SerializedName("thumbnailUrl")
    val thumbnailUrl: String?,
    @SerializedName("imageUrl")
    val imageUrl: String?,
    @SerializedName("imageVersion")
    val imageVersion: Int?,
    @SerializedName("active")
    val active: Boolean?,
    @SerializedName("catalogueVersion")
    val catalogueVersion: Long?,
    @SerializedName("createdAt")
    val createdAt: String?,
    @SerializedName("updatedAt")
    val updatedAt: String?
)

data class PagedResponseDto<T>(
    @SerializedName("items")
    val items: List<T>?,
    @SerializedName("page")
    val page: Int?,
    @SerializedName("size")
    val size: Int?,
    @SerializedName("totalElements")
    val totalElements: Long?,
    @SerializedName("totalPages")
    val totalPages: Int?,
    @SerializedName("hasNext")
    val hasNext: Boolean?
)

data class ProductChangeResponseDto(
    @SerializedName("changeType")
    val changeType: String?,
    @SerializedName("version")
    val version: Long?,
    @SerializedName("variant")
    val variant: ProductVariantResponseDto?
)

data class CatalogueChangesResponseDto(
    @SerializedName("sinceVersion")
    val sinceVersion: Long?,
    @SerializedName("currentVersion")
    val currentVersion: Long?,
    @SerializedName("changes")
    val changes: List<ProductChangeResponseDto>?,
    @SerializedName("page")
    val page: Int?,
    @SerializedName("size")
    val size: Int?,
    @SerializedName("totalElements")
    val totalElements: Long?,
    @SerializedName("totalPages")
    val totalPages: Int?,
    @SerializedName("hasNext")
    val hasNext: Boolean?
)
