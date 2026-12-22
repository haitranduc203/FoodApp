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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.foodapp.R
import com.example.foodapp.core.ui.components.EmptyStateView
import com.example.foodapp.core.ui.components.ErrorStateView
import com.example.foodapp.core.ui.components.FoodAppScreenHeader
import com.example.foodapp.core.ui.components.LoadingStateView

@Composable
fun CustomerOrdersRoute(
    onBackClick: () -> Unit,
    onOpenOrderDetail: (String) -> Unit,
    viewModel: CustomerOrdersViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    CustomerOrdersScreen(
        uiState = uiState,
        onBackClick = onBackClick,
        onSelectFilter = viewModel::selectFilter,
        onRetry = viewModel::retry,
        onOpenOrderDetail = onOpenOrderDetail,
    )
}

@Composable
fun CustomerOrdersScreen(
    uiState: CustomerOrdersUiState,
    onBackClick: () -> Unit,
    onSelectFilter: (CustomerOrderFilter) -> Unit,
    onRetry: () -> Unit,
    onOpenOrderDetail: (String) -> Unit,
) {
    Scaffold(
        containerColor = colorResource(R.color.black2),
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal),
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
                        LazyColumn(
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
                            items(items = uiState.filteredOrders, key = { it.orderId }) { order ->
                                OrderSummaryCard(
                                    order = order,
                                    showRecipientInfo = false,
                                    onClick = { onOpenOrderDetail(order.orderId) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
