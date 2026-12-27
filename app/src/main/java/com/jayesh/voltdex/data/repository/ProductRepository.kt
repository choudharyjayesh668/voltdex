package com.jayesh.voltdex.data.repository

import android.util.Log
import androidx.room.withTransaction
import com.jayesh.voltdex.data.dao.ProductDetailRow
import com.jayesh.voltdex.data.dao.ProductSearchRow
import com.jayesh.voltdex.data.local.DemoDataGenerator
import com.jayesh.voltdex.data.local.ProductFilterQueryBuilder
import com.jayesh.voltdex.data.local.VoltDexDatabase
import com.jayesh.voltdex.domain.model.CatalogueInfo
import com.jayesh.voltdex.domain.model.CategorySummary
import com.jayesh.voltdex.domain.model.Company
import com.jayesh.voltdex.domain.model.PagedSearchResult
import com.jayesh.voltdex.domain.model.Product
import com.jayesh.voltdex.domain.model.ProductDetail
import com.jayesh.voltdex.domain.model.SearchFilter
import com.jayesh.voltdex.domain.model.SearchResult
import com.jayesh.voltdex.utils.SearchQueryBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.system.measureTimeMillis

class ProductRepository(
    private val database: VoltDexDatabase
) {
    private val companyDao = database.companyDao()
    private val productDao = database.productDao()

    /**
     * Seeds the database once inside a single transaction using batched inserts.
     * Safe to call on every app launch; does nothing if already populated.
     */
    suspend fun ensureSeeded() = withContext(Dispatchers.IO) {
        if (productDao.count() > 0 && companyDao.count() > 0) {
            return@withContext
        }

        val companies = DemoDataGenerator.generateCompanies()
        val (products, ftsEntries) = DemoDataGenerator.generateProductsAndFts()

        database.withTransaction {
            if (companyDao.count() == 0) {
                companyDao.insertAll(companies)
            }
            if (productDao.count() == 0) {
                products.chunked(BATCH_SIZE).forEach { batch ->
                    productDao.insertProducts(batch)
                }
                ftsEntries.chunked(BATCH_SIZE).forEach { batch ->
                    productDao.insertFtsEntries(batch)
                }
            }
        }
    }

    suspend fun getCounts(): Pair<Int, Int> = withContext(Dispatchers.IO) {
        productDao.count() to companyDao.count()
    }

    suspend fun getCompanies(): List<Company> = withContext(Dispatchers.IO) {
        companyDao.getAll().map { entity ->
            Company(
                id = entity.id,
                name = entity.name,
                priceListEffectiveDate = entity.priceListEffectiveDate,
                lastUpdatedTimestamp = entity.lastUpdatedTimestamp
            )
        }
    }

    suspend fun getCategories(): List<CategorySummary> = withContext(Dispatchers.IO) {
        productDao.getDistinctCategories().map { row ->
            CategorySummary(name = row.category, productCount = row.productCount)
        }
    }

    suspend fun getColours(): List<String> = withContext(Dispatchers.IO) {
        productDao.getDistinctColours()
    }

    suspend fun getCatalogueInfo(): CatalogueInfo = withContext(Dispatchers.IO) {
        val totalProducts = productDao.count()
        val totalCompanies = companyDao.count()
        val effectiveDates = companyDao.getDistinctEffectiveDates()
        CatalogueInfo(
            totalProducts = totalProducts,
            totalCompanies = totalCompanies,
            datasetType = "Synthetic Demo Dataset",
            effectiveDates = effectiveDates
        )
    }

    suspend fun getProductDetail(productId: Long): ProductDetail? = withContext(Dispatchers.IO) {
        productDao.getProductDetailById(productId)?.toDetail()
    }

    suspend fun getSavedProducts(
        savedIds: Collection<Long>,
        rawQuery: String = ""
    ): List<Product> = withContext(Dispatchers.IO) {
        if (savedIds.isEmpty()) return@withContext emptyList()
        val orderedIds = savedIds.toList()

        val rows: List<ProductSearchRow> = if (rawQuery.isBlank()) {
            orderedIds.chunked(SQLITE_IN_CHUNK_SIZE).flatMap { chunk ->
                productDao.getProductsByIds(chunk)
            }
        } else {
            val ftsQuery = SearchQueryBuilder.buildFtsQuery(rawQuery)
            if (ftsQuery.isEmpty()) {
                emptyList()
            } else {
                try {
                    orderedIds.chunked(SQLITE_IN_CHUNK_SIZE).flatMap { chunk ->
                        productDao.searchProductsByIds(ftsQuery, chunk)
                    }
                } catch (_: Exception) {
                    emptyList()
                }
            }
        }

        val byId = rows.associateBy { it.id }
        orderedIds.mapNotNull { id -> byId[id]?.toDomain() }
    }

    suspend fun search(rawQuery: String, limit: Int = DEFAULT_LIMIT): SearchResult =
        withContext(Dispatchers.IO) {
            var rows: List<ProductSearchRow> = emptyList()
            val elapsedMs = measureTimeMillis {
                rows = if (rawQuery.isBlank()) {
                    productDao.getSampleProducts(limit)
                } else {
                    val ftsQuery = SearchQueryBuilder.buildFtsQuery(rawQuery)
                    if (ftsQuery.isEmpty()) {
                        emptyList()
                    } else {
                        try {
                            productDao.searchProducts(ftsQuery, limit)
                        } catch (_: Exception) {
                            emptyList()
                        }
                    }
                }
            }
            logSearchTiming(rawQuery, rows.size, rows.size, elapsedMs)
            SearchResult(
                query = rawQuery,
                products = rows.map { it.toDomain() },
                executionTimeMs = elapsedMs
            )
        }

    /**
     * Executes filtered, sorted, and paginated search against the complete dataset.
     * Existing FTS4 tokenization and default ranking are preserved untouched.
     */
    suspend fun searchPaged(
        rawQuery: String,
        filter: SearchFilter = SearchFilter(),
        limit: Int = PAGE_SIZE,
        offset: Int = 0
    ): PagedSearchResult = withContext(Dispatchers.IO) {
        val ftsQuery = if (rawQuery.isBlank()) "" else SearchQueryBuilder.buildFtsQuery(rawQuery)
        if (rawQuery.isNotBlank() && ftsQuery.isEmpty()) {
            return@withContext PagedSearchResult(
                query = rawQuery,
                products = emptyList(),
                totalCount = 0,
                hasMore = false,
                executionTimeMs = 0L
            )
        }

        var rows: List<ProductSearchRow> = emptyList()
        var totalCount = 0
        val elapsedMs = measureTimeMillis {
            try {
                val countQuery = ProductFilterQueryBuilder.buildCountQuery(ftsQuery, filter)
                totalCount = productDao.countFilteredProducts(countQuery)
                if (totalCount > 0 && offset < totalCount) {
                    val pageQuery = ProductFilterQueryBuilder.buildPageQuery(
                        ftsQuery = ftsQuery,
                        filter = filter,
                        limit = limit,
                        offset = offset
                    )
                    rows = productDao.searchFilteredProducts(pageQuery)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Search query failed safely", e)
                rows = emptyList()
                totalCount = 0
            }
        }

        logSearchTiming(rawQuery, rows.size, totalCount, elapsedMs)
        PagedSearchResult(
            query = rawQuery,
            products = rows.map { it.toDomain() },
            totalCount = totalCount,
            hasMore = offset + rows.size < totalCount,
            executionTimeMs = elapsedMs
        )
    }

    private fun logSearchTiming(query: String, returned: Int, total: Int, elapsedMs: Long) {
        try {
            Log.d(TAG, "Search query='$query' returned=$returned total=$total latency=${elapsedMs}ms")
        } catch (_: RuntimeException) {
            // Safe when invoked in pure JVM unit tests where android.util.Log is stubbed.
        }
    }

    private fun ProductSearchRow.toDomain(): Product = Product(
        id = id,
        companyId = companyId,
        companyName = companyName,
        productName = productName,
        productCode = productCode,
        category = category,
        series = series,
        description = description,
        colour = colour,
        currentRating = currentRating,
        voltage = voltage,
        moduleCount = moduleCount,
        pricePaise = pricePaise,
        priceType = priceType,
        packingQuantity = packingQuantity,
        unit = unit,
        lastUpdatedTimestamp = lastUpdatedTimestamp,
        thumbnailUrl = thumbnailUrl,
        imageUrl = imageUrl,
        imageVersion = imageVersion
    )

    private fun ProductDetailRow.toDetail(): ProductDetail = ProductDetail(
        product = Product(
            id = id,
            companyId = companyId,
            companyName = companyName,
            productName = productName,
            productCode = productCode,
            category = category,
            series = series,
            description = description,
            colour = colour,
            currentRating = currentRating,
            voltage = voltage,
            moduleCount = moduleCount,
            pricePaise = pricePaise,
            priceType = priceType,
            packingQuantity = packingQuantity,
            unit = unit,
            lastUpdatedTimestamp = lastUpdatedTimestamp,
            thumbnailUrl = thumbnailUrl,
            imageUrl = imageUrl,
            imageVersion = imageVersion
        ),
        priceListEffectiveDate = priceListEffectiveDate
    )

    companion object {
        private const val TAG = "VoltDexSearch"
        private const val BATCH_SIZE = 500
        private const val SQLITE_IN_CHUNK_SIZE = 500
        const val DEFAULT_LIMIT = 100
        const val PAGE_SIZE = 40
    }
}
