package com.jayesh.voltdex.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.jayesh.voltdex.data.dao.CompanyDao
import com.jayesh.voltdex.data.dao.ProductDao
import com.jayesh.voltdex.data.entity.CompanyEntity
import com.jayesh.voltdex.data.entity.ProductEntity
import com.jayesh.voltdex.data.entity.ProductFtsEntity

@Database(
    entities = [
        CompanyEntity::class,
        ProductEntity::class,
        ProductFtsEntity::class
    ],
    version = 2,
    exportSchema = false
)
abstract class VoltDexDatabase : RoomDatabase() {
    abstract fun companyDao(): CompanyDao
    abstract fun productDao(): ProductDao

    companion object {
        const val DATABASE_NAME = "voltdex.db"

        /**
         * Adds nullable/defaulted image metadata columns to `products` without
         * touching existing rows, saved product IDs, or the FTS4 index.
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE products ADD COLUMN thumbnail_url TEXT")
                db.execSQL("ALTER TABLE products ADD COLUMN image_url TEXT")
                db.execSQL("ALTER TABLE products ADD COLUMN image_version INTEGER NOT NULL DEFAULT 1")
            }
        }

        @Volatile
        private var INSTANCE: VoltDexDatabase? = null

        fun getInstance(context: Context): VoltDexDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    VoltDexDatabase::class.java,
                    DATABASE_NAME
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
