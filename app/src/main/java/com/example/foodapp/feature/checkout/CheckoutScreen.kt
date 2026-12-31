package com.example.foodapp.feature.checkout

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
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
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.foodapp.R
import com.example.foodapp.core.ui.VndFormatter
import com.example.foodapp.core.ui.components.EmptyStateView
import com.example.foodapp.core.ui.components.ErrorStateView
import com.example.foodapp.core.ui.components.FoodAppAnimatedVndText
import com.example.foodapp.core.ui.components.FoodAppBanner
import com.example.foodapp.core.ui.components.FoodAppInputField
import com.example.foodapp.core.ui.components.FoodAppPrimaryButton
import com.example.foodapp.core.ui.components.FoodAppScreenHeader
import com.example.foodapp.core.ui.components.FoodAsyncImage
import com.example.foodapp.core.ui.components.LoadingStateView
import com.example.foodapp.core.ui.components.foodAppAnimatedSelectionSurface
import com.example.foodapp.core.ui.components.foodAppPressScale
import com.example.foodapp.core.ui.motion.FoodAppMotionConfig
import com.example.foodapp.core.ui.motion.FoodAppMotionDurations
import com.example.foodapp.core.ui.motion.FoodAppMotionEasings
import com.example.foodapp.core.ui.motion.LocalFoodAppMotion
import com.example.foodapp.domain.model.OrderRules
import com.example.foodapp.domain.model.PendingCheckout
import com.example.foodapp.domain.model.PendingCheckoutState
import com.example.foodapp.domain.model.UserAddress
import com.example.foodapp.domain.usecase.CheckoutBlockReason
import com.example.foodapp.domain.usecase.QuoteChangeDetail
import com.example.foodapp.feature.address.AddressEditorDialogState
import kotlinx.coroutines.launch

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

    val context = androidx.compose.ui.platform.LocalContext.current
    val activity = androidx.activity.compose.LocalActivity.current
    // Never put payment links in saved state or automatically open the browser.
    var requestedQr by remember(viewModel) { mutableStateOf<String?>(null) }
    LaunchedEffect(viewModel, context, activity) {
        viewModel.collectPaymentLinks { launch ->
            requestedQr = null
            val result =
                if (launch.forceWebFallback) {
                    com.example.foodapp.domain.usecase.SandboxGateway.openWebFallback(
                        context = context,
                        url = launch.url,
                    )
                } else {
                    com.example.foodapp.domain.usecase.SandboxGateway.openPayment(
                        activity = activity,
                        zpTransToken = launch.zpTransToken,
                    )
                }
            if (result == com.example.foodapp.domain.usecase.SandboxLaunchResult.NO_HANDLER_FOUND) {
                if (!launch.forceWebFallback && !launch.url.isNullOrBlank()) {
                    requestedQr = launch.url
                    return@collectPaymentLinks
                }
                android.widget.Toast.makeText(
                        context,
                        R.string.zlp_browser,
                        android.widget.Toast.LENGTH_LONG,
                    )
                    .show()
            }
        }
    }
    if (requestedQr != null && requestedQr == uiState.onlinePaymentUrl) {
        SandboxQrDialog(
            uiState,
            onDismiss = { requestedQr = null },
            onVerify = { viewModel.checkOnlinePaymentStatus() },
            onWeb = viewModel::openZaloPayWebFallback,
        )
    }
    LifecycleResumeEffect(
        viewModel,
        uiState.activePendingCheckout?.orderId,
        uiState.onlinePaymentState,
    ) {
        if (
            uiState.activePendingCheckout?.paymentMethod ==
                com.example.foodapp.domain.model.PaymentMethod.ZALOPAY &&
                uiState.onlinePaymentState !in setOf("EXPIRED", "FAILED", "CANCELLED")
        ) {
            viewModel.verifyOnlinePaymentOnResume()
        }
        onPauseOrDispose {}
    }
    CheckoutScreen(
        onPaymentChange = viewModel::selectOnline,
        onVerifyOnlinePayment = { viewModel.checkOnlinePaymentStatus(openLinkIfWaiting = false) },
        onOpenOnlineWebFallback = { requestedQr = uiState.onlinePaymentUrl },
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
    onPaymentChange: (Boolean) -> Unit = {},
    onVerifyOnlinePayment: () -> Unit = {},
    onOpenOnlineWebFallback: () -> Unit = {},
) {
    val fontScale = LocalDensity.current.fontScale
    val motionConfig = LocalFoodAppMotion.current
    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()

    var addressShakeCount by remember { mutableIntStateOf(0) }
    var noteShakeCount by remember { mutableIntStateOf(0) }
    var bannerShakeCount by remember { mutableIntStateOf(0) }
    var lastErrorSignature by remember { mutableStateOf<String?>(null) }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useInlineFooter = shouldUseInlineCheckoutFooter(maxHeight, fontScale)
        val showSubmitFooter =
            !uiState.isLoading &&
                !uiState.isMergingGuestCart &&
                !uiState.isEmptyCart &&
                uiState.activePendingCheckout == null
        val orderedListKeys =
            remember(
                uiState.feedbackMessageResId,
                uiState.activePendingCheckout,
                uiState.blockingReasons.isNotEmpty(),
                uiState.quoteChangesRequiringConfirmation.isNotEmpty(),
                uiState.items.size,
                useInlineFooter,
            ) {
                buildList {
                    if (uiState.feedbackMessageResId != null) add("checkout_feedback")
                    if (uiState.activePendingCheckout != null) add("pending_recovery")
                    if (uiState.activePendingCheckout == null) {
                        if (uiState.blockingReasons.isNotEmpty()) add("blocking_reasons")
                        if (uiState.quoteChangesRequiringConfirmation.isNotEmpty()) {
                            add("quote_changed")
                        }
                        add("delivery_address")
                        add("items_header")
                        repeat(uiState.items.size) { add("item_$it") }
                        add("order_note")
                        add("payment_method")
                        add("cost_breakdown")
                        if (useInlineFooter) add("inline_submit_footer")
                    }
                }
            }

        val currentErrorSignature = resolveCheckoutValidationErrorSignature(uiState)
        val currentValidationTarget = resolveCheckoutValidationScrollTarget(uiState)

        LaunchedEffect(currentErrorSignature, uiState.isLoading, uiState.isEmptyCart) {
            if (uiState.isLoading || uiState.isEmptyCart || uiState.activePendingCheckout != null) {
                return@LaunchedEffect
            }
            if (currentErrorSignature == null) {
                lastErrorSignature = null
                return@LaunchedEffect
            }
            if (currentErrorSignature != lastErrorSignature) {
                val hadPreviousState = lastErrorSignature != null
                lastErrorSignature = currentErrorSignature
                val shouldScrollAndShake =
                    hadPreviousState ||
                        uiState.orderNoteErrorResId != null ||
                        uiState.isFeedbackError ||
                        uiState.quoteChangesRequiringConfirmation.isNotEmpty()
                if (shouldScrollAndShake && currentValidationTarget != null) {
                    when (currentValidationTarget) {
                        CheckoutValidationTarget.ORDER_NOTE -> noteShakeCount++
                        CheckoutValidationTarget.ADDRESS -> addressShakeCount++
                        CheckoutValidationTarget.QUOTE_CHANGED,
                        CheckoutValidationTarget.BLOCKING_REASONS -> bannerShakeCount++
                    }
                    val targetIndex = orderedListKeys.indexOf(currentValidationTarget.listItemKey)
                    if (targetIndex >= 0) {
                        if (motionConfig.isMotionEnabled) {
                            listState.animateScrollToItem(targetIndex)
                        } else {
                            listState.scrollToItem(targetIndex)
                        }
                    }
                }
            }
        }

        val jumpToValidationTarget: (CheckoutValidationTarget) -> Unit = { target ->
            when (target) {
                CheckoutValidationTarget.ORDER_NOTE -> noteShakeCount++
                CheckoutValidationTarget.ADDRESS -> addressShakeCount++
                CheckoutValidationTarget.QUOTE_CHANGED,
                CheckoutValidationTarget.BLOCKING_REASONS -> bannerShakeCount++
            }
            val targetIndex = orderedListKeys.indexOf(target.listItemKey)
            if (targetIndex >= 0) {
                coroutineScope.launch {
                    if (motionConfig.isMotionEnabled) {
                        listState.animateScrollToItem(targetIndex)
                    } else {
                        listState.scrollToItem(targetIndex)
                    }
                }
            }
        }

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
                        motionConfig = motionConfig,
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
                        state = listState,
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
                            item(key = "checkout_feedback", contentType = "feedback_banner") {
                                FoodAppBanner(
                                    message = stringResource(msgRes),
                                    isError = uiState.isFeedbackError,
                                    modifier =
                                        Modifier.foodAppHorizontalShake(
                                                triggerCount =
                                                    if (uiState.isFeedbackError) bannerShakeCount
                                                    else 0,
                                                motionConfig = motionConfig,
                                            )
                                            .testTag("checkout_feedback_banner"),
                                )
                            }
                        }

                        uiState.activePendingCheckout?.let { pending ->
                            item(key = "pending_recovery", contentType = "pending_recovery") {
                                PendingCheckoutRecoveryCard(
                                    pending = pending,
                                    quotePrompt = uiState.pendingRecoveryQuotePrompt,
                                    blockedReasons = uiState.pendingRecoveryBlockedReasons,
                                    isBusy = uiState.isSubmitting,
                                    onlinePaymentState = uiState.onlinePaymentState,
                                    hasOnlineWebFallbackUrl =
                                        !uiState.onlinePaymentUrl.isNullOrBlank(),
                                    onVerifyOrContinue = onRecoverPendingCheckout,
                                    onVerifyOnlineOnly = onVerifyOnlinePayment,
                                    onOpenOnlineWebFallback = onOpenOnlineWebFallback,
                                    onConfirmNewQuote = onConfirmRecoveryNewQuote,
                                    onCancelUncreated = onCancelUncreatedPending,
                                    onOpenConfirmedOrder = onOpenConfirmedOrder,
                                )
                            }
                        }

                        if (uiState.activePendingCheckout == null) {
                            if (uiState.blockingReasons.isNotEmpty()) {
                                item(key = "blocking_reasons", contentType = "blocking_reasons") {
                                    CheckoutBlockingCard(
                                        reasons = uiState.blockingReasons,
                                        onBackToCart = onBackToCart,
                                        onRetrySync = onRetryDataSync,
                                        onJumpToAddress = {
                                            jumpToValidationTarget(CheckoutValidationTarget.ADDRESS)
                                        },
                                        onJumpToNote = {
                                            jumpToValidationTarget(
                                                CheckoutValidationTarget.ORDER_NOTE
                                            )
                                        },
                                        modifier =
                                            Modifier.foodAppHorizontalShake(
                                                triggerCount = bannerShakeCount,
                                                motionConfig = motionConfig,
                                            ),
                                    )
                                }
                            }

                            if (uiState.quoteChangesRequiringConfirmation.isNotEmpty()) {
                                item(key = "quote_changed", contentType = "quote_changed") {
                                    CheckoutQuoteChangedCard(
                                        changes = uiState.quoteChangesRequiringConfirmation,
                                        onConfirm = onConfirmQuoteChanges,
                                        enabled = !uiState.isSubmitting,
                                        modifier =
                                            Modifier.foodAppHorizontalShake(
                                                triggerCount = bannerShakeCount,
                                                motionConfig = motionConfig,
                                            ),
                                    )
                                }
                            }

                            item(key = "delivery_address", contentType = "delivery_address") {
                                val hasAddressError =
                                    uiState.addressState is CheckoutAddressState.Empty ||
                                        uiState.addressState is CheckoutAddressState.Error ||
                                        uiState.blockingReasons.any {
                                            it is CheckoutBlockReason.MissingOrInvalidAddress
                                        }
                                CheckoutAddressCard(
                                    addressState = uiState.addressState,
                                    hasValidationError = hasAddressError,
                                    shakeTriggerCount = addressShakeCount,
                                    motionConfig = motionConfig,
                                    enabled = !uiState.isSubmitting,
                                    onChangeAddress = onOpenAddressPicker,
                                    onAddAddress = onOpenAddAddress,
                                    onEditAddress = onOpenEditAddress,
                                    onManageAddresses = onManageAddresses,
                                    onRetry = onRetryAddresses,
                                )
                            }

                            item(key = "items_header", contentType = "section_header") {
                                val totalQty = uiState.items.sumOf { it.quantity }
                                Text(
                                    text =
                                        stringResource(R.string.checkout_section_items, totalQty),
                                    color = Color.White,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }

                            items(
                                items = uiState.items,
                                key = { it.cartItemId },
                                contentType = { "checkout_item" },
                            ) { line ->
                                CheckoutItemRow(line = line)
                            }

                            item(key = "order_note", contentType = "order_note") {
                                val hasNoteError = uiState.orderNoteErrorResId != null
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier =
                                        Modifier.foodAppHorizontalShake(
                                                triggerCount = noteShakeCount,
                                                motionConfig = motionConfig,
                                            )
                                            .testTag("checkout_order_note_section"),
                                ) {
                                    Text(
                                        text = stringResource(R.string.checkout_section_order_note),
                                        color =
                                            if (hasNoteError) colorResource(R.color.orange)
                                            else Color.White,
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
                                        color =
                                            if (hasNoteError) colorResource(R.color.orange)
                                            else Color.White.copy(alpha = 0.65f),
                                        fontSize = 11.sp,
                                        modifier = Modifier.align(Alignment.End),
                                    )
                                }
                            }

                            item(key = "payment_method", contentType = "payment_method") {
                                CheckoutPaymentMethodCard(
                                    uiState.online,
                                    onPaymentChange,
                                    motionConfig = motionConfig,
                                )
                            }

                            item(key = "cost_breakdown", contentType = "cost_breakdown") {
                                CheckoutCostBreakdownCard(
                                    uiState = uiState,
                                    motionConfig = motionConfig,
                                )
                            }

                            if (useInlineFooter) {
                                item(
                                    key = "inline_submit_footer",
                                    contentType = "inline_submit_footer",
                                ) {
                                    CheckoutSubmitBar(
                                        uiState = uiState,
                                        onPlaceOrder = onPlaceOrder,
                                        motionConfig = motionConfig,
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
            motionConfig = motionConfig,
            onSelect = onSelectAddress,
            onAddNew = onOpenAddAddress,
            onDismiss = onDismissAddressPicker,
        )
    }

    uiState.addressEditorDialog?.let { editor ->
        CheckoutAddressEditorDialog(
            editor = editor,
            isSubmitting = uiState.isAddressSaving,
            motionConfig = motionConfig,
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
    onlinePaymentState: String? = null,
    hasOnlineWebFallbackUrl: Boolean = false,
    onVerifyOrContinue: () -> Unit,
    onVerifyOnlineOnly: () -> Unit = {},
    onOpenOnlineWebFallback: () -> Unit = {},
    onConfirmNewQuote: () -> Unit,
    onCancelUncreated: () -> Unit,
    onOpenConfirmedOrder: (String) -> Unit,
) {
    val isLocalCleanup = pending.state == PendingCheckoutState.CONFIRMED_PENDING_LOCAL_CLEANUP
    val isOnline =
        pending.paymentMethod == com.example.foodapp.domain.model.PaymentMethod.ZALOPAY &&
            !isLocalCleanup
    val isOnlineTerminalStopped =
        isOnline && onlinePaymentState in setOf("EXPIRED", "FAILED", "CANCELLED")
    val bodyRes =
        if (isOnline) {
            when (onlinePaymentState) {
                "EXPIRED" -> R.string.zlp_expired
                "FAILED",
                "CANCELLED",
                "REQUOTE" -> R.string.zlp_failed
                "UNKNOWN" -> R.string.zlp_unknown
                else -> R.string.zlp_wait
            }
        } else {
            when (pending.state) {
                PendingCheckoutState.CONFIRMED_PENDING_LOCAL_CLEANUP ->
                    R.string.checkout_recovery_state_local_cleanup
                PendingCheckoutState.SUBMITTING -> R.string.checkout_recovery_state_submitting
                else -> R.string.checkout_recovery_state_verifying
            }
        }
    val onlineBadgeRes =
        when (onlinePaymentState) {
            "EXPIRED" -> R.string.zlp_status_expired
            "FAILED",
            "REQUOTE" -> R.string.zlp_status_failed
            "CANCELLED" -> R.string.zlp_status_cancelled
            "UNKNOWN" -> R.string.zlp_status_unknown
            else -> R.string.zlp_status_waiting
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.checkout_recovery_title),
                    color = colorResource(R.color.orange),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                if (isOnline) {
                    Text(
                        text = stringResource(onlineBadgeRes),
                        color = Color.Black,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier =
                            Modifier.background(
                                    color = colorResource(R.color.orange),
                                    shape = RoundedCornerShape(50.dp),
                                )
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                                .testTag("zlp_recovery_status_badge"),
                    )
                }
            }
            AnimatedVisibility(
                visible = isBusy,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically(),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.testTag("checkout_recovery_verifying_row"),
                ) {
                    CircularProgressIndicator(
                        color = colorResource(R.color.orange),
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stringResource(R.string.checkout_recovery_verifying_indicator),
                        color = colorResource(R.color.orange),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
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
            } else if (isOnlineTerminalStopped) {
                FoodAppPrimaryButton(
                    text = stringResource(R.string.checkout_recovery_action_cancel_uncreated),
                    onClick = onCancelUncreated,
                    enabled = !isBusy,
                    isLoading = isBusy,
                    containerColor = colorResource(R.color.orange),
                    contentColor = Color.Black,
                    modifier = Modifier.testTag("checkout_recovery_cancel_button"),
                )
            } else {
                FoodAppPrimaryButton(
                    text =
                        stringResource(
                            if (isOnline) R.string.zlp_continue
                            else if (isLocalCleanup) {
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
                if (isOnline) {
                    OutlinedButton(
                        onClick = onVerifyOnlineOnly,
                        enabled = !isBusy,
                        border = BorderStroke(1.dp, colorResource(R.color.green)),
                        modifier = Modifier.testTag("zlp_verify_status_button"),
                    ) {
                        Text(
                            text = stringResource(R.string.zlp_verify_now),
                            color = colorResource(R.color.green),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    if (!isOnlineTerminalStopped && hasOnlineWebFallbackUrl) {
                        OutlinedButton(
                            onClick = onOpenOnlineWebFallback,
                            enabled = !isBusy,
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.45f)),
                            modifier = Modifier.testTag("zlp_web_fallback_button"),
                        ) {
                            Text(
                                text = stringResource(R.string.zlp_show_qr),
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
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
                } else if (!isOnlineTerminalStopped) {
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
    modifier: Modifier = Modifier,
    onJumpToAddress: () -> Unit = {},
    onJumpToNote: () -> Unit = {},
) {
    Surface(
        color = colorResource(R.color.orange).copy(alpha = 0.16f),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, colorResource(R.color.orange)),
        modifier = modifier.fillMaxWidth().testTag("checkout_blocked_banner"),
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
                if (reasons.any { it is CheckoutBlockReason.MissingOrInvalidAddress }) {
                    TextButton(
                        onClick = onJumpToAddress,
                        modifier = Modifier.testTag("checkout_jump_to_address_button"),
                    ) {
                        Text(
                            text = stringResource(R.string.checkout_validation_jump_address),
                            color = colorResource(R.color.orange),
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
                if (reasons.any { it is CheckoutBlockReason.InvalidOrderNote }) {
                    TextButton(
                        onClick = onJumpToNote,
                        modifier = Modifier.testTag("checkout_jump_to_note_button"),
                    ) {
                        Text(
                            text = stringResource(R.string.checkout_validation_jump_note),
                            color = colorResource(R.color.orange),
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
    modifier: Modifier = Modifier,
) {
    Surface(
        color = colorResource(R.color.orange).copy(alpha = 0.18f),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, colorResource(R.color.orange)),
        modifier = modifier.fillMaxWidth().testTag("checkout_quote_changed_banner"),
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
    hasValidationError: Boolean,
    shakeTriggerCount: Int,
    motionConfig: FoodAppMotionConfig,
    enabled: Boolean,
    onChangeAddress: () -> Unit,
    onAddAddress: () -> Unit,
    onEditAddress: (UserAddress) -> Unit,
    onManageAddresses: () -> Unit,
    onRetry: () -> Unit,
) {
    val isSelectedValid =
        addressState is CheckoutAddressState.Loaded &&
            addressState.selectedAddress != null &&
            !hasValidationError
    val surfaceColor = colorResource(R.color.black3)
    val greenColor = colorResource(R.color.green)
    val orangeColor = colorResource(R.color.orange)

    Column(
        modifier =
            Modifier.fillMaxWidth()
                .foodAppHorizontalShake(
                    triggerCount = shakeTriggerCount,
                    motionConfig = motionConfig,
                )
                .foodAppAnimatedSelectionSurface(
                    itemKey = "checkout_address_card",
                    isSelected = isSelectedValid,
                    selectedFillColor = surfaceColor,
                    unselectedFillColor = surfaceColor,
                    selectedBorderColor = greenColor.copy(alpha = 0.65f),
                    unselectedBorderColor =
                        if (hasValidationError) orangeColor else Color.White.copy(alpha = 0.12f),
                    cornerRadius = 14.dp,
                    borderWidth = if (hasValidationError || isSelectedValid) 1.5.dp else 1.dp,
                    motionConfig = motionConfig,
                )
                .padding(14.dp)
                .testTag("checkout_address_section"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.checkout_section_delivery),
                    color = if (hasValidationError) orangeColor else Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                )
                if (isSelectedValid) {
                    Text(
                        text = stringResource(R.string.checkout_address_selected_badge),
                        color = greenColor,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier =
                            Modifier.background(
                                    greenColor.copy(alpha = 0.16f),
                                    RoundedCornerShape(50.dp),
                                )
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }
            TextButton(onClick = onManageAddresses, enabled = enabled) {
                Text(
                    text = stringResource(R.string.checkout_action_manage_addresses),
                    color = greenColor,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }

        AnimatedContent(
            targetState = addressState,
            transitionSpec = {
                if (!motionConfig.isMotionEnabled) {
                    EnterTransition.None togetherWith ExitTransition.None
                } else {
                    fadeIn(
                        motionConfig.tweenSpec(
                            durationMillis = FoodAppMotionDurations.CONTENT_TRANSITION_MIN_MS,
                            easing = FoodAppMotionEasings.EmphasizedDecelerate,
                        )
                    ) togetherWith
                        fadeOut(
                            motionConfig.tweenSpec(
                                durationMillis = FoodAppMotionDurations.PRESS_FEEDBACK_MS,
                                easing = FoodAppMotionEasings.EmphasizedAccelerate,
                            )
                        )
                }
            },
            contentKey = { state ->
                when (state) {
                    is CheckoutAddressState.Loaded -> "loaded:${state.selectedAddress?.id}"
                    is CheckoutAddressState.Error -> "error:${state.messageResId}"
                    CheckoutAddressState.Empty -> "empty"
                    CheckoutAddressState.Loading -> "loading"
                }
            },
            label = "checkout_address_content",
        ) { state ->
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                when (state) {
                    CheckoutAddressState.Loading -> {
                        LoadingStateView(modifier = Modifier.fillMaxWidth().height(64.dp))
                    }

                    is CheckoutAddressState.Error -> {
                        ErrorStateView(
                            message = stringResource(state.messageResId),
                            onRetry = onRetry,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    CheckoutAddressState.Empty -> {
                        Text(
                            text = stringResource(R.string.checkout_address_empty),
                            color = orangeColor,
                            fontSize = 13.sp,
                        )
                        Button(
                            onClick = onAddAddress,
                            enabled = enabled,
                            colors =
                                ButtonDefaults.buttonColors(
                                    containerColor = greenColor,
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
                        val selected = state.selectedAddress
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
                                        text =
                                            stringResource(R.string.checkout_action_change_address),
                                        color = greenColor,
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
                                        text =
                                            stringResource(R.string.checkout_action_edit_address),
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
private fun CheckoutPaymentMethodCard(
    online: Boolean,
    onChange: (Boolean) -> Unit,
    motionConfig: FoodAppMotionConfig = LocalFoodAppMotion.current,
) {
    val greenColor = colorResource(R.color.green)
    val baseBg = colorResource(R.color.black2)
    val selectedBg = greenColor.copy(alpha = 0.14f)
    val codInteraction = remember { MutableInteractionSource() }

    Surface(
        color = colorResource(R.color.black3),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth().testTag("checkout_payment_method_card"),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.checkout_section_payment),
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
            )
            Row(
                modifier =
                    Modifier.fillMaxWidth()
                        .foodAppPressScale(
                            interactionSource = codInteraction,
                            motionConfig = motionConfig,
                        )
                        .foodAppAnimatedSelectionSurface(
                            itemKey = "checkout_payment_cod",
                            isSelected = !online,
                            selectedFillColor = selectedBg,
                            unselectedFillColor = baseBg,
                            selectedBorderColor = greenColor,
                            unselectedBorderColor = Color.White.copy(alpha = 0.14f),
                            cornerRadius = 12.dp,
                            borderWidth = 1.25.dp,
                            motionConfig = motionConfig,
                        )
                        .clickable(
                            interactionSource = codInteraction,
                            indication = null,
                            onClick = { onChange(false) },
                        )
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                        .testTag("checkout_payment_cod_option"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier =
                        Modifier.size(12.dp)
                            .clip(CircleShape)
                            .background(
                                if (!online) greenColor else Color.White.copy(alpha = 0.35f)
                            )
                )
                Text(
                    text = stringResource(R.string.checkout_payment_cod_title),
                    color = if (!online) greenColor else Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                if (!online) {
                    Text(
                        text = stringResource(R.string.checkout_payment_cod_badge),
                        color = greenColor,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            if (com.example.foodapp.domain.usecase.SandboxGateway.enabled) {
                Row(
                    modifier =
                        Modifier.fillMaxWidth()
                            .foodAppAnimatedSelectionSurface(
                                itemKey = "checkout_payment_online",
                                isSelected = online,
                                selectedFillColor = selectedBg,
                                unselectedFillColor = baseBg,
                                selectedBorderColor = greenColor,
                                unselectedBorderColor = Color.White.copy(alpha = 0.14f),
                                cornerRadius = 12.dp,
                                borderWidth = 1.25.dp,
                                motionConfig = motionConfig,
                            )
                            .testTag("zlp_select")
                            .clickable { onChange(true) }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier =
                            Modifier.size(12.dp)
                                .clip(CircleShape)
                                .background(
                                    if (online) greenColor else Color.White.copy(alpha = 0.35f)
                                )
                    )
                    Text(
                        text = stringResource(R.string.zlp_name),
                        color = if (online) greenColor else Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = stringResource(R.string.zlp_badge),
                        color = if (online) greenColor else colorResource(R.color.orange),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            AnimatedContent(
                targetState = online,
                transitionSpec = {
                    if (!motionConfig.isMotionEnabled) {
                        EnterTransition.None togetherWith ExitTransition.None
                    } else {
                        fadeIn(
                            motionConfig.tweenSpec(
                                durationMillis = FoodAppMotionDurations.SELECTION_MIN_MS
                            )
                        ) togetherWith
                            fadeOut(
                                motionConfig.tweenSpec(
                                    durationMillis = FoodAppMotionDurations.PRESS_FEEDBACK_MS
                                )
                            )
                    }
                },
                label = "checkout_payment_subtitle",
            ) { isOnlineMode ->
                Text(
                    text =
                        stringResource(
                            if (isOnlineMode) R.string.zlp_hint
                            else R.string.checkout_payment_cod_subtitle
                        ),
                    color = Color.White.copy(alpha = 0.75f),
                    fontSize = 12.sp,
                )
            }
        }
    }
}

@Composable
private fun CheckoutCostBreakdownCard(
    uiState: CheckoutScreenUiState,
    motionConfig: FoodAppMotionConfig = LocalFoodAppMotion.current,
) {
    val quote = uiState.activeQuote
    val greenColor = colorResource(R.color.green)
    val orangeColor = colorResource(R.color.orange)

    Surface(
        color = colorResource(R.color.black3),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth().testTag("checkout_summary_card"),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.checkout_section_summary),
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
            )
            CheckoutAnimatedAmountRow(
                label = stringResource(R.string.checkout_summary_subtotal),
                amountVnd = quote?.subtotalVnd,
                motionConfig = motionConfig,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.checkout_summary_shipping),
                    color = Color.White.copy(alpha = 0.8f),
                    fontSize = 13.sp,
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                )
                AnimatedContent(
                    targetState = quote?.shippingFeeVnd,
                    transitionSpec = {
                        if (!motionConfig.isMotionEnabled) {
                            EnterTransition.None togetherWith ExitTransition.None
                        } else {
                            fadeIn(
                                motionConfig.tweenSpec(
                                    durationMillis = FoodAppMotionDurations.SELECTION_MIN_MS
                                )
                            ) togetherWith
                                fadeOut(
                                    motionConfig.tweenSpec(
                                        durationMillis = FoodAppMotionDurations.PRESS_FEEDBACK_MS
                                    )
                                )
                        }
                    },
                    label = "checkout_shipping_fee",
                ) { fee ->
                    when {
                        fee == null -> {
                            Text(
                                text = "—",
                                color = Color.White,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        fee == 0L -> {
                            Text(
                                text = stringResource(R.string.checkout_summary_shipping_free),
                                color = greenColor,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        else -> {
                            FoodAppAnimatedVndText(
                                amountVnd = fee,
                                color = Color.White,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                motionConfig = motionConfig,
                            )
                        }
                    }
                }
            }
            if (quote != null && quote.freeShippingThresholdVnd > 0L) {
                CheckoutFreeShippingProgressBar(quote = quote, motionConfig = motionConfig)
                if (quote.isFreeShippingApplied) {
                    Text(
                        text =
                            stringResource(
                                R.string.checkout_free_shipping_applied,
                                VndFormatter.format(quote.freeShippingThresholdVnd),
                            ),
                        color = greenColor,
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
                        color = orangeColor,
                        fontSize = 12.sp,
                    )
                }
            }
            HorizontalDivider(color = Color.White.copy(alpha = 0.14f))
            CheckoutAnimatedAmountRow(
                label = stringResource(R.string.checkout_summary_total),
                amountVnd = quote?.totalAmountVnd,
                bold = true,
                valueColor = greenColor,
                motionConfig = motionConfig,
            )
        }
    }
}

@Composable
private fun CheckoutSubmitBar(
    uiState: CheckoutScreenUiState,
    onPlaceOrder: () -> Unit,
    modifier: Modifier = Modifier,
    motionConfig: FoodAppMotionConfig = LocalFoodAppMotion.current,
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
            CheckoutAnimatedAmountRow(
                label = stringResource(R.string.checkout_summary_total),
                amountVnd = quote.totalAmountVnd,
                bold = true,
                valueColor = Color.White,
                motionConfig = motionConfig,
            )
        }
        CheckoutOrderActionButton(
            uiState = uiState,
            onPlaceOrder = onPlaceOrder,
            motionConfig = motionConfig,
            idleActionLabel = if (uiState.online) stringResource(R.string.zlp_pay) else null,
        )
    }
}

@Composable
private fun CheckoutAnimatedAmountRow(
    label: String,
    amountVnd: Long?,
    bold: Boolean = false,
    valueColor: Color = Color.White,
    motionConfig: FoodAppMotionConfig = LocalFoodAppMotion.current,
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
        if (amountVnd == null) {
            Text(
                text = "—",
                color = valueColor,
                fontSize = if (bold) 16.sp else 14.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
        } else {
            FoodAppAnimatedVndText(
                amountVnd = amountVnd,
                color = valueColor,
                fontSize = if (bold) 16.sp else 14.sp,
                fontWeight = FontWeight.Bold,
                motionConfig = motionConfig,
            )
        }
    }
}

@Composable
private fun CheckoutAddressPickerDialog(
    addresses: List<UserAddress>,
    selectedId: String?,
    motionConfig: FoodAppMotionConfig = LocalFoodAppMotion.current,
    onSelect: (String) -> Unit,
    onAddNew: () -> Unit,
    onDismiss: () -> Unit,
) {
    val greenColor = colorResource(R.color.green)
    val baseFill = colorResource(R.color.black2)
    val selectedFill = greenColor.copy(alpha = 0.16f)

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
                    val isSelected = address.id == selectedId
                    val rowInteraction = remember(address.id) { MutableInteractionSource() }
                    Row(
                        modifier =
                            Modifier.fillMaxWidth()
                                .foodAppPressScale(
                                    interactionSource = rowInteraction,
                                    motionConfig = motionConfig,
                                )
                                .foodAppAnimatedSelectionSurface(
                                    itemKey = "picker_${address.id}",
                                    isSelected = isSelected,
                                    selectedFillColor = selectedFill,
                                    unselectedFillColor = baseFill,
                                    selectedBorderColor = greenColor,
                                    unselectedBorderColor = Color.White.copy(alpha = 0.12f),
                                    cornerRadius = 10.dp,
                                    borderWidth = 1.25.dp,
                                    motionConfig = motionConfig,
                                )
                                .clickable(
                                    interactionSource = rowInteraction,
                                    indication = null,
                                    onClick = { onSelect(address.id) },
                                )
                                .padding(10.dp)
                                .testTag("checkout_pick_address_${address.id}"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = isSelected,
                            onClick = { onSelect(address.id) },
                            colors =
                                RadioButtonDefaults.colors(
                                    selectedColor = greenColor,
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
                    color = greenColor,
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CheckoutAddressEditorDialog(
    editor: AddressEditorDialogState,
    isSubmitting: Boolean,
    motionConfig: FoodAppMotionConfig = LocalFoodAppMotion.current,
    onRecipientChange: (String) -> Unit,
    onPhoneChange: (String) -> Unit,
    onLineChange: (String) -> Unit,
    onNoteChange: (String) -> Unit,
    onDefaultChange: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    onSave: () -> Unit,
) {
    val recipientBringIntoView = remember { BringIntoViewRequester() }
    val phoneBringIntoView = remember { BringIntoViewRequester() }
    val lineBringIntoView = remember { BringIntoViewRequester() }
    val noteBringIntoView = remember { BringIntoViewRequester() }
    var saveAttemptCount by remember { mutableIntStateOf(0) }
    var recipientShake by remember { mutableIntStateOf(0) }
    var phoneShake by remember { mutableIntStateOf(0) }
    var lineShake by remember { mutableIntStateOf(0) }
    var noteShake by remember { mutableIntStateOf(0) }

    LaunchedEffect(
        saveAttemptCount,
        editor.recipientNameErrorResId,
        editor.phoneErrorResId,
        editor.addressLineErrorResId,
        editor.noteErrorResId,
    ) {
        if (saveAttemptCount <= 0) return@LaunchedEffect
        val firstInvalid: BringIntoViewRequester? =
            when {
                editor.recipientNameErrorResId != null -> {
                    recipientShake++
                    recipientBringIntoView
                }
                editor.phoneErrorResId != null -> {
                    phoneShake++
                    phoneBringIntoView
                }
                editor.addressLineErrorResId != null -> {
                    lineShake++
                    lineBringIntoView
                }
                editor.noteErrorResId != null -> {
                    noteShake++
                    noteBringIntoView
                }
                else -> null
            }
        firstInvalid?.bringIntoView()
    }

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
                Box(
                    modifier =
                        Modifier.bringIntoViewRequester(recipientBringIntoView)
                            .foodAppHorizontalShake(
                                triggerCount = recipientShake,
                                motionConfig = motionConfig,
                            )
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
                }
                Box(
                    modifier =
                        Modifier.bringIntoViewRequester(phoneBringIntoView)
                            .foodAppHorizontalShake(
                                triggerCount = phoneShake,
                                motionConfig = motionConfig,
                            )
                ) {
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
                }
                Box(
                    modifier =
                        Modifier.bringIntoViewRequester(lineBringIntoView)
                            .foodAppHorizontalShake(
                                triggerCount = lineShake,
                                motionConfig = motionConfig,
                            )
                ) {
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
                }
                Box(
                    modifier =
                        Modifier.bringIntoViewRequester(noteBringIntoView)
                            .foodAppHorizontalShake(
                                triggerCount = noteShake,
                                motionConfig = motionConfig,
                            )
                ) {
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
                }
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
                onClick = {
                    saveAttemptCount++
                    onSave()
                },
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
