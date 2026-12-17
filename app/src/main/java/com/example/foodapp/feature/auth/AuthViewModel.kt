package com.example.foodapp.feature.auth

import androidx.annotation.StringRes
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.foodapp.R
import com.example.foodapp.core.ui.toMessageResId
import com.example.foodapp.domain.model.AuthResult
import com.example.foodapp.domain.model.AuthValidators
import com.example.foodapp.domain.model.UserRole
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.repository.AuthRepository
import com.example.foodapp.domain.session.UserSessionManager
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AuthFormUiState(
    val fullName: String = "",
    val email: String = "",
    val phone: String = "",
    val password: String = "",
    val confirmPassword: String = "",
    val currentPassword: String = "",
    val newPassword: String = "",
    val confirmNewPassword: String = "",
    @get:StringRes @param:StringRes val fullNameErrorResId: Int? = null,
    @get:StringRes @param:StringRes val emailErrorResId: Int? = null,
    @get:StringRes @param:StringRes val phoneErrorResId: Int? = null,
    @get:StringRes @param:StringRes val passwordErrorResId: Int? = null,
    @get:StringRes @param:StringRes val confirmPasswordErrorResId: Int? = null,
    @get:StringRes @param:StringRes val currentPasswordErrorResId: Int? = null,
    @get:StringRes @param:StringRes val newPasswordErrorResId: Int? = null,
    @get:StringRes @param:StringRes val confirmNewPasswordErrorResId: Int? = null,
    @get:StringRes @param:StringRes val bannerErrorResId: Int? = null,
    val resetSentToEmail: String? = null,
    val isSubmitting: Boolean = false,
)

sealed interface AuthUiEvent {
    data class Authenticated(val role: UserRole) : AuthUiEvent

    data object PasswordChanged : AuthUiEvent
}

@HiltViewModel
class AuthViewModel
@Inject
constructor(
    private val authRepository: AuthRepository,
    private val userSessionManager: UserSessionManager,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val isBusy = AtomicBoolean(false)
    private val lastAuthUidRef = AtomicReference<String?>(currentAuthenticatedUid())

    // Non-sensitive form fields survive process death via SavedStateHandle; passwords never do.
    private val _uiState =
        MutableStateFlow(
            AuthFormUiState(
                fullName = savedStateHandle.get<String>(KEY_FULL_NAME).orEmpty(),
                email = savedStateHandle.get<String>(KEY_EMAIL).orEmpty(),
                phone = savedStateHandle.get<String>(KEY_PHONE).orEmpty(),
            )
        )
    val uiState: StateFlow<AuthFormUiState> = _uiState.asStateFlow()

    private val _events = Channel<AuthUiEvent>(Channel.BUFFERED)
    val events: Flow<AuthUiEvent> = _events.receiveAsFlow()

    init {
        viewModelScope.launch {
            userSessionManager.sessionState.collect { session ->
                val uid = extractAuthenticatedUid(session)
                val previous = lastAuthUidRef.getAndSet(uid)
                if (previous != null && previous != uid) {
                    _uiState.update {
                        it.copy(
                            currentPassword = "",
                            newPassword = "",
                            confirmNewPassword = "",
                            bannerErrorResId = null,
                        )
                    }
                }
            }
        }
    }

    fun updateFullName(value: String) {
        val bounded = value.take(AuthValidators.MAX_NAME_LENGTH)
        savedStateHandle[KEY_FULL_NAME] = bounded
        _uiState.update {
            it.copy(fullName = bounded, fullNameErrorResId = null, bannerErrorResId = null)
        }
    }

    fun updateEmail(value: String) {
        val bounded = value.take(AuthValidators.MAX_EMAIL_LENGTH)
        savedStateHandle[KEY_EMAIL] = bounded
        _uiState.update {
            it.copy(
                email = bounded,
                emailErrorResId = null,
                bannerErrorResId = null,
                resetSentToEmail = null,
            )
        }
    }

    fun updatePhone(value: String) {
        val bounded = value.take(AuthValidators.MAX_PHONE_LENGTH)
        savedStateHandle[KEY_PHONE] = bounded
        _uiState.update {
            it.copy(phone = bounded, phoneErrorResId = null, bannerErrorResId = null)
        }
    }

    fun updatePassword(value: String) {
        _uiState.update {
            it.copy(password = value, passwordErrorResId = null, bannerErrorResId = null)
        }
    }

    fun updateConfirmPassword(value: String) {
        _uiState.update {
            it.copy(
                confirmPassword = value,
                confirmPasswordErrorResId = null,
                bannerErrorResId = null,
            )
        }
    }

    fun updateCurrentPassword(value: String) {
        _uiState.update {
            it.copy(
                currentPassword = value,
                currentPasswordErrorResId = null,
                bannerErrorResId = null,
            )
        }
    }

    fun updateNewPassword(value: String) {
        _uiState.update {
            it.copy(newPassword = value, newPasswordErrorResId = null, bannerErrorResId = null)
        }
    }

    fun updateConfirmNewPassword(value: String) {
        _uiState.update {
            it.copy(
                confirmNewPassword = value,
                confirmNewPasswordErrorResId = null,
                bannerErrorResId = null,
            )
        }
    }

    fun submitLogin() {
        val snapshot = _uiState.value
        val emailErr =
            if (!AuthValidators.isValidEmail(snapshot.email)) {
                R.string.validation_email_invalid
            } else {
                null
            }
        val passwordErr =
            if (snapshot.password.isEmpty()) {
                R.string.validation_password_invalid
            } else {
                null
            }
        if (emailErr != null || passwordErr != null) {
            _uiState.update {
                it.copy(
                    emailErrorResId = emailErr,
                    passwordErrorResId = passwordErr,
                    bannerErrorResId = null,
                )
            }
            return
        }

        if (!isBusy.compareAndSet(false, true)) return
        _uiState.update { it.copy(isSubmitting = true, bannerErrorResId = null) }
        viewModelScope.launch {
            try {
                when (val result = userSessionManager.signIn(snapshot.email, snapshot.password)) {
                    is AuthResult.Success -> {
                        _uiState.update { it.copy(password = "", bannerErrorResId = null) }
                        _events.send(AuthUiEvent.Authenticated(result.data))
                    }
                    is AuthResult.Error -> {
                        _uiState.update {
                            it.copy(bannerErrorResId = result.error.toMessageResId())
                        }
                    }
                }
            } finally {
                isBusy.set(false)
                _uiState.update { it.copy(isSubmitting = false) }
            }
        }
    }

    fun submitRegister() {
        val snapshot = _uiState.value
        val nameErr =
            if (!AuthValidators.isValidName(snapshot.fullName)) {
                R.string.validation_name_invalid
            } else {
                null
            }
        val emailErr =
            if (!AuthValidators.isValidEmail(snapshot.email)) {
                R.string.validation_email_invalid
            } else {
                null
            }
        val phoneErr =
            if (!AuthValidators.isValidPhone(snapshot.phone, required = false)) {
                R.string.validation_phone_invalid
            } else {
                null
            }
        val passwordErr =
            if (!AuthValidators.isValidPassword(snapshot.password)) {
                R.string.validation_password_invalid
            } else {
                null
            }
        val confirmErr =
            if (snapshot.confirmPassword != snapshot.password) {
                R.string.validation_password_mismatch
            } else {
                null
            }

        if (
            nameErr != null ||
                emailErr != null ||
                phoneErr != null ||
                passwordErr != null ||
                confirmErr != null
        ) {
            _uiState.update {
                it.copy(
                    fullNameErrorResId = nameErr,
                    emailErrorResId = emailErr,
                    phoneErrorResId = phoneErr,
                    passwordErrorResId = passwordErr,
                    confirmPasswordErrorResId = confirmErr,
                    bannerErrorResId = null,
                )
            }
            return
        }

        if (!isBusy.compareAndSet(false, true)) return
        _uiState.update { it.copy(isSubmitting = true, bannerErrorResId = null) }
        viewModelScope.launch {
            try {
                val res =
                    userSessionManager.register(
                        fullName = snapshot.fullName,
                        email = snapshot.email,
                        phone = snapshot.phone,
                        password = snapshot.password,
                    )
                when (res) {
                    is AuthResult.Success -> {
                        _uiState.update {
                            it.copy(password = "", confirmPassword = "", bannerErrorResId = null)
                        }
                        _events.send(AuthUiEvent.Authenticated(res.data))
                    }
                    is AuthResult.Error -> {
                        _uiState.update { it.copy(bannerErrorResId = res.error.toMessageResId()) }
                    }
                }
            } finally {
                isBusy.set(false)
                _uiState.update { it.copy(isSubmitting = false) }
            }
        }
    }

    fun submitForgotPassword() {
        val snapshot = _uiState.value
        val normalizedEmail = AuthValidators.normalizeEmail(snapshot.email)
        if (!AuthValidators.isValidEmail(normalizedEmail)) {
            _uiState.update {
                it.copy(
                    emailErrorResId = R.string.validation_email_invalid,
                    bannerErrorResId = null,
                )
            }
            return
        }
        if (!isBusy.compareAndSet(false, true)) return
        _uiState.update {
            it.copy(isSubmitting = true, bannerErrorResId = null, resetSentToEmail = null)
        }
        viewModelScope.launch {
            try {
                when (val res = authRepository.sendPasswordResetEmail(normalizedEmail)) {
                    is AuthResult.Success -> {
                        _uiState.update {
                            it.copy(resetSentToEmail = normalizedEmail, bannerErrorResId = null)
                        }
                    }
                    is AuthResult.Error -> {
                        _uiState.update { it.copy(bannerErrorResId = res.error.toMessageResId()) }
                    }
                }
            } finally {
                isBusy.set(false)
                _uiState.update { it.copy(isSubmitting = false) }
            }
        }
    }

    fun submitChangePassword() {
        val expectedUid = currentAuthenticatedUid() ?: return
        val expectedGen = userSessionManager.currentSessionGeneration
        val snapshot = _uiState.value
        val currentErr =
            if (snapshot.currentPassword.isEmpty()) {
                R.string.validation_current_password_required
            } else {
                null
            }
        val newErr =
            when {
                !AuthValidators.isValidPassword(snapshot.newPassword) ->
                    R.string.validation_password_invalid
                snapshot.newPassword == snapshot.currentPassword ->
                    R.string.validation_new_password_same
                else -> null
            }
        val confirmErr =
            if (snapshot.confirmNewPassword != snapshot.newPassword) {
                R.string.validation_password_mismatch
            } else {
                null
            }
        if (currentErr != null || newErr != null || confirmErr != null) {
            _uiState.update {
                it.copy(
                    currentPasswordErrorResId = currentErr,
                    newPasswordErrorResId = newErr,
                    confirmNewPasswordErrorResId = confirmErr,
                    bannerErrorResId = null,
                )
            }
            return
        }

        if (!isBusy.compareAndSet(false, true)) return
        _uiState.update { it.copy(isSubmitting = true, bannerErrorResId = null) }
        viewModelScope.launch {
            try {
                if (
                    currentAuthenticatedUid() != expectedUid ||
                        userSessionManager.currentSessionGeneration != expectedGen
                ) {
                    return@launch
                }
                val res =
                    authRepository.changePassword(
                        currentPassword = snapshot.currentPassword,
                        newPassword = snapshot.newPassword,
                    )
                if (
                    currentAuthenticatedUid() != expectedUid ||
                        userSessionManager.currentSessionGeneration != expectedGen
                ) {
                    return@launch
                }
                when (res) {
                    is AuthResult.Success -> {
                        _uiState.update {
                            it.copy(
                                currentPassword = "",
                                newPassword = "",
                                confirmNewPassword = "",
                                bannerErrorResId = null,
                            )
                        }
                        _events.send(AuthUiEvent.PasswordChanged)
                    }
                    is AuthResult.Error -> {
                        _uiState.update { it.copy(bannerErrorResId = res.error.toMessageResId()) }
                    }
                }
            } finally {
                isBusy.set(false)
                _uiState.update { it.copy(isSubmitting = false) }
            }
        }
    }

    private fun extractAuthenticatedUid(session: UserSessionState): String? =
        when (session) {
            is UserSessionState.Customer -> session.user.uid
            is UserSessionState.Admin -> session.user.uid
            else -> null
        }

    private fun currentAuthenticatedUid(): String? =
        extractAuthenticatedUid(userSessionManager.sessionState.value)

    internal companion object {
        const val KEY_FULL_NAME = "auth_full_name"
        const val KEY_EMAIL = "auth_email"
        const val KEY_PHONE = "auth_phone"
    }
}
