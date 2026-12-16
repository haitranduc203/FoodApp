package com.example.foodapp.core.navigation

import java.net.URLEncoder

sealed class Screen(val route: String) {
    data object Home : Screen("home")

    data object Items : Screen("itemsList/{id}/{title}") {
        const val ARG_ID = "id"
        const val ARG_TITLE = "title"

        fun path(id: String, title: String): String =
            "itemsList/${encodeNavArg(id)}/${encodeNavArg(title)}"
    }

    data object Detail : Screen("detail/{foodId}") {
        const val ARG_FOOD_ID = "foodId"

        fun path(foodId: String): String = "detail/${encodeNavArg(foodId)}"
    }

    data object Cart : Screen("cart")
}

private fun encodeNavArg(value: String): String =
    URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20")
