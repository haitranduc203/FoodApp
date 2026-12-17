package com.example.foodapp.feature.auth

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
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
fun RegisterRoute(
    onBackClick: () -> Unit,
    onAuthenticated: (UserRole) -> Unit,
    onOpenLogin: () -> Unit,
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

    RegisterScreen(
        uiState = uiState,
        onBackClick = onBackClick,
        onFullNameChange = viewModel::updateFullName,
        onEmailChange = viewModel::updateEmail,
        onPhoneChange = viewModel::updatePhone,
        onPasswordChange = viewModel::updatePassword,
        onConfirmPasswordChange = viewModel::updateConfirmPassword,
        onSubmitRegister = viewModel::submitRegister,
        onOpenLogin = onOpenLogin,
    )
}

@Composable
fun RegisterScreen(
    uiState: AuthFormUiState,
    onBackClick: () -> Unit,
    onFullNameChange: (String) -> Unit,
    onEmailChange: (String) -> Unit,
    onPhoneChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onConfirmPasswordChange: (String) -> Unit,
    onSubmitRegister: () -> Unit,
    onOpenLogin: () -> Unit,
) {
    Scaffold(
        containerColor = colorResource(R.color.black2),
        topBar = {
            FoodAppScreenHeader(
                title = stringResource(R.string.auth_register_title),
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
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.auth_register_subtitle),
                color = Color.White.copy(alpha = 0.78f),
                fontSize = 14.sp,
            )

            val bannerErrorResId = uiState.bannerErrorResId
            if (bannerErrorResId != null) {
                FoodAppBanner(
                    message = stringResource(bannerErrorResId),
                    isError = true,
                    modifier = Modifier.testTag("register_error_banner"),
                )
            }

            FoodAppInputField(
                value = uiState.fullName,
                onValueChange = onFullNameChange,
                label = stringResource(R.string.auth_field_full_name),
                errorText = uiState.fullNameErrorResId?.let { stringResource(it) },
                enabled = !uiState.isSubmitting,
                keyboardOptions =
                    KeyboardOptions(
                        capitalization = KeyboardCapitalization.Words,
                        imeAction = ImeAction.Next,
                    ),
                fieldTestTag = "register_name_input",
            )

            FoodAppInputField(
                value = uiState.email,
                onValueChange = onEmailChange,
                label = stringResource(R.string.auth_field_email),
                errorText = uiState.emailErrorResId?.let { stringResource(it) },
                enabled = !uiState.isSubmitting,
                keyboardOptions =
                    KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
                fieldTestTag = "register_email_input",
            )

            FoodAppInputField(
                value = uiState.phone,
                onValueChange = onPhoneChange,
                label = stringResource(R.string.auth_field_phone),
                errorText = uiState.phoneErrorResId?.let { stringResource(it) },
                enabled = !uiState.isSubmitting,
                keyboardOptions =
                    KeyboardOptions(keyboardType = KeyboardType.Phone, imeAction = ImeAction.Next),
                fieldTestTag = "register_phone_input",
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
                        imeAction = ImeAction.Next,
                    ),
                fieldTestTag = "register_password_input",
            )

            FoodAppInputField(
                value = uiState.confirmPassword,
                onValueChange = onConfirmPasswordChange,
                label = stringResource(R.string.auth_field_confirm_password),
                errorText = uiState.confirmPasswordErrorResId?.let { stringResource(it) },
                enabled = !uiState.isSubmitting,
                isPassword = true,
                keyboardOptions =
                    KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done,
                    ),
                keyboardActions = KeyboardActions(onDone = { onSubmitRegister() }),
                fieldTestTag = "register_confirm_password_input",
            )

            FoodAppPrimaryButton(
                text = stringResource(R.string.auth_action_register),
                onClick = onSubmitRegister,
                isLoading = uiState.isSubmitting,
                modifier = Modifier.testTag("register_submit_button"),
            )

            TextButton(
                onClick = onOpenLogin,
                enabled = !uiState.isSubmitting,
                modifier = Modifier.fillMaxWidth().testTag("register_go_to_login_button"),
            ) {
                Text(
                    text = stringResource(R.string.auth_action_go_to_login),
                    color = colorResource(R.color.green),
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}
