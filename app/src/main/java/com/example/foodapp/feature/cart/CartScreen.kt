package com.example.foodapp.feature.cart

import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.foodapp.R
import com.example.foodapp.core.ui.StoreSettingsUiState
import com.example.foodapp.core.ui.VndFormatter
import com.example.foodapp.core.ui.components.ErrorStateView
import com.example.foodapp.core.ui.components.FoodAppAnimatedCountText
import com.example.foodapp.core.ui.components.FoodAppAnimatedSnackbarHost
import com.example.foodapp.core.ui.components.FoodAppAnimatedVndText
import com.example.foodapp.core.ui.components.FoodAsyncImage
import com.example.foodapp.core.ui.components.LoadingStateView
import com.example.foodapp.core.ui.components.MenuSyncBanner
import com.example.foodapp.core.ui.components.StoreSettingsErrorBanner
import com.example.foodapp.core.ui.components.StoreSettingsLoadingBanner
import com.example.foodapp.core.ui.components.foodAppPressScale
import com.example.foodapp.core.ui.motion.FoodAppMotionConfig
import com.example.foodapp.core.ui.motion.FoodAppMotionDurations
import com.example.foodapp.core.ui.motion.FoodAppMotionEasings
import com.example.foodapp.core.ui.motion.FoodAppMotionSprings
import com.example.foodapp.core.ui.motion.LocalFoodAppMotion
import com.example.foodapp.core.ui.motion.MotionSessionKey
import com.example.foodapp.core.ui.motion.MotionTransitionPlan
import com.example.foodapp.core.ui.motion.resolveSessionTransitionPlan
import com.example.foodapp.core.ui.theme.FoodAppTheme
import com.example.foodapp.domain.model.CartMergeConflictReason
import com.example.foodapp.domain.model.CartOwner
import com.example.foodapp.domain.model.Food
import com.example.foodapp.domain.model.GuestCartMergeStatus
import com.example.foodapp.domain.model.MenuSyncState
import com.example.foodapp.domain.model.StoreSettings
import com.example.foodapp.domain.session.CartIsolationState
import com.example.foodapp.domain.usecase.CartEstimateSummary
import com.example.foodapp.domain.usecase.CartShippingEstimateStatus
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Composable
fun CartRoute(
    onBackClick: () -> Unit,
    onBackToMenu: () -> Unit,
    onLoginForCheckout: (() -> Unit)? = null,
    onProceedToCheckout: (() -> Unit)? = null,
    activePendingCheckoutOrderId: String? = null,
    onOpenPendingCheckoutRecovery: (() -> Unit)? = null,
    onRetryGuestCartMerge: (acceptPriceChanges: Boolean) -> Unit = {},
    onDiscardPendingGuestCart: (guestSessionId: String) -> Unit = {},
    onDismissMergeNotice: () -> Unit = {},
    cartIsolationState: CartIsolationState = CartIsolationState.Clear,
    cartRecoveryDialogContextKey: String? = null,
    isCartRecoveryInProgress: Boolean = false,
    @StringRes cartRecoveryErrorResId: Int? = null,
    onRetryCartIsolationRecovery: (() -> Unit)? = null,
    onConfirmResetUnreadableCartLock: () -> Unit = {},
    onConfirmResetUnreadableCartLockWithContext: ((String) -> Unit)? = null,
    onDismissCartRecoveryError: () -> Unit = {},
    viewModel: CartViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current

    LaunchedEffect(viewModel, resources) {
        var activeSnackbarJob: Job? = null
        viewModel.events.collect { event ->
            when (event) {
                is CartEvent.ItemRemovedUndoable -> {
                    activeSnackbarJob?.cancel()
                    snackbarHostState.currentSnackbarData?.dismiss()
                    activeSnackbarJob = launch {
                        val result =
                            snackbarHostState.showSnackbar(
                                message =
                                    resources.getString(
                                        R.string.cart_item_removed_undo_snackbar,
                                        event.candidate.foodName,
                                    ),
                                actionLabel = resources.getString(R.string.cart_action_undo),
                                withDismissAction = true,
                                duration = SnackbarDuration.Long,
                            )
                        if (result == SnackbarResult.ActionPerformed) {
                            viewModel.undoRemoveItem(event.candidate)
                        } else {
                            viewModel.dismissPendingUndo(event.candidate.undoId)
                        }
                    }
                }
                CartEvent.DismissUndoSnackbar -> {
                    activeSnackbarJob?.cancel()
                    activeSnackbarJob = null
                    snackbarHostState.currentSnackbarData?.dismiss()
                }
            }
        }
    }

    CartScreen(
        uiState = uiState,
        snackbarHostState = snackbarHostState,
        onBackClick = onBackClick,
        onBackToMenu = onBackToMenu,
        onIncrementQuantity = viewModel::incrementQuantity,
        onDecrementQuantity = viewModel::decrementQuantity,
        onRemoveItem = viewModel::removeItem,
        onEditNoteClick = viewModel::openEditNoteDialog,
        onDraftNoteChange = viewModel::updateDraftNote,
        onSaveNote = viewModel::saveEditedNote,
        onConfirmUpdatePrice = viewModel::confirmUpdateItemPrice,
        onRequestClearAll = viewModel::requestClearAllConfirmation,
        onConfirmClearAll = viewModel::confirmClearAll,
        onDismissDialog = viewModel::dismissDialog,
        onDismissMessage = viewModel::dismissMessage,
        onRetryCartRead = {
            if (
                cartIsolationState is CartIsolationState.JournalReadError &&
                    onRetryCartIsolationRecovery != null
            ) {
                onRetryCartIsolationRecovery()
            } else {
                viewModel.retryCartRead()
            }
        },
        onRetryMenuSync = viewModel::retryMenuSync,
        onRetryStoreSettings = viewModel::retryStoreSettings,
        onLoginForCheckout = onLoginForCheckout,
        onProceedToCheckout = onProceedToCheckout,
        activePendingCheckoutOrderId = activePendingCheckoutOrderId,
        onOpenPendingCheckoutRecovery = onOpenPendingCheckoutRecovery,
        onRetryGuestCartMerge = onRetryGuestCartMerge,
        onDiscardPendingGuestCart = onDiscardPendingGuestCart,
        onDismissMergeNotice = onDismissMergeNotice,
        cartIsolationState = cartIsolationState,
        cartRecoveryDialogContextKey = cartRecoveryDialogContextKey,
        isCartRecoveryInProgress = isCartRecoveryInProgress,
        cartRecoveryErrorResId = cartRecoveryErrorResId,
        onConfirmResetUnreadableCartLock = onConfirmResetUnreadableCartLock,
        onConfirmResetUnreadableCartLockWithContext = onConfirmResetUnreadableCartLockWithContext,
        onDismissCartRecoveryError = onDismissCartRecoveryError,
    )
}

@Composable
fun CartScreen(
    uiState: CartScreenUiState,
    onBackClick: () -> Unit,
    onBackToMenu: () -> Unit,
    onIncrementQuantity: (Long) -> Unit,
    onDecrementQuantity: (Long) -> Unit,
    onRemoveItem: (Long) -> Unit,
    onEditNoteClick: (Long) -> Unit,
    onDraftNoteChange: (String) -> Unit,
    onSaveNote: () -> Unit,
    onConfirmUpdatePrice: (Long) -> Unit,
    onRequestClearAll: () -> Unit,
    onConfirmClearAll: () -> Unit,
    onDismissDialog: () -> Unit,
    onDismissMessage: () -> Unit,
    onRetryCartRead: () -> Unit,
    onRetryMenuSync: () -> Unit,
    onRetryStoreSettings: () -> Unit,
    onLoginForCheckout: (() -> Unit)? = null,
    onProceedToCheckout: (() -> Unit)? = null,
    activePendingCheckoutOrderId: String? = null,
    onOpenPendingCheckoutRecovery: (() -> Unit)? = null,
    onRetryGuestCartMerge: (acceptPriceChanges: Boolean) -> Unit = {},
    onDiscardPendingGuestCart: (guestSessionId: String) -> Unit = {},
    onDismissMergeNotice: () -> Unit = {},
    cartIsolationState: CartIsolationState = CartIsolationState.Clear,
    cartRecoveryDialogContextKey: String? = null,
    isCartRecoveryInProgress: Boolean = false,
    @StringRes cartRecoveryErrorResId: Int? = null,
    onConfirmResetUnreadableCartLock: () -> Unit = {},
    onConfirmResetUnreadableCartLockWithContext: ((String) -> Unit)? = null,
    onDismissCartRecoveryError: () -> Unit = {},
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
) {
    val motionConfig = LocalFoodAppMotion.current
    val contentState = uiState.contentState
    val currentMotionSession =
        remember(contentState) {
            when (contentState) {
                is CartContentState.Content ->
                    MotionSessionKey(
                        ownerKey = contentState.activeOwner.storageKey,
                        sessionGeneration = contentState.sessionGeneration,
                    )
                else -> DEFAULT_CART_MOTION_SESSION
            }
        }
    val previousSessionHolder = remember { arrayOf<MotionSessionKey?>(currentMotionSession) }
    val transitionPlan =
        resolveSessionTransitionPlan(
            previousSession = previousSessionHolder[0],
            currentSession = currentMotionSession,
            motionConfig = motionConfig,
        )
    SideEffect { previousSessionHolder[0] = currentMotionSession }

    val allowListAnimations = transitionPlan == MotionTransitionPlan.ANIMATE
    val itemFadeSpec =
        remember(motionConfig, allowListAnimations) {
            if (allowListAnimations) {
                motionConfig.tweenSpec<Float>(durationMillis = FoodAppMotionDurations.SELECTION_MS)
            } else {
                null
            }
        }
    val itemPlacementSpec =
        remember(motionConfig, allowListAnimations) {
            if (allowListAnimations) {
                motionConfig.springSpec<IntOffset>(FoodAppMotionSprings.Spatial)
            } else {
                null
            }
        }
    val isJournalReadError = cartIsolationState is CartIsolationState.JournalReadError
    val currentResetContextKey =
        if (isJournalReadError) {
            cartRecoveryDialogContextKey
                ?: "guest:${uiState.isGuestSession}:${(contentState as? CartContentState.Content)?.activeOwner?.storageKey.orEmpty()}:journal"
        } else {
            null
        }
    var pendingResetDialogContextKey by rememberSaveable { mutableStateOf<String?>(null) }
    val showResetJournalDialog =
        isJournalReadError &&
            currentResetContextKey != null &&
            pendingResetDialogContextKey == currentResetContextKey

    LaunchedEffect(currentResetContextKey) {
        if (
            pendingResetDialogContextKey != null &&
                pendingResetDialogContextKey != currentResetContextKey
        ) {
            pendingResetDialogContextKey = null
        }
    }

    val canClearAll =
        contentState is CartContentState.Content &&
            contentState.items.isNotEmpty() &&
            !uiState.isClearingAll
    val fontScale = LocalDensity.current.fontScale

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useInlineSummary =
            shouldUseInlineCartSummary(availableHeight = maxHeight, fontScale = fontScale)

        Scaffold(
            containerColor = colorResource(R.color.black2),
            contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal),
            snackbarHost = {
                FoodAppAnimatedSnackbarHost(
                    hostState = snackbarHostState,
                    motionConfig = motionConfig,
                )
            },
            topBar = {
                CartTopBar(
                    showClearAll = canClearAll,
                    compactVerticalPadding = useInlineSummary,
                    onBackClick = onBackClick,
                    onClearAllClick = onRequestClearAll,
                )
            },
            bottomBar = {
                if (contentState is CartContentState.Content && !useInlineSummary) {
                    val canCheckout =
                        !uiState.isClearingAll &&
                            cartIsolationState is CartIsolationState.Clear &&
                            (uiState.guestCartMergeStatus is GuestCartMergeStatus.None ||
                                uiState.guestCartMergeStatus is GuestCartMergeStatus.Merged)
                    CartSummaryBar(
                        estimate = contentState.estimate,
                        storeSettingsState = uiState.storeSettingsState,
                        motionConfig = motionConfig,
                        isGuestSession = uiState.isGuestSession,
                        onLoginForCheckout = onLoginForCheckout,
                        onProceedToCheckout = onProceedToCheckout,
                        canProceedToCheckout = canCheckout,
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
            when (contentState) {
                is CartContentState.Loading -> {
                    LoadingStateView(modifier = Modifier.fillMaxSize().padding(innerPadding))
                }

                is CartContentState.ReadError -> {
                    if (isJournalReadError) {
                        CartJournalRecoveryView(
                            isInProgress = isCartRecoveryInProgress,
                            errorMessageResId = cartRecoveryErrorResId,
                            onRetry = onRetryCartRead,
                            onRequestCreateNewCart = {
                                if (!isCartRecoveryInProgress && currentResetContextKey != null) {
                                    pendingResetDialogContextKey = currentResetContextKey
                                }
                            },
                            onDismissError = onDismissCartRecoveryError,
                            modifier = Modifier.fillMaxSize().padding(innerPadding),
                        )
                    } else {
                        ErrorStateView(
                            message = stringResource(contentState.messageResId),
                            onRetry = onRetryCartRead,
                            modifier = Modifier.fillMaxSize().padding(innerPadding),
                        )
                    }
                }

                is CartContentState.Empty -> {
                    val emptyMessageText = resolveCartActionMessage(uiState.actionMessage)
                    Column(
                        modifier =
                            Modifier.fillMaxSize()
                                .padding(innerPadding)
                                .navigationBarsPadding()
                                .verticalScroll(rememberScrollState())
                                .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (emptyMessageText != null) {
                            CartActionNoticeBanner(
                                text = emptyMessageText,
                                onDismiss = onDismissMessage,
                            )
                        }
                        if (isJournalReadError) {
                            CartJournalRecoveryBanner(
                                isInProgress = isCartRecoveryInProgress,
                                errorMessageResId = cartRecoveryErrorResId,
                                onRetry = onRetryCartRead,
                                onRequestCreateNewCart = {
                                    if (
                                        !isCartRecoveryInProgress && currentResetContextKey != null
                                    ) {
                                        pendingResetDialogContextKey = currentResetContextKey
                                    }
                                },
                                onDismissError = onDismissCartRecoveryError,
                            )
                        }
                        GuestCartMergeBanner(
                            mergeStatus = uiState.guestCartMergeStatus,
                            onRetryMerge = onRetryGuestCartMerge,
                            onDiscardGuest = onDiscardPendingGuestCart,
                            onDismiss = onDismissMergeNotice,
                        )
                        if (
                            !uiState.isGuestSession &&
                                activePendingCheckoutOrderId != null &&
                                onOpenPendingCheckoutRecovery != null
                        ) {
                            PendingCheckoutCartBanner(
                                orderId = activePendingCheckoutOrderId,
                                onOpenRecovery = onOpenPendingCheckoutRecovery,
                            )
                        }
                        CartEmptyContent(
                            onBackToMenu = onBackToMenu,
                            motionConfig = motionConfig,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                is CartContentState.Content -> {
                    val messageText = resolveCartActionMessage(uiState.actionMessage)
                    key(contentState.activeOwner.storageKey, contentState.sessionGeneration) {
                        val listState = rememberLazyListState()
                        LazyColumn(
                            state = listState,
                            modifier =
                                Modifier.fillMaxSize()
                                    .padding(innerPadding)
                                    .testTag("cart_items_list"),
                            contentPadding =
                                PaddingValues(
                                    start = 16.dp,
                                    top = 12.dp,
                                    end = 16.dp,
                                    bottom = if (useInlineSummary) 16.dp else 12.dp,
                                ),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            if (messageText != null) {
                                item(key = "cart_action_message", contentType = "banner") {
                                    CartActionNoticeBanner(
                                        text = messageText,
                                        onDismiss = onDismissMessage,
                                    )
                                }
                            }
                            if (
                                !uiState.isGuestSession &&
                                    activePendingCheckoutOrderId != null &&
                                    onOpenPendingCheckoutRecovery != null
                            ) {
                                item(key = "cart_pending_checkout_banner", contentType = "banner") {
                                    PendingCheckoutCartBanner(
                                        orderId = activePendingCheckoutOrderId,
                                        onOpenRecovery = onOpenPendingCheckoutRecovery,
                                    )
                                }
                            }

                            if (isJournalReadError) {
                                item(key = "cart_journal_recovery_banner", contentType = "banner") {
                                    CartJournalRecoveryBanner(
                                        isInProgress = isCartRecoveryInProgress,
                                        errorMessageResId = cartRecoveryErrorResId,
                                        onRetry = onRetryCartRead,
                                        onRequestCreateNewCart = {
                                            if (
                                                !isCartRecoveryInProgress &&
                                                    currentResetContextKey != null
                                            ) {
                                                pendingResetDialogContextKey =
                                                    currentResetContextKey
                                            }
                                        },
                                        onDismissError = onDismissCartRecoveryError,
                                    )
                                }
                            }

                            if (uiState.guestCartMergeStatus !is GuestCartMergeStatus.None) {
                                item(key = "cart_guest_merge_banner", contentType = "banner") {
                                    GuestCartMergeBanner(
                                        mergeStatus = uiState.guestCartMergeStatus,
                                        onRetryMerge = onRetryGuestCartMerge,
                                        onDiscardGuest = onDiscardPendingGuestCart,
                                        onDismiss = onDismissMergeNotice,
                                    )
                                }
                            }

                            if (uiState.isStorePaused) {
                                item(key = "cart_store_paused", contentType = "banner") {
                                    CartWarningBanner(
                                        text = stringResource(R.string.cart_store_paused_banner)
                                    )
                                }
                            }

                            if (uiState.menuSyncState !is MenuSyncState.Verified) {
                                item(key = "cart_menu_sync", contentType = "banner") {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        MenuSyncBanner(
                                            menuSyncState = uiState.menuSyncState,
                                            onRetry = onRetryMenuSync,
                                        )
                                        CartWarningBanner(
                                            text = stringResource(R.string.cart_offline_banner)
                                        )
                                    }
                                }
                            }

                            when (val settings = uiState.storeSettingsState) {
                                is StoreSettingsUiState.Error -> {
                                    item(
                                        key = "cart_store_settings_error",
                                        contentType = "banner",
                                    ) {
                                        StoreSettingsErrorBanner(
                                            messageResId = settings.messageResId,
                                            lastKnownAcceptingOrders =
                                                settings.lastKnownAcceptingOrders,
                                            onRetry = onRetryStoreSettings,
                                        )
                                    }
                                }

                                is StoreSettingsUiState.Loading -> {
                                    item(
                                        key = "cart_store_settings_loading",
                                        contentType = "banner",
                                    ) {
                                        StoreSettingsLoadingBanner()
                                    }
                                }

                                is StoreSettingsUiState.Success,
                                is StoreSettingsUiState.Empty -> Unit
                            }

                            items(
                                items = contentState.items,
                                key = { line -> line.cartItemId },
                                contentType = { "cart_line" },
                            ) { line ->
                                SwipeableCartLineItem(
                                    line = line,
                                    canSwipeRemove = line.canRemove && !uiState.isClearingAll,
                                    motionConfig = motionConfig,
                                    onIncrement = { onIncrementQuantity(line.cartItemId) },
                                    onDecrement = { onDecrementQuantity(line.cartItemId) },
                                    onRemove = { onRemoveItem(line.cartItemId) },
                                    onEditNote = { onEditNoteClick(line.cartItemId) },
                                    onUpdatePrice = { onConfirmUpdatePrice(line.cartItemId) },
                                    modifier =
                                        Modifier.animateItem(
                                            fadeInSpec = itemFadeSpec,
                                            placementSpec = itemPlacementSpec,
                                            fadeOutSpec = itemFadeSpec,
                                        ),
                                )
                            }

                            if (useInlineSummary) {
                                item(key = "cart_summary_inline", contentType = "summary") {
                                    val canCheckout =
                                        !uiState.isClearingAll &&
                                            cartIsolationState is CartIsolationState.Clear &&
                                            (uiState.guestCartMergeStatus is
                                                GuestCartMergeStatus.None ||
                                                uiState.guestCartMergeStatus is
                                                    GuestCartMergeStatus.Merged)
                                    CartSummaryBar(
                                        estimate = contentState.estimate,
                                        storeSettingsState = uiState.storeSettingsState,
                                        motionConfig = motionConfig,
                                        isGuestSession = uiState.isGuestSession,
                                        onLoginForCheckout = onLoginForCheckout,
                                        onProceedToCheckout = onProceedToCheckout,
                                        canProceedToCheckout = canCheckout,
                                        modifier =
                                            Modifier.clip(RoundedCornerShape(16.dp))
                                                .navigationBarsPadding(),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    when (val dialog = uiState.dialogState) {
        is CartDialogState.None -> Unit

        is CartDialogState.EditNote -> {
            EditCartNoteDialog(
                foodName = dialog.foodName,
                draftNote = dialog.draftNote,
                onDraftNoteChange = onDraftNoteChange,
                onConfirm = onSaveNote,
                onDismiss = onDismissDialog,
            )
        }

        is CartDialogState.ConfirmClearAll -> {
            ClearCartConfirmDialog(onConfirm = onConfirmClearAll, onDismiss = onDismissDialog)
        }
    }

    if (showResetJournalDialog) {
        val dialogContextKeyAtRender = pendingResetDialogContextKey
        ResetCorruptedCartConfirmDialog(
            isInProgress = isCartRecoveryInProgress,
            onConfirm = {
                if (
                    !isCartRecoveryInProgress &&
                        dialogContextKeyAtRender != null &&
                        dialogContextKeyAtRender == currentResetContextKey
                ) {
                    pendingResetDialogContextKey = null
                    if (onConfirmResetUnreadableCartLockWithContext != null) {
                        onConfirmResetUnreadableCartLockWithContext(dialogContextKeyAtRender)
                    } else {
                        onConfirmResetUnreadableCartLock()
                    }
                } else {
                    pendingResetDialogContextKey = null
                }
            },
            onDismiss = {
                if (!isCartRecoveryInProgress) {
                    pendingResetDialogContextKey = null
                }
            },
        )
    }
}

internal fun shouldUseInlineCartSummary(availableHeight: Dp, fontScale: Float): Boolean =
    availableHeight < COMPACT_SUMMARY_HEIGHT_THRESHOLD ||
        (availableHeight < LARGE_FONT_INLINE_HEIGHT_THRESHOLD &&
            fontScale >= LARGE_FONT_INLINE_SCALE)

private val COMPACT_SUMMARY_HEIGHT_THRESHOLD = 600.dp
private val LARGE_FONT_INLINE_HEIGHT_THRESHOLD = 720.dp
private const val LARGE_FONT_INLINE_SCALE = 1.3f

@Composable
private fun CartTopBar(
    showClearAll: Boolean,
    compactVerticalPadding: Boolean,
    onBackClick: () -> Unit,
    onClearAllClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier.fillMaxWidth()
                .background(colorResource(R.color.black2))
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Top + WindowInsetsSides.Horizontal
                    )
                )
                .padding(
                    horizontal = 16.dp,
                    vertical = if (compactVerticalPadding) 6.dp else 12.dp,
                ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            painter = painterResource(R.drawable.back),
            contentDescription = stringResource(R.string.cd_back),
            modifier = Modifier.size(40.dp).clickable(role = Role.Button, onClick = onBackClick),
        )
        Text(
            text = stringResource(R.string.cart_title),
            color = Color.White,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
            textAlign = TextAlign.Center,
        )
        if (showClearAll) {
            val clearCd = stringResource(R.string.cd_clear_cart)
            TextButton(
                onClick = onClearAllClick,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                modifier =
                    Modifier.semantics { contentDescription = clearCd }
                        .testTag("cart_clear_all_button"),
            ) {
                Text(
                    text = stringResource(R.string.cart_action_clear_all),
                    color = colorResource(R.color.orange),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        } else {
            Spacer(modifier = Modifier.width(40.dp))
        }
    }
}

private val DEFAULT_CART_MOTION_SESSION = MotionSessionKey(ownerKey = "", sessionGeneration = 0L)

@Composable
private fun CartEmptyContent(
    onBackToMenu: () -> Unit,
    motionConfig: FoodAppMotionConfig = LocalFoodAppMotion.current,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(24.dp).testTag("cart_empty_state"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        CartEmptyIllustration(motionConfig = motionConfig)
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = stringResource(R.string.cart_empty_title),
            color = Color.White,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.cart_empty_subtitle),
            color = Color.White.copy(alpha = 0.72f),
            fontSize = 14.sp,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(20.dp))
        val ctaInteraction = remember { MutableInteractionSource() }
        Button(
            onClick = onBackToMenu,
            interactionSource = ctaInteraction,
            shape = RoundedCornerShape(24.dp),
            colors =
                ButtonDefaults.buttonColors(
                    containerColor = colorResource(R.color.green),
                    contentColor = Color.White,
                ),
            modifier =
                Modifier.defaultMinSize(minHeight = 48.dp)
                    .foodAppPressScale(
                        interactionSource = ctaInteraction,
                        motionConfig = motionConfig,
                        pressedScale = 0.96f,
                    ),
        ) {
            Text(
                text = stringResource(R.string.cart_action_back_to_menu),
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun CartEmptyIllustration(motionConfig: FoodAppMotionConfig) {
    val greenColor = colorResource(R.color.green)
    val orangeColor = colorResource(R.color.orange)
    val cardColor = colorResource(R.color.black3)
    val floatOffsetPx =
        if (motionConfig.isMotionEnabled) {
            val infinite = rememberInfiniteTransition(label = "cart_empty_float")
            infinite.animateFloat(
                initialValue = -4f,
                targetValue = 4f,
                animationSpec =
                    infiniteRepeatable(
                        animation =
                            tween(durationMillis = 1_600, easing = FoodAppMotionEasings.Standard),
                        repeatMode = RepeatMode.Reverse,
                    ),
                label = "cart_empty_float_y",
            )
        } else {
            null
        }

    Box(
        contentAlignment = Alignment.Center,
        modifier =
            Modifier.size(116.dp)
                .graphicsLayer { translationY = floatOffsetPx?.value ?: 0f }
                .testTag("cart_empty_illustration"),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val radius = size.minDimension / 2f
            val center = Offset(size.width / 2f, size.height / 2f)
            drawCircle(color = cardColor, radius = radius, center = center)
            drawCircle(
                color = greenColor.copy(alpha = 0.35f),
                radius = radius - 3.dp.toPx(),
                center = center,
                style = Stroke(width = 2.dp.toPx()),
            )
            // Stylized food bag / basket silhouette
            val w = size.width
            val h = size.height
            val basket =
                Path().apply {
                    moveTo(w * 0.28f, h * 0.44f)
                    lineTo(w * 0.72f, h * 0.44f)
                    lineTo(w * 0.66f, h * 0.72f)
                    lineTo(w * 0.34f, h * 0.72f)
                    close()
                }
            drawPath(
                path = basket,
                color = Color.White.copy(alpha = 0.9f),
                style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            // Handle arc
            val handle =
                Path().apply {
                    moveTo(w * 0.38f, h * 0.44f)
                    quadraticTo(w * 0.50f, h * 0.24f, w * 0.62f, h * 0.44f)
                }
            drawPath(
                path = handle,
                color = greenColor,
                style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round),
            )
            // Warm accent steam/sparkle dots
            drawCircle(
                color = orangeColor,
                radius = 3.dp.toPx(),
                center = Offset(w * 0.74f, h * 0.32f),
            )
            drawCircle(
                color = greenColor.copy(alpha = 0.75f),
                radius = 2.dp.toPx(),
                center = Offset(w * 0.26f, h * 0.34f),
            )
        }
    }
}

@Composable
private fun SwipeableCartLineItem(
    line: CartLineUiModel,
    canSwipeRemove: Boolean,
    motionConfig: FoodAppMotionConfig,
    onIncrement: () -> Unit,
    onDecrement: () -> Unit,
    onRemove: () -> Unit,
    onEditNote: () -> Unit,
    onUpdatePrice: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val offsetX = remember(line.cartItemId) { Animatable(0f) }
    var cardWidthPx by remember(line.cartItemId) { mutableFloatStateOf(0f) }
    val latestCanSwipe by rememberUpdatedState(canSwipeRemove)
    val latestOnRemove by rememberUpdatedState(onRemove)
    val latestMotionConfig by rememberUpdatedState(motionConfig)

    LaunchedEffect(canSwipeRemove) {
        if (!canSwipeRemove && offsetX.value != 0f) {
            if (latestMotionConfig.isMotionEnabled) {
                offsetX.animateTo(
                    targetValue = 0f,
                    animationSpec = latestMotionConfig.springSpec(FoodAppMotionSprings.Spatial),
                )
            } else {
                offsetX.snapTo(0f)
            }
        }
    }

    val dragState = rememberDraggableState { delta ->
        if (!latestCanSwipe) return@rememberDraggableState
        val maxSwipe = -(cardWidthPx.coerceAtLeast(1f))
        val next = (offsetX.value + delta).coerceIn(maxSwipe, 0f)
        if (next.isFinite()) {
            scope.launch { offsetX.snapTo(next) }
        }
    }

    val dismissThresholdPx = (cardWidthPx * 0.35f).coerceAtLeast(120f)
    val isPastThreshold = offsetX.value <= -dismissThresholdPx
    val isSwiping = offsetX.value < -1f

    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .onSizeChanged { size -> cardWidthPx = size.width.toFloat() }
                .testTag("cart_swipe_item_${line.cartItemId}")
    ) {
        if (isSwiping) {
            val bgColor by
                animateColorAsState(
                    targetValue = if (isPastThreshold) Color(0xFFD32F2F) else Color(0xFF7F1D1D),
                    animationSpec =
                        motionConfig.tweenSpec(
                            durationMillis = FoodAppMotionDurations.PRESS_FEEDBACK_MS
                        ),
                    label = "cart_swipe_bg",
                )
            Row(
                modifier =
                    Modifier.matchParentSize().background(bgColor).padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Filled.Delete,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = stringResource(R.string.cart_swipe_delete_label),
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }

        Box(
            modifier =
                Modifier.fillMaxWidth()
                    .graphicsLayer {
                        val tx = offsetX.value
                        translationX = if (tx.isFinite()) tx else 0f
                    }
                    .draggable(
                        state = dragState,
                        orientation = Orientation.Horizontal,
                        enabled = canSwipeRemove,
                        onDragStopped = { velocity ->
                            val shouldRemove =
                                latestCanSwipe &&
                                    (offsetX.value <= -dismissThresholdPx ||
                                        (velocity < -1200f && offsetX.value < -48f))
                            if (shouldRemove) {
                                latestOnRemove()
                            } else {
                                scope.launch {
                                    if (latestMotionConfig.isMotionEnabled) {
                                        offsetX.animateTo(
                                            targetValue = 0f,
                                            animationSpec =
                                                latestMotionConfig.springSpec(
                                                    FoodAppMotionSprings.Spatial
                                                ),
                                        )
                                    } else {
                                        offsetX.snapTo(0f)
                                    }
                                }
                            }
                        },
                    )
        ) {
            CartLineCard(
                line = line,
                motionConfig = motionConfig,
                onIncrement = onIncrement,
                onDecrement = onDecrement,
                onRemove = onRemove,
                onEditNote = onEditNote,
                onUpdatePrice = onUpdatePrice,
            )
        }
    }
}

@Composable
private fun CartLineCard(
    line: CartLineUiModel,
    motionConfig: FoodAppMotionConfig = LocalFoodAppMotion.current,
    onIncrement: () -> Unit,
    onDecrement: () -> Unit,
    onRemove: () -> Unit,
    onEditNote: () -> Unit,
    onUpdatePrice: () -> Unit,
) {
    Column(
        modifier =
            Modifier.fillMaxWidth()
                .background(colorResource(R.color.black3), RoundedCornerShape(14.dp))
                .padding(12.dp)
                .testTag("cart_line_${line.cartItemId}"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            FoodAsyncImage(
                imagePath = line.imagePath,
                contentDescription = line.foodName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(76.dp).clip(RoundedCornerShape(12.dp)),
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = line.foodName,
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )

                Text(
                    text = VndFormatter.format(line.storedUnitPriceVnd),
                    color = colorResource(R.color.green),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )

                CartAvailabilityPill(availability = line.availability)

                if (line.note.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.cart_item_note_prefix, line.note),
                        color = Color.White.copy(alpha = 0.78f),
                        fontSize = 12.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        if (line.availability is CartLineAvailability.PriceChanged) {
            Column(
                modifier =
                    Modifier.fillMaxWidth()
                        .background(
                            color = colorResource(R.color.orange).copy(alpha = 0.16f),
                            shape = RoundedCornerShape(10.dp),
                        )
                        .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text =
                        stringResource(
                            R.string.cart_item_price_diff,
                            VndFormatter.format(line.storedUnitPriceVnd),
                            VndFormatter.format(line.availability.livePriceVnd),
                        ),
                    color = colorResource(R.color.orange),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Button(
                    onClick = onUpdatePrice,
                    enabled = line.canUpdatePrice,
                    shape = RoundedCornerShape(20.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    colors =
                        ButtonDefaults.buttonColors(
                            containerColor = colorResource(R.color.orange),
                            contentColor = Color.Black,
                        ),
                    modifier = Modifier.testTag("cart_update_price_${line.cartItemId}"),
                ) {
                    Text(
                        text =
                            stringResource(
                                if (line.isBusy) {
                                    R.string.cart_action_updating_price
                                } else {
                                    R.string.cart_action_update_price
                                }
                            ),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            val savedTotal = line.savedLineTotalVnd
            if (savedTotal != null) {
                val linePrefix = stringResource(R.string.cart_item_line_total, "")
                FoodAppAnimatedVndText(
                    amountVnd = savedTotal,
                    prefix = linePrefix,
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    motionConfig = motionConfig,
                    modifier =
                        Modifier.weight(1f)
                            .padding(end = 8.dp)
                            .testTag("cart_line_total_${line.cartItemId}"),
                )
            } else {
                Text(
                    text =
                        stringResource(
                            R.string.cart_item_line_total,
                            stringResource(R.string.cart_summary_total_unverified),
                        ),
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            CartQuantityStepper(
                cartItemId = line.cartItemId,
                quantity = line.quantity,
                canDecrement = line.canDecrement,
                canIncrement = line.canIncrement,
                motionConfig = motionConfig,
                onDecrement = onDecrement,
                onIncrement = onIncrement,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val editNoteCd = stringResource(R.string.cd_edit_cart_note, line.foodName)
            OutlinedButton(
                onClick = onEditNote,
                enabled = line.canEditNote,
                shape = RoundedCornerShape(20.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                modifier =
                    Modifier.defaultMinSize(minHeight = 40.dp)
                        .semantics { contentDescription = editNoteCd }
                        .testTag("cart_edit_note_${line.cartItemId}"),
            ) {
                Text(
                    text =
                        stringResource(
                            if (line.note.isEmpty()) {
                                R.string.cart_item_add_note
                            } else {
                                R.string.cart_item_edit_note
                            }
                        ),
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }

            Spacer(modifier = Modifier.weight(1f))

            val removeCd = stringResource(R.string.cd_remove_cart_item, line.foodName)
            TextButton(
                onClick = onRemove,
                enabled = line.canRemove,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                modifier =
                    Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .semantics { contentDescription = removeCd }
                        .testTag("cart_remove_${line.cartItemId}"),
            ) {
                Text(
                    text = stringResource(R.string.cart_item_remove),
                    color = colorResource(R.color.orange),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
private fun CartAvailabilityPill(availability: CartLineAvailability) {
    val labelResId =
        when (availability) {
            is CartLineAvailability.Available -> return
            is CartLineAvailability.PriceChanged -> R.string.cart_item_price_changed_badge
            is CartLineAvailability.OutOfStock -> R.string.cart_item_status_out_of_stock
            is CartLineAvailability.HiddenOrDeleted -> R.string.cart_item_status_hidden_or_deleted
            is CartLineAvailability.InvalidData -> R.string.cart_item_status_invalid_data
            is CartLineAvailability.Syncing -> R.string.cart_item_status_syncing
            is CartLineAvailability.Unverified -> R.string.cart_item_status_unverified
        }
    val bgColor =
        when (availability) {
            is CartLineAvailability.PriceChanged,
            is CartLineAvailability.Syncing,
            is CartLineAvailability.Unverified -> colorResource(R.color.orange)
            is CartLineAvailability.OutOfStock,
            is CartLineAvailability.HiddenOrDeleted,
            is CartLineAvailability.InvalidData -> Color(0xFFE57373)
            is CartLineAvailability.Available -> Color.Transparent
        }
    Text(
        text = stringResource(labelResId),
        color = Color.Black,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        modifier =
            Modifier.background(color = bgColor, shape = RoundedCornerShape(50.dp))
                .padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

@Composable
private fun CartQuantityStepper(
    cartItemId: Long,
    quantity: Int,
    canDecrement: Boolean,
    canIncrement: Boolean,
    motionConfig: FoodAppMotionConfig = LocalFoodAppMotion.current,
    onDecrement: () -> Unit,
    onIncrement: () -> Unit,
) {
    val decCd = stringResource(R.string.cd_decrease_quantity)
    val incCd = stringResource(R.string.cd_increase_quantity)
    val greenColor = colorResource(R.color.green)
    val decInteraction = remember { MutableInteractionSource() }
    val incInteraction = remember { MutableInteractionSource() }
    val decColor by
        animateColorAsState(
            targetValue = if (canDecrement) greenColor else Color.Gray,
            animationSpec =
                motionConfig.tweenSpec(durationMillis = FoodAppMotionDurations.PRESS_FEEDBACK_MS),
            label = "cart_dec_bg",
        )
    val incColor by
        animateColorAsState(
            targetValue = if (canIncrement) greenColor else Color.Gray,
            animationSpec =
                motionConfig.tweenSpec(durationMillis = FoodAppMotionDurations.PRESS_FEEDBACK_MS),
            label = "cart_inc_bg",
        )
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier =
            Modifier.background(colorResource(R.color.black2), RoundedCornerShape(50.dp))
                .padding(horizontal = 4.dp, vertical = 4.dp),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier =
                Modifier.size(32.dp)
                    .foodAppPressScale(
                        interactionSource = decInteraction,
                        motionConfig = motionConfig,
                        pressedScale = 0.88f,
                    )
                    .background(color = decColor, shape = RoundedCornerShape(50.dp))
                    .semantics { contentDescription = decCd }
                    .testTag("cart_dec_$cartItemId")
                    .clickable(
                        interactionSource = decInteraction,
                        indication = LocalIndication.current,
                        enabled = canDecrement,
                        role = Role.Button,
                        onClick = onDecrement,
                    ),
        ) {
            Text(
                text = "-",
                color = Color.Black,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
        }
        FoodAppAnimatedCountText(
            count = quantity,
            color = Color.White,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            motionConfig = motionConfig,
            modifier = Modifier.defaultMinSize(minWidth = 24.dp).testTag("cart_qty_$cartItemId"),
            textAlign = TextAlign.Center,
        )
        Box(
            contentAlignment = Alignment.Center,
            modifier =
                Modifier.size(32.dp)
                    .foodAppPressScale(
                        interactionSource = incInteraction,
                        motionConfig = motionConfig,
                        pressedScale = 0.88f,
                    )
                    .background(color = incColor, shape = RoundedCornerShape(50.dp))
                    .semantics { contentDescription = incCd }
                    .testTag("cart_inc_$cartItemId")
                    .clickable(
                        interactionSource = incInteraction,
                        indication = LocalIndication.current,
                        enabled = canIncrement,
                        role = Role.Button,
                        onClick = onIncrement,
                    ),
        ) {
            Text(
                text = "+",
                color = Color.Black,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun PendingCheckoutCartBanner(orderId: String, onOpenRecovery: () -> Unit) {
    Column(
        modifier =
            Modifier.fillMaxWidth()
                .background(
                    colorResource(R.color.orange).copy(alpha = 0.2f),
                    RoundedCornerShape(12.dp),
                )
                .padding(12.dp)
                .testTag("cart_pending_checkout_banner"),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = stringResource(R.string.cart_pending_checkout_banner_title),
            color = colorResource(R.color.orange),
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = stringResource(R.string.cart_pending_checkout_banner_body, orderId),
            color = Color.White,
            fontSize = 12.sp,
        )
        Button(
            onClick = onOpenRecovery,
            colors =
                ButtonDefaults.buttonColors(
                    containerColor = colorResource(R.color.orange),
                    contentColor = Color.Black,
                ),
            modifier = Modifier.testTag("cart_open_pending_checkout_button"),
        ) {
            Text(
                text = stringResource(R.string.cart_pending_checkout_action_open),
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
            )
        }
    }
}

@Composable
private fun CartSummaryBar(
    estimate: CartEstimateSummary,
    storeSettingsState: StoreSettingsUiState = StoreSettingsUiState.Loading,
    motionConfig: FoodAppMotionConfig = LocalFoodAppMotion.current,
    isGuestSession: Boolean = false,
    onLoginForCheckout: (() -> Unit)? = null,
    onProceedToCheckout: (() -> Unit)? = null,
    canProceedToCheckout: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val freeShippingProgress =
        remember(estimate, storeSettingsState) {
            resolveFreeShippingProgress(estimate, storeSettingsState)
        }

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .background(colorResource(R.color.black3))
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .testTag("cart_summary_bar"),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (estimate.hasPriceDifference) {
            SummaryAmountRow(
                label = stringResource(R.string.cart_summary_saved_subtotal),
                amountVnd = estimate.savedSubtotalVnd,
                valueColor = Color.White.copy(alpha = 0.85f),
                motionConfig = motionConfig,
            )
            estimate.liveSubtotalVnd?.let { liveSub ->
                SummaryAmountRow(
                    label = stringResource(R.string.cart_summary_live_subtotal),
                    amountVnd = liveSub,
                    valueColor = colorResource(R.color.orange),
                    motionConfig = motionConfig,
                )
            }
            Text(
                text = stringResource(R.string.cart_summary_price_mismatch_note),
                color = colorResource(R.color.orange),
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
            )
        } else {
            if (estimate.hasOverflow) {
                SummaryRow(
                    label = stringResource(R.string.cart_summary_subtotal, estimate.totalQuantity),
                    value = stringResource(R.string.cart_summary_total_unverified),
                )
            } else {
                SummaryAmountRow(
                    label = stringResource(R.string.cart_summary_subtotal, estimate.totalQuantity),
                    amountVnd = estimate.savedSubtotalVnd,
                    motionConfig = motionConfig,
                )
            }
        }

        val shippingValueText =
            when (estimate.shippingStatus) {
                CartShippingEstimateStatus.VERIFIED -> {
                    val fee = estimate.shippingFeeVnd ?: 0L
                    if (fee == 0L) {
                        stringResource(R.string.cart_summary_shipping_free)
                    } else {
                        VndFormatter.format(fee)
                    }
                }

                CartShippingEstimateStatus.EMPTY_CART -> VndFormatter.format(0L)

                CartShippingEstimateStatus.UNVERIFIED_STORE_SETTINGS_LOADING,
                CartShippingEstimateStatus.UNVERIFIED_STORE_SETTINGS_ERROR,
                CartShippingEstimateStatus.UNVERIFIED_STORE_SETTINGS_MISSING,
                CartShippingEstimateStatus.UNVERIFIED_MENU_OR_ITEMS,
                CartShippingEstimateStatus.OVERFLOW ->
                    stringResource(R.string.cart_summary_shipping_unverified)
            }
        val shippingColor =
            when {
                estimate.shippingStatus == CartShippingEstimateStatus.VERIFIED &&
                    estimate.isFreeShippingApplied -> colorResource(R.color.green)
                estimate.shippingStatus == CartShippingEstimateStatus.VERIFIED -> Color.White
                else -> colorResource(R.color.orange)
            }

        SummaryRow(
            label = stringResource(R.string.cart_summary_shipping_fee),
            value = shippingValueText,
            valueColor = shippingColor,
        )

        if (freeShippingProgress != null) {
            CartFreeShippingProgressBar(model = freeShippingProgress, motionConfig = motionConfig)
        }

        if (estimate.shippingStatus == CartShippingEstimateStatus.VERIFIED) {
            val remainingFree = estimate.amountToFreeShippingVnd ?: 0L
            if (remainingFree > 0L) {
                Text(
                    text =
                        stringResource(
                            R.string.cart_summary_free_shipping_hint,
                            VndFormatter.format(remainingFree),
                        ),
                    color = colorResource(R.color.orange),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            } else if (estimate.isFreeShippingApplied) {
                Text(
                    text = stringResource(R.string.cart_summary_free_shipping_achieved),
                    color = colorResource(R.color.green),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }

            val remainingMin = estimate.amountToMinimumOrderVnd ?: 0L
            val minOrder = estimate.minimumOrderVnd ?: 0L
            if (remainingMin > 0L && minOrder > 0L) {
                Text(
                    text =
                        stringResource(
                            R.string.cart_summary_min_order_hint,
                            VndFormatter.format(remainingMin),
                            VndFormatter.format(minOrder),
                        ),
                    color = colorResource(R.color.orange),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        } else {
            val reasonResId =
                when (estimate.shippingStatus) {
                    CartShippingEstimateStatus.OVERFLOW -> R.string.cart_summary_overflow_warning
                    CartShippingEstimateStatus.UNVERIFIED_MENU_OR_ITEMS ->
                        R.string.cart_summary_unverified_menu_note
                    CartShippingEstimateStatus.UNVERIFIED_STORE_SETTINGS_LOADING,
                    CartShippingEstimateStatus.UNVERIFIED_STORE_SETTINGS_ERROR,
                    CartShippingEstimateStatus.UNVERIFIED_STORE_SETTINGS_MISSING ->
                        R.string.cart_summary_unverified_settings_note
                    CartShippingEstimateStatus.EMPTY_CART,
                    CartShippingEstimateStatus.VERIFIED -> null
                }
            if (reasonResId != null) {
                Text(
                    text = stringResource(reasonResId),
                    color = colorResource(R.color.orange),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }

        HorizontalDivider(color = Color.White.copy(alpha = 0.14f))

        if (
            estimate.shippingStatus == CartShippingEstimateStatus.VERIFIED &&
                estimate.estimatedTotalVnd != null
        ) {
            SummaryAmountRow(
                label = stringResource(R.string.cart_summary_estimated_total),
                amountVnd = estimate.estimatedTotalVnd,
                labelBold = true,
                valueColor = Color.White,
                motionConfig = motionConfig,
                valueTag = "cart_summary_total_value",
            )
        } else {
            SummaryRow(
                label = stringResource(R.string.cart_summary_estimated_total),
                value = stringResource(R.string.cart_summary_total_unverified),
                labelBold = true,
                valueColor = colorResource(R.color.orange),
            )
        }

        Spacer(modifier = Modifier.height(2.dp))

        if (isGuestSession && onLoginForCheckout != null) {
            Button(
                onClick = onLoginForCheckout,
                shape = RoundedCornerShape(24.dp),
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = colorResource(R.color.green),
                        contentColor = Color.White,
                    ),
                modifier =
                    Modifier.fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("cart_login_to_checkout_button"),
            ) {
                Text(
                    text = stringResource(R.string.cart_action_login_to_checkout),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            Text(
                text = stringResource(R.string.cart_guest_checkout_note),
                color = Color.White.copy(alpha = 0.72f),
                fontSize = 11.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        } else if (!isGuestSession && onProceedToCheckout != null) {
            Button(
                onClick = onProceedToCheckout,
                enabled = canProceedToCheckout,
                shape = RoundedCornerShape(24.dp),
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = colorResource(R.color.green),
                        contentColor = Color.White,
                        disabledContainerColor = Color(0xFF555555),
                        disabledContentColor = Color.White.copy(alpha = 0.78f),
                    ),
                modifier =
                    Modifier.fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("cart_proceed_checkout_button"),
            ) {
                Text(
                    text = stringResource(R.string.cart_action_proceed_checkout),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        } else {
            Button(
                onClick = {},
                enabled = false,
                shape = RoundedCornerShape(24.dp),
                colors =
                    ButtonDefaults.buttonColors(
                        disabledContainerColor = Color(0xFF555555),
                        disabledContentColor = Color.White.copy(alpha = 0.78f),
                    ),
                modifier =
                    Modifier.fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("cart_checkout_disabled_button"),
            ) {
                Text(
                    text = stringResource(R.string.cart_action_checkout_disabled),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Text(
                text = stringResource(R.string.cart_checkout_disabled_note),
                color = Color.White.copy(alpha = 0.65f),
                fontSize = 11.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun CartFreeShippingProgressBar(
    model: FreeShippingProgressUiModel,
    motionConfig: FoodAppMotionConfig,
) {
    val greenColor = colorResource(R.color.green)
    val orangeColor = colorResource(R.color.orange)
    val trackColor = Color.White.copy(alpha = 0.14f)
    val animatedProgress =
        animateFloatAsState(
            targetValue = model.progress,
            animationSpec =
                motionConfig.tweenSpec(
                    durationMillis = FoodAppMotionDurations.CONTENT_TRANSITION_MS,
                    easing = FoodAppMotionEasings.Standard,
                ),
            label = "cart_free_shipping_progress",
        )
    val fillColor =
        animateColorAsState(
            targetValue = if (model.isAchieved) greenColor else orangeColor,
            animationSpec =
                motionConfig.tweenSpec(durationMillis = FoodAppMotionDurations.SELECTION_MS),
            label = "cart_free_shipping_color",
        )
    val progressCd =
        if (model.isAchieved) {
            stringResource(R.string.cart_free_shipping_achieved_cd)
        } else {
            stringResource(R.string.cart_free_shipping_progress_cd, model.percent)
        }

    Box(
        modifier =
            Modifier.fillMaxWidth()
                .height(8.dp)
                .semantics { contentDescription = progressCd }
                .testTag("cart_free_shipping_progress")
                .drawBehind {
                    val radius = CornerRadius(size.height / 2f, size.height / 2f)
                    drawRoundRect(color = trackColor, cornerRadius = radius)
                    val fraction = animatedProgress.value.coerceIn(0f, 1f)
                    if (fraction > 0f) {
                        drawRoundRect(
                            color = fillColor.value,
                            size = Size(width = size.width * fraction, height = size.height),
                            cornerRadius = radius,
                        )
                    }
                }
    )
}

@Composable
private fun SummaryAmountRow(
    label: String,
    amountVnd: Long,
    labelBold: Boolean = false,
    valueColor: Color = Color.White,
    motionConfig: FoodAppMotionConfig = LocalFoodAppMotion.current,
    valueTag: String? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = if (labelBold) Color.White else Color.White.copy(alpha = 0.8f),
            fontSize = if (labelBold) 15.sp else 13.sp,
            fontWeight = if (labelBold) FontWeight.Bold else FontWeight.Normal,
            modifier = Modifier.weight(1f).padding(end = 8.dp),
        )
        FoodAppAnimatedVndText(
            amountVnd = amountVnd,
            color = valueColor,
            fontSize = if (labelBold) 16.sp else 14.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            motionConfig = motionConfig,
            modifier = if (valueTag != null) Modifier.testTag(valueTag) else Modifier,
        )
    }
}

@Composable
private fun SummaryRow(
    label: String,
    value: String,
    labelBold: Boolean = false,
    valueColor: Color = Color.White,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = if (labelBold) Color.White else Color.White.copy(alpha = 0.8f),
            fontSize = if (labelBold) 15.sp else 13.sp,
            fontWeight = if (labelBold) FontWeight.Bold else FontWeight.Normal,
            modifier = Modifier.weight(1f).padding(end = 8.dp),
        )
        Text(
            text = value,
            color = valueColor,
            fontSize = if (labelBold) 16.sp else 14.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

@Composable
private fun GuestCartMergeBanner(
    mergeStatus: GuestCartMergeStatus,
    onRetryMerge: (acceptPriceChanges: Boolean) -> Unit,
    onDiscardGuest: (guestSessionId: String) -> Unit,
    onDismiss: () -> Unit,
) {
    when (mergeStatus) {
        GuestCartMergeStatus.None,
        GuestCartMergeStatus.Merging -> Unit

        is GuestCartMergeStatus.Merged -> {
            Column(
                modifier =
                    Modifier.fillMaxWidth()
                        .background(
                            colorResource(R.color.green).copy(alpha = 0.2f),
                            RoundedCornerShape(12.dp),
                        )
                        .padding(12.dp)
                        .testTag("cart_merge_success_banner"),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text =
                        stringResource(
                            R.string.cart_merge_success,
                            mergeStatus.mergedLineCount,
                            mergeStatus.mergedTotalQuantity,
                        ),
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) {
                    Text(
                        text = stringResource(R.string.cart_merge_action_dismiss),
                        color = colorResource(R.color.green),
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }

        is GuestCartMergeStatus.Conflict -> {
            val message =
                when (mergeStatus.reason) {
                    CartMergeConflictReason.PRICE_CONFLICT ->
                        stringResource(R.string.cart_merge_conflict_price)
                    CartMergeConflictReason.QUANTITY_LIMIT_EXCEEDED ->
                        stringResource(R.string.cart_merge_conflict_quantity)
                    CartMergeConflictReason.SESSION_CONFLICT,
                    CartMergeConflictReason.INVALID_DATA ->
                        stringResource(R.string.cart_merge_conflict_generic)
                }
            Column(
                modifier =
                    Modifier.fillMaxWidth()
                        .background(colorResource(R.color.orange), RoundedCornerShape(12.dp))
                        .padding(12.dp)
                        .testTag("cart_merge_conflict_banner"),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = message,
                    color = Color.Black,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (mergeStatus.reason == CartMergeConflictReason.PRICE_CONFLICT) {
                        Button(
                            onClick = { onRetryMerge(true) },
                            colors =
                                ButtonDefaults.buttonColors(
                                    containerColor = colorResource(R.color.green),
                                    contentColor = Color.White,
                                ),
                            modifier = Modifier.weight(1f).testTag("cart_merge_accept_price_button"),
                        ) {
                            Text(
                                text = stringResource(R.string.cart_merge_action_accept_price),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    } else if (
                        mergeStatus.reason == CartMergeConflictReason.QUANTITY_LIMIT_EXCEEDED
                    ) {
                        Button(
                            onClick = { onRetryMerge(false) },
                            colors =
                                ButtonDefaults.buttonColors(
                                    containerColor = colorResource(R.color.green),
                                    contentColor = Color.White,
                                ),
                            modifier = Modifier.weight(1f).testTag("cart_merge_retry_button"),
                        ) {
                            Text(
                                text = stringResource(R.string.cart_merge_action_retry),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                    if (mergeStatus.guestSessionId.isNotBlank()) {
                        OutlinedButton(
                            onClick = { onDiscardGuest(mergeStatus.guestSessionId) },
                            modifier = Modifier.weight(1f).testTag("cart_merge_discard_button"),
                        ) {
                            Text(
                                text = stringResource(R.string.cart_merge_action_discard_guest),
                                color = Color.Black,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        }

        is GuestCartMergeStatus.Failed -> {
            Column(
                modifier =
                    Modifier.fillMaxWidth()
                        .background(colorResource(R.color.orange), RoundedCornerShape(12.dp))
                        .padding(12.dp)
                        .testTag("cart_merge_failed_banner"),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.cart_merge_failed),
                    color = Color.Black,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = { onRetryMerge(false) },
                        colors =
                            ButtonDefaults.buttonColors(
                                containerColor = colorResource(R.color.green),
                                contentColor = Color.White,
                            ),
                        modifier = Modifier.weight(1f).testTag("cart_merge_retry_button"),
                    ) {
                        Text(
                            text = stringResource(R.string.cart_merge_action_retry),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    if (mergeStatus.guestSessionId.isNotBlank()) {
                        OutlinedButton(
                            onClick = { onDiscardGuest(mergeStatus.guestSessionId) },
                            modifier = Modifier.weight(1f).testTag("cart_merge_discard_button"),
                        ) {
                            Text(
                                text = stringResource(R.string.cart_merge_action_discard_guest),
                                color = Color.Black,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CartWarningBanner(text: String) {
    Text(
        text = text,
        color = Color.Black,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        modifier =
            Modifier.fillMaxWidth()
                .background(colorResource(R.color.orange), RoundedCornerShape(10.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp),
    )
}

@Composable
private fun CartActionNoticeBanner(text: String, onDismiss: () -> Unit) {
    Row(
        modifier =
            Modifier.fillMaxWidth()
                .background(colorResource(R.color.orange), RoundedCornerShape(10.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .testTag("cart_action_banner"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = text,
            color = Color.Black,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f).padding(end = 8.dp),
        )
        Text(
            text = "✕",
            color = Color.Black,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.clickable(role = Role.Button, onClick = onDismiss).padding(4.dp),
        )
    }
}

@Composable
private fun EditCartNoteDialog(
    foodName: String,
    draftNote: String,
    onDraftNoteChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colorResource(R.color.black3),
        titleContentColor = Color.White,
        textContentColor = Color.White,
        title = {
            Text(
                text = stringResource(R.string.cart_dialog_edit_note_title),
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = foodName,
                    color = Color.White.copy(alpha = 0.8f),
                    fontSize = 13.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                OutlinedTextField(
                    value = draftNote,
                    onValueChange = onDraftNoteChange,
                    maxLines = 3,
                    placeholder = {
                        Text(
                            text = stringResource(R.string.detail_note_placeholder),
                            color = Color.White.copy(alpha = 0.5f),
                            fontSize = 13.sp,
                        )
                    },
                    colors =
                        OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = colorResource(R.color.black2),
                            unfocusedContainerColor = colorResource(R.color.black2),
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White,
                            focusedBorderColor = colorResource(R.color.green),
                            unfocusedBorderColor = Color.White.copy(alpha = 0.3f),
                            cursorColor = colorResource(R.color.green),
                        ),
                    modifier = Modifier.fillMaxWidth().testTag("cart_edit_note_input"),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = colorResource(R.color.green),
                        contentColor = Color.White,
                    ),
                modifier = Modifier.testTag("cart_save_note_button"),
            ) {
                Text(text = stringResource(R.string.cart_dialog_save_note))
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
private fun ClearCartConfirmDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colorResource(R.color.black3),
        titleContentColor = Color.White,
        textContentColor = Color.White,
        title = {
            Text(
                text = stringResource(R.string.cart_dialog_clear_title),
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Text(
                text = stringResource(R.string.cart_dialog_clear_message),
                color = Color.White.copy(alpha = 0.85f),
                fontSize = 14.sp,
            )
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = colorResource(R.color.orange),
                        contentColor = Color.Black,
                    ),
                modifier = Modifier.testTag("cart_confirm_clear_button"),
            ) {
                Text(
                    text = stringResource(R.string.cart_dialog_confirm_clear),
                    fontWeight = FontWeight.Bold,
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("cart_cancel_clear_button"),
            ) {
                Text(text = stringResource(R.string.cart_dialog_cancel), color = Color.White)
            }
        },
    )
}

@Composable
private fun CartJournalRecoveryView(
    isInProgress: Boolean,
    @StringRes errorMessageResId: Int?,
    onRetry: () -> Unit,
    onRequestCreateNewCart: () -> Unit,
    onDismissError: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier =
            modifier
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 20.dp)
                .testTag("cart_journal_recovery_view"),
        verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            modifier =
                Modifier.fillMaxWidth()
                    .background(colorResource(R.color.black3), RoundedCornerShape(16.dp))
                    .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.cart_journal_error_title),
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = stringResource(R.string.cart_journal_error_message),
                color = Color.White.copy(alpha = 0.85f),
                fontSize = 14.sp,
                lineHeight = 20.sp,
            )

            if (errorMessageResId != null) {
                CartActionNoticeBanner(
                    text = stringResource(errorMessageResId),
                    onDismiss = onDismissError,
                )
            }

            if (isInProgress) {
                Row(
                    modifier = Modifier.fillMaxWidth().testTag("cart_journal_recovery_loading"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CircularProgressIndicator(
                        color = colorResource(R.color.green),
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = stringResource(R.string.cart_journal_action_processing),
                        color = Color.White.copy(alpha = 0.85f),
                        fontSize = 13.sp,
                    )
                }
            }

            Button(
                onClick = onRetry,
                enabled = !isInProgress,
                shape = RoundedCornerShape(24.dp),
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = colorResource(R.color.green),
                        contentColor = Color.White,
                    ),
                modifier =
                    Modifier.fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("cart_journal_retry_button"),
            ) {
                Text(
                    text = stringResource(R.string.cart_journal_action_retry),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                )
            }

            OutlinedButton(
                onClick = onRequestCreateNewCart,
                enabled = !isInProgress,
                shape = RoundedCornerShape(24.dp),
                border = BorderStroke(1.dp, colorResource(R.color.orange)),
                modifier =
                    Modifier.fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("cart_journal_create_new_button"),
            ) {
                Text(
                    text = stringResource(R.string.cart_journal_action_create_new),
                    color = colorResource(R.color.orange),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
private fun CartJournalRecoveryBanner(
    isInProgress: Boolean,
    @StringRes errorMessageResId: Int?,
    onRetry: () -> Unit,
    onRequestCreateNewCart: () -> Unit,
    onDismissError: () -> Unit,
) {
    Column(
        modifier =
            Modifier.fillMaxWidth()
                .background(colorResource(R.color.black3), RoundedCornerShape(12.dp))
                .padding(14.dp)
                .testTag("cart_journal_recovery_banner"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = stringResource(R.string.cart_journal_error_title),
            color = colorResource(R.color.orange),
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = stringResource(R.string.cart_journal_error_message),
            color = Color.White.copy(alpha = 0.85f),
            fontSize = 13.sp,
            lineHeight = 18.sp,
        )
        if (errorMessageResId != null) {
            CartActionNoticeBanner(
                text = stringResource(errorMessageResId),
                onDismiss = onDismissError,
            )
        }
        if (isInProgress) {
            Row(
                modifier = Modifier.fillMaxWidth().testTag("cart_journal_recovery_loading"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CircularProgressIndicator(
                    color = colorResource(R.color.green),
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = stringResource(R.string.cart_journal_action_processing),
                    color = Color.White.copy(alpha = 0.85f),
                    fontSize = 12.sp,
                )
            }
        }
        Button(
            onClick = onRetry,
            enabled = !isInProgress,
            shape = RoundedCornerShape(20.dp),
            colors =
                ButtonDefaults.buttonColors(
                    containerColor = colorResource(R.color.green),
                    contentColor = Color.White,
                ),
            modifier =
                Modifier.fillMaxWidth()
                    .defaultMinSize(minHeight = 44.dp)
                    .testTag("cart_journal_retry_button"),
        ) {
            Text(
                text = stringResource(R.string.cart_journal_action_retry),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        OutlinedButton(
            onClick = onRequestCreateNewCart,
            enabled = !isInProgress,
            shape = RoundedCornerShape(20.dp),
            border = BorderStroke(1.dp, colorResource(R.color.orange)),
            modifier =
                Modifier.fillMaxWidth()
                    .defaultMinSize(minHeight = 44.dp)
                    .testTag("cart_journal_create_new_button"),
        ) {
            Text(
                text = stringResource(R.string.cart_journal_action_create_new),
                color = colorResource(R.color.orange),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun ResetCorruptedCartConfirmDialog(
    isInProgress: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colorResource(R.color.black3),
        titleContentColor = Color.White,
        textContentColor = Color.White,
        modifier = Modifier.testTag("cart_journal_reset_dialog"),
        title = {
            Text(
                text = stringResource(R.string.cart_journal_reset_dialog_title),
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    text = stringResource(R.string.cart_journal_reset_dialog_message),
                    color = Color.White.copy(alpha = 0.85f),
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = !isInProgress,
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = colorResource(R.color.orange),
                        contentColor = Color.Black,
                    ),
                modifier = Modifier.testTag("cart_journal_reset_confirm_button"),
            ) {
                Text(
                    text = stringResource(R.string.cart_journal_reset_dialog_confirm),
                    fontWeight = FontWeight.Bold,
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isInProgress,
                modifier = Modifier.testTag("cart_journal_reset_cancel_button"),
            ) {
                Text(text = stringResource(R.string.cart_dialog_cancel), color = Color.White)
            }
        },
    )
}

@Composable
private fun resolveCartActionMessage(message: CartActionMessage?): String? =
    when (message) {
        null -> null
        is CartActionMessage.Resource -> stringResource(message.messageResId)
        is CartActionMessage.QuantityLimitExceeded ->
            stringResource(
                R.string.cart_error_quantity_limit,
                message.maxQuantity,
                message.currentQuantity,
                message.requestedQuantity,
            )

        is CartActionMessage.PriceUpdated ->
            stringResource(R.string.cart_price_updated_message, message.foodName)

        is CartActionMessage.PriceChangedAgain ->
            stringResource(
                R.string.cart_price_changed_again_message,
                message.foodName,
                VndFormatter.format(message.newPriceVnd),
            )

        is CartActionMessage.UndoRestored ->
            stringResource(R.string.cart_undo_restored_message, message.foodName)

        is CartActionMessage.UndoPriceChanged ->
            stringResource(
                R.string.cart_undo_price_changed,
                message.foodName,
                VndFormatter.format(message.newPriceVnd),
            )
    }

@Preview(showBackground = true)
@Composable
private fun CartScreenPreview() {
    FoodAppTheme {
        val sampleFood =
            Food(
                id = "food_001",
                categoryId = "cat_001",
                name = "Pizza phô mai Margherita",
                description = "Pizza phô mai mozzarella kéo sợi.",
                priceVnd = 89_000L,
                imagePath = "file:///android_asset/food/margherita.jpg",
                rating = 4.5,
                preparationTimeMinutes = 15,
                calories = 550,
                isActive = true,
                isAvailable = true,
                isFeatured = true,
                createdAt = 1_794_704_400_000L,
                updatedAt = 1_797_159_600_000L,
            )
        CartScreen(
            uiState =
                CartScreenUiState(
                    contentState =
                        CartContentState.Content(
                            activeOwner = CartOwner.Guest("preview"),
                            items =
                                listOf(
                                    CartLineUiModel(
                                        cartItemId = 1L,
                                        foodId = "food_001",
                                        foodName = "Pizza phô mai Margherita",
                                        imagePath = "file:///android_asset/food/margherita.jpg",
                                        storedUnitPriceVnd = 89_000L,
                                        quantity = 2,
                                        note = "Ít phô mai",
                                        savedLineTotalVnd = 178_000L,
                                        liveLineTotalVnd = null,
                                        availability = CartLineAvailability.Available(sampleFood),
                                        isBusy = false,
                                    )
                                ),
                            estimate =
                                CartEstimateSummary(
                                    lineCount = 1,
                                    totalQuantity = 2,
                                    savedSubtotalVnd = 178_000L,
                                    liveSubtotalVnd = 178_000L,
                                    hasPriceDifference = false,
                                    shippingStatus = CartShippingEstimateStatus.VERIFIED,
                                    shippingFeeVnd = 0L,
                                    estimatedTotalVnd = 178_000L,
                                    freeShippingThresholdVnd = 150_000L,
                                    amountToFreeShippingVnd = 0L,
                                    minimumOrderVnd = 30_000L,
                                    amountToMinimumOrderVnd = 0L,
                                    isFreeShippingApplied = true,
                                    hasOverflow = false,
                                ),
                        ),
                    totalBadgeQuantity = 2,
                    menuSyncState = MenuSyncState.Verified(1L),
                    storeSettingsState =
                        StoreSettingsUiState.Success(
                            StoreSettings(
                                storeName = "Love Food Kitchen",
                                address = "125 Nguyễn Thị Minh Khai",
                                phone = "0901234567",
                                isAcceptingOrders = true,
                                openingTime = "08:00",
                                closingTime = "22:00",
                                timezone = "Asia/Ho_Chi_Minh",
                                shippingFeeVnd = 15_000L,
                                freeShippingThresholdVnd = 150_000L,
                                minimumOrderVnd = 30_000L,
                                estimatedPreparationMinutes = 20,
                                updatedAt = 1_797_210_000_000L,
                            )
                        ),
                ),
            onBackClick = {},
            onBackToMenu = {},
            onIncrementQuantity = {},
            onDecrementQuantity = {},
            onRemoveItem = {},
            onEditNoteClick = {},
            onDraftNoteChange = {},
            onSaveNote = {},
            onConfirmUpdatePrice = {},
            onRequestClearAll = {},
            onConfirmClearAll = {},
            onDismissDialog = {},
            onDismissMessage = {},
            onRetryCartRead = {},
            onRetryMenuSync = {},
            onRetryStoreSettings = {},
        )
    }
}
