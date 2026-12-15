package com.example.foodapp.Helper

import android.content.Context
import android.widget.Toast
import androidx.annotation.StringRes
import com.example.foodapp.R
import com.example.foodapp.core.ui.VndFormatter
import com.example.foodapp.domain.model.CartItem
import com.example.foodapp.domain.model.Food

internal interface CartStorage {
    fun readCartItems(key: String): ArrayList<CartItem>

    fun writeCartItems(key: String, items: ArrayList<CartItem>)
}

private class TinyDbCartStorage(private val tinyDB: TinyDB) : CartStorage {
    override fun readCartItems(key: String): ArrayList<CartItem> = tinyDB.getListCartItems(key)

    override fun writeCartItems(key: String, items: ArrayList<CartItem>) {
        tinyDB.putListCartItems(key, items)
    }
}

class ManagmentCart
internal constructor(private val storage: CartStorage, private val notifyMessage: (Int) -> Unit) {

    constructor(
        context: Context
    ) : this(
        storage = TinyDbCartStorage(TinyDB(context)),
        notifyMessage = { messageResId ->
            Toast.makeText(context, context.getString(messageResId), Toast.LENGTH_SHORT).show()
        },
    )

    fun insertItem(food: Food, quantity: Int): Boolean {
        if (!food.canBeOrdered) {
            notifyUser(R.string.toast_item_unavailable)
            return false
        }
        if (quantity <= 0) {
            return false
        }

        val currentItems = getListCart()
        val existingIndex = currentItems.indexOfFirst { it.foodId == food.id }
        if (existingIndex >= 0) {
            val existing = currentItems[existingIndex]
            val mergedQuantity =
                (existing.quantity.toLong() + quantity.toLong())
                    .coerceAtMost(MAX_ITEM_QUANTITY.toLong())
                    .toInt()
            currentItems[existingIndex] =
                existing.copy(
                    foodName = food.name,
                    imagePath = food.imagePath,
                    unitPriceVnd = food.priceVnd,
                    quantity = mergedQuantity,
                )
        } else {
            currentItems.add(
                CartItem(
                    foodId = food.id,
                    foodName = food.name,
                    imagePath = food.imagePath,
                    unitPriceVnd = food.priceVnd,
                    quantity = quantity.coerceAtMost(MAX_ITEM_QUANTITY),
                )
            )
        }

        storage.writeCartItems(CART_STORAGE_KEY_V2, currentItems)
        notifyUser(R.string.toast_added_to_cart)
        return true
    }

    fun getListCart(): ArrayList<CartItem> {
        return storage.readCartItems(CART_STORAGE_KEY_V2)
    }

    fun minusItem(
        listItems: ArrayList<CartItem>,
        position: Int,
        listener: ChangeNumberItemsListener,
    ) {
        if (position < 0 || position >= listItems.size) return
        val current = listItems[position]
        if (current.quantity <= 1) {
            listItems.removeAt(position)
        } else {
            listItems[position] = current.copy(quantity = current.quantity - 1)
        }
        storage.writeCartItems(CART_STORAGE_KEY_V2, listItems)
        listener.onChanged()
    }

    fun plusItem(
        listItems: ArrayList<CartItem>,
        position: Int,
        listener: ChangeNumberItemsListener,
    ) {
        if (position < 0 || position >= listItems.size) return
        val current = listItems[position]
        val nextQuantity = (current.quantity + 1).coerceAtMost(MAX_ITEM_QUANTITY)
        listItems[position] = current.copy(quantity = nextQuantity)
        storage.writeCartItems(CART_STORAGE_KEY_V2, listItems)
        listener.onChanged()
    }

    fun getTotalFeeVnd(): Long {
        var total = 0L
        for (item in getListCart()) {
            val lineTotal = VndFormatter.calculateLineTotal(item.unitPriceVnd, item.quantity)
            total = if (total > Long.MAX_VALUE - lineTotal) Long.MAX_VALUE else total + lineTotal
        }
        return total
    }

    private fun notifyUser(@StringRes messageResId: Int) {
        notifyMessage(messageResId)
    }

    companion object {
        const val LEGACY_CART_STORAGE_KEY = "CartList"
        const val CART_STORAGE_KEY_V2 = "CartList_v2"
        const val MAX_ITEM_QUANTITY = 999
    }
}
