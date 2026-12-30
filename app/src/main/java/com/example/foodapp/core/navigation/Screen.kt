package com.example.foodapp.core.navigation

import java.net.URLEncoder

sealed class Screen(val route: String) {
    data object Home : Screen("home")

    data object Search : Screen("search")

    data object Favorites : Screen("favorites")

    data object Items : Screen("itemsList/{id}/{title}") {
        const val ARG_ID = "id"
        const val ARG_TITLE = "title"

        fun path(id: String, title: String): String =
            "itemsList/${encodeNavArg(id)}/${encodeNavArg(title)}"
    }

    data object Detail : Screen("detail/{foodId}?origin={origin}") {
        const val ARG_FOOD_ID = "foodId"
        const val ARG_ORIGIN = "origin"
        const val DEFAULT_ORIGIN = "default"

        fun path(foodId: String, origin: String = DEFAULT_ORIGIN): String =
            "detail/${encodeNavArg(foodId)}?origin=${encodeNavArg(origin.ifBlank { DEFAULT_ORIGIN })}"
    }

    data object Cart : Screen("cart")

    data object Checkout : Screen("checkout")

    data object Orders : Screen("orders")

    data object OrderSuccess : Screen("orders/{orderId}/success") {
        const val ARG_ORDER_ID = "orderId"

        fun path(orderId: String): String = "orders/${encodeNavArg(orderId)}/success"
    }

    data object OrderDetail : Screen("orders/{orderId}") {
        const val ARG_ORDER_ID = "orderId"

        fun path(orderId: String): String = "orders/${encodeNavArg(orderId)}"
    }

    data object Notifications : Screen("notifications")

    data object Login : Screen("auth/login?redirect={redirect}&reason={reason}") {
        const val ARG_REDIRECT = "redirect"
        const val ARG_REASON = "reason"

        fun path(redirect: String = REDIRECT_NONE, reason: String = REASON_NONE): String =
            "auth/login?redirect=${encodeNavArg(redirect)}&reason=${encodeNavArg(reason)}"
    }

    data object Register : Screen("auth/register?redirect={redirect}") {
        const val ARG_REDIRECT = "redirect"

        fun path(redirect: String = REDIRECT_NONE): String =
            "auth/register?redirect=${encodeNavArg(redirect)}"
    }

    data object ForgotPassword : Screen("auth/forgot-password?email={email}") {
        const val ARG_EMAIL = "email"

        fun path(email: String = ""): String = "auth/forgot-password?email=${encodeNavArg(email)}"
    }

    data object Profile : Screen("profile")

    data object Addresses : Screen("addresses")

    data object ChangePassword : Screen("profile/change-password")

    data object AdminDashboard : Screen("admin/dashboard")

    data object AdminOrders : Screen("admin/orders")

    data object AdminMenu : Screen("admin/menu")

    data object AdminAnalytics : Screen("admin/analytics")

    data object AdminStoreSettings : Screen("admin/settings")

    companion object {
        const val REDIRECT_NONE = ""
        const val REDIRECT_CART = "cart"
        const val REDIRECT_CHECKOUT = "checkout"
        const val REDIRECT_ORDERS = "orders"
        const val REDIRECT_FAVORITES = "favorites"
        const val REDIRECT_NOTIFICATIONS = "notifications"
        const val REDIRECT_ADDRESSES = "addresses"
        const val REDIRECT_PROFILE = "profile"

        const val REASON_NONE = ""
        const val REASON_FAVORITE = "favorite"
        const val REASON_ORDER = "order"
        const val REASON_ADDRESS = "address"
        const val REASON_NOTIFICATIONS = "notifications"
    }
}

private fun encodeNavArg(value: String): String =
    URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20")
