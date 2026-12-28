package com.jayesh.voltdex.data.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.jayesh.voltdex.data.entity.CompanyEntity

@Dao
interface CompanyDao {
    // Use @Upsert (ON CONFLICT DO UPDATE) instead of REPLACE so SQLite never triggers
    // ON DELETE CASCADE on child `products` rows when updating company metadata.
    @Upsert
    suspend fun insertAll(companies: List<CompanyEntity>)

    @Query("SELECT COUNT(*) FROM companies WHERE active = 1")
    suspend fun count(): Int

    @Query("SELECT COUNT(*) FROM companies")
    suspend fun totalCount(): Int

    @Query("SELECT * FROM companies WHERE active = 1 ORDER BY name ASC")
    suspend fun getAll(): List<CompanyEntity>

    @Query("SELECT * FROM companies WHERE is_demo = 0 ORDER BY id ASC")
    suspend fun getAllReal(): List<CompanyEntity>

    @Query("SELECT * FROM companies WHERE remote_id = :remoteId LIMIT 1")
    suspend fun getByRemoteId(remoteId: String): CompanyEntity?

    @Query("SELECT MAX(id) FROM companies")
    suspend fun getMaxId(): Long?

    @Query("DELETE FROM companies WHERE is_demo = 1")
    suspend fun deleteDemoCompanies()

    @Query("UPDATE companies SET active = 0 WHERE is_demo = 0 AND remote_id IS NOT NULL")
    suspend fun markAllRealInactive()

    @Query("UPDATE companies SET active = 0 WHERE is_demo = 0 AND id = :id")
    suspend fun markInactiveById(id: Long)

    @Query(
        "SELECT DISTINCT c.price_list_effective_date FROM companies c " +
            "WHERE c.active = 1 AND c.price_list_effective_date != '' " +
            "ORDER BY c.price_list_effective_date DESC"
    )
    suspend fun getDistinctEffectiveDates(): List<String>
}
