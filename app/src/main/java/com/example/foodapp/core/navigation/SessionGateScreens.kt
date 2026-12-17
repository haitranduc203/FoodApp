package com.example.foodapp.core.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.foodapp.R
import com.example.foodapp.core.ui.components.FoodAppBanner
import com.example.foodapp.core.ui.components.FoodAppPrimaryButton
import com.example.foodapp.core.ui.toMessageResId
import com.example.foodapp.domain.model.AuthError

@Composable
fun SessionLoadingScreen(messageResId: Int, modifier: Modifier = Modifier) {
    Column(
        modifier =
            modifier
                .fillMaxSize()
                .background(colorResource(R.color.black2))
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(24.dp)
                .testTag("session_loading_screen"),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator(color = colorResource(R.color.green))
        Text(
            text = stringResource(messageResId),
            color = Color.White,
            fontSize = 15.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 16.dp),
        )
    }
}

@Composable
fun RoleVerificationErrorScreen(
    email: String,
    error: AuthError,
    isBusy: Boolean,
    onRetry: () -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier =
            modifier
                .fillMaxSize()
                .background(colorResource(R.color.black2))
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(24.dp)
                .testTag("role_verification_error_screen"),
        verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(R.string.session_role_error_title),
            color = Color.White,
            fontSize = 19.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
        Text(
            text = email,
            color = colorResource(R.color.green),
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
        Text(
            text = stringResource(R.string.session_role_error_desc),
            color = Color.White.copy(alpha = 0.8f),
            fontSize = 14.sp,
            textAlign = TextAlign.Center,
        )
        FoodAppBanner(message = stringResource(error.toMessageResId()), isError = true)
        FoodAppPrimaryButton(
            text = stringResource(R.string.action_retry),
            onClick = onRetry,
            isLoading = isBusy,
            modifier = Modifier.testTag("role_error_retry_button"),
        )
        FoodAppPrimaryButton(
            text = stringResource(R.string.auth_action_sign_out),
            onClick = onSignOut,
            enabled = !isBusy,
            containerColor = colorResource(R.color.orange),
            contentColor = Color.Black,
            modifier = Modifier.testTag("role_error_sign_out_button"),
        )
    }
}
