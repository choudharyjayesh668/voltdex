package com.jayesh.voltdex.utils

import java.math.BigDecimal
import java.math.RoundingMode

object MoneyConverter {
    private val HUNDRED = BigDecimal.valueOf(100)

    /**
     * Converts an exact INR decimal amount (e.g. `325.50`) to integer paise (`32550L`)
     * without floating-point arithmetic. Rejects negative values, more than 2 decimals,
     * and Long overflow.
     */
    fun inrToPaise(amount: BigDecimal): Long {
        require(amount.signum() >= 0) { "Price cannot be negative: $amount" }
        val scaled = try {
            amount.setScale(2, RoundingMode.UNNECESSARY)
        } catch (e: ArithmeticException) {
            throw IllegalArgumentException("Price has more than 2 decimal places: $amount", e)
        }
        return try {
            scaled.multiply(HUNDRED).longValueExact()
        } catch (e: ArithmeticException) {
            throw IllegalArgumentException("Price overflows paise range: $amount", e)
        }
    }
}
