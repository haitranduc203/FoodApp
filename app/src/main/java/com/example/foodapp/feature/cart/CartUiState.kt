package com.example.foodapp.feature.cart

import androidx.annotation.StringRes
import com.example.foodapp.core.ui.StoreSettingsUiState
import com.example.foodapp.domain.model.CartOwner
import com.example.foodapp.domain.model.CartRules
import com.example.foodapp.domain.model.Food
import com.example.foodapp.domain.model.GuestCartMergeStatus
import com.example.foodapp.domain.model.MenuSyncState
import com.example.foodapp.domain.model.StoreSettings
import com.example.foodapp.domain.usecase.CartEstimateSummary
import com.example.foodapp.domain.usecase.CartShippingEstimateStatus

sealed interface CartLineAvailability {
    data class Available(val liveFood: Food) : CartLineAvailability

    data class PriceChanged(val liveFood: Food, val livePriceVnd: Long) : CartLineAvailability

    data object OutOfStock : CartLineAvailability

    data object HiddenOrDeleted : CartLineAvailability

    data object InvalidData : CartLineAvailability

    data object Syncing : CartLineAvailability

    data object Unverified : CartLineAvailability
}

data class CartLineUiModel(
    val cartItemId: Long,
    val foodId: String,
    val foodName: String,
    val imagePath: String,
    val storedUnitPriceVnd: Long,
    val quantity: Int,
    val note: String,
    val savedLineTotalVnd: Long?,
    val liveLineTotalVnd: Long?,
    val availability: CartLineAvailability,
    val isBusy: Boolean,
) {
    val canIncrement: Boolean
        get() =
            !isBusy &&
                quantity < CartRules.MAX_LINE_QUANTITY &&
                availability is CartLineAvailability.Available

    val canDecrement: Boolean
        get() = !isBusy && quantity > CartRules.MIN_LINE_QUANTITY

    val canRemove: Boolean
        get() = !isBusy

    val canEditNote: Boolean
        get() = !isBusy

    val canUpdatePrice: Boolean
        get() = !isBusy && availability is CartLineAvailability.PriceChanged
}

sealed interface CartDialogState {
    data object None : CartDialogState

    data class EditNote(
        val ownerKey: String,
        val cartItemId: Long,
        val foodName: String,
        val draftNote: String,
    ) : CartDialogState

    data class ConfirmClearAll(val ownerKey: String) : CartDialogState
}

sealed interface CartActionMessage {
    data class Resource(@get:StringRes @param:StringRes val messageResId: Int) : CartActionMessage

    data class QuantityLimitExceeded(
        val currentQuantity: Int,
        val requestedQuantity: Int,
        val maxQuantity: Int = CartRules.MAX_LINE_QUANTITY,
    ) : CartActionMessage

    data class PriceUpdated(val foodName: String) : CartActionMessage

    data class PriceChangedAgain(val foodName: String, val newPriceVnd: Long) : CartActionMessage

    data class UndoRestored(val foodName: String) : CartActionMessage

    data class UndoPriceChanged(val foodName: String, val newPriceVnd: Long) : CartActionMessage
}

data class CartUndoCandidate(
    val undoId: Long,
    val owner: CartOwner,
    val sessionGeneration: Long,
    val foodId: String,
    val foodName: String,
    val expectedUnitPriceVnd: Long,
    val quantity: Int,
    val note: String,
    val undoEpoch: Long = 0L,
    val providerSessionGeneration: Long = 0L,
)

sealed interface CartEvent {
    data class ItemRemovedUndoable(val candidate: CartUndoCandidate) : CartEvent

    data object DismissUndoSnackbar : CartEvent
}

data class FreeShippingProgressUiModel(
    val progress: Float,
    val percent: Int,
    val remainingVnd: Long,
    val thresholdVnd: Long,
    val isAchieved: Boolean,
)

/**
 * Computes free-shipping progress strictly from verified [StoreSettings] and verified
 * [CartEstimateSummary].
 *
 * Returns `null` (progress bar MUST stay hidden) whenever settings or menu/items are unverified,
 * shipping is already unconditionally free (`shippingFeeVnd <= 0`), no positive threshold is
 * configured (`freeShippingThresholdVnd <= 0`), or the cart subtotal is non-positive/overflowed.
 */
fun resolveFreeShippingProgress(
    estimate: CartEstimateSummary,
    storeSettingsState: StoreSettingsUiState,
): FreeShippingProgressUiModel? {
    if (estimate.shippingStatus != CartShippingEstimateStatus.VERIFIED) return null
    if (estimate.hasOverflow) return null
    val settings: StoreSettings =
        (storeSettingsState as? StoreSettingsUiState.Success)?.settings ?: return null
    if (settings.shippingFeeVnd <= 0L || settings.freeShippingThresholdVnd <= 0L) return null
    val threshold = estimate.freeShippingThresholdVnd ?: settings.freeShippingThresholdVnd
    if (threshold <= 0L) return null
    val liveSubtotal = estimate.liveSubtotalVnd ?: return null
    if (liveSubtotal <= 0L) return null

    val remaining =
        (estimate.amountToFreeShippingVnd ?: (threshold - liveSubtotal)).coerceAtLeast(0L)
    val achieved = estimate.isFreeShippingApplied || remaining == 0L
    val rawProgress =
        if (achieved) {
            1f
        } else {
            (liveSubtotal.toDouble() / threshold.toDouble()).toFloat().coerceIn(0f, 1f)
        }
    return FreeShippingProgressUiModel(
        progress = rawProgress,
        percent = (rawProgress * 100f).toInt().coerceIn(0, 100),
        remainingVnd = if (achieved) 0L else remaining,
        thresholdVnd = threshold,
        isAchieved = achieved,
    )
}

sealed interface CartContentState {
    data object Loading : CartContentState

    data object Empty : CartContentState

    data class ReadError(@get:StringRes @param:StringRes val messageResId: Int) : CartContentState

    data class Content(
        val activeOwner: CartOwner,
        val items: List<CartLineUiModel>,
        val estimate: CartEstimateSummary,
        val sessionGeneration: Long = 0L,
    ) : CartContentState
}

data class CartScreenUiState(
    val contentState: CartContentState = CartContentState.Loading,
    val totalBadgeQuantity: Int = 0,
    val menuSyncState: MenuSyncState = MenuSyncState.Syncing,
    val storeSettingsState: StoreSettingsUiState = StoreSettingsUiState.Loading,
    val isStorePaused: Boolean = false,
    val isClearingAll: Boolean = false,
    val dialogState: CartDialogState = CartDialogState.None,
    val actionMessage: CartActionMessage? = null,
    val isGuestSession: Boolean = true,
    val guestCartMergeStatus: GuestCartMergeStatus = GuestCartMergeStatus.None,
)
