package com.example.foodapp.domain.usecase

import com.example.foodapp.domain.model.AuthValidators
import com.example.foodapp.domain.model.CartItem
import com.example.foodapp.domain.model.CartRules
import com.example.foodapp.domain.model.Category
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.DeliveryAddressSnapshot
import com.example.foodapp.domain.model.Food
import com.example.foodapp.domain.model.GuestCartMergeStatus
import com.example.foodapp.domain.model.MenuFilters
import com.example.foodapp.domain.model.MenuSyncState
import com.example.foodapp.domain.model.OrderRules
import com.example.foodapp.domain.model.PaymentMethod
import com.example.foodapp.domain.model.PendingCheckout
import com.example.foodapp.domain.model.PendingCheckoutItem
import com.example.foodapp.domain.model.PendingCheckoutState
import com.example.foodapp.domain.model.StoreSettings
import com.example.foodapp.domain.model.UserAddress
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.session.CartIsolationState
import java.util.Calendar
import java.util.TimeZone
import javax.inject.Inject

enum class UnavailableCheckoutReason {
    OUT_OF_STOCK,
    HIDDEN_OR_DELETED,
    INVALID_DATA,
    INVALID_QUANTITY,
}

data class UnavailableCheckoutItem(
    val cartItemId: Long,
    val foodId: String,
    val foodName: String,
    val reason: UnavailableCheckoutReason,
)

sealed interface CheckoutBlockReason {
    data object NotAuthenticatedAsCustomer : CheckoutBlockReason

    data object GuestCartMergePending : CheckoutBlockReason

    data object CartIsolationBlocked : CheckoutBlockReason

    data object EmptyCart : CheckoutBlockReason

    data object UnverifiedData : CheckoutBlockReason

    data object StorePaused : CheckoutBlockReason

    data class StoreClosed(val openingTime: String, val closingTime: String) : CheckoutBlockReason

    data object MissingOrInvalidAddress : CheckoutBlockReason

    data object InvalidOrderNote : CheckoutBlockReason

    data class UnavailableItems(val items: List<UnavailableCheckoutItem>) : CheckoutBlockReason

    data class BelowMinimumOrder(
        val subtotalVnd: Long,
        val minimumOrderVnd: Long,
        val shortfallVnd: Long,
    ) : CheckoutBlockReason

    data object ArithmeticOverflow : CheckoutBlockReason
}

data class CheckoutQuoteLine(
    val cartItemId: Long,
    val foodId: String,
    val foodName: String,
    val imagePath: String,
    val storedUnitPriceVnd: Long,
    val liveUnitPriceVnd: Long,
    val quantity: Int,
    val normalizedNote: String,
    val liveLineTotalVnd: Long,
)

data class CheckoutQuote(
    val lines: List<CheckoutQuoteLine>,
    val subtotalVnd: Long,
    val shippingFeeVnd: Long,
    val totalAmountVnd: Long,
    val freeShippingThresholdVnd: Long,
    val amountToFreeShippingVnd: Long,
    val isFreeShippingApplied: Boolean,
    val minimumOrderVnd: Long,
) {
    fun toPendingCheckout(
        orderId: String,
        uid: String,
        address: DeliveryAddressSnapshot,
        orderNote: String,
        nowMillis: Long,
        state: PendingCheckoutState = PendingCheckoutState.PREPARED,
        requestId: String = "",
        paymentMethod: PaymentMethod = PaymentMethod.COD,
    ): PendingCheckout {
        val cleanNote = OrderRules.normalizeOrderNote(orderNote)
        val pendingItems =
            lines.mapIndexed { index, line ->
                PendingCheckoutItem(
                    lineIndex = index,
                    cartItemId = line.cartItemId,
                    foodId = line.foodId,
                    foodName = line.foodName,
                    imagePath = line.imagePath,
                    unitPriceVnd = line.liveUnitPriceVnd,
                    quantity = line.quantity,
                    normalizedNote = line.normalizedNote,
                    lineTotalVnd = line.liveLineTotalVnd,
                )
            }
        val fingerprint =
            OrderRules.computeContentFingerprint(
                uid = uid,
                deliveryAddress = address,
                orderNote = cleanNote,
                paymentMethod = paymentMethod,
                subtotalVnd = subtotalVnd,
                shippingFeeVnd = shippingFeeVnd,
                totalAmountVnd = totalAmountVnd,
                items =
                    pendingItems.map {
                        OrderRules.FingerprintItem(
                            foodId = it.foodId,
                            foodName = it.foodName,
                            unitPriceVnd = it.unitPriceVnd,
                            quantity = it.quantity,
                            note = it.normalizedNote,
                            lineTotalVnd = it.lineTotalVnd,
                        )
                    },
            )
        return PendingCheckout(
            orderId = orderId,
            uid = uid,
            ownerKey = "user:$uid",
            requestId = requestId.trim(),
            state = state,
            deliveryAddress = address,
            orderNote = cleanNote,
            paymentMethod = paymentMethod,
            subtotalVnd = subtotalVnd,
            shippingFeeVnd = shippingFeeVnd,
            totalAmountVnd = totalAmountVnd,
            freeShippingThresholdVnd = freeShippingThresholdVnd,
            minimumOrderVnd = minimumOrderVnd,
            contentFingerprint = fingerprint,
            items = pendingItems,
            createdAt = nowMillis,
            updatedAt = nowMillis,
        )
    }
}

sealed interface QuoteChangeDetail {
    data class ItemAdded(
        val foodId: String,
        val foodName: String,
        val quantity: Int,
        val normalizedNote: String,
        val unitPriceVnd: Long,
        val lineTotalVnd: Long,
    ) : QuoteChangeDetail

    data class ItemRemoved(
        val foodId: String,
        val foodName: String,
        val quantity: Int,
        val normalizedNote: String,
        val unitPriceVnd: Long,
        val lineTotalVnd: Long,
    ) : QuoteChangeDetail

    data class ItemQuantityChanged(
        val foodId: String,
        val foodName: String,
        val normalizedNote: String,
        val oldQuantity: Int,
        val newQuantity: Int,
        val unitPriceVnd: Long,
        val oldLineTotalVnd: Long,
        val newLineTotalVnd: Long,
    ) : QuoteChangeDetail

    data class ItemNoteChanged(
        val foodId: String,
        val foodName: String,
        val oldNote: String,
        val newNote: String,
        val quantity: Int,
    ) : QuoteChangeDetail

    data class ItemPriceChanged(
        val foodId: String,
        val foodName: String,
        val oldUnitPriceVnd: Long,
        val newUnitPriceVnd: Long,
    ) : QuoteChangeDetail

    data class ShippingFeeChanged(val oldShippingFeeVnd: Long, val newShippingFeeVnd: Long) :
        QuoteChangeDetail

    data class FreeShippingStatusChanged(
        val wasFreeShipping: Boolean,
        val isFreeShipping: Boolean,
        val oldThresholdVnd: Long,
        val newThresholdVnd: Long,
    ) : QuoteChangeDetail

    data class TotalChanged(val oldTotalAmountVnd: Long, val newTotalAmountVnd: Long) :
        QuoteChangeDetail
}

data class CheckoutValidationInput(
    val sessionState: UserSessionState,
    val cartIsolationState: CartIsolationState = CartIsolationState.Clear,
    val cartItems: List<CartItem>,
    val categoriesState: DataStreamState<List<Category>>,
    val foodsState: DataStreamState<List<Food>>,
    val invalidFoodIds: Set<String> = emptySet(),
    val menuSyncState: MenuSyncState,
    val isAppInForeground: Boolean = true,
    val storeSettingsState: DataStreamState<StoreSettings?>,
    val estimatedServerNowMillis: Long?,
    val selectedAddress: UserAddress?,
    val orderNote: String = "",
    val acknowledgedQuote: CheckoutQuote? = null,
)

sealed interface CheckoutValidationResult {
    data class Ready(val quote: CheckoutQuote) : CheckoutValidationResult

    data class RequiresQuoteReconfirmation(
        val newQuote: CheckoutQuote,
        val changes: List<QuoteChangeDetail>,
    ) : CheckoutValidationResult

    data class Blocked(
        val reasons: List<CheckoutBlockReason>,
        val partialQuote: CheckoutQuote? = null,
    ) : CheckoutValidationResult
}

/**
 * Pure domain validator and quote engine for COD checkout (TC06, TC07, TC08, TC14, TC25).
 *
 * Uses strictly integer `Long` VNĐ arithmetic, evaluates store operating hours in
 * [StoreSettings.timezone] against server-adjusted epoch time (`.info/serverTimeOffset`), and
 * detects price or shipping-fee drift requiring explicit customer reconfirmation.
 */
class ValidateCheckoutUseCase @Inject constructor() {

    operator fun invoke(input: CheckoutValidationInput): CheckoutValidationResult {
        val blocks = mutableListOf<CheckoutBlockReason>()

        val customer = input.sessionState as? UserSessionState.Customer
        if (customer == null) {
            blocks.add(CheckoutBlockReason.NotAuthenticatedAsCustomer)
        } else {
            when (customer.mergeStatus) {
                GuestCartMergeStatus.Merging,
                is GuestCartMergeStatus.Conflict,
                is GuestCartMergeStatus.Failed ->
                    blocks.add(CheckoutBlockReason.GuestCartMergePending)
                GuestCartMergeStatus.None,
                is GuestCartMergeStatus.Merged -> Unit
            }
        }

        if (input.cartIsolationState !is CartIsolationState.Clear) {
            blocks.add(CheckoutBlockReason.CartIsolationBlocked)
        }

        if (input.cartItems.isEmpty()) {
            blocks.add(CheckoutBlockReason.EmptyCart)
        }

        if (!isValidSelectedAddress(input.selectedAddress)) {
            blocks.add(CheckoutBlockReason.MissingOrInvalidAddress)
        }

        if (!OrderRules.isValidOrderNote(input.orderNote)) {
            blocks.add(CheckoutBlockReason.InvalidOrderNote)
        }

        val categories = (input.categoriesState as? DataStreamState.Success)?.data
        val foods = (input.foodsState as? DataStreamState.Success)?.data
        val settings = (input.storeSettingsState as? DataStreamState.Success)?.data
        val serverNowMillis = input.estimatedServerNowMillis

        val isVerifiedLive =
            input.isAppInForeground &&
                input.menuSyncState is MenuSyncState.Verified &&
                categories != null &&
                foods != null &&
                settings != null &&
                serverNowMillis != null

        if (!isVerifiedLive) {
            blocks.add(CheckoutBlockReason.UnverifiedData)
            return CheckoutValidationResult.Blocked(
                reasons = blocks.distinct(),
                partialQuote = null,
            )
        }

        // Non-null smart-cast guarantees after isVerifiedLive check
        val verifiedCategories = categories!!
        val verifiedFoods = foods!!
        val verifiedSettings = settings!!
        val verifiedNowMillis = serverNowMillis!!

        if (
            verifiedSettings.shippingFeeVnd < 0L ||
                verifiedSettings.freeShippingThresholdVnd < 0L ||
                verifiedSettings.minimumOrderVnd < 0L
        ) {
            blocks.add(CheckoutBlockReason.UnverifiedData)
            return CheckoutValidationResult.Blocked(
                reasons = blocks.distinct(),
                partialQuote = null,
            )
        }

        if (!verifiedSettings.isAcceptingOrders) {
            blocks.add(CheckoutBlockReason.StorePaused)
        } else if (!isWithinOperatingHours(verifiedSettings, verifiedNowMillis)) {
            blocks.add(
                CheckoutBlockReason.StoreClosed(
                    openingTime = verifiedSettings.openingTime,
                    closingTime = verifiedSettings.closingTime,
                )
            )
        }

        val unavailableItems = mutableListOf<UnavailableCheckoutItem>()
        val quoteLines = mutableListOf<CheckoutQuoteLine>()
        var subtotalVnd = 0L
        var overflow = false

        for (item in input.cartItems) {
            val cleanFoodId = item.foodId.trim()
            if (!CartRules.isValidLineQuantity(item.quantity)) {
                unavailableItems.add(
                    UnavailableCheckoutItem(
                        cartItemId = item.id,
                        foodId = cleanFoodId,
                        foodName = item.foodName,
                        reason = UnavailableCheckoutReason.INVALID_QUANTITY,
                    )
                )
                continue
            }
            if (cleanFoodId.isEmpty() || cleanFoodId in input.invalidFoodIds) {
                unavailableItems.add(
                    UnavailableCheckoutItem(
                        cartItemId = item.id,
                        foodId = cleanFoodId,
                        foodName = item.foodName,
                        reason = UnavailableCheckoutReason.INVALID_DATA,
                    )
                )
                continue
            }
            val liveFood =
                MenuFilters.findVisibleFoodById(
                    foods = verifiedFoods,
                    categories = verifiedCategories,
                    foodId = cleanFoodId,
                )
            if (liveFood == null) {
                unavailableItems.add(
                    UnavailableCheckoutItem(
                        cartItemId = item.id,
                        foodId = cleanFoodId,
                        foodName = item.foodName,
                        reason = UnavailableCheckoutReason.HIDDEN_OR_DELETED,
                    )
                )
                continue
            }
            if (!liveFood.isAvailable) {
                unavailableItems.add(
                    UnavailableCheckoutItem(
                        cartItemId = item.id,
                        foodId = cleanFoodId,
                        foodName = liveFood.name,
                        reason = UnavailableCheckoutReason.OUT_OF_STOCK,
                    )
                )
                continue
            }
            if (!liveFood.canBeOrdered || liveFood.priceVnd <= 0L) {
                unavailableItems.add(
                    UnavailableCheckoutItem(
                        cartItemId = item.id,
                        foodId = cleanFoodId,
                        foodName = liveFood.name,
                        reason = UnavailableCheckoutReason.INVALID_DATA,
                    )
                )
                continue
            }

            val lineTotalVnd = CartRules.multiplyExactVndOrNull(liveFood.priceVnd, item.quantity)
            if (lineTotalVnd == null) {
                overflow = true
                break
            }
            val nextSubtotal = CartRules.addExactVndOrNull(subtotalVnd, lineTotalVnd)
            if (nextSubtotal == null) {
                overflow = true
                break
            }
            subtotalVnd = nextSubtotal
            quoteLines.add(
                CheckoutQuoteLine(
                    cartItemId = item.id,
                    foodId = liveFood.id,
                    foodName = liveFood.name,
                    imagePath = liveFood.imagePath,
                    storedUnitPriceVnd = item.unitPriceVnd,
                    liveUnitPriceVnd = liveFood.priceVnd,
                    quantity = item.quantity,
                    normalizedNote = CartRules.normalizeNote(item.note),
                    liveLineTotalVnd = lineTotalVnd,
                )
            )
        }

        if (overflow) {
            blocks.add(CheckoutBlockReason.ArithmeticOverflow)
            return CheckoutValidationResult.Blocked(
                reasons = blocks.distinct(),
                partialQuote = null,
            )
        }

        if (unavailableItems.isNotEmpty()) {
            blocks.add(CheckoutBlockReason.UnavailableItems(unavailableItems))
        }

        val quote: CheckoutQuote? =
            if (quoteLines.isNotEmpty() && unavailableItems.isEmpty()) {
                val isFreeShipping =
                    verifiedSettings.shippingFeeVnd == 0L ||
                        subtotalVnd >= verifiedSettings.freeShippingThresholdVnd
                val shippingFeeVnd = if (isFreeShipping) 0L else verifiedSettings.shippingFeeVnd
                val amountToFreeShippingVnd =
                    if (isFreeShipping) {
                        0L
                    } else {
                        verifiedSettings.freeShippingThresholdVnd - subtotalVnd
                    }
                val totalAmountVnd = CartRules.addExactVndOrNull(subtotalVnd, shippingFeeVnd)
                if (totalAmountVnd == null) {
                    blocks.add(CheckoutBlockReason.ArithmeticOverflow)
                    null
                } else {
                    if (
                        verifiedSettings.minimumOrderVnd > 0L &&
                            subtotalVnd < verifiedSettings.minimumOrderVnd
                    ) {
                        blocks.add(
                            CheckoutBlockReason.BelowMinimumOrder(
                                subtotalVnd = subtotalVnd,
                                minimumOrderVnd = verifiedSettings.minimumOrderVnd,
                                shortfallVnd = verifiedSettings.minimumOrderVnd - subtotalVnd,
                            )
                        )
                    }
                    CheckoutQuote(
                        lines = quoteLines,
                        subtotalVnd = subtotalVnd,
                        shippingFeeVnd = shippingFeeVnd,
                        totalAmountVnd = totalAmountVnd,
                        freeShippingThresholdVnd = verifiedSettings.freeShippingThresholdVnd,
                        amountToFreeShippingVnd = amountToFreeShippingVnd,
                        isFreeShippingApplied = isFreeShipping,
                        minimumOrderVnd = verifiedSettings.minimumOrderVnd,
                    )
                }
            } else {
                null
            }

        if (blocks.isNotEmpty() || quote == null) {
            return CheckoutValidationResult.Blocked(
                reasons = blocks.distinct(),
                partialQuote = quote,
            )
        }

        val quoteChanges =
            detectQuoteChanges(quote = quote, acknowledgedQuote = input.acknowledgedQuote)
        if (quoteChanges.isNotEmpty()) {
            return CheckoutValidationResult.RequiresQuoteReconfirmation(
                newQuote = quote,
                changes = quoteChanges,
            )
        }

        return CheckoutValidationResult.Ready(quote = quote)
    }

    companion object {
        private val TIME_HH_MM_REGEX = Regex("^([01][0-9]|2[0-3]):([0-5][0-9])$")
        private val AVAILABLE_TIMEZONE_IDS: Set<String> by lazy {
            TimeZone.getAvailableIDs().toHashSet()
        }

        fun isValidSelectedAddress(address: UserAddress?): Boolean {
            if (address == null) return false
            return AuthValidators.isValidName(address.recipientName) &&
                AuthValidators.isValidPhone(address.phone, required = true) &&
                AuthValidators.isValidAddressLine(address.addressLine) &&
                AuthValidators.isValidAddressNote(address.note)
        }

        fun parseMinutesOfDay(rawTime: String, allowMidnightEnd: Boolean): Int? {
            val trimmed = rawTime.trim()
            if (allowMidnightEnd && trimmed == "24:00") return 24 * 60
            val match = TIME_HH_MM_REGEX.matchEntire(trimmed) ?: return null
            val hour = match.groupValues[1].toInt()
            val minute = match.groupValues[2].toInt()
            return hour * 60 + minute
        }

        fun isWithinOperatingHours(settings: StoreSettings, serverNowMillis: Long): Boolean {
            val tzId = settings.timezone.trim()
            if (tzId.isEmpty() || tzId !in AVAILABLE_TIMEZONE_IDS) return false
            val openMinutes =
                parseMinutesOfDay(settings.openingTime, allowMidnightEnd = false) ?: return false
            val closeMinutes =
                parseMinutesOfDay(settings.closingTime, allowMidnightEnd = true) ?: return false
            if (openMinutes == closeMinutes) return false

            val calendar = Calendar.getInstance(TimeZone.getTimeZone(tzId))
            calendar.timeInMillis = serverNowMillis
            val currentMinutes =
                calendar.get(Calendar.HOUR_OF_DAY) * 60 + calendar.get(Calendar.MINUTE)
            return if (openMinutes < closeMinutes) {
                currentMinutes in openMinutes until closeMinutes
            } else {
                // Overnight operating window, e.g., 18:00 -> 02:00
                currentMinutes >= openMinutes || currentMinutes < closeMinutes
            }
        }

        fun detectQuoteChanges(
            quote: CheckoutQuote,
            acknowledgedQuote: CheckoutQuote?,
        ): List<QuoteChangeDetail> {
            val changes = mutableListOf<QuoteChangeDetail>()
            if (acknowledgedQuote == null) {
                val seenFoodIds = HashSet<String>()
                for (line in quote.lines) {
                    if (
                        line.storedUnitPriceVnd != line.liveUnitPriceVnd &&
                            seenFoodIds.add(line.foodId)
                    ) {
                        changes.add(
                            QuoteChangeDetail.ItemPriceChanged(
                                foodId = line.foodId,
                                foodName = line.foodName,
                                oldUnitPriceVnd = line.storedUnitPriceVnd,
                                newUnitPriceVnd = line.liveUnitPriceVnd,
                            )
                        )
                    }
                }
                return changes
            }

            // Full immutable snapshot comparison: match lines first by exact (foodId,
            // normalizedNote), then pair remaining same-cartItemId + same-foodId lines whose note
            // changed in place, and report any remaining lines as added/removed.
            val oldLines = acknowledgedQuote.lines
            val newLines = quote.lines
            val matchedOldIndices = HashSet<Int>()
            val matchedNewIndices = HashSet<Int>()
            val seenPriceFoodIds = HashSet<String>()

            // Pass 1: exact (foodId, normalizedNote) match (handles quantity and/or price drift)
            val oldByKey = LinkedHashMap<Pair<String, String>, ArrayDeque<Int>>()
            oldLines.forEachIndexed { idx, oldLine ->
                val key = oldLine.foodId to oldLine.normalizedNote
                oldByKey.getOrPut(key) { ArrayDeque() }.addLast(idx)
            }
            newLines.forEachIndexed { newIdx, newLine ->
                val key = newLine.foodId to newLine.normalizedNote
                val oldIdx = oldByKey[key]?.removeFirstOrNull() ?: return@forEachIndexed
                matchedOldIndices.add(oldIdx)
                matchedNewIndices.add(newIdx)
                val oldLine = oldLines[oldIdx]
                if (
                    oldLine.liveUnitPriceVnd != newLine.liveUnitPriceVnd &&
                        seenPriceFoodIds.add(newLine.foodId)
                ) {
                    changes.add(
                        QuoteChangeDetail.ItemPriceChanged(
                            foodId = newLine.foodId,
                            foodName = newLine.foodName,
                            oldUnitPriceVnd = oldLine.liveUnitPriceVnd,
                            newUnitPriceVnd = newLine.liveUnitPriceVnd,
                        )
                    )
                }
                if (oldLine.quantity != newLine.quantity) {
                    changes.add(
                        QuoteChangeDetail.ItemQuantityChanged(
                            foodId = newLine.foodId,
                            foodName = newLine.foodName,
                            normalizedNote = newLine.normalizedNote,
                            oldQuantity = oldLine.quantity,
                            newQuantity = newLine.quantity,
                            unitPriceVnd = newLine.liveUnitPriceVnd,
                            oldLineTotalVnd = oldLine.liveLineTotalVnd,
                            newLineTotalVnd = newLine.liveLineTotalVnd,
                        )
                    )
                }
            }

            // Pass 2: match remaining lines by same positive cartItemId + same foodId (note edited)
            val unmatchedOldByCartId = LinkedHashMap<Long, Int>()
            oldLines.forEachIndexed { idx, oldLine ->
                if (idx !in matchedOldIndices && oldLine.cartItemId > 0L) {
                    unmatchedOldByCartId.putIfAbsent(oldLine.cartItemId, idx)
                }
            }
            newLines.forEachIndexed { newIdx, newLine ->
                if (newIdx in matchedNewIndices || newLine.cartItemId <= 0L) return@forEachIndexed
                val oldIdx = unmatchedOldByCartId[newLine.cartItemId] ?: return@forEachIndexed
                val oldLine = oldLines[oldIdx]
                if (oldLine.foodId != newLine.foodId) return@forEachIndexed
                matchedOldIndices.add(oldIdx)
                matchedNewIndices.add(newIdx)
                unmatchedOldByCartId.remove(newLine.cartItemId)
                if (oldLine.normalizedNote != newLine.normalizedNote) {
                    changes.add(
                        QuoteChangeDetail.ItemNoteChanged(
                            foodId = newLine.foodId,
                            foodName = newLine.foodName,
                            oldNote = oldLine.normalizedNote,
                            newNote = newLine.normalizedNote,
                            quantity = newLine.quantity,
                        )
                    )
                }
                if (
                    oldLine.liveUnitPriceVnd != newLine.liveUnitPriceVnd &&
                        seenPriceFoodIds.add(newLine.foodId)
                ) {
                    changes.add(
                        QuoteChangeDetail.ItemPriceChanged(
                            foodId = newLine.foodId,
                            foodName = newLine.foodName,
                            oldUnitPriceVnd = oldLine.liveUnitPriceVnd,
                            newUnitPriceVnd = newLine.liveUnitPriceVnd,
                        )
                    )
                }
                if (oldLine.quantity != newLine.quantity) {
                    changes.add(
                        QuoteChangeDetail.ItemQuantityChanged(
                            foodId = newLine.foodId,
                            foodName = newLine.foodName,
                            normalizedNote = newLine.normalizedNote,
                            oldQuantity = oldLine.quantity,
                            newQuantity = newLine.quantity,
                            unitPriceVnd = newLine.liveUnitPriceVnd,
                            oldLineTotalVnd = oldLine.liveLineTotalVnd,
                            newLineTotalVnd = newLine.liveLineTotalVnd,
                        )
                    )
                }
            }

            // Pass 3: remaining unmatched old lines -> removed; remaining unmatched new lines ->
            // added
            oldLines.forEachIndexed { idx, oldLine ->
                if (idx !in matchedOldIndices) {
                    changes.add(
                        QuoteChangeDetail.ItemRemoved(
                            foodId = oldLine.foodId,
                            foodName = oldLine.foodName,
                            quantity = oldLine.quantity,
                            normalizedNote = oldLine.normalizedNote,
                            unitPriceVnd = oldLine.liveUnitPriceVnd,
                            lineTotalVnd = oldLine.liveLineTotalVnd,
                        )
                    )
                }
            }
            newLines.forEachIndexed { idx, newLine ->
                if (idx !in matchedNewIndices) {
                    changes.add(
                        QuoteChangeDetail.ItemAdded(
                            foodId = newLine.foodId,
                            foodName = newLine.foodName,
                            quantity = newLine.quantity,
                            normalizedNote = newLine.normalizedNote,
                            unitPriceVnd = newLine.liveUnitPriceVnd,
                            lineTotalVnd = newLine.liveLineTotalVnd,
                        )
                    )
                }
            }

            if (acknowledgedQuote.shippingFeeVnd != quote.shippingFeeVnd) {
                changes.add(
                    QuoteChangeDetail.ShippingFeeChanged(
                        oldShippingFeeVnd = acknowledgedQuote.shippingFeeVnd,
                        newShippingFeeVnd = quote.shippingFeeVnd,
                    )
                )
            }

            if (
                acknowledgedQuote.isFreeShippingApplied != quote.isFreeShippingApplied ||
                    acknowledgedQuote.freeShippingThresholdVnd != quote.freeShippingThresholdVnd
            ) {
                changes.add(
                    QuoteChangeDetail.FreeShippingStatusChanged(
                        wasFreeShipping = acknowledgedQuote.isFreeShippingApplied,
                        isFreeShipping = quote.isFreeShippingApplied,
                        oldThresholdVnd = acknowledgedQuote.freeShippingThresholdVnd,
                        newThresholdVnd = quote.freeShippingThresholdVnd,
                    )
                )
            }

            if (
                acknowledgedQuote.totalAmountVnd != quote.totalAmountVnd ||
                    (changes.isEmpty() && acknowledgedQuote.subtotalVnd != quote.subtotalVnd)
            ) {
                changes.add(
                    QuoteChangeDetail.TotalChanged(
                        oldTotalAmountVnd = acknowledgedQuote.totalAmountVnd,
                        newTotalAmountVnd = quote.totalAmountVnd,
                    )
                )
            }
            return changes
        }

        fun fromPendingCheckout(pending: PendingCheckout): CheckoutQuote =
            CheckoutQuote(
                lines =
                    pending.items.map { item ->
                        CheckoutQuoteLine(
                            cartItemId = item.cartItemId,
                            foodId = item.foodId,
                            foodName = item.foodName,
                            imagePath = item.imagePath,
                            storedUnitPriceVnd = item.unitPriceVnd,
                            liveUnitPriceVnd = item.unitPriceVnd,
                            quantity = item.quantity,
                            normalizedNote = item.normalizedNote,
                            liveLineTotalVnd = item.lineTotalVnd,
                        )
                    },
                subtotalVnd = pending.subtotalVnd,
                shippingFeeVnd = pending.shippingFeeVnd,
                totalAmountVnd = pending.totalAmountVnd,
                freeShippingThresholdVnd = pending.freeShippingThresholdVnd,
                amountToFreeShippingVnd =
                    if (
                        pending.shippingFeeVnd == 0L ||
                            pending.subtotalVnd >= pending.freeShippingThresholdVnd
                    ) {
                        0L
                    } else {
                        pending.freeShippingThresholdVnd - pending.subtotalVnd
                    },
                isFreeShippingApplied = pending.shippingFeeVnd == 0L,
                minimumOrderVnd = pending.minimumOrderVnd,
            )
    }
}
