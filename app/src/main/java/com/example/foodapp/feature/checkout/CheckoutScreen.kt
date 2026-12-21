package com.example.foodapp.feature.checkout

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.foodapp.R
import com.example.foodapp.core.ui.VndFormatter
import com.example.foodapp.core.ui.components.EmptyStateView
import com.example.foodapp.core.ui.components.ErrorStateView
import com.example.foodapp.core.ui.components.FoodAppBanner
import com.example.foodapp.core.ui.components.FoodAppInputField
import com.example.foodapp.core.ui.components.FoodAppPrimaryButton
import com.example.foodapp.core.ui.components.FoodAppScreenHeader
import com.example.foodapp.core.ui.components.FoodAsyncImage
import com.example.foodapp.core.ui.components.LoadingStateView
import com.example.foodapp.domain.model.OrderRules
import com.example.foodapp.domain.model.PendingCheckout
import com.example.foodapp.domain.model.PendingCheckoutState
import com.example.foodapp.domain.model.UserAddress
import com.example.foodapp.domain.usecase.CheckoutBlockReason
import com.example.foodapp.domain.usecase.QuoteChangeDetail
import com.example.foodapp.feature.address.AddressEditorDialogState

@Composable
fun CheckoutRoute(
    onBackClick: () -> Unit,
    onBackToCart: () -> Unit,
    onManageAddresses: () -> Unit,
    onOrderCreated: (orderId: String) -> Unit,
    viewModel: CheckoutViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(viewModel) {
        viewModel.orderCompletedEvents.collect { orderId -> onOrderCreated(orderId) }
    }

    CheckoutScreen(
        uiState = uiState,
        onBackClick = onBackClick,
        onBackToCart = onBackToCart,
        onManageAddresses = onManageAddresses,
        onOrderNoteChange = viewModel::updateOrderNote,
        onOpenAddressPicker = viewModel::openAddressPicker,
        onDismissAddressPicker = viewModel::dismissAddressPicker,
        onSelectAddress = viewModel::selectAddress,
        onOpenAddAddress = viewModel::openAddAddressDialog,
        onOpenEditAddress = viewModel::openEditAddressDialog,
        onDismissAddressEditor = viewModel::dismissAddressEditorDialog,
        onEditorRecipientChange = viewModel::updateAddressEditorRecipient,
        onEditorPhoneChange = viewModel::updateAddressEditorPhone,
        onEditorLineChange = viewModel::updateAddressEditorLine,
        onEditorNoteChange = viewModel::updateAddressEditorNote,
        onEditorDefaultChange = viewModel::updateAddressEditorDefault,
        onSaveEditor = viewModel::saveEditedAddress,
        onRetryAddresses = viewModel::retryAddresses,
        onRetryDataSync = viewModel::retryDataSync,
        onConfirmQuoteChanges = viewModel::confirmQuoteChanges,
        onPlaceOrder = viewModel::placeOrder,
        onRecoverPendingCheckout = viewModel::recoverPendingCheckout,
        onConfirmRecoveryNewQuote = viewModel::confirmRecoveryNewQuoteAndResubmit,
        onCancelUncreatedPending = viewModel::cancelUncreatedPendingCheckout,
        onOpenConfirmedOrder = onOrderCreated,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CheckoutScreen(
    uiState: CheckoutScreenUiState,
    onBackClick: () -> Unit,
    onBackToCart: () -> Unit,
    onManageAddresses: () -> Unit,
    onOrderNoteChange: (String) -> Unit,
    onOpenAddressPicker: () -> Unit,
    onDismissAddressPicker: () -> Unit,
    onSelectAddress: (String) -> Unit,
    onOpenAddAddress: () -> Unit,
    onOpenEditAddress: (UserAddress) -> Unit,
    onDismissAddressEditor: () -> Unit,
    onEditorRecipientChange: (String) -> Unit,
    onEditorPhoneChange: (String) -> Unit,
    onEditorLineChange: (String) -> Unit,
    onEditorNoteChange: (String) -> Unit,
    onEditorDefaultChange: (Boolean) -> Unit,
    onSaveEditor: () -> Unit,
    onRetryAddresses: () -> Unit,
    onRetryDataSync: () -> Unit,
    onConfirmQuoteChanges: () -> Unit,
    onPlaceOrder: () -> Unit,
    onRecoverPendingCheckout: () -> Unit,
    onConfirmRecoveryNewQuote: () -> Unit,
    onCancelUncreatedPending: () -> Unit,
    onOpenConfirmedOrder: (String) -> Unit,
) {
    val fontScale = LocalDensity.current.fontScale

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useInlineFooter = shouldUseInlineCheckoutFooter(maxHeight, fontScale)
        val showSubmitFooter =
            !uiState.isLoading &&
                !uiState.isMergingGuestCart &&
                !uiState.isEmptyCart &&
                uiState.activePendingCheckout == null

        Scaffold(
            containerColor = colorResource(R.color.black2),
            contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal),
            topBar = {
                FoodAppScreenHeader(
                    title = stringResource(R.string.checkout_title),
                    onBackClick = onBackClick,
                )
            },
            bottomBar = {
                if (showSubmitFooter && !useInlineFooter) {
                    CheckoutSubmitBar(
                        uiState = uiState,
                        onPlaceOrder = onPlaceOrder,
                        modifier =
                            Modifier.windowInsetsPadding(
                                WindowInsets.safeDrawing.only(
                                    WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal
                                )
                            ),
                    )
                }
            },
        ) { innerPadding ->
            when {
                uiState.isLoading || uiState.isMergingGuestCart -> {
                    Column(
                        modifier =
                            Modifier.fillMaxSize()
                                .padding(innerPadding)
                                .padding(24.dp)
                                .testTag("checkout_loading_state"),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        LoadingStateView(modifier = Modifier.fillMaxWidth())
                        if (uiState.isMergingGuestCart) {
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                text = stringResource(R.string.checkout_merging_cart),
                                color = Color.White,
                                fontSize = 14.sp,
                            )
                        }
                    }
                }

                uiState.isEmptyCart -> {
                    Column(
                        modifier =
                            Modifier.fillMaxSize()
                                .padding(innerPadding)
                                .padding(24.dp)
                                .testTag("checkout_empty_state"),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        EmptyStateView(message = stringResource(R.string.checkout_empty_cart))
                        Spacer(modifier = Modifier.height(16.dp))
                        FoodAppPrimaryButton(
                            text = stringResource(R.string.checkout_action_back_to_cart),
                            onClick = onBackToCart,
                        )
                    }
                }

                else -> {
                    LazyColumn(
                        modifier =
                            Modifier.fillMaxSize()
                                .padding(innerPadding)
                                .consumeWindowInsets(innerPadding)
                                .imePadding()
                                .testTag("checkout_items_list"),
                        contentPadding =
                            PaddingValues(
                                start = 16.dp,
                                end = 16.dp,
                                top = 12.dp,
                                bottom = if (useInlineFooter) 24.dp else 16.dp,
                            ),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        uiState.feedbackMessageResId?.let { msgRes ->
                            item(key = "checkout_feedback") {
                                FoodAppBanner(
                                    message = stringResource(msgRes),
                                    isError = uiState.isFeedbackError,
                                    modifier = Modifier.testTag("checkout_feedback_banner"),
                                )
                            }
                        }

                        uiState.activePendingCheckout?.let { pending ->
                            item(key = "pending_recovery") {
                                PendingCheckoutRecoveryCard(
                                    pending = pending,
                                    quotePrompt = uiState.pendingRecoveryQuotePrompt,
                                    blockedReasons = uiState.pendingRecoveryBlockedReasons,
                                    isBusy = uiState.isSubmitting,
                                    onVerifyOrContinue = onRecoverPendingCheckout,
                                    onConfirmNewQuote = onConfirmRecoveryNewQuote,
                                    onCancelUncreated = onCancelUncreatedPending,
                                    onOpenConfirmedOrder = onOpenConfirmedOrder,
                                )
                            }
                        }

                        if (uiState.activePendingCheckout == null) {
                            if (uiState.blockingReasons.isNotEmpty()) {
                                item(key = "blocking_reasons") {
                                    CheckoutBlockingCard(
                                        reasons = uiState.blockingReasons,
                                        onBackToCart = onBackToCart,
                                        onRetrySync = onRetryDataSync,
                                    )
                                }
                            }

                            if (uiState.quoteChangesRequiringConfirmation.isNotEmpty()) {
                                item(key = "quote_changed") {
                                    CheckoutQuoteChangedCard(
                                        changes = uiState.quoteChangesRequiringConfirmation,
                                        onConfirm = onConfirmQuoteChanges,
                                        enabled = !uiState.isSubmitting,
                                    )
                                }
                            }

                            item(key = "delivery_address") {
                                CheckoutAddressCard(
                                    addressState = uiState.addressState,
                                    enabled = !uiState.isSubmitting,
                                    onChangeAddress = onOpenAddressPicker,
                                    onAddAddress = onOpenAddAddress,
                                    onEditAddress = onOpenEditAddress,
                                    onManageAddresses = onManageAddresses,
                                    onRetry = onRetryAddresses,
                                )
                            }

                            item(key = "items_header") {
                                val totalQty = uiState.items.sumOf { it.quantity }
                                Text(
                                    text =
                                        stringResource(R.string.checkout_section_items, totalQty),
                                    color = Color.White,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }

                            items(items = uiState.items, key = { it.cartItemId }) { line ->
                                CheckoutItemRow(line = line)
                            }

                            item(key = "order_note") {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(
                                        text = stringResource(R.string.checkout_section_order_note),
                                        color = Color.White,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    FoodAppInputField(
                                        value = uiState.orderNote,
                                        onValueChange = onOrderNoteChange,
                                        label = stringResource(R.string.checkout_order_note_label),
                                        errorText =
                                            uiState.orderNoteErrorResId?.let { stringResource(it) },
                                        enabled = !uiState.isSubmitting,
                                        singleLine = false,
                                        maxLines = 3,
                                        keyboardOptions =
                                            KeyboardOptions(
                                                capitalization = KeyboardCapitalization.Sentences,
                                                imeAction = ImeAction.Done,
                                            ),
                                        fieldTestTag = "checkout_order_note_input",
                                    )
                                    Text(
                                        text =
                                            stringResource(
                                                R.string.checkout_order_note_counter,
                                                uiState.orderNote.trim().length,
                                                OrderRules.MAX_ORDER_NOTE_LENGTH,
                                            ),
                                        color = Color.White.copy(alpha = 0.65f),
                                        fontSize = 11.sp,
                                        modifier = Modifier.align(Alignment.End),
                                    )
                                }
                            }

                            item(key = "payment_method") { CheckoutPaymentMethodCard() }

                            item(key = "cost_breakdown") {
                                CheckoutCostBreakdownCard(uiState = uiState)
                            }

                            if (useInlineFooter) {
                                item(key = "inline_submit_footer") {
                                    CheckoutSubmitBar(
                                        uiState = uiState,
                                        onPlaceOrder = onPlaceOrder,
                                        modifier =
                                            Modifier.windowInsetsPadding(
                                                WindowInsets.safeDrawing.only(
                                                    WindowInsetsSides.Bottom
                                                )
                                            ),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (uiState.showAddressPicker && uiState.addressState is CheckoutAddressState.Loaded) {
        CheckoutAddressPickerDialog(
            addresses = uiState.addressState.addresses,
            selectedId = uiState.addressState.selectedAddress?.id,
            onSelect = onSelectAddress,
            onAddNew = onOpenAddAddress,
            onDismiss = onDismissAddressPicker,
        )
    }

    uiState.addressEditorDialog?.let { editor ->
        CheckoutAddressEditorDialog(
            editor = editor,
            isSubmitting = uiState.isAddressSaving,
            onRecipientChange = onEditorRecipientChange,
            onPhoneChange = onEditorPhoneChange,
            onLineChange = onEditorLineChange,
            onNoteChange = onEditorNoteChange,
            onDefaultChange = onEditorDefaultChange,
            onDismiss = onDismissAddressEditor,
            onSave = onSaveEditor,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PendingCheckoutRecoveryCard(
    pending: PendingCheckout,
    quotePrompt: PendingRecoveryQuotePrompt?,
    blockedReasons: List<CheckoutBlockReason>,
    isBusy: Boolean,
    onVerifyOrContinue: () -> Unit,
    onConfirmNewQuote: () -> Unit,
    onCancelUncreated: () -> Unit,
    onOpenConfirmedOrder: (String) -> Unit,
) {
    val isLocalCleanup = pending.state == PendingCheckoutState.CONFIRMED_PENDING_LOCAL_CLEANUP
    val bodyRes =
        when (pending.state) {
            PendingCheckoutState.CONFIRMED_PENDING_LOCAL_CLEANUP ->
                R.string.checkout_recovery_state_local_cleanup
            PendingCheckoutState.SUBMITTING -> R.string.checkout_recovery_state_submitting
            else -> R.string.checkout_recovery_state_verifying
        }

    Surface(
        color = colorResource(R.color.black3),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, colorResource(R.color.orange)),
        modifier = Modifier.fillMaxWidth().testTag("checkout_recovery_card"),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(R.string.checkout_recovery_title),
                color = colorResource(R.color.orange),
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = stringResource(R.string.checkout_recovery_order_id, pending.orderId),
                color = Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.testTag("checkout_recovery_order_id"),
            )
            Text(
                text = stringResource(bodyRes),
                color = Color.White.copy(alpha = 0.88f),
                fontSize = 13.sp,
            )
            Text(
                text =
                    "${stringResource(R.string.checkout_summary_total)}: ${VndFormatter.format(pending.totalAmountVnd)}",
                color = colorResource(R.color.green),
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
            )

            if (quotePrompt != null) {
                HorizontalDivider(color = Color.White.copy(alpha = 0.14f))
                Text(
                    text = stringResource(R.string.checkout_quote_changed_subtitle),
                    color = colorResource(R.color.orange),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                QuoteChangeLines(quotePrompt.changes)
                FoodAppPrimaryButton(
                    text = stringResource(R.string.checkout_recovery_action_confirm_resend),
                    onClick = onConfirmNewQuote,
                    enabled = !isBusy,
                    isLoading = isBusy,
                    modifier = Modifier.testTag("checkout_recovery_confirm_resend_button"),
                )
            } else {
                FoodAppPrimaryButton(
                    text =
                        stringResource(
                            if (isLocalCleanup) {
                                R.string.checkout_recovery_action_finish_cleanup
                            } else {
                                R.string.checkout_recovery_action_verify
                            }
                        ),
                    onClick = onVerifyOrContinue,
                    enabled = !isBusy,
                    isLoading = isBusy,
                    modifier = Modifier.testTag("checkout_recovery_verify_button"),
                )
            }

            if (blockedReasons.isNotEmpty()) {
                for (reason in blockedReasons) {
                    Text(
                        text = "• ${formatBlockReason(reason)}",
                        color = colorResource(R.color.orange),
                        fontSize = 12.sp,
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (isLocalCleanup) {
                    OutlinedButton(
                        onClick = { onOpenConfirmedOrder(pending.orderId) },
                        enabled = !isBusy,
                        border = BorderStroke(1.dp, colorResource(R.color.green)),
                    ) {
                        Text(
                            text = stringResource(R.string.checkout_recovery_action_open_order),
                            color = colorResource(R.color.green),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                } else {
                    OutlinedButton(
                        onClick = onCancelUncreated,
                        enabled = !isBusy,
                        border = BorderStroke(1.dp, colorResource(R.color.orange)),
                        modifier = Modifier.testTag("checkout_recovery_cancel_button"),
                    ) {
                        Text(
                            text =
                                stringResource(R.string.checkout_recovery_action_cancel_uncreated),
                            color = colorResource(R.color.orange),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CheckoutBlockingCard(
    reasons: List<CheckoutBlockReason>,
    onBackToCart: () -> Unit,
    onRetrySync: () -> Unit,
) {
    Surface(
        color = colorResource(R.color.orange).copy(alpha = 0.16f),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, colorResource(R.color.orange)),
        modifier = Modifier.fillMaxWidth().testTag("checkout_blocked_banner"),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for (reason in reasons) {
                Text(
                    text = "• ${formatBlockReason(reason)}",
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val needsCart =
                    reasons.any {
                        it is CheckoutBlockReason.UnavailableItems ||
                            it is CheckoutBlockReason.BelowMinimumOrder ||
                            it is CheckoutBlockReason.GuestCartMergePending ||
                            it is CheckoutBlockReason.CartIsolationBlocked
                    }
                if (needsCart) {
                    TextButton(onClick = onBackToCart) {
                        Text(
                            text = stringResource(R.string.checkout_action_back_to_cart),
                            color = colorResource(R.color.orange),
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
                if (reasons.any { it is CheckoutBlockReason.UnverifiedData }) {
                    TextButton(onClick = onRetrySync) {
                        Text(
                            text = stringResource(R.string.action_retry),
                            color = colorResource(R.color.green),
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CheckoutQuoteChangedCard(
    changes: List<QuoteChangeDetail>,
    onConfirm: () -> Unit,
    enabled: Boolean,
) {
    Surface(
        color = colorResource(R.color.orange).copy(alpha = 0.18f),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, colorResource(R.color.orange)),
        modifier = Modifier.fillMaxWidth().testTag("checkout_quote_changed_banner"),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.checkout_quote_changed_title),
                color = colorResource(R.color.orange),
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = stringResource(R.string.checkout_quote_changed_subtitle),
                color = Color.White,
                fontSize = 12.sp,
            )
            QuoteChangeLines(changes)
            Button(
                onClick = onConfirm,
                enabled = enabled,
                shape = RoundedCornerShape(10.dp),
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = colorResource(R.color.green),
                        contentColor = Color.White,
                    ),
                modifier =
                    Modifier.fillMaxWidth()
                        .defaultMinSize(minHeight = 44.dp)
                        .testTag("checkout_confirm_quote_button"),
            ) {
                Text(
                    text = stringResource(R.string.checkout_action_confirm_new_quote),
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

@Composable
private fun QuoteChangeLines(changes: List<QuoteChangeDetail>) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (change in changes) {
            val text =
                when (change) {
                    is QuoteChangeDetail.ItemAdded ->
                        stringResource(
                            R.string.checkout_quote_item_added,
                            change.foodName,
                            change.quantity,
                            VndFormatter.format(change.lineTotalVnd),
                        )

                    is QuoteChangeDetail.ItemRemoved ->
                        stringResource(
                            R.string.checkout_quote_item_removed,
                            change.foodName,
                            change.quantity,
                        )

                    is QuoteChangeDetail.ItemQuantityChanged ->
                        stringResource(
                            R.string.checkout_quote_item_quantity_change,
                            change.foodName,
                            change.oldQuantity,
                            change.newQuantity,
                        )

                    is QuoteChangeDetail.ItemNoteChanged ->
                        stringResource(
                            R.string.checkout_quote_item_note_change,
                            change.foodName,
                            change.oldNote.ifEmpty {
                                stringResource(R.string.checkout_quote_empty_note)
                            },
                            change.newNote.ifEmpty {
                                stringResource(R.string.checkout_quote_empty_note)
                            },
                        )

                    is QuoteChangeDetail.ItemPriceChanged ->
                        stringResource(
                            R.string.checkout_quote_item_change,
                            change.foodName,
                            VndFormatter.format(change.oldUnitPriceVnd),
                            VndFormatter.format(change.newUnitPriceVnd),
                        )

                    is QuoteChangeDetail.ShippingFeeChanged ->
                        stringResource(
                            R.string.checkout_quote_shipping_change,
                            VndFormatter.format(change.oldShippingFeeVnd),
                            VndFormatter.format(change.newShippingFeeVnd),
                        )

                    is QuoteChangeDetail.FreeShippingStatusChanged ->
                        stringResource(
                            if (change.isFreeShipping) {
                                R.string.checkout_quote_free_shipping_gained
                            } else {
                                R.string.checkout_quote_free_shipping_lost
                            },
                            VndFormatter.format(change.newThresholdVnd),
                        )

                    is QuoteChangeDetail.TotalChanged ->
                        stringResource(
                            R.string.checkout_quote_total_change,
                            VndFormatter.format(change.oldTotalAmountVnd),
                            VndFormatter.format(change.newTotalAmountVnd),
                        )
                }
            Text(
                text = text,
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CheckoutAddressCard(
    addressState: CheckoutAddressState,
    enabled: Boolean,
    onChangeAddress: () -> Unit,
    onAddAddress: () -> Unit,
    onEditAddress: (UserAddress) -> Unit,
    onManageAddresses: () -> Unit,
    onRetry: () -> Unit,
) {
    Surface(
        color = colorResource(R.color.black3),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth().testTag("checkout_address_section"),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.checkout_section_delivery),
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                )
                TextButton(onClick = onManageAddresses, enabled = enabled) {
                    Text(
                        text = stringResource(R.string.checkout_action_manage_addresses),
                        color = colorResource(R.color.green),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }

            when (addressState) {
                CheckoutAddressState.Loading -> {
                    LoadingStateView(modifier = Modifier.fillMaxWidth().height(64.dp))
                }

                is CheckoutAddressState.Error -> {
                    ErrorStateView(
                        message = stringResource(addressState.messageResId),
                        onRetry = onRetry,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                CheckoutAddressState.Empty -> {
                    Text(
                        text = stringResource(R.string.checkout_address_empty),
                        color = colorResource(R.color.orange),
                        fontSize = 13.sp,
                    )
                    Button(
                        onClick = onAddAddress,
                        enabled = enabled,
                        colors =
                            ButtonDefaults.buttonColors(
                                containerColor = colorResource(R.color.green),
                                contentColor = Color.White,
                            ),
                        modifier = Modifier.testTag("checkout_add_address_button"),
                    ) {
                        Text(
                            text = stringResource(R.string.checkout_action_add_address),
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }

                is CheckoutAddressState.Loaded -> {
                    val selected = addressState.selectedAddress
                    if (selected != null) {
                        Text(
                            text = "${selected.recipientName} • ${selected.phone}",
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = selected.addressLine,
                            color = Color.White.copy(alpha = 0.85f),
                            fontSize = 13.sp,
                        )
                        if (selected.note.isNotBlank()) {
                            Text(
                                text = selected.note,
                                color = Color.White.copy(alpha = 0.68f),
                                fontSize = 12.sp,
                            )
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            TextButton(
                                onClick = onChangeAddress,
                                enabled = enabled,
                                modifier = Modifier.testTag("checkout_change_address_button"),
                            ) {
                                Text(
                                    text = stringResource(R.string.checkout_action_change_address),
                                    color = colorResource(R.color.green),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp,
                                )
                            }
                            TextButton(
                                onClick = { onEditAddress(selected) },
                                enabled = enabled,
                                modifier = Modifier.testTag("checkout_edit_address_button"),
                            ) {
                                Text(
                                    text = stringResource(R.string.checkout_action_edit_address),
                                    color = Color.White.copy(alpha = 0.85f),
                                    fontSize = 12.sp,
                                )
                            }
                            TextButton(
                                onClick = onAddAddress,
                                enabled = enabled,
                                modifier = Modifier.testTag("checkout_add_address_button"),
                            ) {
                                Text(
                                    text = stringResource(R.string.checkout_action_add_address),
                                    color = Color.White.copy(alpha = 0.85f),
                                    fontSize = 12.sp,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CheckoutItemRow(line: CheckoutLineDisplayItem) {
    Surface(
        color = colorResource(R.color.black3),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth().testTag("checkout_item_${line.cartItemId}"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            FoodAsyncImage(
                imagePath = line.imagePath,
                contentDescription = line.foodName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(64.dp).clip(RoundedCornerShape(10.dp)),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = line.foodName,
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val livePrice = line.liveUnitPriceVnd
                    if (livePrice != null && livePrice != line.storedUnitPriceVnd) {
                        Text(
                            text = VndFormatter.format(line.storedUnitPriceVnd),
                            color = Color.White.copy(alpha = 0.55f),
                            fontSize = 12.sp,
                            textDecoration = TextDecoration.LineThrough,
                        )
                        Text(
                            text = "${VndFormatter.format(livePrice)} × ${line.quantity}",
                            color = colorResource(R.color.orange),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    } else {
                        val unit = livePrice ?: line.storedUnitPriceVnd
                        Text(
                            text = "${VndFormatter.format(unit)} × ${line.quantity}",
                            color = Color.White.copy(alpha = 0.85f),
                            fontSize = 13.sp,
                        )
                    }
                }
                if (line.note.isNotBlank()) {
                    Text(
                        text = stringResource(R.string.order_detail_item_note, line.note),
                        color = Color.White.copy(alpha = 0.72f),
                        fontSize = 12.sp,
                    )
                }
                if (line.isUnavailable && line.unavailableLabel != null) {
                    Text(
                        text = line.unavailableLabel,
                        color = Color.Black,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier =
                            Modifier.background(Color(0xFFE57373), RoundedCornerShape(50.dp))
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }
            line.lineTotalVnd?.let { total ->
                Text(
                    text = VndFormatter.format(total),
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

@Composable
private fun CheckoutPaymentMethodCard() {
    Surface(
        color = colorResource(R.color.black3),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth().testTag("checkout_payment_method_card"),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = stringResource(R.string.checkout_section_payment),
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = stringResource(R.string.checkout_payment_cod_title),
                color = colorResource(R.color.green),
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = stringResource(R.string.checkout_payment_cod_subtitle),
                color = Color.White.copy(alpha = 0.75f),
                fontSize = 12.sp,
            )
        }
    }
}

@Composable
private fun CheckoutCostBreakdownCard(uiState: CheckoutScreenUiState) {
    val quote = uiState.activeQuote
    Surface(
        color = colorResource(R.color.black3),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth().testTag("checkout_summary_card"),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = stringResource(R.string.checkout_section_summary),
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
            )
            CheckoutSummaryRow(
                label = stringResource(R.string.checkout_summary_subtotal),
                value = quote?.let { VndFormatter.format(it.subtotalVnd) } ?: "—",
            )
            CheckoutSummaryRow(
                label = stringResource(R.string.checkout_summary_shipping),
                value =
                    when {
                        quote == null -> "—"
                        quote.shippingFeeVnd == 0L ->
                            stringResource(R.string.checkout_summary_shipping_free)
                        else -> VndFormatter.format(quote.shippingFeeVnd)
                    },
                valueColor =
                    if (quote != null && quote.shippingFeeVnd == 0L) {
                        colorResource(R.color.green)
                    } else {
                        Color.White
                    },
            )
            if (quote != null) {
                if (quote.isFreeShippingApplied && quote.freeShippingThresholdVnd > 0L) {
                    Text(
                        text =
                            stringResource(
                                R.string.checkout_free_shipping_applied,
                                VndFormatter.format(quote.freeShippingThresholdVnd),
                            ),
                        color = colorResource(R.color.green),
                        fontSize = 12.sp,
                    )
                } else if (quote.amountToFreeShippingVnd > 0L) {
                    Text(
                        text =
                            stringResource(
                                R.string.checkout_free_shipping_progress,
                                VndFormatter.format(quote.amountToFreeShippingVnd),
                                VndFormatter.format(quote.freeShippingThresholdVnd),
                            ),
                        color = colorResource(R.color.orange),
                        fontSize = 12.sp,
                    )
                }
            }
            HorizontalDivider(color = Color.White.copy(alpha = 0.14f))
            CheckoutSummaryRow(
                label = stringResource(R.string.checkout_summary_total),
                value = quote?.let { VndFormatter.format(it.totalAmountVnd) } ?: "—",
                bold = true,
                valueColor = colorResource(R.color.green),
            )
        }
    }
}

@Composable
private fun CheckoutSubmitBar(
    uiState: CheckoutScreenUiState,
    onPlaceOrder: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .background(colorResource(R.color.black3))
                .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        uiState.activeQuote?.let { quote ->
            CheckoutSummaryRow(
                label = stringResource(R.string.checkout_summary_total),
                value = VndFormatter.format(quote.totalAmountVnd),
                bold = true,
                valueColor = Color.White,
            )
        }
        FoodAppPrimaryButton(
            text =
                stringResource(
                    if (uiState.isSubmitting) {
                        R.string.checkout_action_submitting
                    } else {
                        R.string.checkout_action_place_order
                    }
                ),
            onClick = onPlaceOrder,
            enabled = uiState.canPlaceOrder,
            isLoading = uiState.isSubmitting,
            modifier = Modifier.testTag("checkout_place_order_button"),
        )
    }
}

@Composable
private fun CheckoutSummaryRow(
    label: String,
    value: String,
    bold: Boolean = false,
    valueColor: Color = Color.White,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = if (bold) Color.White else Color.White.copy(alpha = 0.8f),
            fontSize = if (bold) 15.sp else 13.sp,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
            modifier = Modifier.weight(1f).padding(end = 8.dp),
        )
        Text(
            text = value,
            color = valueColor,
            fontSize = if (bold) 16.sp else 14.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

@Composable
private fun CheckoutAddressPickerDialog(
    addresses: List<UserAddress>,
    selectedId: String?,
    onSelect: (String) -> Unit,
    onAddNew: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colorResource(R.color.black3),
        titleContentColor = Color.White,
        textContentColor = Color.White,
        title = {
            Text(
                text = stringResource(R.string.checkout_address_picker_title),
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (address in addresses) {
                    Row(
                        modifier =
                            Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(colorResource(R.color.black2))
                                .clickable { onSelect(address.id) }
                                .padding(10.dp)
                                .testTag("checkout_pick_address_${address.id}"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = address.id == selectedId,
                            onClick = { onSelect(address.id) },
                            colors =
                                RadioButtonDefaults.colors(
                                    selectedColor = colorResource(R.color.green),
                                    unselectedColor = Color.White.copy(alpha = 0.6f),
                                ),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${address.recipientName} • ${address.phone}",
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = address.addressLine,
                                color = Color.White.copy(alpha = 0.8f),
                                fontSize = 12.sp,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onAddNew) {
                Text(
                    text = stringResource(R.string.checkout_action_add_address),
                    color = colorResource(R.color.green),
                    fontWeight = FontWeight.Bold,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(R.string.cart_dialog_cancel), color = Color.White)
            }
        },
    )
}

@Composable
private fun CheckoutAddressEditorDialog(
    editor: AddressEditorDialogState,
    isSubmitting: Boolean,
    onRecipientChange: (String) -> Unit,
    onPhoneChange: (String) -> Unit,
    onLineChange: (String) -> Unit,
    onNoteChange: (String) -> Unit,
    onDefaultChange: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    onSave: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!isSubmitting) onDismiss() },
        containerColor = colorResource(R.color.black3),
        titleContentColor = Color.White,
        textContentColor = Color.White,
        title = {
            Text(
                text =
                    stringResource(
                        if (editor.editingAddressId == null) {
                            R.string.address_dialog_add_title
                        } else {
                            R.string.address_dialog_edit_title
                        }
                    ),
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column(
                modifier =
                    Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                FoodAppInputField(
                    value = editor.recipientName,
                    onValueChange = onRecipientChange,
                    label = stringResource(R.string.address_field_recipient),
                    errorText = editor.recipientNameErrorResId?.let { stringResource(it) },
                    enabled = !isSubmitting,
                    keyboardOptions =
                        KeyboardOptions(
                            capitalization = KeyboardCapitalization.Words,
                            imeAction = ImeAction.Next,
                        ),
                    fieldTestTag = "checkout_addr_recipient_input",
                )
                FoodAppInputField(
                    value = editor.phone,
                    onValueChange = onPhoneChange,
                    label = stringResource(R.string.auth_field_phone_required),
                    errorText = editor.phoneErrorResId?.let { stringResource(it) },
                    enabled = !isSubmitting,
                    keyboardOptions =
                        KeyboardOptions(
                            keyboardType = KeyboardType.Phone,
                            imeAction = ImeAction.Next,
                        ),
                    fieldTestTag = "checkout_addr_phone_input",
                )
                FoodAppInputField(
                    value = editor.addressLine,
                    onValueChange = onLineChange,
                    label = stringResource(R.string.address_field_line),
                    errorText = editor.addressLineErrorResId?.let { stringResource(it) },
                    enabled = !isSubmitting,
                    singleLine = false,
                    maxLines = 3,
                    keyboardOptions =
                        KeyboardOptions(
                            capitalization = KeyboardCapitalization.Sentences,
                            imeAction = ImeAction.Next,
                        ),
                    fieldTestTag = "checkout_addr_line_input",
                )
                FoodAppInputField(
                    value = editor.note,
                    onValueChange = onNoteChange,
                    label = stringResource(R.string.address_field_note),
                    errorText = editor.noteErrorResId?.let { stringResource(it) },
                    enabled = !isSubmitting,
                    singleLine = false,
                    maxLines = 2,
                    fieldTestTag = "checkout_addr_note_input",
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = editor.isDefault,
                        onCheckedChange = onDefaultChange,
                        enabled = !isSubmitting,
                        colors =
                            CheckboxDefaults.colors(
                                checkedColor = colorResource(R.color.green),
                                uncheckedColor = Color.White.copy(alpha = 0.7f),
                            ),
                    )
                    Text(
                        text = stringResource(R.string.address_field_is_default),
                        color = Color.White,
                        fontSize = 13.sp,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onSave,
                enabled = !isSubmitting,
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = colorResource(R.color.green),
                        contentColor = Color.White,
                    ),
                modifier = Modifier.testTag("checkout_addr_save_button"),
            ) {
                Text(
                    text = stringResource(R.string.address_action_save),
                    fontWeight = FontWeight.Bold,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isSubmitting) {
                Text(text = stringResource(R.string.cart_dialog_cancel), color = Color.White)
            }
        },
    )
}

@Composable
private fun formatBlockReason(reason: CheckoutBlockReason): String =
    when (reason) {
        CheckoutBlockReason.StorePaused -> stringResource(R.string.checkout_block_store_paused)
        is CheckoutBlockReason.StoreClosed ->
            stringResource(
                R.string.checkout_block_store_closed,
                reason.openingTime,
                reason.closingTime,
            )
        is CheckoutBlockReason.BelowMinimumOrder ->
            stringResource(
                R.string.checkout_block_below_minimum,
                VndFormatter.format(reason.minimumOrderVnd),
                VndFormatter.format(reason.shortfallVnd),
            )
        is CheckoutBlockReason.UnavailableItems ->
            stringResource(
                R.string.checkout_block_unavailable_items,
                reason.items.joinToString(", ") { it.foodName },
            )
        CheckoutBlockReason.UnverifiedData -> stringResource(R.string.checkout_block_unverified)
        CheckoutBlockReason.MissingOrInvalidAddress ->
            stringResource(R.string.checkout_block_missing_address)
        CheckoutBlockReason.GuestCartMergePending ->
            stringResource(R.string.checkout_block_merge_pending)
        CheckoutBlockReason.CartIsolationBlocked ->
            stringResource(R.string.checkout_block_isolation)
        CheckoutBlockReason.ArithmeticOverflow -> stringResource(R.string.checkout_block_overflow)
        CheckoutBlockReason.InvalidOrderNote -> stringResource(R.string.checkout_order_note_invalid)
        CheckoutBlockReason.EmptyCart -> stringResource(R.string.checkout_empty_cart)
        CheckoutBlockReason.NotAuthenticatedAsCustomer ->
            stringResource(R.string.auth_required_order)
    }

internal fun shouldUseInlineCheckoutFooter(availableHeight: Dp, fontScale: Float): Boolean =
    availableHeight < 560.dp || fontScale >= 1.35f
