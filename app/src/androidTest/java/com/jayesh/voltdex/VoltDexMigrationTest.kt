package com.jayesh.voltdex

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jayesh.voltdex.data.local.VoltDexDatabase
import com.jayesh.voltdex.data.repository.ProductRepository
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class VoltDexMigrationTest {

    @Test
    fun migration1To2PreservesDataFtsAndAddsDefaultedImageColumns() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "voltdex_migration_test_${System.currentTimeMillis()}.db"
        val dbFile: File = context.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()
        if (dbFile.exists()) dbFile.delete()

        // Create an authentic v1 schema database with 1 company, 2 products sharing a code, and FTS4 rows
        val rawDb = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        try {
            rawDb.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `companies` (
                    `id` INTEGER NOT NULL,
                    `name` TEXT NOT NULL,
                    `price_list_effective_date` TEXT NOT NULL,
                    `last_updated_timestamp` INTEGER NOT NULL,
                    PRIMARY KEY(`id`)
                )
                """.trimIndent()
            )
            rawDb.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_companies_name` ON `companies` (`name`)"
            )
            rawDb.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `products` (
                    `id` INTEGER NOT NULL,
                    `company_id` INTEGER NOT NULL,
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
                    `last_updated_timestamp` INTEGER NOT NULL,
                    PRIMARY KEY(`id`),
                    FOREIGN KEY(`company_id`) REFERENCES `companies`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                )
                """.trimIndent()
            )
            rawDb.execSQL("CREATE INDEX IF NOT EXISTS `index_products_company_id` ON `products` (`company_id`)")
            rawDb.execSQL("CREATE INDEX IF NOT EXISTS `index_products_product_code` ON `products` (`product_code`)")
            rawDb.execSQL("CREATE INDEX IF NOT EXISTS `index_products_category` ON `products` (`category`)")
            rawDb.execSQL("CREATE INDEX IF NOT EXISTS `index_products_company_id_product_code_colour` ON `products` (`company_id`, `product_code`, `colour`)")
            rawDb.execSQL(
                """
                CREATE VIRTUAL TABLE IF NOT EXISTS `products_fts` USING FTS4(
                    `product_name` TEXT NOT NULL,
                    `product_code` TEXT NOT NULL,
                    `company_name` TEXT NOT NULL,
                    `category` TEXT NOT NULL,
                    `series` TEXT NOT NULL,
                    `description` TEXT NOT NULL,
                    `colour` TEXT NOT NULL,
                    `current_rating` TEXT NOT NULL,
                    `voltage` TEXT NOT NULL
                )
                """.trimIndent()
            )
            rawDb.execSQL(
                "INSERT INTO companies VALUES (1, 'Anchor', '2026-01-01', 1766000000000)"
            )
            rawDb.execSQL(
                "INSERT INTO products VALUES (1, 1, '6A 1-Way Switch', 'ANC-SW-101', 'Switches', 'Roma', 'Demo', 'White', '6A', '240V', 1, 8500, 'DEMO MRP', 20, 'Pcs', 1766000000000)"
            )
            rawDb.execSQL(
                "INSERT INTO products VALUES (2, 1, '6A 1-Way Switch', 'ANC-SW-101', 'Switches', 'Roma', 'Demo', 'Black', '6A', '240V', 1, 9000, 'DEMO MRP', 20, 'Pcs', 1766000000000)"
            )
            rawDb.execSQL(
                "INSERT INTO products_fts (rowid, product_name, product_code, company_name, category, series, description, colour, current_rating, voltage) " +
                    "VALUES (1, '6a 1 way switch', 'anc sw 101', 'anchor', 'switches', 'roma', 'demo', 'white', '6a', '240v')"
            )
            rawDb.execSQL(
                "INSERT INTO products_fts (rowid, product_name, product_code, company_name, category, series, description, colour, current_rating, voltage) " +
                    "VALUES (2, '6a 1 way switch', 'anc sw 101', 'anchor', 'switches', 'roma', 'demo', 'black', '6a', '240v')"
            )
            rawDb.version = 1
        } finally {
            rawDb.close()
        }

        // Open with Room v2 and MIGRATION_1_2 (NO destructive migration!)
        val migratedDb = Room.databaseBuilder(context, VoltDexDatabase::class.java, dbName)
            .addMigrations(VoltDexDatabase.MIGRATION_1_2)
            .build()

        try {
            val repo = ProductRepository(migratedDb)
            val (productCount, companyCount) = repo.getCounts()
            assertEquals(2, productCount)
            assertEquals(1, companyCount)
            assertEquals(2, migratedDb.productDao().ftsCount())

            // Existing rows have null image URLs and default imageVersion = 1
            val detail = repo.getProductDetail(1L)
            assertNotNull(detail)
            assertNull(detail!!.product.thumbnailUrl)
            assertNull(detail.product.imageUrl)
            assertEquals(1, detail.product.imageVersion)

            // Existing FTS4 search still works without rebuilding
            val search = repo.search("anchor 6a switch")
            assertEquals(2, search.products.size)
            assertTrue(search.products.all { it.productCode == "ANC-SW-101" })

            // Verify individual variant updates (different images for same product code) work
            val wDb = migratedDb.openHelper.writableDatabase
            wDb.execSQL("UPDATE products SET thumbnail_url = 'https://cdn.example.com/white.webp', image_version = 2 WHERE id = 1")
            wDb.execSQL("UPDATE products SET thumbnail_url = 'https://cdn.example.com/black.webp', image_version = 3 WHERE id = 2")

            val white = repo.getProductDetail(1L)!!.product
            val black = repo.getProductDetail(2L)!!.product
            assertEquals("https://cdn.example.com/white.webp", white.thumbnailUrl)
            assertEquals(2, white.imageVersion)
            assertEquals("https://cdn.example.com/black.webp", black.thumbnailUrl)
            assertEquals(3, black.imageVersion)
        } finally {
            migratedDb.close()
            context.deleteDatabase(dbName)
        }
    }
}
