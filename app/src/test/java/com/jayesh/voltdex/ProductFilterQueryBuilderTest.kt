package com.jayesh.voltdex

import com.jayesh.voltdex.data.local.ProductFilterQueryBuilder
import com.jayesh.voltdex.domain.model.PriceRangePreset
import com.jayesh.voltdex.domain.model.SearchFilter
import com.jayesh.voltdex.domain.model.SortOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProductFilterQueryBuilderTest {

    @Test
    fun buildsUnfilteredDefaultPageQuery() {
        val query = ProductFilterQueryBuilder.buildPageQuery(
            ftsQuery = "",
            filter = SearchFilter(),
            limit = 40,
            offset = 0
        )
        assertTrue(query.sql.contains("FROM products p"))
        assertFalse(query.sql.contains("products_fts"))
        assertTrue(query.sql.contains("ORDER BY p.id ASC"))
        assertTrue(query.sql.contains("LIMIT ? OFFSET ?"))
        assertEquals(2, query.argCount)
    }

    @Test
    fun buildsFtsCombinedWithAllFiltersAndPriceSort() {
        val filter = SearchFilter(
            companyId = 1L,
            companyName = "Anchor",
            category = "Switches",
            colour = "White",
            pricePreset = PriceRangePreset.FROM_100_TO_500,
            sortOption = SortOption.PRICE_LOW_TO_HIGH
        )
        assertTrue(filter.hasActiveFilters)
        assertEquals(5, filter.activeFilterCount)

        val countQuery = ProductFilterQueryBuilder.buildCountQuery("6a switch*", filter)
        assertTrue(countQuery.sql.contains("CROSS JOIN products p ON p.id = fts.rowid"))
        assertTrue(countQuery.sql.contains("products_fts MATCH ?"))
        assertTrue(countQuery.sql.contains("p.active = 1"))
        assertTrue(countQuery.sql.contains("c.active = 1"))
        assertTrue(countQuery.sql.contains("p.company_id = ?"))
        assertTrue(countQuery.sql.contains("p.category = ?"))
        assertTrue(countQuery.sql.contains("p.colour = ?"))
        assertTrue(countQuery.sql.contains("p.price_paise >= ?"))
        assertTrue(countQuery.sql.contains("p.price_paise <= ?"))
        assertEquals(6, countQuery.argCount)

        val pageQuery = ProductFilterQueryBuilder.buildPageQuery("6a switch*", filter, 40, 40)
        assertTrue(pageQuery.sql.contains("ORDER BY p.price_paise ASC, p.id ASC"))
        assertEquals(8, pageQuery.argCount)
    }

    @Test
    fun buildsHighToLowAndAlphabeticalSorting() {
        val highToLow = ProductFilterQueryBuilder.buildPageQuery(
            ftsQuery = "",
            filter = SearchFilter(sortOption = SortOption.PRICE_HIGH_TO_LOW),
            limit = 20,
            offset = 0
        )
        assertTrue(highToLow.sql.contains("ORDER BY p.price_paise DESC, p.id ASC"))

        val alpha = ProductFilterQueryBuilder.buildPageQuery(
            ftsQuery = "",
            filter = SearchFilter(sortOption = SortOption.NAME_ASC),
            limit = 20,
            offset = 0
        )
        assertTrue(alpha.sql.contains("ORDER BY p.product_name ASC, p.id ASC"))
    }
}
