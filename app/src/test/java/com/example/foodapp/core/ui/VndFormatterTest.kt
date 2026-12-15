package com.example.foodapp.core.ui

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class VndFormatterTest {

    @Test
    fun format_usesDotGroupingAndVndSymbolAcrossValues() {
        assertEquals("0 \u20AB", VndFormatter.format(0L))
        assertEquals("500 \u20AB", VndFormatter.format(500L))
        assertEquals("35.000 \u20AB", VndFormatter.format(35_000L))
        assertEquals("150.000 \u20AB", VndFormatter.format(150_000L))
        assertEquals("1.250.000 \u20AB", VndFormatter.format(1_250_000L))
        assertEquals("-15.000 \u20AB", VndFormatter.format(-15_000L))
    }

    @Test
    fun format_isIndependentOfDeviceLocale() {
        val original = Locale.getDefault()
        try {
            val locales =
                listOf(
                    Locale.US,
                    Locale.forLanguageTag("vi-VN"),
                    Locale.FRANCE,
                    Locale.forLanguageTag("ar-EG"),
                )
            for (locale in locales) {
                Locale.setDefault(locale)
                assertEquals(
                    "Failed for locale $locale",
                    "89.000 \u20AB",
                    VndFormatter.format(89_000L),
                )
                assertEquals(
                    "Failed for locale $locale",
                    "1.500.000 \u20AB",
                    VndFormatter.format(1_500_000L),
                )
            }
        } finally {
            Locale.setDefault(original)
        }
    }

    @Test
    fun calculateLineTotal_usesExactIntegerLongMathAndSaturatesOnOverflow() {
        assertEquals(0L, VndFormatter.calculateLineTotal(89_000L, 0))
        assertEquals(267_000L, VndFormatter.calculateLineTotal(89_000L, 3))
        // Exceeds Int.MAX_VALUE cleanly without int truncation
        assertEquals(3_000_000_000L, VndFormatter.calculateLineTotal(1_000_000_000L, 3))
        assertEquals(Long.MAX_VALUE, VndFormatter.calculateLineTotal(Long.MAX_VALUE, 2))
    }
}
