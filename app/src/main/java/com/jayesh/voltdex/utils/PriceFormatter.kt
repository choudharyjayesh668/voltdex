package com.jayesh.voltdex.utils

import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

object PriceFormatter {
    private val indianLocale: Locale = Locale.Builder()
        .setLanguage("en")
        .setRegion("IN")
        .build()
    private val symbols = DecimalFormatSymbols(indianLocale)

    fun formatPaiseToInr(pricePaise: Long): String {
        val format = DecimalFormat("#,##,##0.00", symbols)
        val rupees = pricePaise / 100.0
        return "₹${format.format(rupees)}"
    }
}
