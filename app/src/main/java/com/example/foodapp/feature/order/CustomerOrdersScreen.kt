package com.example.foodapp.feature.order

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.foodapp.R
import com.example.foodapp.core.ui.components.EmptyStateView
import com.example.foodapp.core.ui.components.ErrorStateView
import com.example.foodapp.core.ui.components.FoodAppAnimatedSnackbarHost
import com.example.foodapp.core.ui.components.FoodAppScreenHeader
import com.example.foodapp.core.ui.components.LoadingStateView
import com.example.foodapp.core.ui.motion.FoodAppMotionDurations
import com.example.foodapp.core.ui.motion.FoodAppMotionEasings
import com.example.foodapp.core.ui.motion.FoodAppMotionSprings
import com.example.foodapp.core.ui.motion.LocalFoodAppMotion
import com.example.foodapp.core.ui.motion.MotionSessionKey
import com.example.foodapp.domain.model.Order

@Composable
fun CustomerOrdersRoute(
    onBackClick: () -> Unit,
    onOpenOrderDetail: (String) -> Unit,
    onNavigateToCart: () -> Unit = {},
    sessionKey: MotionSessionKey = MotionSessionKey(ownerKey = "customer", sessionGeneration = 0L),
    viewModel: CustomerOrdersViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val reorderUiState by viewModel.reorderUiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current

    LaunchedEffect(viewModel, resources) {
        viewModel.events.collect { event ->
            when (event) {
                is CustomerOrdersEvent.NavigateToCart -> {
                    onNavigateToCart()
                }
                is CustomerOrdersEvent.ShowMessage -> {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(
                        message = resources.getString(event.messageResId),
                        duration = SnackbarDuration.Short,
                    )
                }
            }
        }
    }

    CustomerOrdersScreen(
        uiState = uiState,
        reorderUiState = reorderUiState,
        snackbarHostState = snackbarHostState,
        sessionKey = sessionKey,
        onBackClick = onBackClick,
        onSelectFilter = viewModel::selectFilter,
        onRetry = viewModel::retry,
        onOpenOrderDetail = onOpenOrderDetail,
        onReorderOrder = viewModel::requestReorder,
        onConfirmReorder = viewModel::confirmReorder,
        onDismissReorder = viewModel::dismissReorderDialog,
    )
}

@Composable
fun CustomerOrdersScreen(
    uiState: CustomerOrdersUiState,
    onBackClick: () -> Unit,
    onSelectFilter: (CustomerOrderFilter) -> Unit,
    onRetry: () -> Unit,
    onOpenOrderDetail: (String) -> Unit,
    reorderUiState: ReorderUiState = ReorderUiState.Idle,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    sessionKey: MotionSessionKey = MotionSessionKey(ownerKey = "customer", sessionGeneration = 0L),
    onReorderOrder: ((Order) -> Unit)? = null,
    onConfirmReorder: () -> Unit = {},
    onDismissReorder: () -> Unit = {},
) {
    val motionConfig = LocalFoodAppMotion.current
    val shouldAnimateWithinSession = motionConfig.isMotionEnabled

    Scaffold(
        containerColor = colorResource(R.color.black2),
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal),
        snackbarHost = {
            FoodAppAnimatedSnackbarHost(hostState = snackbarHostState, motionConfig = motionConfig)
        },
        topBar = {
            FoodAppScreenHeader(
                title = stringResource(R.string.orders_title),
                onBackClick = onBackClick,
            )
        },
    ) { innerPadding ->
        when (uiState) {
            CustomerOrdersUiState.Loading -> {
                LoadingStateView(
                    modifier =
                        Modifier.fillMaxSize()
                            .padding(innerPadding)
                            .testTag("customer_orders_loading")
                )
            }

            is CustomerOrdersUiState.Error -> {
                ErrorStateView(
                    message = stringResource(uiState.messageResId),
                    onRetry = onRetry,
                    modifier =
                        Modifier.fillMaxSize()
                            .padding(innerPadding)
                            .testTag("customer_orders_error"),
                )
            }

            is CustomerOrdersUiState.Content -> {
                Column(
                    modifier =
                        Modifier.fillMaxSize()
                            .padding(innerPadding)
                            .navigationBarsPadding()
                            .testTag("customer_orders_root")
                ) {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        items(CustomerOrderFilter.entries) { filter ->
                            val labelRes =
                                when (filter) {
                                    CustomerOrderFilter.ALL -> R.string.orders_filter_all
                                    CustomerOrderFilter.IN_PROGRESS ->
                                        R.string.orders_filter_in_progress
                                    CustomerOrderFilter.COMPLETED ->
                                        R.string.orders_filter_completed
                                    CustomerOrderFilter.ENDED_OTHER ->
                                        R.string.orders_filter_ended_other
                                }
                            FilterChip(
                                selected = uiState.selectedFilter == filter,
                                onClick = { onSelectFilter(filter) },
                                label = { Text(text = stringResource(labelRes)) },
                                colors =
                                    FilterChipDefaults.filterChipColors(
                                        containerColor = colorResource(R.color.black3),
                                        labelColor = Color.White,
                                        selectedContainerColor = colorResource(R.color.green),
                                        selectedLabelColor = Color.White,
                                    ),
                                modifier = Modifier.testTag("customer_orders_filter_${filter.name}"),
                            )
                        }
                    }

                    if (uiState.filteredOrders.isEmpty()) {
                        val emptyMsg =
                            if (uiState.allOrders.isEmpty()) {
                                R.string.orders_empty
                            } else {
                                R.string.orders_empty_filtered
                            }
                        EmptyStateView(
                            message = stringResource(emptyMsg),
                            modifier = Modifier.fillMaxSize().testTag("customer_orders_empty"),
                        )
                    } else {
                        // Recreate LazyColumn + LazyListState per (ownerKey, sessionGeneration) so
                        // LazyLayoutItemAnimator can NEVER keep exiting cards from a prior account
                        // rendered on screen across a session switch (strict INSTANT_CUT on frame
                        // 1).
                        key(sessionKey.ownerKey, sessionKey.sessionGeneration) {
                            val listState = rememberLazyListState()
                            LazyColumn(
                                state = listState,
                                contentPadding =
                                    PaddingValues(
                                        start = 16.dp,
                                        end = 16.dp,
                                        top = 4.dp,
                                        bottom = 24.dp,
                                    ),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.fillMaxSize().testTag("customer_orders_list"),
                            ) {
                                items(
                                    items = uiState.filteredOrders,
                                    key = { it.orderId },
                                    contentType = { "order_summary" },
                                ) { order ->
                                    val itemModifier =
                                        if (shouldAnimateWithinSession) {
                                            Modifier.animateItem(
                                                fadeInSpec =
                                                    motionConfig.tweenSpec(
                                                        durationMillis =
                                                            FoodAppMotionDurations
                                                                .CONTENT_TRANSITION_MIN_MS,
                                                        easing = FoodAppMotionEasings.Enter,
                                                    ),
                                                placementSpec =
                                                    motionConfig.springSpec<IntOffset>(
                                                        preset = FoodAppMotionSprings.Spatial
                                                    ),
                                                fadeOutSpec =
                                                    motionConfig.tweenSpec(
                                                        durationMillis =
                                                            FoodAppMotionDurations.SELECTION_MIN_MS,
                                                        easing = FoodAppMotionEasings.Exit,
                                                    ),
                                            )
                                        } else {
                                            Modifier
                                        }
                                    OrderSummaryCard(
                                        order = order,
                                        showRecipientInfo = false,
                                        onClick = { onOpenOrderDetail(order.orderId) },
                                        modifier = itemModifier,
                                        onReorderClick =
                                            onReorderOrder?.let { handler -> { handler(order) } },
                                        isReorderLoading =
                                            reorderUiState is ReorderUiState.Loading &&
                                                reorderUiState.orderId == order.orderId,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (reorderUiState is ReorderUiState.Preview) {
        ReorderPreviewDialog(
            state = reorderUiState,
            onConfirm = onConfirmReorder,
            onDismiss = onDismissReorder,
        )
    }
}
