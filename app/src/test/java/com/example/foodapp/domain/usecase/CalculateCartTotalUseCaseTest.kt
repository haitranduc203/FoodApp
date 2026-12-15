package com.example.foodapp.domain.usecase

import com.example.foodapp.domain.model.CartItem
import com.example.foodapp.domain.model.CartRules
import com.example.foodapp.domain.model.CartTotalInvalidReason
import com.example.foodapp.domain.model.CartTotalOverflowReason
import com.example.foodapp.domain.model.CartTotalResult
import com.example.foodapp.domain.model.CartTotalSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CalculateCartTotalUseCaseTest {

    private val useCase = CalculateCartTotalUseCase()

    @Test
    fun invoke_emptyCart_returnsZeroSummary() {
        assertEquals(
            CartTotalResult.Success(
                CartTotalSummary(lineCount = 0, totalQuantity = 0, subtotalVnd = 0L)
            ),
            useCase(emptyList()),
        )
    }

    @Test
    fun invoke_standardVietnameseMenuItems_matchesExactIntegerVndSubtotal() {
        // 2 × 89.000 + 1 × 119.000 = 297.000 ₫ (no shipping fee or discount applied here)
        val items =
            listOf(
                CartItem(
                    foodId = "food_001",
                    foodName = "Pizza phô mai Margherita",
                    imagePath = "file:///android_asset/food/margherita.jpg",
                    unitPriceVnd = 89_000L,
                    quantity = 2,
                    note = "",
                ),
                CartItem(
                    foodId = "food_002",
                    foodName = "Pizza xúc xích Pepperoni",
                    imagePath = "file:///android_asset/food/pepperoni.jpg",
                    unitPriceVnd = 119_000L,
                    quantity = 1,
                    note = "Thêm phô mai",
                ),
            )

        assertEquals(
            CartTotalResult.Success(
                CartTotalSummary(lineCount = 2, totalQuantity = 3, subtotalVnd = 297_000L)
            ),
            useCase(items),
        )
    }

    @Test
    fun invoke_sameFoodWithDifferentNotes_countsSeparateLinesAndAccurateTotals() {
        val items =
            listOf(
                CartItem(
                    foodId = "food_001",
                    foodName = "Pizza phô mai Margherita",
                    imagePath = "file:///android_asset/food/margherita.jpg",
                    unitPriceVnd = 89_000L,
                    quantity = 1,
                    note = "Ít phô mai",
                ),
                CartItem(
                    foodId = "food_001",
                    foodName = "Pizza phô mai Margherita",
                    imagePath = "file:///android_asset/food/margherita.jpg",
                    unitPriceVnd = 89_000L,
                    quantity = 99,
                    note = "Nhiều phô mai",
                ),
            )

        assertEquals(
            CartTotalResult.Success(
                CartTotalSummary(lineCount = 2, totalQuantity = 100, subtotalVnd = 8_900_000L)
            ),
            useCase(items),
        )
    }

    @Test
    fun invoke_rejectsNonPositivePricesAndOutOfBoundsQuantities() {
        val base =
            CartItem(
                foodId = "food_001",
                foodName = "Pizza",
                imagePath = "",
                unitPriceVnd = 89_000L,
                quantity = 1,
            )

        assertEquals(
            CartTotalResult.InvalidItem(0, "food_001", CartTotalInvalidReason.NON_POSITIVE_PRICE),
            useCase(listOf(base.copy(unitPriceVnd = 0L))),
        )
        assertEquals(
            CartTotalResult.InvalidItem(0, "food_001", CartTotalInvalidReason.NON_POSITIVE_PRICE),
            useCase(listOf(base.copy(unitPriceVnd = -50_000L))),
        )
        assertEquals(
            CartTotalResult.InvalidItem(0, "food_001", CartTotalInvalidReason.INVALID_QUANTITY),
            useCase(listOf(base.copy(quantity = 0))),
        )
        assertEquals(
            CartTotalResult.InvalidItem(0, "food_001", CartTotalInvalidReason.INVALID_QUANTITY),
            useCase(listOf(base.copy(quantity = -1))),
        )
        assertEquals(
            CartTotalResult.InvalidItem(1, "food_002", CartTotalInvalidReason.INVALID_QUANTITY),
            useCase(listOf(base, base.copy(foodId = "food_002", quantity = 100))),
        )
    }

    @Test
    fun invoke_detectsMultiplicationAndAdditionOverflowCleanly() {
        val hugeUnitPrice = Long.MAX_VALUE / 2L + 10L
        val lineOverflowItem =
            CartItem(
                foodId = "food_max",
                foodName = "Overflow Line",
                imagePath = "",
                unitPriceVnd = hugeUnitPrice,
                quantity = 2,
            )
        assertEquals(
            CartTotalResult.Overflow(CartTotalOverflowReason.LINE_TOTAL_OVERFLOW),
            useCase(listOf(lineOverflowItem)),
        )

        val validLargeSingle = lineOverflowItem.copy(quantity = 1)
        assertEquals(
            CartTotalResult.Overflow(CartTotalOverflowReason.SUBTOTAL_OVERFLOW),
            useCase(listOf(validLargeSingle, validLargeSingle.copy(foodId = "food_max_2"))),
        )

        assertNull(CartRules.addExactIntOrNull(Int.MAX_VALUE - 1, 2))
        assertNull(CartRules.addExactVndOrNull(Long.MAX_VALUE - 10L, 11L))
        assertNull(CartRules.multiplyExactVndOrNull(Long.MAX_VALUE / 3L + 1L, 3))
    }
}
