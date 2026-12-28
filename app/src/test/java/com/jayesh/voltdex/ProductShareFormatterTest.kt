package com.jayesh.voltdex

import com.jayesh.voltdex.domain.model.Product
import com.jayesh.voltdex.domain.model.ProductDetail
import com.jayesh.voltdex.utils.ProductShareFormatter
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProductShareFormatterTest {

    @Test
    fun formatsDemoProductWithWarningAndAllAvailableFields() {
        val detail = ProductDetail(
            product = Product(
                id = 1L,
                companyId = 1L,
                companyName = "Anchor",
                productName = "6A 1-Way Modular Switch",
                productCode = "ANC-SW-1100",
                category = "Switches",
                series = "Roma",
                description = "Flush switch",
                colour = "White",
                currentRating = "6A",
                voltage = "240V",
                moduleCount = 1,
                pricePaise = 12_500L,
                priceType = "DEMO MRP",
                packingQuantity = 20,
                unit = "Pcs",
                lastUpdatedTimestamp = 0L
            ),
            priceListEffectiveDate = "2026-01-01"
        )

        val formatted = ProductShareFormatter.format(detail)
        assertTrue(formatted.contains("VoltDex"))
        assertTrue(formatted.contains("Anchor"))
        assertTrue(formatted.contains("6A 1-Way Modular Switch"))
        assertTrue(formatted.contains("Code: ANC-SW-1100"))
        assertTrue(formatted.contains("Colour: White"))
        assertTrue(formatted.contains("₹125.00"))
        assertTrue(formatted.contains("Synthetic demo price"))
    }

    @Test
    fun omitsUnavailableColourAndOmitsDemoNoteForNonDemoPriceType() {
        val detail = ProductDetail(
            product = Product(
                id = 2L,
                companyId = 2L,
                companyName = "Havells",
                productName = "16A SP MCB",
                productCode = "HAV-MCB-2001",
                category = "MCBs",
                series = "Oro",
                description = "Circuit breaker",
                colour = "N/A",
                currentRating = "16A",
                voltage = "240V",
                moduleCount = 1,
                pricePaise = 24_000L,
                priceType = "MRP",
                packingQuantity = 6,
                unit = "Pcs",
                lastUpdatedTimestamp = 0L
            ),
            priceListEffectiveDate = "2026-01-01"
        )

        val formatted = ProductShareFormatter.format(detail)
        assertFalse(formatted.contains("Colour:"))
        assertFalse(formatted.contains("Synthetic demo price"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun refusesToFormatRetiredOrInactiveCompanyProduct() {
        val retiredDetail = ProductDetail(
            product = Product(
                id = 3L,
                companyId = 2L,
                companyName = "Havells",
                productName = "16A SP MCB",
                productCode = "HAV-MCB-2001",
                category = "MCBs",
                series = "Oro",
                description = "Circuit breaker",
                colour = "White",
                currentRating = "16A",
                voltage = "240V",
                moduleCount = 1,
                pricePaise = 24_000L,
                priceType = "MRP",
                packingQuantity = 6,
                unit = "Pcs",
                lastUpdatedTimestamp = 0L,
                isActive = false
            ),
            priceListEffectiveDate = ""
        )
        ProductShareFormatter.format(retiredDetail)
    }
}
