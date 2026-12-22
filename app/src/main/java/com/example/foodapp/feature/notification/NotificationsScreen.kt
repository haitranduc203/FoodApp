package com.example.foodapp.feature.notification

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.foodapp.R
import com.example.foodapp.core.ui.VndFormatter
import com.example.foodapp.core.ui.components.EmptyStateView
import com.example.foodapp.core.ui.components.ErrorStateView
import com.example.foodapp.core.ui.components.FoodAppScreenHeader
import com.example.foodapp.core.ui.components.LoadingStateView
import com.example.foodapp.domain.model.OrderNotificationItem
import com.example.foodapp.feature.order.formatVietnamTimestamp
import com.example.foodapp.feature.order.orderStatusLabelRes
import java.util.Locale

@Composable
fun NotificationsRoute(
    onBackClick: () -> Unit,
    onOpenOrderDetail: (String) -> Unit,
    viewModel: NotificationsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    NotificationsScreen(
        uiState = uiState,
        onBackClick = onBackClick,
        onRetry = viewModel::retry,
        onMarkAllRead = viewModel::markAllRead,
        onNotificationClick = { item ->
            viewModel.markRead(item)
            onOpenOrderDetail(item.orderId)
        },
    )
}

@Composable
fun NotificationsScreen(
    uiState: NotificationsUiState,
    onBackClick: () -> Unit,
    onRetry: () -> Unit,
    onMarkAllRead: () -> Unit,
    onNotificationClick: (OrderNotificationItem) -> Unit,
) {
    val showMarkAll = uiState is NotificationsUiState.Content && uiState.unreadCount > 0

    Scaffold(
        containerColor = colorResource(R.color.black2),
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal),
        topBar = {
            FoodAppScreenHeader(
                title = stringResource(R.string.notifications_title),
                onBackClick = onBackClick,
                trailingContent =
                    if (showMarkAll) {
                        {
                            TextButton(
                                onClick = onMarkAllRead,
                                modifier = Modifier.testTag("notifications_mark_all_read"),
                            ) {
                                Text(
                                    text = stringResource(R.string.notifications_mark_all_read),
                                    color = colorResource(R.color.orange),
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    } else {
                        null
                    },
            )
        },
    ) { innerPadding ->
        when (uiState) {
            NotificationsUiState.Loading -> {
                LoadingStateView(
                    modifier =
                        Modifier.fillMaxSize()
                            .padding(innerPadding)
                            .testTag("notifications_loading")
                )
            }

            is NotificationsUiState.Error -> {
                ErrorStateView(
                    message = stringResource(uiState.messageResId),
                    onRetry = onRetry,
                    modifier =
                        Modifier.fillMaxSize().padding(innerPadding).testTag("notifications_error"),
                )
            }

            is NotificationsUiState.Content -> {
                if (uiState.items.isEmpty()) {
                    EmptyStateView(
                        message = stringResource(R.string.notifications_empty),
                        modifier =
                            Modifier.fillMaxSize()
                                .padding(innerPadding)
                                .testTag("notifications_empty"),
                    )
                } else {
                    LazyColumn(
                        contentPadding =
                            PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier =
                            Modifier.fillMaxSize()
                                .padding(innerPadding)
                                .navigationBarsPadding()
                                .testTag("notifications_list"),
                    ) {
                        items(items = uiState.items, key = { it.stableId }) { item ->
                            NotificationCard(item = item, onClick = { onNotificationClick(item) })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NotificationCard(item: OrderNotificationItem, onClick: () -> Unit) {
    val shortCode = remember(item.orderId) { item.orderId.take(8).uppercase(Locale.ROOT) }
    val statusText = stringResource(orderStatusLabelRes(item.status))
    val timeText = remember(item.timestamp) { formatVietnamTimestamp(item.timestamp) }

    Surface(
        color = colorResource(R.color.black3),
        shape = RoundedCornerShape(14.dp),
        border =
            if (!item.isRead) {
                BorderStroke(1.dp, colorResource(R.color.orange))
            } else {
                null
            },
        modifier =
            Modifier.fillMaxWidth()
                .testTag("notification_item_${item.stableId}")
                .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            if (!item.isRead) {
                Box(
                    modifier =
                        Modifier.padding(top = 6.dp)
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(colorResource(R.color.orange))
                            .testTag("notification_unread_dot_${item.stableId}")
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = stringResource(R.string.notifications_item_title, shortCode, statusText),
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = if (!item.isRead) FontWeight.Bold else FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (item.reason.isNotBlank()) {
                    Text(
                        text = stringResource(R.string.notifications_item_reason, item.reason),
                        color = colorResource(R.color.orange),
                        fontSize = 12.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(text = timeText, color = Color.White.copy(alpha = 0.65f), fontSize = 12.sp)
                    Text(
                        text = VndFormatter.format(item.orderTotalVnd),
                        color = colorResource(R.color.green),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}
