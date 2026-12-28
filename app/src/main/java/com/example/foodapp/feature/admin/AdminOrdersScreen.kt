package com.example.foodapp.feature.admin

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import com.example.foodapp.feature.order.OrderSummaryCard

@Composable
fun AdminOrdersRoute(
    onBackClick: () -> Unit,
    onOpenOrderDetail: (String) -> Unit,
    onSelectAdminTab: ((AdminNavTab) -> Unit)? = null,
    viewModel: AdminOrdersViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    AdminOrdersScreen(
        uiState = uiState,
        onBackClick = onBackClick,
        onSelectFilter = viewModel::selectFilter,
        onSearchQueryChanged = viewModel::onSearchQueryChanged,
        onRetry = viewModel::retry,
        onOpenOrderDetail = onOpenOrderDetail,
        onSelectAdminTab = onSelectAdminTab,
    )
}

@Composable
fun AdminOrdersScreen(
    uiState: AdminOrdersUiState,
    onBackClick: () -> Unit,
    onSelectFilter: (AdminOrderFilter) -> Unit,
    onSearchQueryChanged: (String) -> Unit,
    onRetry: () -> Unit,
    onOpenOrderDetail: (String) -> Unit,
    onSelectAdminTab: ((AdminNavTab) -> Unit)? = null,
) {
    Scaffold(
        containerColor = colorResource(R.color.black2),
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal),
        topBar = {
            FoodAppScreenHeader(
                title = stringResource(R.string.admin_orders_title),
                onBackClick = onBackClick,
            )
        },
        bottomBar = {
            if (onSelectAdminTab != null) {
                AdminBottomBar(selectedTab = AdminNavTab.ORDERS, onSelectTab = onSelectAdminTab)
            }
        },
    ) { innerPadding ->
        when (uiState) {
            AdminOrdersUiState.Loading -> {
                LoadingStateView(
                    modifier =
                        Modifier.fillMaxSize().padding(innerPadding).testTag("admin_orders_loading")
                )
            }

            is AdminOrdersUiState.Error -> {
                ErrorStateView(
                    message = stringResource(uiState.messageResId),
                    onRetry = onRetry,
                    modifier =
                        Modifier.fillMaxSize().padding(innerPadding).testTag("admin_orders_error"),
                )
            }

            is AdminOrdersUiState.Content -> {
                Column(
                    modifier =
                        Modifier.fillMaxSize()
                            .padding(innerPadding)
                            .navigationBarsPadding()
                            .testTag("admin_orders_root")
                ) {
                    OutlinedTextField(
                        value = uiState.searchQuery,
                        onValueChange = onSearchQueryChanged,
                        placeholder = {
                            Text(
                                text = stringResource(R.string.admin_orders_search_hint),
                                color = Color.White.copy(alpha = 0.6f),
                            )
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        colors =
                            OutlinedTextFieldDefaults.colors(
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White,
                                focusedBorderColor = colorResource(R.color.green),
                                unfocusedBorderColor = Color.White.copy(alpha = 0.25f),
                                focusedContainerColor = colorResource(R.color.black3),
                                unfocusedContainerColor = colorResource(R.color.black3),
                                cursorColor = colorResource(R.color.green),
                            ),
                        modifier =
                            Modifier.fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp)
                                .testTag("admin_orders_search_input"),
                    )

                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        items(AdminOrderFilter.entries) { filter ->
                            val labelRes =
                                when (filter) {
                                    AdminOrderFilter.ALL -> R.string.orders_filter_all
                                    AdminOrderFilter.PENDING -> R.string.order_status_pending
                                    AdminOrderFilter.CONFIRMED -> R.string.order_status_confirmed
                                    AdminOrderFilter.PREPARING -> R.string.order_status_preparing
                                    AdminOrderFilter.DELIVERING -> R.string.order_status_delivering
                                    AdminOrderFilter.COMPLETED -> R.string.order_status_completed
                                    AdminOrderFilter.ENDED_OTHER ->
                                        R.string.orders_filter_ended_other
                                }
                            val count = uiState.countsByFilter[filter] ?: 0
                            FilterChip(
                                selected = uiState.selectedFilter == filter,
                                onClick = { onSelectFilter(filter) },
                                label = { Text(text = "${stringResource(labelRes)} ($count)") },
                                colors =
                                    FilterChipDefaults.filterChipColors(
                                        containerColor = colorResource(R.color.black3),
                                        labelColor = Color.White,
                                        selectedContainerColor = colorResource(R.color.green),
                                        selectedLabelColor = Color.White,
                                    ),
                                modifier = Modifier.testTag("admin_orders_filter_${filter.name}"),
                            )
                        }
                    }

                    if (uiState.filteredOrders.isEmpty()) {
                        val emptyMsg =
                            if (uiState.allOrders.isEmpty()) {
                                R.string.admin_orders_empty
                            } else {
                                R.string.admin_orders_empty_filtered
                            }
                        EmptyStateView(
                            message = stringResource(emptyMsg),
                            modifier = Modifier.fillMaxSize().testTag("admin_orders_empty"),
                        )
                    } else {
                        LazyColumn(
                            contentPadding =
                                PaddingValues(
                                    start = 16.dp,
                                    end = 16.dp,
                                    top = 8.dp,
                                    bottom = 24.dp,
                                ),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.fillMaxSize().testTag("admin_orders_list"),
                        ) {
                            items(items = uiState.filteredOrders, key = { it.orderId }) { order ->
                                OrderSummaryCard(
                                    order = order,
                                    showRecipientInfo = true,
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
