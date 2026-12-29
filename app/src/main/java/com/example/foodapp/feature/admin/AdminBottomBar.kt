package com.example.foodapp.feature.admin

import androidx.annotation.StringRes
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.foodapp.R
import com.example.foodapp.core.ui.components.pressScaleLayer
import com.example.foodapp.core.ui.components.rememberPressScaleState
import com.example.foodapp.core.ui.motion.FoodAppMotionDurations
import com.example.foodapp.core.ui.motion.FoodAppMotionSprings
import com.example.foodapp.core.ui.motion.LocalFoodAppMotion

enum class AdminNavTab(
    @param:StringRes val labelResId: Int,
    val testTag: String,
    val icon: ImageVector,
) {
    DASHBOARD(
        labelResId = R.string.admin_nav_dashboard,
        testTag = "admin_bottom_tab_dashboard",
        icon = Icons.Filled.Home,
    ),
    ORDERS(
        labelResId = R.string.admin_nav_orders,
        testTag = "admin_bottom_tab_orders",
        icon = Icons.Filled.ShoppingCart,
    ),
    MENU(
        labelResId = R.string.admin_nav_menu,
        testTag = "admin_bottom_tab_menu",
        icon = Icons.Filled.Menu,
    ),
    ANALYTICS(
        labelResId = R.string.admin_nav_analytics,
        testTag = "admin_bottom_tab_analytics",
        icon = Icons.Filled.Info,
    ),
    SETTINGS(
        labelResId = R.string.admin_nav_settings,
        testTag = "admin_bottom_tab_settings",
        icon = Icons.Filled.Settings,
    ),
}

@Composable
fun AdminBottomBar(
    selectedTab: AdminNavTab,
    onSelectTab: (AdminNavTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val motionConfig = LocalFoodAppMotion.current
    val greenColor = colorResource(R.color.green)
    Surface(
        color = colorResource(R.color.black3),
        shadowElevation = 6.dp,
        modifier = modifier.fillMaxWidth().testTag("admin_bottom_bar"),
    ) {
        Row(
            modifier =
                Modifier.fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 4.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (tab in AdminNavTab.entries) {
                val isSelected = tab == selectedTab
                val label = stringResource(tab.labelResId)
                val interactionSource = remember { MutableInteractionSource() }
                val pressScale =
                    rememberPressScaleState(
                        interactionSource = interactionSource,
                        motionConfig = motionConfig,
                        pressedScale = 0.94f,
                    )
                val selectionProgress =
                    animateFloatAsState(
                        targetValue = if (isSelected) 1f else 0f,
                        animationSpec = motionConfig.springSpec(FoodAppMotionSprings.Selection),
                        label = "admin_tab_sel_${tab.name}",
                    )
                val tint by
                    animateColorAsState(
                        targetValue =
                            if (isSelected) greenColor else Color.White.copy(alpha = 0.74f),
                        animationSpec =
                            motionConfig.tweenSpec(
                                durationMillis = FoodAppMotionDurations.SELECTION_MS
                            ),
                        label = "admin_tab_tint_${tab.name}",
                    )
                val pillBg by
                    animateColorAsState(
                        targetValue =
                            if (isSelected) greenColor.copy(alpha = 0.16f) else Color.Transparent,
                        animationSpec =
                            motionConfig.tweenSpec(
                                durationMillis = FoodAppMotionDurations.SELECTION_MS
                            ),
                        label = "admin_tab_pill_${tab.name}",
                    )
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    modifier =
                        Modifier.weight(1f)
                            .heightIn(min = 48.dp)
                            .pressScaleLayer(pressScale)
                            .clip(RoundedCornerShape(10.dp))
                            .background(pillBg)
                            .semantics(mergeDescendants = true) { selected = isSelected }
                            .testTag(tab.testTag)
                            .clickable(
                                interactionSource = interactionSource,
                                indication = null,
                                role = Role.Tab,
                                onClick = { if (!isSelected) onSelectTab(tab) },
                            )
                            .padding(horizontal = 2.dp, vertical = 5.dp),
                ) {
                    Icon(
                        imageVector = tab.icon,
                        contentDescription = null,
                        tint = tint,
                        modifier =
                            Modifier.size(20.dp).graphicsLayer {
                                val s = 1f + 0.08f * selectionProgress.value
                                scaleX = s
                                scaleY = s
                            },
                    )
                    Text(
                        text = label,
                        color = tint,
                        fontSize = 11.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Box(
                        modifier =
                            Modifier.width(14.dp)
                                .height(2.dp)
                                .graphicsLayer {
                                    val p = selectionProgress.value.coerceIn(0f, 1f)
                                    scaleX = p
                                    alpha = p
                                }
                                .clip(CircleShape)
                                .background(greenColor)
                    )
                }
            }
        }
    }
}
