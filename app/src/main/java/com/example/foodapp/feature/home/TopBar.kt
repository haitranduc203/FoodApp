package com.example.foodapp.feature.home

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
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
import com.example.foodapp.core.ui.components.pressScaleLayer
import com.example.foodapp.core.ui.components.rememberPressScaleState
import com.example.foodapp.core.ui.motion.FoodAppMotionConfig
import com.example.foodapp.core.ui.motion.FoodAppMotionDurations
import com.example.foodapp.core.ui.motion.LocalFoodAppMotion
import com.example.foodapp.domain.model.StoreSettings

@Composable
fun TopBar(
    storeSettingsState: StoreSettingsUiState = StoreSettingsUiState.Empty,
    onRetryStoreSettings: () -> Unit = {},
    onOpenProfile: () -> Unit = {},
    unreadNotificationCount: Int = 0,
    onOpenNotifications: () -> Unit = {},
    onOpenSearch: () -> Unit = {},
    motionConfig: FoodAppMotionConfig = LocalFoodAppMotion.current,
) {
    val searchInteraction = remember { MutableInteractionSource() }
    val searchPressScale =
        rememberPressScaleState(
            interactionSource = searchInteraction,
            motionConfig = motionConfig,
            pressedScale = 0.98f,
        )

    Column(
        modifier =
            Modifier.statusBarsPadding()
                .padding(top = 12.dp)
                .padding(horizontal = 16.dp)
                .fillMaxWidth()
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Image(
                painter = painterResource(R.drawable.profile),
                contentDescription = stringResource(R.string.cd_profile),
                modifier =
                    Modifier.size(48.dp)
                        .testTag("home_top_profile_button")
                        .clickable(onClick = onOpenProfile)
                        .padding(1.5.dp),
            )
            val searchDesc = stringResource(R.string.home_search_hint)
            Row(
                modifier =
                    Modifier.weight(1f)
                        .padding(horizontal = 12.dp)
                        .height(48.dp)
                        .pressScaleLayer(searchPressScale)
                        .clip(RoundedCornerShape(25.dp))
                        .background(colorResource(R.color.black3))
                        .semantics(mergeDescendants = true) { contentDescription = searchDesc }
                        .testTag("home_search_bar")
                        .clickable(
                            interactionSource = searchInteraction,
                            indication = null,
                            role = Role.Button,
                            onClick = onOpenSearch,
                        )
                        .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = searchDesc,
                    fontSize = 13.sp,
                    fontStyle = FontStyle.Italic,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White.copy(alpha = 0.8f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                )
                Image(
                    painter = painterResource(R.drawable.search),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
            }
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
                    Modifier.size(48.dp)
                        .testTag("home_notifications_button")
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
                    motionConfig = motionConfig,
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StoreStatusBanner(
    storeSettings: StoreSettings,
    motionConfig: FoodAppMotionConfig,
    modifier: Modifier = Modifier,
) {
    val targetBadgeColor =
        if (storeSettings.isAcceptingOrders) {
            colorResource(R.color.green)
        } else {
            colorResource(R.color.orange)
        }
    val badgeColor by
        animateColorAsState(
            targetValue = targetBadgeColor,
            animationSpec =
                motionConfig.tweenSpec(durationMillis = FoodAppMotionDurations.SELECTION_MS),
            label = "store_status_badge_color",
        )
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
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = storeSettings.storeName,
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(end = 8.dp),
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
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
