package com.example.foodapp.feature.home

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Text
import androidx.compose.material.TextField
import androidx.compose.material.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.foodapp.R
import com.example.foodapp.core.ui.StoreSettingsUiState
import com.example.foodapp.core.ui.VndFormatter
import com.example.foodapp.core.ui.components.CartBadgeBox
import com.example.foodapp.core.ui.components.StoreSettingsErrorBanner
import com.example.foodapp.core.ui.components.StoreSettingsLoadingBanner
import com.example.foodapp.domain.model.StoreSettings

@Composable
fun TopBar(
    storeSettingsState: StoreSettingsUiState = StoreSettingsUiState.Empty,
    onRetryStoreSettings: () -> Unit = {},
    onOpenProfile: () -> Unit = {},
    unreadNotificationCount: Int = 0,
    onOpenNotifications: () -> Unit = {},
) {
    Column(modifier = Modifier.padding(top = 48.dp).padding(horizontal = 16.dp).fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Image(
                painter = painterResource(R.drawable.profile),
                contentDescription = stringResource(R.string.cd_profile),
                modifier =
                    Modifier.size(45.dp)
                        .testTag("home_top_profile_button")
                        .clickable(onClick = onOpenProfile),
            )
            var text by rememberSaveable { mutableStateOf("") }
            TextField(
                value = text,
                onValueChange = { text = it },
                placeholder = {
                    Text(
                        text = stringResource(R.string.home_search_hint),
                        fontSize = 13.sp,
                        fontStyle = FontStyle.Italic,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White.copy(alpha = 0.8f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                trailingIcon = {
                    Image(
                        painter = painterResource(R.drawable.search),
                        contentDescription = stringResource(R.string.cd_search),
                        modifier = Modifier.size(20.dp),
                    )
                },
                singleLine = true,
                shape = RoundedCornerShape(25.dp),
                colors =
                    TextFieldDefaults.outlinedTextFieldColors(
                        backgroundColor = colorResource(R.color.black3),
                        focusedBorderColor = Color.Transparent,
                        unfocusedBorderColor = Color.Transparent,
                        textColor = Color.White,
                        unfocusedLabelColor = Color.Transparent,
                    ),
                modifier =
                    Modifier.weight(1f)
                        .padding(horizontal = 12.dp)
                        .height(50.dp)
                        .background(colorResource(R.color.black3), CircleShape),
            )
            val notifDesc =
                if (unreadNotificationCount > 0) {
                    pluralStringResource(
                        R.plurals.notifications_unread_badge_cd,
                        unreadNotificationCount,
                        unreadNotificationCount,
                    )
                } else {
                    stringResource(R.string.cd_notifications)
                }
            CartBadgeBox(
                totalQuantity = unreadNotificationCount,
                modifier =
                    Modifier.testTag("home_notifications_button")
                        .semantics(mergeDescendants = true) { contentDescription = notifDesc }
                        .clickable(onClick = onOpenNotifications),
            ) {
                Image(painter = painterResource(R.drawable.bell_icon), contentDescription = null)
            }
        }

        when (storeSettingsState) {
            is StoreSettingsUiState.Loading -> {
                StoreSettingsLoadingBanner(modifier = Modifier.padding(top = 12.dp))
            }

            is StoreSettingsUiState.Success -> {
                StoreStatusBanner(
                    storeSettings = storeSettingsState.settings,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }

            is StoreSettingsUiState.Empty -> Unit

            is StoreSettingsUiState.Error -> {
                StoreSettingsErrorBanner(
                    messageResId = storeSettingsState.messageResId,
                    lastKnownAcceptingOrders = storeSettingsState.lastKnownAcceptingOrders,
                    onRetry = onRetryStoreSettings,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
        }
    }
}

@Composable
private fun StoreStatusBanner(storeSettings: StoreSettings, modifier: Modifier = Modifier) {
    val badgeColor =
        if (storeSettings.isAcceptingOrders) {
            colorResource(R.color.green)
        } else {
            colorResource(R.color.orange)
        }
    val statusText =
        if (storeSettings.isAcceptingOrders) {
            stringResource(
                R.string.home_store_accepting_orders,
                storeSettings.openingTime,
                storeSettings.closingTime,
            )
        } else {
            stringResource(R.string.home_store_paused)
        }
    val statusTextColor = if (storeSettings.isAcceptingOrders) Color.White else Color.Black

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .background(colorResource(R.color.black3), RoundedCornerShape(12.dp))
                .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = storeSettings.storeName,
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(end = 8.dp),
            )
            Text(
                text = statusText,
                color = statusTextColor,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                modifier =
                    Modifier.background(badgeColor, RoundedCornerShape(50.dp))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }
        Text(
            text =
                stringResource(
                    R.string.home_store_shipping_info,
                    VndFormatter.format(storeSettings.shippingFeeVnd),
                    VndFormatter.format(storeSettings.freeShippingThresholdVnd),
                ),
            color = Color.White.copy(alpha = 0.78f),
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
