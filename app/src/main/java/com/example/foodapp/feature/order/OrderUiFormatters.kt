package com.example.foodapp.feature.order

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.foodapp.R
import com.example.foodapp.core.ui.VndFormatter
import com.example.foodapp.domain.model.Order
import com.example.foodapp.domain.model.OrderStatus
import com.example.foodapp.domain.model.PaymentMethod
import com.example.foodapp.domain.model.PaymentStatus
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

@StringRes
fun orderStatusLabelRes(status: OrderStatus): Int =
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

@Composable
fun orderStatusBadgeColors(status: OrderStatus): Pair<Color, Color> =
    when (status) {
        OrderStatus.COMPLETED -> colorResource(R.color.green) to Color.White
        OrderStatus.CANCELLED,
        OrderStatus.REJECTED,
        OrderStatus.DELIVERY_FAILED -> Color(0xFFD32F2F) to Color.White
        OrderStatus.CONFIRMED,
        OrderStatus.PREPARING,
        OrderStatus.DELIVERING -> Color(0xFF1976D2) to Color.White
        OrderStatus.PENDING -> colorResource(R.color.orange) to Color.Black
    }

@StringRes
fun orderPaymentMethodLabelRes(paymentMethod: PaymentMethod): Int =
    when (paymentMethod) {
        PaymentMethod.COD -> R.string.order_success_payment_method_cod
        PaymentMethod.ZALOPAY -> R.string.zlp_name
    }

@StringRes
fun orderPaymentStatusLabelRes(paymentMethod: PaymentMethod, paymentStatus: PaymentStatus): Int =
    if (paymentStatus == PaymentStatus.PAID) {
        if (paymentMethod == PaymentMethod.ZALOPAY) {
            R.string.zlp_paid
        } else {
            R.string.order_payment_paid
        }
    } else {
        R.string.order_payment_unpaid
    }

fun formatVietnamTimestamp(millis: Long): String {
    if (millis <= 0L) return "--"
    val formatter = SimpleDateFormat("HH:mm dd/MM/yyyy", Locale.forLanguageTag("vi-VN"))
    formatter.timeZone = TimeZone.getTimeZone("Asia/Ho_Chi_Minh")
    return formatter.format(Date(millis))
}

@Composable
fun OrderSummaryCard(
    order: Order,
    showRecipientInfo: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onReorderClick: (() -> Unit)? = null,
    isReorderLoading: Boolean = false,
) {
    val (badgeBg, badgeFg) = orderStatusBadgeColors(order.status)
    val totalQty = remember(order.items) { order.items.sumOf { it.quantity } }
    val createdText = remember(order.createdAt) { formatVietnamTimestamp(order.createdAt) }
    val shortCode = remember(order.orderId) { order.orderId.take(8).uppercase(Locale.ROOT) }
    val firstItemsPreview =
        remember(order.items) {
            order.items.take(2).joinToString(", ") { "${it.foodName} ×${it.quantity}" } +
                if (order.items.size > 2) " (+${order.items.size - 2})" else ""
        }

    Surface(
        color = colorResource(R.color.black3),
        shape = RoundedCornerShape(14.dp),
        modifier =
            modifier
                .fillMaxWidth()
                .testTag("order_card_${order.orderId}")
                .clickable(onClick = onClick),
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
                    text = stringResource(R.string.orders_card_code_prefix, shortCode),
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                )
                Text(
                    text = stringResource(orderStatusLabelRes(order.status)),
                    color = badgeFg,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier =
                        Modifier.background(badgeBg, RoundedCornerShape(50.dp))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }

            if (showRecipientInfo) {
                Text(
                    text =
                        stringResource(
                            R.string.orders_card_recipient,
                            order.deliveryAddress.recipientName,
                            order.deliveryAddress.phone,
                        ),
                    color = Color.White.copy(alpha = 0.9f),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Text(
                text = firstItemsPreview,
                color = Color.White.copy(alpha = 0.78f),
                fontSize = 13.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text =
                        "$createdText • ${stringResource(R.string.orders_card_item_count, totalQty)}",
                    color = Color.White.copy(alpha = 0.65f),
                    fontSize = 12.sp,
                )
                Text(
                    text = VndFormatter.format(order.totalAmountVnd),
                    color = colorResource(R.color.green),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                )
            }

            val paymentLabelRes =
                orderPaymentStatusLabelRes(order.paymentMethod, order.paymentStatus)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(paymentLabelRes),
                    color =
                        if (order.paymentStatus == PaymentStatus.PAID) {
                            colorResource(R.color.green)
                        } else {
                            colorResource(R.color.orange)
                        },
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                if (onReorderClick != null) {
                    OutlinedButton(
                        onClick = onReorderClick,
                        enabled = !isReorderLoading,
                        shape = RoundedCornerShape(20.dp),
                        colors =
                            ButtonDefaults.outlinedButtonColors(
                                contentColor = colorResource(R.color.orange)
                            ),
                        modifier = Modifier.testTag("order_card_reorder_${order.orderId}"),
                    ) {
                        Text(
                            text = stringResource(R.string.reorder_action_button),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }
    }
}
