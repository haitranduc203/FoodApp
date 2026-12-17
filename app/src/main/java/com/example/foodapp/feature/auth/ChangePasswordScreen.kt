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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
fun ChangePasswordRoute(onBackClick: () -> Unit, viewModel: AuthViewModel = hiltViewModel()) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var showSuccess by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            if (event is AuthUiEvent.PasswordChanged) {
                showSuccess = true
            }
        }
    }

    ChangePasswordScreen(
        uiState = uiState,
        showSuccess = showSuccess,
        onBackClick = onBackClick,
        onCurrentPasswordChange = {
            showSuccess = false
            viewModel.updateCurrentPassword(it)
        },
        onNewPasswordChange = {
            showSuccess = false
            viewModel.updateNewPassword(it)
        },
        onConfirmNewPasswordChange = {
            showSuccess = false
            viewModel.updateConfirmNewPassword(it)
        },
        onSubmit = viewModel::submitChangePassword,
    )
}

@Composable
fun ChangePasswordScreen(
    uiState: AuthFormUiState,
    showSuccess: Boolean,
    onBackClick: () -> Unit,
    onCurrentPasswordChange: (String) -> Unit,
    onNewPasswordChange: (String) -> Unit,
    onConfirmNewPasswordChange: (String) -> Unit,
    onSubmit: () -> Unit,
) {
    Scaffold(
        containerColor = colorResource(R.color.black2),
        topBar = {
            FoodAppScreenHeader(
                title = stringResource(R.string.auth_change_password_title),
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
                text = stringResource(R.string.auth_change_password_subtitle),
                color = Color.White.copy(alpha = 0.78f),
                fontSize = 14.sp,
            )

            if (showSuccess) {
                FoodAppBanner(
                    message = stringResource(R.string.auth_change_password_success),
                    isError = false,
                    modifier = Modifier.testTag("change_password_success_banner"),
                )
            }

            val bannerErrorResId = uiState.bannerErrorResId
            if (bannerErrorResId != null) {
                FoodAppBanner(
                    message = stringResource(bannerErrorResId),
                    isError = true,
                    modifier = Modifier.testTag("change_password_error_banner"),
                )
            }

            FoodAppInputField(
                value = uiState.currentPassword,
                onValueChange = onCurrentPasswordChange,
                label = stringResource(R.string.auth_field_current_password),
                errorText = uiState.currentPasswordErrorResId?.let { stringResource(it) },
                enabled = !uiState.isSubmitting,
                isPassword = true,
                keyboardOptions =
                    KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Next,
                    ),
                fieldTestTag = "change_password_current_input",
            )

            FoodAppInputField(
                value = uiState.newPassword,
                onValueChange = onNewPasswordChange,
                label = stringResource(R.string.auth_field_new_password),
                errorText = uiState.newPasswordErrorResId?.let { stringResource(it) },
                enabled = !uiState.isSubmitting,
                isPassword = true,
                keyboardOptions =
                    KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Next,
                    ),
                fieldTestTag = "change_password_new_input",
            )

            FoodAppInputField(
                value = uiState.confirmNewPassword,
                onValueChange = onConfirmNewPasswordChange,
                label = stringResource(R.string.auth_field_confirm_new_password),
                errorText = uiState.confirmNewPasswordErrorResId?.let { stringResource(it) },
                enabled = !uiState.isSubmitting,
                isPassword = true,
                keyboardOptions =
                    KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done,
                    ),
                keyboardActions = KeyboardActions(onDone = { onSubmit() }),
                fieldTestTag = "change_password_confirm_input",
            )

            FoodAppPrimaryButton(
                text = stringResource(R.string.auth_action_change_password),
                onClick = onSubmit,
                isLoading = uiState.isSubmitting,
                modifier = Modifier.testTag("change_password_submit_button"),
            )
        }
    }
}
