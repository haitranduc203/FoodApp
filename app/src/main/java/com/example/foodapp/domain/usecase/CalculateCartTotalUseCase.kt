package com.example.foodapp.domain.usecase

import com.example.foodapp.domain.model.CartItem
import com.example.foodapp.domain.model.CartRules
import com.example.foodapp.domain.model.CartTotalInvalidReason
import com.example.foodapp.domain.model.CartTotalOverflowReason
import com.example.foodapp.domain.model.CartTotalResult
import com.example.foodapp.domain.model.CartTotalSummary
import javax.inject.Inject

/**
 * Pure domain calculation of cart line count, total quantity, and integer VNĐ subtotal (`Σ
 * unitPriceVnd * quantity`). Never uses floating-point arithmetic, does not include shipping fees
 * or discounts, and surfaces invalid items or arithmetic overflow via [CartTotalResult].
 */
class CalculateCartTotalUseCase @Inject constructor() {

    operator fun invoke(items: List<CartItem>): CartTotalResult {
        var totalQuantity = 0
        var subtotalVnd = 0L

        for ((index, item) in items.withIndex()) {
            if (item.unitPriceVnd <= 0L) {
                return CartTotalResult.InvalidItem(
                    index = index,
                    foodId = item.foodId,
                    reason = CartTotalInvalidReason.NON_POSITIVE_PRICE,
                )
            }
            if (!CartRules.isValidLineQuantity(item.quantity)) {
                return CartTotalResult.InvalidItem(
                    index = index,
                    foodId = item.foodId,
                    reason = CartTotalInvalidReason.INVALID_QUANTITY,
                )
            }

            val lineTotalVnd =
                CartRules.multiplyExactVndOrNull(item.unitPriceVnd, item.quantity)
                    ?: return CartTotalResult.Overflow(CartTotalOverflowReason.LINE_TOTAL_OVERFLOW)

            subtotalVnd =
                CartRules.addExactVndOrNull(subtotalVnd, lineTotalVnd)
                    ?: return CartTotalResult.Overflow(CartTotalOverflowReason.SUBTOTAL_OVERFLOW)

            totalQuantity =
                CartRules.addExactIntOrNull(totalQuantity, item.quantity)
                    ?: return CartTotalResult.Overflow(
                        CartTotalOverflowReason.TOTAL_QUANTITY_OVERFLOW
                    )
        }

        return CartTotalResult.Success(
            CartTotalSummary(
                lineCount = items.size,
                totalQuantity = totalQuantity,
                subtotalVnd = subtotalVnd,
            )
        )
    }
}
