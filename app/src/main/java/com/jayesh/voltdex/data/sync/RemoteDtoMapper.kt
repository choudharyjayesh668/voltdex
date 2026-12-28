package com.jayesh.voltdex.data.sync

import com.jayesh.voltdex.data.entity.ProductFtsEntity
import com.jayesh.voltdex.data.entity.StagingCompanyEntity
import com.jayesh.voltdex.data.entity.StagingProductEntity
import com.jayesh.voltdex.data.remote.dto.CompanyResponseDto
import com.jayesh.voltdex.data.remote.dto.ProductChangeResponseDto
import com.jayesh.voltdex.data.remote.dto.ProductVariantResponseDto
import com.jayesh.voltdex.utils.MoneyConverter
import com.jayesh.voltdex.utils.SearchQueryBuilder
import java.time.Instant
import java.util.Locale
import java.util.UUID

class InvalidApiResponseException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

object RemoteDtoMapper {

    fun parseUtcInstantMillis(raw: String?, fieldName: String): Long {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) throw InvalidApiResponseException("Missing UTC timestamp: $fieldName")
        return try {
            Instant.parse(text).toEpochMilli()
        } catch (e: Exception) {
            throw InvalidApiResponseException("Invalid UTC timestamp for $fieldName: $text", e)
        }
    }

    fun normalizeUuid(raw: String?, fieldName: String): String {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) throw InvalidApiResponseException("Missing UUID: $fieldName")
        return try {
            UUID.fromString(text).toString().lowercase(Locale.ROOT)
        } catch (e: Exception) {
            throw InvalidApiResponseException("Invalid UUID for $fieldName: $text", e)
        }
    }

    fun mapCompany(dto: CompanyResponseDto): StagingCompanyEntity {
        val id = dto.id?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw InvalidApiResponseException("Company response missing id")
        val displayName = dto.displayName?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw InvalidApiResponseException("Company response missing displayName")
        val active = dto.active
            ?: throw InvalidApiResponseException("Company response missing active flag")
        val updatedAtMs = parseUtcInstantMillis(dto.updatedAt, "company.updatedAt")
        return StagingCompanyEntity(
            remoteId = id,
            displayName = displayName,
            active = active,
            updatedAtEpochMs = updatedAtMs
        )
    }

    fun mapProduct(
        dto: ProductVariantResponseDto,
        expectedActive: Boolean? = null
    ): StagingProductEntity {
        val remoteId = normalizeUuid(dto.id, "variant.id")
        val companyId = dto.companyId?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw InvalidApiResponseException("Product variant missing companyId")
        val companyName = dto.companyName?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw InvalidApiResponseException("Product variant missing companyName")
        val productCode = dto.productCode?.takeIf { it.isNotBlank() }?.trim()
            ?: throw InvalidApiResponseException("Product variant missing productCode")
        val productName = dto.productName?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw InvalidApiResponseException("Product variant missing productName")
        val category = dto.category?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw InvalidApiResponseException("Product variant missing category")
        val priceInr = dto.priceInr
            ?: throw InvalidApiResponseException("Product variant missing priceInr")
        val pricePaise = try {
            MoneyConverter.inrToPaise(priceInr)
        } catch (e: IllegalArgumentException) {
            throw InvalidApiResponseException("Invalid priceInr for $remoteId: ${e.message}", e)
        }
        val priceType = dto.priceType?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw InvalidApiResponseException("Product variant missing priceType")
        val unit = dto.unit?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw InvalidApiResponseException("Product variant missing unit")
        val packQty = dto.packQuantity
            ?: throw InvalidApiResponseException("Product variant missing packQuantity")
        if (packQty <= 0) {
            throw InvalidApiResponseException("Product variant has non-positive packQuantity: $packQty")
        }
        val imageVersion = dto.imageVersion ?: 1
        if (imageVersion < 1) {
            throw InvalidApiResponseException("Product variant has invalid imageVersion: $imageVersion")
        }
        val active = dto.active
            ?: throw InvalidApiResponseException("Product variant missing active flag")
        if (expectedActive != null && active != expectedActive) {
            throw InvalidApiResponseException(
                "Variant active flag ($active) inconsistent with expected state ($expectedActive)"
            )
        }
        val catalogueVersion = dto.catalogueVersion
            ?: throw InvalidApiResponseException("Product variant missing catalogueVersion")
        if (catalogueVersion < 0L) {
            throw InvalidApiResponseException("Product variant has negative catalogueVersion: $catalogueVersion")
        }
        val updatedAtMs = parseUtcInstantMillis(dto.updatedAt, "variant.updatedAt")

        return StagingProductEntity(
            remoteId = remoteId,
            companyRemoteId = companyId,
            companyName = companyName,
            productName = productName,
            productCode = productCode,
            category = category,
            series = dto.series?.trim().orEmpty(),
            description = dto.description?.trim().orEmpty(),
            colour = dto.colour?.trim().orEmpty(),
            currentRating = dto.currentRating?.trim().orEmpty(),
            voltage = dto.voltage?.trim().orEmpty(),
            moduleCount = dto.modules?.takeIf { it > 0 },
            pricePaise = pricePaise,
            priceType = priceType,
            packingQuantity = packQty,
            unit = unit,
            thumbnailUrl = dto.thumbnailUrl?.trim()?.takeIf { it.isNotEmpty() },
            imageUrl = dto.imageUrl?.trim()?.takeIf { it.isNotEmpty() },
            imageVersion = imageVersion,
            active = active,
            catalogueVersion = catalogueVersion,
            updatedAtEpochMs = updatedAtMs
        )
    }

    fun mapChange(
        dto: ProductChangeResponseDto,
        sinceVersion: Long,
        targetVersion: Long
    ): StagingProductEntity {
        val type = dto.changeType?.trim()?.uppercase(Locale.ROOT)
            ?: throw InvalidApiResponseException("Change entry missing changeType")
        val changeVersion = dto.version
            ?: throw InvalidApiResponseException("Change entry missing version")
        if (changeVersion <= sinceVersion || changeVersion > targetVersion) {
            throw InvalidApiResponseException(
                "Change version $changeVersion outside expected range ($sinceVersion, $targetVersion]"
            )
        }
        val variant = dto.variant
            ?: throw InvalidApiResponseException("Change entry missing variant payload")
        val mapped = when (type) {
            "UPSERT" -> mapProduct(variant, expectedActive = true)
            "RETIRED" -> mapProduct(variant, expectedActive = false)
            else -> throw InvalidApiResponseException("Unknown changeType: $type")
        }
        if (mapped.catalogueVersion != changeVersion) {
            throw InvalidApiResponseException(
                "Variant catalogueVersion (${mapped.catalogueVersion}) does not match change version ($changeVersion)"
            )
        }
        return mapped
    }

    fun buildFtsEntry(
        rowId: Long,
        productName: String,
        productCode: String,
        companyName: String,
        category: String,
        series: String,
        description: String,
        colour: String,
        currentRating: String,
        voltage: String
    ): ProductFtsEntity = ProductFtsEntity(
        rowId = rowId,
        productName = SearchQueryBuilder.normalizeForIndex(productName),
        productCode = SearchQueryBuilder.normalizeForIndex(productCode),
        companyName = SearchQueryBuilder.normalizeForIndex(companyName),
        category = SearchQueryBuilder.normalizeForIndex(category),
        series = SearchQueryBuilder.normalizeForIndex(series),
        description = SearchQueryBuilder.normalizeForIndex(description),
        colour = SearchQueryBuilder.normalizeForIndex(colour),
        currentRating = SearchQueryBuilder.normalizeForIndex(currentRating),
        voltage = SearchQueryBuilder.normalizeForIndex(voltage)
    )
}
