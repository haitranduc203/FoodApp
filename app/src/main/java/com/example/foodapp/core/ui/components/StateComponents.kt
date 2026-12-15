package com.example.foodapp.core.ui.components

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.foodapp.R
import com.example.foodapp.domain.model.MenuSyncState
import com.example.foodapp.domain.model.UnverifiedReason

@Composable
fun LoadingStateView(
    modifier: Modifier = Modifier,
    indicatorColor: Color = colorResource(R.color.orange),
) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = indicatorColor)
    }
}

@Composable
fun EmptyStateView(message: String, modifier: Modifier = Modifier) {
    Box(modifier = modifier.padding(16.dp), contentAlignment = Alignment.Center) {
        Text(
            text = message,
            color = colorResource(R.color.white).copy(alpha = 0.75f),
            fontSize = 14.sp,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
fun ErrorStateView(message: String, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = message,
            color = colorResource(R.color.white),
            fontSize = 14.sp,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(12.dp))
        Button(
            onClick = onRetry,
            shape = RoundedCornerShape(24.dp),
            colors =
                ButtonDefaults.buttonColors(
                    containerColor = colorResource(R.color.green),
                    contentColor = colorResource(R.color.white),
                ),
        ) {
            Text(
                text = stringResource(R.string.action_retry),
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
fun StoreSettingsLoadingBanner(modifier: Modifier = Modifier) {
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .background(colorResource(R.color.black3), RoundedCornerShape(12.dp))
                .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        CircularProgressIndicator(
            color = colorResource(R.color.orange),
            strokeWidth = 2.dp,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = stringResource(R.string.store_settings_loading),
            color = Color.White.copy(alpha = 0.78f),
            fontSize = 12.sp,
        )
    }
}

@Composable
fun StoreSettingsErrorBanner(
    @StringRes messageResId: Int,
    lastKnownAcceptingOrders: Boolean?,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .background(colorResource(R.color.black3), RoundedCornerShape(12.dp))
                .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (lastKnownAcceptingOrders == false) {
            Text(
                text = stringResource(R.string.store_settings_stale_paused_notice),
                color = Color.Black,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier =
                    Modifier.fillMaxWidth()
                        .background(colorResource(R.color.orange), RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(messageResId),
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f).padding(end = 10.dp),
            )
            Button(
                onClick = onRetry,
                shape = RoundedCornerShape(20.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = colorResource(R.color.green),
                        contentColor = colorResource(R.color.white),
                    ),
            ) {
                Text(
                    text = stringResource(R.string.action_retry),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
fun MenuSyncBanner(
    menuSyncState: MenuSyncState,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    when (menuSyncState) {
        is MenuSyncState.Verified -> Unit

        is MenuSyncState.Syncing -> {
            Row(
                modifier =
                    modifier
                        .fillMaxWidth()
                        .background(colorResource(R.color.black3), RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CircularProgressIndicator(
                    color = colorResource(R.color.orange),
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = stringResource(R.string.menu_sync_syncing),
                    color = Color.White.copy(alpha = 0.85f),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }

        is MenuSyncState.Unverified -> {
            val messageResId =
                when (menuSyncState.reason) {
                    UnverifiedReason.DISCONNECTED -> R.string.menu_sync_disconnected
                    UnverifiedReason.SYNC_TIMEOUT,
                    UnverifiedReason.VERIFICATION_FAILED -> R.string.menu_sync_timeout
                }
            Row(
                modifier =
                    modifier
                        .fillMaxWidth()
                        .background(colorResource(R.color.black3), RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(messageResId),
                    color = colorResource(R.color.orange),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f).padding(end = 10.dp),
                )
                Button(
                    onClick = onRetry,
                    shape = RoundedCornerShape(20.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    colors =
                        ButtonDefaults.buttonColors(
                            containerColor = colorResource(R.color.green),
                            contentColor = colorResource(R.color.white),
                        ),
                ) {
                    Text(
                        text = stringResource(R.string.action_retry),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}
