package com.example.foodapp.core.ui

import kotlin.math.abs

object VndFormatter {

    private const val CURRENCY_SUFFIX = " \u20AB" // " ₫"

    /**
     * Locale-independent integer VNĐ formatter using dot thousands separator, e.g. `35000L` ->
     * `"35.000 ₫"`. Avoids `Double` and device-locale variance.
     */
    fun format(amountVnd: Long): String {
        val isNegative = amountVnd < 0L
        val digits =
            if (amountVnd == Long.MIN_VALUE) {
                "9223372036854775808"
            } else {
                abs(amountVnd).toString()
            }
        return buildString(digits.length + digits.length / 3 + 4) {
            if (isNegative) append('-')
            val firstGroupLength = digits.length % 3
            for (index in digits.indices) {
                if (index > 0 && (index - firstGroupLength) % 3 == 0) {
                    append('.')
                }
                append(digits[index])
            }
            append(CURRENCY_SUFFIX)
        }
    }

    /** Exact integer line total (`unitPriceVnd * quantity`) without floating-point math. */
    fun calculateLineTotal(unitPriceVnd: Long, quantity: Int): Long {
        require(unitPriceVnd >= 0L) { "unitPriceVnd must be non-negative" }
        require(quantity >= 0) { "quantity must be non-negative" }
        if (unitPriceVnd == 0L || quantity == 0) return 0L
        val quantityLong = quantity.toLong()
        return if (unitPriceVnd > Long.MAX_VALUE / quantityLong) {
            Long.MAX_VALUE
        } else {
            unitPriceVnd * quantityLong
        }
    }
}
