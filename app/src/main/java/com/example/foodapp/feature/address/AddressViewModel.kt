package com.example.foodapp.feature.address

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.foodapp.R
import com.example.foodapp.core.ui.toMessageResId
import com.example.foodapp.domain.model.AuthResult
import com.example.foodapp.domain.model.AuthValidators
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.UserAddress
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.repository.UserRepository
import com.example.foodapp.domain.session.UserSessionManager
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AddressEditorDialogState(
    val editingAddressId: String? = null,
    val recipientName: String = "",
    val phone: String = "",
    val addressLine: String = "",
    val note: String = "",
    val isDefault: Boolean = false,
    @get:StringRes @param:StringRes val recipientNameErrorResId: Int? = null,
    @get:StringRes @param:StringRes val phoneErrorResId: Int? = null,
    @get:StringRes @param:StringRes val addressLineErrorResId: Int? = null,
    @get:StringRes @param:StringRes val noteErrorResId: Int? = null,
)

sealed interface AddressContentState {
    data object Loading : AddressContentState

    data object Empty : AddressContentState

    data class Error(@get:StringRes @param:StringRes val messageResId: Int) : AddressContentState

    data class Content(val addresses: List<UserAddress>) : AddressContentState
}

data class AddressBookUiState(
    val contentState: AddressContentState = AddressContentState.Loading,
    val editorDialog: AddressEditorDialogState? = null,
    val pendingDeleteAddress: UserAddress? = null,
    val isSubmitting: Boolean = false,
    @get:StringRes @param:StringRes val messageResId: Int? = null,
    val isErrorMessage: Boolean = false,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class AddressViewModel
@Inject
constructor(
    private val userSessionManager: UserSessionManager,
    private val userRepository: UserRepository,
) : ViewModel() {

    private data class SessionStamp(val uid: String, val generation: Long)

    private data class LocalAddressState(
        val ownerStamp: SessionStamp? = null,
        val editorDialog: AddressEditorDialogState? = null,
        val pendingDeleteAddress: UserAddress? = null,
        val isSubmitting: Boolean = false,
        @get:StringRes val messageResId: Int? = null,
        val isErrorMessage: Boolean = false,
    )

    private val retryTrigger = MutableStateFlow(0L)
    private val localState =
        MutableStateFlow(LocalAddressState(ownerStamp = currentCustomerStamp()))
    private val activeStampRef = AtomicReference<SessionStamp?>(currentCustomerStamp())
    private val loadedAddressesRef = AtomicReference<Pair<SessionStamp, List<UserAddress>>?>(null)
    private val isBusy = AtomicBoolean(false)
    @Volatile private var activeOperationJob: Job? = null

    init {
        // Eagerly clear drafts, dialogs, and cancel in-flight operations on EVERY session change
        // even when no UI is collecting uiState (prevents stale callback cross-account writes).
        viewModelScope.launch {
            userSessionManager.sessionState.collect { session ->
                val nextStamp = extractCustomerStamp(session)
                if (activeStampRef.getAndSet(nextStamp) != nextStamp) {
                    resetForSessionChange(nextStamp)
                }
            }
        }
    }

    private val customerStampFlow =
        userSessionManager.sessionState
            .map { session -> extractCustomerStamp(session) }
            .distinctUntilChanged()

    private val addressesStreamFlow =
        combine(customerStampFlow, retryTrigger) { stamp, _ -> stamp }
            .flatMapLatest { stamp ->
                if (stamp == null) {
                    loadedAddressesRef.set(null)
                    flowOf(DataStreamState.Loading)
                } else {
                    userRepository.observeAddresses(stamp.uid).map { stream ->
                        if (stream is DataStreamState.Success && isStampStillCurrent(stamp)) {
                            loadedAddressesRef.set(stamp to stream.data)
                        }
                        stream
                    }
                }
            }

    val uiState: StateFlow<AddressBookUiState> =
        combine(customerStampFlow, addressesStreamFlow, localState) { stamp, stream, local ->
                val safeLocal =
                    if (stamp != null && local.ownerStamp == stamp) local
                    else LocalAddressState(ownerStamp = stamp)
                val content =
                    when (stream) {
                        is DataStreamState.Loading -> AddressContentState.Loading
                        is DataStreamState.Error ->
                            AddressContentState.Error(R.string.address_error_load)
                        is DataStreamState.Success ->
                            if (stream.data.isEmpty()) AddressContentState.Empty
                            else AddressContentState.Content(stream.data)
                    }
                AddressBookUiState(
                    contentState = content,
                    editorDialog = safeLocal.editorDialog,
                    pendingDeleteAddress = safeLocal.pendingDeleteAddress,
                    isSubmitting = safeLocal.isSubmitting,
                    messageResId = safeLocal.messageResId,
                    isErrorMessage = safeLocal.isErrorMessage,
                )
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = AddressBookUiState(),
            )

    fun retryLoad() {
        retryTrigger.update { it + 1L }
    }

    fun openAddDialog() {
        val stamp = currentCustomerStamp() ?: return
        val session = userSessionManager.sessionState.value as? UserSessionState.Customer ?: return
        val loadedForStamp = loadedAddressesRef.get()?.takeIf { it.first == stamp }?.second
        val existingCount = loadedForStamp?.size ?: 0
        localState.update { state ->
            val base =
                if (state.ownerStamp == stamp) state else LocalAddressState(ownerStamp = stamp)
            base.copy(
                ownerStamp = stamp,
                messageResId = null,
                editorDialog =
                    AddressEditorDialogState(
                        editingAddressId = null,
                        recipientName = session.profile?.fullName.orEmpty(),
                        phone = session.profile?.phone.orEmpty(),
                        isDefault = existingCount == 0,
                    ),
            )
        }
    }

    fun openEditDialog(address: UserAddress) {
        val stamp = currentCustomerStamp() ?: return
        localState.update { state ->
            val base =
                if (state.ownerStamp == stamp) state else LocalAddressState(ownerStamp = stamp)
            base.copy(
                ownerStamp = stamp,
                messageResId = null,
                editorDialog =
                    AddressEditorDialogState(
                        editingAddressId = address.id,
                        recipientName = address.recipientName,
                        phone = address.phone,
                        addressLine = address.addressLine,
                        note = address.note,
                        isDefault = address.isDefault,
                    ),
            )
        }
    }

    fun updateEditorRecipientName(value: String) {
        updateEditor {
            it.copy(
                recipientName = value.take(AuthValidators.MAX_NAME_LENGTH),
                recipientNameErrorResId = null,
            )
        }
    }

    fun updateEditorPhone(value: String) {
        updateEditor {
            it.copy(phone = value.take(AuthValidators.MAX_PHONE_LENGTH), phoneErrorResId = null)
        }
    }

    fun updateEditorAddressLine(value: String) {
        updateEditor {
            it.copy(
                addressLine = value.take(AuthValidators.MAX_ADDRESS_LINE_LENGTH),
                addressLineErrorResId = null,
            )
        }
    }

    fun updateEditorNote(value: String) {
        updateEditor {
            it.copy(
                note = value.take(AuthValidators.MAX_ADDRESS_NOTE_LENGTH),
                noteErrorResId = null,
            )
        }
    }

    fun updateEditorDefault(isDefault: Boolean) {
        updateEditor { it.copy(isDefault = isDefault) }
    }

    fun dismissEditorDialog() {
        val stamp = currentCustomerStamp()
        localState.update { state ->
            if (state.ownerStamp != stamp) LocalAddressState(ownerStamp = stamp)
            else state.copy(editorDialog = null)
        }
    }

    fun saveAddress() {
        val stamp = currentCustomerStamp() ?: return
        val localSnapshot = localState.value
        if (localSnapshot.ownerStamp != stamp) {
            // Stale form belongs to a previous user/session generation — discard, never relabel!
            resetForSessionChange(stamp)
            return
        }
        val dialog = localSnapshot.editorDialog ?: return

        val nameErr =
            if (!AuthValidators.isValidName(dialog.recipientName)) {
                R.string.validation_name_invalid
            } else {
                null
            }
        val phoneErr =
            if (!AuthValidators.isValidPhone(dialog.phone, required = true)) {
                R.string.validation_phone_invalid
            } else {
                null
            }
        val lineErr =
            if (!AuthValidators.isValidAddressLine(dialog.addressLine)) {
                R.string.validation_address_line_invalid
            } else {
                null
            }
        val noteErr =
            if (!AuthValidators.isValidAddressNote(dialog.note)) {
                R.string.validation_note_too_long
            } else {
                null
            }
        if (nameErr != null || phoneErr != null || lineErr != null || noteErr != null) {
            updateEditorForStamp(stamp) {
                it.copy(
                    recipientNameErrorResId = nameErr,
                    phoneErrorResId = phoneErr,
                    addressLineErrorResId = lineErr,
                    noteErrorResId = noteErr,
                )
            }
            return
        }

        if (!isBusy.compareAndSet(false, true)) return
        if (!isStampStillCurrent(stamp) || localState.value.ownerStamp != stamp) {
            isBusy.set(false)
            return
        }
        localState.update { state ->
            if (state.ownerStamp != stamp) state
            else state.copy(isSubmitting = true, messageResId = null)
        }
        activeOperationJob =
            viewModelScope.launch {
                try {
                    if (!isStampStillCurrent(stamp)) return@launch
                    val address =
                        UserAddress(
                            id = dialog.editingAddressId.orEmpty(),
                            recipientName = dialog.recipientName.trim(),
                            phone = dialog.phone.trim(),
                            addressLine = dialog.addressLine.trim(),
                            note = dialog.note.trim(),
                            isDefault = dialog.isDefault,
                        )
                    when (val res = userRepository.saveAddress(stamp.uid, address)) {
                        is AuthResult.Success -> {
                            if (isStampStillCurrent(stamp)) {
                                localState.update { state ->
                                    if (state.ownerStamp != stamp) state
                                    else
                                        state.copy(
                                            editorDialog = null,
                                            messageResId = R.string.address_saved_message,
                                            isErrorMessage = false,
                                        )
                                }
                            }
                        }
                        is AuthResult.Error -> {
                            if (isStampStillCurrent(stamp)) {
                                localState.update { state ->
                                    if (state.ownerStamp != stamp) state
                                    else
                                        state.copy(
                                            messageResId = res.error.toMessageResId(),
                                            isErrorMessage = true,
                                        )
                                }
                            }
                        }
                    }
                } finally {
                    if (isStampStillCurrent(stamp)) {
                        isBusy.set(false)
                        localState.update { state ->
                            if (state.ownerStamp != stamp) state
                            else state.copy(isSubmitting = false)
                        }
                    }
                }
            }
    }

    fun setDefaultAddress(addressId: String) {
        val stamp = currentCustomerStamp() ?: return
        val loadedForStamp = loadedAddressesRef.get()
        if (
            loadedForStamp != null &&
                loadedForStamp.first == stamp &&
                loadedForStamp.second.none { it.id == addressId }
        ) {
            return
        }
        if (!isBusy.compareAndSet(false, true)) return
        if (!isStampStillCurrent(stamp)) {
            isBusy.set(false)
            return
        }
        localState.update { state ->
            val base =
                if (state.ownerStamp == stamp) state else LocalAddressState(ownerStamp = stamp)
            base.copy(isSubmitting = true, messageResId = null)
        }
        activeOperationJob =
            viewModelScope.launch {
                try {
                    if (!isStampStillCurrent(stamp)) return@launch
                    when (val res = userRepository.setDefaultAddress(stamp.uid, addressId)) {
                        is AuthResult.Success -> {
                            if (isStampStillCurrent(stamp)) {
                                localState.update { state ->
                                    if (state.ownerStamp != stamp) state
                                    else
                                        state.copy(
                                            messageResId = R.string.address_default_updated_message,
                                            isErrorMessage = false,
                                        )
                                }
                            }
                        }
                        is AuthResult.Error -> {
                            if (isStampStillCurrent(stamp)) {
                                localState.update { state ->
                                    if (state.ownerStamp != stamp) state
                                    else
                                        state.copy(
                                            messageResId = res.error.toMessageResId(),
                                            isErrorMessage = true,
                                        )
                                }
                            }
                        }
                    }
                } finally {
                    if (isStampStillCurrent(stamp)) {
                        isBusy.set(false)
                        localState.update { state ->
                            if (state.ownerStamp != stamp) state
                            else state.copy(isSubmitting = false)
                        }
                    }
                }
            }
    }

    fun requestDeleteAddress(address: UserAddress) {
        val stamp = currentCustomerStamp() ?: return
        localState.update { state ->
            val base =
                if (state.ownerStamp == stamp) state else LocalAddressState(ownerStamp = stamp)
            base.copy(ownerStamp = stamp, pendingDeleteAddress = address)
        }
    }

    fun dismissDeleteDialog() {
        val stamp = currentCustomerStamp()
        localState.update { state ->
            if (state.ownerStamp != stamp) LocalAddressState(ownerStamp = stamp)
            else state.copy(pendingDeleteAddress = null)
        }
    }

    fun confirmDeleteAddress() {
        val stamp = currentCustomerStamp() ?: return
        val localSnapshot = localState.value
        if (localSnapshot.ownerStamp != stamp) {
            resetForSessionChange(stamp)
            return
        }
        val target = localSnapshot.pendingDeleteAddress ?: return
        if (!isBusy.compareAndSet(false, true)) return
        if (!isStampStillCurrent(stamp) || localState.value.ownerStamp != stamp) {
            isBusy.set(false)
            return
        }
        localState.update { state ->
            if (state.ownerStamp != stamp) state
            else state.copy(pendingDeleteAddress = null, isSubmitting = true, messageResId = null)
        }
        activeOperationJob =
            viewModelScope.launch {
                try {
                    if (!isStampStillCurrent(stamp)) return@launch
                    when (val res = userRepository.deleteAddress(stamp.uid, target.id)) {
                        is AuthResult.Success -> {
                            if (isStampStillCurrent(stamp)) {
                                localState.update { state ->
                                    if (state.ownerStamp != stamp) state
                                    else
                                        state.copy(
                                            messageResId = R.string.address_deleted_message,
                                            isErrorMessage = false,
                                        )
                                }
                            }
                        }
                        is AuthResult.Error -> {
                            if (isStampStillCurrent(stamp)) {
                                localState.update { state ->
                                    if (state.ownerStamp != stamp) state
                                    else
                                        state.copy(
                                            messageResId = res.error.toMessageResId(),
                                            isErrorMessage = true,
                                        )
                                }
                            }
                        }
                    }
                } finally {
                    if (isStampStillCurrent(stamp)) {
                        isBusy.set(false)
                        localState.update { state ->
                            if (state.ownerStamp != stamp) state
                            else state.copy(isSubmitting = false)
                        }
                    }
                }
            }
    }

    fun dismissMessage() {
        val stamp = currentCustomerStamp()
        localState.update { state ->
            if (state.ownerStamp != stamp) LocalAddressState(ownerStamp = stamp)
            else state.copy(messageResId = null, isErrorMessage = false)
        }
    }

    private fun extractCustomerStamp(session: UserSessionState): SessionStamp? =
        (session as? UserSessionState.Customer)?.let {
            SessionStamp(
                uid = it.user.uid,
                generation = userSessionManager.currentSessionGeneration,
            )
        }

    private fun currentCustomerStamp(): SessionStamp? =
        extractCustomerStamp(userSessionManager.sessionState.value)

    private fun isStampStillCurrent(expected: SessionStamp): Boolean =
        currentCustomerStamp() == expected

    private fun resetForSessionChange(nextStamp: SessionStamp?) {
        activeOperationJob?.cancel()
        activeOperationJob = null
        isBusy.set(false)
        loadedAddressesRef.set(null)
        localState.value = LocalAddressState(ownerStamp = nextStamp)
    }

    private fun updateEditor(transform: (AddressEditorDialogState) -> AddressEditorDialogState) {
        val stamp = currentCustomerStamp() ?: return
        updateEditorForStamp(stamp, transform)
    }

    private fun updateEditorForStamp(
        stamp: SessionStamp,
        transform: (AddressEditorDialogState) -> AddressEditorDialogState,
    ) {
        localState.update { state ->
            if (state.ownerStamp != stamp) {
                return@update LocalAddressState(ownerStamp = stamp)
            }
            val current = state.editorDialog ?: return@update state
            state.copy(editorDialog = transform(current))
        }
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
