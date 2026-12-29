package com.jayesh.voltdex.data.supabase

import com.google.gson.JsonObject
import com.google.gson.annotations.SerializedName
import com.google.gson.reflect.TypeToken
import com.jayesh.voltdex.data.entity.StagingCompanyEntity
import com.jayesh.voltdex.data.entity.StagingProductEntity
import com.jayesh.voltdex.data.remote.dto.CatalogueVersionResponseDto
import com.jayesh.voltdex.data.remote.dto.CompanyResponseDto
import com.jayesh.voltdex.data.sync.InvalidApiResponseException
import com.jayesh.voltdex.data.sync.RemoteDtoMapper
import com.jayesh.voltdex.utils.MoneyConverter
import java.math.BigDecimal

/**
 * Supabase RPC-backed catalogue reader using deterministic keyset cursor pagination
 * (`(catalogue_version ASC, id ASC)` for changes, `id ASC` for full snapshots).
 */
class SupabaseCatalogueDataSource(
    private val rpcClient: SupabaseRpcClient
) {
    data class RpcVersionRow(
        @SerializedName("version") val version: Long?,
        @SerializedName("published_at") val publishedAt: String?,
        @SerializedName("change_summary") val changeSummary: String?
    )

    data class RpcCompanyRow(
        @SerializedName("id") val id: String?,
        @SerializedName("display_name") val displayName: String?,
        @SerializedName("active") val active: Boolean?,
        @SerializedName("updated_at") val updatedAt: String?
    )

    data class RpcProductRow(
        @SerializedName("change_type") val changeType: String? = null,
        @SerializedName("version") val version: Long? = null,
        @SerializedName("id") val id: String?,
        @SerializedName("company_id") val companyId: String?,
        @SerializedName("company_name") val companyName: String?,
        @SerializedName("product_code") val productCode: String?,
        @SerializedName("product_name") val productName: String?,
        @SerializedName("category") val category: String?,
        @SerializedName("series") val series: String?,
        @SerializedName("description") val description: String?,
        @SerializedName("colour") val colour: String?,
        @SerializedName("current_rating") val currentRating: String?,
        @SerializedName("voltage") val voltage: String?,
        @SerializedName("modules") val modules: Int?,
        @SerializedName("price_inr") val priceInr: BigDecimal?,
        @SerializedName("price_type") val priceType: String?,
        @SerializedName("unit") val unit: String?,
        @SerializedName("pack_quantity") val packQuantity: Int?,
        @SerializedName("thumbnail_url") val thumbnailUrl: String?,
        @SerializedName("image_url") val imageUrl: String?,
        @SerializedName("image_version") val imageVersion: Int?,
        @SerializedName("active") val active: Boolean?,
        @SerializedName("catalogue_version") val catalogueVersion: Long?,
        @SerializedName("created_at") val createdAt: String?,
        @SerializedName("updated_at") val updatedAt: String?
    )

    suspend fun getCatalogueVersion(): CatalogueVersionResponseDto {
        val listType = object : TypeToken<List<RpcVersionRow>>() {}.type
        val rows: List<RpcVersionRow> = rpcClient.callRpc("get_catalogue_version", JsonObject(), listType)
        val first = rows.firstOrNull()
            ?: return CatalogueVersionResponseDto(version = 0L, publishedAt = null, changeSummary = null)
        return CatalogueVersionResponseDto(
            version = first.version,
            publishedAt = first.publishedAt,
            changeSummary = first.changeSummary
        )
    }

    suspend fun getActiveCompanies(): List<StagingCompanyEntity> {
        val listType = object : TypeToken<List<RpcCompanyRow>>() {}.type
        val rows: List<RpcCompanyRow> = rpcClient.callRpc("list_active_companies", JsonObject(), listType)
        return rows.map {
            RemoteDtoMapper.mapCompany(
                CompanyResponseDto(
                    id = it.id,
                    displayName = it.displayName,
                    active = it.active,
                    updatedAt = it.updatedAt
                )
            )
        }
    }

    suspend fun getProductsCount(): Long {
        val countType = object : TypeToken<Long>() {}.type
        return rpcClient.callRpc("get_products_count", JsonObject(), countType)
    }

    suspend fun getProductsPage(afterId: String?, limit: Int = 100): List<StagingProductEntity> {
        val params = JsonObject().apply {
            if (!afterId.isNullOrBlank()) addProperty("p_after_id", afterId)
            addProperty("p_limit", limit.coerceIn(1, 100))
        }
        val listType = object : TypeToken<List<RpcProductRow>>() {}.type
        val rows: List<RpcProductRow> = rpcClient.callRpc("get_products_page", params, listType)
        return rows.map { mapRpcProduct(it, expectedActive = true) }
    }

    suspend fun getProductChangesCount(sinceVersion: Long, upToVersion: Long): Long {
        val params = JsonObject().apply {
            addProperty("p_since_version", sinceVersion)
            addProperty("p_up_to_version", upToVersion)
        }
        val countType = object : TypeToken<Long>() {}.type
        return rpcClient.callRpc("get_product_changes_count", params, countType)
    }

    suspend fun getProductChangesPage(
        sinceVersion: Long,
        upToVersion: Long,
        afterVersion: Long?,
        afterId: String?,
        limit: Int = 100
    ): List<StagingProductEntity> {
        val params = JsonObject().apply {
            addProperty("p_since_version", sinceVersion)
            addProperty("p_up_to_version", upToVersion)
            if (afterVersion != null) addProperty("p_after_version", afterVersion)
            if (!afterId.isNullOrBlank()) addProperty("p_after_id", afterId)
            addProperty("p_limit", limit.coerceIn(1, 100))
        }
        val listType = object : TypeToken<List<RpcProductRow>>() {}.type
        val rows: List<RpcProductRow> = rpcClient.callRpc("get_product_changes_cursor", params, listType)
        return rows.map { row ->
            val type = row.changeType?.uppercase()
                ?: throw InvalidApiResponseException("Change row missing change_type")
            val version = row.version
                ?: throw InvalidApiResponseException("Change row missing version")
            if (version <= sinceVersion || version > upToVersion) {
                throw InvalidApiResponseException("Change version $version outside ($sinceVersion, $upToVersion]")
            }
            val expectedActive = when (type) {
                "UPSERT" -> true
                "RETIRED" -> false
                else -> throw InvalidApiResponseException("Unknown change_type: $type")
            }
            val entity = mapRpcProduct(row, expectedActive = expectedActive)
            if (entity.catalogueVersion != version) {
                throw InvalidApiResponseException("Variant version mismatch in change feed")
            }
            entity
        }
    }

    private fun mapRpcProduct(
        row: RpcProductRow,
        expectedActive: Boolean?
    ): StagingProductEntity {
        val remoteId = RemoteDtoMapper.normalizeUuid(row.id, "variant.id")
        val companyId = row.companyId?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw InvalidApiResponseException("Missing company_id")
        val companyName = row.companyName?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw InvalidApiResponseException("Missing company_name")
        val productCode = row.productCode?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw InvalidApiResponseException("Missing product_code")
        val productName = row.productName?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw InvalidApiResponseException("Missing product_name")
        val category = row.category?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw InvalidApiResponseException("Missing category")
        val priceInr = row.priceInr
            ?: throw InvalidApiResponseException("Missing price_inr")
        val pricePaise = try {
            MoneyConverter.inrToPaise(priceInr)
        } catch (e: IllegalArgumentException) {
            throw InvalidApiResponseException("Invalid price_inr: ${e.message}", e)
        }
        val priceType = row.priceType?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw InvalidApiResponseException("Missing price_type")
        val unit = row.unit?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw InvalidApiResponseException("Missing unit")
        val packQty = row.packQuantity ?: throw InvalidApiResponseException("Missing pack_quantity")
        if (packQty <= 0) throw InvalidApiResponseException("Invalid pack_quantity: $packQty")
        val imageVersion = row.imageVersion ?: 1
        if (imageVersion < 1) throw InvalidApiResponseException("Invalid image_version: $imageVersion")
        val active = row.active ?: throw InvalidApiResponseException("Missing active flag")
        if (expectedActive != null && active != expectedActive) {
            throw InvalidApiResponseException("Inconsistent active flag ($active != $expectedActive)")
        }
        val catalogueVersion = row.catalogueVersion
            ?: throw InvalidApiResponseException("Missing catalogue_version")
        val updatedAtMs = parseFlexibleUtcMillis(row.updatedAt, "variant.updated_at")

        return StagingProductEntity(
            remoteId = remoteId,
            companyRemoteId = companyId,
            companyName = companyName,
            productName = productName,
            productCode = productCode,
            category = category,
            series = row.series?.trim().orEmpty(),
            description = row.description?.trim().orEmpty(),
            colour = row.colour?.trim().orEmpty(),
            currentRating = row.currentRating?.trim().orEmpty(),
            voltage = row.voltage?.trim().orEmpty(),
            moduleCount = row.modules?.takeIf { it > 0 },
            pricePaise = pricePaise,
            priceType = priceType,
            packingQuantity = packQty,
            unit = unit,
            thumbnailUrl = row.thumbnailUrl?.trim()?.takeIf { it.isNotEmpty() },
            imageUrl = row.imageUrl?.trim()?.takeIf { it.isNotEmpty() },
            imageVersion = imageVersion,
            active = active,
            catalogueVersion = catalogueVersion,
            updatedAtEpochMs = updatedAtMs
        )
    }

    private fun parseFlexibleUtcMillis(raw: String?, field: String): Long {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) throw InvalidApiResponseException("Missing timestamp: $field")
        return try {
            java.time.OffsetDateTime.parse(text).toInstant().toEpochMilli()
        } catch (_: Exception) {
            RemoteDtoMapper.parseUtcInstantMillis(text, field)
        }
    }
}
