package com.example.foodapp.Helper

import com.example.foodapp.R
import com.example.foodapp.domain.model.CartItem
import com.example.foodapp.testutil.TestMenuFixtures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ManagmentCartTest {

    private class InMemoryCartStorage : CartStorage {
        val store = mutableMapOf<String, ArrayList<CartItem>>()
        val readKeys = mutableListOf<String>()
        val writeKeys = mutableListOf<String>()

        override fun readCartItems(key: String): ArrayList<CartItem> {
            readKeys.add(key)
            return ArrayList(store[key].orEmpty())
        }

        override fun writeCartItems(key: String, items: ArrayList<CartItem>) {
            writeKeys.add(key)
            store[key] = ArrayList(items)
        }
    }

    @Test
    fun insertItem_mergesByStableFoodIdNotByName_andUsesVersionedKey() {
        val storage = InMemoryCartStorage()
        val notifications = mutableListOf<Int>()
        val cart = ManagmentCart(storage) { notifications.add(it) }

        val originalPizza =
            TestMenuFixtures.food(
                id = "food_001",
                name = "Pizza phô mai Margherita",
                priceVnd = 89_000L,
            )
        val renamedSameIdPizza =
            originalPizza.copy(name = "Pizza Margherita Đặc Biệt", priceVnd = 95_000L)
        val differentIdSameName =
            TestMenuFixtures.food(
                id = "food_002",
                name = "Pizza Margherita Đặc Biệt",
                priceVnd = 119_000L,
            )

        assertTrue(cart.insertItem(originalPizza, 2))
        assertTrue(cart.insertItem(renamedSameIdPizza, 1))
        assertTrue(cart.insertItem(differentIdSameName, 1))

        val items = cart.getListCart()
        assertEquals(2, items.size)
        assertEquals("food_001", items[0].foodId)
        assertEquals("Pizza Margherita Đặc Biệt", items[0].foodName)
        assertEquals(95_000L, items[0].unitPriceVnd)
        assertEquals(3, items[0].quantity)
        assertEquals("food_002", items[1].foodId)
        assertEquals(1, items[1].quantity)

        assertEquals(95_000L * 3L + 119_000L, cart.getTotalFeeVnd())
        assertTrue(storage.writeKeys.all { it == ManagmentCart.CART_STORAGE_KEY_V2 })
        assertFalse(storage.readKeys.contains(ManagmentCart.LEGACY_CART_STORAGE_KEY))
        assertEquals(
            listOf(
                R.string.toast_added_to_cart,
                R.string.toast_added_to_cart,
                R.string.toast_added_to_cart,
            ),
            notifications,
        )
    }

    @Test
    fun insertItem_blocksOutOfStockHiddenAndInvalidPriceFoods() {
        val storage = InMemoryCartStorage()
        val notifications = mutableListOf<Int>()
        val cart = ManagmentCart(storage) { notifications.add(it) }

        val outOfStock =
            TestMenuFixtures.food(id = "food_014", isActive = true, isAvailable = false)
        val hidden = TestMenuFixtures.food(id = "food_027", isActive = false, isAvailable = false)
        val zeroPrice = TestMenuFixtures.food(id = "food_001", priceVnd = 0L)

        assertFalse(cart.insertItem(outOfStock, 1))
        assertFalse(cart.insertItem(hidden, 2))
        assertFalse(cart.insertItem(zeroPrice, 1))
        assertTrue(cart.getListCart().isEmpty())
        assertTrue(storage.writeKeys.isEmpty())
        assertEquals(
            listOf(
                R.string.toast_item_unavailable,
                R.string.toast_item_unavailable,
                R.string.toast_item_unavailable,
            ),
            notifications,
        )
    }

    @Test
    fun plusAndMinusItem_updatesQuantityAndRemovesItemAtOne() {
        val storage = InMemoryCartStorage()
        val cart = ManagmentCart(storage) {}
        val pizza = TestMenuFixtures.food(id = "food_001", priceVnd = 89_000L)

        cart.insertItem(pizza, 1)
        var changes = 0
        val list = cart.getListCart()

        cart.plusItem(list, 0) { changes++ }
        assertEquals(2, cart.getListCart().single().quantity)
        assertEquals(178_000L, cart.getTotalFeeVnd())

        cart.minusItem(list, 0) { changes++ }
        assertEquals(1, cart.getListCart().single().quantity)

        cart.minusItem(list, 0) { changes++ }
        assertTrue(cart.getListCart().isEmpty())
        assertEquals(0L, cart.getTotalFeeVnd())
        assertEquals(3, changes)
    }
}
