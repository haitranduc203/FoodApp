package com.example.foodapp.feature.home

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.foodapp.R
import com.example.foodapp.core.ui.components.CartBadgeBox
import com.example.foodapp.core.ui.components.pressScaleLayer
import com.example.foodapp.core.ui.components.rememberPressScaleState
import com.example.foodapp.core.ui.motion.FoodAppMotionDurations
import com.example.foodapp.core.ui.motion.FoodAppMotionSprings
import com.example.foodapp.core.ui.motion.LocalFoodAppMotion

@Composable
fun MyBottomBar(
    cartBadgeCount: Int = 0,
    selectedItemId: String = BOTTOM_NAV_HOME,
    onOpenHome: () -> Unit = {},
    onOpenCart: () -> Unit = {},
    onOpenFavorites: () -> Unit = {},
    onOpenOrders: () -> Unit = {},
    onOpenProfile: () -> Unit = {},
) {
    val motionConfig = LocalFoodAppMotion.current
    val bottomMenuItemsList = prepareBottomMenu()
    val cartDescription =
        if (cartBadgeCount > 0) {
            stringResource(R.string.cd_cart_with_count, cartBadgeCount)
        } else {
            stringResource(R.string.cd_cart_empty)
        }
    val greenColor = colorResource(R.color.green)
    val barBgColor = colorResource(R.color.black3)

    Surface(
        color = barBgColor,
        shadowElevation = 6.dp,
        modifier = Modifier.fillMaxWidth().testTag("customer_bottom_bar"),
    ) {
        Row(
            modifier =
                Modifier.fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 6.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            bottomMenuItemsList.forEach { bottomMenuItem ->
                val isCart = bottomMenuItem.id == BOTTOM_NAV_CART
                val isHome = bottomMenuItem.id == BOTTOM_NAV_HOME
                val isFavorite = bottomMenuItem.id == BOTTOM_NAV_FAVORITE
                val isOrder = bottomMenuItem.id == BOTTOM_NAV_ORDER
                val isProfile = bottomMenuItem.id == BOTTOM_NAV_PROFILE
                val isSelected = bottomMenuItem.id == selectedItemId
                val interactionSource = remember { MutableInteractionSource() }
                val pressScale =
                    rememberPressScaleState(
                        interactionSource = interactionSource,
                        motionConfig = motionConfig,
                        pressedScale = 0.92f,
                    )
                val selectionProgress =
                    animateFloatAsState(
                        targetValue = if (isSelected) 1f else 0f,
                        animationSpec = motionConfig.springSpec(FoodAppMotionSprings.Selection),
                        label = "bottom_nav_sel_${bottomMenuItem.id}",
                    )
                val pillColor by
                    animateColorAsState(
                        targetValue =
                            if (isSelected) greenColor.copy(alpha = 0.18f) else Color.Transparent,
                        animationSpec =
                            motionConfig.tweenSpec(
                                durationMillis = FoodAppMotionDurations.SELECTION_MS
                            ),
                        label = "bottom_nav_pill_${bottomMenuItem.id}",
                    )

                val tagName =
                    when {
                        isCart -> "home_bottom_cart_tab"
                        isFavorite -> "home_bottom_favorite_tab"
                        isOrder -> "home_bottom_order_tab"
                        isProfile -> "home_bottom_profile_tab"
                        else -> "home_bottom_home_tab"
                    }

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier =
                        Modifier.weight(1f)
                            .heightIn(min = 48.dp)
                            .pressScaleLayer(pressScale)
                            .clip(RoundedCornerShape(14.dp))
                            .background(pillColor)
                            .testTag(tagName)
                            .semantics(mergeDescendants = true) {
                                selected = isSelected
                                if (isCart) {
                                    contentDescription = cartDescription
                                }
                            }
                            .clickable(
                                interactionSource = interactionSource,
                                indication = null,
                                role = Role.Tab,
                                onClick = {
                                    if (isSelected) return@clickable
                                    when {
                                        isHome -> onOpenHome()
                                        isCart -> onOpenCart()
                                        isFavorite -> onOpenFavorites()
                                        isOrder -> onOpenOrders()
                                        isProfile -> onOpenProfile()
                                    }
                                },
                            )
                            .padding(vertical = 6.dp),
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier =
                            Modifier.graphicsLayer {
                                val p = selectionProgress.value
                                val iconScale = 1f + 0.08f * p
                                scaleX = iconScale
                                scaleY = iconScale
                                alpha = 0.78f + 0.22f * p
                            },
                    ) {
                        if (isCart) {
                            CartBadgeBox(totalQuantity = cartBadgeCount) {
                                Icon(
                                    painter = bottomMenuItem.icon,
                                    contentDescription = null,
                                    modifier = Modifier.padding(top = 2.dp).size(22.dp),
                                    tint = Color.Unspecified,
                                )
                            }
                        } else {
                            Icon(
                                painter = bottomMenuItem.icon,
                                contentDescription = bottomMenuItem.label,
                                modifier = Modifier.padding(top = 2.dp).size(20.dp),
                                tint = Color.Unspecified,
                            )
                        }
                    }
                    Box(
                        modifier =
                            Modifier.padding(top = 4.dp)
                                .width(18.dp)
                                .height(3.dp)
                                .graphicsLayer {
                                    val p = selectionProgress.value
                                    scaleX = p.coerceIn(0f, 1f)
                                    alpha = p.coerceIn(0f, 1f)
                                }
                                .clip(CircleShape)
                                .background(greenColor)
                    )
                }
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
            id = BOTTOM_NAV_FAVORITE,
            label = stringResource(R.string.nav_favorite),
            icon = painterResource(id = R.drawable.btn_3),
        ),
        BottomMenuItem(
            id = BOTTOM_NAV_ORDER,
            label = stringResource(R.string.nav_order),
            icon = painterResource(id = R.drawable.btn_4),
        ),
        BottomMenuItem(
            id = BOTTOM_NAV_PROFILE,
            label = stringResource(R.string.nav_profile),
            icon = painterResource(id = R.drawable.btn_5),
        ),
    )
}

const val BOTTOM_NAV_HOME = "home"
const val BOTTOM_NAV_CART = "cart"
const val BOTTOM_NAV_FAVORITE = "favorite"
const val BOTTOM_NAV_ORDER = "order"
const val BOTTOM_NAV_PROFILE = "profile"
