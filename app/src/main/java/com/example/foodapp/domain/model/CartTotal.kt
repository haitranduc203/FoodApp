package com.example.foodapp.domain.model

data class CartTotalSummary(val lineCount: Int, val totalQuantity: Int, val subtotalVnd: Long)

enum class CartTotalInvalidReason {
    NON_POSITIVE_PRICE,
    INVALID_QUANTITY,
}

enum class CartTotalOverflowReason {
    LINE_TOTAL_OVERFLOW,
    SUBTOTAL_OVERFLOW,
    TOTAL_QUANTITY_OVERFLOW,
}

sealed interface CartTotalResult {
    data class Success(val summary: CartTotalSummary) : CartTotalResult

    data class InvalidItem(val index: Int, val foodId: String, val reason: CartTotalInvalidReason) :
        CartTotalResult

    data class Overflow(val reason: CartTotalOverflowReason) : CartTotalResult
}
