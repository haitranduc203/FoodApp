package com.example.foodapp.feature.checkout

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.foodapp.R
import com.example.foodapp.core.ui.VndFormatter
import com.example.foodapp.domain.model.PaymentMethod
import com.example.foodapp.domain.model.PendingCheckoutState
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal fun paymentQr(url: String): Bitmap? {
    if (url.length !in 1..2048) return null
    val uri = runCatching { URI(url) }.getOrNull() ?: return null
    if (
        uri.scheme != "https" ||
            uri.host !in setOf("qcgateway.zalopay.vn", "sbgateway.zalopay.vn") ||
            uri.userInfo != null ||
            uri.port != -1 ||
            uri.fragment != null ||
            uri.rawPath != "/openinapp" ||
            uri.rawQuery?.matches(Regex("order=[^&]+")) != true
    )
        return null
    val bits = QRCodeWriter().encode(url, BarcodeFormat.QR_CODE, 0, 0)
    val n = bits.width
    val pixels =
        IntArray(n * n) {
            if (bits[it % n, it / n]) android.graphics.Color.BLACK else android.graphics.Color.WHITE
        }
    return Bitmap.createBitmap(pixels, n, n, Bitmap.Config.ARGB_8888)
}

@Composable
internal fun SandboxQrDialog(
    state: CheckoutScreenUiState,
    onDismiss: () -> Unit,
    onVerify: () -> Unit,
    onWeb: () -> Unit,
) {
    val pending = state.activePendingCheckout ?: return
    val url = state.onlinePaymentUrl ?: return
    val expires = state.onlinePaymentExpiresAtMillis ?: return
    if (
        pending.paymentMethod != PaymentMethod.ZALOPAY ||
            pending.state == PendingCheckoutState.CONFIRMED_PENDING_LOCAL_CLEANUP ||
            state.onlinePaymentState != "WAITING" ||
            expires <= System.currentTimeMillis()
    )
        return
    key(pending.uid, pending.orderId, url, expires) {
        LaunchedEffect(Unit) {
            delay((expires - System.currentTimeMillis()).coerceAtLeast(0))
            onDismiss()
            onVerify()
        }
        AlertDialog(
            modifier = Modifier.testTag("sandbox_qr_dialog"),
            onDismissRequest = onDismiss,
            title = {
                Text(
                    stringResource(
                        R.string.sandbox_qr_title,
                        VndFormatter.format(pending.totalAmountVnd),
                    )
                )
            },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    // Start the producer in the dialog's composition, alongside its reader.
                    val result by
                        produceState<Result<Bitmap?>?>(null, url) {
                            value =
                                withContext(Dispatchers.Default) { runCatching { paymentQr(url) } }
                        }
                    val bitmap = result?.getOrNull()
                    when {
                        result == null -> Spacer(Modifier.fillMaxWidth().aspectRatio(1f))
                        bitmap != null -> {
                            Image(
                                bitmap.asImageBitmap(),
                                stringResource(R.string.sandbox_qr_description),
                                Modifier.fillMaxWidth().aspectRatio(1f).testTag("sandbox_qr_image"),
                                filterQuality = FilterQuality.None,
                            )
                            Text(stringResource(R.string.sandbox_qr_hint))
                        }
                        else -> Text(stringResource(R.string.sandbox_qr_error))
                    }
                    TextButton(
                        onClick = {
                            onDismiss()
                            onWeb()
                        },
                        enabled = !state.isSubmitting,
                    ) {
                        Text(stringResource(R.string.zlp_open_web_fallback))
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDismiss()
                        onVerify()
                    },
                    enabled = !state.isSubmitting,
                ) {
                    Text(stringResource(R.string.zlp_verify_now))
                }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.sandbox_qr_close)) }
            },
        )
    }
}
