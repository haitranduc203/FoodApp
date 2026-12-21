package com.example.foodapp.domain.usecase

import com.example.foodapp.domain.model.AuthUser
import com.example.foodapp.domain.model.CartItem
import com.example.foodapp.domain.model.CartMergeConflictReason
import com.example.foodapp.domain.model.CartOwner
import com.example.foodapp.domain.model.Category
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.Food
import com.example.foodapp.domain.model.GuestCartMergeStatus
import com.example.foodapp.domain.model.MenuSyncState
import com.example.foodapp.domain.model.StoreSettings
import com.example.foodapp.domain.model.UserAddress
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.session.CartIsolationState
import java.util.Calendar
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ValidateCheckoutUseCaseTest {

    private val useCase = ValidateCheckoutUseCase()

    private val customerSession =
        UserSessionState.Customer(user = AuthUser(uid = "uid-a", email = "a@example.com"))

    private val categories = listOf(Category(id = "cat_001", name = "Pizza", imagePath = ""))

    private val food1 =
        Food(
            id = "food_001",
            categoryId = "cat_001",
            name = "Pizza Margherita",
            description = "Desc",
            priceVnd = 89_000L,
            imagePath = "file:///android_asset/food/margherita.jpg",
            rating = 4.5,
            preparationTimeMinutes = 15,
            calories = 550,
            isActive = true,
            isAvailable = true,
            isFeatured = true,
            createdAt = 1L,
            updatedAt = 1L,
        )

    private val defaultSettings =
        StoreSettings(
            storeName = "Love Food Kitchen",
            address = "125 NTMK",
            phone = "0901234567",
            isAcceptingOrders = true,
            openingTime = "08:00",
            closingTime = "22:00",
            timezone = "Asia/Ho_Chi_Minh",
            shippingFeeVnd = 15_000L,
            freeShippingThresholdVnd = 150_000L,
            minimumOrderVnd = 30_000L,
            estimatedPreparationMinutes = 20,
            updatedAt = 1L,
        )

    private val validAddress =
        UserAddress(
            id = "addr_1",
            recipientName = "Nguyễn Văn A",
            phone = "0901234567",
            addressLine = "125 Nguyễn Thị Minh Khai, Quận 1",
            note = "Gọi trước",
            isDefault = true,
        )

    private fun vietnamMillis(hour: Int, minute: Int): Long {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("Asia/Ho_Chi_Minh"))
        cal.set(2026, Calendar.DECEMBER, 18, hour, minute, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    private fun baseInput(
        session: UserSessionState = customerSession,
        cartItems: List<CartItem> =
            listOf(
                CartItem(
                    id = 1L,
                    foodId = food1.id,
                    foodName = food1.name,
                    imagePath = food1.imagePath,
                    unitPriceVnd = 89_000L,
                    quantity = 1,
                    owner = CartOwner.Account("uid-a"),
                )
            ),
        foods: List<Food> = listOf(food1),
        settings: StoreSettings? = defaultSettings,
        serverNowMillis: Long? = vietnamMillis(12, 0),
        selectedAddress: UserAddress? = validAddress,
        orderNote: String = "",
        acknowledgedQuote: CheckoutQuote? = null,
        cartIsolationState: CartIsolationState = CartIsolationState.Clear,
    ): CheckoutValidationInput =
        CheckoutValidationInput(
            sessionState = session,
            cartIsolationState = cartIsolationState,
            cartItems = cartItems,
            categoriesState = DataStreamState.Success(categories),
            foodsState = DataStreamState.Success(foods),
            menuSyncState = MenuSyncState.Verified(1L),
            isAppInForeground = true,
            storeSettingsState = DataStreamState.Success(settings),
            estimatedServerNowMillis = serverNowMillis,
            selectedAddress = selectedAddress,
            orderNote = orderNote,
            acknowledgedQuote = acknowledgedQuote,
        )

    @Test
    fun tc14_shippingFeeBelowAndAtFreeShippingThreshold() {
        val below = useCase(baseInput())
        assertTrue(below is CheckoutValidationResult.Ready)
        val belowQuote = (below as CheckoutValidationResult.Ready).quote
        assertEquals(89_000L, belowQuote.subtotalVnd)
        assertEquals(15_000L, belowQuote.shippingFeeVnd)
        assertEquals(104_000L, belowQuote.totalAmountVnd)
        assertFalse(belowQuote.isFreeShippingApplied)
        assertEquals(61_000L, belowQuote.amountToFreeShippingVnd)

        val atOrAbove =
            useCase(
                baseInput(
                    cartItems =
                        listOf(
                            CartItem(
                                id = 1L,
                                foodId = food1.id,
                                foodName = food1.name,
                                imagePath = food1.imagePath,
                                unitPriceVnd = 89_000L,
                                quantity = 2,
                                owner = CartOwner.Account("uid-a"),
                            )
                        )
                )
            )
        assertTrue(atOrAbove is CheckoutValidationResult.Ready)
        val freeQuote = (atOrAbove as CheckoutValidationResult.Ready).quote
        assertEquals(178_000L, freeQuote.subtotalVnd)
        assertEquals(0L, freeQuote.shippingFeeVnd)
        assertEquals(178_000L, freeQuote.totalAmountVnd)
        assertTrue(freeQuote.isFreeShippingApplied)
        assertEquals(0L, freeQuote.amountToFreeShippingVnd)
    }

    @Test
    fun tc06_blocksWhenStorePausedOrOutsideOperatingHours() {
        val paused = useCase(baseInput(settings = defaultSettings.copy(isAcceptingOrders = false)))
        assertTrue(paused is CheckoutValidationResult.Blocked)
        assertTrue(
            CheckoutBlockReason.StorePaused in (paused as CheckoutValidationResult.Blocked).reasons
        )

        val beforeOpen = useCase(baseInput(serverNowMillis = vietnamMillis(7, 59)))
        assertTrue(beforeOpen is CheckoutValidationResult.Blocked)
        assertTrue(
            (beforeOpen as CheckoutValidationResult.Blocked).reasons.any {
                it is CheckoutBlockReason.StoreClosed
            }
        )

        val atClose = useCase(baseInput(serverNowMillis = vietnamMillis(22, 0)))
        assertTrue(atClose is CheckoutValidationResult.Blocked)
        assertTrue(
            (atClose as CheckoutValidationResult.Blocked).reasons.any {
                it is CheckoutBlockReason.StoreClosed
            }
        )

        // Overnight window 18:00 -> 02:00 must allow 01:30 and block 03:00
        val overnight = defaultSettings.copy(openingTime = "18:00", closingTime = "02:00")
        assertTrue(
            useCase(baseInput(settings = overnight, serverNowMillis = vietnamMillis(1, 30)))
                is CheckoutValidationResult.Ready
        )
        assertTrue(
            useCase(baseInput(settings = overnight, serverNowMillis = vietnamMillis(3, 0)))
                is CheckoutValidationResult.Blocked
        )
    }

    @Test
    fun tc07_blocksWhenItemOutOfStockHiddenOrDeleted() {
        val oos = useCase(baseInput(foods = listOf(food1.copy(isAvailable = false))))
        val oosReasons = (oos as CheckoutValidationResult.Blocked).reasons
        val unavailableOos =
            oosReasons.filterIsInstance<CheckoutBlockReason.UnavailableItems>().single()
        assertEquals(UnavailableCheckoutReason.OUT_OF_STOCK, unavailableOos.items.single().reason)

        val hidden = useCase(baseInput(foods = listOf(food1.copy(isActive = false))))
        val hiddenReasons = (hidden as CheckoutValidationResult.Blocked).reasons
        val unavailableHidden =
            hiddenReasons.filterIsInstance<CheckoutBlockReason.UnavailableItems>().single()
        assertEquals(
            UnavailableCheckoutReason.HIDDEN_OR_DELETED,
            unavailableHidden.items.single().reason,
        )
    }

    @Test
    fun tc08_requiresQuoteReconfirmationWhenItemPriceOrShippingFeeChanges() {
        // Case 1: Cart stored price 89k vs live price 99k
        val priceDrift = useCase(baseInput(foods = listOf(food1.copy(priceVnd = 99_000L))))
        assertTrue(priceDrift is CheckoutValidationResult.RequiresQuoteReconfirmation)
        val reconfirm = priceDrift as CheckoutValidationResult.RequiresQuoteReconfirmation
        val itemChange =
            reconfirm.changes.filterIsInstance<QuoteChangeDetail.ItemPriceChanged>().single()
        assertEquals(89_000L, itemChange.oldUnitPriceVnd)
        assertEquals(99_000L, itemChange.newUnitPriceVnd)
        assertEquals(114_000L, reconfirm.newQuote.totalAmountVnd)

        // Confirming new quote transitions cleanly to Ready
        val afterConfirm =
            useCase(
                baseInput(
                    foods = listOf(food1.copy(priceVnd = 99_000L)),
                    acknowledgedQuote = reconfirm.newQuote,
                )
            )
        assertTrue(afterConfirm is CheckoutValidationResult.Ready)

        // Case 2: Shipping fee changes after confirmation (15k -> 25k)
        val shippingDrift =
            useCase(
                baseInput(
                    foods = listOf(food1.copy(priceVnd = 99_000L)),
                    settings = defaultSettings.copy(shippingFeeVnd = 25_000L),
                    acknowledgedQuote = reconfirm.newQuote,
                )
            )
        assertTrue(shippingDrift is CheckoutValidationResult.RequiresQuoteReconfirmation)
        val shipChange =
            (shippingDrift as CheckoutValidationResult.RequiresQuoteReconfirmation)
                .changes
                .filterIsInstance<QuoteChangeDetail.ShippingFeeChanged>()
                .single()
        assertEquals(15_000L, shipChange.oldShippingFeeVnd)
        assertEquals(25_000L, shipChange.newShippingFeeVnd)
    }

    @Test
    fun blocksGuestAdminMergeConflictUnverifiedTimeAndBelowMinimumOrder() {
        val guestBlocked = useCase(baseInput(session = UserSessionState.Guest))
        assertTrue(
            CheckoutBlockReason.NotAuthenticatedAsCustomer in
                (guestBlocked as CheckoutValidationResult.Blocked).reasons
        )

        val adminBlocked =
            useCase(baseInput(session = UserSessionState.Admin(AuthUser("adm", "adm@e.com"))))
        assertTrue(
            CheckoutBlockReason.NotAuthenticatedAsCustomer in
                (adminBlocked as CheckoutValidationResult.Blocked).reasons
        )

        val mergeConflictBlocked =
            useCase(
                baseInput(
                    session =
                        customerSession.copy(
                            mergeStatus =
                                GuestCartMergeStatus.Conflict(
                                    reason = CartMergeConflictReason.PRICE_CONFLICT,
                                    guestSessionId = "g-1",
                                )
                        )
                )
            )
        assertTrue(
            CheckoutBlockReason.GuestCartMergePending in
                (mergeConflictBlocked as CheckoutValidationResult.Blocked).reasons
        )

        val unverifiedTime = useCase(baseInput(serverNowMillis = null))
        assertTrue(
            CheckoutBlockReason.UnverifiedData in
                (unverifiedTime as CheckoutValidationResult.Blocked).reasons
        )

        val belowMin =
            useCase(baseInput(settings = defaultSettings.copy(minimumOrderVnd = 100_000L)))
        val minReason =
            (belowMin as CheckoutValidationResult.Blocked)
                .reasons
                .filterIsInstance<CheckoutBlockReason.BelowMinimumOrder>()
                .single()
        assertEquals(11_000L, minReason.shortfallVnd)
    }

    @Test
    fun blocksArithmeticOverflowSafely() {
        val hugeFood = food1.copy(priceVnd = Long.MAX_VALUE / 2L)
        val overflow =
            useCase(
                baseInput(
                    foods = listOf(hugeFood),
                    cartItems =
                        listOf(
                            CartItem(
                                id = 1L,
                                foodId = hugeFood.id,
                                foodName = hugeFood.name,
                                imagePath = hugeFood.imagePath,
                                unitPriceVnd = hugeFood.priceVnd,
                                quantity = 3,
                                owner = CartOwner.Account("uid-a"),
                            )
                        ),
                )
            )
        assertTrue(
            CheckoutBlockReason.ArithmeticOverflow in
                (overflow as CheckoutValidationResult.Blocked).reasons
        )
    }
}
