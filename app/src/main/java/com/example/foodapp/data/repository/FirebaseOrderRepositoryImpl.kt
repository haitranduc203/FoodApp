package com.example.foodapp.data.repository

import androidx.room.withTransaction
import com.example.foodapp.data.local.AppDatabase
import com.example.foodapp.data.local.dao.CartDao
import com.example.foodapp.data.local.dao.PendingCheckoutDao
import com.example.foodapp.data.mapper.OrderSnapshotMapper
import com.example.foodapp.data.mapper.SchemaMappingException
import com.example.foodapp.domain.model.CartOwner
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.Order
import com.example.foodapp.domain.model.OrderCreateTransactionResult
import com.example.foodapp.domain.model.OrderErrorCode
import com.example.foodapp.domain.model.OrderRules
import com.example.foodapp.domain.model.PendingCheckout
import com.example.foodapp.domain.model.PendingCheckoutFinalizeResult
import com.example.foodapp.domain.model.PendingCheckoutPrepareResult
import com.example.foodapp.domain.model.PendingCheckoutState
import com.example.foodapp.domain.model.PendingCheckoutStorageResult
import com.example.foodapp.domain.model.ServerCancellationTombstoneResult
import com.example.foodapp.domain.model.ServerOrderLookupResult
import com.example.foodapp.domain.repository.AuthRepository
import com.example.foodapp.domain.repository.FoodRepository
import com.example.foodapp.domain.repository.OrderRepository
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseException
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.MutableData
import com.google.firebase.database.Transaction
import com.google.firebase.database.ValueEventListener
import java.util.logging.Level
import java.util.logging.Logger
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout

@Singleton
class FirebaseOrderRepositoryImpl
internal constructor(
    private val firebaseDatabase: FirebaseDatabase,
    private val pendingCheckoutDao: PendingCheckoutDao,
    private val cartDao: CartDao,
    private val transactionRunner: CartTransactionRunner,
    private val currentAuthUidProvider: () -> String?,
    private val isRtdbConnectedProvider: () -> Boolean,
    private val clockMillis: () -> Long,
    private val rtdbTimeoutMillis: Long = DEFAULT_RTDB_TIMEOUT_MILLIS,
    private val orderServerReader: OrderServerReader =
        RtdbRestOrderServerReader(firebaseDatabase = firebaseDatabase),
) : OrderRepository {

    internal constructor(
        firebaseDatabase: FirebaseDatabase,
        database: AppDatabase,
        currentAuthUidProvider: () -> String?,
        isRtdbConnectedProvider: () -> Boolean,
        clockMillis: () -> Long = System::currentTimeMillis,
        rtdbTimeoutMillis: Long = DEFAULT_RTDB_TIMEOUT_MILLIS,
        orderServerReader: OrderServerReader =
            RtdbRestOrderServerReader(firebaseDatabase = firebaseDatabase),
    ) : this(
        firebaseDatabase = firebaseDatabase,
        pendingCheckoutDao = database.pendingCheckoutDao(),
        cartDao = database.cartDao(),
        transactionRunner =
            object : CartTransactionRunner {
                override suspend fun <T> run(block: suspend () -> T): T =
                    database.withTransaction { block() }
            },
        currentAuthUidProvider = currentAuthUidProvider,
        isRtdbConnectedProvider = isRtdbConnectedProvider,
        clockMillis = clockMillis,
        rtdbTimeoutMillis = rtdbTimeoutMillis,
        orderServerReader = orderServerReader,
    )

    @Inject
    constructor(
        firebaseDatabase: FirebaseDatabase,
        firebaseAuth: FirebaseAuth,
        orderServerRestConfig: OrderServerRestConfig,
        database: AppDatabase,
        authRepository: AuthRepository,
        foodRepository: FoodRepository,
    ) : this(
        firebaseDatabase = firebaseDatabase,
        database = database,
        currentAuthUidProvider = { authRepository.currentUser()?.uid },
        isRtdbConnectedProvider = { foodRepository.isRtdbConnected.value },
        clockMillis = System::currentTimeMillis,
        orderServerReader =
            RtdbRestOrderServerReader(
                firebaseDatabase = firebaseDatabase,
                firebaseAuth = firebaseAuth,
                restConfig = orderServerRestConfig,
            ),
    )

    override fun observeActivePendingCheckout(uid: String): Flow<PendingCheckout?> {
        val cleanUid = uid.trim()
        if (cleanUid.isEmpty()) return flowOf(null)
        return pendingCheckoutDao
            .observeActiveForUid(cleanUid)
            .map { record -> record?.let(OrderSnapshotMapper::fromRoomEntity) }
            .distinctUntilChanged()
    }

    override suspend fun getActivePendingCheckout(
        uid: String
    ): PendingCheckoutStorageResult<PendingCheckout?> {
        val cleanUid = uid.trim()
        if (cleanUid.isEmpty()) return PendingCheckoutStorageResult.Success(null)
        return try {
            val record = pendingCheckoutDao.findActiveForUid(cleanUid)
            PendingCheckoutStorageResult.Success(record?.let(OrderSnapshotMapper::fromRoomEntity))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PendingCheckoutStorageResult.StorageError(e)
        }
    }

    override suspend fun getPendingCheckoutById(
        uid: String,
        orderId: String,
    ): PendingCheckoutStorageResult<PendingCheckout?> {
        val cleanUid = uid.trim()
        val cleanOrderId = orderId.trim()
        if (cleanUid.isEmpty() || cleanOrderId.isEmpty()) {
            return PendingCheckoutStorageResult.Success(null)
        }
        return try {
            val record = pendingCheckoutDao.findByOrderIdAndUid(cleanOrderId, cleanUid)
            PendingCheckoutStorageResult.Success(record?.let(OrderSnapshotMapper::fromRoomEntity))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PendingCheckoutStorageResult.StorageError(e)
        }
    }

    override suspend fun getPendingCheckoutByRequestId(
        uid: String,
        requestId: String,
    ): PendingCheckoutStorageResult<PendingCheckout?> {
        val cleanUid = uid.trim()
        val cleanRequestId = requestId.trim()
        if (cleanUid.isEmpty() || cleanRequestId.isEmpty()) {
            return PendingCheckoutStorageResult.Success(null)
        }
        return try {
            val record = pendingCheckoutDao.findByUidAndRequestId(cleanUid, cleanRequestId)
            PendingCheckoutStorageResult.Success(record?.let(OrderSnapshotMapper::fromRoomEntity))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PendingCheckoutStorageResult.StorageError(e)
        }
    }

    override suspend fun preparePendingCheckout(
        pendingCheckout: PendingCheckout
    ): PendingCheckoutPrepareResult {
        return try {
            transactionRunner.run {
                val cleanRequestId = pendingCheckout.requestId.trim()
                if (cleanRequestId.isNotEmpty()) {
                    val existingByRequest =
                        pendingCheckoutDao.findByUidAndRequestId(
                            uid = pendingCheckout.uid,
                            requestId = cleanRequestId,
                        )
                    if (existingByRequest != null) {
                        val mapped = OrderSnapshotMapper.fromRoomEntity(existingByRequest)
                        if (mapped.state == PendingCheckoutState.COMPLETED) {
                            return@run PendingCheckoutPrepareResult.AlreadyCompletedForRequest(
                                mapped.orderId
                            )
                        }
                        if (mapped.state.isActive) {
                            return@run PendingCheckoutPrepareResult.ExistingActive(mapped)
                        }
                    }
                }
                val existing = pendingCheckoutDao.findActiveForUid(pendingCheckout.uid)
                if (existing != null) {
                    return@run PendingCheckoutPrepareResult.ExistingActive(
                        OrderSnapshotMapper.fromRoomEntity(existing)
                    )
                }
                val (header, items) = OrderSnapshotMapper.toRoomEntities(pendingCheckout)
                pendingCheckoutDao.insertCheckout(header)
                pendingCheckoutDao.insertItems(items)
                pendingCheckoutDao.insertSnapshotHistory(
                    OrderSnapshotMapper.toSnapshotHistoryEntity(
                        pending = pendingCheckout,
                        recordedAt = pendingCheckout.updatedAt,
                    )
                )
                PendingCheckoutPrepareResult.Created(pendingCheckout)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PendingCheckoutPrepareResult.StorageError(e)
        }
    }

    override suspend fun updatePendingCheckoutSnapshot(
        pendingCheckout: PendingCheckout
    ): PendingCheckoutStorageResult<PendingCheckout> {
        return try {
            transactionRunner.run {
                val existing =
                    pendingCheckoutDao.findByOrderIdAndUid(
                        orderId = pendingCheckout.orderId,
                        uid = pendingCheckout.uid,
                    )
                        ?: return@run PendingCheckoutStorageResult.StorageError(
                            IllegalStateException(
                                "PendingCheckout ${pendingCheckout.orderId} not found for uid"
                            )
                        )
                val existingState = PendingCheckoutState.fromStorageValue(existing.checkout.state)
                if (
                    !existingState.isActive ||
                        existingState == PendingCheckoutState.CONFIRMED_PENDING_LOCAL_CLEANUP
                ) {
                    return@run PendingCheckoutStorageResult.StorageError(
                        IllegalStateException(
                            "Cannot mutate snapshot of PendingCheckout in state=$existingState"
                        )
                    )
                }
                val safeState =
                    if (
                        existingState != PendingCheckoutState.PREPARED &&
                            pendingCheckout.state == PendingCheckoutState.PREPARED
                    ) {
                        PendingCheckoutState.VERIFICATION_REQUIRED
                    } else {
                        pendingCheckout.state
                    }
                val preserved =
                    pendingCheckout.copy(
                        requestId = existing.checkout.requestId,
                        state = safeState,
                        createdAt = existing.checkout.createdAt,
                        updatedAt = clockMillis(),
                        completedAt = null,
                    )
                val existingPending = OrderSnapshotMapper.fromRoomEntity(existing)
                pendingCheckoutDao.insertSnapshotHistory(
                    OrderSnapshotMapper.toSnapshotHistoryEntity(
                        pending = existingPending,
                        recordedAt = existingPending.updatedAt,
                    )
                )
                val (header, items) = OrderSnapshotMapper.toRoomEntities(preserved)
                val updated = pendingCheckoutDao.updateCheckout(header)
                if (updated != 1) {
                    throw IllegalStateException(
                        "Expected 1 updated PendingCheckout row, got $updated"
                    )
                }
                pendingCheckoutDao.deleteItemsByOrderId(preserved.orderId)
                pendingCheckoutDao.insertItems(items)
                pendingCheckoutDao.insertSnapshotHistory(
                    OrderSnapshotMapper.toSnapshotHistoryEntity(
                        pending = preserved,
                        recordedAt = preserved.updatedAt,
                    )
                )
                PendingCheckoutStorageResult.Success(preserved)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PendingCheckoutStorageResult.StorageError(e)
        }
    }

    override suspend fun updatePendingCheckoutState(
        uid: String,
        orderId: String,
        newState: PendingCheckoutState,
        lastErrorCode: String?,
    ): PendingCheckoutStorageResult<Unit> {
        return try {
            transactionRunner.run {
                pendingCheckoutDao.updateActiveState(
                    orderId = orderId,
                    uid = uid,
                    newState = newState.name,
                    lastErrorCode = lastErrorCode,
                    updatedAt = clockMillis(),
                )
            }
            PendingCheckoutStorageResult.Success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PendingCheckoutStorageResult.StorageError(e)
        }
    }

    override suspend fun cancelUncreatedPendingCheckout(
        uid: String,
        orderId: String,
    ): PendingCheckoutStorageResult<Boolean> {
        return try {
            val cancelled =
                transactionRunner.run {
                    val updated =
                        pendingCheckoutDao.markCancelledIfNotConfirmed(
                            orderId = orderId,
                            uid = uid,
                            updatedAt = clockMillis(),
                        )
                    if (updated == 1) {
                        pendingCheckoutDao.deleteSnapshotHistoryByOrderId(orderId)
                    }
                    updated == 1
                }
            PendingCheckoutStorageResult.Success(cancelled)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PendingCheckoutStorageResult.StorageError(e)
        }
    }

    override suspend fun completePendingCheckoutAndDeductCart(
        uid: String,
        orderId: String,
    ): PendingCheckoutFinalizeResult {
        return try {
            transactionRunner.run {
                val record =
                    pendingCheckoutDao.findByOrderIdAndUid(orderId = orderId, uid = uid)
                        ?: return@run PendingCheckoutFinalizeResult.NotFoundOrWrongOwner(orderId)

                when (PendingCheckoutState.fromStorageValue(record.checkout.state)) {
                    PendingCheckoutState.COMPLETED ->
                        return@run PendingCheckoutFinalizeResult.AlreadyCompleted(orderId)
                    PendingCheckoutState.CANCELLED ->
                        return@run PendingCheckoutFinalizeResult.NotFoundOrWrongOwner(orderId)
                    else -> Unit
                }

                val ownerKey = CartOwner.Account(uid).storageKey
                val now = clockMillis()
                var deductedCount = 0

                for (orderedItem in record.items.sortedBy { it.lineIndex }) {
                    val existingLine =
                        cartDao.findByIdAndOwner(id = orderedItem.cartItemId, ownerKey = ownerKey)
                    if (
                        existingLine != null &&
                            existingLine.foodId == orderedItem.foodId &&
                            existingLine.normalizedNote == orderedItem.normalizedNote
                    ) {
                        val remainingQuantity = existingLine.quantity - orderedItem.quantity
                        if (remainingQuantity > 0) {
                            cartDao.update(
                                existingLine.copy(quantity = remainingQuantity, updatedAt = now)
                            )
                        } else {
                            cartDao.deleteByIdAndOwner(id = existingLine.id, ownerKey = ownerKey)
                        }
                        deductedCount++
                    }
                }

                val completedRows =
                    pendingCheckoutDao.markCompleted(
                        orderId = orderId,
                        uid = uid,
                        completedAt = now,
                    )
                if (completedRows != 1) {
                    throw IllegalStateException(
                        "Expected 1 completed pending_checkouts row for orderId=$orderId, got $completedRows"
                    )
                }
                pendingCheckoutDao.deleteSnapshotHistoryByOrderId(orderId)
                PendingCheckoutFinalizeResult.Completed(
                    orderId = orderId,
                    deductedLineCount = deductedCount,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PendingCheckoutFinalizeResult.StorageError(e)
        }
    }

    override suspend fun submitOrderTransaction(
        pendingCheckout: PendingCheckout
    ): OrderCreateTransactionResult {
        if (
            !OrderRules.isValidOrderId(pendingCheckout.orderId) ||
                pendingCheckout.uid.isBlank() ||
                pendingCheckout.items.isEmpty()
        ) {
            return OrderCreateTransactionResult.Uncertain(
                code = OrderErrorCode.INVALID_DATA,
                detail = "Invalid pending checkout payload",
            )
        }
        val activeUid = currentAuthUidProvider()?.trim()
        if (activeUid.isNullOrEmpty() || activeUid != pendingCheckout.uid) {
            return OrderCreateTransactionResult.Uncertain(
                code = OrderErrorCode.UNAUTHENTICATED,
                detail = "Authenticated UID mismatch before submit",
            )
        }
        if (!isRtdbConnectedProvider()) {
            return OrderCreateTransactionResult.Uncertain(
                code = OrderErrorCode.NETWORK_OR_OFFLINE,
                detail = "RTDB disconnected before transaction",
            )
        }

        val orderRef = firebaseDatabase.getReference(NODE_ORDERS).child(pendingCheckout.orderId)
        val payload = OrderSnapshotMapper.toCreatePayloadMap(pendingCheckout)

        return try {
            val outcome =
                withTimeout(rtdbTimeoutMillis) {
                    suspendCancellableCoroutine<Pair<Boolean, DataSnapshot?>> { cont ->
                        orderRef.runTransaction(
                            object : Transaction.Handler {
                                override fun doTransaction(
                                    currentData: MutableData
                                ): Transaction.Result {
                                    // Create-only invariant: NEVER overwrite an existing order.
                                    if (currentData.value != null) {
                                        return Transaction.abort()
                                    }
                                    currentData.value = payload
                                    return Transaction.success(currentData)
                                }

                                override fun onComplete(
                                    error: DatabaseError?,
                                    committed: Boolean,
                                    currentData: DataSnapshot?,
                                ) {
                                    if (!cont.isActive) return
                                    if (error != null) {
                                        cont.resumeWithException(OrderRtdbErrorException(error))
                                    } else {
                                        cont.resume(committed to currentData)
                                    }
                                }
                            },
                            false,
                        )
                    }
                }

            val (committed, snapshot) = outcome
            val parsedOrder =
                OrderSnapshotMapper.parseOrderSnapshot(
                    expectedOrderId = pendingCheckout.orderId,
                    snapshot = snapshot,
                )

            if (committed) {
                if (
                    parsedOrder != null && OrderRules.matchesPending(parsedOrder, pendingCheckout)
                ) {
                    OrderCreateTransactionResult.Created(parsedOrder)
                } else {
                    OrderCreateTransactionResult.Uncertain(
                        code = OrderErrorCode.INVALID_DATA,
                        detail = "Committed order snapshot failed content verification",
                    )
                }
            } else {
                // Transaction aborted (possibly due to pre-existing server node or local cache).
                // Always verify authoritatively via server-only REST lookup instead of trusting
                // the aborted SDK snapshot.
                when (val verified = verifyOrderOnServer(pendingCheckout)) {
                    is ServerOrderLookupResult.ConfirmedMatch ->
                        OrderCreateTransactionResult.AlreadyExistsMatched(verified.order)
                    is ServerOrderLookupResult.ConflictMismatch ->
                        OrderCreateTransactionResult.AlreadyExistsMismatched(
                            verified.existingOrderId
                        )
                    is ServerOrderLookupResult.Uncertain ->
                        OrderCreateTransactionResult.Uncertain(
                            code = verified.code,
                            detail = verified.detail,
                        )
                    ServerOrderLookupResult.ConfirmedNotFound ->
                        OrderCreateTransactionResult.Uncertain(
                            code = OrderErrorCode.UNKNOWN,
                            detail = "Transaction aborted but server reports order does not exist",
                        )
                }
            }
        } catch (e: TimeoutCancellationException) {
            LOGGER.log(
                Level.WARNING,
                "Order transaction timed out for ${pendingCheckout.orderId}",
                e,
            )
            OrderCreateTransactionResult.Uncertain(
                code = OrderErrorCode.TIMEOUT,
                detail = e.message,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: OrderRtdbErrorException) {
            LOGGER.log(
                Level.WARNING,
                "Order transaction failed (code=${e.error.code}): ${e.error.message}",
            )
            OrderCreateTransactionResult.Uncertain(
                code = mapDatabaseErrorCode(e.error.code),
                detail = e.error.message,
            )
        } catch (e: Exception) {
            LOGGER.log(Level.WARNING, "Order transaction unexpected error", e)
            OrderCreateTransactionResult.Uncertain(code = classifyThrowable(e), detail = e.message)
        }
    }

    override suspend fun verifyOrderOnServer(
        pendingCheckout: PendingCheckout
    ): ServerOrderLookupResult {
        if (!OrderRules.isValidOrderId(pendingCheckout.orderId) || pendingCheckout.uid.isBlank()) {
            return ServerOrderLookupResult.Uncertain(
                code = OrderErrorCode.INVALID_DATA,
                detail = "Invalid pending checkout identifiers",
            )
        }
        val uidBefore = currentAuthUidProvider()?.trim()
        if (uidBefore.isNullOrEmpty() || uidBefore != pendingCheckout.uid) {
            return ServerOrderLookupResult.Uncertain(
                code = OrderErrorCode.UNAUTHENTICATED,
                detail = "Authenticated UID mismatch before server lookup",
            )
        }
        if (!isRtdbConnectedProvider()) {
            return ServerOrderLookupResult.Uncertain(
                code = OrderErrorCode.NETWORK_OR_OFFLINE,
                detail = "RTDB offline; refusing to treat local state as authoritative server read",
            )
        }

        // Perform a direct, cache-bypassing server HTTP(S) read instead of DatabaseReference.get(),
        // which Firebase Android SDK documents may fall back to local cache when unable to reach
        // the backend.
        val serverResponse =
            orderServerReader.fetchOrderFromServer(
                orderId = pendingCheckout.orderId,
                expectedUid = pendingCheckout.uid,
                timeoutMillis = rtdbTimeoutMillis,
            )

        val uidAfter = currentAuthUidProvider()?.trim()
        if (uidAfter.isNullOrEmpty() || uidAfter != pendingCheckout.uid) {
            return ServerOrderLookupResult.Uncertain(
                code = OrderErrorCode.UNAUTHENTICATED,
                detail = "Authenticated UID changed during server lookup",
            )
        }

        return when (serverResponse) {
            is ServerOrderFetchResult.Found -> {
                val parsed =
                    OrderSnapshotMapper.parseOrderMap(
                        expectedOrderId = pendingCheckout.orderId,
                        rawValue = serverResponse.rawMap,
                    )
                if (parsed == null) {
                    ServerOrderLookupResult.ConflictMismatch(pendingCheckout.orderId)
                } else if (OrderRules.matchesPending(parsed, pendingCheckout)) {
                    ServerOrderLookupResult.ConfirmedMatch(parsed)
                } else {
                    verifyAndReconcileHistoricalSnapshot(
                        parsed = parsed,
                        pendingCheckout = pendingCheckout,
                    )
                }
            }

            ServerOrderFetchResult.NotFound -> ServerOrderLookupResult.ConfirmedNotFound

            is ServerOrderFetchResult.Error ->
                ServerOrderLookupResult.Uncertain(
                    code = serverResponse.code,
                    detail = serverResponse.detail,
                )
        }
    }

    private suspend fun verifyAndReconcileHistoricalSnapshot(
        parsed: Order,
        pendingCheckout: PendingCheckout,
    ): ServerOrderLookupResult {
        val parsedFingerprint = OrderRules.computeOrderFingerprint(parsed)
        return try {
            val history =
                pendingCheckoutDao.findSnapshotHistoryByFingerprint(
                    orderId = pendingCheckout.orderId,
                    uid = pendingCheckout.uid,
                    contentFingerprint = parsedFingerprint,
                ) ?: return ServerOrderLookupResult.ConflictMismatch(pendingCheckout.orderId)

            val matchedItems =
                OrderSnapshotMapper.matchesHistoricalSnapshot(
                    order = parsed,
                    pending = pendingCheckout,
                    history = history,
                ) ?: return ServerOrderLookupResult.ConflictMismatch(pendingCheckout.orderId)

            transactionRunner.run {
                val current =
                    pendingCheckoutDao.findByOrderIdAndUid(
                        orderId = pendingCheckout.orderId,
                        uid = pendingCheckout.uid,
                    )
                        ?: throw IllegalStateException(
                            "PendingCheckout ${pendingCheckout.orderId} missing during historical reconciliation"
                        )
                val currentState = PendingCheckoutState.fromStorageValue(current.checkout.state)
                if (currentState == PendingCheckoutState.COMPLETED) {
                    return@run
                }
                if (!currentState.isActive) {
                    throw IllegalStateException(
                        "Cannot reconcile PendingCheckout ${pendingCheckout.orderId} in state=$currentState"
                    )
                }
                val reconciled =
                    OrderSnapshotMapper.fromRoomEntity(current)
                        .copy(
                            deliveryAddress = parsed.deliveryAddress,
                            orderNote = parsed.note,
                            paymentMethod = parsed.paymentMethod,
                            subtotalVnd = history.subtotalVnd,
                            shippingFeeVnd = history.shippingFeeVnd,
                            totalAmountVnd = history.totalAmountVnd,
                            contentFingerprint = history.contentFingerprint,
                            items = matchedItems,
                            updatedAt = clockMillis(),
                        )
                val (header, items) = OrderSnapshotMapper.toRoomEntities(reconciled)
                val updated = pendingCheckoutDao.updateCheckout(header)
                if (updated != 1) {
                    throw IllegalStateException(
                        "Expected 1 reconciled PendingCheckout row, got $updated"
                    )
                }
                pendingCheckoutDao.deleteItemsByOrderId(reconciled.orderId)
                pendingCheckoutDao.insertItems(items)
            }
            ServerOrderLookupResult.ConfirmedMatch(parsed)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LOGGER.log(
                Level.WARNING,
                "Failed to verify or reconcile historical snapshot for ${pendingCheckout.orderId}",
                e,
            )
            ServerOrderLookupResult.Uncertain(
                code = OrderErrorCode.UNKNOWN,
                detail = e.message ?: "Failed to reconcile historical checkout snapshot",
            )
        }
    }

    override suspend fun writeCancellationTombstone(
        pendingCheckout: PendingCheckout
    ): ServerCancellationTombstoneResult {
        if (!OrderRules.isValidOrderId(pendingCheckout.orderId) || pendingCheckout.uid.isBlank()) {
            return ServerCancellationTombstoneResult.Error(
                code = OrderErrorCode.INVALID_DATA,
                detail = "Invalid pending checkout identifiers for cancellation tombstone",
            )
        }
        val uidBefore = currentAuthUidProvider()?.trim()
        if (uidBefore.isNullOrEmpty() || uidBefore != pendingCheckout.uid) {
            return ServerCancellationTombstoneResult.Error(
                code = OrderErrorCode.UNAUTHENTICATED,
                detail = "Authenticated UID mismatch before cancellation tombstone",
            )
        }
        if (!isRtdbConnectedProvider()) {
            return ServerCancellationTombstoneResult.Error(
                code = OrderErrorCode.NETWORK_OR_OFFLINE,
                detail = "RTDB offline; cannot persist atomic server cancellation tombstone",
            )
        }

        val result =
            orderServerReader.writeCancellationTombstone(
                orderId = pendingCheckout.orderId,
                expectedUid = pendingCheckout.uid,
                cancelledAtMillis = clockMillis().coerceAtLeast(1L),
                timeoutMillis = rtdbTimeoutMillis,
            )

        val uidAfter = currentAuthUidProvider()?.trim()
        if (uidAfter.isNullOrEmpty() || uidAfter != pendingCheckout.uid) {
            return ServerCancellationTombstoneResult.Error(
                code = OrderErrorCode.UNAUTHENTICATED,
                detail = "Authenticated UID changed during cancellation tombstone",
            )
        }
        return result
    }

    override fun observeOrder(orderId: String): Flow<DataStreamState<Order?>> = callbackFlow {
        val cleanOrderId = orderId.trim()
        if (cleanOrderId.isEmpty()) {
            trySend(DataStreamState.Error(IllegalArgumentException("Blank orderId")))
            close()
            return@callbackFlow
        }
        trySend(DataStreamState.Loading)
        val ref = firebaseDatabase.getReference(NODE_ORDERS).child(cleanOrderId)
        val listener =
            object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) {
                    if (!snapshot.exists() || snapshot.value == null) {
                        trySend(DataStreamState.Success(null))
                        return
                    }
                    val parsed =
                        OrderSnapshotMapper.parseOrderSnapshot(
                            expectedOrderId = cleanOrderId,
                            snapshot = snapshot,
                        )
                    if (parsed != null) {
                        trySend(DataStreamState.Success(parsed))
                    } else {
                        trySend(
                            DataStreamState.Error(
                                SchemaMappingException(
                                    "Invalid order schema at /$NODE_ORDERS/$cleanOrderId"
                                )
                            )
                        )
                    }
                }

                override fun onCancelled(error: DatabaseError) {
                    LOGGER.log(
                        Level.WARNING,
                        "observeOrder cancelled (code=${error.code}): ${error.message}",
                    )
                    trySend(DataStreamState.Error(error.toException()))
                }
            }
        ref.addValueEventListener(listener)
        awaitClose { ref.removeEventListener(listener) }
    }

    private class OrderRtdbErrorException(val error: DatabaseError) :
        Exception(error.message, error.toException())

    companion object {
        const val NODE_ORDERS: String = "Orders"
        const val NODE_ORDER_CANCELLATIONS: String = "OrderCancellations"
        const val DEFAULT_RTDB_TIMEOUT_MILLIS: Long = 10_000L
        private val LOGGER: Logger =
            Logger.getLogger(FirebaseOrderRepositoryImpl::class.java.simpleName)

        internal fun mapDatabaseErrorCode(code: Int): OrderErrorCode =
            when (code) {
                DatabaseError.PERMISSION_DENIED -> OrderErrorCode.PERMISSION_DENIED
                DatabaseError.DISCONNECTED,
                DatabaseError.NETWORK_ERROR,
                DatabaseError.UNAVAILABLE -> OrderErrorCode.NETWORK_OR_OFFLINE
                DatabaseError.EXPIRED_TOKEN,
                DatabaseError.INVALID_TOKEN -> OrderErrorCode.UNAUTHENTICATED
                else -> OrderErrorCode.UNKNOWN
            }

        internal fun classifyThrowable(e: Throwable): OrderErrorCode {
            if (e is OrderRtdbErrorException) return mapDatabaseErrorCode(e.error.code)
            val msg = e.message.orEmpty().lowercase()
            return when {
                msg.contains("permission denied") || msg.contains("permission_denied") ->
                    OrderErrorCode.PERMISSION_DENIED
                msg.contains("expired") && msg.contains("token") -> OrderErrorCode.UNAUTHENTICATED
                msg.contains("invalid") && msg.contains("token") -> OrderErrorCode.UNAUTHENTICATED
                msg.contains("offline") ||
                    msg.contains("network") ||
                    msg.contains("disconnected") ||
                    msg.contains("unavailable") ||
                    msg.contains("client is offline") -> OrderErrorCode.NETWORK_OR_OFFLINE
                e is DatabaseException -> OrderErrorCode.UNKNOWN
                else -> OrderErrorCode.UNKNOWN
            }
        }
    }
}
