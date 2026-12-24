package com.example.foodapp.feature.admin

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.foodapp.R
import com.example.foodapp.domain.model.AdminStoreSettingsDraft
import com.example.foodapp.domain.model.AdminWriteResult
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.StoreSettings
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.repository.FoodRepository
import com.example.foodapp.domain.session.UserSessionManager
import com.example.foodapp.domain.usecase.SaveStoreSettingsUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AdminStoreSettingsFormState(
    val draft: AdminStoreSettingsDraft? = null,
    val baseUpdatedAt: Long? = null,
    val baseSettings: StoreSettings? = null,
    val isDirty: Boolean = false,
    val hasRemoteChangeWhileEditing: Boolean = false,
    val showConfirmSaveDialog: Boolean = false,
    val formErrorResId: Int? = null,
    val isSubmitting: Boolean = false,
)

sealed interface AdminStoreSettingsUiState {
    data object Loading : AdminStoreSettingsUiState

    data object Unauthorized : AdminStoreSettingsUiState

    data class Error(@param:StringRes val messageResId: Int) : AdminStoreSettingsUiState

    data class Content(
        val adminUid: String,
        val sessionGeneration: Long,
        val serverSettings: StoreSettings,
        val formState: AdminStoreSettingsFormState,
        val isOnline: Boolean,
    ) : AdminStoreSettingsUiState
}

@HiltViewModel
class AdminStoreSettingsViewModel
@Inject
constructor(
    private val foodRepository: FoodRepository,
    private val userSessionManager: UserSessionManager,
    private val saveStoreSettingsUseCase: SaveStoreSettingsUseCase,
) : ViewModel() {

    private val _formState = MutableStateFlow(AdminStoreSettingsFormState())
    private val _messages = MutableSharedFlow<Int>(extraBufferCapacity = 8)
    val messages: SharedFlow<Int> = _messages.asSharedFlow()

    private var boundAdminUid: String? = null
    private var boundSessionGeneration: Long = -1L

    init {
        viewModelScope.launch {
            combine(userSessionManager.sessionState, userSessionManager.sessionGenerationFlow) {
                    session,
                    gen ->
                    session to gen
                }
                .collect { (session, gen) ->
                    val adminUid = (session as? UserSessionState.Admin)?.user?.uid
                    if (
                        adminUid == null ||
                            (boundAdminUid != null &&
                                (boundAdminUid != adminUid || boundSessionGeneration != gen))
                    ) {
                        _formState.value = AdminStoreSettingsFormState()
                    }
                    boundAdminUid = adminUid
                    boundSessionGeneration = if (adminUid != null) gen else -1L
                }
        }

        viewModelScope.launch {
            foodRepository.storeSettingsState.collect { stream ->
                val settings = (stream as? DataStreamState.Success)?.data ?: return@collect
                _formState.update { current ->
                    when {
                        current.draft == null ->
                            AdminStoreSettingsFormState(
                                draft = settings.toDraft(),
                                baseUpdatedAt = settings.updatedAt,
                                baseSettings = settings,
                                isDirty = false,
                                hasRemoteChangeWhileEditing = false,
                            )
                        !current.isDirty ->
                            current.copy(
                                draft = settings.toDraft(),
                                baseUpdatedAt = settings.updatedAt,
                                baseSettings = settings,
                                hasRemoteChangeWhileEditing = false,
                            )
                        hasRemoteSettingsChanged(settings, current) ->
                            // P2-02: Cancel any open confirmation dialog immediately so stale
                            // confirmation cannot silently overwrite concurrent Admin changes.
                            current.copy(
                                hasRemoteChangeWhileEditing = true,
                                showConfirmSaveDialog = false,
                            )
                        else -> current
                    }
                }
            }
        }
    }

    val uiState: StateFlow<AdminStoreSettingsUiState> =
        combine(
                userSessionManager.sessionState,
                userSessionManager.sessionGenerationFlow,
                foodRepository.storeSettingsState,
                foodRepository.isRtdbConnected,
                _formState,
            ) { session, gen, settingsState, isOnline, form ->
                val adminSession = session as? UserSessionState.Admin
                if (adminSession == null) {
                    return@combine AdminStoreSettingsUiState.Unauthorized
                }
                when (settingsState) {
                    DataStreamState.Loading -> AdminStoreSettingsUiState.Loading
                    is DataStreamState.Error ->
                        AdminStoreSettingsUiState.Error(R.string.error_load_store_settings)
                    is DataStreamState.Success -> {
                        val settings =
                            settingsState.data
                                ?: return@combine AdminStoreSettingsUiState.Error(
                                    R.string.error_load_store_settings
                                )
                        val effectiveForm =
                            if (form.draft == null) {
                                form.copy(
                                    draft = settings.toDraft(),
                                    baseUpdatedAt = settings.updatedAt,
                                    baseSettings = settings,
                                )
                            } else {
                                form
                            }
                        AdminStoreSettingsUiState.Content(
                            adminUid = adminSession.user.uid,
                            sessionGeneration = gen,
                            serverSettings = settings,
                            formState = effectiveForm,
                            isOnline = isOnline,
                        )
                    }
                }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000L),
                initialValue = AdminStoreSettingsUiState.Loading,
            )

    fun retryLoad() {
        foodRepository.retryStoreSettings()
    }

    fun updateDraft(transform: (AdminStoreSettingsDraft) -> AdminStoreSettingsDraft) {
        if (currentVerifiedAdmin() == null) return
        _formState.update { state ->
            val serverSettings =
                (foodRepository.storeSettingsState.value as? DataStreamState.Success)?.data
            val current = state.draft ?: serverSettings?.toDraft() ?: return@update state
            state.copy(
                draft = transform(current),
                baseUpdatedAt = state.baseUpdatedAt ?: serverSettings?.updatedAt,
                baseSettings = state.baseSettings ?: serverSettings,
                isDirty = true,
                formErrorResId = null,
            )
        }
    }

    fun reloadFromServer() {
        val settings =
            (foodRepository.storeSettingsState.value as? DataStreamState.Success)?.data ?: return
        _formState.value =
            AdminStoreSettingsFormState(
                draft = settings.toDraft(),
                baseUpdatedAt = settings.updatedAt,
                baseSettings = settings,
                isDirty = false,
                hasRemoteChangeWhileEditing = false,
            )
    }

    fun requestSaveConfirmation() {
        if (currentVerifiedAdmin() == null) return
        val currentForm = _formState.value
        if (currentForm.isSubmitting) return
        val latestServer =
            (foodRepository.storeSettingsState.value as? DataStreamState.Success)?.data
        if (
            currentForm.hasRemoteChangeWhileEditing ||
                (latestServer != null && hasRemoteSettingsChanged(latestServer, currentForm))
        ) {
            _formState.update {
                it.copy(
                    hasRemoteChangeWhileEditing = true,
                    showConfirmSaveDialog = false,
                    formErrorResId = R.string.admin_write_error_conflict,
                )
            }
            return
        }
        _formState.update { it.copy(showConfirmSaveDialog = true, formErrorResId = null) }
    }

    fun dismissSaveConfirmation() {
        _formState.update { it.copy(showConfirmSaveDialog = false) }
    }

    fun confirmSave() {
        val currentForm = _formState.value
        val draft = currentForm.draft ?: return
        if (currentForm.isSubmitting) return
        val (uid, gen) =
            currentVerifiedAdmin()
                ?: run {
                    _formState.value = AdminStoreSettingsFormState()
                    _messages.tryEmit(R.string.admin_write_error_unauthorized)
                    return
                }
        val latestServer =
            (foodRepository.storeSettingsState.value as? DataStreamState.Success)?.data
        if (
            currentForm.hasRemoteChangeWhileEditing ||
                (latestServer != null && hasRemoteSettingsChanged(latestServer, currentForm))
        ) {
            _formState.update {
                it.copy(
                    showConfirmSaveDialog = false,
                    hasRemoteChangeWhileEditing = true,
                    formErrorResId = R.string.admin_write_error_conflict,
                )
            }
            return
        }
        val draftWithBase =
            draft.copy(
                baseUpdatedAt = currentForm.baseUpdatedAt,
                baseSettings = currentForm.baseSettings,
            )
        _formState.update {
            it.copy(showConfirmSaveDialog = false, isSubmitting = true, formErrorResId = null)
        }
        viewModelScope.launch {
            val result =
                saveStoreSettingsUseCase(
                    draft = draftWithBase,
                    expectedActorUid = uid,
                    expectedSessionGeneration = gen,
                )
            if (!isSameAdminSession(uid, gen)) {
                _formState.value = AdminStoreSettingsFormState()
                return@launch
            }
            when (result) {
                is AdminWriteResult.Success -> {
                    val refreshedServer =
                        (foodRepository.storeSettingsState.value as? DataStreamState.Success)?.data
                    _formState.update {
                        it.copy(
                            isSubmitting = false,
                            isDirty = false,
                            hasRemoteChangeWhileEditing = false,
                            baseUpdatedAt = refreshedServer?.updatedAt ?: it.baseUpdatedAt,
                            baseSettings = refreshedServer ?: it.baseSettings,
                            formErrorResId = null,
                        )
                    }
                    _messages.tryEmit(R.string.admin_settings_saved)
                }
                is AdminWriteResult.ValidationError -> {
                    _formState.update {
                        it.copy(isSubmitting = false, formErrorResId = result.messageResId)
                    }
                }
                is AdminWriteResult.Conflict -> {
                    _formState.update {
                        it.copy(
                            isSubmitting = false,
                            hasRemoteChangeWhileEditing = true,
                            showConfirmSaveDialog = false,
                            formErrorResId = result.messageResId,
                        )
                    }
                }
                AdminWriteResult.Unauthorized -> {
                    _formState.value = AdminStoreSettingsFormState()
                    _messages.tryEmit(R.string.admin_write_error_unauthorized)
                }
                AdminWriteResult.NetworkError -> {
                    _formState.update {
                        it.copy(
                            isSubmitting = false,
                            formErrorResId = R.string.admin_write_error_network,
                        )
                    }
                }
                is AdminWriteResult.StorageError -> {
                    _formState.update {
                        it.copy(
                            isSubmitting = false,
                            formErrorResId = R.string.admin_write_error_generic,
                        )
                    }
                }
            }
        }
    }

    private fun currentVerifiedAdmin(): Pair<String, Long>? {
        val admin = userSessionManager.sessionState.value as? UserSessionState.Admin ?: return null
        return admin.user.uid to userSessionManager.currentSessionGeneration
    }

    private fun isSameAdminSession(expectedUid: String, expectedGen: Long): Boolean {
        val admin = userSessionManager.sessionState.value as? UserSessionState.Admin ?: return false
        return admin.user.uid == expectedUid &&
            userSessionManager.currentSessionGeneration == expectedGen
    }

    private fun hasRemoteSettingsChanged(
        remote: StoreSettings,
        form: AdminStoreSettingsFormState,
    ): Boolean {
        val base = form.baseSettings
        if (base != null) {
            return remote.storeName != base.storeName ||
                remote.address != base.address ||
                remote.phone != base.phone ||
                remote.isAcceptingOrders != base.isAcceptingOrders ||
                remote.openingTime != base.openingTime ||
                remote.closingTime != base.closingTime ||
                remote.timezone != base.timezone ||
                remote.shippingFeeVnd != base.shippingFeeVnd ||
                remote.freeShippingThresholdVnd != base.freeShippingThresholdVnd ||
                remote.minimumOrderVnd != base.minimumOrderVnd ||
                remote.estimatedPreparationMinutes != base.estimatedPreparationMinutes
        }
        return form.baseUpdatedAt != null && remote.updatedAt != form.baseUpdatedAt
    }

    private fun StoreSettings.toDraft(): AdminStoreSettingsDraft =
        AdminStoreSettingsDraft(
            storeName = storeName,
            address = address,
            phone = phone,
            openingTime = openingTime,
            closingTime = closingTime,
            timezone = timezone,
            isAcceptingOrders = isAcceptingOrders,
            shippingFeeVndText = shippingFeeVnd.toString(),
            freeShippingThresholdVndText = freeShippingThresholdVnd.toString(),
            minimumOrderVndText = minimumOrderVnd.toString(),
            estimatedPreparationMinutesText = estimatedPreparationMinutes.toString(),
            baseUpdatedAt = updatedAt,
            baseSettings = this,
        )
}
