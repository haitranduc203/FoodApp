package com.example.foodapp.domain.usecase

import com.example.foodapp.R
import com.example.foodapp.domain.model.OrderStatus
import com.example.foodapp.domain.model.OrderTransitionRequest
import com.example.foodapp.domain.model.OrderTransitionResult
import com.example.foodapp.domain.model.OrderTransitionRules
import com.example.foodapp.domain.model.UserRole
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.repository.OrderRepository
import com.example.foodapp.domain.session.UserSessionManager
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Coordinates validated, role-enforced, concurrency-safe order status transitions for both Customer
 * (`PENDING -> CANCELLED`) and Admin (`CONFIRMED`, `REJECTED`, `PREPARING`, `DELIVERING`,
 * `COMPLETED + PAID`, `CANCELLED`, `DELIVERY_FAILED`).
 */
@Singleton
class UpdateOrderStatusUseCase
@Inject
constructor(
    private val orderRepository: OrderRepository,
    private val userSessionManager: UserSessionManager,
) {
    private val inFlightMutex = Mutex()
    private val activeOrderIds = HashSet<String>()

    suspend operator fun invoke(
        orderId: String,
        expectedFromStatus: OrderStatus,
        targetStatus: OrderStatus,
        rawReason: String = "",
        expectedActorUid: String? = null,
        expectedActorRole: UserRole? = null,
        expectedSessionGeneration: Long? = null,
    ): OrderTransitionResult {
        val cleanOrderId = orderId.trim()
        if (cleanOrderId.isEmpty()) {
            return OrderTransitionResult.InvalidTransition("Blank orderId")
        }

        val sessionBefore = userSessionManager.sessionState.value
        val (actorUid, actorRole) =
            when (sessionBefore) {
                is UserSessionState.Customer -> sessionBefore.user.uid to UserRole.CUSTOMER
                is UserSessionState.Admin -> sessionBefore.user.uid to UserRole.ADMIN
                else -> return OrderTransitionResult.Unauthorized
            }
        val genBefore = userSessionManager.currentSessionGeneration

        if (
            (expectedActorUid != null && actorUid != expectedActorUid.trim()) ||
                (expectedActorRole != null && actorRole != expectedActorRole) ||
                (expectedSessionGeneration != null && genBefore != expectedSessionGeneration)
        ) {
            return OrderTransitionResult.Unauthorized
        }

        if (!OrderTransitionRules.isValidTransition(expectedFromStatus, targetStatus, actorRole)) {
            return OrderTransitionResult.InvalidTransition(
                "Role $actorRole cannot transition $expectedFromStatus -> $targetStatus"
            )
        }

        val normalizedReason = OrderTransitionRules.normalizeReason(rawReason)
        if (OrderTransitionRules.requiresReason(targetStatus)) {
            if (normalizedReason.isEmpty()) {
                return OrderTransitionResult.ValidationError(R.string.order_reason_required_error)
            }
            if (normalizedReason.length > OrderTransitionRules.MAX_REASON_LENGTH) {
                return OrderTransitionResult.ValidationError(R.string.order_reason_too_long_error)
            }
        } else if (normalizedReason.length > OrderTransitionRules.MAX_REASON_LENGTH) {
            return OrderTransitionResult.ValidationError(R.string.order_reason_too_long_error)
        }

        val acquired =
            inFlightMutex.withLock {
                if (activeOrderIds.contains(cleanOrderId)) {
                    false
                } else {
                    activeOrderIds.add(cleanOrderId)
                    true
                }
            }
        if (!acquired) {
            return OrderTransitionResult.Conflict(
                currentOrder = null,
                detail = "Transition already in progress for $cleanOrderId",
            )
        }

        return try {
            // Re-verify session & role right before invoking RTDB transaction
            if (!isSessionStillAuthorized(actorUid, actorRole, genBefore)) {
                return OrderTransitionResult.Unauthorized
            }

            val result =
                orderRepository.transitionOrderStatus(
                    OrderTransitionRequest(
                        orderId = cleanOrderId,
                        expectedFromStatus = expectedFromStatus,
                        targetStatus = targetStatus,
                        actorUid = actorUid,
                        actorRole = actorRole,
                        reason = normalizedReason,
                    )
                )

            if (!isSessionStillAuthorized(actorUid, actorRole, genBefore)) {
                return OrderTransitionResult.Unauthorized
            }
            result
        } finally {
            inFlightMutex.withLock { activeOrderIds.remove(cleanOrderId) }
        }
    }

    private fun isSessionStillAuthorized(
        expectedUid: String,
        expectedRole: UserRole,
        expectedGen: Long,
    ): Boolean {
        if (userSessionManager.currentSessionGeneration != expectedGen) return false
        return when (val current = userSessionManager.sessionState.value) {
            is UserSessionState.Customer ->
                expectedRole == UserRole.CUSTOMER && current.user.uid == expectedUid
            is UserSessionState.Admin ->
                expectedRole == UserRole.ADMIN && current.user.uid == expectedUid
            else -> false
        }
    }
}
