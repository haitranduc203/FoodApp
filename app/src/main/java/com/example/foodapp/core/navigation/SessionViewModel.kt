package com.example.foodapp.core.navigation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.foodapp.domain.model.SessionEvent
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.session.UserSessionManager
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

@HiltViewModel
class SessionViewModel @Inject constructor(private val userSessionManager: UserSessionManager) :
    ViewModel() {

    val sessionState: StateFlow<UserSessionState> = userSessionManager.sessionState
    val sessionEvents: SharedFlow<SessionEvent> = userSessionManager.sessionEvents

    private val isBusy = AtomicBoolean(false)
    private val _isActionInProgress = MutableStateFlow(false)
    val isActionInProgress: StateFlow<Boolean> = _isActionInProgress.asStateFlow()

    fun retryRoleVerification() {
        launchSerialized { userSessionManager.retryRoleVerification() }
    }

    fun signOut() {
        launchSerialized { userSessionManager.signOut() }
    }

    fun retryGuestCartMerge(acceptPriceChanges: Boolean) {
        launchSerialized {
            userSessionManager.retryGuestCartMerge(acceptPriceChanges = acceptPriceChanges)
        }
    }

    fun discardPendingGuestCart() {
        launchSerialized { userSessionManager.discardPendingGuestCart() }
    }

    fun dismissMergeNotice() {
        userSessionManager.dismissMergeNotice()
    }

    private fun launchSerialized(block: suspend () -> Unit) {
        if (!isBusy.compareAndSet(false, true)) return
        _isActionInProgress.value = true
        viewModelScope.launch {
            try {
                block()
            } finally {
                isBusy.set(false)
                _isActionInProgress.value = false
            }
        }
    }
}
