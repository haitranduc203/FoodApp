package com.example.foodapp.domain.usecase

import com.example.foodapp.domain.model.CartItem
import com.example.foodapp.domain.model.CartOwner
import com.example.foodapp.domain.model.DeliveryAddressSnapshot
import com.example.foodapp.domain.model.OrderCreateTransactionResult
import com.example.foodapp.domain.model.OrderErrorCode
import com.example.foodapp.domain.model.PaymentMethod
import com.example.foodapp.domain.model.PendingCheckout
import com.example.foodapp.domain.model.PendingCheckoutFinalizeResult
import com.example.foodapp.domain.model.PendingCheckoutPrepareResult
import com.example.foodapp.domain.model.PendingCheckoutState
import com.example.foodapp.domain.model.PendingCheckoutStorageResult
import com.example.foodapp.domain.model.ServerCancellationTombstoneResult
import com.example.foodapp.domain.model.ServerOrderLookupResult
import com.example.foodapp.domain.model.UserAddress
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.repository.CartRepository
import com.example.foodapp.domain.repository.FoodRepository
import com.example.foodapp.domain.repository.OrderRepository
import com.example.foodapp.domain.session.UserSessionManager
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Immutable session identity captured at the moment a checkout action is initiated. */
data class CheckoutSessionContext(val uid: String, val sessionGeneration: Long)

/**
 * Immutable checkout submission request binding the initiating Customer session, stable
 * confirmation [requestId], delivery address, order note, and customer-acknowledged quote snapshot.
 */
data class CheckoutSubmitRequest(
    val session: CheckoutSessionContext,
    val requestId: String,
    val selectedAddress: UserAddress?,
    val orderNote: String,
    val acknowledgedQuote: CheckoutQuote?,
    val paymentMethod: PaymentMethod = PaymentMethod.COD,
)

/** Immutable pending checkout recovery request bound to the initiating session and orderId. */
data class CheckoutRecoveryRequest(
    val session: CheckoutSessionContext,
    val expectedOrderId: String? = null,
    val acceptedNewQuote: CheckoutQuote? = null,
)

/** Immutable pending checkout cancellation request bound to the initiating session and orderId. */
data class CheckoutCancelRequest(
    val session: CheckoutSessionContext,
    val expectedOrderId: String? = null,
)

sealed interface CheckoutSubmitOutcome {
    data class Online(
        val state: String,
        val url: String? = null,
        val zpTransToken: String? = null,
        val expiresAtMillis: Long? = null,
        val detailMessage: String? = null,
    ) : CheckoutSubmitOutcome

    /** Server confirmed order creation and Room cart deduction committed atomically. */
    data class Success(val orderId: String) : CheckoutSubmitOutcome

    /** Pre-submit validation blocked checkout (no PendingCheckout or Firebase write occurred). */
    data class ValidationBlocked(val reasons: List<CheckoutBlockReason>) : CheckoutSubmitOutcome

    /**
     * Live prices, quantities, items, notes, or shipping fee drifted; customer must confirm the new
     * quote before submitting.
     */
    data class QuoteChanged(val newQuote: CheckoutQuote, val changes: List<QuoteChangeDetail>) :
        CheckoutSubmitOutcome

    /**
     * Order submission or server check ended inconclusively (offline/timeout/permission/error).
     * PendingCheckout remains durably stored in Room for safe recovery with the same `orderId`.
     */
    data class VerificationPending(val orderId: String, val errorCode: OrderErrorCode) :
        CheckoutSubmitOutcome

    /**
     * Server confirmed `Orders/{orderId}` exists and matches, but Room finalization failed.
     * Customer must retry local cleanup (never re-submits to Firebase).
     */
    data class LocalCleanupPending(val orderId: String) : CheckoutSubmitOutcome

    /**
     * During recovery, server authoritatively confirmed `Orders/{orderId}` does NOT exist, but live
     * prices/shipping/items changed compared to the original PendingCheckout snapshot.
     */
    data class RecoveryQuoteChanged(
        val orderId: String,
        val oldQuote: CheckoutQuote,
        val newQuote: CheckoutQuote,
        val changes: List<QuoteChangeDetail>,
    ) : CheckoutSubmitOutcome

    /**
     * During recovery, server authoritatively confirmed `Orders/{orderId}` does NOT exist, and live
     * validation is currently blocked (e.g., store closed or item went out of stock).
     */
    data class RecoveryBlockedAfterServerNotFound(
        val orderId: String,
        val reasons: List<CheckoutBlockReason>,
    ) : CheckoutSubmitOutcome

    /**
     * Server returned an existing order at `Orders/{orderId}` whose owner/content did not match.
     */
    data class OrderConflictMismatch(val orderId: String) : CheckoutSubmitOutcome

    /** Local Room read/write failed before order submission. */
    data object RoomStorageError : CheckoutSubmitOutcome

    /** Active session is no longer the same Customer session that initiated the action. */
    data object SessionChanged : CheckoutSubmitOutcome

    /**
     * Another distinct checkout submission for the same Customer session is already in progress.
     */
    data object SubmissionAlreadyInProgress : CheckoutSubmitOutcome

    /** No active pending checkout exists for the current customer. */
    data object NoActivePendingCheckout : CheckoutSubmitOutcome
}

sealed interface CheckoutCancelOutcome {
    data class Cancelled(val orderId: String) : CheckoutCancelOutcome

    data object AlreadyCleared : CheckoutCancelOutcome

    /** Server confirmed the order already exists; finalized locally instead of cancelling. */
    data class ActuallyConfirmed(val orderId: String) : CheckoutCancelOutcome

    /** Server confirmed the order exists, but local Room cleanup still needs retry. */
    data class LocalCleanupPending(val orderId: String) : CheckoutCancelOutcome

    /** Refused to cancel because server state could not be verified as NotFound. */
    data class CannotVerifyServer(val orderId: String, val errorCode: OrderErrorCode) :
        CheckoutCancelOutcome

    data class OrderConflictMismatch(val orderId: String) : CheckoutCancelOutcome

    data object StorageError : CheckoutCancelOutcome

    data object SessionChanged : CheckoutCancelOutcome
}

/**
 * Singleton coordinator enforcing session-isolated, single-flight, idempotent COD checkout creation
 * and recovery (TC09, TC10, TC22, TC25) across configuration changes, double-clicks, concurrent
 * submissions, cart mutations, process death, and account switches.
 */
@Singleton
class CheckoutCoordinator
internal constructor(
    private val orderRepository: OrderRepository,
    private val cartRepository: CartRepository,
    private val foodRepository: FoodRepository,
    private val userSessionManager: UserSessionManager,
    private val validateCheckoutUseCase: ValidateCheckoutUseCase,
    private val orderIdGenerator: () -> String,
    private val clockMillis: () -> Long,
    private val payOnline: suspend (PendingCheckout, String) -> CheckoutSubmitOutcome.Online =
        SandboxGateway::request,
) {

    @Inject
    constructor(
        orderRepository: OrderRepository,
        cartRepository: CartRepository,
        foodRepository: FoodRepository,
        userSessionManager: UserSessionManager,
        validateCheckoutUseCase: ValidateCheckoutUseCase,
    ) : this(
        orderRepository = orderRepository,
        cartRepository = cartRepository,
        foodRepository = foodRepository,
        userSessionManager = userSessionManager,
        validateCheckoutUseCase = validateCheckoutUseCase,
        orderIdGenerator = { UUID.randomUUID().toString() },
        clockMillis = System::currentTimeMillis,
    )

    private data class ActiveSubmissionFlight(
        val uid: String,
        val sessionGeneration: Long,
        val requestId: String,
        val intentSignature: String,
        val resultDeferred: CompletableDeferred<CheckoutSubmitOutcome>,
    )

    private val checkoutMutex = Mutex()
    private val flightLock = Any()
    private val activeFlightsBySession = HashMap<CheckoutSessionContext, ActiveSubmissionFlight>()

    private val _inProgressUid = MutableStateFlow<String?>(null)
    val inProgressUid: StateFlow<String?> = _inProgressUid.asStateFlow()

    /**
     * Backward-compatible entry point that synchronously captures the initiating Customer session
     * (UID + generation) BEFORE any suspension or mutex acquisition, preventing queued requests
     * from ever executing under a different account or post-logout session.
     */
    suspend fun placeOrder(
        selectedAddress: UserAddress?,
        orderNote: String,
        acknowledgedQuote: CheckoutQuote?,
        requestId: String = "",
    ): CheckoutSubmitOutcome {
        val session = currentCustomerContext() ?: return CheckoutSubmitOutcome.SessionChanged
        return placeOrder(
            CheckoutSubmitRequest(
                session = session,
                requestId = requestId,
                selectedAddress = selectedAddress,
                orderNote = orderNote,
                acknowledgedQuote = acknowledgedQuote,
            )
        )
    }

    suspend fun placeOrder(request: CheckoutSubmitRequest): CheckoutSubmitOutcome {
        val uid = request.session.uid.trim()
        val requestGen = request.session.sessionGeneration
        val cleanRequestId = request.requestId.trim()
        if (uid.isEmpty() || !isCustomerSessionStillCurrent(uid, requestGen)) {
            return CheckoutSubmitOutcome.SessionChanged
        }

        val intentSignature =
            computeIntentSignature(
                uid = uid,
                selectedAddress = request.selectedAddress,
                orderNote = request.orderNote,
                acknowledgedQuote = request.acknowledgedQuote,
            ) + request.paymentMethod.name

        val sessionKey = CheckoutSessionContext(uid = uid, sessionGeneration = requestGen)

        // Single-flight gate BEFORE checkoutMutex, scoped per (uid, sessionGeneration):
        // - Even when another session currently holds checkoutMutex, the first caller for
        //   (uid, sessionGeneration) registers and owns its session flight BEFORE touching the
        //   mutex.
        // - Concurrent duplicate callers for the SAME (uid, sessionGeneration) and same intent
        //   (matching requestId OR matching immutable intentSignature) join that flight and await
        //   OUTSIDE checkoutMutex — NEVER creating a second order and NEVER forming a wait cycle.
        // - Only the coroutine that owns the flight enters checkoutMutex.withLock.
        var joinedDeferred: CompletableDeferred<CheckoutSubmitOutcome>? = null
        var ownedFlight: ActiveSubmissionFlight? = null
        var rejectedAsConcurrentDifferent = false

        synchronized(flightLock) {
            val existing = activeFlightsBySession[sessionKey]
            if (existing != null) {
                val isSameIntent =
                    (cleanRequestId.isNotEmpty() && existing.requestId == cleanRequestId) ||
                        existing.intentSignature == intentSignature
                if (isSameIntent) {
                    joinedDeferred = existing.resultDeferred
                } else {
                    rejectedAsConcurrentDifferent = true
                }
            } else {
                val created =
                    ActiveSubmissionFlight(
                        uid = uid,
                        sessionGeneration = requestGen,
                        requestId = cleanRequestId,
                        intentSignature = intentSignature,
                        resultDeferred = CompletableDeferred(),
                    )
                activeFlightsBySession[sessionKey] = created
                ownedFlight = created
            }
        }

        if (rejectedAsConcurrentDifferent) {
            return if (isCustomerSessionStillCurrent(uid, requestGen)) {
                CheckoutSubmitOutcome.SubmissionAlreadyInProgress
            } else {
                CheckoutSubmitOutcome.SessionChanged
            }
        }

        joinedDeferred?.let { deferred ->
            val outcome = deferred.await()
            return if (isCustomerSessionStillCurrent(uid, requestGen)) {
                outcome
            } else {
                CheckoutSubmitOutcome.SessionChanged
            }
        }

        val flight = checkNotNull(ownedFlight)
        return try {
            val outcome =
                checkoutMutex.withLock {
                    if (!isCustomerSessionStillCurrent(uid, requestGen)) {
                        return@withLock CheckoutSubmitOutcome.SessionChanged
                    }
                    executePlaceOrderLocked(
                        request = request,
                        uid = uid,
                        requestGen = requestGen,
                        cleanRequestId = cleanRequestId,
                    )
                }
            flight.resultDeferred.complete(outcome)
            outcome
        } catch (e: CancellationException) {
            val fallback =
                if (isCustomerSessionStillCurrent(uid, requestGen)) {
                    CheckoutSubmitOutcome.SubmissionAlreadyInProgress
                } else {
                    CheckoutSubmitOutcome.SessionChanged
                }
            flight.resultDeferred.complete(fallback)
            throw e
        } catch (t: Throwable) {
            flight.resultDeferred.complete(CheckoutSubmitOutcome.RoomStorageError)
            throw t
        } finally {
            synchronized(flightLock) {
                if (activeFlightsBySession[sessionKey] === flight) {
                    activeFlightsBySession.remove(sessionKey)
                }
            }
        }
    }

    private suspend fun executePlaceOrderLocked(
        request: CheckoutSubmitRequest,
        uid: String,
        requestGen: Long,
        cleanRequestId: String,
    ): CheckoutSubmitOutcome {
        if (!isCustomerSessionStillCurrent(uid, requestGen)) {
            return CheckoutSubmitOutcome.SessionChanged
        }

        _inProgressUid.value = uid
        try {
            // 1. Durable idempotency check by stable requestId: if this confirmation intent already
            // completed earlier (even after flight ended or across process death), return that
            // exact orderId without creating a duplicate order or deducting newly added cart items.
            if (cleanRequestId.isNotEmpty()) {
                when (
                    val byReq = orderRepository.getPendingCheckoutByRequestId(uid, cleanRequestId)
                ) {
                    is PendingCheckoutStorageResult.StorageError ->
                        return CheckoutSubmitOutcome.RoomStorageError
                    is PendingCheckoutStorageResult.Success -> {
                        val prior = byReq.value
                        if (prior != null) {
                            if (prior.state == PendingCheckoutState.COMPLETED) {
                                return if (isCustomerSessionStillCurrent(uid, requestGen)) {
                                    CheckoutSubmitOutcome.Success(prior.orderId)
                                } else {
                                    CheckoutSubmitOutcome.SessionChanged
                                }
                            }
                            if (prior.state.isActive) {
                                return recoverActivePendingLocked(
                                    pending = prior,
                                    uid = uid,
                                    requestGen = requestGen,
                                    acceptedNewQuote = null,
                                )
                            }
                        }
                    }
                }
            }

            // 2. Check for any existing active PendingCheckout for this UID.
            when (val activeRes = orderRepository.getActivePendingCheckout(uid)) {
                is PendingCheckoutStorageResult.StorageError ->
                    return CheckoutSubmitOutcome.RoomStorageError
                is PendingCheckoutStorageResult.Success -> {
                    val existing = activeRes.value
                    if (existing != null) {
                        return recoverActivePendingLocked(
                            pending = existing,
                            uid = uid,
                            requestGen = requestGen,
                            acceptedNewQuote = null,
                        )
                    }
                }
            }

            if (!isCustomerSessionStillCurrent(uid, requestGen)) {
                return CheckoutSubmitOutcome.SessionChanged
            }

            val cartItems =
                try {
                    cartRepository.getCartSnapshot(CartOwner.Account(uid))
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    return CheckoutSubmitOutcome.RoomStorageError
                }

            if (!isCustomerSessionStillCurrent(uid, requestGen)) {
                return CheckoutSubmitOutcome.SessionChanged
            }

            val validation =
                validateCheckoutUseCase(
                    CheckoutValidationInput(
                        sessionState = userSessionManager.sessionState.value,
                        cartIsolationState = userSessionManager.cartIsolationState.value,
                        cartItems = cartItems,
                        categoriesState = foodRepository.categoriesState.value,
                        foodsState = foodRepository.foodsState.value,
                        invalidFoodIds = foodRepository.invalidFoodIds.value,
                        menuSyncState = foodRepository.menuSyncState.value,
                        isAppInForeground = foodRepository.isAppInForeground.value,
                        storeSettingsState = foodRepository.storeSettingsState.value,
                        estimatedServerNowMillis = estimatedServerNowMillisOrNull(),
                        selectedAddress = request.selectedAddress,
                        orderNote = request.orderNote,
                        acknowledgedQuote = request.acknowledgedQuote,
                    )
                )

            val readyQuote =
                when (validation) {
                    is CheckoutValidationResult.Blocked ->
                        return CheckoutSubmitOutcome.ValidationBlocked(validation.reasons)
                    is CheckoutValidationResult.RequiresQuoteReconfirmation ->
                        return CheckoutSubmitOutcome.QuoteChanged(
                            newQuote = validation.newQuote,
                            changes = validation.changes,
                        )
                    is CheckoutValidationResult.Ready -> validation.quote
                }

            val validAddress =
                request.selectedAddress
                    ?: return CheckoutSubmitOutcome.ValidationBlocked(
                        listOf(CheckoutBlockReason.MissingOrInvalidAddress)
                    )
            val addressSnapshot =
                DeliveryAddressSnapshot(
                    addressId = validAddress.id.trim(),
                    recipientName = validAddress.recipientName.trim(),
                    phone = validAddress.phone.trim(),
                    addressLine = validAddress.addressLine.trim(),
                    note = validAddress.note.trim(),
                )
            val orderId = orderIdGenerator()
            val newPending =
                readyQuote.toPendingCheckout(
                    paymentMethod = request.paymentMethod,
                    orderId = orderId,
                    uid = uid,
                    address = addressSnapshot,
                    orderNote = request.orderNote,
                    nowMillis = clockMillis(),
                    state = PendingCheckoutState.PREPARED,
                    requestId = cleanRequestId,
                )

            if (!isCustomerSessionStillCurrent(uid, requestGen)) {
                return CheckoutSubmitOutcome.SessionChanged
            }

            val preparedPending =
                when (val prep = orderRepository.preparePendingCheckout(newPending)) {
                    is PendingCheckoutPrepareResult.Created -> prep.pendingCheckout
                    is PendingCheckoutPrepareResult.AlreadyCompletedForRequest ->
                        return if (isCustomerSessionStillCurrent(uid, requestGen)) {
                            CheckoutSubmitOutcome.Success(prep.orderId)
                        } else {
                            CheckoutSubmitOutcome.SessionChanged
                        }
                    is PendingCheckoutPrepareResult.ExistingActive ->
                        return recoverActivePendingLocked(
                            pending = prep.pendingCheckout,
                            uid = uid,
                            requestGen = requestGen,
                            acceptedNewQuote = null,
                        )
                    is PendingCheckoutPrepareResult.StorageError ->
                        return CheckoutSubmitOutcome.RoomStorageError
                }

            if (!isCustomerSessionStillCurrent(uid, requestGen)) {
                withContext(NonCancellable) {
                    orderRepository.updatePendingCheckoutState(
                        uid = uid,
                        orderId = preparedPending.orderId,
                        newState = PendingCheckoutState.VERIFICATION_REQUIRED,
                        lastErrorCode = OrderErrorCode.UNAUTHENTICATED.name,
                    )
                }
                return CheckoutSubmitOutcome.SessionChanged
            }

            if (preparedPending.paymentMethod == PaymentMethod.ZALOPAY)
                return online(preparedPending, requestGen)
            return submitAndFinalizeLocked(
                pending = preparedPending,
                uid = uid,
                requestGen = requestGen,
                isRecovery = false,
            )
        } finally {
            _inProgressUid.value = null
        }
    }

    suspend fun recoverPendingCheckout(
        acceptedNewQuote: CheckoutQuote? = null,
        expectedOrderId: String? = null,
    ): CheckoutSubmitOutcome {
        val session = currentCustomerContext() ?: return CheckoutSubmitOutcome.SessionChanged
        return recoverPendingCheckout(
            CheckoutRecoveryRequest(
                session = session,
                expectedOrderId = expectedOrderId,
                acceptedNewQuote = acceptedNewQuote,
            )
        )
    }

    suspend fun recoverPendingCheckout(request: CheckoutRecoveryRequest): CheckoutSubmitOutcome {
        val uid = request.session.uid.trim()
        val requestGen = request.session.sessionGeneration
        if (uid.isEmpty() || !isCustomerSessionStillCurrent(uid, requestGen)) {
            return CheckoutSubmitOutcome.SessionChanged
        }

        return checkoutMutex.withLock {
            if (!isCustomerSessionStillCurrent(uid, requestGen)) {
                return@withLock CheckoutSubmitOutcome.SessionChanged
            }

            _inProgressUid.value = uid
            try {
                val activePending =
                    when (val res = orderRepository.getActivePendingCheckout(uid)) {
                        is PendingCheckoutStorageResult.StorageError ->
                            return@withLock CheckoutSubmitOutcome.RoomStorageError
                        is PendingCheckoutStorageResult.Success ->
                            res.value
                                ?: return@withLock CheckoutSubmitOutcome.NoActivePendingCheckout
                    }
                val expectedOrderId = request.expectedOrderId?.trim()?.takeIf { it.isNotEmpty() }
                if (expectedOrderId != null && activePending.orderId != expectedOrderId) {
                    return@withLock CheckoutSubmitOutcome.NoActivePendingCheckout
                }
                recoverActivePendingLocked(
                    pending = activePending,
                    uid = uid,
                    requestGen = requestGen,
                    acceptedNewQuote = request.acceptedNewQuote,
                )
            } finally {
                _inProgressUid.value = null
            }
        }
    }

    suspend fun cancelUncreatedPendingCheckout(
        expectedOrderId: String? = null
    ): CheckoutCancelOutcome {
        val session = currentCustomerContext() ?: return CheckoutCancelOutcome.SessionChanged
        return cancelUncreatedPendingCheckout(
            CheckoutCancelRequest(session = session, expectedOrderId = expectedOrderId)
        )
    }

    suspend fun cancelUncreatedPendingCheckout(
        request: CheckoutCancelRequest
    ): CheckoutCancelOutcome {
        val uid = request.session.uid.trim()
        val requestGen = request.session.sessionGeneration
        if (uid.isEmpty() || !isCustomerSessionStillCurrent(uid, requestGen)) {
            return CheckoutCancelOutcome.SessionChanged
        }

        return checkoutMutex.withLock {
            if (!isCustomerSessionStillCurrent(uid, requestGen)) {
                return@withLock CheckoutCancelOutcome.SessionChanged
            }

            _inProgressUid.value = uid
            try {
                val activePending =
                    when (val res = orderRepository.getActivePendingCheckout(uid)) {
                        is PendingCheckoutStorageResult.StorageError ->
                            return@withLock CheckoutCancelOutcome.StorageError
                        is PendingCheckoutStorageResult.Success ->
                            res.value ?: return@withLock CheckoutCancelOutcome.AlreadyCleared
                    }
                val expectedOrderId = request.expectedOrderId?.trim()?.takeIf { it.isNotEmpty() }
                if (expectedOrderId != null && activePending.orderId != expectedOrderId) {
                    return@withLock CheckoutCancelOutcome.AlreadyCleared
                }

                if (activePending.state == PendingCheckoutState.CONFIRMED_PENDING_LOCAL_CLEANUP) {
                    if (!isCustomerSessionStillCurrent(uid, requestGen)) {
                        return@withLock CheckoutCancelOutcome.SessionChanged
                    }
                    return@withLock when (
                        finalizeLocalCartAndCompleteLocked(uid, activePending.orderId)
                    ) {
                        is CheckoutSubmitOutcome.Success ->
                            CheckoutCancelOutcome.ActuallyConfirmed(activePending.orderId)
                        is CheckoutSubmitOutcome.LocalCleanupPending ->
                            CheckoutCancelOutcome.LocalCleanupPending(activePending.orderId)
                        else -> CheckoutCancelOutcome.StorageError
                    }
                }

                when (val lookup = orderRepository.verifyOrderOnServer(activePending)) {
                    is ServerOrderLookupResult.ConfirmedMatch -> {
                        if (!isCustomerSessionStillCurrent(uid, requestGen)) {
                            withContext(NonCancellable) {
                                orderRepository.updatePendingCheckoutState(
                                    uid = uid,
                                    orderId = activePending.orderId,
                                    newState = PendingCheckoutState.CONFIRMED_PENDING_LOCAL_CLEANUP,
                                    lastErrorCode = null,
                                )
                            }
                            return@withLock CheckoutCancelOutcome.SessionChanged
                        }
                        when (finalizeLocalCartAndCompleteLocked(uid, activePending.orderId)) {
                            is CheckoutSubmitOutcome.Success ->
                                CheckoutCancelOutcome.ActuallyConfirmed(activePending.orderId)
                            is CheckoutSubmitOutcome.LocalCleanupPending ->
                                CheckoutCancelOutcome.LocalCleanupPending(activePending.orderId)
                            else -> CheckoutCancelOutcome.StorageError
                        }
                    }

                    is ServerOrderLookupResult.ConflictMismatch -> {
                        withContext(NonCancellable) {
                            orderRepository.updatePendingCheckoutState(
                                uid = uid,
                                orderId = activePending.orderId,
                                newState = PendingCheckoutState.VERIFICATION_REQUIRED,
                                lastErrorCode = OrderErrorCode.ORDER_CONFLICT_MISMATCH.name,
                            )
                        }
                        if (isCustomerSessionStillCurrent(uid, requestGen)) {
                            CheckoutCancelOutcome.OrderConflictMismatch(lookup.existingOrderId)
                        } else {
                            CheckoutCancelOutcome.SessionChanged
                        }
                    }

                    is ServerOrderLookupResult.Uncertain -> {
                        withContext(NonCancellable) {
                            orderRepository.updatePendingCheckoutState(
                                uid = uid,
                                orderId = activePending.orderId,
                                newState = PendingCheckoutState.VERIFICATION_REQUIRED,
                                lastErrorCode = lookup.code.name,
                            )
                        }
                        if (isCustomerSessionStillCurrent(uid, requestGen)) {
                            CheckoutCancelOutcome.CannotVerifyServer(
                                orderId = activePending.orderId,
                                errorCode = lookup.code,
                            )
                        } else {
                            CheckoutCancelOutcome.SessionChanged
                        }
                    }

                    ServerOrderLookupResult.ConfirmedNotFound -> {
                        if (!isCustomerSessionStillCurrent(uid, requestGen)) {
                            return@withLock CheckoutCancelOutcome.SessionChanged
                        }
                        if (activePending.paymentMethod == PaymentMethod.ZALOPAY) {
                            val result = payOnline(activePending, "cancel")
                            if (!isCustomerSessionStillCurrent(uid, requestGen))
                                return@withLock CheckoutCancelOutcome.SessionChanged
                            // A missing local gateway must not trap an unsent cart. The server's
                            // tombstone rule independently rejects cancellation of a reserved
                            // payment.
                            if (result.state !in setOf("CANCELLED", "UNKNOWN"))
                                return@withLock CheckoutCancelOutcome.CannotVerifyServer(
                                    activePending.orderId,
                                    OrderErrorCode.NETWORK_OR_OFFLINE,
                                )
                        }
                        // P2-01 / P2-03: NEVER bypass the atomic server-side cancellation
                        // tombstone (even for PREPARED rows). A point-in-time REST null alone does
                        // NOT rule out a delayed commit from an earlier attempt or interrupted
                        // reprice; we MUST unconditionally persist
                        // OrderCancellations/{uid}/{orderId} guarded by
                        // `!Orders/{orderId}.exists()`
                        // BEFORE clearing Room pending or reporting Cancelled.
                        when (
                            val tombstone =
                                orderRepository.writeCancellationTombstone(activePending)
                        ) {
                            ServerCancellationTombstoneResult.CreatedOrAlreadyExists -> Unit
                            ServerCancellationTombstoneResult.RejectedOrderMayExist -> {
                                // A delayed commit may have landed right before our tombstone;
                                // re-verify authoritatively on the server.
                                return@withLock when (
                                    val recheck = orderRepository.verifyOrderOnServer(activePending)
                                ) {
                                    is ServerOrderLookupResult.ConfirmedMatch -> {
                                        if (!isCustomerSessionStillCurrent(uid, requestGen)) {
                                            withContext(NonCancellable) {
                                                orderRepository.updatePendingCheckoutState(
                                                    uid = uid,
                                                    orderId = activePending.orderId,
                                                    newState =
                                                        PendingCheckoutState
                                                            .CONFIRMED_PENDING_LOCAL_CLEANUP,
                                                    lastErrorCode = null,
                                                )
                                            }
                                            CheckoutCancelOutcome.SessionChanged
                                        } else {
                                            when (
                                                finalizeLocalCartAndCompleteLocked(
                                                    uid,
                                                    activePending.orderId,
                                                )
                                            ) {
                                                is CheckoutSubmitOutcome.Success ->
                                                    CheckoutCancelOutcome.ActuallyConfirmed(
                                                        activePending.orderId
                                                    )
                                                is CheckoutSubmitOutcome.LocalCleanupPending ->
                                                    CheckoutCancelOutcome.LocalCleanupPending(
                                                        activePending.orderId
                                                    )
                                                else -> CheckoutCancelOutcome.StorageError
                                            }
                                        }
                                    }
                                    is ServerOrderLookupResult.ConflictMismatch -> {
                                        withContext(NonCancellable) {
                                            orderRepository.updatePendingCheckoutState(
                                                uid = uid,
                                                orderId = activePending.orderId,
                                                newState =
                                                    PendingCheckoutState.VERIFICATION_REQUIRED,
                                                lastErrorCode =
                                                    OrderErrorCode.ORDER_CONFLICT_MISMATCH.name,
                                            )
                                        }
                                        if (isCustomerSessionStillCurrent(uid, requestGen)) {
                                            CheckoutCancelOutcome.OrderConflictMismatch(
                                                recheck.existingOrderId
                                            )
                                        } else {
                                            CheckoutCancelOutcome.SessionChanged
                                        }
                                    }
                                    is ServerOrderLookupResult.Uncertain -> {
                                        withContext(NonCancellable) {
                                            orderRepository.updatePendingCheckoutState(
                                                uid = uid,
                                                orderId = activePending.orderId,
                                                newState =
                                                    PendingCheckoutState.VERIFICATION_REQUIRED,
                                                lastErrorCode = recheck.code.name,
                                            )
                                        }
                                        if (isCustomerSessionStillCurrent(uid, requestGen)) {
                                            CheckoutCancelOutcome.CannotVerifyServer(
                                                orderId = activePending.orderId,
                                                errorCode = recheck.code,
                                            )
                                        } else {
                                            CheckoutCancelOutcome.SessionChanged
                                        }
                                    }
                                    ServerOrderLookupResult.ConfirmedNotFound -> {
                                        withContext(NonCancellable) {
                                            orderRepository.updatePendingCheckoutState(
                                                uid = uid,
                                                orderId = activePending.orderId,
                                                newState =
                                                    PendingCheckoutState.VERIFICATION_REQUIRED,
                                                lastErrorCode =
                                                    OrderErrorCode.PERMISSION_DENIED.name,
                                            )
                                        }
                                        if (isCustomerSessionStillCurrent(uid, requestGen)) {
                                            CheckoutCancelOutcome.CannotVerifyServer(
                                                orderId = activePending.orderId,
                                                errorCode = OrderErrorCode.PERMISSION_DENIED,
                                            )
                                        } else {
                                            CheckoutCancelOutcome.SessionChanged
                                        }
                                    }
                                }
                            }
                            is ServerCancellationTombstoneResult.Error -> {
                                withContext(NonCancellable) {
                                    orderRepository.updatePendingCheckoutState(
                                        uid = uid,
                                        orderId = activePending.orderId,
                                        newState = PendingCheckoutState.VERIFICATION_REQUIRED,
                                        lastErrorCode = tombstone.code.name,
                                    )
                                }
                                return@withLock if (
                                    isCustomerSessionStillCurrent(uid, requestGen)
                                ) {
                                    CheckoutCancelOutcome.CannotVerifyServer(
                                        orderId = activePending.orderId,
                                        errorCode = tombstone.code,
                                    )
                                } else {
                                    CheckoutCancelOutcome.SessionChanged
                                }
                            }
                        }
                        if (!isCustomerSessionStillCurrent(uid, requestGen)) {
                            return@withLock CheckoutCancelOutcome.SessionChanged
                        }
                        when (
                            val cancelRes =
                                orderRepository.cancelUncreatedPendingCheckout(
                                    uid = uid,
                                    orderId = activePending.orderId,
                                )
                        ) {
                            is PendingCheckoutStorageResult.StorageError ->
                                CheckoutCancelOutcome.StorageError
                            is PendingCheckoutStorageResult.Success ->
                                if (cancelRes.value) {
                                    CheckoutCancelOutcome.Cancelled(activePending.orderId)
                                } else {
                                    CheckoutCancelOutcome.AlreadyCleared
                                }
                        }
                    }
                }
            } finally {
                _inProgressUid.value = null
            }
        }
    }

    private suspend fun recoverActivePendingLocked(
        pending: PendingCheckout,
        uid: String,
        requestGen: Long,
        acceptedNewQuote: CheckoutQuote?,
    ): CheckoutSubmitOutcome {
        if (pending.uid != uid || !isCustomerSessionStillCurrent(uid, requestGen)) {
            return CheckoutSubmitOutcome.SessionChanged
        }

        // If server already confirmed previously and only Room finalization failed, never hit
        // Firebase again.
        if (pending.state == PendingCheckoutState.CONFIRMED_PENDING_LOCAL_CLEANUP) {
            return finalizeLocalCartAndCompleteLocked(uid = uid, orderId = pending.orderId)
        }

        return when (val lookup = orderRepository.verifyOrderOnServer(pending)) {
            is ServerOrderLookupResult.ConfirmedMatch -> {
                if (!isCustomerSessionStillCurrent(uid, requestGen)) {
                    withContext(NonCancellable) {
                        orderRepository.updatePendingCheckoutState(
                            uid = uid,
                            orderId = pending.orderId,
                            newState = PendingCheckoutState.CONFIRMED_PENDING_LOCAL_CLEANUP,
                            lastErrorCode = null,
                        )
                    }
                    return CheckoutSubmitOutcome.SessionChanged
                }
                finalizeLocalCartAndCompleteLocked(uid = uid, orderId = pending.orderId)
            }

            is ServerOrderLookupResult.ConflictMismatch -> {
                withContext(NonCancellable) {
                    orderRepository.updatePendingCheckoutState(
                        uid = uid,
                        orderId = pending.orderId,
                        newState = PendingCheckoutState.VERIFICATION_REQUIRED,
                        lastErrorCode = OrderErrorCode.ORDER_CONFLICT_MISMATCH.name,
                    )
                }
                if (isCustomerSessionStillCurrent(uid, requestGen)) {
                    CheckoutSubmitOutcome.OrderConflictMismatch(lookup.existingOrderId)
                } else {
                    CheckoutSubmitOutcome.SessionChanged
                }
            }

            is ServerOrderLookupResult.Uncertain -> {
                withContext(NonCancellable) {
                    orderRepository.updatePendingCheckoutState(
                        uid = uid,
                        orderId = pending.orderId,
                        newState = PendingCheckoutState.VERIFICATION_REQUIRED,
                        lastErrorCode = lookup.code.name,
                    )
                }
                if (isCustomerSessionStillCurrent(uid, requestGen)) {
                    CheckoutSubmitOutcome.VerificationPending(
                        orderId = pending.orderId,
                        errorCode = lookup.code,
                    )
                } else {
                    CheckoutSubmitOutcome.SessionChanged
                }
            }

            ServerOrderLookupResult.ConfirmedNotFound -> {
                if (!isCustomerSessionStillCurrent(uid, requestGen)) {
                    return CheckoutSubmitOutcome.SessionChanged
                }
                if (pending.paymentMethod == PaymentMethod.ZALOPAY)
                    return online(pending, requestGen)
                val oldQuote = ValidateCheckoutUseCase.fromPendingCheckout(pending)
                val pendingCartItems =
                    pending.items.map { item ->
                        CartItem(
                            id = item.cartItemId,
                            foodId = item.foodId,
                            foodName = item.foodName,
                            imagePath = item.imagePath,
                            unitPriceVnd = item.unitPriceVnd,
                            quantity = item.quantity,
                            note = item.normalizedNote,
                            owner = CartOwner.Account(uid),
                        )
                    }
                val pendingAddressAsUserAddress =
                    UserAddress(
                        id = pending.deliveryAddress.addressId,
                        recipientName = pending.deliveryAddress.recipientName,
                        phone = pending.deliveryAddress.phone,
                        addressLine = pending.deliveryAddress.addressLine,
                        note = pending.deliveryAddress.note,
                    )
                val revalidation =
                    validateCheckoutUseCase(
                        CheckoutValidationInput(
                            sessionState = userSessionManager.sessionState.value,
                            cartIsolationState = userSessionManager.cartIsolationState.value,
                            cartItems = pendingCartItems,
                            categoriesState = foodRepository.categoriesState.value,
                            foodsState = foodRepository.foodsState.value,
                            invalidFoodIds = foodRepository.invalidFoodIds.value,
                            menuSyncState = foodRepository.menuSyncState.value,
                            isAppInForeground = foodRepository.isAppInForeground.value,
                            storeSettingsState = foodRepository.storeSettingsState.value,
                            estimatedServerNowMillis = estimatedServerNowMillisOrNull(),
                            selectedAddress = pendingAddressAsUserAddress,
                            orderNote = pending.orderNote,
                            acknowledgedQuote = acceptedNewQuote ?: oldQuote,
                        )
                    )

                when (revalidation) {
                    is CheckoutValidationResult.Blocked -> {
                        orderRepository.updatePendingCheckoutState(
                            uid = uid,
                            orderId = pending.orderId,
                            newState = PendingCheckoutState.VERIFICATION_REQUIRED,
                            lastErrorCode = null,
                        )
                        CheckoutSubmitOutcome.RecoveryBlockedAfterServerNotFound(
                            orderId = pending.orderId,
                            reasons = revalidation.reasons,
                        )
                    }

                    is CheckoutValidationResult.RequiresQuoteReconfirmation -> {
                        orderRepository.updatePendingCheckoutState(
                            uid = uid,
                            orderId = pending.orderId,
                            newState = PendingCheckoutState.VERIFICATION_REQUIRED,
                            lastErrorCode = null,
                        )
                        CheckoutSubmitOutcome.RecoveryQuoteChanged(
                            orderId = pending.orderId,
                            oldQuote = oldQuote,
                            newQuote = revalidation.newQuote,
                            changes = revalidation.changes,
                        )
                    }

                    is CheckoutValidationResult.Ready -> {
                        // Never regress an already-dispatched pending checkout back to PREPARED
                        // when repricing; keep VERIFICATION_REQUIRED so an interrupted SUBMITTING
                        // transition or process death never loses dispatch history.
                        val nextPending =
                            revalidation.quote.toPendingCheckout(
                                orderId = pending.orderId,
                                uid = uid,
                                address = pending.deliveryAddress,
                                orderNote = pending.orderNote,
                                nowMillis = clockMillis(),
                                state = PendingCheckoutState.VERIFICATION_REQUIRED,
                                requestId = pending.requestId,
                            )
                        val pendingToSubmit =
                            if (nextPending.contentFingerprint != pending.contentFingerprint) {
                                when (
                                    val updated =
                                        orderRepository.updatePendingCheckoutSnapshot(nextPending)
                                ) {
                                    is PendingCheckoutStorageResult.StorageError ->
                                        return CheckoutSubmitOutcome.RoomStorageError
                                    is PendingCheckoutStorageResult.Success -> updated.value
                                }
                            } else {
                                pending
                            }
                        submitAndFinalizeLocked(
                            pending = pendingToSubmit,
                            uid = uid,
                            requestGen = requestGen,
                            isRecovery = true,
                        )
                    }
                }
            }
        }
    }

    suspend fun verifyOnlinePendingStatus(request: CheckoutRecoveryRequest): CheckoutSubmitOutcome {
        val uid = request.session.uid
        val requestGen = request.session.sessionGeneration
        if (!isCustomerSessionStillCurrent(uid, requestGen)) {
            return CheckoutSubmitOutcome.SessionChanged
        }
        return checkoutMutex.withLock {
            if (!isCustomerSessionStillCurrent(uid, requestGen)) {
                return@withLock CheckoutSubmitOutcome.SessionChanged
            }
            val activePending =
                when (val read = orderRepository.getActivePendingCheckout(uid)) {
                    is PendingCheckoutStorageResult.StorageError ->
                        return@withLock CheckoutSubmitOutcome.RoomStorageError
                    is PendingCheckoutStorageResult.Success -> read.value
                } ?: return@withLock CheckoutSubmitOutcome.NoActivePendingCheckout
            if (
                request.expectedOrderId != null && activePending.orderId != request.expectedOrderId
            ) {
                return@withLock CheckoutSubmitOutcome.NoActivePendingCheckout
            }
            if (activePending.paymentMethod != PaymentMethod.ZALOPAY) {
                return@withLock CheckoutSubmitOutcome.NoActivePendingCheckout
            }
            if (activePending.state == PendingCheckoutState.CONFIRMED_PENDING_LOCAL_CLEANUP) {
                return@withLock finalizeLocalCartAndCompleteLocked(uid, activePending.orderId)
            }
            // First check if Orders/{orderId} already exists on RTDB (e.g. settled via callback
            // or background reconcile).
            when (orderRepository.verifyOrderOnServer(activePending)) {
                is ServerOrderLookupResult.ConfirmedMatch -> {
                    if (!isCustomerSessionStillCurrent(uid, requestGen)) {
                        return@withLock CheckoutSubmitOutcome.SessionChanged
                    }
                    return@withLock finalizeLocalCartAndCompleteLocked(uid, activePending.orderId)
                }
                else -> Unit
            }
            // Query backend with read-only "check" action (never creates a new payment).
            online(activePending, requestGen, action = "check")
        }
    }

    private suspend fun online(
        pending: PendingCheckout,
        gen: Long,
        action: String = "pay",
    ): CheckoutSubmitOutcome {
        if (!isCustomerSessionStillCurrent(pending.uid, gen))
            return CheckoutSubmitOutcome.SessionChanged
        val result = payOnline(pending, action)
        if (!isCustomerSessionStillCurrent(pending.uid, gen))
            return CheckoutSubmitOutcome.SessionChanged
        if (
            result.state == "PAID" &&
                orderRepository.verifyOrderOnServer(pending) is
                    ServerOrderLookupResult.ConfirmedMatch &&
                isCustomerSessionStillCurrent(pending.uid, gen)
        ) {
            return finalizeLocalCartAndCompleteLocked(pending.uid, pending.orderId)
        }
        return result
    }

    private suspend fun submitAndFinalizeLocked(
        pending: PendingCheckout,
        uid: String,
        requestGen: Long,
        isRecovery: Boolean,
    ): CheckoutSubmitOutcome {
        // P2-01: Re-validate store status, operating hours, foods, prices, shipping fee,
        // free-shipping threshold, and minimum order immediately before transitioning to
        // SUBMITTING and dispatching to Firebase (covers races during Room prepare/snapshot).
        val preSubmitCheck = revalidatePendingBeforeSubmit(pending = pending, uid = uid)
        if (preSubmitCheck != null) {
            return handlePreSubmitValidationFailure(
                pending = pending,
                uid = uid,
                requestGen = requestGen,
                isRecovery = isRecovery,
                failure = preSubmitCheck,
            )
        }

        when (
            orderRepository.updatePendingCheckoutState(
                uid = uid,
                orderId = pending.orderId,
                newState = PendingCheckoutState.SUBMITTING,
                lastErrorCode = null,
            )
        ) {
            is PendingCheckoutStorageResult.StorageError ->
                return CheckoutSubmitOutcome.RoomStorageError
            is PendingCheckoutStorageResult.Success -> Unit
        }

        if (!isCustomerSessionStillCurrent(uid, requestGen)) {
            withContext(NonCancellable) {
                orderRepository.updatePendingCheckoutState(
                    uid = uid,
                    orderId = pending.orderId,
                    newState = PendingCheckoutState.VERIFICATION_REQUIRED,
                    lastErrorCode = OrderErrorCode.UNAUTHENTICATED.name,
                )
            }
            return CheckoutSubmitOutcome.SessionChanged
        }

        // Re-check once more right after the SUBMITTING Room suspension point, immediately
        // prior to invoking Firebase transaction (zero suspend gap between check and dispatch).
        val finalCheck = revalidatePendingBeforeSubmit(pending = pending, uid = uid)
        if (finalCheck != null) {
            return handlePreSubmitValidationFailure(
                pending = pending,
                uid = uid,
                requestGen = requestGen,
                isRecovery = isRecovery,
                failure = finalCheck,
            )
        }

        val txResult =
            try {
                orderRepository.submitOrderTransaction(pending)
            } catch (e: CancellationException) {
                withContext(NonCancellable) {
                    orderRepository.updatePendingCheckoutState(
                        uid = uid,
                        orderId = pending.orderId,
                        newState = PendingCheckoutState.VERIFICATION_REQUIRED,
                        lastErrorCode = OrderErrorCode.TIMEOUT.name,
                    )
                }
                throw e
            }

        val sessionStillCurrent = isCustomerSessionStillCurrent(uid, requestGen)

        return when (txResult) {
            is OrderCreateTransactionResult.Created,
            is OrderCreateTransactionResult.AlreadyExistsMatched -> {
                if (!sessionStillCurrent) {
                    // Session switched away (e.g., A -> Guest/B or A -> logout -> A) while server
                    // committed A's order. Record durable server-confirmation under A's UID without
                    // touching B's UI/cart.
                    withContext(NonCancellable) {
                        orderRepository.updatePendingCheckoutState(
                            uid = uid,
                            orderId = pending.orderId,
                            newState = PendingCheckoutState.CONFIRMED_PENDING_LOCAL_CLEANUP,
                            lastErrorCode = null,
                        )
                    }
                    CheckoutSubmitOutcome.SessionChanged
                } else {
                    finalizeLocalCartAndCompleteLocked(uid = uid, orderId = pending.orderId)
                }
            }

            is OrderCreateTransactionResult.AlreadyExistsMismatched -> {
                withContext(NonCancellable) {
                    orderRepository.updatePendingCheckoutState(
                        uid = uid,
                        orderId = pending.orderId,
                        newState = PendingCheckoutState.VERIFICATION_REQUIRED,
                        lastErrorCode = OrderErrorCode.ORDER_CONFLICT_MISMATCH.name,
                    )
                }
                if (sessionStillCurrent) {
                    CheckoutSubmitOutcome.OrderConflictMismatch(txResult.existingOrderId)
                } else {
                    CheckoutSubmitOutcome.SessionChanged
                }
            }

            is OrderCreateTransactionResult.Uncertain -> {
                withContext(NonCancellable) {
                    orderRepository.updatePendingCheckoutState(
                        uid = uid,
                        orderId = pending.orderId,
                        newState = PendingCheckoutState.VERIFICATION_REQUIRED,
                        lastErrorCode = txResult.code.name,
                    )
                }
                if (sessionStillCurrent) {
                    CheckoutSubmitOutcome.VerificationPending(
                        orderId = pending.orderId,
                        errorCode = txResult.code,
                    )
                } else {
                    CheckoutSubmitOutcome.SessionChanged
                }
            }
        }
    }

    private suspend fun finalizeLocalCartAndCompleteLocked(
        uid: String,
        orderId: String,
    ): CheckoutSubmitOutcome {
        return when (
            orderRepository.completePendingCheckoutAndDeductCart(uid = uid, orderId = orderId)
        ) {
            is PendingCheckoutFinalizeResult.Completed,
            is PendingCheckoutFinalizeResult.AlreadyCompleted ->
                CheckoutSubmitOutcome.Success(orderId = orderId)

            is PendingCheckoutFinalizeResult.StorageError -> {
                withContext(NonCancellable) {
                    orderRepository.updatePendingCheckoutState(
                        uid = uid,
                        orderId = orderId,
                        newState = PendingCheckoutState.CONFIRMED_PENDING_LOCAL_CLEANUP,
                        lastErrorCode = OrderErrorCode.STORAGE_ERROR.name,
                    )
                }
                CheckoutSubmitOutcome.LocalCleanupPending(orderId = orderId)
            }

            is PendingCheckoutFinalizeResult.NotFoundOrWrongOwner ->
                CheckoutSubmitOutcome.SessionChanged
        }
    }

    private fun revalidatePendingBeforeSubmit(
        pending: PendingCheckout,
        uid: String,
    ): CheckoutValidationResult? {
        val pendingQuote = ValidateCheckoutUseCase.fromPendingCheckout(pending)
        val pendingCartItems =
            pending.items.map { item ->
                CartItem(
                    id = item.cartItemId,
                    foodId = item.foodId,
                    foodName = item.foodName,
                    imagePath = item.imagePath,
                    unitPriceVnd = item.unitPriceVnd,
                    quantity = item.quantity,
                    note = item.normalizedNote,
                    owner = CartOwner.Account(uid),
                )
            }
        val pendingAddress =
            UserAddress(
                id = pending.deliveryAddress.addressId,
                recipientName = pending.deliveryAddress.recipientName,
                phone = pending.deliveryAddress.phone,
                addressLine = pending.deliveryAddress.addressLine,
                note = pending.deliveryAddress.note,
            )
        val validation =
            validateCheckoutUseCase(
                CheckoutValidationInput(
                    sessionState = userSessionManager.sessionState.value,
                    cartIsolationState = userSessionManager.cartIsolationState.value,
                    cartItems = pendingCartItems,
                    categoriesState = foodRepository.categoriesState.value,
                    foodsState = foodRepository.foodsState.value,
                    invalidFoodIds = foodRepository.invalidFoodIds.value,
                    menuSyncState = foodRepository.menuSyncState.value,
                    isAppInForeground = foodRepository.isAppInForeground.value,
                    storeSettingsState = foodRepository.storeSettingsState.value,
                    estimatedServerNowMillis = estimatedServerNowMillisOrNull(),
                    selectedAddress = pendingAddress,
                    orderNote = pending.orderNote,
                    acknowledgedQuote = pendingQuote,
                )
            )
        return when (validation) {
            is CheckoutValidationResult.Ready -> null
            is CheckoutValidationResult.Blocked,
            is CheckoutValidationResult.RequiresQuoteReconfirmation -> validation
        }
    }

    private suspend fun handlePreSubmitValidationFailure(
        pending: PendingCheckout,
        uid: String,
        requestGen: Long,
        isRecovery: Boolean,
        failure: CheckoutValidationResult,
    ): CheckoutSubmitOutcome {
        val oldQuote = ValidateCheckoutUseCase.fromPendingCheckout(pending)
        if (!isRecovery && pending.state == PendingCheckoutState.PREPARED) {
            // Never dispatched to Firebase yet: clean up the local PREPARED row so cart stays
            // untouched and user is not stuck in recovery.
            withContext(NonCancellable) {
                orderRepository.cancelUncreatedPendingCheckout(uid = uid, orderId = pending.orderId)
            }
            if (!isCustomerSessionStillCurrent(uid, requestGen)) {
                return CheckoutSubmitOutcome.SessionChanged
            }
            return when (failure) {
                is CheckoutValidationResult.Blocked ->
                    CheckoutSubmitOutcome.ValidationBlocked(failure.reasons)
                is CheckoutValidationResult.RequiresQuoteReconfirmation ->
                    CheckoutSubmitOutcome.QuoteChanged(
                        newQuote = failure.newQuote,
                        changes = failure.changes,
                    )
                is CheckoutValidationResult.Ready ->
                    CheckoutSubmitOutcome.ValidationBlocked(emptyList())
            }
        }

        withContext(NonCancellable) {
            orderRepository.updatePendingCheckoutState(
                uid = uid,
                orderId = pending.orderId,
                newState = PendingCheckoutState.VERIFICATION_REQUIRED,
                lastErrorCode = null,
            )
        }
        if (!isCustomerSessionStillCurrent(uid, requestGen)) {
            return CheckoutSubmitOutcome.SessionChanged
        }
        return when (failure) {
            is CheckoutValidationResult.Blocked ->
                CheckoutSubmitOutcome.RecoveryBlockedAfterServerNotFound(
                    orderId = pending.orderId,
                    reasons = failure.reasons,
                )
            is CheckoutValidationResult.RequiresQuoteReconfirmation ->
                CheckoutSubmitOutcome.RecoveryQuoteChanged(
                    orderId = pending.orderId,
                    oldQuote = oldQuote,
                    newQuote = failure.newQuote,
                    changes = failure.changes,
                )
            is CheckoutValidationResult.Ready ->
                CheckoutSubmitOutcome.RecoveryBlockedAfterServerNotFound(
                    orderId = pending.orderId,
                    reasons = emptyList(),
                )
        }
    }

    private fun estimatedServerNowMillisOrNull(): Long? {
        val offset = foodRepository.serverTimeOffsetMillis.value ?: return null
        return clockMillis() + offset
    }

    private fun currentCustomerContext(): CheckoutSessionContext? {
        val generationBefore = userSessionManager.currentSessionGeneration
        val current =
            userSessionManager.sessionState.value as? UserSessionState.Customer ?: return null
        val generationAfter = userSessionManager.currentSessionGeneration
        if (generationBefore != generationAfter) return null
        return CheckoutSessionContext(uid = current.user.uid, sessionGeneration = generationAfter)
    }

    private fun isCustomerSessionStillCurrent(uid: String, requestGen: Long): Boolean {
        val current = userSessionManager.sessionState.value as? UserSessionState.Customer
        return current != null &&
            current.user.uid == uid &&
            userSessionManager.currentSessionGeneration == requestGen
    }

    companion object {
        internal fun computeIntentSignature(
            uid: String,
            selectedAddress: UserAddress?,
            orderNote: String,
            acknowledgedQuote: CheckoutQuote?,
        ): String = buildString {
            append(uid.trim()).append('|')
            append(selectedAddress?.id?.trim().orEmpty()).append('|')
            append(selectedAddress?.recipientName?.trim().orEmpty()).append('|')
            append(selectedAddress?.phone?.trim().orEmpty()).append('|')
            append(selectedAddress?.addressLine?.trim().orEmpty()).append('|')
            append(selectedAddress?.note?.trim().orEmpty()).append('|')
            append(orderNote.trim()).append('|')
            if (acknowledgedQuote != null) {
                append(acknowledgedQuote.subtotalVnd)
                    .append(':')
                    .append(acknowledgedQuote.shippingFeeVnd)
                    .append(':')
                    .append(acknowledgedQuote.totalAmountVnd)
                    .append(':')
                for (line in acknowledgedQuote.lines) {
                    append(line.foodId)
                        .append('#')
                        .append(line.normalizedNote)
                        .append('#')
                        .append(line.quantity)
                        .append('#')
                        .append(line.liveUnitPriceVnd)
                        .append(';')
                }
            }
        }
    }
}
