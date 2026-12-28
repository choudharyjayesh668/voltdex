package com.jayesh.voltdex.data.remote

import com.jayesh.voltdex.data.remote.dto.CatalogueChangesResponseDto
import com.jayesh.voltdex.data.remote.dto.CatalogueVersionResponseDto
import com.jayesh.voltdex.data.remote.dto.CompanyResponseDto
import com.jayesh.voltdex.data.remote.dto.HealthResponseDto
import com.jayesh.voltdex.data.remote.dto.PagedResponseDto
import com.jayesh.voltdex.data.remote.dto.ProductVariantResponseDto
import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Query

/**
 * Strictly read-only public catalogue API matching VoltDex Spring Boot backend `/api/v1`.
 * No authentication headers, admin routes, or write endpoints are permitted on Android.
 */
interface VoltDexCatalogueApi {
    @GET("api/v1/health")
    suspend fun getHealth(): HealthResponseDto

    @GET("api/v1/catalogue/version")
    suspend fun getCatalogueVersion(): CatalogueVersionResponseDto

    @GET("api/v1/companies")
    suspend fun getCompanies(): List<CompanyResponseDto>

    @GET("api/v1/products")
    suspend fun getProducts(
        @Query("page") page: Int,
        @Query("size") size: Int = MAX_PAGE_SIZE
    ): PagedResponseDto<ProductVariantResponseDto>

    @GET("api/v1/products/{variantId}")
    suspend fun getProductById(
        @Path("variantId") variantId: String
    ): ProductVariantResponseDto

    @GET("api/v1/products/changes")
    suspend fun getProductChanges(
        @Query("sinceVersion") sinceVersion: Long,
        @Query("page") page: Int,
        @Query("size") size: Int = MAX_PAGE_SIZE
    ): CatalogueChangesResponseDto

    companion object {
        const val MAX_PAGE_SIZE = 100
    }
}
