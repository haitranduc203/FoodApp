package com.example.foodapp.feature.fooddetail

import androidx.activity.compose.BackHandler
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.foodapp.R
import com.example.foodapp.core.ui.StoreSettingsUiState
import com.example.foodapp.core.ui.UiState
import com.example.foodapp.core.ui.VndFormatter
import com.example.foodapp.core.ui.components.ErrorStateView
import com.example.foodapp.core.ui.components.FoodAppAnimatedSnackbarHost
import com.example.foodapp.core.ui.components.FoodAppAnimatedVndText
import com.example.foodapp.core.ui.components.FoodAsyncImage
import com.example.foodapp.core.ui.components.LoadingStateView
import com.example.foodapp.core.ui.components.MenuSyncBanner
import com.example.foodapp.core.ui.components.StoreSettingsErrorBanner
import com.example.foodapp.core.ui.components.StoreSettingsLoadingBanner
import com.example.foodapp.core.ui.motion.FoodAppMotionConfig
import com.example.foodapp.core.ui.motion.FoodAppMotionDurations
import com.example.foodapp.core.ui.motion.FoodAppMotionEasings
import com.example.foodapp.core.ui.motion.FoodSharedImageOrigin
import com.example.foodapp.core.ui.motion.LocalFoodAppMotion
import com.example.foodapp.core.ui.motion.LocalNavAnimatedVisibilityScope
import com.example.foodapp.core.ui.motion.LocalSharedTransitionScope
import com.example.foodapp.core.ui.motion.OneShotMotionDecision
import com.example.foodapp.core.ui.motion.rememberOneShotMotionState
import com.example.foodapp.core.ui.theme.FoodAppTheme
import com.example.foodapp.domain.model.Food
import com.example.foodapp.domain.model.MenuSyncState
import com.example.foodapp.domain.model.StoreSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Composable
fun FoodDetailRoute(
    onBackClick: () -> Unit,
    onOpenDetail: (foodId: String) -> Unit,
    onOpenCart: () -> Unit = {},
    onFavoriteClick: (() -> Unit)? = null,
    onRequireLoginForFavorite: () -> Unit = {},
    sharedImageOrigin: String = FoodSharedImageOrigin.DEFAULT,
    viewModel: FoodDetailViewModel = hiltViewModel(),
) {
    val foodDetailState by viewModel.foodDetailState.collectAsStateWithLifecycle()
    val storeSettingsState by viewModel.storeSettingsState.collectAsStateWithLifecycle()
    val menuSyncState by viewModel.menuSyncState.collectAsStateWithLifecycle()
    val recommendedFoodsState by viewModel.recommendedFoodsState.collectAsStateWithLifecycle()
    val quantity by viewModel.quantity.collectAsStateWithLifecycle()
    val note by viewModel.note.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)
    val cartBadgeCount by viewModel.cartBadgeCount.collectAsStateWithLifecycle()
    val isFavorite by viewModel.isFavorite.collectAsStateWithLifecycle()
    val isFavoriteBusy by viewModel.isFavoriteBusy.collectAsStateWithLifecycle()
    val isVerifyingAddToCart by viewModel.isVerifyingAddToCart.collectAsStateWithLifecycle()
    val addToCartNotice by viewModel.addToCartNotice.collectAsStateWithLifecycle()
    val isCartSessionError by viewModel.isCartSessionError.collectAsStateWithLifecycle()
    val isDraftSessionReady by viewModel.isDraftSessionReady.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current
    val focusManager = LocalFocusManager.current
    var latestAddedToCartEvent by remember { mutableStateOf<FoodDetailEvent.AddedToCart?>(null) }

    LaunchedEffect(viewModel, resources) {
        var activeSnackbarJob: Job? = null
        viewModel.events.collect { event ->
            when (event) {
                is FoodDetailEvent.AddedToCart -> {
                    latestAddedToCartEvent = event
                    activeSnackbarJob?.cancel()
                    snackbarHostState.currentSnackbarData?.dismiss()
                    activeSnackbarJob = launch {
                        val result =
                            snackbarHostState.showSnackbar(
                                message =
                                    resources.getString(
                                        R.string.detail_added_snackbar,
                                        event.quantity,
                                        event.foodName,
                                    ),
                                actionLabel = resources.getString(R.string.action_view_cart),
                                withDismissAction = true,
                                duration = SnackbarDuration.Short,
                            )
                        if (result == SnackbarResult.ActionPerformed) {
                            onOpenCart()
                        }
                    }
                }
                FoodDetailEvent.RequireLoginForFavorite -> {
                    onRequireLoginForFavorite()
                }
                is FoodDetailEvent.NoticeMessage -> {
                    activeSnackbarJob?.cancel()
                    snackbarHostState.currentSnackbarData?.dismiss()
                    activeSnackbarJob = launch {
                        snackbarHostState.showSnackbar(
                            message = resources.getString(event.messageResId),
                            duration = SnackbarDuration.Short,
                        )
                    }
                }
            }
        }
    }

    BackHandler(enabled = true) { onBackClick() }

    FoodDetailScreen(
        foodDetailState = foodDetailState,
        storeSettingsState = storeSettingsState,
        quantity = quantity,
        note = note,
        cartBadgeCount = cartBadgeCount,
        isFavorite = isFavorite,
        isFavoriteBusy = isFavoriteBusy,
        recommendedFoodsState = recommendedFoodsState,
        onBackClick = onBackClick,
        onOpenCart = onOpenCart,
        onFavoriteClick = onFavoriteClick ?: viewModel::toggleFavorite,
        onIncrement = viewModel::incrementQuantity,
        onDecrement = viewModel::decrementQuantity,
        onNoteChange = viewModel::updateNote,
        onAddToCartClick = {
            focusManager.clearFocus()
            viewModel.requestAddToCart()
        },
        onOpenDetail = onOpenDetail,
        onRetryDetail = viewModel::retryFoodDetail,
        onRetryRecommended = viewModel::retryRecommendedFoods,
        onRetryStoreSettings = viewModel::retryStoreSettings,
        menuSyncState = menuSyncState,
        isVerifyingAddToCart = isVerifyingAddToCart,
        addToCartNotice = addToCartNotice,
        isCartSessionError = isCartSessionError,
        isDraftSessionReady = isDraftSessionReady,
        onRetryMenuSync = viewModel::retryMenuSync,
        onRetryCartSession = viewModel::retryCartSession,
        snackbarHostState = snackbarHostState,
        addedToCartEvent = latestAddedToCartEvent,
        sharedImageOrigin = sharedImageOrigin,
    )
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun FoodDetailScreen(
    foodDetailState: FoodDetailUiState,
    storeSettingsState: StoreSettingsUiState,
    quantity: Int,
    recommendedFoodsState: UiState<List<Food>>,
    onBackClick: () -> Unit,
    onIncrement: () -> Unit,
    onDecrement: () -> Unit,
    onAddToCartClick: () -> Unit,
    onOpenDetail: (foodId: String) -> Unit,
    onRetryDetail: () -> Unit,
    onRetryRecommended: () -> Unit,
    onRetryStoreSettings: () -> Unit,
    note: String = "",
    cartBadgeCount: Int = 0,
    isFavorite: Boolean = false,
    isFavoriteBusy: Boolean = false,
    onOpenCart: () -> Unit = {},
    onFavoriteClick: () -> Unit = {},
    onNoteChange: (String) -> Unit = {},
    menuSyncState: MenuSyncState = MenuSyncState.Verified(0L),
    isVerifyingAddToCart: Boolean = false,
    addToCartNotice: AddToCartNotice? = null,
    isCartSessionError: Boolean = false,
    isDraftSessionReady: Boolean = true,
    onRetryMenuSync: () -> Unit = {},
    onRetryCartSession: () -> Unit = {},
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    addedToCartEvent: FoodDetailEvent.AddedToCart? = null,
    sharedImageOrigin: String = FoodSharedImageOrigin.DEFAULT,
) {
    when (foodDetailState) {
        is FoodDetailUiState.Loading -> {
            FoodDetailStatusScaffold(onBackClick = onBackClick) {
                LoadingStateView(modifier = Modifier.fillMaxSize())
            }
        }

        is FoodDetailUiState.Error -> {
            FoodDetailStatusScaffold(onBackClick = onBackClick) {
                ErrorStateView(
                    message = stringResource(foodDetailState.messageResId),
                    onRetry = onRetryDetail,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        is FoodDetailUiState.Unavailable -> {
            FoodDetailStatusScaffold(onBackClick = onBackClick) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = stringResource(R.string.detail_food_unavailable),
                        color = colorResource(R.color.white),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Button(
                        onClick = onBackClick,
                        shape = RoundedCornerShape(24.dp),
                        colors =
                            ButtonDefaults.buttonColors(
                                containerColor = colorResource(R.color.green),
                                contentColor = colorResource(R.color.white),
                            ),
                    ) {
                        Text(
                            text = stringResource(R.string.action_back),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }

        is FoodDetailUiState.Success -> {
            val item = foodDetailState.food
            val motionConfig = LocalFoodAppMotion.current
            val sharedTransitionScope = LocalSharedTransitionScope.current
            val animatedVisibilityScope = LocalNavAnimatedVisibilityScope.current
            val scrollState = rememberScrollState()
            val flyEventKey =
                addedToCartEvent
                    ?.takeIf { it.eventId > 0L && (it.foodId.isBlank() || it.foodId == item.id) }
                    ?.let { "fly_${item.id}_${it.eventId}" }
            val flyHandle =
                rememberOneShotMotionState(eventKey = flyEventKey, motionConfig = motionConfig)
            val boundsHolder = remember(item.id) { DetailFlyBoundsHolder() }
            var activeFlySpec by remember(item.id) { mutableStateOf<FlyToCartSpec?>(null) }

            LaunchedEffect(flyEventKey, flyHandle.decision, motionConfig.isMotionEnabled) {
                val event = addedToCartEvent ?: return@LaunchedEffect
                val eventKey = flyEventKey ?: return@LaunchedEffect
                if (flyHandle.decision != OneShotMotionDecision.PLAY_ONCE) {
                    if (activeFlySpec?.eventKey == eventKey) {
                        activeFlySpec = null
                    }
                    return@LaunchedEffect
                }
                if (activeFlySpec?.eventKey == eventKey) return@LaunchedEffect

                val targetRect = boundsHolder.cartBounds
                val rootRect = boundsHolder.rootBounds
                val targetVisible =
                    boundsHolder.isCartTargetVisible &&
                        targetRect != null &&
                        rootRect != null &&
                        targetRect.width > 0f &&
                        targetRect.height > 0f &&
                        targetRect.bottom > rootRect.top &&
                        targetRect.top < rootRect.bottom
                val sourceRect = boundsHolder.heroBounds ?: boundsHolder.footerBounds
                if (!targetVisible || sourceRect == null) {
                    flyHandle.markCompleted()
                    return@LaunchedEffect
                }
                val nonNullRoot = rootRect ?: return@LaunchedEffect
                val startOffset =
                    Offset(
                        x = sourceRect.center.x - nonNullRoot.left,
                        y =
                            (sourceRect.center.y - nonNullRoot.top).coerceIn(
                                0f,
                                nonNullRoot.height.coerceAtLeast(1f),
                            ),
                    )
                val endOffset =
                    Offset(
                        x = targetRect!!.center.x - nonNullRoot.left,
                        y = targetRect.center.y - nonNullRoot.top,
                    )
                activeFlySpec =
                    FlyToCartSpec(
                        eventKey = eventKey,
                        imagePath = event.imagePath.ifBlank { item.imagePath },
                        start = startOffset,
                        end = endOffset,
                        onMarkCompleted = flyHandle.markCompleted,
                    )
            }

            val totalPriceVnd = VndFormatter.calculateLineTotal(item.priceVnd, quantity)
            val canEditDraft = item.canBeOrdered && isDraftSessionReady && !isVerifyingAddToCart
            val canOrderNow =
                item.canBeOrdered &&
                    menuSyncState is MenuSyncState.Verified &&
                    isDraftSessionReady &&
                    !isVerifyingAddToCart
            val footerLabelResId =
                when {
                    !item.canBeOrdered -> R.string.action_out_of_stock
                    isVerifyingAddToCart -> R.string.action_verifying_food
                    menuSyncState is MenuSyncState.Syncing -> R.string.action_syncing_menu
                    menuSyncState is MenuSyncState.Unverified ->
                        R.string.action_cannot_add_unverified

                    else -> R.string.action_add_to_cart
                }

            Box(
                modifier =
                    Modifier.fillMaxSize().onPlaced { coords ->
                        if (coords.isAttached) {
                            boundsHolder.rootBounds = coords.boundsInRoot()
                        }
                    }
            ) {
                Scaffold(
                    containerColor = colorResource(R.color.black2),
                    contentWindowInsets =
                        WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal),
                    snackbarHost = {
                        FoodAppAnimatedSnackbarHost(
                            hostState = snackbarHostState,
                            motionConfig = motionConfig,
                        )
                    },
                    bottomBar = {
                        FooterSection(
                            onAddToCartClick = onAddToCartClick,
                            totalPriceVnd = totalPriceVnd,
                            enabled = canOrderNow,
                            actionLabel = stringResource(footerLabelResId),
                            motionConfig = motionConfig,
                            onActionBoundsPlaced = { rect -> boundsHolder.footerBounds = rect },
                            modifier = Modifier.navigationBarsPadding().imePadding(),
                        )
                    },
                ) { innerPadding ->
                    Column(
                        modifier =
                            Modifier.fillMaxSize()
                                .background(colorResource(R.color.black2))
                                .padding(innerPadding)
                                .verticalScroll(scrollState)
                                .padding(bottom = 16.dp)
                    ) {
                        HeaderSection(
                            item = item,
                            onBackClick = onBackClick,
                            cartBadgeCount = cartBadgeCount,
                            onOpenCart = onOpenCart,
                            isFavorite = isFavorite,
                            isFavoriteBusy = isFavoriteBusy,
                            onFavoriteClick = onFavoriteClick,
                            scrollOffsetProvider = { scrollState.value },
                            motionConfig = motionConfig,
                            sharedTransitionScope = sharedTransitionScope,
                            animatedVisibilityScope = animatedVisibilityScope,
                            sharedImageOrigin = sharedImageOrigin,
                            onHeroBoundsPlaced = { rect -> boundsHolder.heroBounds = rect },
                            onCartBoundsPlaced = { rect, visible ->
                                boundsHolder.cartBounds = rect
                                boundsHolder.isCartTargetVisible = visible
                            },
                        )

                        TitleNumberRow(
                            item = item,
                            quantity = quantity,
                            enabled = canEditDraft,
                            motionConfig = motionConfig,
                            onIncrement = onIncrement,
                            onDecrement = onDecrement,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            FoodAppAnimatedVndText(
                                amountVnd = item.priceVnd,
                                fontSize = 22.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                motionConfig = motionConfig,
                                modifier = Modifier.testTag("detail_unit_price"),
                            )
                            if (!item.isAvailable) {
                                Text(
                                    text = stringResource(R.string.label_out_of_stock),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.Black,
                                    modifier =
                                        Modifier.background(
                                                color = colorResource(R.color.orange),
                                                shape = RoundedCornerShape(50.dp),
                                            )
                                            .padding(horizontal = 10.dp, vertical = 4.dp),
                                )
                            }
                        }

                        if (menuSyncState !is MenuSyncState.Verified) {
                            MenuSyncBanner(
                                menuSyncState = menuSyncState,
                                onRetry = onRetryMenuSync,
                                modifier = Modifier.padding(top = 12.dp, start = 16.dp, end = 16.dp),
                            )
                        }

                        if (isCartSessionError) {
                            CartSessionErrorBanner(
                                onRetry = onRetryCartSession,
                                modifier = Modifier.padding(top = 12.dp, start = 16.dp, end = 16.dp),
                            )
                        }

                        val noticeMessage = resolveAddToCartNoticeText(addToCartNotice)
                        if (noticeMessage != null) {
                            NoticeBanner(
                                text = noticeMessage,
                                modifier = Modifier.padding(top = 12.dp, start = 16.dp, end = 16.dp),
                            )
                        }

                        if (!item.isAvailable) {
                            NoticeBanner(
                                text = stringResource(R.string.detail_out_of_stock_notice),
                                modifier = Modifier.padding(top = 12.dp, start = 16.dp, end = 16.dp),
                            )
                        }

                        when (storeSettingsState) {
                            is StoreSettingsUiState.Success -> {
                                if (
                                    item.isAvailable &&
                                        !storeSettingsState.settings.isAcceptingOrders
                                ) {
                                    NoticeBanner(
                                        text = stringResource(R.string.detail_store_paused_notice),
                                        modifier =
                                            Modifier.padding(
                                                top = 12.dp,
                                                start = 16.dp,
                                                end = 16.dp,
                                            ),
                                    )
                                }
                            }

                            is StoreSettingsUiState.Error -> {
                                StoreSettingsErrorBanner(
                                    messageResId = storeSettingsState.messageResId,
                                    lastKnownAcceptingOrders =
                                        storeSettingsState.lastKnownAcceptingOrders,
                                    onRetry = onRetryStoreSettings,
                                    modifier =
                                        Modifier.padding(top = 12.dp, start = 16.dp, end = 16.dp),
                                )
                            }

                            is StoreSettingsUiState.Loading -> {
                                StoreSettingsLoadingBanner(
                                    modifier =
                                        Modifier.padding(top = 12.dp, start = 16.dp, end = 16.dp)
                                )
                            }

                            is StoreSettingsUiState.Empty -> Unit
                        }

                        RowDetail(item)

                        NoteInputSection(
                            note = note,
                            enabled = canEditDraft,
                            onNoteChange = onNoteChange,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )

                        DescriptionSection(
                            description = item.description,
                            storeSettingsState = storeSettingsState,
                        )
                        RecommendedList(
                            recommendedFoodsState = recommendedFoodsState,
                            onItemClick = onOpenDetail,
                            onRetry = onRetryRecommended,
                        )
                    }
                }

                val currentFly = activeFlySpec
                if (currentFly != null && motionConfig.isMotionEnabled) {
                    FlyToCartOverlay(
                        spec = currentFly,
                        motionConfig = motionConfig,
                        onFinished = { finishedSpec ->
                            finishedSpec.onMarkCompleted()
                            if (activeFlySpec?.eventKey == finishedSpec.eventKey) {
                                activeFlySpec = null
                            }
                        },
                    )
                }
            }
        }
    }
}

private class DetailFlyBoundsHolder {
    var rootBounds: Rect? = null
    var heroBounds: Rect? = null
    var footerBounds: Rect? = null
    var cartBounds: Rect? = null
    var isCartTargetVisible: Boolean = false
}

private data class FlyToCartSpec(
    val eventKey: String,
    val imagePath: String,
    val start: Offset,
    val end: Offset,
    val onMarkCompleted: () -> Unit,
)

@Composable
private fun FlyToCartOverlay(
    spec: FlyToCartSpec,
    motionConfig: FoodAppMotionConfig,
    onFinished: (FlyToCartSpec) -> Unit,
) {
    val progress = remember(spec.eventKey) { Animatable(0f) }
    val tokenSizePx = with(LocalDensity.current) { 44.dp.toPx() }
    val greenColor = colorResource(R.color.green)

    LaunchedEffect(spec.eventKey, motionConfig.isMotionEnabled) {
        try {
            if (motionConfig.isMotionEnabled) {
                progress.animateTo(
                    targetValue = 1f,
                    animationSpec =
                        motionConfig.tweenSpec(
                            durationMillis = FoodAppMotionDurations.FLY_TO_CART_MS,
                            easing = FoodAppMotionEasings.Standard,
                        ),
                )
            }
        } finally {
            onFinished(spec)
        }
    }

    val controlPoint =
        remember(spec.start, spec.end) {
            Offset(
                x = (spec.start.x + spec.end.x) * 0.5f,
                y = minOf(spec.start.y, spec.end.y) - 160f,
            )
        }

    Box(
        modifier =
            Modifier.size(44.dp)
                .graphicsLayer {
                    val t = progress.value.coerceIn(0f, 1f)
                    val inv = 1f - t
                    val x =
                        inv * inv * spec.start.x +
                            2f * inv * t * controlPoint.x +
                            t * t * spec.end.x
                    val y =
                        inv * inv * spec.start.y +
                            2f * inv * t * controlPoint.y +
                            t * t * spec.end.y
                    translationX = x - tokenSizePx / 2f
                    translationY = y - tokenSizePx / 2f
                    val s = 1f - 0.65f * t
                    scaleX = s
                    scaleY = s
                    alpha = if (t < 0.8f) 1f else ((1f - t) / 0.2f).coerceIn(0f, 1f)
                }
                .clip(CircleShape)
                .border(width = 2.dp, color = greenColor, shape = CircleShape)
                .testTag("detail_fly_to_cart_token")
    ) {
        FoodAsyncImage(
            imagePath = spec.imagePath,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun resolveAddToCartNoticeText(notice: AddToCartNotice?): String? =
    when (notice) {
        null -> null
        is AddToCartNotice.Resource -> stringResource(notice.messageResId)
        is AddToCartNotice.LivePriceChanged ->
            stringResource(
                R.string.detail_cart_live_price_changed,
                VndFormatter.format(notice.oldPriceVnd),
                VndFormatter.format(notice.newPriceVnd),
            )

        is AddToCartNotice.CartLinePriceConflict ->
            stringResource(
                R.string.detail_cart_price_changed_confirm,
                VndFormatter.format(notice.storedPriceVnd),
                VndFormatter.format(notice.newPriceVnd),
            )

        is AddToCartNotice.QuantityLimitExceeded ->
            stringResource(
                R.string.detail_cart_quantity_limit_exceeded,
                notice.maxQuantity,
                notice.currentQuantity,
                notice.requestedQuantity,
            )
    }

@Composable
private fun NoteInputSection(
    note: String,
    enabled: Boolean,
    onNoteChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = stringResource(R.string.detail_note_label),
            color = Color.White,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
        )
        OutlinedTextField(
            value = note,
            onValueChange = onNoteChange,
            enabled = enabled,
            maxLines = 3,
            placeholder = {
                Text(
                    text = stringResource(R.string.detail_note_placeholder),
                    color = Color.White.copy(alpha = 0.55f),
                    fontSize = 13.sp,
                )
            },
            shape = RoundedCornerShape(12.dp),
            colors =
                OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = colorResource(R.color.black3),
                    unfocusedContainerColor = colorResource(R.color.black3),
                    disabledContainerColor = colorResource(R.color.black3).copy(alpha = 0.6f),
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White,
                    disabledTextColor = Color.White.copy(alpha = 0.5f),
                    focusedBorderColor = colorResource(R.color.green),
                    unfocusedBorderColor = Color.White.copy(alpha = 0.25f),
                    cursorColor = colorResource(R.color.green),
                ),
            modifier = Modifier.fillMaxWidth().testTag("detail_note_input"),
        )
    }
}

@Composable
private fun FoodDetailStatusScaffold(onBackClick: () -> Unit, content: @Composable () -> Unit) {
    Box(modifier = Modifier.fillMaxSize().background(colorResource(R.color.black2))) {
        content()
        Image(
            painter = painterResource(R.drawable.back),
            contentDescription = stringResource(R.string.cd_back),
            modifier = Modifier.padding(start = 16.dp, top = 48.dp).clickable { onBackClick() },
        )
    }
}

@Composable
private fun NoticeBanner(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        color = Color.Black,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        modifier =
            modifier
                .fillMaxWidth()
                .background(colorResource(R.color.orange), RoundedCornerShape(10.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp),
    )
}

@Composable
private fun CartSessionErrorBanner(onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .background(colorResource(R.color.orange), RoundedCornerShape(10.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(R.string.cart_error_read_db),
            color = Color.Black,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        Button(
            onClick = onRetry,
            shape = RoundedCornerShape(20.dp),
            colors =
                ButtonDefaults.buttonColors(
                    containerColor = colorResource(R.color.black2),
                    contentColor = Color.White,
                ),
            modifier = Modifier.testTag("detail_retry_cart_session"),
        ) {
            Text(
                text = stringResource(R.string.action_retry),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun FoodDetailScreenPreview() {
    FoodAppTheme {
        val sampleFood =
            Food(
                id = "food_001",
                categoryId = "cat_001",
                name = "Pizza phô mai Margherita",
                description =
                    "Đế bánh mỏng giòn phủ sốt cà chua tươi, phô mai mozzarella và lá húng quế.",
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
        FoodDetailScreen(
            foodDetailState = FoodDetailUiState.Success(food = sampleFood),
            storeSettingsState =
                StoreSettingsUiState.Success(
                    StoreSettings(
                        storeName = "Love Food Kitchen",
                        address = "125 Nguyễn Thị Minh Khai, Quận 1",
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
            quantity = 2,
            note = "Ít phô mai",
            cartBadgeCount = 3,
            recommendedFoodsState = UiState.Success(listOf(sampleFood.copy(id = "food_002"))),
            onBackClick = {},
            onIncrement = {},
            onDecrement = {},
            onAddToCartClick = {},
            onOpenDetail = {},
            onRetryDetail = {},
            onRetryRecommended = {},
            onRetryStoreSettings = {},
        )
    }
}
