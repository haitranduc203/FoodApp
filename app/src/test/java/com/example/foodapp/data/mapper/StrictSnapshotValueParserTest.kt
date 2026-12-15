package com.example.foodapp.data.mapper

import java.math.BigDecimal
import java.math.BigInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StrictSnapshotValueParserTest {

    private fun validRawFoodMap(overrides: Map<String, Any?> = emptyMap()): Map<String, Any?> {
        val base =
            linkedMapOf<String, Any?>(
                "id" to "food_001",
                "categoryId" to "cat_001",
                "name" to "Pizza phô mai Margherita",
                "description" to "Đế bánh mỏng giòn phủ phô mai mozzarella.",
                "priceVnd" to 89_000L,
                "imagePath" to "file:///android_asset/food/margherita.jpg",
                "rating" to 4.5,
                "preparationTimeMinutes" to 15L,
                "calories" to 550L,
                "isActive" to true,
                "isAvailable" to true,
                "isFeatured" to true,
                "createdAt" to 1_794_704_400_000L,
                "updatedAt" to 1_797_159_600_000L,
            )
        for ((k, v) in overrides) {
            if (v === REMOVE_KEY) {
                base.remove(k)
            } else {
                base[k] = v
            }
        }
        return base
    }

    private fun validRawSettingsMap(overrides: Map<String, Any?> = emptyMap()): Map<String, Any?> {
        val base =
            linkedMapOf<String, Any?>(
                "storeName" to "Love Food Kitchen",
                "address" to "125 Nguyễn Thị Minh Khai, Quận 1",
                "phone" to "0901234567",
                "isAcceptingOrders" to true,
                "openingTime" to "08:00",
                "closingTime" to "22:00",
                "timezone" to "Asia/Ho_Chi_Minh",
                "shippingFeeVnd" to 15_000L,
                "freeShippingThresholdVnd" to 150_000L,
                "minimumOrderVnd" to 30_000L,
                "estimatedPreparationMinutes" to 20L,
                "updatedAt" to 1_797_210_000_000L,
            )
        for ((k, v) in overrides) {
            if (v === REMOVE_KEY) {
                base.remove(k)
            } else {
                base[k] = v
            }
        }
        return base
    }

    @Test
    fun parseExactLong_preservesFull64BitLongPrecisionWithoutDoubleLoss() {
        assertEquals(Long.MAX_VALUE, StrictSnapshotValueParser.parseExactLong(Long.MAX_VALUE))
        assertEquals(
            Long.MAX_VALUE - 1L,
            StrictSnapshotValueParser.parseExactLong(Long.MAX_VALUE - 1L),
        )
        assertEquals(Long.MIN_VALUE, StrictSnapshotValueParser.parseExactLong(Long.MIN_VALUE))
        assertEquals(0L, StrictSnapshotValueParser.parseExactLong(0L))
        assertEquals(89_000L, StrictSnapshotValueParser.parseExactLong(89_000))
        assertEquals(12L, StrictSnapshotValueParser.parseExactLong(12.toShort()))
        assertEquals(7L, StrictSnapshotValueParser.parseExactLong(7.toByte()))
        assertEquals(
            Long.MAX_VALUE,
            StrictSnapshotValueParser.parseExactLong(BigInteger.valueOf(Long.MAX_VALUE)),
        )
        assertNull(
            StrictSnapshotValueParser.parseExactLong(
                BigInteger.valueOf(Long.MAX_VALUE).add(BigInteger.ONE)
            )
        )
    }

    @Test
    fun parseExactLong_rejectsFractionalNonFiniteOutOfPrecisionAndNonNumericTypes() {
        // Fractional floats/decimals must NEVER truncate or round
        assertNull(StrictSnapshotValueParser.parseExactLong(81234.75))
        assertNull(StrictSnapshotValueParser.parseExactLong(15000.5))
        assertNull(StrictSnapshotValueParser.parseExactLong(0.0001))
        assertNull(StrictSnapshotValueParser.parseExactLong(-1.5))
        assertNull(StrictSnapshotValueParser.parseExactLong(81234.5f))
        assertNull(StrictSnapshotValueParser.parseExactLong(BigDecimal("81234.75")))

        // Non-finite floats rejected
        assertNull(StrictSnapshotValueParser.parseExactLong(Double.NaN))
        assertNull(StrictSnapshotValueParser.parseExactLong(Double.POSITIVE_INFINITY))
        assertNull(StrictSnapshotValueParser.parseExactLong(Double.NEGATIVE_INFINITY))
        assertNull(StrictSnapshotValueParser.parseExactLong(Float.NaN))
        assertNull(StrictSnapshotValueParser.parseExactLong(Float.POSITIVE_INFINITY))

        // Policy for floating-point exact integers: accepted within IEEE-754 exact unit range only
        assertEquals(89_000L, StrictSnapshotValueParser.parseExactLong(89_000.0))
        assertEquals(0L, StrictSnapshotValueParser.parseExactLong(0.0))
        assertEquals(0L, StrictSnapshotValueParser.parseExactLong(-0.0))
        assertEquals(
            StrictSnapshotValueParser.MAX_EXACT_DOUBLE_INTEGER,
            StrictSnapshotValueParser.parseExactLong(
                StrictSnapshotValueParser.MAX_EXACT_DOUBLE_INTEGER.toDouble()
            ),
        )
        assertEquals(
            StrictSnapshotValueParser.MAX_EXACT_FLOAT_INTEGER.toLong(),
            StrictSnapshotValueParser.parseExactLong(
                StrictSnapshotValueParser.MAX_EXACT_FLOAT_INTEGER.toFloat()
            ),
        )
        assertEquals(89_000L, StrictSnapshotValueParser.parseExactLong(BigDecimal("89000.00")))

        // Out-of-precision floats beyond 2^53 - 1 / 2^24 - 1 rejected (never clamped/rounded)
        assertNull(
            StrictSnapshotValueParser.parseExactLong(
                (StrictSnapshotValueParser.MAX_EXACT_DOUBLE_INTEGER + 1L).toDouble()
            )
        )
        assertNull(StrictSnapshotValueParser.parseExactLong(Long.MAX_VALUE.toDouble()))
        assertNull(StrictSnapshotValueParser.parseExactLong(1e20))
        assertNull(
            StrictSnapshotValueParser.parseExactLong(
                (StrictSnapshotValueParser.MAX_EXACT_FLOAT_INTEGER + 1).toFloat()
            )
        )

        // Strings, Booleans, null, collections rejected (no coercion)
        assertNull(StrictSnapshotValueParser.parseExactLong("89000"))
        assertNull(StrictSnapshotValueParser.parseExactLong(""))
        assertNull(StrictSnapshotValueParser.parseExactLong(true))
        assertNull(StrictSnapshotValueParser.parseExactLong(false))
        assertNull(StrictSnapshotValueParser.parseExactLong(null))
        assertNull(StrictSnapshotValueParser.parseExactLong(listOf(89_000L)))
        assertNull(StrictSnapshotValueParser.parseExactLong(mapOf("v" to 89_000L)))
    }

    @Test
    fun parseExactInt_enforcesIntRangeAndRejectsFractionalOrOverflow() {
        assertEquals(Int.MAX_VALUE, StrictSnapshotValueParser.parseExactInt(Int.MAX_VALUE.toLong()))
        assertEquals(Int.MIN_VALUE, StrictSnapshotValueParser.parseExactInt(Int.MIN_VALUE.toLong()))
        assertEquals(0, StrictSnapshotValueParser.parseExactInt(0L))
        assertEquals(15, StrictSnapshotValueParser.parseExactInt(15.0))

        assertNull(StrictSnapshotValueParser.parseExactInt(Int.MAX_VALUE.toLong() + 1L))
        assertNull(StrictSnapshotValueParser.parseExactInt(Int.MIN_VALUE.toLong() - 1L))
        assertNull(StrictSnapshotValueParser.parseExactInt(Long.MAX_VALUE))
        assertNull(StrictSnapshotValueParser.parseExactInt(15.5))
        assertNull(StrictSnapshotValueParser.parseExactInt("15"))
        assertNull(StrictSnapshotValueParser.parseExactInt(true))
        assertNull(StrictSnapshotValueParser.parseExactInt(null))
    }

    @Test
    fun parseFoodDto_rejectsFractionalMoneyIntegersAndBadOptionals_whilePreservingZeroFalseAndMissing() {
        // Fractional priceVnd 81234.75 rejected before mapper
        assertNull(
            StrictSnapshotValueParser.parseFoodDto(validRawFoodMap(mapOf("priceVnd" to 81234.75)))
        )
        assertNull(
            StrictSnapshotValueParser.parseFoodDto(validRawFoodMap(mapOf("priceVnd" to "89000")))
        )
        assertNull(
            StrictSnapshotValueParser.parseFoodDto(validRawFoodMap(mapOf("priceVnd" to true)))
        )
        assertNull(
            StrictSnapshotValueParser.parseFoodDto(validRawFoodMap(mapOf("priceVnd" to null)))
        )

        // Zero or negative priceVnd parsed strictly as Long, then rejected by FoodMenuMapper (price
        // must be > 0)
        val zeroPriceDto =
            StrictSnapshotValueParser.parseFoodDto(validRawFoodMap(mapOf("priceVnd" to 0L)))
        assertNotNull(zeroPriceDto)
        assertNull(FoodMenuMapper.mapFood("food_001", zeroPriceDto))
        val negPriceDto =
            StrictSnapshotValueParser.parseFoodDto(validRawFoodMap(mapOf("priceVnd" to -5_000L)))
        assertNotNull(negPriceDto)
        assertNull(FoodMenuMapper.mapFood("food_001", negPriceDto))

        // Fractional / out-of-range integer fields rejected
        assertNull(
            StrictSnapshotValueParser.parseFoodDto(
                validRawFoodMap(mapOf("preparationTimeMinutes" to 15.5))
            )
        )
        assertNull(
            StrictSnapshotValueParser.parseFoodDto(
                validRawFoodMap(mapOf("preparationTimeMinutes" to Int.MAX_VALUE.toLong() + 1L))
            )
        )
        assertNull(
            StrictSnapshotValueParser.parseFoodDto(
                validRawFoodMap(mapOf("createdAt" to 1_794_704_400_000.5))
            )
        )
        assertNull(
            StrictSnapshotValueParser.parseFoodDto(
                validRawFoodMap(mapOf("updatedAt" to "1797159600000"))
            )
        )

        // Optional fields: missing != 0, and invalid present value rejects entire record
        val missingOptionals =
            StrictSnapshotValueParser.parseFoodDto(
                validRawFoodMap(mapOf("rating" to REMOVE_KEY, "calories" to REMOVE_KEY))
            )
        val mappedMissing = FoodMenuMapper.mapFood("food_001", missingOptionals)
        assertNotNull(mappedMissing)
        assertNull(mappedMissing!!.rating)
        assertNull(mappedMissing.calories)

        val zeroOptionals =
            StrictSnapshotValueParser.parseFoodDto(
                validRawFoodMap(mapOf("rating" to 0.0, "calories" to 0L))
            )
        val mappedZero = FoodMenuMapper.mapFood("food_001", zeroOptionals)
        assertNotNull(mappedZero)
        assertEquals(0.0, mappedZero!!.rating!!, 0.0)
        assertEquals(0, mappedZero.calories)

        val fractionalRating =
            StrictSnapshotValueParser.parseFoodDto(validRawFoodMap(mapOf("rating" to 4.75)))
        assertEquals(4.75, FoodMenuMapper.mapFood("food_001", fractionalRating)!!.rating!!, 0.0)

        assertNull(
            StrictSnapshotValueParser.parseFoodDto(validRawFoodMap(mapOf("calories" to 320.5)))
        )
        assertNull(
            StrictSnapshotValueParser.parseFoodDto(validRawFoodMap(mapOf("calories" to "320")))
        )
        assertNull(
            StrictSnapshotValueParser.parseFoodDto(validRawFoodMap(mapOf("calories" to true)))
        )
        assertNull(
            StrictSnapshotValueParser.parseFoodDto(validRawFoodMap(mapOf("rating" to "4.5")))
        )
        assertNull(StrictSnapshotValueParser.parseFoodDto(validRawFoodMap(mapOf("rating" to true))))
        assertNull(
            StrictSnapshotValueParser.parseFoodDto(validRawFoodMap(mapOf("rating" to Double.NaN)))
        )

        // Booleans false preserved; string "false" rejected
        val falseFlagsDto =
            StrictSnapshotValueParser.parseFoodDto(
                validRawFoodMap(
                    mapOf("isActive" to false, "isAvailable" to false, "isFeatured" to false)
                )
            )
        val mappedFalse = FoodMenuMapper.mapFood("food_001", falseFlagsDto)
        assertNotNull(mappedFalse)
        assertFalse(mappedFalse!!.isActive)
        assertFalse(mappedFalse.isAvailable)
        assertFalse(mappedFalse.isFeatured)
        assertNull(
            StrictSnapshotValueParser.parseFoodDto(validRawFoodMap(mapOf("isActive" to "false")))
        )
        assertNull(StrictSnapshotValueParser.parseFoodDto(validRawFoodMap(mapOf("id" to 123L))))
    }

    @Test
    fun parseStoreSettingsDto_validatesAllMoneyAndIntegerFieldsStrictlyAndPreservesZerosAndFalse() {
        // Fractional fees/thresholds/prep/updatedAt rejected
        assertNull(
            StrictSnapshotValueParser.parseStoreSettingsDto(
                validRawSettingsMap(mapOf("shippingFeeVnd" to 15000.5))
            )
        )
        assertNull(
            StrictSnapshotValueParser.parseStoreSettingsDto(
                validRawSettingsMap(mapOf("freeShippingThresholdVnd" to 150000.25))
            )
        )
        assertNull(
            StrictSnapshotValueParser.parseStoreSettingsDto(
                validRawSettingsMap(mapOf("minimumOrderVnd" to 30000.99))
            )
        )
        assertNull(
            StrictSnapshotValueParser.parseStoreSettingsDto(
                validRawSettingsMap(mapOf("shippingFeeVnd" to "oops"))
            )
        )
        assertNull(
            StrictSnapshotValueParser.parseStoreSettingsDto(
                validRawSettingsMap(mapOf("estimatedPreparationMinutes" to 20.5))
            )
        )
        assertNull(
            StrictSnapshotValueParser.parseStoreSettingsDto(
                validRawSettingsMap(mapOf("updatedAt" to 1_797_210_000_000.1))
            )
        )
        assertNull(StrictSnapshotValueParser.parseStoreSettingsDto("invalid"))
        assertNull(StrictSnapshotValueParser.parseStoreSettingsDto(listOf(1, 2)))

        // Zero fees/thresholds and isAcceptingOrders = false are valid and preserved
        val zeroAndPausedDto =
            StrictSnapshotValueParser.parseStoreSettingsDto(
                validRawSettingsMap(
                    mapOf(
                        "isAcceptingOrders" to false,
                        "shippingFeeVnd" to 0L,
                        "freeShippingThresholdVnd" to 0L,
                        "minimumOrderVnd" to 0L,
                    )
                )
            )
        val mapped = FoodMenuMapper.mapStoreSettings(zeroAndPausedDto)
        assertNotNull(mapped)
        assertFalse(mapped!!.isAcceptingOrders)
        assertEquals(0L, mapped.shippingFeeVnd)
        assertEquals(0L, mapped.freeShippingThresholdVnd)
        assertEquals(0L, mapped.minimumOrderVnd)
        assertTrue(mapped.estimatedPreparationMinutes == 20)
    }

    private companion object {
        val REMOVE_KEY = Any()
    }
}
