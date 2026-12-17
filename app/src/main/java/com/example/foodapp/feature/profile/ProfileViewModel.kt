package com.example.foodapp.feature.profile

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.foodapp.R
import com.example.foodapp.core.ui.toMessageResId
import com.example.foodapp.domain.model.AuthResult
import com.example.foodapp.domain.model.AuthValidators
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.UserProfile
import com.example.foodapp.domain.model.UserRole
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

data class ProfileUiState(
    val isGuest: Boolean = true,
    val uid: String = "",
    val email: String = "",
    val role: UserRole? = null,
    val isProfileLoading: Boolean = false,
    val isProfileLoadError: Boolean = false,
    val isProfileSyncPending: Boolean = false,
    val fullNameInput: String = "",
    val phoneInput: String = "",
    @get:StringRes @param:StringRes val fullNameErrorResId: Int? = null,
    @get:StringRes @param:StringRes val phoneErrorResId: Int? = null,
    val isSaving: Boolean = false,
    val isSigningOut: Boolean = false,
    val showSignOutConfirm: Boolean = false,
    @get:StringRes @param:StringRes val messageResId: Int? = null,
    val isErrorMessage: Boolean = false,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ProfileViewModel
@Inject
constructor(
    private val userSessionManager: UserSessionManager,
    private val userRepository: UserRepository,
) : ViewModel() {

    private data class SessionStamp(val uid: String, val role: UserRole, val generation: Long)

    private data class LocalFormState(
        val ownerStamp: SessionStamp? = null,
        val fullNameInput: String = "",
        val phoneInput: String = "",
        val isDirty: Boolean = false,
        @get:StringRes val fullNameErrorResId: Int? = null,
        @get:StringRes val phoneErrorResId: Int? = null,
        val isSaving: Boolean = false,
        val isSigningOut: Boolean = false,
        val showSignOutConfirm: Boolean = false,
        @get:StringRes val messageResId: Int? = null,
        val isErrorMessage: Boolean = false,
    )

    private val retryProfileTrigger = MutableStateFlow(0L)
    private val localState =
        MutableStateFlow(LocalFormState(ownerStamp = currentAuthenticatedStamp()))
    private val activeStampRef = AtomicReference<SessionStamp?>(currentAuthenticatedStamp())
    private val latestRemoteProfileRef = AtomicReference<Pair<SessionStamp, UserProfile?>?>(null)
    private val isBusy = AtomicBoolean(false)
    @Volatile private var activeOperationJob: Job? = null

    init {
        // Eagerly scrub form drafts, dialogs, and cancel in-flight mutations on EVERY session
        // change — even when UI stops collecting uiState beyond WhileSubscribed timeout.
        viewModelScope.launch {
            userSessionManager.sessionState.collect { session ->
                val nextStamp = extractAuthenticatedStamp(session)
                if (activeStampRef.getAndSet(nextStamp) != nextStamp) {
                    resetForSessionChange(nextStamp)
                }
            }
        }
    }

    private val authenticatedStampFlow =
        userSessionManager.sessionState
            .map { session -> extractAuthenticatedStamp(session) }
            .distinctUntilChanged()

    private val remoteProfileFlow =
        combine(authenticatedStampFlow, retryProfileTrigger) { stamp, _ -> stamp }
            .flatMapLatest { stamp ->
                if (stamp == null) {
                    latestRemoteProfileRef.set(null)
                    flowOf(DataStreamState.Success(null))
                } else {
                    userRepository.observeUserProfile(stamp.uid).map { stream ->
                        if (stream is DataStreamState.Success && isStampStillCurrent(stamp)) {
                            latestRemoteProfileRef.set(stamp to stream.data)
                        }
                        stream
                    }
                }
            }

    val uiState: StateFlow<ProfileUiState> =
        combine(userSessionManager.sessionState, remoteProfileFlow, localState) {
                session,
                profileStream,
                local ->
                val activeStamp = extractAuthenticatedStamp(session)
                when (session) {
                    is UserSessionState.Customer,
                    is UserSessionState.Admin -> {
                        val stamp = activeStamp ?: return@combine ProfileUiState(isGuest = true)
                        val user =
                            when (session) {
                                is UserSessionState.Customer -> session.user
                                is UserSessionState.Admin -> session.user
                                else -> error("Unreachable")
                            }
                        val cachedProfile =
                            when (session) {
                                is UserSessionState.Customer -> session.profile
                                is UserSessionState.Admin -> session.profile
                                else -> null
                            }
                        val isSyncPending =
                            (session as? UserSessionState.Customer)?.isProfileSyncPending == true
                        val remoteProfile =
                            (profileStream as? DataStreamState.Success)?.data ?: cachedProfile
                        val safeLocal =
                            if (local.ownerStamp == stamp) local
                            else LocalFormState(ownerStamp = stamp)
                        val resolvedName =
                            if (safeLocal.isDirty) safeLocal.fullNameInput
                            else remoteProfile?.fullName ?: user.displayName.orEmpty()
                        val resolvedPhone =
                            if (safeLocal.isDirty) safeLocal.phoneInput
                            else remoteProfile?.phone.orEmpty()

                        ProfileUiState(
                            isGuest = false,
                            uid = user.uid,
                            email = remoteProfile?.email ?: user.email,
                            role = stamp.role,
                            isProfileLoading =
                                profileStream is DataStreamState.Loading && remoteProfile == null,
                            isProfileLoadError =
                                profileStream is DataStreamState.Error && remoteProfile == null,
                            isProfileSyncPending = isSyncPending,
                            fullNameInput = resolvedName,
                            phoneInput = resolvedPhone,
                            fullNameErrorResId = safeLocal.fullNameErrorResId,
                            phoneErrorResId = safeLocal.phoneErrorResId,
                            isSaving = safeLocal.isSaving,
                            isSigningOut = safeLocal.isSigningOut,
                            showSignOutConfirm = safeLocal.showSignOutConfirm,
                            messageResId = safeLocal.messageResId,
                            isErrorMessage = safeLocal.isErrorMessage,
                        )
                    }
                    else -> ProfileUiState(isGuest = true)
                }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = ProfileUiState(),
            )

    fun updateFullName(value: String) {
        val stamp = currentAuthenticatedStamp() ?: return
        val bounded = value.take(AuthValidators.MAX_NAME_LENGTH)
        val fallbackPhone = currentResolvedProfile(stamp)?.phone.orEmpty()
        localState.update { state ->
            val sameOwner = state.ownerStamp == stamp
            val base = if (sameOwner) state else LocalFormState(ownerStamp = stamp)
            base.copy(
                ownerStamp = stamp,
                fullNameInput = bounded,
                phoneInput = if (base.isDirty) base.phoneInput else fallbackPhone,
                isDirty = true,
                fullNameErrorResId = null,
                messageResId = null,
            )
        }
    }

    fun updatePhone(value: String) {
        val stamp = currentAuthenticatedStamp() ?: return
        val bounded = value.take(AuthValidators.MAX_PHONE_LENGTH)
        val fallbackName = currentResolvedName(stamp)
        localState.update { state ->
            val sameOwner = state.ownerStamp == stamp
            val base = if (sameOwner) state else LocalFormState(ownerStamp = stamp)
            base.copy(
                ownerStamp = stamp,
                fullNameInput = if (base.isDirty) base.fullNameInput else fallbackName,
                phoneInput = bounded,
                isDirty = true,
                phoneErrorResId = null,
                messageResId = null,
            )
        }
    }

    fun saveProfile() {
        val stamp = currentAuthenticatedStamp() ?: return
        val localSnapshot = localState.value
        if (localSnapshot.ownerStamp != stamp) {
            // Stale form belongs to a prior account/session generation — discard and abort!
            resetForSessionChange(stamp)
            return
        }
        val sessionEmail = currentSessionEmail(stamp)
        if (sessionEmail.isBlank()) return
        val fullNameInput =
            if (localSnapshot.isDirty) localSnapshot.fullNameInput else currentResolvedName(stamp)
        val phoneInput =
            if (localSnapshot.isDirty) localSnapshot.phoneInput
            else currentResolvedProfile(stamp)?.phone.orEmpty()

        val nameErr =
            if (!AuthValidators.isValidName(fullNameInput)) {
                R.string.validation_name_invalid
            } else {
                null
            }
        val phoneErr =
            if (!AuthValidators.isValidPhone(phoneInput, required = false)) {
                R.string.validation_phone_invalid
            } else {
                null
            }
        if (nameErr != null || phoneErr != null) {
            localState.update { state ->
                if (state.ownerStamp != stamp) state
                else
                    state.copy(
                        fullNameInput = fullNameInput,
                        phoneInput = phoneInput,
                        isDirty = true,
                        fullNameErrorResId = nameErr,
                        phoneErrorResId = phoneErr,
                        messageResId = null,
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
            else state.copy(isSaving = true, messageResId = null, isErrorMessage = false)
        }
        activeOperationJob =
            viewModelScope.launch {
                try {
                    if (!isStampStillCurrent(stamp)) return@launch
                    val profileToSave =
                        UserProfile(
                            uid = stamp.uid,
                            fullName = fullNameInput.trim(),
                            email = sessionEmail,
                            phone = phoneInput.trim(),
                        )
                    when (val res = userRepository.upsertUserProfile(profileToSave)) {
                        is AuthResult.Success -> {
                            if (isStampStillCurrent(stamp)) {
                                userSessionManager.updateCachedProfile(res.data)
                                localState.update { state ->
                                    if (state.ownerStamp != stamp) state
                                    else
                                        state.copy(
                                            fullNameInput = res.data.fullName,
                                            phoneInput = res.data.phone,
                                            isDirty = false,
                                            messageResId = R.string.profile_save_success,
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
                            if (state.ownerStamp != stamp) state else state.copy(isSaving = false)
                        }
                    }
                }
            }
    }

    fun retryProfileSync() {
        val stamp = currentAuthenticatedStamp() ?: return
        if (!isBusy.compareAndSet(false, true)) return
        if (!isStampStillCurrent(stamp)) {
            isBusy.set(false)
            return
        }
        localState.update { state ->
            val base = if (state.ownerStamp == stamp) state else LocalFormState(ownerStamp = stamp)
            base.copy(isSaving = true, messageResId = null)
        }
        activeOperationJob =
            viewModelScope.launch {
                try {
                    if (!isStampStillCurrent(stamp)) return@launch
                    when (val res = userSessionManager.retryProfileSync()) {
                        is AuthResult.Success -> {
                            if (isStampStillCurrent(stamp)) {
                                localState.update { state ->
                                    if (state.ownerStamp != stamp) state
                                    else
                                        state.copy(
                                            isDirty = false,
                                            messageResId = R.string.profile_save_success,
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
                            if (state.ownerStamp != stamp) state else state.copy(isSaving = false)
                        }
                    }
                }
            }
    }

    fun retryLoadProfile() {
        retryProfileTrigger.update { it + 1L }
    }

    fun requestSignOutConfirmation() {
        val stamp = currentAuthenticatedStamp() ?: return
        if (localState.value.isSigningOut) return
        localState.update { state ->
            val base = if (state.ownerStamp == stamp) state else LocalFormState(ownerStamp = stamp)
            base.copy(ownerStamp = stamp, showSignOutConfirm = true)
        }
    }

    fun dismissSignOutConfirmation() {
        val stamp = currentAuthenticatedStamp()
        localState.update { state ->
            if (state.ownerStamp != stamp) LocalFormState(ownerStamp = stamp)
            else state.copy(showSignOutConfirm = false)
        }
    }

    fun confirmSignOut() {
        val stamp = currentAuthenticatedStamp() ?: return
        if (!isBusy.compareAndSet(false, true)) return
        localState.update { state ->
            if (state.ownerStamp != stamp) state
            else state.copy(showSignOutConfirm = false, isSigningOut = true)
        }
        activeOperationJob =
            viewModelScope.launch {
                try {
                    userSessionManager.signOut()
                } finally {
                    isBusy.set(false)
                    localState.value = LocalFormState(ownerStamp = currentAuthenticatedStamp())
                }
            }
    }

    fun dismissMessage() {
        val stamp = currentAuthenticatedStamp()
        localState.update { state ->
            if (state.ownerStamp != stamp) LocalFormState(ownerStamp = stamp)
            else state.copy(messageResId = null, isErrorMessage = false)
        }
    }

    private fun extractAuthenticatedStamp(session: UserSessionState): SessionStamp? =
        when (session) {
            is UserSessionState.Customer ->
                SessionStamp(
                    uid = session.user.uid,
                    role = UserRole.CUSTOMER,
                    generation = userSessionManager.currentSessionGeneration,
                )
            is UserSessionState.Admin ->
                SessionStamp(
                    uid = session.user.uid,
                    role = UserRole.ADMIN,
                    generation = userSessionManager.currentSessionGeneration,
                )
            else -> null
        }

    private fun currentAuthenticatedStamp(): SessionStamp? =
        extractAuthenticatedStamp(userSessionManager.sessionState.value)

    private fun isStampStillCurrent(expected: SessionStamp): Boolean =
        currentAuthenticatedStamp() == expected

    private fun currentResolvedProfile(stamp: SessionStamp): UserProfile? {
        val liveRemote = latestRemoteProfileRef.get()?.takeIf { it.first == stamp }?.second
        if (liveRemote != null) return liveRemote
        return when (val session = userSessionManager.sessionState.value) {
            is UserSessionState.Customer ->
                if (session.user.uid == stamp.uid) session.profile else null
            is UserSessionState.Admin ->
                if (session.user.uid == stamp.uid) session.profile else null
            else -> null
        }
    }

    private fun currentResolvedName(stamp: SessionStamp): String {
        val profileName = currentResolvedProfile(stamp)?.fullName
        if (!profileName.isNullOrBlank()) return profileName
        return when (val session = userSessionManager.sessionState.value) {
            is UserSessionState.Customer ->
                if (session.user.uid == stamp.uid) session.user.displayName.orEmpty() else ""
            is UserSessionState.Admin ->
                if (session.user.uid == stamp.uid) session.user.displayName.orEmpty() else ""
            else -> ""
        }
    }

    private fun currentSessionEmail(stamp: SessionStamp): String {
        val profileEmail = currentResolvedProfile(stamp)?.email
        if (!profileEmail.isNullOrBlank()) return profileEmail
        return when (val session = userSessionManager.sessionState.value) {
            is UserSessionState.Customer ->
                if (session.user.uid == stamp.uid) session.user.email else ""
            is UserSessionState.Admin ->
                if (session.user.uid == stamp.uid) session.user.email else ""
            else -> ""
        }
    }

    private fun resetForSessionChange(nextStamp: SessionStamp?) {
        activeOperationJob?.cancel()
        activeOperationJob = null
        isBusy.set(false)
        latestRemoteProfileRef.set(null)
        localState.value = LocalFormState(ownerStamp = nextStamp)
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
