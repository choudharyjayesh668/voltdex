package com.jayesh.voltdex.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.jayesh.voltdex.data.entity.CompanyEntity

@Dao
interface CompanyDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(companies: List<CompanyEntity>)

    @Query("SELECT COUNT(*) FROM companies")
    suspend fun count(): Int

    @Query("SELECT * FROM companies ORDER BY name ASC")
    suspend fun getAll(): List<CompanyEntity>

    @Query("SELECT DISTINCT price_list_effective_date FROM companies WHERE price_list_effective_date != '' ORDER BY price_list_effective_date DESC")
    suspend fun getDistinctEffectiveDates(): List<String>
}
