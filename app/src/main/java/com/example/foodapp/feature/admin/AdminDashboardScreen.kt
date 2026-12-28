package com.example.foodapp.feature.admin

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.foodapp.R
import com.example.foodapp.core.ui.VndFormatter
import com.example.foodapp.core.ui.components.EmptyStateView
import com.example.foodapp.core.ui.components.ErrorStateView
import com.example.foodapp.core.ui.components.FoodAppBanner
import com.example.foodapp.core.ui.components.FoodAppPrimaryButton
import com.example.foodapp.core.ui.components.FoodAppScreenHeader
import com.example.foodapp.core.ui.components.LoadingStateView
import com.example.foodapp.domain.model.OrderStatus
import com.example.foodapp.domain.model.UserSessionState

@Composable
fun AdminDashboardRoute(
    adminSession: UserSessionState.Admin,
    isActionInProgress: Boolean,
    unreadNotificationCount: Int = 0,
    onOpenOrders: () -> Unit = {},
    onOpenMenu: () -> Unit = {},
    onOpenAnalytics: () -> Unit = {},
    onOpenStoreSettings: () -> Unit = {},
    onOpenNotifications: () -> Unit = {},
    onOpenChangePassword: () -> Unit,
    onSignOut: () -> Unit,
    onSelectAdminTab: ((AdminNavTab) -> Unit)? = null,
    viewModel: AdminDashboardViewModel = hiltViewModel(),
) {
    val dashboardState by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(viewModel, adminSession.user.uid) { viewModel.onDashboardEntered() }

    AdminDashboardScreen(
        adminSession = adminSession,
        isActionInProgress = isActionInProgress,
        unreadNotificationCount = unreadNotificationCount,
        dashboardState = dashboardState,
        onRetryDashboard = viewModel::retry,
        onSyncBestSelling = viewModel::triggerManualBestSellingSync,
        onOpenOrders = onOpenOrders,
        onOpenMenu = onOpenMenu,
        onOpenAnalytics = onOpenAnalytics,
        onOpenStoreSettings = onOpenStoreSettings,
        onOpenNotifications = onOpenNotifications,
        onOpenChangePassword = onOpenChangePassword,
        onSignOut = onSignOut,
        onSelectAdminTab = onSelectAdminTab,
    )
}

@Composable
fun AdminDashboardScreen(
    adminSession: UserSessionState.Admin,
    isActionInProgress: Boolean,
    unreadNotificationCount: Int = 0,
    dashboardState: AdminDashboardUiState? = null,
    onRetryDashboard: () -> Unit = {},
    onSyncBestSelling: () -> Unit = {},
    onOpenOrders: () -> Unit = {},
    onOpenMenu: () -> Unit = {},
    onOpenAnalytics: () -> Unit = {},
    onOpenStoreSettings: () -> Unit = {},
    onOpenNotifications: () -> Unit = {},
    onOpenChangePassword: () -> Unit,
    onSignOut: () -> Unit,
    onSelectAdminTab: ((AdminNavTab) -> Unit)? = null,
) {
    var showSignOutDialog by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        containerColor = colorResource(R.color.black2),
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal),
        topBar = { FoodAppScreenHeader(title = stringResource(R.string.admin_title)) },
        bottomBar = {
            if (onSelectAdminTab != null) {
                AdminBottomBar(selectedTab = AdminNavTab.DASHBOARD, onSelectTab = onSelectAdminTab)
            }
        },
    ) { paddingValues ->
        LazyColumn(
            modifier =
                Modifier.fillMaxSize()
                    .background(colorResource(R.color.black2))
                    .padding(paddingValues)
                    .testTag("admin_dashboard_root"),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item(key = "identity_card", contentType = "identity") {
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
            }

            when (dashboardState) {
                null -> {
                    item(key = "entry_notice", contentType = "banner") {
                        FoodAppBanner(
                            message = stringResource(R.string.admin_entry_notice),
                            isError = false,
                        )
                    }
                }

                AdminDashboardUiState.Loading -> {
                    item(key = "dashboard_loading", contentType = "loading") {
                        LoadingStateView(
                            modifier =
                                Modifier.fillMaxWidth()
                                    .height(160.dp)
                                    .testTag("admin_dashboard_loading")
                        )
                    }
                }

                AdminDashboardUiState.Unauthorized -> {
                    item(key = "dashboard_unauthorized", contentType = "error") {
                        ErrorStateView(
                            message = stringResource(R.string.order_detail_permission_error),
                            onRetry = onRetryDashboard,
                            modifier =
                                Modifier.fillMaxWidth().testTag("admin_dashboard_unauthorized"),
                        )
                    }
                }

                is AdminDashboardUiState.Error -> {
                    item(key = "dashboard_error", contentType = "error") {
                        ErrorStateView(
                            message = stringResource(dashboardState.messageResId),
                            onRetry = onRetryDashboard,
                            modifier = Modifier.fillMaxWidth().testTag("admin_dashboard_error"),
                        )
                    }
                }

                is AdminDashboardUiState.Content -> {
                    val snapshot = dashboardState.snapshot
                    if (!dashboardState.isOnline) {
                        item(key = "dashboard_offline", contentType = "banner") {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                FoodAppBanner(
                                    message =
                                        stringResource(R.string.admin_dashboard_offline_banner),
                                    isError = true,
                                    modifier = Modifier.testTag("admin_dashboard_offline_banner"),
                                )
                                OutlinedButton(
                                    onClick = onRetryDashboard,
                                    shape = RoundedCornerShape(10.dp),
                                    colors =
                                        ButtonDefaults.outlinedButtonColors(
                                            contentColor = colorResource(R.color.orange)
                                        ),
                                    modifier = Modifier.testTag("admin_dashboard_retry_button"),
                                ) {
                                    Text(text = stringResource(R.string.action_retry))
                                }
                            }
                        }
                    }

                    item(key = "kpi_header", contentType = "section_header") {
                        Text(
                            text = stringResource(R.string.admin_dashboard_kpi_section_title),
                            color = Color.White,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }

                    item(key = "kpi_grid", contentType = "kpi_grid") {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                DashboardKpiCard(
                                    title =
                                        stringResource(R.string.admin_dashboard_kpi_today_revenue),
                                    value = VndFormatter.format(snapshot.todayRevenueVnd),
                                    subtitle =
                                        stringResource(
                                            R.string.admin_analytics_paid_orders_count,
                                            snapshot.todayCompletedPaidOrders,
                                        ),
                                    accentColor = colorResource(R.color.green),
                                    onClick = onOpenAnalytics,
                                    testTag = "admin_kpi_today_revenue",
                                    modifier = Modifier.weight(1f),
                                )
                                DashboardKpiCard(
                                    title =
                                        stringResource(R.string.admin_dashboard_kpi_today_orders),
                                    value = "${snapshot.todayTotalOrders}",
                                    subtitle =
                                        stringResource(
                                            R.string.admin_status_total_badge,
                                            snapshot.totalOrdersAllTime,
                                        ),
                                    accentColor = Color.White,
                                    onClick = onOpenOrders,
                                    testTag = "admin_kpi_today_orders",
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                val pendingCount = snapshot.statusCounts[OrderStatus.PENDING] ?: 0
                                DashboardKpiCard(
                                    title =
                                        stringResource(R.string.admin_dashboard_kpi_pending_orders),
                                    value = "$pendingCount",
                                    subtitle = stringResource(R.string.admin_module_open),
                                    accentColor = colorResource(R.color.orange),
                                    onClick = onOpenOrders,
                                    testTag = "admin_kpi_pending_orders",
                                    modifier = Modifier.weight(1f),
                                )
                                DashboardKpiCard(
                                    title =
                                        stringResource(R.string.admin_dashboard_kpi_out_of_stock),
                                    value = "${snapshot.outOfStockFoodCount}",
                                    subtitle = stringResource(R.string.admin_nav_menu),
                                    accentColor =
                                        if (snapshot.outOfStockFoodCount > 0) Color(0xFFFF7043)
                                        else colorResource(R.color.green),
                                    onClick = onOpenMenu,
                                    testTag = "admin_kpi_out_of_stock",
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }

                    item(key = "status_breakdown", contentType = "status_breakdown") {
                        OrderStatusBreakdownCard(
                            title = stringResource(R.string.admin_dashboard_status_section_title),
                            statusCounts = snapshot.statusCounts,
                            totalOrders = snapshot.totalOrdersAllTime,
                            testTagPrefix = "dashboard_status",
                        )
                    }

                    item(key = "top5_header", contentType = "section_header") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.admin_dashboard_top5_title),
                                color = Color.White,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = onOpenAnalytics,
                                modifier = Modifier.testTag("admin_dashboard_open_analytics_link"),
                            ) {
                                Text(
                                    text = stringResource(R.string.admin_dashboard_view_analytics),
                                    color = colorResource(R.color.green),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }

                    if (snapshot.top5BestSelling.isEmpty()) {
                        item(key = "top5_empty", contentType = "empty_state") {
                            Surface(
                                color = colorResource(R.color.black3),
                                shape = RoundedCornerShape(14.dp),
                                modifier =
                                    Modifier.fillMaxWidth().testTag("admin_dashboard_top5_empty"),
                            ) {
                                EmptyStateView(
                                    message = stringResource(R.string.admin_dashboard_top5_empty),
                                    modifier =
                                        Modifier.fillMaxWidth()
                                            .padding(vertical = 20.dp, horizontal = 14.dp),
                                )
                            }
                        }
                    } else {
                        items(
                            items = snapshot.top5BestSelling,
                            key = { "dashboard_top5_${it.foodId}" },
                            contentType = { "top5_row" },
                        ) { item ->
                            RankedBestSellingFoodRow(
                                item = item,
                                showRevenueContribution = false,
                                testTagPrefix = "dashboard_top5",
                            )
                        }
                    }

                    item(key = "best_selling_sync", contentType = "sync_status") {
                        BestSellingSyncStatusCard(
                            syncState = dashboardState.syncState,
                            isOnline = dashboardState.isOnline,
                            onSyncNow = onSyncBestSelling,
                            testTagPrefix = "admin_dashboard",
                        )
                    }
                }
            }

            item(key = "quick_actions_header", contentType = "section_header") {
                Text(
                    text = stringResource(R.string.admin_dashboard_quick_actions_title),
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                )
            }

            item(key = "action_orders", contentType = "action_card") {
                AdminActionCard(
                    title = stringResource(R.string.admin_module_orders),
                    badgeText = stringResource(R.string.admin_module_open),
                    badgeColor = colorResource(R.color.green),
                    onClick = onOpenOrders,
                    modifier = Modifier.testTag("admin_module_orders_card"),
                )
            }

            item(key = "action_notifications", contentType = "action_card") {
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
            }

            item(key = "action_menu", contentType = "action_card") {
                AdminActionCard(
                    title = stringResource(R.string.admin_module_menu),
                    badgeText = stringResource(R.string.admin_module_open),
                    badgeColor = colorResource(R.color.green),
                    onClick = onOpenMenu,
                    modifier = Modifier.testTag("admin_module_menu_card"),
                )
            }

            item(key = "action_stats", contentType = "action_card") {
                AdminActionCard(
                    title = stringResource(R.string.admin_module_stats),
                    badgeText = stringResource(R.string.admin_module_open),
                    badgeColor = colorResource(R.color.green),
                    onClick = onOpenAnalytics,
                    modifier = Modifier.testTag("admin_module_stats_card"),
                )
            }

            item(key = "action_settings", contentType = "action_card") {
                AdminActionCard(
                    title = stringResource(R.string.admin_module_settings),
                    badgeText = stringResource(R.string.admin_module_open),
                    badgeColor = colorResource(R.color.green),
                    onClick = onOpenStoreSettings,
                    modifier = Modifier.testTag("admin_module_settings_card"),
                )
            }

            item(key = "btn_change_password", contentType = "button") {
                FoodAppPrimaryButton(
                    text = stringResource(R.string.profile_menu_change_password),
                    onClick = onOpenChangePassword,
                    enabled = !isActionInProgress,
                    containerColor = colorResource(R.color.black3),
                    contentColor = colorResource(R.color.green),
                    modifier = Modifier.testTag("admin_change_password_button"),
                )
            }

            item(key = "btn_sign_out", contentType = "button") {
                FoodAppPrimaryButton(
                    text = stringResource(R.string.auth_action_sign_out),
                    onClick = { showSignOutDialog = true },
                    isLoading = isActionInProgress,
                    containerColor = colorResource(R.color.orange),
                    contentColor = Color.Black,
                    modifier = Modifier.testTag("admin_sign_out_button"),
                )
            }

            item(key = "bottom_spacer", contentType = "spacer") {
                Spacer(modifier = Modifier.height(8.dp))
            }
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
private fun DashboardKpiCard(
    title: String,
    value: String,
    subtitle: String,
    accentColor: Color,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = colorResource(R.color.black3),
        shape = RoundedCornerShape(14.dp),
        modifier = modifier.fillMaxWidth().testTag(testTag).clickable(onClick = onClick),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = title,
                color = Color.White.copy(alpha = 0.72f),
                fontSize = 12.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = value,
                color = accentColor,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("${testTag}_value"),
            )
            Text(
                text = subtitle,
                color = Color.White.copy(alpha = 0.62f),
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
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
