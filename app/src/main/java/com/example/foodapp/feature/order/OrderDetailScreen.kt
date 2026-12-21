package com.example.foodapp.feature.order

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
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
import com.example.foodapp.core.ui.components.FoodAppPrimaryButton
import com.example.foodapp.core.ui.components.FoodAppScreenHeader
import com.example.foodapp.core.ui.components.FoodAsyncImage
import com.example.foodapp.core.ui.components.LoadingStateView
import com.example.foodapp.domain.model.Order
import com.example.foodapp.domain.model.OrderItem
import com.example.foodapp.domain.model.OrderStatus
import com.example.foodapp.domain.model.OrderStatusEvent
import com.example.foodapp.domain.model.PaymentStatus
import com.example.foodapp.domain.model.UserRole
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

@Composable
fun OrderDetailRoute(
    onBackClick: () -> Unit,
    onBackToHome: () -> Unit,
    viewModel: OrderDetailViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    OrderDetailScreen(
        uiState = uiState,
        onBackClick = onBackClick,
        onRetry = viewModel::retry,
        onBackToHome = onBackToHome,
    )
}

@Composable
fun OrderDetailScreen(
    uiState: OrderDetailUiState,
    onBackClick: () -> Unit,
    onRetry: () -> Unit,
    onBackToHome: () -> Unit,
) {
    Scaffold(
        containerColor = colorResource(R.color.black2),
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal),
        topBar = {
            FoodAppScreenHeader(
                title = stringResource(R.string.order_detail_title),
                onBackClick = onBackClick,
            )
        },
    ) { innerPadding ->
        when (uiState) {
            OrderDetailUiState.Loading -> {
                LoadingStateView(
                    modifier =
                        Modifier.fillMaxSize().padding(innerPadding).testTag("order_detail_loading")
                )
            }

            OrderDetailUiState.NotFound -> {
                Column(
                    modifier =
                        Modifier.fillMaxSize()
                            .padding(innerPadding)
                            .padding(24.dp)
                            .testTag("order_detail_not_found"),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    EmptyStateView(message = stringResource(R.string.order_detail_not_found))
                    Spacer(modifier = Modifier.height(16.dp))
                    FoodAppPrimaryButton(
                        text = stringResource(R.string.order_detail_back_home),
                        onClick = onBackToHome,
                    )
                }
            }

            is OrderDetailUiState.Error -> {
                ErrorStateView(
                    message = stringResource(uiState.messageResId),
                    onRetry = onRetry,
                    modifier =
                        Modifier.fillMaxSize().padding(innerPadding).testTag("order_detail_error"),
                )
            }

            is OrderDetailUiState.Content -> {
                OrderDetailContent(
                    order = uiState.order,
                    onBackToHome = onBackToHome,
                    modifier =
                        Modifier.fillMaxSize()
                            .padding(innerPadding)
                            .consumeWindowInsets(innerPadding)
                            .navigationBarsPadding(),
                )
            }
        }
    }
}

@Composable
private fun OrderDetailContent(
    order: Order,
    onBackToHome: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val formattedCreatedAt = remember(order.createdAt) { formatVietnamDateTime(order.createdAt) }
    val totalQuantity = remember(order.items) { order.items.sumOf { it.quantity } }

    LazyColumn(
        modifier = modifier.testTag("order_detail_content"),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "order_header") {
            Surface(
                color = colorResource(R.color.black3),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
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
                            text = stringResource(R.string.order_detail_order_code),
                            color = Color.White.copy(alpha = 0.72f),
                            fontSize = 12.sp,
                        )
                        OrderStatusPill(status = order.status)
                    }
                    Text(
                        text = order.orderId,
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.testTag("order_detail_order_id"),
                    )
                    DetailMetaRow(
                        label = stringResource(R.string.order_detail_created_at),
                        value = formattedCreatedAt,
                    )
                    DetailMetaRow(
                        label = stringResource(R.string.order_detail_payment_method),
                        value = order.paymentMethod.name,
                    )
                    DetailMetaRow(
                        label = stringResource(R.string.order_detail_payment_status),
                        value =
                            stringResource(
                                if (order.paymentStatus == PaymentStatus.PAID) {
                                    R.string.order_payment_paid
                                } else {
                                    R.string.order_payment_unpaid
                                }
                            ),
                        valueColor =
                            if (order.paymentStatus == PaymentStatus.PAID) {
                                colorResource(R.color.green)
                            } else {
                                colorResource(R.color.orange)
                            },
                    )
                }
            }
        }

        item(key = "order_timeline") {
            Surface(
                color = colorResource(R.color.black3),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().testTag("order_detail_timeline"),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = stringResource(R.string.order_detail_section_timeline),
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    for (event in order.statusHistory) {
                        OrderTimelineEventRow(event = event)
                    }
                }
            }
        }

        item(key = "order_address") {
            Surface(
                color = colorResource(R.color.black3),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = stringResource(R.string.order_detail_section_address),
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text =
                            "${order.deliveryAddress.recipientName} • ${order.deliveryAddress.phone}",
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = order.deliveryAddress.addressLine,
                        color = Color.White.copy(alpha = 0.85f),
                        fontSize = 13.sp,
                    )
                    if (order.deliveryAddress.note.isNotBlank()) {
                        Text(
                            text = order.deliveryAddress.note,
                            color = Color.White.copy(alpha = 0.7f),
                            fontSize = 12.sp,
                        )
                    }
                }
            }
        }

        item(key = "order_items_header") {
            Text(
                text = stringResource(R.string.order_detail_section_items, totalQuantity),
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
            )
        }

        items(items = order.items, key = { it.lineKey }) { item ->
            OrderDetailItemCard(item = item)
        }

        if (order.note.isNotBlank()) {
            item(key = "order_note") {
                Surface(
                    color = colorResource(R.color.black3),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.order_detail_section_note),
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = order.note,
                            color = Color.White.copy(alpha = 0.88f),
                            fontSize = 13.sp,
                        )
                    }
                }
            }
        }

        item(key = "order_payment_summary") {
            Surface(
                color = colorResource(R.color.black3),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = stringResource(R.string.order_detail_section_payment),
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    DetailMetaRow(
                        label = stringResource(R.string.checkout_summary_subtotal),
                        value = VndFormatter.format(order.subtotalVnd),
                    )
                    DetailMetaRow(
                        label = stringResource(R.string.checkout_summary_shipping),
                        value =
                            if (order.shippingFeeVnd == 0L) {
                                stringResource(R.string.checkout_summary_shipping_free)
                            } else {
                                VndFormatter.format(order.shippingFeeVnd)
                            },
                        valueColor =
                            if (order.shippingFeeVnd == 0L) {
                                colorResource(R.color.green)
                            } else {
                                Color.White
                            },
                    )
                    HorizontalDivider(color = Color.White.copy(alpha = 0.14f))
                    DetailMetaRow(
                        label = stringResource(R.string.checkout_summary_total),
                        value = VndFormatter.format(order.totalAmountVnd),
                        bold = true,
                        valueColor = colorResource(R.color.green),
                    )
                }
            }
        }

        item(key = "back_home") {
            FoodAppPrimaryButton(
                text = stringResource(R.string.order_detail_back_home),
                onClick = onBackToHome,
                modifier = Modifier.testTag("order_detail_back_home_button"),
            )
        }
    }
}

@Composable
private fun OrderStatusPill(status: OrderStatus) {
    val bgColor =
        when (status) {
            OrderStatus.PENDING -> colorResource(R.color.orange)
            OrderStatus.CONFIRMED,
            OrderStatus.PREPARING,
            OrderStatus.DELIVERING,
            OrderStatus.COMPLETED -> colorResource(R.color.green)
            OrderStatus.CANCELLED,
            OrderStatus.REJECTED,
            OrderStatus.DELIVERY_FAILED -> Color(0xFFE57373)
        }
    Text(
        text = stringResource(orderStatusLabelRes(status)),
        color = Color.Black,
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        modifier =
            Modifier.background(bgColor, RoundedCornerShape(50.dp))
                .padding(horizontal = 10.dp, vertical = 4.dp)
                .testTag("order_detail_status_badge"),
    )
}

@Composable
private fun OrderTimelineEventRow(event: OrderStatusEvent) {
    val formattedTime = remember(event.timestamp) { formatVietnamDateTime(event.timestamp) }
    val actorLabel =
        stringResource(
            if (event.actorRole == UserRole.ADMIN) {
                R.string.order_detail_actor_admin
            } else {
                R.string.order_detail_actor_customer
            }
        )
    Row(
        modifier = Modifier.fillMaxWidth().testTag("order_event_${event.eventId}"),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier =
                Modifier.padding(top = 5.dp)
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(colorResource(R.color.green))
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = stringResource(orderStatusLabelRes(event.status)),
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "$formattedTime • $actorLabel",
                color = Color.White.copy(alpha = 0.72f),
                fontSize = 12.sp,
            )
            if (event.reason.isNotBlank()) {
                Text(text = event.reason, color = colorResource(R.color.orange), fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun OrderDetailItemCard(item: OrderItem) {
    Surface(
        color = colorResource(R.color.black3),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth().testTag("order_detail_item_${item.lineKey}"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            FoodAsyncImage(
                imagePath = item.imagePath,
                contentDescription = item.foodName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(60.dp).clip(RoundedCornerShape(10.dp)),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = item.foodName,
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${VndFormatter.format(item.unitPriceVnd)} × ${item.quantity}",
                    color = Color.White.copy(alpha = 0.85f),
                    fontSize = 13.sp,
                )
                if (item.note.isNotBlank()) {
                    Text(
                        text = stringResource(R.string.order_detail_item_note, item.note),
                        color = Color.White.copy(alpha = 0.72f),
                        fontSize = 12.sp,
                    )
                }
            }
            Text(
                text = VndFormatter.format(item.lineTotalVnd),
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun DetailMetaRow(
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
            color = if (bold) Color.White else Color.White.copy(alpha = 0.78f),
            fontSize = if (bold) 15.sp else 13.sp,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
            modifier = Modifier.weight(1f).padding(end = 8.dp),
        )
        Text(
            text = value,
            color = valueColor,
            fontSize = if (bold) 16.sp else 13.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

@StringRes
internal fun orderStatusLabelRes(status: OrderStatus): Int =
    when (status) {
        OrderStatus.PENDING -> R.string.order_status_pending
        OrderStatus.CONFIRMED -> R.string.order_status_confirmed
        OrderStatus.PREPARING -> R.string.order_status_preparing
        OrderStatus.DELIVERING -> R.string.order_status_delivering
        OrderStatus.COMPLETED -> R.string.order_status_completed
        OrderStatus.CANCELLED -> R.string.order_status_cancelled
        OrderStatus.REJECTED -> R.string.order_status_rejected
        OrderStatus.DELIVERY_FAILED -> R.string.order_status_delivery_failed
    }

internal fun formatVietnamDateTime(epochMillis: Long): String {
    val formatter = SimpleDateFormat("HH:mm dd/MM/yyyy", Locale.forLanguageTag("vi-VN"))
    formatter.timeZone = TimeZone.getTimeZone("Asia/Ho_Chi_Minh")
    return formatter.format(Date(epochMillis))
}
