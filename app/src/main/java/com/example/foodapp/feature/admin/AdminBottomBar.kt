package com.example.foodapp.feature.admin

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
                val tint =
                    if (isSelected) colorResource(R.color.green)
                    else Color.White.copy(alpha = 0.72f)
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    modifier =
                        Modifier.weight(1f)
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (isSelected) colorResource(R.color.green).copy(alpha = 0.16f)
                                else Color.Transparent
                            )
                            .semantics(mergeDescendants = true) { selected = isSelected }
                            .testTag(tab.testTag)
                            .clickable(
                                role = Role.Tab,
                                onClick = { if (!isSelected) onSelectTab(tab) },
                            )
                            .padding(horizontal = 2.dp, vertical = 6.dp),
                ) {
                    Icon(
                        imageVector = tab.icon,
                        contentDescription = null,
                        tint = tint,
                        modifier = Modifier.size(20.dp),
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
                }
            }
        }
    }
}
