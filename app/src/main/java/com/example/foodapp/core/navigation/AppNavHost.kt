package com.example.foodapp.core.navigation

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.foodapp.feature.cart.CartRoute
import com.example.foodapp.feature.fooddetail.FoodDetailRoute
import com.example.foodapp.feature.home.HomeRoute
import com.example.foodapp.feature.itemlist.ItemListRoute

@Composable
fun AppNavHost(
    modifier: Modifier = Modifier,
    navController: NavHostController = rememberNavController(),
) {
    NavHost(
        navController = navController,
        startDestination = Screen.Home.route,
        modifier = modifier,
    ) {
        composable(route = Screen.Home.route) {
            HomeRoute(
                onOpenItems = { id, title -> navController.navigate(Screen.Items.path(id, title)) },
                onOpenDetail = { foodId -> navController.navigate(Screen.Detail.path(foodId)) },
                onOpenCart = { navController.navigateToCartSingleTop() },
            )
        }
        composable(
            route = Screen.Items.route,
            arguments =
                listOf(
                    navArgument(Screen.Items.ARG_ID) { type = NavType.StringType },
                    navArgument(Screen.Items.ARG_TITLE) { type = NavType.StringType },
                ),
        ) { backStackEntry ->
            val fallbackTitle =
                backStackEntry.arguments?.getString(Screen.Items.ARG_TITLE).orEmpty()
            ItemListRoute(
                fallbackTitle = fallbackTitle,
                onBackClick = { navController.navigateUp() },
                onOpenDetail = { foodId -> navController.navigate(Screen.Detail.path(foodId)) },
            )
        }
        composable(
            route = Screen.Detail.route,
            arguments = listOf(navArgument(Screen.Detail.ARG_FOOD_ID) { type = NavType.StringType }),
        ) {
            FoodDetailRoute(
                onBackClick = { navController.navigateUp() },
                onOpenDetail = { nextFoodId ->
                    navController.navigate(Screen.Detail.path(nextFoodId))
                },
                onOpenCart = { navController.navigateToCartSingleTop() },
            )
        }
        composable(route = Screen.Cart.route) {
            CartRoute(
                onBackClick = { navController.navigateUp() },
                onBackToMenu = {
                    val poppedToHome =
                        navController.popBackStack(route = Screen.Home.route, inclusive = false)
                    if (!poppedToHome) {
                        navController.navigateUp()
                    }
                },
            )
        }
    }
}

internal fun NavHostController.navigateToCartSingleTop() {
    if (currentDestination?.route == Screen.Cart.route) return
    navigate(Screen.Cart.route) { launchSingleTop = true }
}
