package com.example.foodapp.feature.admin

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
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
import com.example.foodapp.core.ui.components.FoodAppScreenHeader
import com.example.foodapp.core.ui.components.FoodAsyncImage
import com.example.foodapp.core.ui.components.LoadingStateView
import com.example.foodapp.domain.model.AdminAnalyticsSnapshot
import com.example.foodapp.domain.model.AnalyticsTimeRange
import com.example.foodapp.domain.model.DailyRevenuePoint
import com.example.foodapp.domain.model.OrderStatus
import com.example.foodapp.domain.model.RankedBestSellingFood
import com.example.foodapp.domain.usecase.BestSellingSyncUiState
import com.example.foodapp.feature.order.formatVietnamTimestamp
import com.example.foodapp.feature.order.orderStatusBadgeColors
import com.example.foodapp.feature.order.orderStatusLabelRes
import java.util.Locale

@Composable
fun AdminAnalyticsRoute(
    onBackClick: () -> Unit,
    onSelectAdminTab: ((AdminNavTab) -> Unit)? = null,
    viewModel: AdminAnalyticsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(viewModel) { viewModel.onAnalyticsEntered() }

    AdminAnalyticsScreen(
        uiState = uiState,
        onBackClick = onBackClick,
        onSelectRange = viewModel::selectRange,
        onSelectChartDay = viewModel::selectChartDay,
        onRetry = viewModel::retry,
        onSyncBestSelling = viewModel::triggerManualBestSellingSync,
        onSelectAdminTab = onSelectAdminTab,
    )
}

@Composable
fun AdminAnalyticsScreen(
    uiState: AdminAnalyticsUiState,
    onBackClick: () -> Unit,
    onSelectRange: (AnalyticsTimeRange) -> Unit,
    onSelectChartDay: (Int) -> Unit,
    onRetry: () -> Unit,
    onSyncBestSelling: () -> Unit,
    onSelectAdminTab: ((AdminNavTab) -> Unit)? = null,
) {
    Scaffold(
        containerColor = colorResource(R.color.black2),
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal),
        topBar = {
            FoodAppScreenHeader(
                title = stringResource(R.string.admin_analytics_title),
                onBackClick = onBackClick,
            )
        },
        bottomBar = {
            if (onSelectAdminTab != null) {
                AdminBottomBar(selectedTab = AdminNavTab.ANALYTICS, onSelectTab = onSelectAdminTab)
            }
        },
    ) { innerPadding ->
        when (uiState) {
            AdminAnalyticsUiState.Loading -> {
                LoadingStateView(
                    modifier =
                        Modifier.fillMaxSize()
                            .padding(innerPadding)
                            .testTag("admin_analytics_loading")
                )
            }

            AdminAnalyticsUiState.Unauthorized -> {
                ErrorStateView(
                    message = stringResource(R.string.order_detail_permission_error),
                    onRetry = onRetry,
                    modifier =
                        Modifier.fillMaxSize()
                            .padding(innerPadding)
                            .testTag("admin_analytics_unauthorized"),
                )
            }

            is AdminAnalyticsUiState.Error -> {
                ErrorStateView(
                    message = stringResource(uiState.messageResId),
                    onRetry = onRetry,
                    modifier =
                        Modifier.fillMaxSize()
                            .padding(innerPadding)
                            .testTag("admin_analytics_error"),
                )
            }

            is AdminAnalyticsUiState.Content -> {
                AdminAnalyticsContent(
                    content = uiState,
                    onSelectRange = onSelectRange,
                    onSelectChartDay = onSelectChartDay,
                    onRetry = onRetry,
                    onSyncBestSelling = onSyncBestSelling,
                    modifier = Modifier.fillMaxSize().padding(innerPadding),
                )
            }
        }
    }
}

@Composable
private fun AdminAnalyticsContent(
    content: AdminAnalyticsUiState.Content,
    onSelectRange: (AnalyticsTimeRange) -> Unit,
    onSelectChartDay: (Int) -> Unit,
    onRetry: () -> Unit,
    onSyncBestSelling: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val snapshot = content.snapshot
    val chipColors =
        FilterChipDefaults.filterChipColors(
            containerColor = colorResource(R.color.black3),
            labelColor = Color.White,
            selectedContainerColor = colorResource(R.color.green),
            selectedLabelColor = Color.White,
        )

    LazyColumn(
        modifier =
            modifier.background(colorResource(R.color.black2)).testTag("admin_analytics_list"),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (!content.isOnline) {
            item(key = "offline_banner", contentType = "banner") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FoodAppBanner(
                        message = stringResource(R.string.admin_analytics_offline_banner),
                        isError = true,
                        modifier = Modifier.testTag("admin_analytics_offline_banner"),
                    )
                    OutlinedButton(
                        onClick = onRetry,
                        shape = RoundedCornerShape(10.dp),
                        colors =
                            ButtonDefaults.outlinedButtonColors(
                                contentColor = colorResource(R.color.orange)
                            ),
                        modifier = Modifier.testTag("admin_analytics_offline_retry_button"),
                    ) {
                        Text(text = stringResource(R.string.action_retry))
                    }
                }
            }
        }

        item(key = "revenue_summary_header", contentType = "section_header") {
            Text(
                text = stringResource(R.string.admin_analytics_revenue_overview_title),
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
            )
        }

        item(key = "revenue_summary_cards", contentType = "revenue_summary") {
            RevenueSummaryPeriodsCard(snapshot = snapshot)
        }

        item(key = "chart_7_days", contentType = "chart") {
            SevenDayRevenueChartCard(
                days = snapshot.last7DaysRevenue,
                selectedDayIndex = content.selectedDayIndex,
                onSelectDay = onSelectChartDay,
            )
        }

        item(key = "best_selling_sync_card", contentType = "sync_status") {
            BestSellingSyncStatusCard(
                syncState = content.syncState,
                isOnline = content.isOnline,
                onSyncNow = onSyncBestSelling,
                testTagPrefix = "admin_analytics",
            )
        }

        item(key = "filter_section", contentType = "filter_row") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.admin_analytics_filter_title),
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = stringResource(R.string.admin_analytics_filter_public_stats_note),
                    color = Color.White.copy(alpha = 0.72f),
                    fontSize = 12.sp,
                    modifier = Modifier.testTag("admin_analytics_filter_note"),
                )
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth().testTag("admin_analytics_range_row"),
                ) {
                    items(
                        items = AnalyticsTimeRange.entries,
                        key = { it.name },
                        contentType = { "range_chip" },
                    ) { range ->
                        FilterChip(
                            selected = snapshot.selectedRange == range,
                            onClick = { onSelectRange(range) },
                            label = {
                                Text(
                                    text = stringResource(analyticsRangeLabelRes(range)),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            colors = chipColors,
                            modifier = Modifier.testTag("analytics_range_${range.name}"),
                        )
                    }
                }
            }
        }

        item(key = "period_kpis", contentType = "period_kpis") {
            AnalyticsPeriodMetricsCard(snapshot = snapshot)
        }

        item(key = "status_breakdown", contentType = "status_breakdown") {
            OrderStatusBreakdownCard(
                title = stringResource(R.string.admin_analytics_status_breakdown_title),
                statusCounts = snapshot.rangeStatusCounts,
                totalOrders = snapshot.rangeTotalOperationalOrders,
                testTagPrefix = "analytics_status",
            )
        }

        item(key = "best_selling_header", contentType = "section_header") {
            Text(
                text = stringResource(R.string.admin_analytics_best_selling_title),
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
            )
        }

        if (snapshot.rangeBestSellingFoods.isEmpty()) {
            item(key = "best_selling_empty", contentType = "empty_state") {
                Surface(
                    color = colorResource(R.color.black3),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().testTag("admin_analytics_best_selling_empty"),
                ) {
                    EmptyStateView(
                        message = stringResource(R.string.admin_analytics_best_selling_empty),
                        modifier =
                            Modifier.fillMaxWidth().padding(vertical = 24.dp, horizontal = 16.dp),
                    )
                }
            }
        } else {
            items(
                items = snapshot.rangeBestSellingFoods,
                key = { "analytics_best_${it.foodId}" },
                contentType = { "best_selling_row" },
            ) { item ->
                RankedBestSellingFoodRow(
                    item = item,
                    showRevenueContribution = true,
                    testTagPrefix = "analytics_best_food",
                )
            }
        }

        item(key = "bottom_spacer", contentType = "spacer") {
            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

@Composable
private fun RevenueSummaryPeriodsCard(snapshot: AdminAnalyticsSnapshot) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        RevenuePeriodRowCard(
            label = stringResource(R.string.admin_analytics_period_today),
            revenueVnd = snapshot.todayRevenueVnd,
            completedOrders = snapshot.todayCompletedPaidOrders,
            accentColor = colorResource(R.color.green),
            testTag = "analytics_revenue_today",
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            RevenuePeriodRowCard(
                label = stringResource(R.string.admin_analytics_period_week),
                revenueVnd = snapshot.weekRevenueVnd,
                completedOrders = snapshot.weekCompletedPaidOrders,
                accentColor = colorResource(R.color.orange),
                testTag = "analytics_revenue_week",
                modifier = Modifier.weight(1f),
            )
            RevenuePeriodRowCard(
                label = stringResource(R.string.admin_analytics_period_month),
                revenueVnd = snapshot.monthRevenueVnd,
                completedOrders = snapshot.monthCompletedPaidOrders,
                accentColor = Color(0xFF4FC3F7),
                testTag = "analytics_revenue_month",
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun RevenuePeriodRowCard(
    label: String,
    revenueVnd: Long,
    completedOrders: Int,
    accentColor: Color,
    testTag: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = colorResource(R.color.black3),
        shape = RoundedCornerShape(14.dp),
        modifier = modifier.fillMaxWidth().testTag(testTag),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = label,
                color = Color.White.copy(alpha = 0.75f),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = VndFormatter.format(revenueVnd),
                color = accentColor,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("${testTag}_value"),
            )
            Text(
                text = stringResource(R.string.admin_analytics_paid_orders_count, completedOrders),
                color = Color.White.copy(alpha = 0.65f),
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun SevenDayRevenueChartCard(
    days: List<DailyRevenuePoint>,
    selectedDayIndex: Int,
    onSelectDay: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val safeSelectedIdx = selectedDayIndex.coerceIn(0, (days.size - 1).coerceAtLeast(0))
    val selectedDay = days.getOrNull(safeSelectedIdx)
    val maxRevenue = days.maxOfOrNull { it.revenueVnd } ?: 0L
    val barHighlight = colorResource(R.color.green)
    val barDefault = colorResource(R.color.orange)
    val barZero = Color.White.copy(alpha = 0.16f)
    val gridColor = Color.White.copy(alpha = 0.12f)

    Surface(
        color = colorResource(R.color.black3),
        shape = RoundedCornerShape(16.dp),
        modifier = modifier.fillMaxWidth().testTag("admin_analytics_7day_chart"),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.admin_analytics_chart_7days_title),
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                if (selectedDay != null) {
                    Text(
                        text =
                            stringResource(
                                R.string.admin_analytics_chart_selected_day_summary,
                                selectedDay.labelDdMm,
                                VndFormatter.format(selectedDay.revenueVnd),
                            ),
                        color = barHighlight,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.testTag("analytics_chart_selected_summary"),
                    )
                }
            }

            if (selectedDay != null) {
                Text(
                    text =
                        stringResource(
                            R.string.admin_analytics_chart_selected_orders,
                            selectedDay.labelDdMm,
                            selectedDay.completedOrderCount,
                        ),
                    color = Color.White.copy(alpha = 0.72f),
                    fontSize = 12.sp,
                )
            }

            if (days.isEmpty()) {
                EmptyStateView(
                    message = stringResource(R.string.admin_analytics_no_revenue_7days),
                    modifier = Modifier.fillMaxWidth().height(120.dp),
                )
            } else {
                Row(
                    modifier =
                        Modifier.fillMaxWidth().height(172.dp).drawWithCache {
                            val dash = PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f)
                            onDrawBehind {
                                val chartBottom = size.height - 28.dp.toPx()
                                val chartTop = 18.dp.toPx()
                                val chartHeight = (chartBottom - chartTop).coerceAtLeast(1f)
                                for (step in 0..2) {
                                    val y = chartTop + (chartHeight * step / 2f)
                                    drawLine(
                                        color = gridColor,
                                        start = Offset(0f, y),
                                        end = Offset(size.width, y),
                                        strokeWidth = 1.dp.toPx(),
                                        pathEffect = if (step < 2) dash else null,
                                    )
                                }
                            }
                        },
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    days.forEachIndexed { index, point ->
                        val isSelected = index == safeSelectedIdx
                        val fraction =
                            if (maxRevenue <= 0L || point.revenueVnd <= 0L) {
                                0f
                            } else {
                                (point.revenueVnd.toDouble() / maxRevenue.toDouble())
                                    .toFloat()
                                    .coerceIn(0.08f, 1f)
                            }
                        val barColor =
                            when {
                                point.revenueVnd <= 0L -> barZero
                                isSelected -> barHighlight
                                else -> barDefault.copy(alpha = 0.85f)
                            }
                        val dayA11y =
                            stringResource(
                                R.string.cd_analytics_chart_bar,
                                point.labelDdMm,
                                VndFormatter.format(point.revenueVnd),
                                point.completedOrderCount,
                            )

                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Bottom,
                            modifier =
                                Modifier.weight(1f)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(8.dp))
                                    .semantics(mergeDescendants = true) {
                                        contentDescription = dayA11y
                                        selected = isSelected
                                    }
                                    .testTag("analytics_chart_bar_$index")
                                    .clickable(role = Role.Button) { onSelectDay(index) }
                                    .padding(vertical = 2.dp),
                        ) {
                            Text(
                                text = formatCompactVnd(point.revenueVnd),
                                color =
                                    if (isSelected) Color.White
                                    else Color.White.copy(alpha = 0.65f),
                                fontSize = 10.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Clip,
                                textAlign = TextAlign.Center,
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Box(
                                modifier =
                                    Modifier.weight(1f)
                                        .fillMaxWidth()
                                        .padding(horizontal = 4.dp)
                                        .drawWithCache {
                                            val radius = CornerRadius(6.dp.toPx(), 6.dp.toPx())
                                            onDrawBehind {
                                                val minHeight = 4.dp.toPx()
                                                val barHeight =
                                                    if (fraction <= 0f) minHeight
                                                    else
                                                        (size.height * fraction).coerceAtLeast(
                                                            minHeight
                                                        )
                                                val top =
                                                    (size.height - barHeight).coerceAtLeast(0f)
                                                drawRoundRect(
                                                    color = barColor,
                                                    topLeft = Offset(0f, top),
                                                    size = Size(size.width, barHeight),
                                                    cornerRadius = radius,
                                                )
                                            }
                                        }
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = point.labelDdMm,
                                color =
                                    if (isSelected) barHighlight
                                    else Color.White.copy(alpha = 0.78f),
                                fontSize = 10.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AnalyticsPeriodMetricsCard(snapshot: AdminAnalyticsSnapshot) {
    val cancelRateFormatted =
        String.format(Locale.US, "%.1f%%", snapshot.rangeCancellationRatePercent)

    Surface(
        color = colorResource(R.color.black3),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().testTag("admin_analytics_period_metrics"),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text =
                    stringResource(
                        R.string.admin_analytics_period_metrics_title,
                        stringResource(analyticsRangeLabelRes(snapshot.selectedRange)),
                    ),
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                MetricTile(
                    label = stringResource(R.string.admin_analytics_metric_revenue),
                    value = VndFormatter.format(snapshot.rangeRevenueVnd),
                    valueColor = colorResource(R.color.green),
                    testTag = "analytics_metric_range_revenue",
                    modifier = Modifier.weight(1f),
                )
                MetricTile(
                    label = stringResource(R.string.admin_analytics_metric_aov),
                    value = VndFormatter.format(snapshot.rangeAverageOrderValueVnd),
                    valueColor = colorResource(R.color.orange),
                    testTag = "analytics_metric_aov",
                    modifier = Modifier.weight(1f),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                MetricTile(
                    label = stringResource(R.string.admin_analytics_metric_paid_orders),
                    value = "${snapshot.rangeCompletedPaidOrders}",
                    valueColor = Color.White,
                    testTag = "analytics_metric_paid_orders",
                    modifier = Modifier.weight(1f),
                )
                MetricTile(
                    label = stringResource(R.string.admin_analytics_metric_total_orders),
                    value = "${snapshot.rangeTotalOperationalOrders}",
                    valueColor = Color.White,
                    testTag = "analytics_metric_total_orders",
                    modifier = Modifier.weight(1f),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                MetricTile(
                    label = stringResource(R.string.admin_analytics_metric_cancel_rate),
                    value = cancelRateFormatted,
                    valueColor =
                        if (snapshot.rangeCancellationRatePercent > 0.0) Color(0xFFFF7043)
                        else colorResource(R.color.green),
                    testTag = "analytics_metric_cancel_rate",
                    modifier = Modifier.weight(1f),
                )
                MetricTile(
                    label = stringResource(R.string.admin_analytics_metric_failed_rejected),
                    value = "${snapshot.rangeRejectedOrders + snapshot.rangeDeliveryFailedOrders}",
                    valueColor = Color.White.copy(alpha = 0.9f),
                    testTag = "analytics_metric_failed_rejected",
                    modifier = Modifier.weight(1f),
                )
            }

            Text(
                text =
                    stringResource(
                        R.string.admin_analytics_formula_footnote,
                        snapshot.rangeCancelledOrders,
                        snapshot.rangeTotalOperationalOrders,
                    ),
                color = Color.White.copy(alpha = 0.65f),
                fontSize = 11.sp,
            )
        }
    }
}

@Composable
private fun MetricTile(
    label: String,
    value: String,
    valueColor: Color,
    testTag: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier =
            modifier
                .background(colorResource(R.color.black2), RoundedCornerShape(12.dp))
                .padding(12.dp)
                .testTag(testTag),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = label,
            color = Color.White.copy(alpha = 0.7f),
            fontSize = 11.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = value,
            color = valueColor,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag("${testTag}_value"),
        )
    }
}

@Composable
fun OrderStatusBreakdownCard(
    title: String,
    statusCounts: Map<OrderStatus, Int>,
    totalOrders: Int,
    testTagPrefix: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = colorResource(R.color.black3),
        shape = RoundedCornerShape(16.dp),
        modifier = modifier.fillMaxWidth().testTag("${testTagPrefix}_card"),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = stringResource(R.string.admin_status_total_badge, totalOrders),
                    color = Color.White.copy(alpha = 0.78f),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            for (status in OrderStatus.entries) {
                val count = statusCounts[status] ?: 0
                val (badgeColor, _) = orderStatusBadgeColors(status)
                val progress =
                    if (totalOrders <= 0) 0f
                    else (count.toFloat() / totalOrders.toFloat()).coerceIn(0f, 1f)

                Column(
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.fillMaxWidth().testTag("${testTagPrefix}_${status.name}"),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(orderStatusLabelRes(status)),
                            color = Color.White.copy(alpha = 0.9f),
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "$count",
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.testTag("${testTagPrefix}_${status.name}_count"),
                        )
                    }
                    LinearProgressIndicator(
                        progress = { progress },
                        color = badgeColor,
                        trackColor = colorResource(R.color.black2),
                        modifier =
                            Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                    )
                }
            }
        }
    }
}

@Composable
fun RankedBestSellingFoodRow(
    item: RankedBestSellingFood,
    showRevenueContribution: Boolean,
    testTagPrefix: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = colorResource(R.color.black3),
        shape = RoundedCornerShape(14.dp),
        modifier = modifier.fillMaxWidth().testTag("${testTagPrefix}_${item.foodId}"),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier =
                    Modifier.size(28.dp)
                        .clip(CircleShape)
                        .background(
                            if (item.rank <= 3) colorResource(R.color.orange)
                            else colorResource(R.color.black2)
                        ),
            ) {
                Text(
                    text = "#${item.rank}",
                    color = if (item.rank <= 3) Color.Black else Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                )
            }

            FoodAsyncImage(
                imagePath = item.imagePath,
                contentDescription = item.foodName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(48.dp).clip(RoundedCornerShape(10.dp)),
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = item.foodName,
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (showRevenueContribution) {
                    Text(
                        text =
                            stringResource(
                                R.string.admin_best_selling_revenue_contribution,
                                VndFormatter.format(item.revenueContributionVnd),
                            ),
                        color = Color.White.copy(alpha = 0.72f),
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = stringResource(R.string.food_sold_count_badge, item.soldCount),
                color = Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                modifier =
                    Modifier.background(colorResource(R.color.green), RoundedCornerShape(50.dp))
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                        .testTag("${testTagPrefix}_${item.foodId}_count"),
            )
        }
    }
}

@Composable
fun BestSellingSyncStatusCard(
    syncState: BestSellingSyncUiState,
    isOnline: Boolean,
    onSyncNow: () -> Unit,
    testTagPrefix: String,
    modifier: Modifier = Modifier,
) {
    val statusText =
        when (syncState) {
            BestSellingSyncUiState.Idle -> stringResource(R.string.admin_best_selling_sync_idle)
            BestSellingSyncUiState.Syncing ->
                stringResource(R.string.admin_best_selling_sync_syncing)
            is BestSellingSyncUiState.Synced ->
                if (syncState.clearedTable) {
                    stringResource(
                        R.string.admin_best_selling_sync_cleared,
                        formatVietnamTimestamp(syncState.syncedAtMillis),
                    )
                } else {
                    stringResource(
                        R.string.admin_best_selling_sync_success,
                        syncState.foodCount,
                        formatVietnamTimestamp(syncState.syncedAtMillis),
                    )
                }
            BestSellingSyncUiState.OfflinePending ->
                stringResource(R.string.admin_best_selling_sync_offline)
            is BestSellingSyncUiState.Error ->
                if (syncState.isMalformedData) {
                    stringResource(R.string.admin_best_selling_sync_malformed_preserved)
                } else {
                    stringResource(R.string.admin_best_selling_sync_error_preserved)
                }
        }

    Surface(
        color = colorResource(R.color.black3),
        shape = RoundedCornerShape(14.dp),
        modifier = modifier.fillMaxWidth().testTag("${testTagPrefix}_best_selling_sync_card"),
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = stringResource(R.string.admin_best_selling_sync_title),
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = statusText,
                    color = Color.White.copy(alpha = 0.75f),
                    fontSize = 12.sp,
                    modifier = Modifier.testTag("${testTagPrefix}_best_selling_sync_status"),
                )
            }
            OutlinedButton(
                onClick = onSyncNow,
                enabled = isOnline && syncState !is BestSellingSyncUiState.Syncing,
                shape = RoundedCornerShape(10.dp),
                colors =
                    ButtonDefaults.outlinedButtonColors(
                        contentColor = colorResource(R.color.green)
                    ),
                modifier = Modifier.testTag("${testTagPrefix}_sync_best_selling_button"),
            ) {
                Text(
                    text = stringResource(R.string.admin_best_selling_sync_action),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

@StringRes
fun analyticsRangeLabelRes(range: AnalyticsTimeRange): Int =
    when (range) {
        AnalyticsTimeRange.TODAY -> R.string.admin_analytics_range_today
        AnalyticsTimeRange.LAST_7_DAYS -> R.string.admin_analytics_range_7days
        AnalyticsTimeRange.THIS_WEEK -> R.string.admin_analytics_range_week
        AnalyticsTimeRange.THIS_MONTH -> R.string.admin_analytics_range_month
        AnalyticsTimeRange.ALL_TIME -> R.string.admin_analytics_range_all
    }

internal fun formatCompactVnd(amountVnd: Long): String =
    when {
        amountVnd <= 0L -> "0"
        amountVnd >= 1_000_000_000L ->
            String.format(Locale.US, "%.1fT", amountVnd / 1_000_000_000.0)
        amountVnd >= 1_000_000L -> String.format(Locale.US, "%.1ftr", amountVnd / 1_000_000.0)
        amountVnd >= 1_000L -> "${amountVnd / 1_000L}k"
        else -> amountVnd.toString()
    }
