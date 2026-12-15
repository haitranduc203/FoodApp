package com.example.foodapp.domain.model

data class CartItem(
    val foodId: String,
    val foodName: String,
    val imagePath: String,
    val unitPriceVnd: Long,
    val quantity: Int,
) {
    val lineTotalVnd: Long
        get() = unitPriceVnd * quantity.toLong()
}
