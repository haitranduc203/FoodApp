package com.example.foodapp.feature.home

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.BottomAppBar
import androidx.compose.material.BottomNavigationItem
import androidx.compose.material.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.foodapp.R

@Composable
fun MyBottomBar() {
    val bottomMenuItemsList = prepareBottomMenu()
    val defaultId = bottomMenuItemsList.first().id
    var selectedItemId by rememberSaveable { mutableStateOf(defaultId) }
    BottomAppBar(backgroundColor = colorResource(R.color.black3), elevation = 3.dp) {
        bottomMenuItemsList.forEach { bottomMenuItem ->
            BottomNavigationItem(
                selected = (selectedItemId == bottomMenuItem.id),
                onClick = { selectedItemId = bottomMenuItem.id },
                selectedContentColor = Color.White,
                unselectedContentColor = Color.White.copy(alpha = 0.7f),
                icon = {
                    Icon(
                        painter = bottomMenuItem.icon,
                        contentDescription = bottomMenuItem.label,
                        modifier = Modifier.padding(top = 8.dp).size(20.dp),
                        tint = Color.Unspecified,
                    )
                },
            )
        }
    }
}

data class BottomMenuItem(val id: String, val label: String, val icon: Painter)

@Composable
fun prepareBottomMenu(): List<BottomMenuItem> {
    return listOf(
        BottomMenuItem(
            id = "home",
            label = stringResource(R.string.nav_home),
            icon = painterResource(id = R.drawable.btn_1),
        ),
        BottomMenuItem(
            id = "cart",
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
