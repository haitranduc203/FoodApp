package com.example.foodapp.feature.checkout

import androidx.annotation.StringRes
import com.example.foodapp.domain.model.OrderErrorCode
import com.example.foodapp.domain.model.PendingCheckout
import com.example.foodapp.domain.model.StoreSettings
import com.example.foodapp.domain.model.UserAddress
import com.example.foodapp.domain.usecase.CheckoutBlockReason
import com.example.foodapp.domain.usecase.CheckoutQuote
import com.example.foodapp.domain.usecase.QuoteChangeDetail
import com.example.foodapp.feature.address.AddressEditorDialogState

sealed interface CheckoutAddressState {
    data object Loading : CheckoutAddressState

    data object Empty : CheckoutAddressState

    data class Error(@get:StringRes @param:StringRes val messageResId: Int) : CheckoutAddressState

    data class Loaded(val addresses: List<UserAddress>, val selectedAddress: UserAddress?) :
        CheckoutAddressState
}

data class CheckoutLineDisplayItem(
    val cartItemId: Long,
    val foodId: String,
    val foodName: String,
    val imagePath: String,
    val storedUnitPriceVnd: Long,
    val liveUnitPriceVnd: Long?,
    val quantity: Int,
    val note: String,
    val lineTotalVnd: Long?,
    val isUnavailable: Boolean,
    val unavailableLabel: String? = null,
)

data class PendingRecoveryQuotePrompt(
    val orderId: String,
    val newQuote: CheckoutQuote,
    val changes: List<QuoteChangeDetail>,
)

data class CheckoutScreenUiState(
    val isLoading: Boolean = true,
    val isMergingGuestCart: Boolean = false,
    val isEmptyCart: Boolean = false,
    val activePendingCheckout: PendingCheckout? = null,
    val pendingRecoveryQuotePrompt: PendingRecoveryQuotePrompt? = null,
    val pendingRecoveryBlockedReasons: List<CheckoutBlockReason> = emptyList(),
    val addressState: CheckoutAddressState = CheckoutAddressState.Loading,
    val items: List<CheckoutLineDisplayItem> = emptyList(),
    val orderNote: String = "",
    val orderNoteErrorResId: Int? = null,
    val activeQuote: CheckoutQuote? = null,
    val storeSettings: StoreSettings? = null,
    val quoteChangesRequiringConfirmation: List<QuoteChangeDetail> = emptyList(),
    val blockingReasons: List<CheckoutBlockReason> = emptyList(),
    val isSubmitting: Boolean = false,
    val online: Boolean = false,
    val onlinePaymentState: String? = null,
    val onlinePaymentUrl: String? = null,
    val onlinePaymentToken: String? = null,
    val onlinePaymentExpiresAtMillis: Long? = null,
    val isAddressSaving: Boolean = false,
    val showAddressPicker: Boolean = false,
    val addressEditorDialog: AddressEditorDialogState? = null,
    val feedbackErrorCode: OrderErrorCode? = null,
    @get:StringRes val feedbackMessageResId: Int? = null,
    val isFeedbackError: Boolean = false,
) {
    val canPlaceOrder: Boolean
        get() =
            !isLoading &&
                !isMergingGuestCart &&
                !isEmptyCart &&
                !isSubmitting &&
                activePendingCheckout == null &&
                activeQuote != null &&
                blockingReasons.isEmpty() &&
                quoteChangesRequiringConfirmation.isEmpty() &&
                orderNoteErrorResId == null
}
