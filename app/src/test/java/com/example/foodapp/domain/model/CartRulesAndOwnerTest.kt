package com.example.foodapp.domain.model

import com.example.foodapp.data.mapper.CartEntityMapper
import com.example.foodapp.testutil.TestMenuFixtures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CartRulesAndOwnerTest {

    @Test
    fun cartOwner_guestAndAccountKeysNeverCollide_evenWhenUidLooksLikeGuest() {
        val guest = CartOwner.Guest
        val uidNamedGuest = CartOwner.Account("guest")
        val uidNamedPrefixed = CartOwner.Account("user:guest")
        val accountA = CartOwner.Account("uid_alpha_123")
        val accountB = CartOwner.Account("uid_beta_456")

        assertEquals("guest", guest.storageKey)
        assertEquals("user:guest", uidNamedGuest.storageKey)
        assertEquals("user:user:guest", uidNamedPrefixed.storageKey)
        assertNotEquals(guest.storageKey, uidNamedGuest.storageKey)
        assertNotEquals(uidNamedGuest.storageKey, uidNamedPrefixed.storageKey)
        assertNotEquals(accountA.storageKey, accountB.storageKey)

        assertEquals(guest, CartOwner.fromStorageKey(guest.storageKey))
        assertEquals(uidNamedGuest, CartOwner.fromStorageKey(uidNamedGuest.storageKey))
        assertEquals(uidNamedPrefixed, CartOwner.fromStorageKey(uidNamedPrefixed.storageKey))
        assertEquals(accountA, CartOwner.fromStorageKey(accountA.storageKey))
    }

    @Test
    fun cartOwner_rejectsBlankUntrimmedAndControlCharacterUids() {
        assertNull(CartOwner.accountOrNull(null))
        assertNull(CartOwner.accountOrNull(""))
        assertNull(CartOwner.accountOrNull("   "))
        assertNull(CartOwner.accountOrNull(" uid_1"))
        assertNull(CartOwner.accountOrNull("uid_1 "))
        assertNull(CartOwner.accountOrNull("uid\n1"))
        assertNull(CartOwner.accountOrNull("uid\u00001"))

        assertThrows(IllegalArgumentException::class.java) { CartOwner.Account("  ") }
        assertThrows(IllegalArgumentException::class.java) { CartOwner.Account(" uid ") }
        assertThrows(IllegalArgumentException::class.java) { CartOwner.fromStorageKey("invalid") }
    }

    @Test
    fun normalizeNote_treatsNullEmptyWhitespaceIdentically_trimsEdges_preservesVietnameseCaseAndInnerSpaces() {
        assertEquals("", CartRules.normalizeNote(null))
        assertEquals("", CartRules.normalizeNote(""))
        assertEquals("", CartRules.normalizeNote("   "))
        assertEquals("", CartRules.normalizeNote("\t \n  "))

        assertEquals(
            "Không hành, thêm ớt tươi",
            CartRules.normalizeNote("  Không hành, thêm ớt tươi \t "),
        )
        assertNotEquals(CartRules.normalizeNote("Ít cay"), CartRules.normalizeNote("ít cay"))
        assertEquals("Ít   đá,   nhiều sữa", CartRules.normalizeNote("  Ít   đá,   nhiều sữa  "))
    }

    @Test
    fun quantityRules_enforce1To99WithoutOverflowOrSilentClamping() {
        assertFalse(CartRules.isValidLineQuantity(-1))
        assertFalse(CartRules.isValidLineQuantity(0))
        assertTrue(CartRules.isValidLineQuantity(1))
        assertTrue(CartRules.isValidLineQuantity(99))
        assertFalse(CartRules.isValidLineQuantity(100))
        assertFalse(CartRules.isValidLineQuantity(Int.MAX_VALUE))

        assertEquals(99, CartRules.addWithinLineLimit(98, 1))
        assertEquals(99, CartRules.addWithinLineLimit(0, 99))
        assertNull(CartRules.addWithinLineLimit(98, 2))
        assertNull(CartRules.addWithinLineLimit(99, 1))
        assertNull(CartRules.addWithinLineLimit(50, Int.MAX_VALUE))
        assertNull(CartRules.addWithinLineLimit(1, 0))
        assertNull(CartRules.addWithinLineLimit(1, -1))
    }

    @Test
    fun validateFoodForCart_rejectsBlankUntrimmedInvalidPriceHiddenAndOutOfStockFoods() {
        val valid = TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L)
        assertNull(CartRules.validateFoodForCart(valid))

        assertEquals(
            CartFoodInvalidReason.INVALID_ID,
            CartRules.validateFoodForCart(valid.copy(id = "")),
        )
        assertEquals(
            CartFoodInvalidReason.INVALID_ID,
            CartRules.validateFoodForCart(valid.copy(id = "  ")),
        )
        assertEquals(
            CartFoodInvalidReason.INVALID_ID,
            CartRules.validateFoodForCart(valid.copy(id = " food_001 ")),
        )
        assertEquals(
            CartFoodInvalidReason.BLANK_NAME,
            CartRules.validateFoodForCart(valid.copy(name = "   ")),
        )
        assertEquals(
            CartFoodInvalidReason.INVALID_PRICE,
            CartRules.validateFoodForCart(valid.copy(priceVnd = 0L)),
        )
        assertEquals(
            CartFoodInvalidReason.INVALID_PRICE,
            CartRules.validateFoodForCart(valid.copy(priceVnd = -1_000L)),
        )
        assertEquals(
            CartFoodInvalidReason.INACTIVE,
            CartRules.validateFoodForCart(valid.copy(isActive = false, isAvailable = true)),
        )
        assertEquals(
            CartFoodInvalidReason.OUT_OF_STOCK,
            CartRules.validateFoodForCart(valid.copy(isActive = true, isAvailable = false)),
        )
    }

    @Test
    fun cartItem_lineTotalVnd_calculatesExactVndAndThrowsOnOverflow() {
        val legacyCompatible =
            CartItem(
                foodId = "food_001",
                foodName = "Pizza phô mai Margherita",
                imagePath = "file:///android_asset/food/margherita.jpg",
                unitPriceVnd = 89_000L,
                quantity = 2,
            )
        assertEquals(178_000L, legacyCompatible.lineTotalVnd)
        assertEquals("", legacyCompatible.note)
        assertEquals(0L, legacyCompatible.id)
        assertEquals(CartOwner.Guest, legacyCompatible.owner)

        val overflowItem =
            legacyCompatible.copy(unitPriceVnd = Long.MAX_VALUE / 2L + 5L, quantity = 2)
        assertThrows(ArithmeticException::class.java) { overflowItem.lineTotalVnd }
    }

    @Test
    fun cartEntityMapper_roundTripsDomainAndEntityAccurately() {
        val domain =
            CartItem(
                foodId = "food_016",
                foodName = "Burger bò cay Jalapeño",
                imagePath = "file:///android_asset/food/Spicy%20Jalape%C3%B1o%20Burger.jpg",
                unitPriceVnd = 79_000L,
                quantity = 3,
                note = "  Ít cay, không hành  ",
                id = 42L,
                owner = CartOwner.Account("guest"),
                createdAt = 1_797_200_000_000L,
                updatedAt = 1_797_200_050_000L,
            )

        val entity = CartEntityMapper.toEntity(domain)
        assertEquals("user:guest", entity.ownerKey)
        assertEquals("Ít cay, không hành", entity.normalizedNote)

        val restored = CartEntityMapper.toDomain(entity)
        assertEquals(domain.copy(note = "Ít cay, không hành"), restored)
    }
}
