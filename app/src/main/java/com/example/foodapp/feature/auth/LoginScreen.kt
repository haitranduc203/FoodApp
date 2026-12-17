package com.example.foodapp.feature.auth

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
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
import com.example.foodapp.domain.model.UserRole

@Composable
fun LoginRoute(
    onBackClick: () -> Unit,
    onAuthenticated: (UserRole) -> Unit,
    onOpenRegister: () -> Unit,
    onOpenForgotPassword: (email: String) -> Unit,
    noticeMessageResId: Int? = null,
    viewModel: AuthViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            if (event is AuthUiEvent.Authenticated) {
                onAuthenticated(event.role)
            }
        }
    }

    LoginScreen(
        uiState = uiState,
        noticeMessageResId = noticeMessageResId,
        onBackClick = onBackClick,
        onEmailChange = viewModel::updateEmail,
        onPasswordChange = viewModel::updatePassword,
        onSubmitLogin = viewModel::submitLogin,
        onOpenRegister = onOpenRegister,
        onOpenForgotPassword = { onOpenForgotPassword(uiState.email) },
    )
}

@Composable
fun LoginScreen(
    uiState: AuthFormUiState,
    noticeMessageResId: Int? = null,
    onBackClick: () -> Unit,
    onEmailChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onSubmitLogin: () -> Unit,
    onOpenRegister: () -> Unit,
    onOpenForgotPassword: () -> Unit,
) {
    Scaffold(
        containerColor = colorResource(R.color.black2),
        topBar = {
            FoodAppScreenHeader(
                title = stringResource(R.string.auth_login_title),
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
                text = stringResource(R.string.auth_login_subtitle),
                color = Color.White.copy(alpha = 0.78f),
                fontSize = 14.sp,
            )

            if (noticeMessageResId != null) {
                FoodAppBanner(
                    message = stringResource(noticeMessageResId),
                    isError = false,
                    modifier = Modifier.testTag("login_notice_banner"),
                )
            }

            val bannerErrorResId = uiState.bannerErrorResId
            if (bannerErrorResId != null) {
                FoodAppBanner(
                    message = stringResource(bannerErrorResId),
                    isError = true,
                    modifier = Modifier.testTag("login_error_banner"),
                )
            }

            FoodAppInputField(
                value = uiState.email,
                onValueChange = onEmailChange,
                label = stringResource(R.string.auth_field_email),
                errorText = uiState.emailErrorResId?.let { stringResource(it) },
                enabled = !uiState.isSubmitting,
                keyboardOptions =
                    KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
                fieldTestTag = "login_email_input",
            )

            FoodAppInputField(
                value = uiState.password,
                onValueChange = onPasswordChange,
                label = stringResource(R.string.auth_field_password),
                errorText = uiState.passwordErrorResId?.let { stringResource(it) },
                enabled = !uiState.isSubmitting,
                isPassword = true,
                keyboardOptions =
                    KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done,
                    ),
                keyboardActions = KeyboardActions(onDone = { onSubmitLogin() }),
                fieldTestTag = "login_password_input",
            )

            TextButton(
                onClick = onOpenForgotPassword,
                enabled = !uiState.isSubmitting,
                modifier = Modifier.align(Alignment.End).testTag("login_forgot_password_button"),
            ) {
                Text(
                    text = stringResource(R.string.auth_action_forgot_password),
                    color = colorResource(R.color.orange),
                    fontWeight = FontWeight.SemiBold,
                )
            }

            FoodAppPrimaryButton(
                text = stringResource(R.string.auth_action_login),
                onClick = onSubmitLogin,
                isLoading = uiState.isSubmitting,
                modifier = Modifier.testTag("login_submit_button"),
            )

            Spacer(modifier = Modifier.height(4.dp))

            TextButton(
                onClick = onOpenRegister,
                enabled = !uiState.isSubmitting,
                modifier = Modifier.fillMaxWidth().testTag("login_go_to_register_button"),
            ) {
                Text(
                    text = stringResource(R.string.auth_action_go_to_register),
                    color = colorResource(R.color.green),
                    fontWeight = FontWeight.SemiBold,
                )
            }

            TextButton(
                onClick = onBackClick,
                enabled = !uiState.isSubmitting,
                modifier = Modifier.fillMaxWidth().testTag("login_continue_guest_button"),
            ) {
                Text(
                    text = stringResource(R.string.auth_action_continue_guest),
                    color = Color.White.copy(alpha = 0.72f),
                )
            }
        }
    }
}
