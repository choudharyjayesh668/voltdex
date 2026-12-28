package com.jayesh.voltdex.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.jayesh.voltdex.data.entity.StagingCompanyEntity
import com.jayesh.voltdex.data.entity.StagingProductEntity
import com.jayesh.voltdex.data.entity.SyncMetadataEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface SyncDao {
    @Query("SELECT * FROM sync_metadata WHERE id = 1")
    suspend fun getMetadata(): SyncMetadataEntity?

    @Query("SELECT * FROM sync_metadata WHERE id = 1")
    fun observeMetadata(): Flow<SyncMetadataEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMetadata(metadata: SyncMetadataEntity)

    @Query("DELETE FROM staging_companies")
    suspend fun clearStagingCompanies()

    @Query("DELETE FROM staging_products")
    suspend fun clearStagingProducts()

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertStagingCompanies(companies: List<StagingCompanyEntity>): List<Long>

    /**
     * Inserts staged products with IGNORE so duplicate UUIDs across pages return `-1L`
     * instead of silently overwriting previously staged rows.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertStagingProducts(products: List<StagingProductEntity>): List<Long>

    @Query("SELECT COUNT(*) FROM staging_products")
    suspend fun countStagingProducts(): Int

    @Query(
        """
        SELECT COUNT(*)
        FROM staging_products sp
        WHERE sp.active = 1
          AND NOT EXISTS (
              SELECT 1
              FROM staging_companies sc
              WHERE sc.remote_id = sp.company_remote_id
                AND sc.active = 1
          )
        """
    )
    suspend fun countActiveStagedProductsMissingActiveCompany(): Int

    @Query("SELECT * FROM staging_products ORDER BY remote_id ASC LIMIT :limit OFFSET :offset")
    suspend fun getStagingProductsPage(limit: Int, offset: Int): List<StagingProductEntity>
}
