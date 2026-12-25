package com.example.foodapp.domain.model

enum class ReorderItemStatus {
    AVAILABLE,
    PRICE_CHANGED,
    QUANTITY_CAPPED,
    QUANTITY_LIMIT_REACHED,
    OUT_OF_STOCK,
    HIDDEN_OR_REMOVED,
}

data class ReorderPreviewItem(
    val orderItem: OrderItem,
    val liveFood: Food?,
    val status: ReorderItemStatus,
    val existingCartQuantity: Int,
    val addableQuantity: Int,
    val isPriceChanged: Boolean = status == ReorderItemStatus.PRICE_CHANGED,
    val isQuantityCapped: Boolean = status == ReorderItemStatus.QUANTITY_CAPPED,
) {
    val canAddToCart: Boolean
        get() =
            liveFood != null &&
                addableQuantity > 0 &&
                (status == ReorderItemStatus.AVAILABLE ||
                    status == ReorderItemStatus.PRICE_CHANGED ||
                    status == ReorderItemStatus.QUANTITY_CAPPED)

    val effectiveUnitPriceVnd: Long?
        get() = liveFood?.priceVnd
}

data class ReorderPreview(
    val orderId: String,
    val ownerUid: String,
    val sessionGeneration: Long,
    val items: List<ReorderPreviewItem>,
    val hasExistingCartItems: Boolean,
    val hasActivePendingCheckout: Boolean,
    val verifiedMenuEpoch: Long,
    val foodMutationEpochs: Map<String, Long>,
) {
    val addableItems: List<ReorderPreviewItem>
        get() = items.filter { it.canAddToCart }

    val unavailableItems: List<ReorderPreviewItem>
        get() = items.filter { !it.canAddToCart }

    val priceChangedItems: List<ReorderPreviewItem>
        get() = items.filter { it.isPriceChanged }

    val quantityCappedItems: List<ReorderPreviewItem>
        get() = items.filter { it.isQuantityCapped }

    val canConfirm: Boolean
        get() = addableItems.isNotEmpty() && !hasActivePendingCheckout

    val estimatedAdditionSubtotalVnd: Long
        get() =
            addableItems.sumOf { item ->
                (item.effectiveUnitPriceVnd ?: 0L) * item.addableQuantity.toLong()
            }
}

data class ReorderCartAddition(val food: Food, val quantity: Int, val normalizedNote: String)

data class ReorderCommitSummary(val addedLineCount: Int, val addedTotalQuantity: Int)

sealed interface ReorderPreviewResult {
    data class Ready(val preview: ReorderPreview) : ReorderPreviewResult

    data object Unauthorized : ReorderPreviewResult

    data object MenuUnverified : ReorderPreviewResult

    data class StorageError(val message: String? = null) : ReorderPreviewResult
}

sealed interface ReorderExecutionResult {
    data class Success(val summary: ReorderCommitSummary) : ReorderExecutionResult

    data object Unauthorized : ReorderExecutionResult

    data object PendingCheckoutBlocked : ReorderExecutionResult

    data object AlreadyInProgress : ReorderExecutionResult

    data object NoAddableItems : ReorderExecutionResult

    data object MenuUnverified : ReorderExecutionResult

    data class MenuChangedNeedsReview(val refreshedPreview: ReorderPreview) :
        ReorderExecutionResult

    data class QuantityLimitExceeded(val foodName: String) : ReorderExecutionResult

    data class StorageError(val message: String? = null) : ReorderExecutionResult
}
