package com.example.foodapp.testutil

import com.example.foodapp.domain.model.CartOwner
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.NotificationReadKey
import com.example.foodapp.domain.model.Order
import com.example.foodapp.domain.model.OrderCreateTransactionResult
import com.example.foodapp.domain.model.OrderErrorCode
import com.example.foodapp.domain.model.OrderItem
import com.example.foodapp.domain.model.OrderRefundInfo
import com.example.foodapp.domain.model.OrderRefundState
import com.example.foodapp.domain.model.OrderRules
import com.example.foodapp.domain.model.OrderStatus
import com.example.foodapp.domain.model.OrderStatusEvent
import com.example.foodapp.domain.model.OrderTransitionRequest
import com.example.foodapp.domain.model.OrderTransitionResult
import com.example.foodapp.domain.model.OrderTransitionRules
import com.example.foodapp.domain.model.PaymentStatus
import com.example.foodapp.domain.model.PendingCheckout
import com.example.foodapp.domain.model.PendingCheckoutFinalizeResult
import com.example.foodapp.domain.model.PendingCheckoutPrepareResult
import com.example.foodapp.domain.model.PendingCheckoutState
import com.example.foodapp.domain.model.PendingCheckoutStorageResult
import com.example.foodapp.domain.model.ServerCancellationTombstoneResult
import com.example.foodapp.domain.model.ServerOrderLookupResult
import com.example.foodapp.domain.model.UserRole
import com.example.foodapp.domain.repository.OrderRepository
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class FakeOrderRepository(
    private val cartRepository: FakeCartRepository? = null,
    private val clockMillis: () -> Long = { 1_797_210_000_000L },
) : OrderRepository {

    private val mutex = Mutex()
    private val pendingByOrderId = LinkedHashMap<String, PendingCheckout>()
    private val snapshotHistoryByOrderId = LinkedHashMap<String, MutableList<PendingCheckout>>()
    private val pendingSnapshotFlow = MutableStateFlow<Map<String, PendingCheckout>>(emptyMap())
    private val serverOrders = ConcurrentHashMap<String, Order>()
    private val serverOrdersFlow = MutableStateFlow<Map<String, Order>>(emptyMap())
    private val notificationReadsByUid =
        ConcurrentHashMap<String, MutableStateFlow<Set<NotificationReadKey>>>()
    private val orderStreams =
        ConcurrentHashMap<String, MutableStateFlow<DataStreamState<Order?>>>()
    private val orderRefundStreams = ConcurrentHashMap<String, MutableStateFlow<OrderRefundState>>()
    val orderRefundObserveCount = AtomicInteger(0)
    var onObserveOrderRefund: ((String, Int) -> OrderRefundState?)? = null
    var customTransitionHandler: (suspend (OrderTransitionRequest) -> OrderTransitionResult)? = null

    val submitCallCount = AtomicInteger(0)
    val verifyCallCount = AtomicInteger(0)
    val finalizeCallCount = AtomicInteger(0)
    val submittedOrderIds = mutableListOf<String>()

    var failNextPrepareWith: Throwable? = null
    var failNextFinalizeWith: Throwable? = null
    var customSubmitHandler: (suspend (PendingCheckout) -> OrderCreateTransactionResult)? = null
    var customVerifyHandler: (suspend (PendingCheckout) -> ServerOrderLookupResult)? = null
    var customTombstoneHandler: (suspend (PendingCheckout) -> ServerCancellationTombstoneResult)? =
        null
    val cancellationTombstones = ConcurrentHashMap<String, Boolean>()
    var isServerOnline: Boolean = true

    override fun observeActivePendingCheckout(uid: String): Flow<PendingCheckout?> =
        pendingSnapshotFlow.map { map ->
            map.values.firstOrNull { it.uid == uid && it.state.isActive }
        }

    override suspend fun getActivePendingCheckout(
        uid: String
    ): PendingCheckoutStorageResult<PendingCheckout?> =
        mutex.withLock {
            PendingCheckoutStorageResult.Success(
                pendingByOrderId.values.firstOrNull { it.uid == uid && it.state.isActive }
            )
        }

    override suspend fun getPendingCheckoutById(
        uid: String,
        orderId: String,
    ): PendingCheckoutStorageResult<PendingCheckout?> =
        mutex.withLock {
            val found = pendingByOrderId[orderId]?.takeIf { it.uid == uid }
            PendingCheckoutStorageResult.Success(found)
        }

    override suspend fun getPendingCheckoutByRequestId(
        uid: String,
        requestId: String,
    ): PendingCheckoutStorageResult<PendingCheckout?> =
        mutex.withLock {
            val cleanReq = requestId.trim()
            if (cleanReq.isEmpty()) return@withLock PendingCheckoutStorageResult.Success(null)
            val found =
                pendingByOrderId.values
                    .filter { it.uid == uid && it.requestId == cleanReq }
                    .maxByOrNull { it.updatedAt }
            PendingCheckoutStorageResult.Success(found)
        }

    override suspend fun preparePendingCheckout(
        pendingCheckout: PendingCheckout
    ): PendingCheckoutPrepareResult =
        mutex.withLock {
            failNextPrepareWith?.let {
                failNextPrepareWith = null
                return@withLock PendingCheckoutPrepareResult.StorageError(it)
            }
            val cleanReq = pendingCheckout.requestId.trim()
            if (cleanReq.isNotEmpty()) {
                val byReq =
                    pendingByOrderId.values
                        .filter { it.uid == pendingCheckout.uid && it.requestId == cleanReq }
                        .maxByOrNull { it.updatedAt }
                if (byReq != null) {
                    if (byReq.state == PendingCheckoutState.COMPLETED) {
                        return@withLock PendingCheckoutPrepareResult.AlreadyCompletedForRequest(
                            byReq.orderId
                        )
                    }
                    if (byReq.state.isActive) {
                        return@withLock PendingCheckoutPrepareResult.ExistingActive(byReq)
                    }
                }
            }
            val existing =
                pendingByOrderId.values.firstOrNull {
                    it.uid == pendingCheckout.uid && it.state.isActive
                }
            if (existing != null) {
                return@withLock PendingCheckoutPrepareResult.ExistingActive(existing)
            }
            pendingByOrderId[pendingCheckout.orderId] = pendingCheckout
            recordSnapshotHistoryLocked(pendingCheckout)
            publishPending()
            PendingCheckoutPrepareResult.Created(pendingCheckout)
        }

    override suspend fun updatePendingCheckoutSnapshot(
        pendingCheckout: PendingCheckout
    ): PendingCheckoutStorageResult<PendingCheckout> =
        mutex.withLock {
            val existing =
                pendingByOrderId[pendingCheckout.orderId]?.takeIf { it.uid == pendingCheckout.uid }
                    ?: return@withLock PendingCheckoutStorageResult.StorageError(
                        IllegalStateException("Missing pending checkout")
                    )
            recordSnapshotHistoryLocked(existing)
            val safeState =
                if (
                    existing.state != PendingCheckoutState.PREPARED &&
                        pendingCheckout.state == PendingCheckoutState.PREPARED
                ) {
                    PendingCheckoutState.VERIFICATION_REQUIRED
                } else {
                    pendingCheckout.state
                }
            val updated =
                pendingCheckout.copy(
                    requestId = existing.requestId,
                    state = safeState,
                    createdAt = existing.createdAt,
                    updatedAt = clockMillis(),
                    completedAt = null,
                )
            pendingByOrderId[updated.orderId] = updated
            recordSnapshotHistoryLocked(updated)
            publishPending()
            PendingCheckoutStorageResult.Success(updated)
        }

    override suspend fun updatePendingCheckoutState(
        uid: String,
        orderId: String,
        newState: PendingCheckoutState,
        lastErrorCode: String?,
    ): PendingCheckoutStorageResult<Unit> =
        mutex.withLock {
            val existing = pendingByOrderId[orderId]?.takeIf { it.uid == uid && it.state.isActive }
            if (existing != null) {
                pendingByOrderId[orderId] =
                    existing.copy(
                        state = newState,
                        lastErrorCode = lastErrorCode,
                        updatedAt = clockMillis(),
                    )
                publishPending()
            }
            PendingCheckoutStorageResult.Success(Unit)
        }

    override suspend fun cancelUncreatedPendingCheckout(
        uid: String,
        orderId: String,
    ): PendingCheckoutStorageResult<Boolean> =
        mutex.withLock {
            val existing =
                pendingByOrderId[orderId]?.takeIf {
                    it.uid == uid &&
                        it.state.isActive &&
                        it.state != PendingCheckoutState.CONFIRMED_PENDING_LOCAL_CLEANUP
                } ?: return@withLock PendingCheckoutStorageResult.Success(false)
            pendingByOrderId[orderId] =
                existing.copy(
                    state = PendingCheckoutState.CANCELLED,
                    lastErrorCode = null,
                    updatedAt = clockMillis(),
                )
            snapshotHistoryByOrderId.remove(orderId)
            publishPending()
            PendingCheckoutStorageResult.Success(true)
        }

    override suspend fun completePendingCheckoutAndDeductCart(
        uid: String,
        orderId: String,
    ): PendingCheckoutFinalizeResult =
        mutex.withLock {
            finalizeCallCount.incrementAndGet()
            failNextFinalizeWith?.let {
                failNextFinalizeWith = null
                return@withLock PendingCheckoutFinalizeResult.StorageError(it)
            }
            val existing =
                pendingByOrderId[orderId]?.takeIf { it.uid == uid }
                    ?: return@withLock PendingCheckoutFinalizeResult.NotFoundOrWrongOwner(orderId)
            if (existing.state == PendingCheckoutState.COMPLETED) {
                return@withLock PendingCheckoutFinalizeResult.AlreadyCompleted(orderId)
            }
            if (existing.state == PendingCheckoutState.CANCELLED) {
                return@withLock PendingCheckoutFinalizeResult.NotFoundOrWrongOwner(orderId)
            }

            var deducted = 0
            if (cartRepository != null) {
                val owner = CartOwner.Account(uid)
                val currentCart = cartRepository.getCartSnapshot(owner)
                for (orderedItem in existing.items) {
                    val line =
                        currentCart.firstOrNull {
                            it.id == orderedItem.cartItemId &&
                                it.foodId == orderedItem.foodId &&
                                it.note == orderedItem.normalizedNote
                        }
                    if (line != null) {
                        val remaining = line.quantity - orderedItem.quantity
                        if (remaining > 0) {
                            cartRepository.updateItemQuantity(owner, line.id, remaining)
                        } else {
                            cartRepository.removeItem(owner, line.id)
                        }
                        deducted++
                    }
                }
            }
            pendingByOrderId[orderId] =
                existing.copy(
                    state = PendingCheckoutState.COMPLETED,
                    completedAt = clockMillis(),
                    updatedAt = clockMillis(),
                    lastErrorCode = null,
                )
            snapshotHistoryByOrderId.remove(orderId)
            publishPending()
            PendingCheckoutFinalizeResult.Completed(orderId = orderId, deductedLineCount = deducted)
        }

    override suspend fun submitOrderTransaction(
        pendingCheckout: PendingCheckout
    ): OrderCreateTransactionResult {
        submitCallCount.incrementAndGet()
        synchronized(submittedOrderIds) { submittedOrderIds.add(pendingCheckout.orderId) }
        customSubmitHandler?.let {
            return it(pendingCheckout)
        }

        if (!isServerOnline) {
            return OrderCreateTransactionResult.Uncertain(OrderErrorCode.NETWORK_OR_OFFLINE)
        }
        val tombstoneKey = "${pendingCheckout.uid}/${pendingCheckout.orderId}"
        if (cancellationTombstones.containsKey(tombstoneKey)) {
            return OrderCreateTransactionResult.Uncertain(
                code = OrderErrorCode.PERMISSION_DENIED,
                detail = "Order cancelled via server tombstone",
            )
        }

        val existing = serverOrders[pendingCheckout.orderId]
        if (existing != null) {
            return if (OrderRules.matchesPending(existing, pendingCheckout)) {
                OrderCreateTransactionResult.AlreadyExistsMatched(existing)
            } else if (reconcileFromHistoricalSnapshotIfMatched(existing, pendingCheckout)) {
                OrderCreateTransactionResult.AlreadyExistsMatched(existing)
            } else {
                OrderCreateTransactionResult.AlreadyExistsMismatched(existing.orderId)
            }
        }
        val created = createOrderFromPending(pendingCheckout)
        serverOrders[created.orderId] = created
        serverOrdersFlow.value = serverOrders.toMap()
        publishOrderStream(created.orderId, DataStreamState.Success(created))
        return OrderCreateTransactionResult.Created(created)
    }

    override suspend fun verifyOrderOnServer(
        pendingCheckout: PendingCheckout
    ): ServerOrderLookupResult {
        verifyCallCount.incrementAndGet()
        customVerifyHandler?.let {
            return it(pendingCheckout)
        }

        if (!isServerOnline) {
            return ServerOrderLookupResult.Uncertain(OrderErrorCode.NETWORK_OR_OFFLINE)
        }
        val existing =
            serverOrders[pendingCheckout.orderId]
                ?: return ServerOrderLookupResult.ConfirmedNotFound
        return if (OrderRules.matchesPending(existing, pendingCheckout)) {
            ServerOrderLookupResult.ConfirmedMatch(existing)
        } else if (reconcileFromHistoricalSnapshotIfMatched(existing, pendingCheckout)) {
            ServerOrderLookupResult.ConfirmedMatch(existing)
        } else {
            ServerOrderLookupResult.ConflictMismatch(existing.orderId)
        }
    }

    private fun recordSnapshotHistoryLocked(snapshot: PendingCheckout) {
        val list = snapshotHistoryByOrderId.getOrPut(snapshot.orderId) { mutableListOf() }
        if (
            list.none {
                it.uid == snapshot.uid && it.contentFingerprint == snapshot.contentFingerprint
            }
        ) {
            list.add(snapshot)
        }
    }

    private suspend fun reconcileFromHistoricalSnapshotIfMatched(
        order: Order,
        pendingCheckout: PendingCheckout,
    ): Boolean =
        mutex.withLock {
            val matched =
                snapshotHistoryByOrderId[pendingCheckout.orderId]?.firstOrNull { historical ->
                    historical.uid == pendingCheckout.uid &&
                        OrderRules.matchesPending(order, historical)
                } ?: return@withLock false
            val current =
                pendingByOrderId[pendingCheckout.orderId]?.takeIf { it.uid == pendingCheckout.uid }
                    ?: return@withLock false
            if (current.state == PendingCheckoutState.COMPLETED) {
                return@withLock true
            }
            if (!current.state.isActive) {
                return@withLock false
            }
            pendingByOrderId[pendingCheckout.orderId] =
                current.copy(
                    deliveryAddress = order.deliveryAddress,
                    orderNote = order.note,
                    paymentMethod = order.paymentMethod,
                    subtotalVnd = matched.subtotalVnd,
                    shippingFeeVnd = matched.shippingFeeVnd,
                    totalAmountVnd = matched.totalAmountVnd,
                    contentFingerprint = matched.contentFingerprint,
                    items = matched.items,
                    updatedAt = clockMillis(),
                )
            publishPending()
            true
        }

    override suspend fun writeCancellationTombstone(
        pendingCheckout: PendingCheckout
    ): ServerCancellationTombstoneResult {
        customTombstoneHandler?.let {
            return it(pendingCheckout)
        }
        if (!isServerOnline) {
            return ServerCancellationTombstoneResult.Error(OrderErrorCode.NETWORK_OR_OFFLINE)
        }
        if (serverOrders.containsKey(pendingCheckout.orderId)) {
            return ServerCancellationTombstoneResult.RejectedOrderMayExist
        }
        cancellationTombstones["${pendingCheckout.uid}/${pendingCheckout.orderId}"] = true
        return ServerCancellationTombstoneResult.CreatedOrAlreadyExists
    }

    override fun observeOrder(orderId: String): Flow<DataStreamState<Order?>> =
        orderStreams.computeIfAbsent(orderId) {
            MutableStateFlow(DataStreamState.Success(serverOrders[orderId]))
        }

    override fun observeOrderRefund(orderId: String): Flow<OrderRefundState> {
        val count = orderRefundObserveCount.incrementAndGet()
        val stream =
            orderRefundStreams.computeIfAbsent(orderId) {
                MutableStateFlow(OrderRefundState.NotRequested)
            }
        onObserveOrderRefund?.invoke(orderId, count)?.let { stream.value = it }
        return stream
    }

    fun seedOrderRefund(orderId: String, refundInfo: OrderRefundInfo?) {
        seedOrderRefundState(
            orderId,
            if (refundInfo == null) OrderRefundState.NotRequested
            else OrderRefundState.Loaded(refundInfo),
        )
    }

    fun seedOrderRefundState(orderId: String, state: OrderRefundState) {
        orderRefundStreams
            .computeIfAbsent(orderId) { MutableStateFlow(OrderRefundState.NotRequested) }
            .value = state
    }

    override fun observeCustomerOrders(uid: String): Flow<DataStreamState<List<Order>>> =
        serverOrdersFlow.map { map ->
            DataStreamState.Success(
                map.values
                    .filter { it.userId == uid }
                    .sortedWith(compareByDescending<Order> { it.createdAt }.thenBy { it.orderId })
            )
        }

    override fun observeAllOrders(): Flow<DataStreamState<List<Order>>> =
        serverOrdersFlow.map { map ->
            DataStreamState.Success(
                map.values.sortedWith(
                    compareByDescending<Order> { it.createdAt }.thenBy { it.orderId }
                )
            )
        }

    override suspend fun transitionOrderStatus(
        request: OrderTransitionRequest
    ): OrderTransitionResult {
        customTransitionHandler?.let {
            return it(request)
        }
        if (!isServerOnline) return OrderTransitionResult.Offline
        val eventId =
            OrderTransitionRules.eventIdForTargetStatus(request.targetStatus)
                ?: return OrderTransitionResult.InvalidTransition("Unsupported target status")
        return mutex.withLock {
            if (request.sessionWriteGuard?.isWriteStillAuthorized() == false) {
                return@withLock OrderTransitionResult.Unauthorized
            }
            val existing =
                serverOrders[request.orderId]
                    ?: return@withLock OrderTransitionResult.Conflict(
                        currentOrder = null,
                        detail = "Order not found",
                    )
            if (request.actorRole == UserRole.CUSTOMER && existing.userId != request.actorUid) {
                return@withLock OrderTransitionResult.Unauthorized
            }
            if (
                existing.status != request.expectedFromStatus ||
                    !OrderTransitionRules.isValidTransition(
                        existing.status,
                        request.targetStatus,
                        request.actorRole,
                    ) ||
                    existing.statusHistory.any { it.eventId == eventId }
            ) {
                return@withLock OrderTransitionResult.Conflict(
                    currentOrder = existing,
                    detail = "Order already in status ${existing.status}",
                )
            }
            val now = clockMillis()
            val newEvent =
                OrderStatusEvent(
                    eventId = eventId,
                    status = request.targetStatus,
                    timestamp = now,
                    actorUid = request.actorUid,
                    actorRole = request.actorRole,
                    reason = OrderTransitionRules.normalizeReason(request.reason),
                )
            val updated =
                existing.copy(
                    status = request.targetStatus,
                    paymentStatus =
                        if (request.targetStatus == OrderStatus.COMPLETED) {
                            PaymentStatus.PAID
                        } else {
                            existing.paymentStatus
                        },
                    paidAt =
                        if (request.targetStatus == OrderStatus.COMPLETED) now else existing.paidAt,
                    completedAt =
                        if (request.targetStatus == OrderStatus.COMPLETED) {
                            now
                        } else {
                            existing.completedAt
                        },
                    statusHistory = existing.statusHistory + newEvent,
                )
            serverOrders[updated.orderId] = updated
            serverOrdersFlow.value = serverOrders.toMap()
            publishOrderStream(updated.orderId, DataStreamState.Success(updated))
            OrderTransitionResult.Success(updated)
        }
    }

    override fun observeNotificationReads(
        uid: String
    ): Flow<DataStreamState<Set<NotificationReadKey>>> =
        notificationReadsByUid
            .computeIfAbsent(uid) { MutableStateFlow(emptySet()) }
            .map { DataStreamState.Success(it) }

    override suspend fun markNotificationRead(
        uid: String,
        orderId: String,
        eventId: String,
    ): Result<Unit> {
        val flow = notificationReadsByUid.computeIfAbsent(uid) { MutableStateFlow(emptySet()) }
        flow.value = flow.value + NotificationReadKey(orderId, eventId)
        return Result.success(Unit)
    }

    override suspend fun markAllNotificationsRead(
        uid: String,
        keys: List<NotificationReadKey>,
    ): Result<Unit> {
        val flow = notificationReadsByUid.computeIfAbsent(uid) { MutableStateFlow(emptySet()) }
        flow.value = flow.value + keys
        return Result.success(Unit)
    }

    fun seedServerOrder(order: Order) {
        serverOrders[order.orderId] = order
        serverOrdersFlow.value = serverOrders.toMap()
        publishOrderStream(order.orderId, DataStreamState.Success(order))
    }

    fun emitOrderStreamState(orderId: String, state: DataStreamState<Order?>) {
        publishOrderStream(orderId, state)
    }

    fun allServerOrders(): List<Order> = serverOrders.values.toList()

    fun getPendingDirectly(orderId: String): PendingCheckout? = pendingByOrderId[orderId]

    fun createOrderFromPending(pending: PendingCheckout): Order {
        val now = clockMillis()
        return Order(
            orderId = pending.orderId,
            userId = pending.uid,
            items =
                pending.items.map {
                    OrderItem(
                        lineKey = "${OrderRules.ITEM_KEY_PREFIX}${it.lineIndex}",
                        foodId = it.foodId,
                        foodName = it.foodName,
                        imagePath = it.imagePath,
                        unitPriceVnd = it.unitPriceVnd,
                        quantity = it.quantity,
                        note = it.normalizedNote,
                        lineTotalVnd = it.lineTotalVnd,
                    )
                },
            deliveryAddress = pending.deliveryAddress,
            note = pending.orderNote,
            paymentMethod = pending.paymentMethod,
            subtotalVnd = pending.subtotalVnd,
            shippingFeeVnd = pending.shippingFeeVnd,
            totalAmountVnd = pending.totalAmountVnd,
            status = OrderStatus.PENDING,
            paymentStatus = PaymentStatus.UNPAID,
            createdAt = now,
            statusHistory =
                listOf(
                    OrderStatusEvent(
                        eventId = OrderRules.INITIAL_STATUS_EVENT_ID,
                        status = OrderStatus.PENDING,
                        timestamp = now,
                        actorUid = pending.uid,
                        actorRole = UserRole.CUSTOMER,
                        reason = "",
                    )
                ),
        )
    }

    private fun publishPending() {
        pendingSnapshotFlow.value = pendingByOrderId.toMap()
    }

    private fun publishOrderStream(orderId: String, state: DataStreamState<Order?>) {
        orderStreams.computeIfAbsent(orderId) { MutableStateFlow(state) }.value = state
    }
}
