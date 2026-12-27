package com.jayesh.voltdex.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RawQuery
import androidx.sqlite.db.SupportSQLiteQuery
import com.jayesh.voltdex.data.entity.ProductEntity
import com.jayesh.voltdex.data.entity.ProductFtsEntity

@Dao
interface ProductDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertProducts(products: List<ProductEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertFtsEntries(entries: List<ProductFtsEntity>)

    @Query("DELETE FROM products_fts WHERE rowid = :productId")
    suspend fun deleteFtsEntry(productId: Long)

    @Query("DELETE FROM products WHERE id = :productId")
    suspend fun deleteProductById(productId: Long)

    @Query("SELECT COUNT(*) FROM products")
    suspend fun count(): Int

    @Query("SELECT COUNT(*) FROM products_fts")
    suspend fun ftsCount(): Int

    @Query("SELECT category, COUNT(*) AS product_count FROM products GROUP BY category ORDER BY category ASC")
    suspend fun getDistinctCategories(): List<CategoryCountRow>

    @Query("SELECT DISTINCT colour FROM products WHERE colour != '' ORDER BY colour ASC")
    suspend fun getDistinctColours(): List<String>

    @Query(
        """
        SELECT p.id,
               p.company_id,
               c.name AS company_name,
               c.price_list_effective_date,
               p.product_name,
               p.product_code,
               p.category,
               p.series,
               p.description,
               p.colour,
               p.current_rating,
               p.voltage,
               p.module_count,
               p.price_paise,
               p.price_type,
               p.packing_quantity,
               p.unit,
               p.last_updated_timestamp,
               p.thumbnail_url,
               p.image_url,
               p.image_version
        FROM products p
        INNER JOIN companies c ON c.id = p.company_id
        WHERE p.id = :productId
        LIMIT 1
        """
    )
    suspend fun getProductDetailById(productId: Long): ProductDetailRow?

    @Query(
        """
        SELECT p.id,
               p.company_id,
               c.name AS company_name,
               p.product_name,
               p.product_code,
               p.category,
               p.series,
               p.description,
               p.colour,
               p.current_rating,
               p.voltage,
               p.module_count,
               p.price_paise,
               p.price_type,
               p.packing_quantity,
               p.unit,
               p.last_updated_timestamp,
               p.thumbnail_url,
               p.image_url,
               p.image_version
        FROM products p
        INNER JOIN companies c ON c.id = p.company_id
        WHERE p.id IN (:ids)
        """
    )
    suspend fun getProductsByIds(ids: List<Long>): List<ProductSearchRow>

    @Query(
        """
        SELECT p.id,
               p.company_id,
               c.name AS company_name,
               p.product_name,
               p.product_code,
               p.category,
               p.series,
               p.description,
               p.colour,
               p.current_rating,
               p.voltage,
               p.module_count,
               p.price_paise,
               p.price_type,
               p.packing_quantity,
               p.unit,
               p.last_updated_timestamp,
               p.thumbnail_url,
               p.image_url,
               p.image_version
        FROM products_fts fts
        INNER JOIN products p ON p.id = fts.rowid
        INNER JOIN companies c ON c.id = p.company_id
        WHERE products_fts MATCH :ftsQuery
          AND p.id IN (:ids)
        ORDER BY p.id ASC
        """
    )
    suspend fun searchProductsByIds(ftsQuery: String, ids: List<Long>): List<ProductSearchRow>

    @Query(
        """
        SELECT p.id,
               p.company_id,
               c.name AS company_name,
               p.product_name,
               p.product_code,
               p.category,
               p.series,
               p.description,
               p.colour,
               p.current_rating,
               p.voltage,
               p.module_count,
               p.price_paise,
               p.price_type,
               p.packing_quantity,
               p.unit,
               p.last_updated_timestamp,
               p.thumbnail_url,
               p.image_url,
               p.image_version
        FROM products p
        INNER JOIN companies c ON c.id = p.company_id
        ORDER BY p.id ASC
        LIMIT :limit
        """
    )
    suspend fun getSampleProducts(limit: Int): List<ProductSearchRow>

    @Query(
        """
        SELECT p.id,
               p.company_id,
               c.name AS company_name,
               p.product_name,
               p.product_code,
               p.category,
               p.series,
               p.description,
               p.colour,
               p.current_rating,
               p.voltage,
               p.module_count,
               p.price_paise,
               p.price_type,
               p.packing_quantity,
               p.unit,
               p.last_updated_timestamp,
               p.thumbnail_url,
               p.image_url,
               p.image_version
        FROM products_fts fts
        INNER JOIN products p ON p.id = fts.rowid
        INNER JOIN companies c ON c.id = p.company_id
        WHERE products_fts MATCH :ftsQuery
        ORDER BY p.id ASC
        LIMIT :limit
        """
    )
    suspend fun searchProducts(ftsQuery: String, limit: Int): List<ProductSearchRow>

    @RawQuery
    suspend fun countFilteredProducts(query: SupportSQLiteQuery): Int

    @RawQuery
    suspend fun searchFilteredProducts(query: SupportSQLiteQuery): List<ProductSearchRow>
}
