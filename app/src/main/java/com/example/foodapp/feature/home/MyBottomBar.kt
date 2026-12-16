package com.example.foodapp.feature.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.BottomAppBar
import androidx.compose.material.BottomNavigationItem
import androidx.compose.material.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.foodapp.R
import com.example.foodapp.core.ui.components.CartBadgeBox

@Composable
fun MyBottomBar(cartBadgeCount: Int = 0, onOpenCart: () -> Unit = {}) {
    val bottomMenuItemsList = prepareBottomMenu()
    val cartDescription =
        if (cartBadgeCount > 0) {
            stringResource(R.string.cd_cart_with_count, cartBadgeCount)
        } else {
            stringResource(R.string.cd_cart_empty)
        }
    Box(
        modifier =
            Modifier.fillMaxWidth()
                .background(colorResource(R.color.black3))
                .navigationBarsPadding()
    ) {
        BottomAppBar(backgroundColor = colorResource(R.color.black3), elevation = 3.dp) {
            bottomMenuItemsList.forEach { bottomMenuItem ->
                val isCart = bottomMenuItem.id == BOTTOM_NAV_CART
                val isHome = bottomMenuItem.id == BOTTOM_NAV_HOME
                val isEnabled = isHome || isCart
                BottomNavigationItem(
                    selected = isHome,
                    enabled = isEnabled,
                    onClick = {
                        if (isCart) {
                            onOpenCart()
                        }
                    },
                    selectedContentColor = Color.White,
                    unselectedContentColor =
                        Color.White.copy(alpha = if (isEnabled) 0.85f else 0.35f),
                    modifier =
                        if (isCart) {
                            Modifier.testTag("home_bottom_cart_tab").semantics(
                                mergeDescendants = true
                            ) {
                                contentDescription = cartDescription
                            }
                        } else {
                            Modifier
                        },
                    icon = {
                        if (isCart) {
                            CartBadgeBox(totalQuantity = cartBadgeCount) {
                                Icon(
                                    painter = bottomMenuItem.icon,
                                    contentDescription = null,
                                    modifier = Modifier.padding(top = 6.dp).size(22.dp),
                                    tint = Color.Unspecified,
                                )
                            }
                        } else {
                            Icon(
                                painter = bottomMenuItem.icon,
                                contentDescription = bottomMenuItem.label,
                                modifier = Modifier.padding(top = 6.dp).size(20.dp),
                                tint = Color.Unspecified,
                            )
                        }
                    },
                )
            }
        }
    }
}

data class BottomMenuItem(val id: String, val label: String, val icon: Painter)

@Composable
fun prepareBottomMenu(): List<BottomMenuItem> {
    return listOf(
        BottomMenuItem(
            id = BOTTOM_NAV_HOME,
            label = stringResource(R.string.nav_home),
            icon = painterResource(id = R.drawable.btn_1),
        ),
        BottomMenuItem(
            id = BOTTOM_NAV_CART,
            label = stringResource(R.string.nav_cart),
            icon = painterResource(id = R.drawable.btn_2),
        ),
        BottomMenuItem(
            id = "favorite",
            label = stringResource(R.string.nav_favorite),
            icon = painterResource(id = R.drawable.btn_3),
        ),
        BottomMenuItem(
            id = "order",
            label = stringResource(R.string.nav_order),
            icon = painterResource(id = R.drawable.btn_4),
        ),
        BottomMenuItem(
            id = "profile",
            label = stringResource(R.string.nav_profile),
            icon = painterResource(id = R.drawable.btn_5),
        ),
    )
}

private const val BOTTOM_NAV_HOME = "home"
private const val BOTTOM_NAV_CART = "cart"
