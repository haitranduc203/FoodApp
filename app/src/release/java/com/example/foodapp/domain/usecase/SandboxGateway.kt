package com.example.foodapp.domain.usecase

import android.content.Context
import com.example.foodapp.domain.model.OrderRefundStatus
import com.example.foodapp.domain.model.PendingCheckout

data class SandboxRefundOutcome(
    val status: OrderRefundStatus?,
    val mRefundId: String = "",
    val refundId: String = "",
    val message: String = "",
    val errorCode: String? = null,
)

enum class SandboxLaunchResult {
    OPENED_ZALOPAY_SANDBOX_APP,
    OPENED_WEB_FALLBACK,
    NO_HANDLER_FOUND,
}

internal object SandboxGateway {
    const val enabled = false

    @Suppress("UNUSED_PARAMETER")
    suspend fun request(pending: PendingCheckout, action: String) =
        CheckoutSubmitOutcome.Online("UNKNOWN")

    @Suppress("UNUSED_PARAMETER")
    suspend fun requestRefund(
        orderId: String,
        action: String,
        reason: String,
        expectedAdminUid: String,
    ) = SandboxRefundOutcome(status = null, errorCode = "DISABLED")

    @Suppress("UNUSED_PARAMETER") fun isZaloPaySandboxInstalled(context: Context): Boolean = false

    @Suppress("UNUSED_PARAMETER") fun onWalletReturn(intent: android.content.Intent) = Unit

    @Suppress("UNUSED_PARAMETER")
    fun openPayment(activity: android.app.Activity?, zpTransToken: String?): SandboxLaunchResult =
        SandboxLaunchResult.NO_HANDLER_FOUND

    @Suppress("UNUSED_PARAMETER")
    fun openWebFallback(context: Context, url: String?): SandboxLaunchResult =
        SandboxLaunchResult.NO_HANDLER_FOUND
}
