package com.jayesh.voltdex.utils

import com.jayesh.voltdex.domain.model.ProductDetail

object ProductShareFormatter {

    fun format(detail: ProductDetail): String {
        require(detail.isAvailable) { "Cannot share an unavailable product" }
        val product = detail.product
        return buildString {
            appendLine("VoltDex")
            appendLine(product.companyName)
            appendLine(product.productName)
            if (product.productCode.isNotBlank()) {
                appendLine("Code: ${product.productCode}")
            }
            if (product.colour.isNotBlank() && !product.colour.equals("N/A", ignoreCase = true)) {
                appendLine("Colour: ${product.colour}")
            }
            append("${product.priceType}: ${PriceFormatter.formatPaiseToInr(product.pricePaise)}")
            if (detail.isDemoData) {
                appendLine()
                append("Note: Synthetic demo price for testing only — not an official price list.")
            }
        }
    }
}
