package com.jayesh.voltdex.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.jayesh.voltdex.data.dao.CompanyDao
import com.jayesh.voltdex.data.dao.ProductDao
import com.jayesh.voltdex.data.dao.SyncDao
import com.jayesh.voltdex.data.entity.CompanyEntity
import com.jayesh.voltdex.data.entity.ProductEntity
import com.jayesh.voltdex.data.entity.ProductFtsEntity
import com.jayesh.voltdex.data.entity.StagingCompanyEntity
import com.jayesh.voltdex.data.entity.StagingProductEntity
import com.jayesh.voltdex.data.entity.SyncMetadataEntity

@Database(
    entities = [
        CompanyEntity::class,
        ProductEntity::class,
        ProductFtsEntity::class,
        SyncMetadataEntity::class,
        StagingCompanyEntity::class,
        StagingProductEntity::class
    ],
    version = 3,
    exportSchema = false
)
abstract class VoltDexDatabase : RoomDatabase() {
    abstract fun companyDao(): CompanyDao
    abstract fun productDao(): ProductDao
    abstract fun syncDao(): SyncDao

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

        /**
         * Adds backend identity mapping (unique nullable UUIDs / company IDs),
         * active/retired state, demo separation, sync version metadata, and staging tables.
         * Preserves all existing rows, local numeric IDs, and FTS4 rowids.
         */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `companies` ADD COLUMN `remote_id` TEXT")
                db.execSQL("ALTER TABLE `companies` ADD COLUMN `active` INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE `companies` ADD COLUMN `is_demo` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE `companies` SET `is_demo` = 1")
                // Relax UNIQUE(name) so demo/real transitions and company renames cannot collide.
                db.execSQL("DROP INDEX IF EXISTS `index_companies_name`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_companies_name` ON `companies` (`name`)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_companies_remote_id` ON `companies` (`remote_id`)")

                db.execSQL("ALTER TABLE `products` ADD COLUMN `remote_id` TEXT")
                db.execSQL("ALTER TABLE `products` ADD COLUMN `active` INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE `products` ADD COLUMN `is_demo` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `products` ADD COLUMN `catalogue_version` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `products` ADD COLUMN `updated_at_epoch_ms` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE `products` SET `is_demo` = 1 WHERE UPPER(`price_type`) LIKE '%DEMO%'")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_products_remote_id` ON `products` (`remote_id`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_products_active` ON `products` (`active`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_products_is_demo` ON `products` (`is_demo`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `sync_metadata` (
                        `id` INTEGER NOT NULL,
                        `catalogue_version` INTEGER NOT NULL,
                        `last_sync_timestamp_ms` INTEGER,
                        `last_published_at` TEXT,
                        `last_change_summary` TEXT,
                        `real_catalogue_activated` INTEGER NOT NULL,
                        `synced_backend_url` TEXT,
                        `last_error_message` TEXT,
                        `last_attempt_timestamp_ms` INTEGER,
                        `last_company_sync_timestamp_ms` INTEGER,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `staging_companies` (
                        `remote_id` TEXT NOT NULL,
                        `display_name` TEXT NOT NULL,
                        `active` INTEGER NOT NULL,
                        `updated_at_epoch_ms` INTEGER NOT NULL,
                        PRIMARY KEY(`remote_id`)
                    )
                    """.trimIndent()
                )

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `staging_products` (
                        `remote_id` TEXT NOT NULL,
                        `company_remote_id` TEXT NOT NULL,
                        `company_name` TEXT NOT NULL,
                        `product_name` TEXT NOT NULL,
                        `product_code` TEXT NOT NULL,
                        `category` TEXT NOT NULL,
                        `series` TEXT NOT NULL,
                        `description` TEXT NOT NULL,
                        `colour` TEXT NOT NULL,
                        `current_rating` TEXT NOT NULL,
                        `voltage` TEXT NOT NULL,
                        `module_count` INTEGER,
                        `price_paise` INTEGER NOT NULL,
                        `price_type` TEXT NOT NULL,
                        `packing_quantity` INTEGER NOT NULL,
                        `unit` TEXT NOT NULL,
                        `thumbnail_url` TEXT,
                        `image_url` TEXT,
                        `image_version` INTEGER NOT NULL,
                        `active` INTEGER NOT NULL,
                        `catalogue_version` INTEGER NOT NULL,
                        `updated_at_epoch_ms` INTEGER NOT NULL,
                        PRIMARY KEY(`remote_id`)
                    )
                    """.trimIndent()
                )
            }
        }

        val ALL_MIGRATIONS: Array<Migration> = arrayOf(MIGRATION_1_2, MIGRATION_2_3)

        @Volatile
        private var INSTANCE: VoltDexDatabase? = null

        fun getInstance(context: Context): VoltDexDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    VoltDexDatabase::class.java,
                    DATABASE_NAME
                )
                    .addMigrations(*ALL_MIGRATIONS)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
