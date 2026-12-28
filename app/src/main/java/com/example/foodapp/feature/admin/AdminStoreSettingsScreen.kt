package com.example.foodapp.feature.admin

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.foodapp.R
import com.example.foodapp.core.ui.components.FoodAppBanner
import com.example.foodapp.core.ui.components.FoodAppPrimaryButton
import com.example.foodapp.core.ui.components.FoodAppScreenHeader
import com.example.foodapp.domain.model.AdminStoreSettingsDraft

@Composable
fun AdminStoreSettingsRoute(
    onBackClick: () -> Unit,
    onSelectAdminTab: ((AdminNavTab) -> Unit)? = null,
    viewModel: AdminStoreSettingsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current

    LaunchedEffect(viewModel, resources) {
        viewModel.messages.collect { messageResId ->
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(
                message = resources.getString(messageResId),
                duration = SnackbarDuration.Short,
            )
        }
    }

    AdminStoreSettingsScreen(
        uiState = uiState,
        snackbarHostState = snackbarHostState,
        onBackClick = onBackClick,
        onRetryLoad = viewModel::retryLoad,
        onUpdateDraft = viewModel::updateDraft,
        onReloadFromServer = viewModel::reloadFromServer,
        onRequestSave = viewModel::requestSaveConfirmation,
        onDismissSaveDialog = viewModel::dismissSaveConfirmation,
        onConfirmSave = viewModel::confirmSave,
        onSelectAdminTab = onSelectAdminTab,
    )
}

@Composable
fun AdminStoreSettingsScreen(
    uiState: AdminStoreSettingsUiState,
    snackbarHostState: SnackbarHostState,
    onBackClick: () -> Unit,
    onRetryLoad: () -> Unit,
    onUpdateDraft: ((AdminStoreSettingsDraft) -> AdminStoreSettingsDraft) -> Unit,
    onReloadFromServer: () -> Unit,
    onRequestSave: () -> Unit,
    onDismissSaveDialog: () -> Unit,
    onConfirmSave: () -> Unit,
    onSelectAdminTab: ((AdminNavTab) -> Unit)? = null,
) {
    Scaffold(
        containerColor = colorResource(R.color.black2),
        topBar = {
            FoodAppScreenHeader(
                title = stringResource(R.string.admin_settings_title),
                onBackClick = onBackClick,
            )
        },
        bottomBar = {
            if (onSelectAdminTab != null) {
                AdminBottomBar(selectedTab = AdminNavTab.SETTINGS, onSelectTab = onSelectAdminTab)
            }
        },
        snackbarHost = {
            SnackbarHost(hostState = snackbarHostState, modifier = Modifier.navigationBarsPadding())
        },
    ) { paddingValues ->
        Box(
            modifier =
                Modifier.fillMaxSize()
                    .background(colorResource(R.color.black2))
                    .padding(paddingValues)
                    .navigationBarsPadding()
                    .imePadding()
                    .testTag("admin_settings_root")
        ) {
            when (uiState) {
                AdminStoreSettingsUiState.Loading,
                AdminStoreSettingsUiState.Unauthorized -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = colorResource(R.color.green))
                    }
                }
                is AdminStoreSettingsUiState.Error -> {
                    Column(
                        modifier = Modifier.align(Alignment.Center).padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = stringResource(uiState.messageResId),
                            color = Color.White,
                            fontSize = 15.sp,
                        )
                        FoodAppPrimaryButton(
                            text = stringResource(R.string.action_retry),
                            onClick = onRetryLoad,
                            modifier = Modifier.testTag("admin_settings_retry_button"),
                        )
                    }
                }
                is AdminStoreSettingsUiState.Content -> {
                    val form = uiState.formState
                    val draft = form.draft ?: return@Box
                    Column(
                        modifier =
                            Modifier.fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        if (!uiState.isOnline) {
                            FoodAppBanner(
                                message = stringResource(R.string.admin_menu_offline_banner),
                                isError = true,
                            )
                        }
                        if (form.hasRemoteChangeWhileEditing) {
                            Surface(
                                color = colorResource(R.color.orange).copy(alpha = 0.18f),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text =
                                            stringResource(
                                                R.string.admin_settings_remote_changed_banner
                                            ),
                                        color = Color.White,
                                        fontSize = 13.sp,
                                    )
                                    OutlinedButton(
                                        onClick = onReloadFromServer,
                                        modifier =
                                            Modifier.testTag("admin_settings_reload_server_button"),
                                    ) {
                                        Text(
                                            text =
                                                stringResource(
                                                    R.string.admin_settings_action_reload
                                                ),
                                            color = colorResource(R.color.orange),
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                            }
                        }
                        if (form.formErrorResId != null) {
                            FoodAppBanner(
                                message = stringResource(form.formErrorResId),
                                isError = true,
                            )
                        }

                        SettingsSectionCard(
                            title = stringResource(R.string.admin_settings_section_info)
                        ) {
                            OutlinedTextField(
                                value = draft.storeName,
                                onValueChange = { v -> onUpdateDraft { it.copy(storeName = v) } },
                                label = {
                                    Text(stringResource(R.string.admin_settings_field_name))
                                },
                                singleLine = true,
                                colors = adminTextFieldColors(),
                                modifier =
                                    Modifier.fillMaxWidth().testTag("admin_settings_name_input"),
                            )
                            OutlinedTextField(
                                value = draft.address,
                                onValueChange = { v -> onUpdateDraft { it.copy(address = v) } },
                                label = {
                                    Text(stringResource(R.string.admin_settings_field_address))
                                },
                                minLines = 2,
                                maxLines = 3,
                                colors = adminTextFieldColors(),
                                modifier =
                                    Modifier.fillMaxWidth().testTag("admin_settings_address_input"),
                            )
                            OutlinedTextField(
                                value = draft.phone,
                                onValueChange = { v -> onUpdateDraft { it.copy(phone = v) } },
                                label = {
                                    Text(stringResource(R.string.admin_settings_field_phone))
                                },
                                singleLine = true,
                                keyboardOptions =
                                    KeyboardOptions(keyboardType = KeyboardType.Phone),
                                colors = adminTextFieldColors(),
                                modifier =
                                    Modifier.fillMaxWidth().testTag("admin_settings_phone_input"),
                            )
                        }

                        SettingsSectionCard(
                            title = stringResource(R.string.admin_settings_section_hours)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f).padding(end = 12.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        text =
                                            stringResource(
                                                R.string.admin_settings_switch_accepting
                                            ),
                                        color = Color.White,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    Text(
                                        text =
                                            stringResource(
                                                R.string.admin_settings_switch_accepting_desc
                                            ),
                                        color = Color.White.copy(alpha = 0.7f),
                                        fontSize = 12.sp,
                                    )
                                }
                                Switch(
                                    checked = draft.isAcceptingOrders,
                                    onCheckedChange = { checked ->
                                        onUpdateDraft { it.copy(isAcceptingOrders = checked) }
                                    },
                                    colors =
                                        SwitchDefaults.colors(
                                            checkedThumbColor = Color.White,
                                            checkedTrackColor = colorResource(R.color.green),
                                        ),
                                    modifier = Modifier.testTag("admin_settings_accepting_switch"),
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                OutlinedTextField(
                                    value = draft.openingTime,
                                    onValueChange = { v ->
                                        onUpdateDraft { it.copy(openingTime = v) }
                                    },
                                    label = {
                                        Text(stringResource(R.string.admin_settings_field_open))
                                    },
                                    singleLine = true,
                                    colors = adminTextFieldColors(),
                                    modifier =
                                        Modifier.weight(1f).testTag("admin_settings_open_input"),
                                )
                                OutlinedTextField(
                                    value = draft.closingTime,
                                    onValueChange = { v ->
                                        onUpdateDraft { it.copy(closingTime = v) }
                                    },
                                    label = {
                                        Text(stringResource(R.string.admin_settings_field_close))
                                    },
                                    singleLine = true,
                                    colors = adminTextFieldColors(),
                                    modifier =
                                        Modifier.weight(1f).testTag("admin_settings_close_input"),
                                )
                            }

                            Text(
                                text =
                                    stringResource(
                                        R.string.admin_settings_timezone_label,
                                        draft.timezone,
                                    ),
                                color = Color.White.copy(alpha = 0.65f),
                                fontSize = 12.sp,
                            )
                        }

                        SettingsSectionCard(
                            title = stringResource(R.string.admin_settings_section_fees)
                        ) {
                            OutlinedTextField(
                                value = draft.shippingFeeVndText,
                                onValueChange = { v ->
                                    onUpdateDraft { it.copy(shippingFeeVndText = v) }
                                },
                                label = {
                                    Text(stringResource(R.string.admin_settings_field_shipping_fee))
                                },
                                singleLine = true,
                                keyboardOptions =
                                    KeyboardOptions(keyboardType = KeyboardType.Number),
                                colors = adminTextFieldColors(),
                                modifier =
                                    Modifier.fillMaxWidth().testTag("admin_settings_ship_fee_input"),
                            )
                            OutlinedTextField(
                                value = draft.freeShippingThresholdVndText,
                                onValueChange = { v ->
                                    onUpdateDraft { it.copy(freeShippingThresholdVndText = v) }
                                },
                                label = {
                                    Text(
                                        stringResource(R.string.admin_settings_field_free_threshold)
                                    )
                                },
                                singleLine = true,
                                keyboardOptions =
                                    KeyboardOptions(keyboardType = KeyboardType.Number),
                                colors = adminTextFieldColors(),
                                modifier =
                                    Modifier.fillMaxWidth()
                                        .testTag("admin_settings_free_threshold_input"),
                            )
                            OutlinedTextField(
                                value = draft.minimumOrderVndText,
                                onValueChange = { v ->
                                    onUpdateDraft { it.copy(minimumOrderVndText = v) }
                                },
                                label = {
                                    Text(
                                        stringResource(R.string.admin_settings_field_minimum_order)
                                    )
                                },
                                singleLine = true,
                                keyboardOptions =
                                    KeyboardOptions(keyboardType = KeyboardType.Number),
                                colors = adminTextFieldColors(),
                                modifier =
                                    Modifier.fillMaxWidth()
                                        .testTag("admin_settings_min_order_input"),
                            )
                            OutlinedTextField(
                                value = draft.estimatedPreparationMinutesText,
                                onValueChange = { v ->
                                    onUpdateDraft { it.copy(estimatedPreparationMinutesText = v) }
                                },
                                label = {
                                    Text(stringResource(R.string.admin_settings_field_prep_minutes))
                                },
                                singleLine = true,
                                keyboardOptions =
                                    KeyboardOptions(keyboardType = KeyboardType.Number),
                                colors = adminTextFieldColors(),
                                modifier =
                                    Modifier.fillMaxWidth().testTag("admin_settings_prep_input"),
                            )
                        }

                        FoodAppPrimaryButton(
                            text = stringResource(R.string.admin_settings_action_save),
                            onClick = onRequestSave,
                            enabled = uiState.isOnline && !form.isSubmitting,
                            isLoading = form.isSubmitting,
                            modifier = Modifier.testTag("admin_settings_save_button"),
                        )

                        Spacer(modifier = Modifier.height(12.dp))
                    }

                    if (form.showConfirmSaveDialog) {
                        AlertDialog(
                            onDismissRequest = onDismissSaveDialog,
                            containerColor = colorResource(R.color.black3),
                            titleContentColor = Color.White,
                            textContentColor = Color.White,
                            title = {
                                Text(
                                    text = stringResource(R.string.admin_settings_confirm_title),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 17.sp,
                                )
                            },
                            text = {
                                Text(
                                    text = stringResource(R.string.admin_settings_confirm_message),
                                    color = Color.White.copy(alpha = 0.85f),
                                    fontSize = 14.sp,
                                )
                            },
                            confirmButton = {
                                Button(
                                    onClick = onConfirmSave,
                                    colors =
                                        ButtonDefaults.buttonColors(
                                            containerColor = colorResource(R.color.green),
                                            contentColor = Color.White,
                                        ),
                                    modifier =
                                        Modifier.testTag("admin_settings_confirm_save_button"),
                                ) {
                                    Text(
                                        text = stringResource(R.string.admin_menu_action_save),
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            },
                            dismissButton = {
                                TextButton(onClick = onDismissSaveDialog) {
                                    Text(
                                        text = stringResource(R.string.cart_dialog_cancel),
                                        color = Color.White,
                                    )
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsSectionCard(title: String, content: @Composable () -> Unit) {
    Surface(
        color = colorResource(R.color.black3),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = title,
                color = colorResource(R.color.orange),
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
            )
            content()
        }
    }
}
