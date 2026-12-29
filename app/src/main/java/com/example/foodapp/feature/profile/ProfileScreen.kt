package com.example.foodapp.feature.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.foodapp.R
import com.example.foodapp.core.ui.components.ErrorStateView
import com.example.foodapp.core.ui.components.FoodAppBanner
import com.example.foodapp.core.ui.components.FoodAppDialogSurface
import com.example.foodapp.core.ui.components.FoodAppInputField
import com.example.foodapp.core.ui.components.FoodAppPrimaryButton
import com.example.foodapp.core.ui.components.FoodAppScreenHeader
import com.example.foodapp.core.ui.components.LoadingStateView
import com.example.foodapp.domain.model.UserRole

@Composable
fun ProfileRoute(
    onBackClick: () -> Unit,
    onOpenLogin: () -> Unit,
    onOpenRegister: () -> Unit,
    onOpenAddresses: () -> Unit,
    onOpenChangePassword: () -> Unit,
    viewModel: ProfileViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    ProfileScreen(
        uiState = uiState,
        onBackClick = onBackClick,
        onOpenLogin = onOpenLogin,
        onOpenRegister = onOpenRegister,
        onOpenAddresses = onOpenAddresses,
        onOpenChangePassword = onOpenChangePassword,
        onFullNameChange = viewModel::updateFullName,
        onPhoneChange = viewModel::updatePhone,
        onSaveProfile = viewModel::saveProfile,
        onRetryProfileSync = viewModel::retryProfileSync,
        onRetryLoadProfile = viewModel::retryLoadProfile,
        onRequestSignOut = viewModel::requestSignOutConfirmation,
        onDismissSignOut = viewModel::dismissSignOutConfirmation,
        onConfirmSignOut = viewModel::confirmSignOut,
    )
}

@Composable
fun ProfileScreen(
    uiState: ProfileUiState,
    onBackClick: () -> Unit,
    onOpenLogin: () -> Unit,
    onOpenRegister: () -> Unit,
    onOpenAddresses: () -> Unit,
    onOpenChangePassword: () -> Unit,
    onFullNameChange: (String) -> Unit,
    onPhoneChange: (String) -> Unit,
    onSaveProfile: () -> Unit,
    onRetryProfileSync: () -> Unit,
    onRetryLoadProfile: () -> Unit,
    onRequestSignOut: () -> Unit,
    onDismissSignOut: () -> Unit,
    onConfirmSignOut: () -> Unit,
) {
    Scaffold(
        containerColor = colorResource(R.color.black2),
        topBar = {
            FoodAppScreenHeader(
                title = stringResource(R.string.profile_title),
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
            if (uiState.isGuest) {
                Surface(
                    color = colorResource(R.color.black3),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth().testTag("profile_guest_card"),
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.profile_guest_title),
                            color = Color.White,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = stringResource(R.string.profile_guest_subtitle),
                            color = Color.White.copy(alpha = 0.78f),
                            fontSize = 14.sp,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        FoodAppPrimaryButton(
                            text = stringResource(R.string.auth_action_login),
                            onClick = onOpenLogin,
                            modifier = Modifier.testTag("profile_login_button"),
                        )
                        FoodAppPrimaryButton(
                            text = stringResource(R.string.auth_action_register),
                            onClick = onOpenRegister,
                            containerColor = colorResource(R.color.black2),
                            contentColor = colorResource(R.color.green),
                            modifier = Modifier.testTag("profile_register_button"),
                        )
                    }
                }
            } else {
                Surface(
                    color = colorResource(R.color.black3),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth().testTag("profile_account_card"),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = uiState.email,
                                color = Color.White,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(end = 8.dp),
                            )
                            val roleLabel =
                                if (uiState.role == UserRole.ADMIN) {
                                    stringResource(R.string.profile_role_admin)
                                } else {
                                    stringResource(R.string.profile_role_customer)
                                }
                            Text(
                                text = roleLabel,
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

                if (uiState.isProfileSyncPending) {
                    FoodAppBanner(
                        message = stringResource(R.string.profile_sync_pending_banner),
                        isError = true,
                        actionLabel = stringResource(R.string.profile_action_sync_now),
                        onActionClick = onRetryProfileSync,
                        modifier = Modifier.testTag("profile_sync_pending_banner"),
                    )
                }

                val messageResId = uiState.messageResId
                if (messageResId != null) {
                    FoodAppBanner(
                        message = stringResource(messageResId),
                        isError = uiState.isErrorMessage,
                        modifier = Modifier.testTag("profile_message_banner"),
                    )
                }

                if (uiState.isProfileLoading) {
                    LoadingStateView(modifier = Modifier.fillMaxWidth().height(120.dp))
                } else if (uiState.isProfileLoadError) {
                    ErrorStateView(
                        message = stringResource(R.string.profile_error_load),
                        onRetry = onRetryLoadProfile,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    Text(
                        text = stringResource(R.string.profile_section_info),
                        color = Color.White,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                    )

                    FoodAppInputField(
                        value = uiState.fullNameInput,
                        onValueChange = onFullNameChange,
                        label = stringResource(R.string.auth_field_full_name),
                        errorText = uiState.fullNameErrorResId?.let { stringResource(it) },
                        enabled = !uiState.isSaving && !uiState.isSigningOut,
                        keyboardOptions =
                            KeyboardOptions(
                                capitalization = KeyboardCapitalization.Words,
                                imeAction = ImeAction.Next,
                            ),
                        fieldTestTag = "profile_name_input",
                    )

                    FoodAppInputField(
                        value = uiState.phoneInput,
                        onValueChange = onPhoneChange,
                        label = stringResource(R.string.auth_field_phone),
                        errorText = uiState.phoneErrorResId?.let { stringResource(it) },
                        enabled = !uiState.isSaving && !uiState.isSigningOut,
                        keyboardOptions =
                            KeyboardOptions(
                                keyboardType = KeyboardType.Phone,
                                imeAction = ImeAction.Done,
                            ),
                        fieldTestTag = "profile_phone_input",
                    )

                    FoodAppPrimaryButton(
                        text = stringResource(R.string.profile_action_save),
                        onClick = onSaveProfile,
                        isLoading = uiState.isSaving,
                        enabled = !uiState.isSigningOut,
                        modifier = Modifier.testTag("profile_save_button"),
                    )
                }

                ProfileActionRow(
                    title = stringResource(R.string.profile_menu_addresses),
                    subtitle = stringResource(R.string.profile_menu_addresses_subtitle),
                    onClick = onOpenAddresses,
                    testTag = "profile_addresses_row",
                )

                ProfileActionRow(
                    title = stringResource(R.string.profile_menu_change_password),
                    subtitle = stringResource(R.string.profile_menu_change_password_subtitle),
                    onClick = onOpenChangePassword,
                    testTag = "profile_change_password_row",
                )

                FoodAppPrimaryButton(
                    text = stringResource(R.string.auth_action_sign_out),
                    onClick = onRequestSignOut,
                    isLoading = uiState.isSigningOut,
                    containerColor = colorResource(R.color.orange),
                    contentColor = Color.Black,
                    modifier = Modifier.testTag("profile_sign_out_button"),
                )
            }
        }
    }

    if (uiState.showSignOutConfirm) {
        Dialog(onDismissRequest = onDismissSignOut) {
            FoodAppDialogSurface(
                modifier = Modifier.fillMaxWidth().testTag("profile_sign_out_dialog")
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = stringResource(R.string.profile_sign_out_title),
                        color = Color.White,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = stringResource(R.string.profile_sign_out_message),
                        color = Color.White.copy(alpha = 0.85f),
                        fontSize = 14.sp,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(onClick = onDismissSignOut) {
                            Text(
                                text = stringResource(R.string.cart_dialog_cancel),
                                color = Color.White,
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(
                            onClick = onConfirmSignOut,
                            colors =
                                ButtonDefaults.buttonColors(
                                    containerColor = colorResource(R.color.orange),
                                    contentColor = Color.Black,
                                ),
                            modifier = Modifier.testTag("profile_confirm_sign_out_button"),
                        ) {
                            Text(
                                text = stringResource(R.string.auth_action_sign_out),
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileActionRow(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    testTag: String,
) {
    Surface(
        color = colorResource(R.color.black3),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).testTag(testTag),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = title,
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(text = subtitle, color = Color.White.copy(alpha = 0.7f), fontSize = 13.sp)
        }
    }
}
