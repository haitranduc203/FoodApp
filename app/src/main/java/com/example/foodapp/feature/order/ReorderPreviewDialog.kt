package com.example.foodapp.feature.order

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import com.example.foodapp.domain.model.ReorderItemStatus
import com.example.foodapp.domain.model.ReorderPreview
import com.example.foodapp.domain.model.ReorderPreviewItem

sealed interface ReorderUiState {
    data object Idle : ReorderUiState

    data class Loading(val orderId: String) : ReorderUiState

    data class Preview(
        val order: Order,
        val preview: ReorderPreview,
        val isConfirming: Boolean = false,
        @get:StringRes @param:StringRes val noticeResId: Int? = null,
    ) : ReorderUiState
}

@Composable
fun ReorderPreviewDialog(
    state: ReorderUiState.Preview,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val preview = state.preview
    AlertDialog(
        onDismissRequest = {
            if (!state.isConfirming) {
                onDismiss()
            }
        },
        containerColor = colorResource(R.color.black3),
        titleContentColor = Color.White,
        textContentColor = Color.White,
        title = {
            Text(
                text = stringResource(R.string.reorder_dialog_title),
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.testTag("reorder_dialog_title"),
            )
        },
        text = {
            Column(
                modifier =
                    Modifier.fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState())
                        .testTag("reorder_dialog_content"),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = stringResource(R.string.reorder_dialog_subtitle),
                    color = Color.White.copy(alpha = 0.78f),
                    fontSize = 13.sp,
                )

                state.noticeResId?.let { noticeRes ->
                    Text(
                        text = stringResource(noticeRes),
                        color = Color.Black,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier =
                            Modifier.fillMaxWidth()
                                .background(colorResource(R.color.orange), RoundedCornerShape(8.dp))
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                                .testTag("reorder_dialog_notice_banner"),
                    )
                }

                if (preview.hasActivePendingCheckout) {
                    Text(
                        text = stringResource(R.string.reorder_dialog_pending_checkout_blocked),
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier =
                            Modifier.fillMaxWidth()
                                .background(Color(0xFFD32F2F), RoundedCornerShape(8.dp))
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                                .testTag("reorder_dialog_pending_checkout_banner"),
                    )
                } else if (preview.hasExistingCartItems && preview.canConfirm) {
                    Text(
                        text = stringResource(R.string.reorder_dialog_existing_cart_notice),
                        color = Color.White,
                        fontSize = 12.sp,
                        modifier =
                            Modifier.fillMaxWidth()
                                .background(Color(0xFF1F3A52), RoundedCornerShape(8.dp))
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                                .testTag("reorder_dialog_existing_cart_banner"),
                    )
                }

                if (preview.addableItems.isEmpty()) {
                    Text(
                        text = stringResource(R.string.reorder_dialog_no_addable_items),
                        color = colorResource(R.color.orange),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.testTag("reorder_dialog_no_addable_banner"),
                    )
                }

                for ((index, item) in preview.items.withIndex()) {
                    ReorderPreviewItemRow(item = item, index = index)
                }

                if (preview.addableItems.isNotEmpty()) {
                    HorizontalDivider(color = Color.White.copy(alpha = 0.14f))
                    Text(
                        text =
                            stringResource(
                                R.string.reorder_dialog_estimated_subtotal,
                                VndFormatter.format(preview.estimatedAdditionSubtotalVnd),
                            ),
                        color = colorResource(R.color.green),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.testTag("reorder_dialog_subtotal"),
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = preview.canConfirm && !state.isConfirming,
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = colorResource(R.color.green),
                        contentColor = Color.White,
                    ),
                modifier = Modifier.testTag("reorder_confirm_button"),
            ) {
                Text(
                    text = stringResource(R.string.reorder_dialog_confirm_button),
                    fontWeight = FontWeight.Bold,
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !state.isConfirming,
                modifier = Modifier.testTag("reorder_dismiss_button"),
            ) {
                Text(
                    text = stringResource(R.string.reorder_dialog_close_button),
                    color = Color.White,
                )
            }
        },
    )
}

@Composable
private fun ReorderPreviewItemRow(item: ReorderPreviewItem, index: Int) {
    val displayName = item.liveFood?.name ?: item.orderItem.foodName
    val orangeColor = colorResource(R.color.orange)
    val greenColor = colorResource(R.color.green)
    val errorColor = Color(0xFFE57373)

    Surface(
        color = colorResource(R.color.black2),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth().testTag("reorder_item_${index}_${item.orderItem.foodId}"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = displayName,
                    color = if (item.canAddToCart) Color.White else Color.White.copy(alpha = 0.6f),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            if (item.canAddToCart) {
                if (!item.isPriceChanged && !item.isQuantityCapped) {
                    Text(
                        text =
                            stringResource(
                                R.string.reorder_status_available,
                                VndFormatter.format(
                                    item.effectiveUnitPriceVnd ?: item.orderItem.unitPriceVnd
                                ),
                                item.addableQuantity,
                            ),
                        color = greenColor,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                if (item.isPriceChanged) {
                    Text(
                        text =
                            stringResource(
                                R.string.reorder_status_price_changed,
                                VndFormatter.format(item.orderItem.unitPriceVnd),
                                VndFormatter.format(
                                    item.effectiveUnitPriceVnd ?: item.orderItem.unitPriceVnd
                                ),
                                item.addableQuantity,
                            ),
                        color = orangeColor,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.testTag("reorder_item_price_warning_$index"),
                    )
                }
                if (item.isQuantityCapped) {
                    Text(
                        text =
                            stringResource(
                                R.string.reorder_status_quantity_capped,
                                item.existingCartQuantity,
                                item.addableQuantity,
                                item.orderItem.quantity,
                            ),
                        color = orangeColor,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.testTag("reorder_item_cap_warning_$index"),
                    )
                }
            } else {
                val unavailableText =
                    when (item.status) {
                        ReorderItemStatus.QUANTITY_LIMIT_REACHED ->
                            stringResource(R.string.reorder_status_quantity_limit)
                        ReorderItemStatus.OUT_OF_STOCK ->
                            stringResource(R.string.reorder_status_out_of_stock)
                        ReorderItemStatus.HIDDEN_OR_REMOVED ->
                            stringResource(R.string.reorder_status_hidden)
                        else -> stringResource(R.string.reorder_status_hidden)
                    }
                Text(
                    text = unavailableText,
                    color = errorColor,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                if (
                    item.status == ReorderItemStatus.QUANTITY_LIMIT_REACHED && item.isPriceChanged
                ) {
                    Text(
                        text =
                            stringResource(
                                R.string.reorder_status_price_changed_info,
                                VndFormatter.format(item.orderItem.unitPriceVnd),
                                VndFormatter.format(
                                    item.effectiveUnitPriceVnd ?: item.orderItem.unitPriceVnd
                                ),
                            ),
                        color = orangeColor,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.testTag("reorder_item_price_warning_$index"),
                    )
                }
            }
            if (item.orderItem.note.isNotBlank()) {
                Text(
                    text = stringResource(R.string.reorder_item_note_prefix, item.orderItem.note),
                    color = Color.White.copy(alpha = 0.72f),
                    fontSize = 11.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
