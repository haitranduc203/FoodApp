package com.example.foodapp.feature.address

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.foodapp.R
import com.example.foodapp.core.ui.components.EmptyStateView
import com.example.foodapp.core.ui.components.ErrorStateView
import com.example.foodapp.core.ui.components.FoodAppBanner
import com.example.foodapp.core.ui.components.FoodAppInputField
import com.example.foodapp.core.ui.components.FoodAppPrimaryButton
import com.example.foodapp.core.ui.components.FoodAppScreenHeader
import com.example.foodapp.core.ui.components.LoadingStateView
import com.example.foodapp.domain.model.UserAddress

@Composable
fun AddressBookRoute(onBackClick: () -> Unit, viewModel: AddressViewModel = hiltViewModel()) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    AddressBookScreen(
        uiState = uiState,
        onBackClick = onBackClick,
        onRetryLoad = viewModel::retryLoad,
        onAddClick = viewModel::openAddDialog,
        onEditClick = viewModel::openEditDialog,
        onSetDefaultClick = viewModel::setDefaultAddress,
        onRequestDelete = viewModel::requestDeleteAddress,
        onEditorRecipientChange = viewModel::updateEditorRecipientName,
        onEditorPhoneChange = viewModel::updateEditorPhone,
        onEditorLineChange = viewModel::updateEditorAddressLine,
        onEditorNoteChange = viewModel::updateEditorNote,
        onEditorDefaultChange = viewModel::updateEditorDefault,
        onDismissEditor = viewModel::dismissEditorDialog,
        onSaveEditor = viewModel::saveAddress,
        onDismissDelete = viewModel::dismissDeleteDialog,
        onConfirmDelete = viewModel::confirmDeleteAddress,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AddressBookScreen(
    uiState: AddressBookUiState,
    onBackClick: () -> Unit,
    onRetryLoad: () -> Unit,
    onAddClick: () -> Unit,
    onEditClick: (UserAddress) -> Unit,
    onSetDefaultClick: (String) -> Unit,
    onRequestDelete: (UserAddress) -> Unit,
    onEditorRecipientChange: (String) -> Unit,
    onEditorPhoneChange: (String) -> Unit,
    onEditorLineChange: (String) -> Unit,
    onEditorNoteChange: (String) -> Unit,
    onEditorDefaultChange: (Boolean) -> Unit,
    onDismissEditor: () -> Unit,
    onSaveEditor: () -> Unit,
    onDismissDelete: () -> Unit,
    onConfirmDelete: () -> Unit,
) {
    Scaffold(
        containerColor = colorResource(R.color.black2),
        topBar = {
            FoodAppScreenHeader(
                title = stringResource(R.string.address_title),
                onBackClick = onBackClick,
                trailingContent = {
                    TextButton(
                        onClick = onAddClick,
                        enabled = !uiState.isSubmitting,
                        modifier = Modifier.testTag("address_add_button"),
                    ) {
                        Text(
                            text = stringResource(R.string.address_action_add),
                            color = colorResource(R.color.green),
                            fontWeight = FontWeight.Bold,
                        )
                    }
                },
            )
        },
    ) { paddingValues ->
        LazyColumn(
            modifier =
                Modifier.fillMaxSize()
                    .background(colorResource(R.color.black2))
                    .padding(paddingValues)
                    .navigationBarsPadding(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val messageResId = uiState.messageResId
            if (messageResId != null) {
                item(key = "address_message") {
                    FoodAppBanner(
                        message = stringResource(messageResId),
                        isError = uiState.isErrorMessage,
                        modifier = Modifier.testTag("address_message_banner"),
                    )
                }
            }

            when (val content = uiState.contentState) {
                AddressContentState.Loading -> {
                    item(key = "loading") {
                        LoadingStateView(modifier = Modifier.fillMaxWidth().height(200.dp))
                    }
                }

                is AddressContentState.Error -> {
                    item(key = "error") {
                        ErrorStateView(
                            message = stringResource(content.messageResId),
                            onRetry = onRetryLoad,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                AddressContentState.Empty -> {
                    item(key = "empty") {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            EmptyStateView(
                                message =
                                    "${stringResource(R.string.address_empty_title)}\n${stringResource(R.string.address_empty_subtitle)}",
                                modifier = Modifier.fillMaxWidth(),
                            )
                            FoodAppPrimaryButton(
                                text = stringResource(R.string.address_action_add),
                                onClick = onAddClick,
                                modifier = Modifier.testTag("address_empty_add_button"),
                            )
                        }
                    }
                }

                is AddressContentState.Content -> {
                    items(items = content.addresses, key = { it.id }) { address ->
                        AddressItemCard(
                            address = address,
                            enabled = !uiState.isSubmitting,
                            onSetDefault = { onSetDefaultClick(address.id) },
                            onEdit = { onEditClick(address) },
                            onDelete = { onRequestDelete(address) },
                        )
                    }
                }
            }
        }
    }

    val editor = uiState.editorDialog
    if (editor != null) {
        AlertDialog(
            onDismissRequest = { if (!uiState.isSubmitting) onDismissEditor() },
            containerColor = colorResource(R.color.black3),
            titleContentColor = Color.White,
            textContentColor = Color.White,
            title = {
                Text(
                    text =
                        stringResource(
                            if (editor.editingAddressId == null) {
                                R.string.address_dialog_add_title
                            } else {
                                R.string.address_dialog_edit_title
                            }
                        ),
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                )
            },
            text = {
                Column(
                    modifier =
                        Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    FoodAppInputField(
                        value = editor.recipientName,
                        onValueChange = onEditorRecipientChange,
                        label = stringResource(R.string.address_field_recipient),
                        errorText = editor.recipientNameErrorResId?.let { stringResource(it) },
                        enabled = !uiState.isSubmitting,
                        keyboardOptions =
                            KeyboardOptions(
                                capitalization = KeyboardCapitalization.Words,
                                imeAction = ImeAction.Next,
                            ),
                        fieldTestTag = "address_recipient_input",
                    )
                    FoodAppInputField(
                        value = editor.phone,
                        onValueChange = onEditorPhoneChange,
                        label = stringResource(R.string.auth_field_phone_required),
                        errorText = editor.phoneErrorResId?.let { stringResource(it) },
                        enabled = !uiState.isSubmitting,
                        keyboardOptions =
                            KeyboardOptions(
                                keyboardType = KeyboardType.Phone,
                                imeAction = ImeAction.Next,
                            ),
                        fieldTestTag = "address_phone_input",
                    )
                    FoodAppInputField(
                        value = editor.addressLine,
                        onValueChange = onEditorLineChange,
                        label = stringResource(R.string.address_field_line),
                        errorText = editor.addressLineErrorResId?.let { stringResource(it) },
                        enabled = !uiState.isSubmitting,
                        singleLine = false,
                        maxLines = 3,
                        fieldTestTag = "address_line_input",
                    )
                    FoodAppInputField(
                        value = editor.note,
                        onValueChange = onEditorNoteChange,
                        label = stringResource(R.string.address_field_note),
                        errorText = editor.noteErrorResId?.let { stringResource(it) },
                        enabled = !uiState.isSubmitting,
                        singleLine = false,
                        maxLines = 2,
                        fieldTestTag = "address_note_input",
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = editor.isDefault,
                            onCheckedChange = onEditorDefaultChange,
                            enabled = !uiState.isSubmitting,
                            colors =
                                CheckboxDefaults.colors(
                                    checkedColor = colorResource(R.color.green),
                                    uncheckedColor = Color.White.copy(alpha = 0.7f),
                                ),
                            modifier = Modifier.testTag("address_default_checkbox"),
                        )
                        Text(
                            text = stringResource(R.string.address_field_is_default),
                            color = Color.White,
                            fontSize = 14.sp,
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = onSaveEditor,
                    enabled = !uiState.isSubmitting,
                    colors =
                        ButtonDefaults.buttonColors(
                            containerColor = colorResource(R.color.green),
                            contentColor = Color.White,
                        ),
                    modifier = Modifier.testTag("address_save_button"),
                ) {
                    Text(text = stringResource(R.string.address_action_save))
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissEditor, enabled = !uiState.isSubmitting) {
                    Text(text = stringResource(R.string.cart_dialog_cancel), color = Color.White)
                }
            },
        )
    }

    val pendingDelete = uiState.pendingDeleteAddress
    if (pendingDelete != null) {
        AlertDialog(
            onDismissRequest = onDismissDelete,
            containerColor = colorResource(R.color.black3),
            titleContentColor = Color.White,
            textContentColor = Color.White,
            title = {
                Text(
                    text = stringResource(R.string.address_delete_title),
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                )
            },
            text = {
                Text(
                    text =
                        stringResource(R.string.address_delete_message, pendingDelete.addressLine),
                    color = Color.White.copy(alpha = 0.85f),
                    fontSize = 14.sp,
                )
            },
            confirmButton = {
                Button(
                    onClick = onConfirmDelete,
                    colors =
                        ButtonDefaults.buttonColors(
                            containerColor = colorResource(R.color.orange),
                            contentColor = Color.Black,
                        ),
                    modifier = Modifier.testTag("address_confirm_delete_button"),
                ) {
                    Text(
                        text = stringResource(R.string.address_action_delete),
                        fontWeight = FontWeight.Bold,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissDelete) {
                    Text(text = stringResource(R.string.cart_dialog_cancel), color = Color.White)
                }
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AddressItemCard(
    address: UserAddress,
    enabled: Boolean,
    onSetDefault: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(
        color = colorResource(R.color.black3),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth().testTag("address_card_${address.id}"),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "${address.recipientName} • ${address.phone}",
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                )
                if (address.isDefault) {
                    Text(
                        text = stringResource(R.string.address_badge_default),
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier =
                            Modifier.background(
                                    colorResource(R.color.green),
                                    RoundedCornerShape(50.dp),
                                )
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                                .testTag("address_default_badge_${address.id}"),
                    )
                }
            }
            Text(
                text = address.addressLine,
                color = Color.White.copy(alpha = 0.88f),
                fontSize = 14.sp,
            )
            if (address.note.isNotBlank()) {
                Text(
                    text = stringResource(R.string.cart_item_note_prefix, address.note),
                    color = Color.White.copy(alpha = 0.68f),
                    fontSize = 12.sp,
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (!address.isDefault) {
                    TextButton(
                        onClick = onSetDefault,
                        enabled = enabled,
                        modifier = Modifier.testTag("address_set_default_${address.id}"),
                    ) {
                        Text(
                            text = stringResource(R.string.address_action_set_default),
                            color = colorResource(R.color.green),
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
                TextButton(
                    onClick = onEdit,
                    enabled = enabled,
                    modifier = Modifier.testTag("address_edit_${address.id}"),
                ) {
                    Text(text = stringResource(R.string.address_action_edit), color = Color.White)
                }
                TextButton(
                    onClick = onDelete,
                    enabled = enabled,
                    modifier = Modifier.testTag("address_delete_${address.id}"),
                ) {
                    Text(
                        text = stringResource(R.string.address_action_delete),
                        color = colorResource(R.color.orange),
                    )
                }
            }
        }
    }
}
