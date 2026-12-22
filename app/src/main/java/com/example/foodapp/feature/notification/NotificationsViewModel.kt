package com.example.foodapp.feature.notification

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.foodapp.R
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.NotificationReadKey
import com.example.foodapp.domain.model.OrderNotificationItem
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.repository.OrderRepository
import com.example.foodapp.domain.session.UserSessionManager
import com.example.foodapp.domain.usecase.ObserveOrderNotificationsUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface NotificationsUiState {
    data object Loading : NotificationsUiState

    data class Error(@StringRes val messageResId: Int) : NotificationsUiState

    data class Content(val items: List<OrderNotificationItem>, val unreadCount: Int) :
        NotificationsUiState
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class NotificationsViewModel
@Inject
constructor(
    private val userSessionManager: UserSessionManager,
    private val orderRepository: OrderRepository,
    private val observeOrderNotificationsUseCase: ObserveOrderNotificationsUseCase,
) : ViewModel() {

    private val retryTrigger = MutableStateFlow(0L)

    val uiState: StateFlow<NotificationsUiState> =
        retryTrigger
            .flatMapLatest { observeOrderNotificationsUseCase.observe() }
            .map { stream ->
                when (stream) {
                    is DataStreamState.Loading -> NotificationsUiState.Loading
                    is DataStreamState.Error ->
                        NotificationsUiState.Error(R.string.notifications_load_error)
                    is DataStreamState.Success -> {
                        val list = stream.data
                        NotificationsUiState.Content(
                            items = list,
                            unreadCount = list.count { !it.isRead },
                        )
                    }
                }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = NotificationsUiState.Loading,
            )

    fun markRead(item: OrderNotificationItem) {
        if (item.isRead) return
        val uid = currentUidOrNull() ?: return
        viewModelScope.launch {
            orderRepository.markNotificationRead(
                uid = uid,
                orderId = item.orderId,
                eventId = item.eventId,
            )
        }
    }

    fun markAllRead() {
        val uid = currentUidOrNull() ?: return
        val content = uiState.value as? NotificationsUiState.Content ?: return
        val unreadKeys =
            content.items
                .filter { !it.isRead }
                .map { NotificationReadKey(orderId = it.orderId, eventId = it.eventId) }
        if (unreadKeys.isEmpty()) return
        viewModelScope.launch { orderRepository.markAllNotificationsRead(uid, unreadKeys) }
    }

    fun retry() {
        retryTrigger.update { it + 1L }
    }

    private fun currentUidOrNull(): String? =
        when (val s = userSessionManager.sessionState.value) {
            is UserSessionState.Customer -> s.user.uid
            is UserSessionState.Admin -> s.user.uid
            else -> null
        }

    companion object {
        private const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
