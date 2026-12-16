package com.example.foodapp.domain.usecase

import com.example.foodapp.domain.model.CartItem
import com.example.foodapp.domain.model.CartRules
import com.example.foodapp.domain.model.CartTotalResult
import com.example.foodapp.domain.model.StoreSettings
import javax.inject.Inject

sealed interface StoreSettingsEstimateInput {
    data object Loading : StoreSettingsEstimateInput

    data object Error : StoreSettingsEstimateInput

    data object Missing : StoreSettingsEstimateInput

    data class Verified(val settings: StoreSettings) : StoreSettingsEstimateInput
}

enum class CartShippingEstimateStatus {
    EMPTY_CART,
    VERIFIED,
    UNVERIFIED_STORE_SETTINGS_LOADING,
    UNVERIFIED_STORE_SETTINGS_ERROR,
    UNVERIFIED_STORE_SETTINGS_MISSING,
    UNVERIFIED_MENU_OR_ITEMS,
    OVERFLOW,
}

data class CartEstimateSummary(
    val lineCount: Int,
    val totalQuantity: Int,
    val savedSubtotalVnd: Long,
    val liveSubtotalVnd: Long?,
    val hasPriceDifference: Boolean,
    val shippingStatus: CartShippingEstimateStatus,
    val shippingFeeVnd: Long?,
    val estimatedTotalVnd: Long?,
    val freeShippingThresholdVnd: Long?,
    val amountToFreeShippingVnd: Long?,
    val minimumOrderVnd: Long?,
    val amountToMinimumOrderVnd: Long?,
    val isFreeShippingApplied: Boolean,
    val hasOverflow: Boolean,
)

/**
 * Pure domain calculation of saved subtotal, live-verified subtotal, estimated shipping fee,
 * free-shipping progress, minimum-order progress, and estimated total using strictly integer `Long`
 * VNĐ arithmetic.
 *
 * Never uses floating-point arithmetic, never hardcodes shipping/threshold defaults, never charges
 * shipping on an empty cart, and never reports shipping `0 ₫` or a confirmed total when
 * [StoreSettings] or live item prices/availability are unverified.
 */
class CalculateCartEstimateUseCase
@Inject
constructor(private val calculateCartTotalUseCase: CalculateCartTotalUseCase) {

    operator fun invoke(
        items: List<CartItem>,
        livePricesByFoodId: Map<String, Long>?,
        storeSettingsInput: StoreSettingsEstimateInput,
    ): CartEstimateSummary {
        if (items.isEmpty()) {
            return CartEstimateSummary(
                lineCount = 0,
                totalQuantity = 0,
                savedSubtotalVnd = 0L,
                liveSubtotalVnd = 0L,
                hasPriceDifference = false,
                shippingStatus = CartShippingEstimateStatus.EMPTY_CART,
                shippingFeeVnd = 0L,
                estimatedTotalVnd = 0L,
                freeShippingThresholdVnd = null,
                amountToFreeShippingVnd = null,
                minimumOrderVnd = null,
                amountToMinimumOrderVnd = null,
                isFreeShippingApplied = false,
                hasOverflow = false,
            )
        }

        val savedTotal =
            when (val result = calculateCartTotalUseCase(items)) {
                is CartTotalResult.Success -> result.summary
                is CartTotalResult.Overflow,
                is CartTotalResult.InvalidItem -> {
                    return overflowSummary(lineCount = items.size)
                }
            }

        if (livePricesByFoodId == null) {
            return unverifiedSummary(
                lineCount = savedTotal.lineCount,
                totalQuantity = savedTotal.totalQuantity,
                savedSubtotalVnd = savedTotal.subtotalVnd,
                liveSubtotalVnd = null,
                hasPriceDifference = false,
                status = CartShippingEstimateStatus.UNVERIFIED_MENU_OR_ITEMS,
            )
        }

        var hasPriceDifference = false
        val repricedItems = ArrayList<CartItem>(items.size)
        for (item in items) {
            val livePrice = livePricesByFoodId[item.foodId]
            if (livePrice == null || livePrice <= 0L) {
                return unverifiedSummary(
                    lineCount = savedTotal.lineCount,
                    totalQuantity = savedTotal.totalQuantity,
                    savedSubtotalVnd = savedTotal.subtotalVnd,
                    liveSubtotalVnd = null,
                    hasPriceDifference = false,
                    status = CartShippingEstimateStatus.UNVERIFIED_MENU_OR_ITEMS,
                )
            }
            if (livePrice != item.unitPriceVnd) {
                hasPriceDifference = true
            }
            repricedItems.add(item.copy(unitPriceVnd = livePrice))
        }

        val liveTotal =
            when (val result = calculateCartTotalUseCase(repricedItems)) {
                is CartTotalResult.Success -> result.summary
                is CartTotalResult.Overflow,
                is CartTotalResult.InvalidItem -> {
                    return overflowSummary(
                        lineCount = savedTotal.lineCount,
                        totalQuantity = savedTotal.totalQuantity,
                        savedSubtotalVnd = savedTotal.subtotalVnd,
                        hasPriceDifference = hasPriceDifference,
                    )
                }
            }

        val settings =
            when (storeSettingsInput) {
                is StoreSettingsEstimateInput.Loading -> {
                    return unverifiedSummary(
                        lineCount = savedTotal.lineCount,
                        totalQuantity = savedTotal.totalQuantity,
                        savedSubtotalVnd = savedTotal.subtotalVnd,
                        liveSubtotalVnd = liveTotal.subtotalVnd,
                        hasPriceDifference = hasPriceDifference,
                        status = CartShippingEstimateStatus.UNVERIFIED_STORE_SETTINGS_LOADING,
                    )
                }

                is StoreSettingsEstimateInput.Error -> {
                    return unverifiedSummary(
                        lineCount = savedTotal.lineCount,
                        totalQuantity = savedTotal.totalQuantity,
                        savedSubtotalVnd = savedTotal.subtotalVnd,
                        liveSubtotalVnd = liveTotal.subtotalVnd,
                        hasPriceDifference = hasPriceDifference,
                        status = CartShippingEstimateStatus.UNVERIFIED_STORE_SETTINGS_ERROR,
                    )
                }

                is StoreSettingsEstimateInput.Missing -> {
                    return unverifiedSummary(
                        lineCount = savedTotal.lineCount,
                        totalQuantity = savedTotal.totalQuantity,
                        savedSubtotalVnd = savedTotal.subtotalVnd,
                        liveSubtotalVnd = liveTotal.subtotalVnd,
                        hasPriceDifference = hasPriceDifference,
                        status = CartShippingEstimateStatus.UNVERIFIED_STORE_SETTINGS_MISSING,
                    )
                }

                is StoreSettingsEstimateInput.Verified -> storeSettingsInput.settings
            }

        if (
            settings.shippingFeeVnd < 0L ||
                settings.freeShippingThresholdVnd < 0L ||
                settings.minimumOrderVnd < 0L
        ) {
            return unverifiedSummary(
                lineCount = savedTotal.lineCount,
                totalQuantity = savedTotal.totalQuantity,
                savedSubtotalVnd = savedTotal.subtotalVnd,
                liveSubtotalVnd = liveTotal.subtotalVnd,
                hasPriceDifference = hasPriceDifference,
                status = CartShippingEstimateStatus.UNVERIFIED_STORE_SETTINGS_ERROR,
            )
        }

        val baseSubtotalVnd = liveTotal.subtotalVnd
        val isFreeShipping =
            settings.shippingFeeVnd == 0L || baseSubtotalVnd >= settings.freeShippingThresholdVnd
        val shippingFeeVnd = if (isFreeShipping) 0L else settings.shippingFeeVnd
        val amountToFreeShippingVnd =
            if (isFreeShipping) 0L else settings.freeShippingThresholdVnd - baseSubtotalVnd
        val amountToMinimumOrderVnd =
            if (baseSubtotalVnd >= settings.minimumOrderVnd) {
                0L
            } else {
                settings.minimumOrderVnd - baseSubtotalVnd
            }

        val estimatedTotalVnd =
            CartRules.addExactVndOrNull(baseSubtotalVnd, shippingFeeVnd)
                ?: return overflowSummary(
                    lineCount = savedTotal.lineCount,
                    totalQuantity = savedTotal.totalQuantity,
                    savedSubtotalVnd = savedTotal.subtotalVnd,
                    hasPriceDifference = hasPriceDifference,
                )

        return CartEstimateSummary(
            lineCount = savedTotal.lineCount,
            totalQuantity = savedTotal.totalQuantity,
            savedSubtotalVnd = savedTotal.subtotalVnd,
            liveSubtotalVnd = liveTotal.subtotalVnd,
            hasPriceDifference = hasPriceDifference,
            shippingStatus = CartShippingEstimateStatus.VERIFIED,
            shippingFeeVnd = shippingFeeVnd,
            estimatedTotalVnd = estimatedTotalVnd,
            freeShippingThresholdVnd = settings.freeShippingThresholdVnd,
            amountToFreeShippingVnd = amountToFreeShippingVnd,
            minimumOrderVnd = settings.minimumOrderVnd,
            amountToMinimumOrderVnd = amountToMinimumOrderVnd,
            isFreeShippingApplied = isFreeShipping,
            hasOverflow = false,
        )
    }

    private fun unverifiedSummary(
        lineCount: Int,
        totalQuantity: Int,
        savedSubtotalVnd: Long,
        liveSubtotalVnd: Long?,
        hasPriceDifference: Boolean,
        status: CartShippingEstimateStatus,
    ): CartEstimateSummary =
        CartEstimateSummary(
            lineCount = lineCount,
            totalQuantity = totalQuantity,
            savedSubtotalVnd = savedSubtotalVnd,
            liveSubtotalVnd = liveSubtotalVnd,
            hasPriceDifference = hasPriceDifference,
            shippingStatus = status,
            shippingFeeVnd = null,
            estimatedTotalVnd = null,
            freeShippingThresholdVnd = null,
            amountToFreeShippingVnd = null,
            minimumOrderVnd = null,
            amountToMinimumOrderVnd = null,
            isFreeShippingApplied = false,
            hasOverflow = false,
        )

    private fun overflowSummary(
        lineCount: Int,
        totalQuantity: Int = 0,
        savedSubtotalVnd: Long = 0L,
        hasPriceDifference: Boolean = false,
    ): CartEstimateSummary =
        CartEstimateSummary(
            lineCount = lineCount,
            totalQuantity = totalQuantity,
            savedSubtotalVnd = savedSubtotalVnd,
            liveSubtotalVnd = null,
            hasPriceDifference = hasPriceDifference,
            shippingStatus = CartShippingEstimateStatus.OVERFLOW,
            shippingFeeVnd = null,
            estimatedTotalVnd = null,
            freeShippingThresholdVnd = null,
            amountToFreeShippingVnd = null,
            minimumOrderVnd = null,
            amountToMinimumOrderVnd = null,
            isFreeShippingApplied = false,
            hasOverflow = true,
        )
}
