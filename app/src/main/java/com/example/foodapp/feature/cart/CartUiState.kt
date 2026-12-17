package com.example.foodapp.feature.cart

import androidx.annotation.StringRes
import com.example.foodapp.core.ui.StoreSettingsUiState
import com.example.foodapp.domain.model.CartOwner
import com.example.foodapp.domain.model.CartRules
import com.example.foodapp.domain.model.Food
import com.example.foodapp.domain.model.GuestCartMergeStatus
import com.example.foodapp.domain.model.MenuSyncState
import com.example.foodapp.domain.usecase.CartEstimateSummary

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
}

sealed interface CartContentState {
    data object Loading : CartContentState

    data object Empty : CartContentState

    data class ReadError(@get:StringRes @param:StringRes val messageResId: Int) : CartContentState

    data class Content(
        val activeOwner: CartOwner,
        val items: List<CartLineUiModel>,
        val estimate: CartEstimateSummary,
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
