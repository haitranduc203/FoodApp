package com.example.foodapp.data.repository

import androidx.room.withTransaction
import com.example.foodapp.data.local.AppDatabase
import com.example.foodapp.data.local.dao.CartDao
import com.example.foodapp.data.local.dao.PendingCheckoutDao
import com.example.foodapp.data.local.entity.CartEntity
import com.example.foodapp.data.local.entity.GuestCartMergeEntity
import com.example.foodapp.data.local.entity.GuestSessionEntity
import com.example.foodapp.data.mapper.CartEntityMapper
import com.example.foodapp.domain.model.CartItem
import com.example.foodapp.domain.model.CartMergeResult
import com.example.foodapp.domain.model.CartOperationResult
import com.example.foodapp.domain.model.CartOwner
import com.example.foodapp.domain.model.CartRules
import com.example.foodapp.domain.model.Food
import com.example.foodapp.domain.model.GuestSessionInactiveReason
import com.example.foodapp.domain.model.ReorderCartAddition
import com.example.foodapp.domain.model.ReorderCommitSummary
import com.example.foodapp.domain.repository.CartRepository
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

internal interface CartTransactionRunner {
    suspend fun <T> run(block: suspend () -> T): T
}

/**
 * Room-backed implementation of [CartRepository].
 *
 * Guest session isolation:
 * - Every guest cart is bound at creation time to a persisted session row in `guest_sessions` and
 *   stores its rows under `owner_key = "guest:<sessionId>"`.
 * - Clearing a cart (`clearCart`) deletes items for that session while keeping the session
 *   `ACTIVE`; ending or rotating a session (`endGuestSession`, `startNewGuestSession`) transitions
 *   the old session to `ENDED` (`active_slot = NULL`), ensuring stale session IDs can never read,
 *   mutate, delete, or merge items from a newer guest session and can never be reused.
 * - All guest session checks, cart mutations, deletions, session state transitions, and merge
 *   receipts execute atomically inside the same Room SQLite transaction
 *   (`database.withTransaction`).
 *
 * Snapshot pricing policy:
 * - On [addItem], the latest caller-verified [Food] snapshot (`name`, `imagePath`, `priceVnd`)
 *   replaces the line's display snapshot.
 * - On colliding [updateItemNote] or [mergeGuestCartToAccount], the snapshot from the line with the
 *   newer `updatedAt` timestamp is kept (tie-breaking toward target in [updateItemNote] and toward
 *   guest in [mergeGuestCartToAccount] as the more recent browsing session).
 * - Room cart snapshots are display-only; checkout in a later task must re-validate live Firebase
 *   pricing and availability before creating an order.
 */
@Singleton
class CartRepositoryImpl
internal constructor(
    private val cartDao: CartDao,
    private val transactionRunner: CartTransactionRunner,
    private val clockMillis: () -> Long,
    private val sessionIdGenerator: () -> String = { UUID.randomUUID().toString() },
    private val pendingCheckoutDao: PendingCheckoutDao? = null,
) : CartRepository {

    internal constructor(
        database: AppDatabase,
        cartDao: CartDao,
        clockMillis: () -> Long,
        sessionIdGenerator: () -> String = { UUID.randomUUID().toString() },
    ) : this(
        cartDao = cartDao,
        transactionRunner =
            object : CartTransactionRunner {
                override suspend fun <T> run(block: suspend () -> T): T =
                    database.withTransaction { block() }
            },
        clockMillis = clockMillis,
        sessionIdGenerator = sessionIdGenerator,
        pendingCheckoutDao = database.pendingCheckoutDao(),
    )

    @Inject
    constructor(
        database: AppDatabase,
        cartDao: CartDao,
    ) : this(
        database = database,
        cartDao = cartDao,
        clockMillis = System::currentTimeMillis,
        sessionIdGenerator = { UUID.randomUUID().toString() },
    )

    override fun observeActiveGuestOwner(): Flow<CartOwner.Guest?> =
        cartDao
            .observeActiveGuestSession()
            .map { entity -> entity?.let { CartOwner.Guest(it.sessionId) } }
            .distinctUntilChanged()

    override suspend fun getActiveGuestOwner(): CartOwner.Guest? =
        cartDao.findActiveGuestSession()?.let { CartOwner.Guest(it.sessionId) }

    override suspend fun getOrCreateActiveGuestOwner(): CartOperationResult<CartOwner.Guest> {
        return try {
            transactionRunner.run {
                val existing = cartDao.findActiveGuestSession()
                if (existing != null) {
                    return@run CartOperationResult.Success(CartOwner.Guest(existing.sessionId))
                }
                val created = createFreshActiveGuestSessionLocked(clockMillis())
                CartOperationResult.Success(created)
            }
        } catch (abort: AbortOperationTransactionException) {
            abort.result
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            CartOperationResult.StorageError(e)
        }
    }

    override suspend fun endGuestSession(
        guestOwner: CartOwner.Guest,
        clearItems: Boolean,
    ): CartOperationResult<Unit> {
        return try {
            transactionRunner.run {
                requireActiveIfGuest(guestOwner)?.let {
                    return@run it
                }
                if (clearItems) {
                    cartDao.deleteAllByOwner(guestOwner.storageKey)
                }
                val updated = cartDao.markGuestSessionEnded(guestOwner.sessionId, clockMillis())
                if (updated != 1) {
                    throw IllegalStateException(
                        "Expected 1 ended guest session row for sessionId=${guestOwner.sessionId}, got $updated"
                    )
                }
                CartOperationResult.Success(Unit)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            CartOperationResult.StorageError(e)
        }
    }

    override suspend fun startNewGuestSession(
        clearPreviousItems: Boolean
    ): CartOperationResult<CartOwner.Guest> {
        return try {
            transactionRunner.run {
                val now = clockMillis()
                val active = cartDao.findActiveGuestSession()
                if (active != null) {
                    if (clearPreviousItems) {
                        cartDao.deleteAllByOwner(CartOwner.Guest(active.sessionId).storageKey)
                    }
                    val ended = cartDao.markGuestSessionEnded(active.sessionId, now)
                    if (ended != 1) {
                        throw IllegalStateException(
                            "Expected 1 ended guest session row for sessionId=${active.sessionId}, got $ended"
                        )
                    }
                }
                val created = createFreshActiveGuestSessionLocked(now)
                CartOperationResult.Success(created)
            }
        } catch (abort: AbortOperationTransactionException) {
            abort.result
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            CartOperationResult.StorageError(e)
        }
    }

    override suspend fun getPendingGuestOwnersForAccount(
        targetOwner: CartOwner.Account
    ): CartOperationResult<List<CartOwner.Guest>> {
        return try {
            val sessions = cartDao.findPendingGuestSessionsForOwner(targetOwner.storageKey)
            CartOperationResult.Success(sessions.map { CartOwner.Guest(it.sessionId) })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            CartOperationResult.StorageError(e)
        }
    }

    override suspend fun parkActiveGuestSessionForAccount(
        targetOwner: CartOwner.Account,
        startFreshGuest: Boolean,
    ): CartOperationResult<CartOwner.Guest?> {
        return try {
            transactionRunner.run {
                val now = clockMillis()
                val active = cartDao.findActiveGuestSession()
                var parkedOwner: CartOwner.Guest? = null
                if (active != null) {
                    val activeGuest = CartOwner.Guest(active.sessionId)
                    val items = cartDao.getByOwner(activeGuest.storageKey)
                    if (items.isNotEmpty()) {
                        val updated =
                            cartDao.markGuestSessionPendingMerge(
                                sessionId = active.sessionId,
                                targetOwnerKey = targetOwner.storageKey,
                            )
                        if (updated != 1) {
                            throw IllegalStateException(
                                "Expected 1 guest session parked PENDING_MERGE for sessionId=${active.sessionId}, got $updated"
                            )
                        }
                        parkedOwner = activeGuest
                    } else {
                        val ended = cartDao.markGuestSessionEnded(active.sessionId, now)
                        if (ended != 1) {
                            throw IllegalStateException(
                                "Expected 1 empty guest session marked ENDED for sessionId=${active.sessionId}, got $ended"
                            )
                        }
                    }
                }
                if (startFreshGuest) {
                    createFreshActiveGuestSessionLocked(now)
                }
                CartOperationResult.Success(parkedOwner)
            }
        } catch (abort: AbortOperationTransactionException) {
            abort.result
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            CartOperationResult.StorageError(e)
        }
    }

    override suspend fun discardPendingGuestSessionForAccount(
        guestSessionId: String,
        targetOwner: CartOwner.Account,
    ): CartOperationResult<Unit> =
        discardPendingGuestSessionForAccount(
            guestSessionId = guestSessionId,
            targetOwner = targetOwner,
            isWriteStillValid = { true },
        )

    override suspend fun discardPendingGuestSessionForAccount(
        guestSessionId: String,
        targetOwner: CartOwner.Account,
        isWriteStillValid: () -> Boolean,
    ): CartOperationResult<Unit> {
        if (!CartRules.isValidGuestSessionId(guestSessionId)) {
            return CartOperationResult.InvalidInput(
                "guestSessionId must be non-blank, trimmed, and free of control characters"
            )
        }
        if (!isWriteStillValid()) {
            return CartOperationResult.WriteAborted
        }
        return try {
            transactionRunner.run {
                if (!isWriteStillValid()) {
                    throw AbortOperationTransactionException(CartOperationResult.WriteAborted)
                }
                val session =
                    cartDao.findGuestSession(guestSessionId)
                        ?: return@run CartOperationResult.SessionInactive(
                            guestSessionId = guestSessionId,
                            reason = GuestSessionInactiveReason.NOT_FOUND,
                        )
                if (
                    session.state != GuestSessionEntity.STATE_PENDING_MERGE ||
                        session.pendingTargetOwnerKey != targetOwner.storageKey
                ) {
                    val reason =
                        when (session.state) {
                            GuestSessionEntity.STATE_MERGED -> GuestSessionInactiveReason.MERGED
                            else -> GuestSessionInactiveReason.ENDED
                        }
                    return@run CartOperationResult.SessionInactive(
                        guestSessionId = guestSessionId,
                        reason = reason,
                    )
                }
                if (!isWriteStillValid()) {
                    throw AbortOperationTransactionException(CartOperationResult.WriteAborted)
                }
                val guestKey = CartOwner.Guest(guestSessionId).storageKey
                cartDao.deleteAllByOwner(guestKey)
                val updated =
                    cartDao.markPendingGuestSessionEndedForOwner(
                        sessionId = guestSessionId,
                        targetOwnerKey = targetOwner.storageKey,
                        endedAt = clockMillis(),
                    )
                if (updated != 1) {
                    throw IllegalStateException(
                        "Expected 1 pending guest session ended for sessionId=$guestSessionId, got $updated"
                    )
                }
                if (!isWriteStillValid()) {
                    throw AbortOperationTransactionException(CartOperationResult.WriteAborted)
                }
                CartOperationResult.Success(Unit)
            }
        } catch (abort: AbortOperationTransactionException) {
            abort.result
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            CartOperationResult.StorageError(e)
        }
    }

    override fun observeCart(owner: CartOwner): Flow<List<CartItem>> {
        val entitiesFlow =
            when (owner) {
                is CartOwner.Guest -> cartDao.observeActiveGuestItems(owner.sessionId)
                is CartOwner.Account -> cartDao.observeByOwner(owner.storageKey)
            }
        return entitiesFlow
            .map { entities -> entities.map(CartEntityMapper::toDomain) }
            .distinctUntilChanged()
    }

    override suspend fun getCartSnapshot(owner: CartOwner): List<CartItem> {
        val entities =
            when (owner) {
                is CartOwner.Guest -> cartDao.getActiveOrPendingGuestItems(owner.sessionId)
                is CartOwner.Account -> cartDao.getByOwner(owner.storageKey)
            }
        return entities.map(CartEntityMapper::toDomain)
    }

    override suspend fun addItem(
        owner: CartOwner,
        food: Food,
        quantity: Int,
        note: String?,
        rejectIfExistingPriceDiffers: Boolean,
        isWriteStillValid: () -> Boolean,
    ): CartOperationResult<CartItem> {
        val invalidFoodReason = CartRules.validateFoodForCart(food)
        if (invalidFoodReason != null) {
            return CartOperationResult.InvalidFood(invalidFoodReason)
        }
        if (quantity < CartRules.MIN_LINE_QUANTITY) {
            return CartOperationResult.InvalidQuantity(quantity)
        }
        if (quantity > CartRules.MAX_LINE_QUANTITY) {
            return CartOperationResult.QuantityLimitExceeded(
                currentQuantity = 0,
                requestedQuantity = quantity,
            )
        }

        val ownerKey = owner.storageKey
        val normalizedNote = CartRules.normalizeNote(note)

        return try {
            transactionRunner.run {
                if (!isWriteStillValid()) {
                    return@run CartOperationResult.WriteAborted
                }
                requireActiveIfGuest(owner)?.let {
                    return@run it
                }
                val now = clockMillis()
                val existing = cartDao.findByOwnerFoodAndNote(ownerKey, food.id, normalizedNote)
                if (existing != null) {
                    if (rejectIfExistingPriceDiffers && existing.unitPriceVnd != food.priceVnd) {
                        return@run CartOperationResult.PriceChangedConflict(
                            cartItemId = existing.id,
                            storedUnitPriceVnd = existing.unitPriceVnd,
                            attemptedUnitPriceVnd = food.priceVnd,
                        )
                    }
                    val mergedQuantity =
                        CartRules.addWithinLineLimit(existing.quantity, quantity)
                            ?: return@run CartOperationResult.QuantityLimitExceeded(
                                currentQuantity = existing.quantity,
                                requestedQuantity = quantity,
                            )
                    if (!isWriteStillValid()) {
                        return@run CartOperationResult.WriteAborted
                    }
                    val updated =
                        existing.copy(
                            foodName = food.name,
                            imagePath = food.imagePath,
                            unitPriceVnd = food.priceVnd,
                            quantity = mergedQuantity,
                            updatedAt = now,
                        )
                    val affected = cartDao.update(updated)
                    if (affected != 1) {
                        throw IllegalStateException(
                            "Expected 1 updated row for cartItemId=${existing.id}, got $affected"
                        )
                    }
                    CartOperationResult.Success(CartEntityMapper.toDomain(updated))
                } else {
                    if (!isWriteStillValid()) {
                        return@run CartOperationResult.WriteAborted
                    }
                    val entity =
                        CartEntity(
                            ownerKey = ownerKey,
                            foodId = food.id,
                            foodName = food.name,
                            imagePath = food.imagePath,
                            unitPriceVnd = food.priceVnd,
                            quantity = quantity,
                            normalizedNote = normalizedNote,
                            createdAt = now,
                            updatedAt = now,
                        )
                    val insertedId = cartDao.insert(entity)
                    CartOperationResult.Success(
                        CartEntityMapper.toDomain(entity.copy(id = insertedId))
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            CartOperationResult.StorageError(e)
        }
    }

    override suspend fun addItemToNewFirstGuestIfNone(
        food: Food,
        quantity: Int,
        note: String?,
        isWriteStillValid: () -> Boolean,
    ): CartOperationResult<CartItem> {
        val invalidFoodReason = CartRules.validateFoodForCart(food)
        if (invalidFoodReason != null) {
            return CartOperationResult.InvalidFood(invalidFoodReason)
        }
        if (quantity < CartRules.MIN_LINE_QUANTITY) {
            return CartOperationResult.InvalidQuantity(quantity)
        }
        if (quantity > CartRules.MAX_LINE_QUANTITY) {
            return CartOperationResult.QuantityLimitExceeded(
                currentQuantity = 0,
                requestedQuantity = quantity,
            )
        }

        val normalizedNote = CartRules.normalizeNote(note)

        return try {
            transactionRunner.run {
                if (!isWriteStillValid()) {
                    return@run CartOperationResult.WriteAborted
                }
                val existing = cartDao.findActiveGuestSession()
                if (existing != null) {
                    return@run CartOperationResult.SessionInactive(
                        guestSessionId = existing.sessionId,
                        reason = GuestSessionInactiveReason.ALREADY_ACTIVE,
                    )
                }
                val now = clockMillis()
                val createdOwner = createFreshActiveGuestSessionLocked(now)
                if (!isWriteStillValid()) {
                    throw AbortOperationTransactionException(CartOperationResult.WriteAborted)
                }
                val entity =
                    CartEntity(
                        ownerKey = createdOwner.storageKey,
                        foodId = food.id,
                        foodName = food.name,
                        imagePath = food.imagePath,
                        unitPriceVnd = food.priceVnd,
                        quantity = quantity,
                        normalizedNote = normalizedNote,
                        createdAt = now,
                        updatedAt = now,
                    )
                val insertedId = cartDao.insert(entity)
                CartOperationResult.Success(CartEntityMapper.toDomain(entity.copy(id = insertedId)))
            }
        } catch (abort: AbortOperationTransactionException) {
            abort.result
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            CartOperationResult.StorageError(e)
        }
    }

    override suspend fun updateItemQuantity(
        owner: CartOwner,
        cartItemId: Long,
        newQuantity: Int,
    ): CartOperationResult<CartItem> {
        if (cartItemId <= 0L) {
            return CartOperationResult.NotFound
        }
        if (newQuantity < CartRules.MIN_LINE_QUANTITY) {
            return CartOperationResult.InvalidQuantity(newQuantity)
        }
        if (newQuantity > CartRules.MAX_LINE_QUANTITY) {
            return CartOperationResult.QuantityLimitExceeded(
                currentQuantity = 0,
                requestedQuantity = newQuantity,
            )
        }

        val ownerKey = owner.storageKey
        return try {
            transactionRunner.run {
                requireActiveIfGuest(owner)?.let {
                    return@run it
                }
                val existing =
                    cartDao.findByIdAndOwner(cartItemId, ownerKey)
                        ?: return@run CartOperationResult.NotFound
                val updated = existing.copy(quantity = newQuantity, updatedAt = clockMillis())
                val affected = cartDao.update(updated)
                if (affected != 1) {
                    throw IllegalStateException(
                        "Expected 1 updated row for cartItemId=$cartItemId, got $affected"
                    )
                }
                CartOperationResult.Success(CartEntityMapper.toDomain(updated))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            CartOperationResult.StorageError(e)
        }
    }

    override suspend fun adjustItemQuantity(
        owner: CartOwner,
        cartItemId: Long,
        delta: Int,
        expectedFoodId: String?,
        expectedUnitPriceVnd: Long?,
        isWriteStillValid: () -> Boolean,
    ): CartOperationResult<CartItem> {
        if (cartItemId <= 0L) {
            return CartOperationResult.NotFound
        }
        if (delta == 0) {
            return CartOperationResult.InvalidQuantity(0)
        }

        val ownerKey = owner.storageKey
        return try {
            transactionRunner.run {
                if (!isWriteStillValid()) {
                    return@run CartOperationResult.WriteAborted
                }
                requireActiveIfGuest(owner)?.let {
                    return@run it
                }
                val existing =
                    cartDao.findByIdAndOwner(cartItemId, ownerKey)
                        ?: return@run CartOperationResult.NotFound
                if (expectedFoodId != null && existing.foodId != expectedFoodId) {
                    return@run CartOperationResult.NotFound
                }
                if (expectedUnitPriceVnd != null && existing.unitPriceVnd != expectedUnitPriceVnd) {
                    return@run CartOperationResult.PriceChangedConflict(
                        cartItemId = existing.id,
                        storedUnitPriceVnd = existing.unitPriceVnd,
                        attemptedUnitPriceVnd = expectedUnitPriceVnd,
                    )
                }
                val targetQuantity =
                    if (delta > 0) {
                        CartRules.addWithinLineLimit(existing.quantity, delta)
                            ?: return@run CartOperationResult.QuantityLimitExceeded(
                                currentQuantity = existing.quantity,
                                requestedQuantity = delta,
                            )
                    } else {
                        val candidate = existing.quantity.toLong() + delta.toLong()
                        if (candidate < CartRules.MIN_LINE_QUANTITY) {
                            return@run CartOperationResult.InvalidQuantity(
                                candidate
                                    .coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong())
                                    .toInt()
                            )
                        }
                        candidate.toInt()
                    }
                if (!isWriteStillValid()) {
                    return@run CartOperationResult.WriteAborted
                }
                val updated = existing.copy(quantity = targetQuantity, updatedAt = clockMillis())
                val affected = cartDao.update(updated)
                if (affected != 1) {
                    throw IllegalStateException(
                        "Expected 1 updated row for cartItemId=$cartItemId, got $affected"
                    )
                }
                CartOperationResult.Success(CartEntityMapper.toDomain(updated))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            CartOperationResult.StorageError(e)
        }
    }

    override suspend fun updateItemNote(
        owner: CartOwner,
        cartItemId: Long,
        newNote: String?,
        rejectIfMergedPriceDiffers: Boolean,
    ): CartOperationResult<CartItem> {
        if (cartItemId <= 0L) {
            return CartOperationResult.NotFound
        }
        val ownerKey = owner.storageKey
        val normalizedTargetNote = CartRules.normalizeNote(newNote)

        return try {
            transactionRunner.run {
                requireActiveIfGuest(owner)?.let {
                    return@run it
                }
                val source =
                    cartDao.findByIdAndOwner(cartItemId, ownerKey)
                        ?: return@run CartOperationResult.NotFound
                if (source.normalizedNote == normalizedTargetNote) {
                    return@run CartOperationResult.Success(CartEntityMapper.toDomain(source))
                }

                val now = clockMillis()
                val target =
                    cartDao.findByOwnerFoodAndNote(ownerKey, source.foodId, normalizedTargetNote)
                if (target == null) {
                    val updated =
                        source.copy(normalizedNote = normalizedTargetNote, updatedAt = now)
                    val affected = cartDao.update(updated)
                    if (affected != 1) {
                        throw IllegalStateException(
                            "Expected 1 updated row for cartItemId=${source.id}, got $affected"
                        )
                    }
                    CartOperationResult.Success(CartEntityMapper.toDomain(updated))
                } else {
                    if (rejectIfMergedPriceDiffers && source.unitPriceVnd != target.unitPriceVnd) {
                        return@run CartOperationResult.PriceChangedConflict(
                            cartItemId = target.id,
                            storedUnitPriceVnd = target.unitPriceVnd,
                            attemptedUnitPriceVnd = source.unitPriceVnd,
                        )
                    }
                    val mergedQuantity =
                        CartRules.addWithinLineLimit(target.quantity, source.quantity)
                            ?: return@run CartOperationResult.QuantityLimitExceeded(
                                currentQuantity = target.quantity,
                                requestedQuantity = source.quantity,
                            )
                    val takeSourceSnapshot = source.updatedAt > target.updatedAt
                    val mergedTarget =
                        target.copy(
                            foodName = if (takeSourceSnapshot) source.foodName else target.foodName,
                            imagePath =
                                if (takeSourceSnapshot) source.imagePath else target.imagePath,
                            unitPriceVnd =
                                if (takeSourceSnapshot) source.unitPriceVnd
                                else target.unitPriceVnd,
                            quantity = mergedQuantity,
                            updatedAt = now,
                        )
                    val updatedRows = cartDao.update(mergedTarget)
                    if (updatedRows != 1) {
                        throw IllegalStateException(
                            "Expected 1 merged target row for cartItemId=${target.id}, got $updatedRows"
                        )
                    }
                    val deletedRows = cartDao.deleteByIdAndOwner(source.id, ownerKey)
                    if (deletedRows != 1) {
                        throw IllegalStateException(
                            "Expected 1 deleted source row for cartItemId=${source.id}, got $deletedRows"
                        )
                    }
                    CartOperationResult.Success(CartEntityMapper.toDomain(mergedTarget))
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            CartOperationResult.StorageError(e)
        }
    }

    override suspend fun updateItemPriceSnapshot(
        owner: CartOwner,
        cartItemId: Long,
        expectedCurrentUnitPriceVnd: Long,
        verifiedFood: Food,
        isWriteStillValid: () -> Boolean,
    ): CartOperationResult<CartItem> {
        if (cartItemId <= 0L) {
            return CartOperationResult.NotFound
        }
        val invalidFoodReason = CartRules.validateFoodForCart(verifiedFood)
        if (invalidFoodReason != null) {
            return CartOperationResult.InvalidFood(invalidFoodReason)
        }
        if (expectedCurrentUnitPriceVnd <= 0L) {
            return CartOperationResult.InvalidInput("expectedCurrentUnitPriceVnd must be positive")
        }

        val ownerKey = owner.storageKey
        return try {
            transactionRunner.run {
                if (!isWriteStillValid()) {
                    return@run CartOperationResult.WriteAborted
                }
                requireActiveIfGuest(owner)?.let {
                    return@run it
                }
                val existing =
                    cartDao.findByIdAndOwner(cartItemId, ownerKey)
                        ?: return@run CartOperationResult.NotFound
                if (existing.foodId != verifiedFood.id) {
                    return@run CartOperationResult.InvalidInput(
                        "Cart item foodId=${existing.foodId} does not match verified foodId=${verifiedFood.id}"
                    )
                }
                if (existing.unitPriceVnd != expectedCurrentUnitPriceVnd) {
                    return@run CartOperationResult.PriceChangedConflict(
                        cartItemId = existing.id,
                        storedUnitPriceVnd = existing.unitPriceVnd,
                        attemptedUnitPriceVnd = verifiedFood.priceVnd,
                    )
                }
                if (!isWriteStillValid()) {
                    return@run CartOperationResult.WriteAborted
                }
                val updated =
                    existing.copy(
                        foodName = verifiedFood.name,
                        imagePath = verifiedFood.imagePath,
                        unitPriceVnd = verifiedFood.priceVnd,
                        updatedAt = clockMillis(),
                    )
                val affected = cartDao.update(updated)
                if (affected != 1) {
                    throw IllegalStateException(
                        "Expected 1 updated row for cartItemId=$cartItemId, got $affected"
                    )
                }
                CartOperationResult.Success(CartEntityMapper.toDomain(updated))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            CartOperationResult.StorageError(e)
        }
    }

    override suspend fun removeItem(
        owner: CartOwner,
        cartItemId: Long,
    ): CartOperationResult<CartItem> {
        if (cartItemId <= 0L) {
            return CartOperationResult.NotFound
        }
        val ownerKey = owner.storageKey
        return try {
            transactionRunner.run {
                requireActiveIfGuest(owner)?.let {
                    return@run it
                }
                val existing =
                    cartDao.findByIdAndOwner(cartItemId, ownerKey)
                        ?: return@run CartOperationResult.NotFound
                val deleted = cartDao.deleteByIdAndOwner(cartItemId, ownerKey)
                if (deleted == 0) {
                    return@run CartOperationResult.NotFound
                }
                if (deleted != 1) {
                    throw IllegalStateException(
                        "Expected 1 deleted row for cartItemId=$cartItemId, got $deleted"
                    )
                }
                CartOperationResult.Success(CartEntityMapper.toDomain(existing))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            CartOperationResult.StorageError(e)
        }
    }

    override suspend fun clearCart(owner: CartOwner): CartOperationResult<Int> {
        val ownerKey = owner.storageKey
        return try {
            transactionRunner.run {
                requireActiveIfGuest(owner)?.let {
                    return@run it
                }
                val deleted = cartDao.deleteAllByOwner(ownerKey)
                CartOperationResult.Success(deleted)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            CartOperationResult.StorageError(e)
        }
    }

    override suspend fun mergeGuestCartToAccount(
        guestSessionId: String,
        targetOwner: CartOwner.Account,
        rejectOnPriceConflict: Boolean,
    ): CartMergeResult =
        mergeGuestCartToAccountInternal(
            guestSessionId = guestSessionId,
            targetOwner = targetOwner,
            rejectOnPriceConflict = rejectOnPriceConflict,
            parkActiveSessionOnConflict = false,
        )

    override suspend fun claimAndMergeGuestCartToAccount(
        guestSessionId: String,
        targetOwner: CartOwner.Account,
        rejectOnPriceConflict: Boolean,
    ): CartMergeResult =
        mergeGuestCartToAccountInternal(
            guestSessionId = guestSessionId,
            targetOwner = targetOwner,
            rejectOnPriceConflict = rejectOnPriceConflict,
            parkActiveSessionOnConflict = true,
        )

    private suspend fun mergeGuestCartToAccountInternal(
        guestSessionId: String,
        targetOwner: CartOwner.Account,
        rejectOnPriceConflict: Boolean,
        parkActiveSessionOnConflict: Boolean,
    ): CartMergeResult {
        if (!CartRules.isValidGuestSessionId(guestSessionId)) {
            return CartMergeResult.InvalidInput(
                "guestSessionId must be non-blank, trimmed, and free of control characters"
            )
        }

        val guestOwnerKey = CartOwner.Guest(guestSessionId).storageKey
        val targetOwnerKey = targetOwner.storageKey
        return try {
            transactionRunner.run {
                val existingReceipt = cartDao.findGuestMergeReceipt(guestSessionId)
                if (existingReceipt != null) {
                    if (existingReceipt.targetOwnerKey == targetOwnerKey) {
                        return@run CartMergeResult.AlreadyMerged(
                            guestSessionId = guestSessionId,
                            targetOwner = targetOwner,
                            mergedLineCount = existingReceipt.mergedLineCount,
                            mergedTotalQuantity = existingReceipt.mergedTotalQuantity,
                        )
                    }
                    val previousOwner =
                        CartOwner.fromStorageKey(existingReceipt.targetOwnerKey)
                            as CartOwner.Account
                    return@run CartMergeResult.SessionConflict(
                        guestSessionId = guestSessionId,
                        mergedIntoOwner = previousOwner,
                    )
                }

                val session =
                    cartDao.findGuestSession(guestSessionId)
                        ?: return@run CartMergeResult.SessionInactive(
                            guestSessionId = guestSessionId,
                            reason = GuestSessionInactiveReason.NOT_FOUND,
                        )
                when (session.state) {
                    GuestSessionEntity.STATE_ACTIVE -> Unit
                    GuestSessionEntity.STATE_PENDING_MERGE -> {
                        val boundKey = session.pendingTargetOwnerKey
                        if (boundKey != targetOwnerKey) {
                            val boundAccount =
                                boundKey?.let { CartOwner.fromStorageKey(it) as? CartOwner.Account }
                            return@run if (boundAccount != null) {
                                CartMergeResult.SessionConflict(
                                    guestSessionId = guestSessionId,
                                    mergedIntoOwner = boundAccount,
                                )
                            } else {
                                CartMergeResult.SessionInactive(
                                    guestSessionId = guestSessionId,
                                    reason = GuestSessionInactiveReason.ENDED,
                                )
                            }
                        }
                    }
                    GuestSessionEntity.STATE_ENDED ->
                        return@run CartMergeResult.SessionInactive(
                            guestSessionId = guestSessionId,
                            reason = GuestSessionInactiveReason.ENDED,
                        )
                    GuestSessionEntity.STATE_MERGED ->
                        throw IllegalStateException(
                            "Guest session '$guestSessionId' is marked MERGED without a merge receipt"
                        )
                    else ->
                        throw IllegalStateException(
                            "Unknown guest session state '${session.state}' for '$guestSessionId'"
                        )
                }

                val now = clockMillis()
                val guestItems = cartDao.getByOwner(guestOwnerKey)
                val plannedUpdates = mutableListOf<CartEntity>()
                val plannedInserts = mutableListOf<CartEntity>()
                var mergedQuantityTotal = 0

                // Pre-validate every guest line BEFORE mutating any cart_items so that when
                // parkActiveSessionOnConflict=true, a conflict can atomically commit
                // PENDING_MERGE ownership in SQLite with zero cart_items or receipt mutation.
                for (guestItem in guestItems) {
                    if (!CartRules.isValidLineQuantity(guestItem.quantity)) {
                        val conflict =
                            CartMergeResult.InvalidInput(
                                "Stored guest item id=${guestItem.id} has invalid quantity=${guestItem.quantity}"
                            )
                        if (
                            parkActiveSessionOnConflict &&
                                session.state == GuestSessionEntity.STATE_ACTIVE
                        ) {
                            parkActiveSessionInsideTx(guestSessionId, targetOwnerKey)
                        }
                        return@run conflict
                    }
                    val existingAccountItem =
                        cartDao.findByOwnerFoodAndNote(
                            ownerKey = targetOwnerKey,
                            foodId = guestItem.foodId,
                            normalizedNote = guestItem.normalizedNote,
                        )
                    if (existingAccountItem != null) {
                        if (
                            rejectOnPriceConflict &&
                                existingAccountItem.unitPriceVnd != guestItem.unitPriceVnd
                        ) {
                            val conflict =
                                CartMergeResult.PriceChangedConflict(
                                    foodId = guestItem.foodId,
                                    normalizedNote = guestItem.normalizedNote,
                                    existingAccountUnitPriceVnd = existingAccountItem.unitPriceVnd,
                                    guestUnitPriceVnd = guestItem.unitPriceVnd,
                                )
                            if (
                                parkActiveSessionOnConflict &&
                                    session.state == GuestSessionEntity.STATE_ACTIVE
                            ) {
                                parkActiveSessionInsideTx(guestSessionId, targetOwnerKey)
                            }
                            return@run conflict
                        }
                        val mergedQuantity =
                            CartRules.addWithinLineLimit(
                                existingAccountItem.quantity,
                                guestItem.quantity,
                            )
                        if (mergedQuantity == null) {
                            val conflict =
                                CartMergeResult.QuantityLimitExceeded(
                                    foodId = guestItem.foodId,
                                    normalizedNote = guestItem.normalizedNote,
                                    existingAccountQuantity = existingAccountItem.quantity,
                                    guestQuantity = guestItem.quantity,
                                )
                            if (
                                parkActiveSessionOnConflict &&
                                    session.state == GuestSessionEntity.STATE_ACTIVE
                            ) {
                                parkActiveSessionInsideTx(guestSessionId, targetOwnerKey)
                            }
                            return@run conflict
                        }
                        val takeGuestSnapshot = guestItem.updatedAt >= existingAccountItem.updatedAt
                        plannedUpdates.add(
                            existingAccountItem.copy(
                                foodName =
                                    if (takeGuestSnapshot) guestItem.foodName
                                    else existingAccountItem.foodName,
                                imagePath =
                                    if (takeGuestSnapshot) guestItem.imagePath
                                    else existingAccountItem.imagePath,
                                unitPriceVnd =
                                    if (takeGuestSnapshot) guestItem.unitPriceVnd
                                    else existingAccountItem.unitPriceVnd,
                                quantity = mergedQuantity,
                                updatedAt = now,
                            )
                        )
                    } else {
                        plannedInserts.add(
                            CartEntity(
                                ownerKey = targetOwnerKey,
                                foodId = guestItem.foodId,
                                foodName = guestItem.foodName,
                                imagePath = guestItem.imagePath,
                                unitPriceVnd = guestItem.unitPriceVnd,
                                quantity = guestItem.quantity,
                                normalizedNote = guestItem.normalizedNote,
                                createdAt = guestItem.createdAt,
                                updatedAt = now,
                            )
                        )
                    }
                    mergedQuantityTotal += guestItem.quantity
                }

                for (updatedAccountItem in plannedUpdates) {
                    val affected = cartDao.update(updatedAccountItem)
                    if (affected != 1) {
                        throw IllegalStateException(
                            "Expected 1 updated account cart row for id=${updatedAccountItem.id}, got $affected"
                        )
                    }
                }
                for (newAccountItem in plannedInserts) {
                    cartDao.insert(newAccountItem)
                }

                if (guestItems.isNotEmpty()) {
                    val deletedGuestRows = cartDao.deleteAllByOwner(guestOwnerKey)
                    if (deletedGuestRows != guestItems.size) {
                        throw IllegalStateException(
                            "Expected to clear ${guestItems.size} guest cart rows for sessionId=$guestSessionId, deleted $deletedGuestRows"
                        )
                    }
                }

                val markedMerged =
                    cartDao.markGuestSessionMerged(guestSessionId, targetOwnerKey, now)
                if (markedMerged != 1) {
                    throw IllegalStateException(
                        "Expected 1 guest session row marked MERGED for sessionId=$guestSessionId, got $markedMerged"
                    )
                }

                cartDao.insertGuestMergeReceipt(
                    GuestCartMergeEntity(
                        guestSessionId = guestSessionId,
                        targetOwnerKey = targetOwnerKey,
                        mergedLineCount = guestItems.size,
                        mergedTotalQuantity = mergedQuantityTotal,
                        mergedAt = now,
                    )
                )

                CartMergeResult.Merged(
                    guestSessionId = guestSessionId,
                    targetOwner = targetOwner,
                    mergedLineCount = guestItems.size,
                    mergedTotalQuantity = mergedQuantityTotal,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            CartMergeResult.StorageError(e)
        }
    }

    private suspend fun parkActiveSessionInsideTx(guestSessionId: String, targetOwnerKey: String) {
        val parked =
            cartDao.markGuestSessionPendingMerge(
                sessionId = guestSessionId,
                targetOwnerKey = targetOwnerKey,
            )
        if (parked != 1) {
            throw IllegalStateException(
                "Expected 1 active guest session parked PENDING_MERGE for sessionId=$guestSessionId, got $parked"
            )
        }
    }

    override suspend fun addReorderItemsAtomic(
        owner: CartOwner.Account,
        items: List<ReorderCartAddition>,
        isWriteStillValid: () -> Boolean,
    ): CartOperationResult<ReorderCommitSummary> {
        if (items.isEmpty()) {
            return CartOperationResult.InvalidInput("Reorder items list must not be empty")
        }
        for (item in items) {
            val invalidFoodReason = CartRules.validateFoodForCart(item.food)
            if (invalidFoodReason != null) {
                return CartOperationResult.InvalidFood(invalidFoodReason)
            }
            if (item.quantity < CartRules.MIN_LINE_QUANTITY) {
                return CartOperationResult.InvalidQuantity(item.quantity)
            }
            if (item.quantity > CartRules.MAX_LINE_QUANTITY) {
                return CartOperationResult.QuantityLimitExceeded(
                    currentQuantity = 0,
                    requestedQuantity = item.quantity,
                )
            }
        }
        if (!isWriteStillValid()) {
            return CartOperationResult.WriteAborted
        }

        val ownerKey = owner.storageKey
        return try {
            transactionRunner.run {
                if (!isWriteStillValid()) {
                    throw AbortOperationTransactionException(CartOperationResult.WriteAborted)
                }
                if (pendingCheckoutDao?.findActiveForUid(owner.uid) != null) {
                    throw AbortOperationTransactionException(
                        CartOperationResult.PendingCheckoutBlocked
                    )
                }
                val now = clockMillis()
                var addedLines = 0
                var addedTotalQuantity = 0

                for (addition in items) {
                    if (!isWriteStillValid()) {
                        throw AbortOperationTransactionException(CartOperationResult.WriteAborted)
                    }
                    val normalizedNote = CartRules.normalizeNote(addition.normalizedNote)
                    val existing =
                        cartDao.findByOwnerFoodAndNote(ownerKey, addition.food.id, normalizedNote)
                    if (existing != null) {
                        val mergedQuantity =
                            CartRules.addWithinLineLimit(existing.quantity, addition.quantity)
                                ?: throw AbortOperationTransactionException(
                                    CartOperationResult.QuantityLimitExceeded(
                                        currentQuantity = existing.quantity,
                                        requestedQuantity = addition.quantity,
                                    )
                                )
                        val updated =
                            existing.copy(
                                foodName = addition.food.name,
                                imagePath = addition.food.imagePath,
                                unitPriceVnd = addition.food.priceVnd,
                                quantity = mergedQuantity,
                                updatedAt = now,
                            )
                        val affected = cartDao.update(updated)
                        if (affected != 1) {
                            throw IllegalStateException(
                                "Expected 1 updated row for cartItemId=${existing.id}, got $affected"
                            )
                        }
                    } else {
                        val entity =
                            CartEntity(
                                ownerKey = ownerKey,
                                foodId = addition.food.id,
                                foodName = addition.food.name,
                                imagePath = addition.food.imagePath,
                                unitPriceVnd = addition.food.priceVnd,
                                quantity = addition.quantity,
                                normalizedNote = normalizedNote,
                                createdAt = now,
                                updatedAt = now,
                            )
                        cartDao.insert(entity)
                    }
                    addedLines++
                    addedTotalQuantity += addition.quantity
                }

                if (!isWriteStillValid()) {
                    throw AbortOperationTransactionException(CartOperationResult.WriteAborted)
                }
                if (pendingCheckoutDao?.findActiveForUid(owner.uid) != null) {
                    throw AbortOperationTransactionException(
                        CartOperationResult.PendingCheckoutBlocked
                    )
                }
                CartOperationResult.Success(
                    ReorderCommitSummary(
                        addedLineCount = addedLines,
                        addedTotalQuantity = addedTotalQuantity,
                    )
                )
            }
        } catch (abort: AbortOperationTransactionException) {
            abort.result
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            CartOperationResult.StorageError(e)
        }
    }

    private suspend fun createFreshActiveGuestSessionLocked(now: Long): CartOwner.Guest {
        val candidateId = sessionIdGenerator()
        if (!CartRules.isValidGuestSessionId(candidateId)) {
            throw AbortOperationTransactionException(
                CartOperationResult.InvalidInput(
                    "Generated guestSessionId must be non-blank, trimmed, and free of control characters"
                )
            )
        }
        if (
            cartDao.findGuestSession(candidateId) != null ||
                cartDao.findGuestMergeReceipt(candidateId) != null
        ) {
            throw AbortOperationTransactionException(
                CartOperationResult.InvalidInput(
                    "Guest session ID '$candidateId' already exists and cannot be reused"
                )
            )
        }
        cartDao.insertGuestSession(
            GuestSessionEntity(
                sessionId = candidateId,
                state = GuestSessionEntity.STATE_ACTIVE,
                activeSlot = GuestSessionEntity.ACTIVE_SLOT_VALUE,
                createdAt = now,
                endedAt = null,
            )
        )
        return CartOwner.Guest(candidateId)
    }

    private suspend fun requireActiveIfGuest(
        owner: CartOwner
    ): CartOperationResult.SessionInactive? {
        if (owner !is CartOwner.Guest) return null
        val session =
            cartDao.findGuestSession(owner.sessionId)
                ?: return CartOperationResult.SessionInactive(
                    guestSessionId = owner.sessionId,
                    reason = GuestSessionInactiveReason.NOT_FOUND,
                )
        return when (session.state) {
            GuestSessionEntity.STATE_ACTIVE -> null
            GuestSessionEntity.STATE_PENDING_MERGE,
            GuestSessionEntity.STATE_ENDED ->
                CartOperationResult.SessionInactive(
                    guestSessionId = owner.sessionId,
                    reason = GuestSessionInactiveReason.ENDED,
                )
            GuestSessionEntity.STATE_MERGED ->
                CartOperationResult.SessionInactive(
                    guestSessionId = owner.sessionId,
                    reason = GuestSessionInactiveReason.MERGED,
                )
            else ->
                throw IllegalStateException(
                    "Unknown guest session state '${session.state}' for '${owner.sessionId}'"
                )
        }
    }

    private class AbortOperationTransactionException(val result: CartOperationResult<Nothing>) :
        RuntimeException()
}
