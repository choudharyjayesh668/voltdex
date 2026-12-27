package com.jayesh.voltdex

import com.jayesh.voltdex.data.local.DemoDataGenerator
import com.jayesh.voltdex.data.local.DemoImageCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DemoDataGeneratorTest {

    @Test
    fun generatesExactCompanyAndProductCounts() {
        val companies = DemoDataGenerator.generateCompanies()
        val (products, ftsEntries) = DemoDataGenerator.generateProductsAndFts()

        assertEquals(10, companies.size)
        assertEquals(10_000, products.size)
        assertEquals(10_000, ftsEntries.size)
    }

    @Test
    fun supportsMultipleColourVariantsWithSameProductCode() {
        val (products, _) = DemoDataGenerator.generateProductsAndFts()
        val grouped = products.groupBy { it.productCode }
        assertTrue(grouped.values.any { it.size > 1 && it.map { p -> p.colour }.distinct().size > 1 })
    }

    @Test
    fun allProductsMarkedAsDemoData() {
        val (products, _) = DemoDataGenerator.generateProductsAndFts()
        assertTrue(products.all { it.priceType.contains("DEMO") })
    }

    @Test
    fun assignsDemoImagesDeterministicallyAndLeavesSomeProductsWithoutImages() {
        val (products, _) = DemoDataGenerator.generateProductsAndFts()
        val withImages = products.count { !it.thumbnailUrl.isNullOrBlank() }
        val withoutImages = products.count { it.thumbnailUrl.isNullOrBlank() }

        assertEquals(8_000, withImages)
        assertEquals(2_000, withoutImages)
        assertTrue(products.all { it.imageVersion == 1 })
        assertTrue(
            products.filter { it.thumbnailUrl != null }
                .all { it.thumbnailUrl!!.startsWith("demo://") }
        )
        assertEquals(12, DemoImageCatalog.allAssetKeys.size)
        assertTrue(
            products.groupBy { it.productCode }
                .values
                .any { variants ->
                    variants.size > 1 && variants.map { it.thumbnailUrl }.distinct().size > 1
                }
        )
    }
}
