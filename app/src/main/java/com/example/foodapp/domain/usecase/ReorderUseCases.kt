package com.example.foodapp.domain.usecase

import com.example.foodapp.domain.model.CartItem
import com.example.foodapp.domain.model.CartOperationResult
import com.example.foodapp.domain.model.CartOwner
import com.example.foodapp.domain.model.CartRules
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.Food
import com.example.foodapp.domain.model.FoodVerificationResult
import com.example.foodapp.domain.model.LiveFoodWriteValidity
import com.example.foodapp.domain.model.MenuFilters
import com.example.foodapp.domain.model.MenuSyncState
import com.example.foodapp.domain.model.Order
import com.example.foodapp.domain.model.PendingCheckoutStorageResult
import com.example.foodapp.domain.model.ReorderCartAddition
import com.example.foodapp.domain.model.ReorderExecutionResult
import com.example.foodapp.domain.model.ReorderItemStatus
import com.example.foodapp.domain.model.ReorderPreview
import com.example.foodapp.domain.model.ReorderPreviewItem
import com.example.foodapp.domain.model.ReorderPreviewResult
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.repository.CartRepository
import com.example.foodapp.domain.repository.FoodRepository
import com.example.foodapp.domain.repository.OrderRepository
import com.example.foodapp.domain.session.UserSessionManager
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex

@Singleton
class BuildReorderPreviewUseCase
@Inject
constructor(
    private val foodRepository: FoodRepository,
    private val cartRepository: CartRepository,
    private val orderRepository: OrderRepository,
    private val userSessionManager: UserSessionManager,
) {
    suspend operator fun invoke(
        order: Order,
        expectedUid: String? = null,
        expectedSessionGeneration: Long? = null,
    ): ReorderPreviewResult {
        val customer =
            userSessionManager.sessionState.value as? UserSessionState.Customer
                ?: return ReorderPreviewResult.Unauthorized
        val uid = customer.user.uid
        val gen = userSessionManager.currentSessionGeneration
        if (
            order.userId != uid ||
                (expectedUid != null && expectedUid != uid) ||
                (expectedSessionGeneration != null && expectedSessionGeneration != gen)
        ) {
            return ReorderPreviewResult.Unauthorized
        }

        if (foodRepository.menuSyncState.value !is MenuSyncState.Verified) {
            return ReorderPreviewResult.MenuUnverified
        }
        val categories =
            (foodRepository.categoriesState.value as? DataStreamState.Success)?.data
                ?: return ReorderPreviewResult.MenuUnverified
        val foods =
            (foodRepository.foodsState.value as? DataStreamState.Success)?.data
                ?: return ReorderPreviewResult.MenuUnverified
        val invalidFoodIds = foodRepository.invalidFoodIds.value

        val owner = CartOwner.Account(uid)
        val existingCart: List<CartItem> =
            try {
                cartRepository.getCartSnapshot(owner)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return ReorderPreviewResult.StorageError(e.message)
            }
        val hasPendingCheckout =
            when (
                val pendingRes =
                    try {
                        orderRepository.getActivePendingCheckout(uid)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        return ReorderPreviewResult.StorageError(e.message)
                    }
            ) {
                is PendingCheckoutStorageResult.Success -> pendingRes.value != null
                is PendingCheckoutStorageResult.StorageError ->
                    return ReorderPreviewResult.StorageError(pendingRes.cause.message)
            }

        // Re-check session after suspend points
        val liveCustomer = userSessionManager.sessionState.value as? UserSessionState.Customer
        if (
            liveCustomer == null ||
                liveCustomer.user.uid != uid ||
                userSessionManager.currentSessionGeneration != gen
        ) {
            return ReorderPreviewResult.Unauthorized
        }

        val runningCartQuantities =
            existingCart
                .associate { (it.foodId to CartRules.normalizeNote(it.note)) to it.quantity }
                .toMutableMap()

        val verifiedEpoch = foodRepository.verificationEpoch
        val mutationEpochs = LinkedHashMap<String, Long>()
        val previewItems =
            order.items.map { orderItem ->
                val cleanFoodId = orderItem.foodId.trim()
                val normalizedNote = CartRules.normalizeNote(orderItem.note)
                val lineKey = cleanFoodId to normalizedNote
                val existingQty = runningCartQuantities[lineKey] ?: 0

                val visibleFood =
                    if (cleanFoodId in invalidFoodIds) {
                        null
                    } else {
                        MenuFilters.findVisibleFoodById(
                            foods = foods,
                            categories = categories,
                            foodId = cleanFoodId,
                        )
                    }

                when {
                    visibleFood == null ->
                        ReorderPreviewItem(
                            orderItem = orderItem,
                            liveFood = null,
                            status = ReorderItemStatus.HIDDEN_OR_REMOVED,
                            existingCartQuantity = existingQty,
                            addableQuantity = 0,
                        )
                    !visibleFood.isAvailable || !visibleFood.canBeOrdered ->
                        ReorderPreviewItem(
                            orderItem = orderItem,
                            liveFood = visibleFood,
                            status = ReorderItemStatus.OUT_OF_STOCK,
                            existingCartQuantity = existingQty,
                            addableQuantity = 0,
                        )
                    else -> {
                        mutationEpochs[cleanFoodId] = foodRepository.foodMutationEpoch(cleanFoodId)
                        val remainingCapacity =
                            (CartRules.MAX_LINE_QUANTITY - existingQty).coerceAtLeast(0)
                        val requestedQty =
                            orderItem.quantity.coerceIn(
                                CartRules.MIN_LINE_QUANTITY,
                                CartRules.MAX_LINE_QUANTITY,
                            )
                        val addable = minOf(requestedQty, remainingCapacity)
                        val priceChanged = visibleFood.priceVnd != orderItem.unitPriceVnd
                        if (addable <= 0) {
                            ReorderPreviewItem(
                                orderItem = orderItem,
                                liveFood = visibleFood,
                                status = ReorderItemStatus.QUANTITY_LIMIT_REACHED,
                                existingCartQuantity = existingQty,
                                addableQuantity = 0,
                                isPriceChanged = priceChanged,
                                isQuantityCapped = false,
                            )
                        } else {
                            runningCartQuantities[lineKey] = existingQty + addable
                            val quantityCapped = addable < requestedQty
                            val status =
                                when {
                                    priceChanged -> ReorderItemStatus.PRICE_CHANGED
                                    quantityCapped -> ReorderItemStatus.QUANTITY_CAPPED
                                    else -> ReorderItemStatus.AVAILABLE
                                }
                            ReorderPreviewItem(
                                orderItem = orderItem,
                                liveFood = visibleFood,
                                status = status,
                                existingCartQuantity = existingQty,
                                addableQuantity = addable,
                                isPriceChanged = priceChanged,
                                isQuantityCapped = quantityCapped,
                            )
                        }
                    }
                }
            }

        return ReorderPreviewResult.Ready(
            ReorderPreview(
                orderId = order.orderId,
                ownerUid = uid,
                sessionGeneration = gen,
                items = previewItems,
                hasExistingCartItems = existingCart.isNotEmpty(),
                hasActivePendingCheckout = hasPendingCheckout,
                verifiedMenuEpoch = verifiedEpoch,
                foodMutationEpochs = mutationEpochs,
            )
        )
    }
}

@Singleton
class ConfirmReorderUseCase
@Inject
constructor(
    private val foodRepository: FoodRepository,
    private val cartRepository: CartRepository,
    private val orderRepository: OrderRepository,
    private val userSessionManager: UserSessionManager,
    private val buildReorderPreviewUseCase: BuildReorderPreviewUseCase,
) {
    private val confirmMutex = Mutex()

    suspend operator fun invoke(order: Order, preview: ReorderPreview): ReorderExecutionResult {
        if (!confirmMutex.tryLock()) {
            return ReorderExecutionResult.AlreadyInProgress
        }
        return try {
            executeLocked(order = order, preview = preview)
        } finally {
            confirmMutex.unlock()
        }
    }

    private suspend fun executeLocked(
        order: Order,
        preview: ReorderPreview,
    ): ReorderExecutionResult {
        fun isSessionStillValid(): Boolean {
            val live = userSessionManager.sessionState.value as? UserSessionState.Customer
            return live != null &&
                live.user.uid == preview.ownerUid &&
                userSessionManager.currentSessionGeneration == preview.sessionGeneration
        }

        if (!isSessionStillValid() || order.userId != preview.ownerUid) {
            return ReorderExecutionResult.Unauthorized
        }
        if (preview.hasActivePendingCheckout) {
            return ReorderExecutionResult.PendingCheckoutBlocked
        }
        val addablePreviewItems = preview.addableItems
        if (addablePreviewItems.isEmpty()) {
            return ReorderExecutionResult.NoAddableItems
        }

        val activePending =
            when (
                val pendingRes =
                    try {
                        orderRepository.getActivePendingCheckout(preview.ownerUid)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        return ReorderExecutionResult.StorageError(e.message)
                    }
            ) {
                is PendingCheckoutStorageResult.Success -> pendingRes.value
                is PendingCheckoutStorageResult.StorageError ->
                    return ReorderExecutionResult.StorageError(pendingRes.cause.message)
            }
        if (!isSessionStillValid()) return ReorderExecutionResult.Unauthorized
        if (activePending != null) return ReorderExecutionResult.PendingCheckoutBlocked

        // Re-verify every unique foodId live with Firebase before committing to Room
        val verifiedFoodsById = LinkedHashMap<String, Food>()
        val verifiedSyncGenById = LinkedHashMap<String, Long>()
        val verifiedEpochById = LinkedHashMap<String, Long>()
        val verifiedMutationById = LinkedHashMap<String, Long>()

        for (item in addablePreviewItems) {
            val foodId = item.orderItem.foodId.trim()
            val expectedPrice = item.effectiveUnitPriceVnd ?: continue
            if (foodId in verifiedFoodsById) {
                if (verifiedFoodsById[foodId]?.priceVnd != expectedPrice) {
                    return rebuildChangedReview(order, preview)
                }
                continue
            }
            when (val verified = foodRepository.verifyOrderableFoodForCart(foodId)) {
                is FoodVerificationResult.Orderable -> {
                    if (!isSessionStillValid()) return ReorderExecutionResult.Unauthorized
                    if (verified.food.priceVnd != expectedPrice) {
                        return rebuildChangedReview(order, preview)
                    }
                    verifiedFoodsById[foodId] = verified.food
                    verified.verifiedSyncGeneration?.let { verifiedSyncGenById[foodId] = it }
                    verified.verificationEpoch?.let { verifiedEpochById[foodId] = it }
                    verified.foodMutationEpoch?.let { verifiedMutationById[foodId] = it }
                }
                is FoodVerificationResult.OutOfStock,
                FoodVerificationResult.Unavailable -> {
                    if (!isSessionStillValid()) return ReorderExecutionResult.Unauthorized
                    return rebuildChangedReview(order, preview)
                }
                is FoodVerificationResult.Unverified -> {
                    if (!isSessionStillValid()) return ReorderExecutionResult.Unauthorized
                    return ReorderExecutionResult.MenuUnverified
                }
            }
        }

        if (!isSessionStillValid()) return ReorderExecutionResult.Unauthorized

        // Re-check active pending checkout right after Firebase verification (catches pending
        // checkout started mid-verify before entering Room atomic commit, and works for both real
        // Room and decoupled repositories).
        val postVerifyPending =
            when (
                val pendingRes =
                    try {
                        orderRepository.getActivePendingCheckout(preview.ownerUid)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        return ReorderExecutionResult.StorageError(e.message)
                    }
            ) {
                is PendingCheckoutStorageResult.Success -> pendingRes.value
                is PendingCheckoutStorageResult.StorageError ->
                    return ReorderExecutionResult.StorageError(pendingRes.cause.message)
            }
        if (!isSessionStillValid()) return ReorderExecutionResult.Unauthorized
        if (postVerifyPending != null) return ReorderExecutionResult.PendingCheckoutBlocked

        val additions =
            addablePreviewItems.map { item ->
                val foodId = item.orderItem.foodId.trim()
                val liveFood =
                    verifiedFoodsById[foodId] ?: return rebuildChangedReview(order, preview)
                ReorderCartAddition(
                    food = liveFood,
                    quantity = item.addableQuantity,
                    normalizedNote = CartRules.normalizeNote(item.orderItem.note),
                )
            }

        val owner = CartOwner.Account(preview.ownerUid)
        val commitResult =
            cartRepository.addReorderItemsAtomic(
                owner = owner,
                items = additions,
                isWriteStillValid = {
                    if (!isSessionStillValid()) {
                        false
                    } else {
                        additions.all { addition ->
                            val fid = addition.food.id
                            val continuityOk =
                                foodRepository.isVerificationContinuityIntact(
                                    foodId = fid,
                                    verifiedEpoch = verifiedEpochById[fid],
                                    verifiedFoodMutationEpoch = verifiedMutationById[fid],
                                )
                            val liveValid =
                                foodRepository.validateLiveFoodForCartWrite(
                                    foodId = fid,
                                    expectedPriceVnd = addition.food.priceVnd,
                                    verifiedSyncGeneration = verifiedSyncGenById[fid],
                                ) is LiveFoodWriteValidity.Valid
                            continuityOk && liveValid
                        }
                    }
                },
            )

        return when (commitResult) {
            is CartOperationResult.Success -> ReorderExecutionResult.Success(commitResult.value)
            CartOperationResult.PendingCheckoutBlocked ->
                ReorderExecutionResult.PendingCheckoutBlocked
            CartOperationResult.WriteAborted -> {
                if (!isSessionStillValid()) {
                    ReorderExecutionResult.Unauthorized
                } else {
                    rebuildChangedReview(order, preview)
                }
            }
            is CartOperationResult.QuantityLimitExceeded -> rebuildChangedReview(order, preview)
            is CartOperationResult.InvalidFood -> rebuildChangedReview(order, preview)
            is CartOperationResult.StorageError ->
                ReorderExecutionResult.StorageError(commitResult.cause.message)
            else -> ReorderExecutionResult.StorageError("Reorder commit failed: $commitResult")
        }
    }

    private suspend fun rebuildChangedReview(
        order: Order,
        previousPreview: ReorderPreview,
    ): ReorderExecutionResult {
        return when (
            val refreshed =
                buildReorderPreviewUseCase(
                    order = order,
                    expectedUid = previousPreview.ownerUid,
                    expectedSessionGeneration = previousPreview.sessionGeneration,
                )
        ) {
            is ReorderPreviewResult.Ready ->
                ReorderExecutionResult.MenuChangedNeedsReview(refreshed.preview)
            ReorderPreviewResult.Unauthorized -> ReorderExecutionResult.Unauthorized
            ReorderPreviewResult.MenuUnverified -> ReorderExecutionResult.MenuUnverified
            is ReorderPreviewResult.StorageError ->
                ReorderExecutionResult.StorageError(refreshed.message)
        }
    }
}
