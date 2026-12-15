package com.example.foodapp.domain.model

/**
 * Pure domain business rules for Room-backed cart lines, note normalization, quantity bounds,
 * validation, and overflow-safe integer VNĐ math.
 */
object CartRules {
    const val MIN_LINE_QUANTITY: Int = 1
    const val MAX_LINE_QUANTITY: Int = 99

    /**
     * Normalizes a line item note:
     * - `null`, empty, or whitespace-only strings all normalize to `""`.
     * - Trims leading and trailing whitespace.
     * - Preserves Vietnamese diacritics, letter case, and internal whitespace verbatim.
     */
    fun normalizeNote(rawNote: String?): String = rawNote?.trim().orEmpty()

    fun isValidLineQuantity(quantity: Int): Boolean =
        quantity in MIN_LINE_QUANTITY..MAX_LINE_QUANTITY

    /**
     * Returns `currentQuantity + delta` if within `[MIN_LINE_QUANTITY, MAX_LINE_QUANTITY]`, or
     * `null` if either input is non-positive or the sum exceeds [MAX_LINE_QUANTITY]. Uses `Long`
     * addition to prevent `Int` overflow.
     */
    fun addWithinLineLimit(currentQuantity: Int, delta: Int): Int? {
        if (currentQuantity < 0 || delta <= 0) return null
        val sum = currentQuantity.toLong() + delta.toLong()
        return if (sum in MIN_LINE_QUANTITY.toLong()..MAX_LINE_QUANTITY.toLong()) {
            sum.toInt()
        } else {
            null
        }
    }

    fun isValidGuestSessionId(guestSessionId: String?): Boolean {
        if (guestSessionId.isNullOrBlank()) return false
        if (guestSessionId != guestSessionId.trim()) return false
        if (guestSessionId.any { it.code < 0x20 || it.code == 0x7F }) return false
        return true
    }

    fun validateFoodForCart(food: Food): CartFoodInvalidReason? {
        if (food.id.isBlank() || food.id != food.id.trim()) {
            return CartFoodInvalidReason.INVALID_ID
        }
        if (food.name.isBlank()) {
            return CartFoodInvalidReason.BLANK_NAME
        }
        if (food.priceVnd <= 0L) {
            return CartFoodInvalidReason.INVALID_PRICE
        }
        if (!food.isActive) {
            return CartFoodInvalidReason.INACTIVE
        }
        if (!food.isAvailable) {
            return CartFoodInvalidReason.OUT_OF_STOCK
        }
        if (!food.canBeOrdered) {
            return CartFoodInvalidReason.NOT_ORDERABLE
        }
        return null
    }

    /**
     * Exact integer multiplication (`unitPriceVnd * quantity`) returning `null` on negative inputs
     * or `Long` overflow. Never uses floating-point arithmetic.
     */
    fun multiplyExactVndOrNull(unitPriceVnd: Long, quantity: Int): Long? {
        if (unitPriceVnd < 0L || quantity < 0) return null
        if (unitPriceVnd == 0L || quantity == 0) return 0L
        val qtyLong = quantity.toLong()
        return if (unitPriceVnd > Long.MAX_VALUE / qtyLong) null else unitPriceVnd * qtyLong
    }

    /**
     * Exact integer multiplication for [CartItem.lineTotalVnd]; throws [ArithmeticException] on
     * overflow or [IllegalArgumentException] on negative values so overflow is never silent.
     */
    fun multiplyExactLineTotalVnd(unitPriceVnd: Long, quantity: Int): Long {
        require(unitPriceVnd >= 0L) { "unitPriceVnd must be non-negative, got $unitPriceVnd" }
        require(quantity >= 0) { "quantity must be non-negative, got $quantity" }
        return multiplyExactVndOrNull(unitPriceVnd, quantity)
            ?: throw ArithmeticException("Line total VNĐ overflow: $unitPriceVnd * $quantity")
    }

    /** Exact non-negative `Long` addition returning `null` on overflow or negative operands. */
    fun addExactVndOrNull(left: Long, right: Long): Long? {
        if (left < 0L || right < 0L) return null
        return if (left > Long.MAX_VALUE - right) null else left + right
    }

    /** Exact non-negative `Int` addition returning `null` on overflow or negative operands. */
    fun addExactIntOrNull(left: Int, right: Int): Int? {
        if (left < 0 || right < 0) return null
        return if (left > Int.MAX_VALUE - right) null else left + right
    }
}
