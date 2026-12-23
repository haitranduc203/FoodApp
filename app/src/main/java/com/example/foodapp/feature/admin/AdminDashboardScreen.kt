package com.example.foodapp.feature.admin

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.foodapp.R
import com.example.foodapp.core.ui.components.FoodAppBanner
import com.example.foodapp.core.ui.components.FoodAppPrimaryButton
import com.example.foodapp.core.ui.components.FoodAppScreenHeader
import com.example.foodapp.domain.model.UserSessionState

@Composable
fun AdminDashboardScreen(
    adminSession: UserSessionState.Admin,
    isActionInProgress: Boolean,
    unreadNotificationCount: Int = 0,
    onOpenOrders: () -> Unit = {},
    onOpenMenu: () -> Unit = {},
    onOpenStoreSettings: () -> Unit = {},
    onOpenNotifications: () -> Unit = {},
    onOpenChangePassword: () -> Unit,
    onSignOut: () -> Unit,
) {
    var showSignOutDialog by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        containerColor = colorResource(R.color.black2),
        topBar = { FoodAppScreenHeader(title = stringResource(R.string.admin_title)) },
    ) { paddingValues ->
        Column(
            modifier =
                Modifier.fillMaxSize()
                    .background(colorResource(R.color.black2))
                    .padding(paddingValues)
                    .navigationBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 16.dp)
                    .testTag("admin_dashboard_root"),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Surface(
                color = colorResource(R.color.black3),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth().testTag("admin_identity_card"),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.admin_welcome),
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = adminSession.user.email,
                        color = Color.White.copy(alpha = 0.8f),
                        fontSize = 14.sp,
                    )
                    Text(
                        text = stringResource(R.string.admin_role_verified_badge),
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier =
                            Modifier.background(
                                    colorResource(R.color.green),
                                    RoundedCornerShape(50.dp),
                                )
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }

            FoodAppBanner(message = stringResource(R.string.admin_entry_notice), isError = false)

            AdminActionCard(
                title = stringResource(R.string.admin_module_orders),
                badgeText = stringResource(R.string.admin_module_open),
                badgeColor = colorResource(R.color.green),
                onClick = onOpenOrders,
                modifier = Modifier.testTag("admin_module_orders_card"),
            )
            AdminActionCard(
                title = stringResource(R.string.admin_notifications_button),
                badgeText =
                    if (unreadNotificationCount > 0) {
                        "$unreadNotificationCount"
                    } else {
                        stringResource(R.string.admin_module_open)
                    },
                badgeColor =
                    if (unreadNotificationCount > 0) {
                        colorResource(R.color.orange)
                    } else {
                        colorResource(R.color.black2)
                    },
                onClick = onOpenNotifications,
                modifier = Modifier.testTag("admin_module_notifications_card"),
            )
            AdminActionCard(
                title = stringResource(R.string.admin_module_menu),
                badgeText = stringResource(R.string.admin_module_open),
                badgeColor = colorResource(R.color.green),
                onClick = onOpenMenu,
                modifier = Modifier.testTag("admin_module_menu_card"),
            )
            AdminActionCard(
                title = stringResource(R.string.admin_module_settings),
                badgeText = stringResource(R.string.admin_module_open),
                badgeColor = colorResource(R.color.green),
                onClick = onOpenStoreSettings,
                modifier = Modifier.testTag("admin_module_settings_card"),
            )
            AdminPlaceholderCard(title = stringResource(R.string.admin_module_stats))

            FoodAppPrimaryButton(
                text = stringResource(R.string.profile_menu_change_password),
                onClick = onOpenChangePassword,
                enabled = !isActionInProgress,
                containerColor = colorResource(R.color.black3),
                contentColor = colorResource(R.color.green),
                modifier = Modifier.testTag("admin_change_password_button"),
            )

            FoodAppPrimaryButton(
                text = stringResource(R.string.auth_action_sign_out),
                onClick = { showSignOutDialog = true },
                isLoading = isActionInProgress,
                containerColor = colorResource(R.color.orange),
                contentColor = Color.Black,
                modifier = Modifier.testTag("admin_sign_out_button"),
            )
        }
    }

    if (showSignOutDialog) {
        AlertDialog(
            onDismissRequest = { showSignOutDialog = false },
            containerColor = colorResource(R.color.black3),
            titleContentColor = Color.White,
            textContentColor = Color.White,
            title = {
                Text(
                    text = stringResource(R.string.profile_sign_out_title),
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.profile_sign_out_message),
                    color = Color.White.copy(alpha = 0.85f),
                    fontSize = 14.sp,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showSignOutDialog = false
                        onSignOut()
                    },
                    colors =
                        ButtonDefaults.buttonColors(
                            containerColor = colorResource(R.color.orange),
                            contentColor = Color.Black,
                        ),
                    modifier = Modifier.testTag("admin_confirm_sign_out_button"),
                ) {
                    Text(
                        text = stringResource(R.string.auth_action_sign_out),
                        fontWeight = FontWeight.Bold,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showSignOutDialog = false }) {
                    Text(text = stringResource(R.string.cart_dialog_cancel), color = Color.White)
                }
            },
        )
    }
}

@Composable
private fun AdminActionCard(
    title: String,
    badgeText: String,
    badgeColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = colorResource(R.color.black3),
        shape = RoundedCornerShape(14.dp),
        modifier = modifier.fillMaxWidth().clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = title,
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f).padding(end = 8.dp),
            )
            Text(
                text = badgeText,
                color = Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier =
                    Modifier.background(badgeColor, RoundedCornerShape(50.dp))
                        .padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun AdminPlaceholderCard(title: String) {
    Surface(
        color = colorResource(R.color.black3),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = title,
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f).padding(end = 8.dp),
            )
            Text(
                text = stringResource(R.string.admin_module_upcoming),
                color = Color.White.copy(alpha = 0.65f),
                fontSize = 12.sp,
            )
        }
    }
}
