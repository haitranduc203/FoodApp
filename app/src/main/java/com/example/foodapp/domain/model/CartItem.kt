package com.example.foodapp.domain.model

/**
 * Domain model representing one cart line item.
 *
 * Preserves the exact 5-argument Java constructor signature via [@JvmOverloads] for legacy
 * [com.example.foodapp.Helper.TinyDB] compatibility until UI migration completes in a later task.
 * Legacy TinyDB items default to `owner = null` rather than fabricating a synthetic guest session;
 * Room-backed items always carry an explicit non-null [CartOwner].
 */
data class CartItem
@JvmOverloads
constructor(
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
