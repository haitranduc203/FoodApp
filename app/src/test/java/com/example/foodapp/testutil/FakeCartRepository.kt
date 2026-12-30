package com.example.foodapp.testutil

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
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map

open class FakeCartRepository : CartRepository {
    private val nextItemId = AtomicLong(1L)
    private val nextSessionIndex = AtomicLong(1L)
    private val clock = AtomicLong(1_000L)

    private val activeGuestOwner = MutableStateFlow<CartOwner.Guest?>(null)
    private val sessionStates = LinkedHashMap<String, String>()
    private val pendingOwnerBySession = LinkedHashMap<String, CartOwner.Account>()
    private val itemsByOwner = MutableStateFlow<Map<String, List<CartItem>>>(emptyMap())

    var startNewGuestSessionCount: Int = 0
        private set

    var clearCartCallCount: Int = 0
        private set

    var addItemCallCount: Int = 0
        private set

    var updateQuantityCallCount: Int = 0
        private set

    var updateNoteCallCount: Int = 0
        private set

    var updatePriceSnapshotCallCount: Int = 0
        private set

    var observeError: Throwable? = null
    var onAddItemHook: (suspend () -> Unit)? = null
    var onAddFirstGuestItemHook: (suspend () -> Unit)? = null
    var onUpdateQuantityHook: (suspend () -> Unit)? = null
    var onUpdateNoteHook: (suspend () -> Unit)? = null
    var onUpdatePriceHook: (suspend () -> Unit)? = null
    var onRemoveItemHook: (suspend () -> Unit)? = null
    var onClearCartHook: (suspend () -> Unit)? = null
    var forcedWriteError: Throwable? = null

    fun setActiveGuestDirect(sessionId: String): CartOwner.Guest {
        activeGuestOwner.value?.let { prev -> sessionStates[prev.sessionId] = "ENDED" }
        val owner = CartOwner.Guest(sessionId)
        sessionStates[sessionId] = "ACTIVE"
        activeGuestOwner.value = owner
        return owner
    }

    fun seedItem(
        owner: CartOwner,
        food: Food,
        quantity: Int,
        note: String = "",
        unitPriceVnd: Long = food.priceVnd,
    ): CartItem {
        val id = nextItemId.getAndIncrement()
        val now = clock.getAndAdd(10L)
        val item =
            CartItem(
                foodId = food.id,
                foodName = food.name,
                imagePath = food.imagePath,
                unitPriceVnd = unitPriceVnd,
                quantity = quantity,
                note = CartRules.normalizeNote(note),
                id = id,
                owner = owner,
                createdAt = now,
                updatedAt = now,
            )
        updateOwnerItems(owner.storageKey) { it + item }
        return item
    }

    override fun observeActiveGuestOwner(): Flow<CartOwner.Guest?> = flow {
        observeError?.let { throw it }
        activeGuestOwner.collect { emit(it) }
    }

    override suspend fun getActiveGuestOwner(): CartOwner.Guest? = activeGuestOwner.value

    override suspend fun getOrCreateActiveGuestOwner(): CartOperationResult<CartOwner.Guest> {
        forcedWriteError?.let {
            return CartOperationResult.StorageError(it)
        }
        val existing = activeGuestOwner.value
        if (existing != null) return CartOperationResult.Success(existing)
        val newId = "guest_sess_${nextSessionIndex.getAndIncrement()}"
        val owner = CartOwner.Guest(newId)
        sessionStates[newId] = "ACTIVE"
        activeGuestOwner.value = owner
        return CartOperationResult.Success(owner)
    }

    override suspend fun endGuestSession(
        guestOwner: CartOwner.Guest,
        clearItems: Boolean,
    ): CartOperationResult<Unit> {
        requireActiveIfGuest(guestOwner)?.let {
            return it
        }
        if (clearItems) {
            updateOwnerItems(guestOwner.storageKey) { emptyList() }
        }
        sessionStates[guestOwner.sessionId] = "ENDED"
        if (activeGuestOwner.value == guestOwner) {
            activeGuestOwner.value = null
        }
        return CartOperationResult.Success(Unit)
    }

    override suspend fun startNewGuestSession(
        clearPreviousItems: Boolean
    ): CartOperationResult<CartOwner.Guest> {
        startNewGuestSessionCount++
        val prev = activeGuestOwner.value
        if (prev != null) {
            if (clearPreviousItems) {
                updateOwnerItems(prev.storageKey) { emptyList() }
            }
            sessionStates[prev.sessionId] = "ENDED"
            pendingOwnerBySession.remove(prev.sessionId)
        }
        val newId = "guest_sess_${nextSessionIndex.getAndIncrement()}"
        val owner = CartOwner.Guest(newId)
        sessionStates[newId] = "ACTIVE"
        activeGuestOwner.value = owner
        return CartOperationResult.Success(owner)
    }

    override suspend fun getPendingGuestOwnersForAccount(
        targetOwner: CartOwner.Account
    ): CartOperationResult<List<CartOwner.Guest>> {
        val pending =
            pendingOwnerBySession.entries
                .filter { (sessionId, owner) ->
                    sessionStates[sessionId] == "PENDING_MERGE" && owner == targetOwner
                }
                .map { CartOwner.Guest(it.key) }
        return CartOperationResult.Success(pending)
    }

    override suspend fun parkActiveGuestSessionForAccount(
        targetOwner: CartOwner.Account,
        startFreshGuest: Boolean,
    ): CartOperationResult<CartOwner.Guest?> {
        val active = activeGuestOwner.value
        var parked: CartOwner.Guest? = null
        if (active != null) {
            val items = itemsByOwner.value[active.storageKey].orEmpty()
            if (items.isNotEmpty()) {
                sessionStates[active.sessionId] = "PENDING_MERGE"
                pendingOwnerBySession[active.sessionId] = targetOwner
                parked = active
            } else {
                sessionStates[active.sessionId] = "ENDED"
            }
            activeGuestOwner.value = null
        }
        if (startFreshGuest) {
            val newId = "guest_sess_${nextSessionIndex.getAndIncrement()}"
            val fresh = CartOwner.Guest(newId)
            sessionStates[newId] = "ACTIVE"
            activeGuestOwner.value = fresh
        }
        return CartOperationResult.Success(parked)
    }

    override suspend fun discardPendingGuestSessionForAccount(
        guestSessionId: String,
        targetOwner: CartOwner.Account,
    ): CartOperationResult<Unit> {
        val state = sessionStates[guestSessionId]
        val boundOwner = pendingOwnerBySession[guestSessionId]
        if (state != "PENDING_MERGE" || boundOwner != targetOwner) {
            return CartOperationResult.SessionInactive(
                guestSessionId = guestSessionId,
                reason = GuestSessionInactiveReason.ENDED,
            )
        }
        updateOwnerItems(CartOwner.Guest(guestSessionId).storageKey) { emptyList() }
        sessionStates[guestSessionId] = "ENDED"
        pendingOwnerBySession.remove(guestSessionId)
        return CartOperationResult.Success(Unit)
    }

    protected fun isPendingForOwnerOrActive(
        guestSessionId: String,
        targetOwner: CartOwner.Account,
    ): Boolean {
        val state = sessionStates[guestSessionId]
        return state == "ACTIVE" ||
            (state == "PENDING_MERGE" && pendingOwnerBySession[guestSessionId] == targetOwner)
    }

    protected fun markMergedForOwner(guestSessionId: String) {
        updateOwnerItems(CartOwner.Guest(guestSessionId).storageKey) { emptyList() }
        sessionStates[guestSessionId] = "MERGED"
        pendingOwnerBySession.remove(guestSessionId)
        if (activeGuestOwner.value?.sessionId == guestSessionId) {
            activeGuestOwner.value = null
        }
    }

    override fun observeCart(owner: CartOwner): Flow<List<CartItem>> = flow {
        observeError?.let { throw it }
        itemsByOwner
            .map { map ->
                if (owner is CartOwner.Guest && sessionStates[owner.sessionId] != "ACTIVE") {
                    emptyList()
                } else {
                    map[owner.storageKey].orEmpty()
                }
            }
            .collect { emit(it) }
    }

    override suspend fun getCartSnapshot(owner: CartOwner): List<CartItem> {
        if (owner is CartOwner.Guest) {
            val st = sessionStates[owner.sessionId]
            if (st != "ACTIVE" && st != "PENDING_MERGE") {
                return emptyList()
            }
        }
        return itemsByOwner.value[owner.storageKey].orEmpty()
    }

    override suspend fun addItem(
        owner: CartOwner,
        food: Food,
        quantity: Int,
        note: String?,
        rejectIfExistingPriceDiffers: Boolean,
        isWriteStillValid: () -> Boolean,
    ): CartOperationResult<CartItem> {
        addItemCallCount++
        onAddItemHook?.invoke()
        if (!isWriteStillValid()) return CartOperationResult.WriteAborted
        forcedWriteError?.let {
            return CartOperationResult.StorageError(it)
        }
        CartRules.validateFoodForCart(food)?.let {
            return CartOperationResult.InvalidFood(it)
        }
        if (quantity < CartRules.MIN_LINE_QUANTITY) {
            return CartOperationResult.InvalidQuantity(quantity)
        }
        if (quantity > CartRules.MAX_LINE_QUANTITY) {
            return CartOperationResult.QuantityLimitExceeded(0, quantity)
        }
        requireActiveIfGuest(owner)?.let {
            return it
        }

        val normalizedNote = CartRules.normalizeNote(note)
        val now = clock.getAndAdd(10L)
        val current = itemsByOwner.value[owner.storageKey].orEmpty()
        val existing = current.firstOrNull { it.foodId == food.id && it.note == normalizedNote }
        return if (existing != null) {
            if (rejectIfExistingPriceDiffers && existing.unitPriceVnd != food.priceVnd) {
                return CartOperationResult.PriceChangedConflict(
                    cartItemId = existing.id,
                    storedUnitPriceVnd = existing.unitPriceVnd,
                    attemptedUnitPriceVnd = food.priceVnd,
                )
            }
            val mergedQty =
                CartRules.addWithinLineLimit(existing.quantity, quantity)
                    ?: return CartOperationResult.QuantityLimitExceeded(existing.quantity, quantity)
            if (!isWriteStillValid()) return CartOperationResult.WriteAborted
            val updated =
                existing.copy(
                    foodName = food.name,
                    imagePath = food.imagePath,
                    unitPriceVnd = food.priceVnd,
                    quantity = mergedQty,
                    updatedAt = now,
                )
            updateOwnerItems(owner.storageKey) { list ->
                list.map { if (it.id == existing.id) updated else it }
            }
            CartOperationResult.Success(updated)
        } else {
            if (!isWriteStillValid()) return CartOperationResult.WriteAborted
            val inserted =
                CartItem(
                    foodId = food.id,
                    foodName = food.name,
                    imagePath = food.imagePath,
                    unitPriceVnd = food.priceVnd,
                    quantity = quantity,
                    note = normalizedNote,
                    id = nextItemId.getAndIncrement(),
                    owner = owner,
                    createdAt = now,
                    updatedAt = now,
                )
            updateOwnerItems(owner.storageKey) { it + inserted }
            CartOperationResult.Success(inserted)
        }
    }

    override suspend fun addItemToNewFirstGuestIfNone(
        food: Food,
        quantity: Int,
        note: String?,
        isWriteStillValid: () -> Boolean,
    ): CartOperationResult<CartItem> {
        addItemCallCount++
        onAddFirstGuestItemHook?.invoke()
        if (!isWriteStillValid()) return CartOperationResult.WriteAborted
        forcedWriteError?.let {
            return CartOperationResult.StorageError(it)
        }
        CartRules.validateFoodForCart(food)?.let {
            return CartOperationResult.InvalidFood(it)
        }
        if (quantity < CartRules.MIN_LINE_QUANTITY) {
            return CartOperationResult.InvalidQuantity(quantity)
        }
        if (quantity > CartRules.MAX_LINE_QUANTITY) {
            return CartOperationResult.QuantityLimitExceeded(0, quantity)
        }
        val existingOwner = activeGuestOwner.value
        if (existingOwner != null) {
            return CartOperationResult.SessionInactive(
                guestSessionId = existingOwner.sessionId,
                reason = GuestSessionInactiveReason.ALREADY_ACTIVE,
            )
        }
        val newId = "guest_sess_${nextSessionIndex.getAndIncrement()}"
        val createdOwner = CartOwner.Guest(newId)
        val normalizedNote = CartRules.normalizeNote(note)
        val now = clock.getAndAdd(10L)
        if (!isWriteStillValid()) return CartOperationResult.WriteAborted
        sessionStates[newId] = "ACTIVE"
        activeGuestOwner.value = createdOwner
        val inserted =
            CartItem(
                foodId = food.id,
                foodName = food.name,
                imagePath = food.imagePath,
                unitPriceVnd = food.priceVnd,
                quantity = quantity,
                note = normalizedNote,
                id = nextItemId.getAndIncrement(),
                owner = createdOwner,
                createdAt = now,
                updatedAt = now,
            )
        updateOwnerItems(createdOwner.storageKey) { it + inserted }
        return CartOperationResult.Success(inserted)
    }

    override suspend fun addReorderItemsAtomic(
        owner: CartOwner.Account,
        items: List<ReorderCartAddition>,
        isWriteStillValid: () -> Boolean,
    ): CartOperationResult<ReorderCommitSummary> {
        if (items.isEmpty()) {
            return CartOperationResult.InvalidInput("Reorder items must not be empty")
        }
        if (!isWriteStillValid()) return CartOperationResult.WriteAborted
        forcedWriteError?.let {
            return CartOperationResult.StorageError(it)
        }
        val current = itemsByOwner.value[owner.storageKey].orEmpty().toMutableList()
        val now = clock.getAndAdd(10L)
        var addedLines = 0
        var addedTotalQty = 0
        for (addition in items) {
            CartRules.validateFoodForCart(addition.food)?.let {
                return CartOperationResult.InvalidFood(it)
            }
            if (!CartRules.isValidLineQuantity(addition.quantity)) {
                return CartOperationResult.InvalidQuantity(addition.quantity)
            }
            val normalizedNote = CartRules.normalizeNote(addition.normalizedNote)
            val existingIdx =
                current.indexOfFirst { it.foodId == addition.food.id && it.note == normalizedNote }
            if (existingIdx >= 0) {
                val existing = current[existingIdx]
                val mergedQty =
                    CartRules.addWithinLineLimit(existing.quantity, addition.quantity)
                        ?: return CartOperationResult.QuantityLimitExceeded(
                            existing.quantity,
                            addition.quantity,
                        )
                current[existingIdx] =
                    existing.copy(
                        foodName = addition.food.name,
                        imagePath = addition.food.imagePath,
                        unitPriceVnd = addition.food.priceVnd,
                        quantity = mergedQty,
                        updatedAt = now,
                    )
            } else {
                current.add(
                    CartItem(
                        foodId = addition.food.id,
                        foodName = addition.food.name,
                        imagePath = addition.food.imagePath,
                        unitPriceVnd = addition.food.priceVnd,
                        quantity = addition.quantity,
                        note = normalizedNote,
                        id = nextItemId.getAndIncrement(),
                        owner = owner,
                        createdAt = now,
                        updatedAt = now,
                    )
                )
            }
            addedLines++
            addedTotalQty += addition.quantity
        }
        if (!isWriteStillValid()) return CartOperationResult.WriteAborted
        updateOwnerItems(owner.storageKey) { current.toList() }
        return CartOperationResult.Success(
            ReorderCommitSummary(addedLineCount = addedLines, addedTotalQuantity = addedTotalQty)
        )
    }

    override suspend fun updateItemQuantity(
        owner: CartOwner,
        cartItemId: Long,
        newQuantity: Int,
    ): CartOperationResult<CartItem> {
        updateQuantityCallCount++
        onUpdateQuantityHook?.invoke()
        forcedWriteError?.let {
            return CartOperationResult.StorageError(it)
        }
        if (cartItemId <= 0L) return CartOperationResult.NotFound
        if (newQuantity < CartRules.MIN_LINE_QUANTITY) {
            return CartOperationResult.InvalidQuantity(newQuantity)
        }
        if (newQuantity > CartRules.MAX_LINE_QUANTITY) {
            return CartOperationResult.QuantityLimitExceeded(0, newQuantity)
        }
        requireActiveIfGuest(owner)?.let {
            return it
        }
        val current = itemsByOwner.value[owner.storageKey].orEmpty()
        val existing =
            current.firstOrNull { it.id == cartItemId } ?: return CartOperationResult.NotFound
        val updated = existing.copy(quantity = newQuantity, updatedAt = clock.getAndAdd(10L))
        updateOwnerItems(owner.storageKey) { list ->
            list.map { if (it.id == cartItemId) updated else it }
        }
        return CartOperationResult.Success(updated)
    }

    override suspend fun adjustItemQuantity(
        owner: CartOwner,
        cartItemId: Long,
        delta: Int,
        expectedFoodId: String?,
        expectedUnitPriceVnd: Long?,
        isWriteStillValid: () -> Boolean,
    ): CartOperationResult<CartItem> {
        updateQuantityCallCount++
        onUpdateQuantityHook?.invoke()
        if (!isWriteStillValid()) return CartOperationResult.WriteAborted
        forcedWriteError?.let {
            return CartOperationResult.StorageError(it)
        }
        if (cartItemId <= 0L) return CartOperationResult.NotFound
        if (delta == 0) return CartOperationResult.InvalidQuantity(0)
        requireActiveIfGuest(owner)?.let {
            return it
        }
        val current = itemsByOwner.value[owner.storageKey].orEmpty()
        val existing =
            current.firstOrNull { it.id == cartItemId } ?: return CartOperationResult.NotFound
        if (expectedFoodId != null && existing.foodId != expectedFoodId) {
            return CartOperationResult.NotFound
        }
        if (expectedUnitPriceVnd != null && existing.unitPriceVnd != expectedUnitPriceVnd) {
            return CartOperationResult.PriceChangedConflict(
                cartItemId = existing.id,
                storedUnitPriceVnd = existing.unitPriceVnd,
                attemptedUnitPriceVnd = expectedUnitPriceVnd,
            )
        }
        val targetQuantity =
            if (delta > 0) {
                CartRules.addWithinLineLimit(existing.quantity, delta)
                    ?: return CartOperationResult.QuantityLimitExceeded(existing.quantity, delta)
            } else {
                val candidate = existing.quantity + delta
                if (candidate < CartRules.MIN_LINE_QUANTITY) {
                    return CartOperationResult.InvalidQuantity(candidate)
                }
                candidate
            }
        if (!isWriteStillValid()) return CartOperationResult.WriteAborted
        val updated = existing.copy(quantity = targetQuantity, updatedAt = clock.getAndAdd(10L))
        updateOwnerItems(owner.storageKey) { list ->
            list.map { if (it.id == cartItemId) updated else it }
        }
        return CartOperationResult.Success(updated)
    }

    override suspend fun updateItemNote(
        owner: CartOwner,
        cartItemId: Long,
        newNote: String?,
        rejectIfMergedPriceDiffers: Boolean,
    ): CartOperationResult<CartItem> {
        updateNoteCallCount++
        onUpdateNoteHook?.invoke()
        forcedWriteError?.let {
            return CartOperationResult.StorageError(it)
        }
        if (cartItemId <= 0L) return CartOperationResult.NotFound
        requireActiveIfGuest(owner)?.let {
            return it
        }
        val normalizedTarget = CartRules.normalizeNote(newNote)
        val current = itemsByOwner.value[owner.storageKey].orEmpty()
        val source =
            current.firstOrNull { it.id == cartItemId } ?: return CartOperationResult.NotFound
        if (source.note == normalizedTarget) return CartOperationResult.Success(source)

        val now = clock.getAndAdd(10L)
        val target =
            current.firstOrNull {
                it.id != source.id && it.foodId == source.foodId && it.note == normalizedTarget
            }
        return if (target == null) {
            val updated = source.copy(note = normalizedTarget, updatedAt = now)
            updateOwnerItems(owner.storageKey) { list ->
                list.map { if (it.id == source.id) updated else it }
            }
            CartOperationResult.Success(updated)
        } else {
            if (rejectIfMergedPriceDiffers && source.unitPriceVnd != target.unitPriceVnd) {
                return CartOperationResult.PriceChangedConflict(
                    cartItemId = target.id,
                    storedUnitPriceVnd = target.unitPriceVnd,
                    attemptedUnitPriceVnd = source.unitPriceVnd,
                )
            }
            val mergedQty =
                CartRules.addWithinLineLimit(target.quantity, source.quantity)
                    ?: return CartOperationResult.QuantityLimitExceeded(
                        target.quantity,
                        source.quantity,
                    )
            val takeSource = source.updatedAt > target.updatedAt
            val merged =
                target.copy(
                    foodName = if (takeSource) source.foodName else target.foodName,
                    imagePath = if (takeSource) source.imagePath else target.imagePath,
                    unitPriceVnd = if (takeSource) source.unitPriceVnd else target.unitPriceVnd,
                    quantity = mergedQty,
                    updatedAt = now,
                )
            updateOwnerItems(owner.storageKey) { list ->
                list.filterNot { it.id == source.id }.map { if (it.id == target.id) merged else it }
            }
            CartOperationResult.Success(merged)
        }
    }

    override suspend fun updateItemPriceSnapshot(
        owner: CartOwner,
        cartItemId: Long,
        expectedCurrentUnitPriceVnd: Long,
        verifiedFood: Food,
        isWriteStillValid: () -> Boolean,
    ): CartOperationResult<CartItem> {
        updatePriceSnapshotCallCount++
        onUpdatePriceHook?.invoke()
        if (!isWriteStillValid()) return CartOperationResult.WriteAborted
        forcedWriteError?.let {
            return CartOperationResult.StorageError(it)
        }
        if (cartItemId <= 0L) return CartOperationResult.NotFound
        CartRules.validateFoodForCart(verifiedFood)?.let {
            return CartOperationResult.InvalidFood(it)
        }
        if (expectedCurrentUnitPriceVnd <= 0L) {
            return CartOperationResult.InvalidInput("expectedCurrentUnitPriceVnd must be positive")
        }
        requireActiveIfGuest(owner)?.let {
            return it
        }
        val current = itemsByOwner.value[owner.storageKey].orEmpty()
        val existing =
            current.firstOrNull { it.id == cartItemId } ?: return CartOperationResult.NotFound
        if (existing.foodId != verifiedFood.id) {
            return CartOperationResult.InvalidInput("Mismatched foodId")
        }
        if (existing.unitPriceVnd != expectedCurrentUnitPriceVnd) {
            return CartOperationResult.PriceChangedConflict(
                cartItemId = existing.id,
                storedUnitPriceVnd = existing.unitPriceVnd,
                attemptedUnitPriceVnd = verifiedFood.priceVnd,
            )
        }
        val updated =
            existing.copy(
                foodName = verifiedFood.name,
                imagePath = verifiedFood.imagePath,
                unitPriceVnd = verifiedFood.priceVnd,
                updatedAt = clock.getAndAdd(10L),
            )
        updateOwnerItems(owner.storageKey) { list ->
            list.map { if (it.id == existing.id) updated else it }
        }
        return CartOperationResult.Success(updated)
    }

    override suspend fun removeItem(
        owner: CartOwner,
        cartItemId: Long,
    ): CartOperationResult<CartItem> {
        onRemoveItemHook?.invoke()
        forcedWriteError?.let {
            return CartOperationResult.StorageError(it)
        }
        if (cartItemId <= 0L) return CartOperationResult.NotFound
        requireActiveIfGuest(owner)?.let {
            return it
        }
        val current = itemsByOwner.value[owner.storageKey].orEmpty()
        val existing =
            current.firstOrNull { it.id == cartItemId } ?: return CartOperationResult.NotFound
        updateOwnerItems(owner.storageKey) { list -> list.filterNot { it.id == cartItemId } }
        return CartOperationResult.Success(existing)
    }

    override suspend fun clearCart(owner: CartOwner): CartOperationResult<Int> {
        clearCartCallCount++
        onClearCartHook?.invoke()
        forcedWriteError?.let {
            return CartOperationResult.StorageError(it)
        }
        requireActiveIfGuest(owner)?.let {
            return it
        }
        val count = itemsByOwner.value[owner.storageKey].orEmpty().size
        updateOwnerItems(owner.storageKey) { emptyList() }
        return CartOperationResult.Success(count)
    }

    override suspend fun mergeGuestCartToAccount(
        guestSessionId: String,
        targetOwner: CartOwner.Account,
        rejectOnPriceConflict: Boolean,
    ): CartMergeResult {
        val guestItems = itemsByOwner.value[CartOwner.Guest(guestSessionId).storageKey].orEmpty()
        return if (guestItems.isEmpty()) {
            CartMergeResult.Merged(
                guestSessionId = guestSessionId,
                targetOwner = targetOwner,
                mergedLineCount = 0,
                mergedTotalQuantity = 0,
            )
        } else {
            CartMergeResult.InvalidInput("Not used in FakeCartRepository")
        }
    }

    private fun requireActiveIfGuest(owner: CartOwner): CartOperationResult.SessionInactive? {
        if (owner !is CartOwner.Guest) return null
        return when (sessionStates[owner.sessionId]) {
            "ACTIVE" -> null
            "PENDING_MERGE",
            "ENDED" ->
                CartOperationResult.SessionInactive(
                    owner.sessionId,
                    GuestSessionInactiveReason.ENDED,
                )
            "MERGED" ->
                CartOperationResult.SessionInactive(
                    owner.sessionId,
                    GuestSessionInactiveReason.MERGED,
                )
            else ->
                CartOperationResult.SessionInactive(
                    owner.sessionId,
                    GuestSessionInactiveReason.NOT_FOUND,
                )
        }
    }

    private fun updateOwnerItems(ownerKey: String, transform: (List<CartItem>) -> List<CartItem>) {
        val next = LinkedHashMap(itemsByOwner.value)
        next[ownerKey] = transform(next[ownerKey].orEmpty())
        itemsByOwner.value = next
    }
}
