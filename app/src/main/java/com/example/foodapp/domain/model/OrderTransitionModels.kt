package com.example.foodapp.domain.model

import androidx.annotation.StringRes

/**
 * Single source of truth for the FoodApp order lifecycle state machine (Section 6 of the
 * development plan). Shared across Domain UseCases, Firebase RTDB transaction handlers, and Compose
 * UI action builders so client and server rules never diverge.
 */
object OrderTransitionRules {
    const val MAX_REASON_LENGTH: Int = 300

    fun isTerminal(status: OrderStatus): Boolean =
        when (status) {
            OrderStatus.COMPLETED,
            OrderStatus.CANCELLED,
            OrderStatus.REJECTED,
            OrderStatus.DELIVERY_FAILED -> true
            OrderStatus.PENDING,
            OrderStatus.CONFIRMED,
            OrderStatus.PREPARING,
            OrderStatus.DELIVERING -> false
        }

    fun requiresReason(target: OrderStatus): Boolean =
        when (target) {
            OrderStatus.CANCELLED,
            OrderStatus.REJECTED,
            OrderStatus.DELIVERY_FAILED -> true
            else -> false
        }

    fun allowedNextStatuses(current: OrderStatus, actorRole: UserRole): List<OrderStatus> =
        when (actorRole) {
            UserRole.CUSTOMER ->
                when (current) {
                    OrderStatus.PENDING -> listOf(OrderStatus.CANCELLED)
                    else -> emptyList()
                }
            UserRole.ADMIN ->
                when (current) {
                    OrderStatus.PENDING -> listOf(OrderStatus.CONFIRMED, OrderStatus.REJECTED)
                    OrderStatus.CONFIRMED -> listOf(OrderStatus.PREPARING, OrderStatus.CANCELLED)
                    OrderStatus.PREPARING -> listOf(OrderStatus.DELIVERING, OrderStatus.CANCELLED)
                    OrderStatus.DELIVERING ->
                        listOf(OrderStatus.COMPLETED, OrderStatus.DELIVERY_FAILED)
                    OrderStatus.COMPLETED,
                    OrderStatus.CANCELLED,
                    OrderStatus.REJECTED,
                    OrderStatus.DELIVERY_FAILED -> emptyList()
                }
        }

    fun isValidTransition(from: OrderStatus, to: OrderStatus, actorRole: UserRole): Boolean =
        to in allowedNextStatuses(from, actorRole)

    fun eventIdForTargetStatus(target: OrderStatus): String? =
        when (target) {
            OrderStatus.CONFIRMED -> "evt_confirmed"
            OrderStatus.REJECTED -> "evt_rejected"
            OrderStatus.PREPARING -> "evt_preparing"
            OrderStatus.DELIVERING -> "evt_delivering"
            OrderStatus.COMPLETED -> "evt_completed"
            OrderStatus.CANCELLED -> "evt_cancelled"
            OrderStatus.DELIVERY_FAILED -> "evt_delivery_failed"
            OrderStatus.PENDING -> null
        }

    /**
     * Exact 31-codepoint blank/whitespace/separator set shared 1-to-1 with `database.rules.json`:
     * ASCII whitespace (`U+0009..U+000D`, `U+0020`), ASCII separators (`U+001C..U+001F`), C1 NEL
     * (`U+0085`), NBSP (`U+00A0`), Ogham (`U+1680`), Unicode spaces (`U+2000..U+200A`), ZWSP
     * (`U+200B`), Line/Paragraph separators (`U+2028`, `U+2029`), narrow/math/ideographic spaces
     * (`U+202F`, `U+205F`, `U+3000`), and BOM (`U+FEFF`).
     */
    private val BLANK_REASON_CHAR_REGEX =
        Regex(
            "[\\t\\n\\r\\f\\u000B\\u001C-\\u001F \\u0085\\u00A0\\u1680\\u2000-\\u200B\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF]+"
        )

    internal fun isBlankReasonChar(ch: Char): Boolean =
        when (ch) {
            '\t',
            '\n',
            '\u000B',
            '\u000C',
            '\r',
            '\u001C',
            '\u001D',
            '\u001E',
            '\u001F',
            ' ',
            '\u0085',
            '\u00A0',
            '\u1680',
            '\u200B',
            '\u2028',
            '\u2029',
            '\u202F',
            '\u205F',
            '\u3000',
            '\uFEFF' -> true
            in '\u2000'..'\u200A' -> true
            else -> false
        }

    fun normalizeReason(raw: String): String =
        raw.trim(::isBlankReasonChar).replace(BLANK_REASON_CHAR_REGEX, " ")
}

/**
 * Synchronous write-boundary guard evaluated immediately before handing a remote write to the
 * Firebase SDK (after every suspension point such as pre-write server reads). Kept as a functional
 * interface on [OrderTransitionRequest] so [com.example.foodapp.domain.repository.OrderRepository]
 * stays decoupled from [com.example.foodapp.domain.session.UserSessionManager] without DI cycles.
 */
fun interface SessionWriteGuard {
    fun isWriteStillAuthorized(): Boolean
}

data class OrderTransitionRequest(
    val orderId: String,
    val expectedFromStatus: OrderStatus,
    val targetStatus: OrderStatus,
    val actorUid: String,
    val actorRole: UserRole,
    val reason: String = "",
    val expectedSessionGeneration: Long? = null,
    val sessionWriteGuard: SessionWriteGuard? = null,
)

sealed interface OrderTransitionResult {
    data class Success(val updatedOrder: Order) : OrderTransitionResult

    /**
     * Server order is no longer in `expectedFromStatus` (e.g., concurrent Customer cancel vs Admin
     * confirm, two Admins acting simultaneously, or double-click after completion).
     */
    data class Conflict(val currentOrder: Order?, val detail: String? = null) :
        OrderTransitionResult

    data class InvalidTransition(val detail: String) : OrderTransitionResult

    data class ValidationError(@StringRes val messageResId: Int) : OrderTransitionResult

    data object Unauthorized : OrderTransitionResult

    data object Offline : OrderTransitionResult

    data class Failure(val code: OrderErrorCode, val detail: String? = null) :
        OrderTransitionResult
}

data class NotificationReadKey(val orderId: String, val eventId: String)

data class OrderNotificationItem(
    val orderId: String,
    val eventId: String,
    val status: OrderStatus,
    val actorUid: String,
    val actorRole: UserRole,
    val timestamp: Long,
    val reason: String,
    val orderTotalVnd: Long,
    val isRead: Boolean,
) {
    val stableId: String
        get() = "$orderId:$eventId"
}
