package com.jayesh.voltdex.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.Upsert
import androidx.sqlite.db.SupportSQLiteQuery
import com.jayesh.voltdex.data.entity.ProductEntity
import com.jayesh.voltdex.data.entity.ProductFtsEntity

@Dao
interface ProductDao {
    @Upsert
    suspend fun insertProducts(products: List<ProductEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertFtsEntries(entries: List<ProductFtsEntity>)

    @Query("DELETE FROM products_fts WHERE rowid = :productId")
    suspend fun deleteFtsEntry(productId: Long)

    @Query("DELETE FROM products_fts WHERE rowid IN (:productIds)")
    suspend fun deleteFtsEntries(productIds: List<Long>)

    @Query("DELETE FROM products_fts WHERE rowid IN (SELECT id FROM products WHERE is_demo = 1)")
    suspend fun deleteDemoFtsEntries()

    @Query("DELETE FROM products WHERE is_demo = 1")
    suspend fun deleteDemoProducts()

    @Query("DELETE FROM products_fts WHERE rowid IN (SELECT id FROM products WHERE company_id = :companyId)")
    suspend fun deleteFtsEntriesForCompany(companyId: Long)

    @Query("DELETE FROM products WHERE id = :productId")
    suspend fun deleteProductById(productId: Long)

    @Query("SELECT COUNT(*) FROM products p INNER JOIN companies c ON c.id = p.company_id WHERE p.active = 1 AND c.active = 1")
    suspend fun count(): Int

    @Query("SELECT COUNT(*) FROM products")
    suspend fun totalCount(): Int

    @Query("SELECT COUNT(*) FROM products_fts")
    suspend fun ftsCount(): Int

    @Query("SELECT COUNT(*) FROM products WHERE is_demo = 1")
    suspend fun countDemoProducts(): Int

    @Query("SELECT MAX(id) FROM products")
    suspend fun getMaxId(): Long?

    @Query("SELECT id, remote_id FROM products WHERE is_demo = 0 AND remote_id IS NOT NULL")
    suspend fun getRealIdMappings(): List<ProductIdMapping>

    @Query("SELECT id FROM products WHERE is_demo = 0 AND active = 1")
    suspend fun getActiveRealIds(): List<Long>

    @Query("SELECT id FROM products WHERE is_demo = 0 AND active = 1 AND company_id = :companyId")
    suspend fun getActiveRealIdsByCompany(companyId: Long): List<Long>

    @Query(
        """
        SELECT p.*
        FROM products p
        WHERE p.is_demo = 0 AND p.active = 1 AND p.company_id = :companyId
        ORDER BY p.id ASC
        LIMIT :limit OFFSET :offset
        """
    )
    suspend fun getActiveRealProductsByCompanyPage(
        companyId: Long,
        limit: Int,
        offset: Int
    ): List<ProductEntity>

    @Query("SELECT * FROM products WHERE remote_id = :remoteId LIMIT 1")
    suspend fun getByRemoteId(remoteId: String): ProductEntity?

    @Query("SELECT id, remote_id FROM products WHERE remote_id IN (:remoteIds)")
    suspend fun getIdMappingsByRemoteIds(remoteIds: List<String>): List<ProductIdMapping>

    @Query("UPDATE products SET active = 0 WHERE is_demo = 0 AND active = 1")
    suspend fun markAllRealInactive()

    @Query("UPDATE products SET active = 0 WHERE is_demo = 0 AND active = 1 AND id IN (:ids)")
    suspend fun markInactiveByIds(ids: List<Long>)

    @Query(
        """
        DELETE FROM products_fts
        WHERE rowid IN (
            SELECT p.id
            FROM products p
            WHERE p.is_demo = 0
              AND p.active = 1
              AND (
                  p.remote_id IS NULL
                  OR NOT EXISTS (
                      SELECT 1
                      FROM staging_products sp
                      WHERE sp.remote_id = p.remote_id
                        AND sp.active = 1
                  )
              )
        )
        """
    )
    suspend fun deleteFtsForProductsMissingFromStaging()

    @Query(
        """
        UPDATE products
        SET active = 0
        WHERE is_demo = 0
          AND active = 1
          AND (
              remote_id IS NULL
              OR NOT EXISTS (
                  SELECT 1
                  FROM staging_products sp
                  WHERE sp.remote_id = products.remote_id
                    AND sp.active = 1
              )
          )
        """
    )
    suspend fun retireProductsMissingFromStaging()

    @Query("DELETE FROM products_fts")
    suspend fun clearAllFtsEntries()

    @Query(
        """
        SELECT p.category, COUNT(*) AS product_count
        FROM products p
        INNER JOIN companies c ON c.id = p.company_id
        WHERE p.active = 1 AND c.active = 1
        GROUP BY p.category
        ORDER BY p.category ASC
        """
    )
    suspend fun getDistinctCategories(): List<CategoryCountRow>

    @Query(
        """
        SELECT DISTINCT p.colour
        FROM products p
        INNER JOIN companies c ON c.id = p.company_id
        WHERE p.active = 1 AND c.active = 1 AND p.colour != ''
        ORDER BY p.colour ASC
        """
    )
    suspend fun getDistinctColours(): List<String>

    @Query(
        """
        SELECT p.id,
               p.company_id,
               c.name AS company_name,
               c.price_list_effective_date,
               c.active AS company_active,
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
               p.image_version,
               p.remote_id,
               p.active,
               p.is_demo,
               p.catalogue_version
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
               c.active AS company_active,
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
               p.image_version,
               p.remote_id,
               p.active,
               p.is_demo,
               p.catalogue_version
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
               c.active AS company_active,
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
               p.image_version,
               p.remote_id,
               p.active,
               p.is_demo,
               p.catalogue_version
        FROM products p
        INNER JOIN companies c ON c.id = p.company_id
        WHERE p.remote_id IN (:remoteIds)
        """
    )
    suspend fun getProductsByRemoteIds(remoteIds: List<String>): List<ProductSearchRow>

    @Query(
        """
        SELECT p.id,
               p.company_id,
               c.name AS company_name,
               c.active AS company_active,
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
               p.image_version,
               p.remote_id,
               p.active,
               p.is_demo,
               p.catalogue_version
        FROM products_fts fts
        CROSS JOIN products p ON p.id = fts.rowid
        CROSS JOIN companies c ON c.id = p.company_id
        WHERE products_fts MATCH :ftsQuery
          AND p.active = 1
          AND c.active = 1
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
               c.active AS company_active,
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
               p.image_version,
               p.remote_id,
               p.active,
               p.is_demo,
               p.catalogue_version
        FROM products_fts fts
        CROSS JOIN products p ON p.id = fts.rowid
        CROSS JOIN companies c ON c.id = p.company_id
        WHERE products_fts MATCH :ftsQuery
          AND p.active = 1
          AND c.active = 1
          AND p.remote_id IN (:remoteIds)
        ORDER BY p.id ASC
        """
    )
    suspend fun searchProductsByRemoteIds(ftsQuery: String, remoteIds: List<String>): List<ProductSearchRow>

    @Query(
        """
        SELECT p.id,
               p.company_id,
               c.name AS company_name,
               c.active AS company_active,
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
               p.image_version,
               p.remote_id,
               p.active,
               p.is_demo,
               p.catalogue_version
        FROM products p
        INNER JOIN companies c ON c.id = p.company_id
        WHERE p.active = 1 AND c.active = 1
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
               c.active AS company_active,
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
               p.image_version,
               p.remote_id,
               p.active,
               p.is_demo,
               p.catalogue_version
        FROM products_fts fts
        CROSS JOIN products p ON p.id = fts.rowid
        CROSS JOIN companies c ON c.id = p.company_id
        WHERE products_fts MATCH :ftsQuery
          AND p.active = 1
          AND c.active = 1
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
