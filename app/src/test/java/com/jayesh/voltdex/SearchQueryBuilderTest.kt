package com.jayesh.voltdex

import com.jayesh.voltdex.utils.PriceFormatter
import com.jayesh.voltdex.utils.SearchQueryBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchQueryBuilderTest {

    @Test
    fun normalizesAmpVariantsToExactToken() {
        assertEquals("6a switch*", SearchQueryBuilder.buildFtsQuery("6a switch"))
        assertEquals("switch* 6a", SearchQueryBuilder.buildFtsQuery("switch 6 amp"))
        assertEquals("16a socket*", SearchQueryBuilder.buildFtsQuery("16 amps socket"))
    }

    @Test
    fun normalizesWireSizes() {
        assertEquals("2_5mm wire*", SearchQueryBuilder.buildFtsQuery("2.5 mm wire"))
        assertEquals("2_5mm wire*", SearchQueryBuilder.buildFtsQuery("2.5 sq mm cable"))
    }

    @Test
    fun handlesSpecialCharactersSafely() {
        assertEquals("", SearchQueryBuilder.buildFtsQuery("\"***---():::"))
        assertEquals("anchor* switch*", SearchQueryBuilder.buildFtsQuery("Anchor \"Switch\" (***)"))
        assertEquals("", SearchQueryBuilder.buildFtsQuery("   "))
    }

    @Test
    fun currentRatingIsExactNotPrefix() {
        val query = SearchQueryBuilder.buildFtsQuery("6a")
        assertEquals("6a", query)
        assertFalse(query.endsWith("*"))
    }

    @Test
    fun formatsPaiseToIndianRupees() {
        assertTrue(PriceFormatter.formatPaiseToInr(123450L).contains("1,234.50"))
        assertTrue(PriceFormatter.formatPaiseToInr(4500L).contains("45.00"))
    }
}
