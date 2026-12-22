package com.example.foodapp.domain.usecase

import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.NotificationReadKey
import com.example.foodapp.domain.model.Order
import com.example.foodapp.domain.model.OrderNotificationItem
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.repository.OrderRepository
import com.example.foodapp.domain.session.UserSessionManager
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/**
 * Derives in-app order notifications directly from `Orders/{orderId}/statusHistory/{eventId}`
 * combined with `NotificationReads/{uid}/{orderId}/{eventId}` (TC24).
 *
 * Rules:
 * - Only events where `event.actorUid != currentUid` produce notifications and unread badge counts.
 * - Deduplicates stably by `(orderId, eventId)` across reconnects, recompositions, and process
 *   death.
 * - Immediately resets to empty when signed out or switching accounts.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class ObserveOrderNotificationsUseCase
@Inject
constructor(
    private val userSessionManager: UserSessionManager,
    private val orderRepository: OrderRepository,
) {
    fun observe(): Flow<DataStreamState<List<OrderNotificationItem>>> =
        userSessionManager.sessionState
            .map { session ->
                when (session) {
                    is UserSessionState.Customer -> Viewer(session.user.uid, isAdmin = false)
                    is UserSessionState.Admin -> Viewer(session.user.uid, isAdmin = true)
                    else -> null
                }
            }
            .distinctUntilChanged()
            .flatMapLatest { viewer ->
                if (viewer == null) {
                    flowOf(DataStreamState.Success(emptyList()))
                } else {
                    val ordersFlow =
                        if (viewer.isAdmin) {
                            orderRepository.observeAllOrders()
                        } else {
                            orderRepository.observeCustomerOrders(viewer.uid)
                        }
                    val readsFlow = orderRepository.observeNotificationReads(viewer.uid)
                    combine(ordersFlow, readsFlow) { ordersState, readsState ->
                        buildNotificationsState(
                            currentUid = viewer.uid,
                            ordersState = ordersState,
                            readsState = readsState,
                        )
                    }
                }
            }
            .distinctUntilChanged()

    private data class Viewer(val uid: String, val isAdmin: Boolean)

    companion object {
        internal fun buildNotificationsState(
            currentUid: String,
            ordersState: DataStreamState<List<Order>>,
            readsState: DataStreamState<Set<NotificationReadKey>>,
        ): DataStreamState<List<OrderNotificationItem>> =
            when (ordersState) {
                is DataStreamState.Loading -> DataStreamState.Loading
                is DataStreamState.Error -> DataStreamState.Error(ordersState.cause)
                is DataStreamState.Success -> {
                    when (readsState) {
                        is DataStreamState.Loading -> DataStreamState.Loading
                        is DataStreamState.Error -> DataStreamState.Error(readsState.cause)
                        is DataStreamState.Success -> {
                            val readKeys = readsState.data
                            val dedup = LinkedHashMap<NotificationReadKey, OrderNotificationItem>()
                            for (order in ordersState.data) {
                                for (event in order.statusHistory) {
                                    if (event.actorUid == currentUid) continue
                                    val key = NotificationReadKey(order.orderId, event.eventId)
                                    dedup[key] =
                                        OrderNotificationItem(
                                            orderId = order.orderId,
                                            eventId = event.eventId,
                                            status = event.status,
                                            actorUid = event.actorUid,
                                            actorRole = event.actorRole,
                                            timestamp = event.timestamp,
                                            reason = event.reason,
                                            orderTotalVnd = order.totalAmountVnd,
                                            isRead = readKeys.contains(key),
                                        )
                                }
                            }
                            val sorted =
                                dedup.values.sortedWith(
                                    compareByDescending<OrderNotificationItem> { it.timestamp }
                                        .thenBy { it.orderId }
                                        .thenBy { it.eventId }
                                )
                            DataStreamState.Success(sorted)
                        }
                    }
                }
            }
    }
}
