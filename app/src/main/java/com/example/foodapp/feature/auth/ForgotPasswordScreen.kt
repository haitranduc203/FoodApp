package com.example.foodapp.feature.auth

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.foodapp.R
import com.example.foodapp.core.ui.components.FoodAppBanner
import com.example.foodapp.core.ui.components.FoodAppInputField
import com.example.foodapp.core.ui.components.FoodAppPrimaryButton
import com.example.foodapp.core.ui.components.FoodAppScreenHeader

@Composable
fun ForgotPasswordRoute(
    initialEmail: String,
    onBackClick: () -> Unit,
    viewModel: AuthViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(initialEmail) {
        if (initialEmail.isNotBlank() && uiState.email.isBlank()) {
            viewModel.updateEmail(initialEmail)
        }
    }

    ForgotPasswordScreen(
        uiState = uiState,
        onBackClick = onBackClick,
        onEmailChange = viewModel::updateEmail,
        onSubmit = viewModel::submitForgotPassword,
    )
}

@Composable
fun ForgotPasswordScreen(
    uiState: AuthFormUiState,
    onBackClick: () -> Unit,
    onEmailChange: (String) -> Unit,
    onSubmit: () -> Unit,
) {
    Scaffold(
        containerColor = colorResource(R.color.black2),
        topBar = {
            FoodAppScreenHeader(
                title = stringResource(R.string.auth_forgot_password_title),
                onBackClick = onBackClick,
            )
        },
    ) { paddingValues ->
        Column(
            modifier =
                Modifier.fillMaxSize()
                    .background(colorResource(R.color.black2))
                    .padding(paddingValues)
                    .imePadding()
                    .navigationBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = stringResource(R.string.auth_forgot_password_subtitle),
                color = Color.White.copy(alpha = 0.78f),
                fontSize = 14.sp,
            )

            if (uiState.resetSentToEmail != null) {
                FoodAppBanner(
                    message =
                        stringResource(R.string.auth_reset_sent_message, uiState.resetSentToEmail),
                    isError = false,
                    modifier = Modifier.testTag("forgot_password_success_banner"),
                )
            }

            val bannerErrorResId = uiState.bannerErrorResId
            if (bannerErrorResId != null) {
                FoodAppBanner(
                    message = stringResource(bannerErrorResId),
                    isError = true,
                    modifier = Modifier.testTag("forgot_password_error_banner"),
                )
            }

            FoodAppInputField(
                value = uiState.email,
                onValueChange = onEmailChange,
                label = stringResource(R.string.auth_field_email),
                errorText = uiState.emailErrorResId?.let { stringResource(it) },
                enabled = !uiState.isSubmitting,
                keyboardOptions =
                    KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onSubmit() }),
                fieldTestTag = "forgot_password_email_input",
            )

            FoodAppPrimaryButton(
                text = stringResource(R.string.auth_action_send_reset),
                onClick = onSubmit,
                isLoading = uiState.isSubmitting,
                modifier = Modifier.testTag("forgot_password_submit_button"),
            )
        }
    }
}
