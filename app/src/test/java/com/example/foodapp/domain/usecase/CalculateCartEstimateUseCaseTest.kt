package com.example.foodapp.domain.usecase

import com.example.foodapp.domain.model.CartItem
import com.example.foodapp.testutil.TestMenuFixtures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CalculateCartEstimateUseCaseTest {

    private val useCase = CalculateCartEstimateUseCase(CalculateCartTotalUseCase())
    private val defaultSettings =
        TestMenuFixtures.storeSettings(
            shippingFeeVnd = 15_000L,
            freeShippingThresholdVnd = 150_000L,
            minimumOrderVnd = 30_000L,
        )

    private fun line(
        foodId: String = "food_001",
        priceVnd: Long = 89_000L,
        quantity: Int = 1,
    ): CartItem =
        CartItem(
            foodId = foodId,
            foodName = "Món thử nghiệm",
            imagePath = "file:///android_asset/food/margherita.jpg",
            unitPriceVnd = priceVnd,
            quantity = quantity,
            note = "",
        )

    @Test
    fun tc14_emptyCart_chargesZeroShippingAndZeroTotal() {
        val result =
            useCase(
                items = emptyList(),
                livePricesByFoodId = emptyMap(),
                storeSettingsInput = StoreSettingsEstimateInput.Verified(defaultSettings),
            )

        assertEquals(CartShippingEstimateStatus.EMPTY_CART, result.shippingStatus)
        assertEquals(0, result.lineCount)
        assertEquals(0, result.totalQuantity)
        assertEquals(0L, result.savedSubtotalVnd)
        assertEquals(0L, result.shippingFeeVnd)
        assertEquals(0L, result.estimatedTotalVnd)
        assertFalse(result.isFreeShippingApplied)
    }

    @Test
    fun tc14_freeShippingThresholdBoundaries_149999_150000_150001() {
        val below =
            useCase(
                items = listOf(line(priceVnd = 149_999L, quantity = 1)),
                livePricesByFoodId = mapOf("food_001" to 149_999L),
                storeSettingsInput = StoreSettingsEstimateInput.Verified(defaultSettings),
            )
        assertEquals(CartShippingEstimateStatus.VERIFIED, below.shippingStatus)
        assertEquals(15_000L, below.shippingFeeVnd)
        assertEquals(1L, below.amountToFreeShippingVnd)
        assertEquals(164_999L, below.estimatedTotalVnd)
        assertFalse(below.isFreeShippingApplied)

        val exact =
            useCase(
                items = listOf(line(priceVnd = 150_000L, quantity = 1)),
                livePricesByFoodId = mapOf("food_001" to 150_000L),
                storeSettingsInput = StoreSettingsEstimateInput.Verified(defaultSettings),
            )
        assertEquals(CartShippingEstimateStatus.VERIFIED, exact.shippingStatus)
        assertEquals(0L, exact.shippingFeeVnd)
        assertEquals(0L, exact.amountToFreeShippingVnd)
        assertEquals(150_000L, exact.estimatedTotalVnd)
        assertTrue(exact.isFreeShippingApplied)

        val above =
            useCase(
                items = listOf(line(priceVnd = 150_001L, quantity = 1)),
                livePricesByFoodId = mapOf("food_001" to 150_001L),
                storeSettingsInput = StoreSettingsEstimateInput.Verified(defaultSettings),
            )
        assertEquals(CartShippingEstimateStatus.VERIFIED, above.shippingStatus)
        assertEquals(0L, above.shippingFeeVnd)
        assertEquals(0L, above.amountToFreeShippingVnd)
        assertEquals(150_001L, above.estimatedTotalVnd)
        assertTrue(above.isFreeShippingApplied)
    }

    @Test
    fun tc14_zeroShippingFee_changedSettings_andMinimumOrderHint() {
        val freeStore =
            defaultSettings.copy(
                shippingFeeVnd = 0L,
                freeShippingThresholdVnd = 200_000L,
                minimumOrderVnd = 100_000L,
            )
        val freeResult =
            useCase(
                items = listOf(line(priceVnd = 89_000L, quantity = 1)),
                livePricesByFoodId = mapOf("food_001" to 89_000L),
                storeSettingsInput = StoreSettingsEstimateInput.Verified(freeStore),
            )
        assertEquals(CartShippingEstimateStatus.VERIFIED, freeResult.shippingStatus)
        assertEquals(0L, freeResult.shippingFeeVnd)
        assertEquals(0L, freeResult.amountToFreeShippingVnd)
        assertTrue(freeResult.isFreeShippingApplied)
        assertEquals(11_000L, freeResult.amountToMinimumOrderVnd)
        assertEquals(89_000L, freeResult.estimatedTotalVnd)

        val higherFeeStore =
            defaultSettings.copy(
                shippingFeeVnd = 25_000L,
                freeShippingThresholdVnd = 200_000L,
                minimumOrderVnd = 50_000L,
            )
        val changedResult =
            useCase(
                items = listOf(line(priceVnd = 89_000L, quantity = 2)),
                livePricesByFoodId = mapOf("food_001" to 89_000L),
                storeSettingsInput = StoreSettingsEstimateInput.Verified(higherFeeStore),
            )
        assertEquals(25_000L, changedResult.shippingFeeVnd)
        assertEquals(22_000L, changedResult.amountToFreeShippingVnd)
        assertEquals(0L, changedResult.amountToMinimumOrderVnd)
        assertEquals(203_000L, changedResult.estimatedTotalVnd)
    }

    @Test
    fun tc14_livePriceDifference_separatesSavedSubtotalFromLiveEstimate() {
        // Saved in Room: 2 × 89.000 = 178.000 ₫; live price dropped to 70.000 -> live 140.000 ₫
        // (< 150.000 free threshold so live shipping is 15.000 ₫, live total 155.000 ₫).
        val result =
            useCase(
                items = listOf(line(priceVnd = 89_000L, quantity = 2)),
                livePricesByFoodId = mapOf("food_001" to 70_000L),
                storeSettingsInput = StoreSettingsEstimateInput.Verified(defaultSettings),
            )
        assertTrue(result.hasPriceDifference)
        assertEquals(178_000L, result.savedSubtotalVnd)
        assertEquals(140_000L, result.liveSubtotalVnd)
        assertEquals(15_000L, result.shippingFeeVnd)
        assertEquals(155_000L, result.estimatedTotalVnd)
        assertEquals(10_000L, result.amountToFreeShippingVnd)
    }

    @Test
    fun tc14_unverifiedSettingsAndUnverifiedMenu_neverReportZeroFeeOrConfirmedTotal() {
        val items = listOf(line(priceVnd = 89_000L, quantity = 1))

        val settingsError =
            useCase(
                items = items,
                livePricesByFoodId = mapOf("food_001" to 89_000L),
                storeSettingsInput = StoreSettingsEstimateInput.Error,
            )
        assertEquals(
            CartShippingEstimateStatus.UNVERIFIED_STORE_SETTINGS_ERROR,
            settingsError.shippingStatus,
        )
        assertNull(settingsError.shippingFeeVnd)
        assertNull(settingsError.estimatedTotalVnd)
        assertEquals(89_000L, settingsError.savedSubtotalVnd)

        val settingsLoading =
            useCase(
                items = items,
                livePricesByFoodId = mapOf("food_001" to 89_000L),
                storeSettingsInput = StoreSettingsEstimateInput.Loading,
            )
        assertEquals(
            CartShippingEstimateStatus.UNVERIFIED_STORE_SETTINGS_LOADING,
            settingsLoading.shippingStatus,
        )
        assertNull(settingsLoading.shippingFeeVnd)
        assertNull(settingsLoading.estimatedTotalVnd)

        val unverifiedMenu =
            useCase(
                items = items,
                livePricesByFoodId = null,
                storeSettingsInput = StoreSettingsEstimateInput.Verified(defaultSettings),
            )
        assertEquals(
            CartShippingEstimateStatus.UNVERIFIED_MENU_OR_ITEMS,
            unverifiedMenu.shippingStatus,
        )
        assertNull(unverifiedMenu.liveSubtotalVnd)
        assertNull(unverifiedMenu.shippingFeeVnd)
        assertNull(unverifiedMenu.estimatedTotalVnd)
        assertEquals(89_000L, unverifiedMenu.savedSubtotalVnd)
    }

    @Test
    fun tc14_overflowInLineSubtotalOrTotalPlusShipping_returnsOverflowState() {
        val hugeSettings =
            defaultSettings.copy(
                shippingFeeVnd = 20_000L,
                freeShippingThresholdVnd = Long.MAX_VALUE,
            )
        val nearMax = Long.MAX_VALUE - 5_000L
        val shippingOverflow =
            useCase(
                items = listOf(line(priceVnd = nearMax, quantity = 1)),
                livePricesByFoodId = mapOf("food_001" to nearMax),
                storeSettingsInput = StoreSettingsEstimateInput.Verified(hugeSettings),
            )
        assertEquals(CartShippingEstimateStatus.OVERFLOW, shippingOverflow.shippingStatus)
        assertTrue(shippingOverflow.hasOverflow)
        assertNull(shippingOverflow.estimatedTotalVnd)
        assertNull(shippingOverflow.shippingFeeVnd)

        val lineOverflow =
            useCase(
                items = listOf(line(priceVnd = Long.MAX_VALUE / 2L + 10L, quantity = 2)),
                livePricesByFoodId = mapOf("food_001" to Long.MAX_VALUE / 2L + 10L),
                storeSettingsInput = StoreSettingsEstimateInput.Verified(defaultSettings),
            )
        assertEquals(CartShippingEstimateStatus.OVERFLOW, lineOverflow.shippingStatus)
        assertTrue(lineOverflow.hasOverflow)
        assertNull(lineOverflow.estimatedTotalVnd)
    }
}
