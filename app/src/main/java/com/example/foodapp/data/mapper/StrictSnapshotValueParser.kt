package com.example.foodapp.data.mapper

import com.example.foodapp.data.remote.dto.CategoryDto
import com.example.foodapp.data.remote.dto.FoodDto
import com.example.foodapp.data.remote.dto.StoreSettingsDto
import java.math.BigDecimal
import java.math.BigInteger
import kotlin.math.abs
import kotlin.math.floor

sealed interface OptionalFieldResult<out T> {
    data object Absent : OptionalFieldResult<Nothing>

    data class Present<T>(val value: T) : OptionalFieldResult<T>

    data object Invalid : OptionalFieldResult<Nothing>
}

/**
 * Strict raw-value parser executed directly on untyped Firebase `DataSnapshot.value` payloads
 * BEFORE `CustomClassMapper` can silently truncate fractional numbers (e.g. `81234.75 -> 81234L`),
 * coerce strings/booleans, or lose 64-bit `Long` precision through `Double`.
 *
 * Floating-point exact-integer policy:
 * - Integer JVM types (`Byte`, `Short`, `Int`, `Long`, `BigInteger`) are parsed directly without
 *   converting `Long` through `Double`, preserving full 64-bit integer precision.
 * - Floating-point `Double` / `Float` values for integer fields are accepted ONLY when finite,
 *   having zero fractional part (`floor(v) == v`), AND strictly within the IEEE-754 exact unit
 *   integer range (`|Double| <= 2^53 - 1 = 9_007_199_254_740_991`, `|Float| <= 2^24 - 1 =
 *   16_777_215`) and within the target Kotlin integer range (`Long` or `Int`).
 * - Any fractional part (e.g. `81234.75`, `15000.5`), non-finite value (`NaN`, `±Infinity`),
 *   out-of-precision float, out-of-range integer, `String`, `Boolean`, `List`, or `Map` is rejected
 *   without rounding, truncation, clamping, or default substitution.
 */
object StrictSnapshotValueParser {

    /**
     * Maximum magnitude where every IEEE-754 binary64 integer is represented with unit precision.
     */
    const val MAX_EXACT_DOUBLE_INTEGER: Long = (1L shl 53) - 1L // 9_007_199_254_740_991L

    /**
     * Maximum magnitude where every IEEE-754 binary32 integer is represented with unit precision.
     */
    const val MAX_EXACT_FLOAT_INTEGER: Int = (1 shl 24) - 1 // 16_777_215

    private val LONG_MIN_BIG: BigInteger = BigInteger.valueOf(Long.MIN_VALUE)
    private val LONG_MAX_BIG: BigInteger = BigInteger.valueOf(Long.MAX_VALUE)

    fun parseExactLong(raw: Any?): Long? =
        when (raw) {
            is Long -> raw
            is Int -> raw.toLong()
            is Short -> raw.toLong()
            is Byte -> raw.toLong()
            is BigInteger -> {
                if (raw in LONG_MIN_BIG..LONG_MAX_BIG) raw.toLong() else null
            }

            is Double -> {
                if (
                    !raw.isFinite() ||
                        floor(raw) != raw ||
                        abs(raw) > MAX_EXACT_DOUBLE_INTEGER.toDouble()
                ) {
                    null
                } else {
                    if (raw == 0.0) 0L else raw.toLong()
                }
            }

            is Float -> {
                if (
                    !raw.isFinite() ||
                        floor(raw) != raw ||
                        abs(raw) > MAX_EXACT_FLOAT_INTEGER.toFloat()
                ) {
                    null
                } else {
                    if (raw == 0.0f) 0L else raw.toLong()
                }
            }

            is BigDecimal -> {
                val integer = runCatching { raw.toBigIntegerExact() }.getOrNull() ?: return null
                if (integer in LONG_MIN_BIG..LONG_MAX_BIG) integer.toLong() else null
            }

            else -> null
        }

    fun parseExactInt(raw: Any?): Int? {
        val exactLong = parseExactLong(raw) ?: return null
        if (exactLong < Int.MIN_VALUE.toLong() || exactLong > Int.MAX_VALUE.toLong()) {
            return null
        }
        return exactLong.toInt()
    }

    fun parseOptionalExactInt(raw: Any?): OptionalFieldResult<Int> {
        if (raw == null) return OptionalFieldResult.Absent
        val parsed = parseExactInt(raw) ?: return OptionalFieldResult.Invalid
        return OptionalFieldResult.Present(parsed)
    }

    fun parseOptionalFiniteDouble(raw: Any?): OptionalFieldResult<Double> {
        if (raw == null) return OptionalFieldResult.Absent
        return when (raw) {
            is Double -> {
                if (!raw.isFinite()) {
                    OptionalFieldResult.Invalid
                } else {
                    OptionalFieldResult.Present(if (raw == 0.0) 0.0 else raw)
                }
            }

            is Float -> {
                if (!raw.isFinite()) {
                    OptionalFieldResult.Invalid
                } else {
                    OptionalFieldResult.Present(if (raw == 0.0f) 0.0 else raw.toDouble())
                }
            }

            is Byte -> OptionalFieldResult.Present(raw.toDouble())
            is Short -> OptionalFieldResult.Present(raw.toDouble())
            is Int -> OptionalFieldResult.Present(raw.toDouble())
            is Long -> {
                if (raw in -MAX_EXACT_DOUBLE_INTEGER..MAX_EXACT_DOUBLE_INTEGER) {
                    OptionalFieldResult.Present(raw.toDouble())
                } else {
                    OptionalFieldResult.Invalid
                }
            }

            is BigDecimal -> {
                val doubleValue = raw.toDouble()
                if (!doubleValue.isFinite()) {
                    OptionalFieldResult.Invalid
                } else {
                    OptionalFieldResult.Present(if (doubleValue == 0.0) 0.0 else doubleValue)
                }
            }

            else -> OptionalFieldResult.Invalid
        }
    }

    fun parseRequiredString(raw: Any?): String? = raw as? String

    fun parseOptionalString(raw: Any?): OptionalFieldResult<String> =
        when (raw) {
            null -> OptionalFieldResult.Absent
            is String -> OptionalFieldResult.Present(raw)
            else -> OptionalFieldResult.Invalid
        }

    fun parseRequiredBoolean(raw: Any?): Boolean? = raw as? Boolean

    fun parseCategoryDto(rawValue: Any?): CategoryDto? {
        val map = rawValue as? Map<*, *> ?: return null
        val id =
            when (val idResult = parseOptionalString(map["id"])) {
                is OptionalFieldResult.Absent -> null
                is OptionalFieldResult.Present -> idResult.value
                is OptionalFieldResult.Invalid -> return null
            }
        val name = parseRequiredString(map["name"]) ?: return null
        val imagePath = parseRequiredString(map["imagePath"]) ?: return null
        return CategoryDto(id = id, name = name, imagePath = imagePath)
    }

    fun parseFoodDto(rawValue: Any?): FoodDto? {
        val map = rawValue as? Map<*, *> ?: return null
        val id =
            when (val idResult = parseOptionalString(map["id"])) {
                is OptionalFieldResult.Absent -> null
                is OptionalFieldResult.Present -> idResult.value
                is OptionalFieldResult.Invalid -> return null
            }
        val categoryId = parseRequiredString(map["categoryId"]) ?: return null
        val name = parseRequiredString(map["name"]) ?: return null
        val description = parseRequiredString(map["description"]) ?: return null
        val priceVnd = parseExactLong(map["priceVnd"]) ?: return null
        val imagePath = parseRequiredString(map["imagePath"]) ?: return null
        val rating =
            when (val ratingResult = parseOptionalFiniteDouble(map["rating"])) {
                is OptionalFieldResult.Absent -> null
                is OptionalFieldResult.Present -> ratingResult.value
                is OptionalFieldResult.Invalid -> return null
            }
        val preparationTimeMinutes = parseExactInt(map["preparationTimeMinutes"]) ?: return null
        val calories =
            when (val caloriesResult = parseOptionalExactInt(map["calories"])) {
                is OptionalFieldResult.Absent -> null
                is OptionalFieldResult.Present -> caloriesResult.value
                is OptionalFieldResult.Invalid -> return null
            }
        val isActive = parseRequiredBoolean(map["isActive"]) ?: return null
        val isAvailable = parseRequiredBoolean(map["isAvailable"]) ?: return null
        val isFeatured = parseRequiredBoolean(map["isFeatured"]) ?: return null
        val createdAt = parseExactLong(map["createdAt"]) ?: return null
        val updatedAt = parseExactLong(map["updatedAt"]) ?: return null

        return FoodDto(
            id = id,
            categoryId = categoryId,
            name = name,
            description = description,
            priceVnd = priceVnd,
            imagePath = imagePath,
            rating = rating,
            preparationTimeMinutes = preparationTimeMinutes,
            calories = calories,
            isActive = isActive,
            isAvailable = isAvailable,
            isFeatured = isFeatured,
            createdAt = createdAt,
            updatedAt = updatedAt,
        )
    }

    fun parseStoreSettingsDto(rawValue: Any?): StoreSettingsDto? {
        val map = rawValue as? Map<*, *> ?: return null
        val storeName = parseRequiredString(map["storeName"]) ?: return null
        val address = parseRequiredString(map["address"]) ?: return null
        val phone = parseRequiredString(map["phone"]) ?: return null
        val isAcceptingOrders = parseRequiredBoolean(map["isAcceptingOrders"]) ?: return null
        val openingTime = parseRequiredString(map["openingTime"]) ?: return null
        val closingTime = parseRequiredString(map["closingTime"]) ?: return null
        val timezone = parseRequiredString(map["timezone"]) ?: return null
        val shippingFeeVnd = parseExactLong(map["shippingFeeVnd"]) ?: return null
        val freeShippingThresholdVnd =
            parseExactLong(map["freeShippingThresholdVnd"]) ?: return null
        val minimumOrderVnd = parseExactLong(map["minimumOrderVnd"]) ?: return null
        val estimatedPreparationMinutes =
            parseExactInt(map["estimatedPreparationMinutes"]) ?: return null
        val updatedAt = parseExactLong(map["updatedAt"]) ?: return null

        return StoreSettingsDto(
            storeName = storeName,
            address = address,
            phone = phone,
            isAcceptingOrders = isAcceptingOrders,
            openingTime = openingTime,
            closingTime = closingTime,
            timezone = timezone,
            shippingFeeVnd = shippingFeeVnd,
            freeShippingThresholdVnd = freeShippingThresholdVnd,
            minimumOrderVnd = minimumOrderVnd,
            estimatedPreparationMinutes = estimatedPreparationMinutes,
            updatedAt = updatedAt,
        )
    }
}
