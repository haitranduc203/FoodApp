package com.example.foodapp.domain.model

/**
 * Domain model representing one Room-backed cart line item.
 *
 * Room-backed items carry an explicit [CartOwner]; unit tests constructing standalone value
 * fixtures may omit [owner].
 */
data class CartItem(
    val foodId: String,
    val foodName: String,
    val imagePath: String,
    val unitPriceVnd: Long,
    val quantity: Int,
    val note: String = "",
    val id: Long = 0L,
    val owner: CartOwner? = null,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
) {
    /**
     * Exact integer line total (`unitPriceVnd * quantity`) in VNĐ. Throws [ArithmeticException] on
     * `Long` multiplication overflow so callers never silently wrap to negative amounts.
     */
    val lineTotalVnd: Long
        get() = CartRules.multiplyExactLineTotalVnd(unitPriceVnd, quantity)
}
