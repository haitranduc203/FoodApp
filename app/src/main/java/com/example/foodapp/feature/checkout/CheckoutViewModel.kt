package com.example.foodapp.feature.checkout

import androidx.annotation.StringRes
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.foodapp.R
import com.example.foodapp.core.ui.toMessageResId
import com.example.foodapp.domain.model.AuthResult
import com.example.foodapp.domain.model.AuthValidators
import com.example.foodapp.domain.model.CartItem
import com.example.foodapp.domain.model.CartOwner
import com.example.foodapp.domain.model.CartRules
import com.example.foodapp.domain.model.Category
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.Food
import com.example.foodapp.domain.model.GuestCartMergeStatus
import com.example.foodapp.domain.model.MenuFilters
import com.example.foodapp.domain.model.MenuSyncState
import com.example.foodapp.domain.model.OrderErrorCode
import com.example.foodapp.domain.model.OrderRules
import com.example.foodapp.domain.model.PendingCheckout
import com.example.foodapp.domain.model.StoreSettings
import com.example.foodapp.domain.model.UserAddress
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.repository.CartRepository
import com.example.foodapp.domain.repository.FoodRepository
import com.example.foodapp.domain.repository.OrderRepository
import com.example.foodapp.domain.repository.UserRepository
import com.example.foodapp.domain.session.CartIsolationState
import com.example.foodapp.domain.session.UserSessionManager
import com.example.foodapp.domain.usecase.CheckoutBlockReason
import com.example.foodapp.domain.usecase.CheckoutCancelOutcome
import com.example.foodapp.domain.usecase.CheckoutCancelRequest
import com.example.foodapp.domain.usecase.CheckoutCoordinator
import com.example.foodapp.domain.usecase.CheckoutQuote
import com.example.foodapp.domain.usecase.CheckoutRecoveryRequest
import com.example.foodapp.domain.usecase.CheckoutSessionContext
import com.example.foodapp.domain.usecase.CheckoutSubmitOutcome
import com.example.foodapp.domain.usecase.CheckoutSubmitRequest
import com.example.foodapp.domain.usecase.CheckoutValidationInput
import com.example.foodapp.domain.usecase.CheckoutValidationResult
import com.example.foodapp.domain.usecase.QuoteChangeDetail
import com.example.foodapp.domain.usecase.UnavailableCheckoutReason
import com.example.foodapp.domain.usecase.ValidateCheckoutUseCase
import com.example.foodapp.feature.address.AddressEditorDialogState
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class CheckoutViewModel
internal constructor(
    private val savedStateHandle: SavedStateHandle,
    private val userSessionManager: UserSessionManager,
    private val cartRepository: CartRepository,
    private val foodRepository: FoodRepository,
    private val userRepository: UserRepository,
    private val orderRepository: OrderRepository,
    private val validateCheckoutUseCase: ValidateCheckoutUseCase,
    private val checkoutCoordinator: CheckoutCoordinator,
    private val clockMillis: () -> Long,
) : ViewModel() {

    @Inject
    constructor(
        savedStateHandle: SavedStateHandle,
        userSessionManager: UserSessionManager,
        cartRepository: CartRepository,
        foodRepository: FoodRepository,
        userRepository: UserRepository,
        orderRepository: OrderRepository,
        validateCheckoutUseCase: ValidateCheckoutUseCase,
        checkoutCoordinator: CheckoutCoordinator,
    ) : this(
        savedStateHandle = savedStateHandle,
        userSessionManager = userSessionManager,
        cartRepository = cartRepository,
        foodRepository = foodRepository,
        userRepository = userRepository,
        orderRepository = orderRepository,
        validateCheckoutUseCase = validateCheckoutUseCase,
        checkoutCoordinator = checkoutCoordinator,
        clockMillis = System::currentTimeMillis,
    )

    private data class SessionStamp(val uid: String, val generation: Long) {
        fun toCoordinatorContext(): CheckoutSessionContext =
            CheckoutSessionContext(uid = uid, sessionGeneration = generation)
    }

    private data class StampedValue<out T>(val stamp: SessionStamp?, val value: T)

    private data class SubmitIntentToken(val intentKey: String, val requestId: String)

    data class PaymentLinkLaunch(
        val url: String?,
        val zpTransToken: String? = null,
        val forceWebFallback: Boolean = false,
    )

    private data class LocalCheckoutState(
        val online: Boolean = false,
        val onlinePaymentState: String? = null,
        val onlinePaymentUrl: String? = null,
        val onlinePaymentToken: String? = null,
        val onlinePaymentExpiresAtMillis: Long? = null,
        val ownerStamp: SessionStamp? = null,
        val orderNote: String = "",
        val selectedAddressId: String? = null,
        val acknowledgedQuote: CheckoutQuote? = null,
        val submitIntentToken: SubmitIntentToken? = null,
        val showAddressPicker: Boolean = false,
        val addressEditorDialog: AddressEditorDialogState? = null,
        val isAddressSaving: Boolean = false,
        val pendingRecoveryQuotePrompt: PendingRecoveryQuotePrompt? = null,
        val pendingRecoveryBlockedReasons: List<CheckoutBlockReason> = emptyList(),
        val feedbackErrorCode: OrderErrorCode? = null,
        @get:StringRes val feedbackMessageResId: Int? = null,
        val isFeedbackError: Boolean = false,
    )

    private data class LiveMenuBundle(
        val categoriesState: DataStreamState<List<Category>>,
        val foodsState: DataStreamState<List<Food>>,
        val invalidFoodIds: Set<String>,
        val menuSyncState: MenuSyncState,
        val isAppInForeground: Boolean,
        val storeSettingsState: DataStreamState<StoreSettings?>,
        val serverTimeOffsetMillis: Long?,
    )

    private data class CustomerStreamsBundle(
        val session: UserSessionState,
        val isolation: CartIsolationState,
        val stampedCart: StampedValue<List<CartItem>?>,
        val stampedAddresses: StampedValue<DataStreamState<List<UserAddress>>>,
        val stampedPending: StampedValue<PendingCheckout?>,
    )

    private val initialStamp = currentCustomerStamp()
    private val activeStampRef = AtomicReference<SessionStamp?>(initialStamp)
    private val latestSelectedAddressRef =
        AtomicReference<StampedValue<UserAddress?>>(StampedValue(null, null))
    private val latestPendingQuoteRef =
        AtomicReference<StampedValue<CheckoutQuote?>>(StampedValue(null, null))
    private val latestActivePendingRef =
        AtomicReference<StampedValue<PendingCheckout?>>(StampedValue(null, null))
    private val latestValidationResultRef = AtomicReference<CheckoutValidationResult?>(null)
    private val addressRetryTrigger = MutableStateFlow(0L)
    @Volatile private var activeActionJob: Job? = null
    @Volatile private var activeAddressJob: Job? = null

    private val localState = MutableStateFlow(restoreLocalStateForStamp(initialStamp))

    private val _links =
        MutableSharedFlow<Pair<SessionStamp, PaymentLinkLaunch>>(extraBufferCapacity = 1)

    suspend fun collectPaymentLinks(open: (PaymentLinkLaunch) -> Unit) {
        _links.collect { (stamp, launch) -> if (isStampStillCurrent(stamp)) open(launch) }
    }

    fun selectOnline(online: Boolean) {
        val stamp = currentCustomerStamp() ?: return
        if (
            activeActionJob?.isActive == true ||
                !com.example.foodapp.domain.usecase.SandboxGateway.enabled
        )
            return
        localState.update {
            if (it.ownerStamp == stamp) it.copy(online = online, submitIntentToken = null) else it
        }
    }

    fun verifyOnlinePaymentOnResume() {
        val stamp = currentCustomerStamp() ?: return
        val currentLocal = localState.value
        if (
            currentLocal.ownerStamp == stamp &&
                currentLocal.onlinePaymentState in TERMINAL_NON_PAID_ONLINE_STATES
        ) {
            return
        }
        checkOnlinePaymentStatus(openLinkIfWaiting = false)
    }

    fun checkOnlinePaymentStatus(openLinkIfWaiting: Boolean = false) {
        val stamp = currentCustomerStamp() ?: return
        if (activeActionJob?.isActive == true) return
        val pending = latestActivePendingRef.get().takeIf { it.stamp == stamp }?.value ?: return
        if (pending.paymentMethod != com.example.foodapp.domain.model.PaymentMethod.ZALOPAY) return
        val request =
            CheckoutRecoveryRequest(
                session = stamp.toCoordinatorContext(),
                expectedOrderId = pending.orderId,
                acceptedNewQuote = null,
            )
        activeActionJob =
            viewModelScope.launch {
                val outcome = checkoutCoordinator.verifyOnlinePendingStatus(request)
                if (!isStampStillCurrent(stamp)) return@launch
                handleSubmitOutcome(stamp, outcome, openLinkIfWaiting = openLinkIfWaiting)
            }
    }

    fun openZaloPayWebFallback() {
        val stamp = currentCustomerStamp() ?: return
        val currentLocal = localState.value
        if (currentLocal.ownerStamp != stamp) return
        if (currentLocal.onlinePaymentState in TERMINAL_NON_PAID_ONLINE_STATES) return
        val url = currentLocal.onlinePaymentUrl ?: return
        _links.tryEmit(stamp to PaymentLinkLaunch(url = url, forceWebFallback = true))
    }

    private val _orderCompletedEvents = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val orderCompletedEvents: SharedFlow<String> = _orderCompletedEvents.asSharedFlow()

    init {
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
        userSessionManager.sessionState.map(::extractCustomerStamp).distinctUntilChanged()

    private val cartItemsFlow =
        customerStampFlow.flatMapLatest { stamp ->
            if (stamp == null) {
                flowOf(StampedValue<List<CartItem>?>(null, null))
            } else {
                cartRepository.observeCart(CartOwner.Account(stamp.uid)).map { items ->
                    StampedValue(stamp, items)
                }
            }
        }

    private val addressesStreamFlow =
        combine(customerStampFlow, addressRetryTrigger) { stamp, _ -> stamp }
            .flatMapLatest { stamp ->
                if (stamp == null) {
                    flowOf(
                        StampedValue<DataStreamState<List<UserAddress>>>(
                            null,
                            DataStreamState.Loading,
                        )
                    )
                } else {
                    userRepository.observeAddresses(stamp.uid).map { state ->
                        StampedValue(stamp, state)
                    }
                }
            }

    private val pendingCheckoutFlow =
        customerStampFlow.flatMapLatest { stamp ->
            if (stamp == null) {
                flowOf(StampedValue<PendingCheckout?>(null, null))
            } else {
                orderRepository.observeActivePendingCheckout(stamp.uid).map { pending ->
                    StampedValue(stamp, pending)
                }
            }
        }

    private val customerStreamsFlow =
        combine(
            userSessionManager.sessionState,
            userSessionManager.cartIsolationState,
            cartItemsFlow,
            addressesStreamFlow,
            pendingCheckoutFlow,
        ) { session, isolation, stampedCart, stampedAddresses, stampedPending ->
            CustomerStreamsBundle(
                session = session,
                isolation = isolation,
                stampedCart = stampedCart,
                stampedAddresses = stampedAddresses,
                stampedPending = stampedPending,
            )
        }

    private val liveMenuFlow =
        combine(
            combine(
                foodRepository.categoriesState,
                foodRepository.foodsState,
                foodRepository.invalidFoodIds,
                foodRepository.menuSyncState,
            ) { categories, foods, invalidIds, syncState ->
                MenuQuad(categories, foods, invalidIds, syncState)
            },
            foodRepository.isAppInForeground,
            foodRepository.storeSettingsState,
            foodRepository.serverTimeOffsetMillis,
        ) { menu, inForeground, settings, offset ->
            LiveMenuBundle(
                categoriesState = menu.categories,
                foodsState = menu.foods,
                invalidFoodIds = menu.invalidIds,
                menuSyncState = menu.syncState,
                isAppInForeground = inForeground,
                storeSettingsState = settings,
                serverTimeOffsetMillis = offset,
            )
        }

    val uiState: StateFlow<CheckoutScreenUiState> =
        combine(customerStreamsFlow, liveMenuFlow, localState, checkoutCoordinator.inProgressUid) {
                customerBundle,
                menu,
                local,
                inProgressUid ->
                buildUiState(customerBundle, menu, local, inProgressUid)
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = CheckoutScreenUiState(),
            )

    fun updateOrderNote(value: String) {
        val stamp = currentCustomerStamp() ?: return
        val clipped = value.take(OrderRules.MAX_ORDER_NOTE_LENGTH + 20)
        persistDraftNote(stamp.uid, clipped)
        localState.update { current ->
            if (current.ownerStamp != stamp) return@update current
            current.copy(orderNote = clipped, feedbackMessageResId = null, feedbackErrorCode = null)
        }
    }

    fun selectAddress(addressId: String) {
        val stamp = currentCustomerStamp() ?: return
        persistSelectedAddressId(stamp.uid, addressId)
        localState.update { current ->
            if (current.ownerStamp != stamp) return@update current
            current.copy(
                selectedAddressId = addressId,
                showAddressPicker = false,
                feedbackMessageResId = null,
                feedbackErrorCode = null,
            )
        }
    }

    fun openAddressPicker() {
        val stamp = currentCustomerStamp() ?: return
        localState.update { current ->
            if (current.ownerStamp != stamp) return@update current
            current.copy(showAddressPicker = true)
        }
    }

    fun dismissAddressPicker() {
        localState.update { it.copy(showAddressPicker = false) }
    }

    fun openAddAddressDialog() {
        val stamp = currentCustomerStamp() ?: return
        val customer = userSessionManager.sessionState.value as? UserSessionState.Customer
        localState.update { current ->
            if (current.ownerStamp != stamp) return@update current
            current.copy(
                showAddressPicker = false,
                addressEditorDialog =
                    AddressEditorDialogState(
                        recipientName = customer?.profile?.fullName.orEmpty(),
                        phone = customer?.profile?.phone.orEmpty(),
                        isDefault =
                            latestSelectedAddressRef.get().takeIf { it.stamp == stamp }?.value ==
                                null,
                    ),
            )
        }
    }

    fun openEditAddressDialog(address: UserAddress) {
        val stamp = currentCustomerStamp() ?: return
        localState.update { current ->
            if (current.ownerStamp != stamp) return@update current
            current.copy(
                showAddressPicker = false,
                addressEditorDialog =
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

    fun dismissAddressEditorDialog() {
        localState.update { it.copy(addressEditorDialog = null) }
    }

    fun updateAddressEditorRecipient(value: String) = updateAddressEditor {
        it.copy(recipientName = value, recipientNameErrorResId = null)
    }

    fun updateAddressEditorPhone(value: String) = updateAddressEditor {
        it.copy(phone = value, phoneErrorResId = null)
    }

    fun updateAddressEditorLine(value: String) = updateAddressEditor {
        it.copy(addressLine = value, addressLineErrorResId = null)
    }

    fun updateAddressEditorNote(value: String) = updateAddressEditor {
        it.copy(note = value, noteErrorResId = null)
    }

    fun updateAddressEditorDefault(value: Boolean) = updateAddressEditor {
        it.copy(isDefault = value)
    }

    fun saveEditedAddress() {
        val stamp = currentCustomerStamp() ?: return
        val editor = localState.value.addressEditorDialog ?: return
        if (localState.value.isAddressSaving) return

        val nameErr =
            if (AuthValidators.isValidName(editor.recipientName)) null
            else R.string.validation_name_invalid
        val phoneErr =
            if (AuthValidators.isValidPhone(editor.phone, required = true)) null
            else R.string.validation_phone_invalid
        val lineErr =
            if (AuthValidators.isValidAddressLine(editor.addressLine)) null
            else R.string.validation_address_line_invalid
        val noteErr =
            if (AuthValidators.isValidAddressNote(editor.note)) null
            else R.string.validation_note_too_long

        if (nameErr != null || phoneErr != null || lineErr != null || noteErr != null) {
            updateAddressEditor {
                it.copy(
                    recipientNameErrorResId = nameErr,
                    phoneErrorResId = phoneErr,
                    addressLineErrorResId = lineErr,
                    noteErrorResId = noteErr,
                )
            }
            return
        }

        localState.update { current ->
            if (current.ownerStamp != stamp) return@update current
            current.copy(isAddressSaving = true)
        }
        activeAddressJob?.cancel()
        activeAddressJob =
            viewModelScope.launch {
                val res =
                    userRepository.saveAddress(
                        uid = stamp.uid,
                        address =
                            UserAddress(
                                id = editor.editingAddressId.orEmpty(),
                                recipientName = editor.recipientName.trim(),
                                phone = editor.phone.trim(),
                                addressLine = editor.addressLine.trim(),
                                note = editor.note.trim(),
                                isDefault = editor.isDefault,
                            ),
                    )
                if (!isStampStillCurrent(stamp)) return@launch
                when (res) {
                    is AuthResult.Success -> {
                        persistSelectedAddressId(stamp.uid, res.data.id)
                        localState.update { current ->
                            if (current.ownerStamp != stamp) return@update current
                            current.copy(
                                selectedAddressId = res.data.id,
                                addressEditorDialog = null,
                                isAddressSaving = false,
                                feedbackMessageResId = R.string.address_saved_message,
                                feedbackErrorCode = null,
                                isFeedbackError = false,
                            )
                        }
                    }

                    is AuthResult.Error -> {
                        localState.update { current ->
                            if (current.ownerStamp != stamp) return@update current
                            current.copy(
                                isAddressSaving = false,
                                feedbackMessageResId = res.error.toMessageResId(),
                                feedbackErrorCode = null,
                                isFeedbackError = true,
                            )
                        }
                    }
                }
            }
    }

    fun retryAddresses() {
        addressRetryTrigger.update { it + 1L }
    }

    fun retryDataSync() {
        foodRepository.retryMenuSync()
        foodRepository.retryStoreSettings()
        addressRetryTrigger.update { it + 1L }
    }

    fun confirmQuoteChanges() {
        val stamp = currentCustomerStamp() ?: return
        val quoteToAck = latestPendingQuoteRef.get().takeIf { it.stamp == stamp }?.value ?: return
        localState.update { current ->
            if (current.ownerStamp != stamp) return@update current
            current.copy(
                acknowledgedQuote = quoteToAck,
                submitIntentToken = null,
                feedbackMessageResId = null,
                feedbackErrorCode = null,
                isFeedbackError = false,
            )
        }
    }

    fun placeOrder() {
        val stamp = currentCustomerStamp() ?: return
        if (activeActionJob?.isActive == true) return
        val currentLocal = localState.value
        if (currentLocal.ownerStamp != stamp) return
        val selectedAddress = latestSelectedAddressRef.get().takeIf { it.stamp == stamp }?.value
        val note = currentLocal.orderNote
        val ackQuote =
            currentLocal.acknowledgedQuote
                ?: latestPendingQuoteRef.get().takeIf { it.stamp == stamp }?.value
        val intentKey =
            CheckoutCoordinator.computeIntentSignature(
                uid = stamp.uid,
                selectedAddress = selectedAddress,
                orderNote = note,
                acknowledgedQuote = ackQuote,
            )
        val requestId =
            currentLocal.submitIntentToken?.takeIf { it.intentKey == intentKey }?.requestId
                ?: UUID.randomUUID().toString()

        localState.update { current ->
            if (current.ownerStamp != stamp) return@update current
            current.copy(
                submitIntentToken = SubmitIntentToken(intentKey = intentKey, requestId = requestId),
                feedbackMessageResId = null,
                feedbackErrorCode = null,
                isFeedbackError = false,
            )
        }

        val submitRequest =
            CheckoutSubmitRequest(
                paymentMethod =
                    if (currentLocal.online) com.example.foodapp.domain.model.PaymentMethod.ZALOPAY
                    else com.example.foodapp.domain.model.PaymentMethod.COD,
                session = stamp.toCoordinatorContext(),
                requestId = requestId,
                selectedAddress = selectedAddress,
                orderNote = note,
                acknowledgedQuote = ackQuote,
            )

        activeActionJob =
            viewModelScope.launch {
                val outcome = checkoutCoordinator.placeOrder(submitRequest)
                if (!isStampStillCurrent(stamp)) return@launch
                handleSubmitOutcome(stamp, outcome)
            }
    }

    fun recoverPendingCheckout() {
        val stamp = currentCustomerStamp() ?: return
        if (activeActionJob?.isActive == true) return
        val expectedOrderId =
            latestActivePendingRef.get().takeIf { it.stamp == stamp }?.value?.orderId
        localState.update { current ->
            if (current.ownerStamp != stamp) return@update current
            current.copy(
                feedbackMessageResId = null,
                feedbackErrorCode = null,
                isFeedbackError = false,
                pendingRecoveryBlockedReasons = emptyList(),
            )
        }
        val request =
            CheckoutRecoveryRequest(
                session = stamp.toCoordinatorContext(),
                expectedOrderId = expectedOrderId,
                acceptedNewQuote = null,
            )
        activeActionJob =
            viewModelScope.launch {
                val outcome = checkoutCoordinator.recoverPendingCheckout(request)
                if (!isStampStillCurrent(stamp)) return@launch
                handleSubmitOutcome(stamp, outcome)
            }
    }

    fun confirmRecoveryNewQuoteAndResubmit() {
        val stamp = currentCustomerStamp() ?: return
        if (activeActionJob?.isActive == true) return
        val currentLocal = localState.value
        if (currentLocal.ownerStamp != stamp) return
        val prompt = currentLocal.pendingRecoveryQuotePrompt ?: return
        localState.update { current ->
            if (current.ownerStamp != stamp) return@update current
            current.copy(
                feedbackMessageResId = null,
                feedbackErrorCode = null,
                isFeedbackError = false,
            )
        }
        val request =
            CheckoutRecoveryRequest(
                session = stamp.toCoordinatorContext(),
                expectedOrderId = prompt.orderId,
                acceptedNewQuote = prompt.newQuote,
            )
        activeActionJob =
            viewModelScope.launch {
                val outcome = checkoutCoordinator.recoverPendingCheckout(request)
                if (!isStampStillCurrent(stamp)) return@launch
                handleSubmitOutcome(stamp, outcome)
            }
    }

    fun cancelUncreatedPendingCheckout() {
        val stamp = currentCustomerStamp() ?: return
        if (activeActionJob?.isActive == true) return
        val expectedOrderId =
            latestActivePendingRef.get().takeIf { it.stamp == stamp }?.value?.orderId
        val request =
            CheckoutCancelRequest(
                session = stamp.toCoordinatorContext(),
                expectedOrderId = expectedOrderId,
            )
        activeActionJob =
            viewModelScope.launch {
                val outcome = checkoutCoordinator.cancelUncreatedPendingCheckout(request)
                if (!isStampStillCurrent(stamp)) return@launch
                when (outcome) {
                    is CheckoutCancelOutcome.Cancelled -> {
                        localState.update { current ->
                            if (current.ownerStamp != stamp) return@update current
                            current.copy(
                                pendingRecoveryQuotePrompt = null,
                                pendingRecoveryBlockedReasons = emptyList(),
                                onlinePaymentState = null,
                                onlinePaymentUrl = null,
                                onlinePaymentToken = null,
                                onlinePaymentExpiresAtMillis = null,
                                feedbackMessageResId = R.string.checkout_recovery_cancelled_notice,
                                feedbackErrorCode = null,
                                isFeedbackError = false,
                            )
                        }
                    }

                    is CheckoutCancelOutcome.ActuallyConfirmed -> {
                        clearDraftAfterOrderSuccess(stamp)
                        _orderCompletedEvents.tryEmit(outcome.orderId)
                    }

                    is CheckoutCancelOutcome.LocalCleanupPending -> {
                        localState.update { current ->
                            if (current.ownerStamp != stamp) return@update current
                            current.copy(
                                feedbackErrorCode = OrderErrorCode.STORAGE_ERROR,
                                feedbackMessageResId = R.string.checkout_error_storage,
                                isFeedbackError = true,
                            )
                        }
                    }

                    is CheckoutCancelOutcome.CannotVerifyServer -> {
                        localState.update { current ->
                            if (current.ownerStamp != stamp) return@update current
                            current.copy(
                                feedbackErrorCode = outcome.errorCode,
                                feedbackMessageResId = mapErrorCodeToMessageRes(outcome.errorCode),
                                isFeedbackError = true,
                            )
                        }
                    }

                    is CheckoutCancelOutcome.OrderConflictMismatch -> {
                        localState.update { current ->
                            if (current.ownerStamp != stamp) return@update current
                            current.copy(
                                feedbackErrorCode = OrderErrorCode.ORDER_CONFLICT_MISMATCH,
                                feedbackMessageResId = R.string.checkout_error_conflict,
                                isFeedbackError = true,
                            )
                        }
                    }

                    CheckoutCancelOutcome.StorageError -> {
                        localState.update { current ->
                            if (current.ownerStamp != stamp) return@update current
                            current.copy(
                                feedbackErrorCode = OrderErrorCode.STORAGE_ERROR,
                                feedbackMessageResId = R.string.checkout_error_storage,
                                isFeedbackError = true,
                            )
                        }
                    }

                    CheckoutCancelOutcome.AlreadyCleared,
                    CheckoutCancelOutcome.SessionChanged -> Unit
                }
            }
    }

    private fun handleSubmitOutcome(
        stamp: SessionStamp,
        outcome: CheckoutSubmitOutcome,
        openLinkIfWaiting: Boolean = true,
    ) {
        when (outcome) {
            is CheckoutSubmitOutcome.Online -> {
                val message =
                    when (outcome.state) {
                        "WAITING" -> R.string.zlp_wait
                        "EXPIRED" -> R.string.zlp_expired
                        "CANCELLED",
                        "FAILED",
                        "REQUOTE" -> R.string.zlp_failed
                        else -> R.string.zlp_unknown
                    }
                val isTerminalStopped = outcome.state in TERMINAL_NON_PAID_ONLINE_STATES
                localState.update {
                    if (it.ownerStamp == stamp)
                        it.copy(
                            onlinePaymentState = outcome.state,
                            onlinePaymentUrl =
                                if (isTerminalStopped) null else outcome.url ?: it.onlinePaymentUrl,
                            onlinePaymentToken =
                                if (isTerminalStopped) null
                                else outcome.zpTransToken ?: it.onlinePaymentToken,
                            onlinePaymentExpiresAtMillis =
                                if (isTerminalStopped) null
                                else outcome.expiresAtMillis ?: it.onlinePaymentExpiresAtMillis,
                            feedbackMessageResId = message,
                            feedbackErrorCode = null,
                            isFeedbackError = outcome.state != "WAITING",
                        )
                    else it
                }
                if (
                    !isTerminalStopped &&
                        openLinkIfWaiting &&
                        outcome.state == "WAITING" &&
                        (outcome.url != null || outcome.zpTransToken != null)
                ) {
                    _links.tryEmit(
                        stamp to
                            PaymentLinkLaunch(
                                url = outcome.url,
                                zpTransToken = outcome.zpTransToken,
                                forceWebFallback = false,
                            )
                    )
                }
            }
            is CheckoutSubmitOutcome.Success -> {
                clearDraftAfterOrderSuccess(stamp)
                _orderCompletedEvents.tryEmit(outcome.orderId)
            }

            is CheckoutSubmitOutcome.QuoteChanged -> {
                latestPendingQuoteRef.set(StampedValue(stamp, outcome.newQuote))
                localState.update { current ->
                    if (current.ownerStamp != stamp) return@update current
                    current.copy(
                        submitIntentToken = null,
                        feedbackMessageResId = R.string.checkout_quote_changed_title,
                        feedbackErrorCode = null,
                        isFeedbackError = true,
                    )
                }
            }

            is CheckoutSubmitOutcome.ValidationBlocked -> {
                localState.update { current ->
                    if (current.ownerStamp != stamp) return@update current
                    current.copy(
                        feedbackMessageResId = null,
                        feedbackErrorCode = null,
                        isFeedbackError = true,
                    )
                }
            }

            is CheckoutSubmitOutcome.VerificationPending -> {
                localState.update { current ->
                    if (current.ownerStamp != stamp) return@update current
                    current.copy(
                        pendingRecoveryQuotePrompt = null,
                        pendingRecoveryBlockedReasons = emptyList(),
                        feedbackErrorCode = outcome.errorCode,
                        feedbackMessageResId = mapErrorCodeToMessageRes(outcome.errorCode),
                        isFeedbackError = true,
                    )
                }
            }

            is CheckoutSubmitOutcome.LocalCleanupPending -> {
                localState.update { current ->
                    if (current.ownerStamp != stamp) return@update current
                    current.copy(
                        pendingRecoveryQuotePrompt = null,
                        pendingRecoveryBlockedReasons = emptyList(),
                        feedbackErrorCode = OrderErrorCode.STORAGE_ERROR,
                        feedbackMessageResId = R.string.checkout_error_storage,
                        isFeedbackError = true,
                    )
                }
            }

            is CheckoutSubmitOutcome.RecoveryQuoteChanged -> {
                localState.update { current ->
                    if (current.ownerStamp != stamp) return@update current
                    current.copy(
                        pendingRecoveryQuotePrompt =
                            PendingRecoveryQuotePrompt(
                                orderId = outcome.orderId,
                                newQuote = outcome.newQuote,
                                changes = outcome.changes,
                            ),
                        pendingRecoveryBlockedReasons = emptyList(),
                        feedbackMessageResId = R.string.checkout_quote_changed_title,
                        feedbackErrorCode = null,
                        isFeedbackError = true,
                    )
                }
            }

            is CheckoutSubmitOutcome.RecoveryBlockedAfterServerNotFound -> {
                localState.update { current ->
                    if (current.ownerStamp != stamp) return@update current
                    current.copy(
                        pendingRecoveryQuotePrompt = null,
                        pendingRecoveryBlockedReasons = outcome.reasons,
                        feedbackMessageResId = R.string.checkout_recovery_blocked_not_found,
                        feedbackErrorCode = null,
                        isFeedbackError = true,
                    )
                }
            }

            is CheckoutSubmitOutcome.OrderConflictMismatch -> {
                localState.update { current ->
                    if (current.ownerStamp != stamp) return@update current
                    current.copy(
                        feedbackErrorCode = OrderErrorCode.ORDER_CONFLICT_MISMATCH,
                        feedbackMessageResId = R.string.checkout_error_conflict,
                        isFeedbackError = true,
                    )
                }
            }

            CheckoutSubmitOutcome.RoomStorageError -> {
                localState.update { current ->
                    if (current.ownerStamp != stamp) return@update current
                    current.copy(
                        feedbackErrorCode = OrderErrorCode.STORAGE_ERROR,
                        feedbackMessageResId = R.string.checkout_error_storage,
                        isFeedbackError = true,
                    )
                }
            }

            CheckoutSubmitOutcome.SubmissionAlreadyInProgress -> {
                localState.update { current ->
                    if (current.ownerStamp != stamp) return@update current
                    current.copy(
                        feedbackErrorCode = null,
                        feedbackMessageResId = R.string.checkout_submission_in_progress,
                        isFeedbackError = false,
                    )
                }
            }

            CheckoutSubmitOutcome.SessionChanged,
            CheckoutSubmitOutcome.NoActivePendingCheckout -> Unit
        }
    }

    private fun buildUiState(
        customerBundle: CustomerStreamsBundle,
        menu: LiveMenuBundle,
        local: LocalCheckoutState,
        inProgressUid: String?,
    ): CheckoutScreenUiState {
        val customer = customerBundle.session as? UserSessionState.Customer
        if (customer == null) {
            latestSelectedAddressRef.set(StampedValue(null, null))
            latestPendingQuoteRef.set(StampedValue(null, null))
            latestActivePendingRef.set(StampedValue(null, null))
            return CheckoutScreenUiState(
                isLoading = false,
                blockingReasons = listOf(CheckoutBlockReason.NotAuthenticatedAsCustomer),
            )
        }

        val currentStamp = extractCustomerStamp(customerBundle.session)
        val uid = customer.user.uid
        val isSubmitting = inProgressUid == uid
        val isMerging = customer.mergeStatus is GuestCartMergeStatus.Merging
        val effectiveLocal =
            if (local.ownerStamp == currentStamp) local
            else LocalCheckoutState(ownerStamp = currentStamp)

        // Never combine emissions originating from a prior SessionStamp with the current session.
        val cartItems = customerBundle.stampedCart.takeIf { it.stamp == currentStamp }?.value
        val activePending =
            customerBundle.stampedPending
                .takeIf { it.stamp == currentStamp }
                ?.value
                ?.takeIf { it.uid == uid }
        latestActivePendingRef.set(StampedValue(currentStamp, activePending))

        val addressesStreamForSession =
            customerBundle.stampedAddresses.takeIf { it.stamp == currentStamp }?.value
                ?: DataStreamState.Loading

        val addressState =
            when (val addrStream = addressesStreamForSession) {
                is DataStreamState.Loading -> {
                    latestSelectedAddressRef.set(StampedValue(currentStamp, null))
                    CheckoutAddressState.Loading
                }

                is DataStreamState.Error -> {
                    latestSelectedAddressRef.set(StampedValue(currentStamp, null))
                    CheckoutAddressState.Error(R.string.checkout_address_load_error)
                }

                is DataStreamState.Success -> {
                    val list = addrStream.data
                    if (list.isEmpty()) {
                        latestSelectedAddressRef.set(StampedValue(currentStamp, null))
                        CheckoutAddressState.Empty
                    } else {
                        val chosen =
                            effectiveLocal.selectedAddressId?.let { id ->
                                list.firstOrNull { it.id == id }
                            } ?: list.firstOrNull { it.isDefault } ?: list.first()
                        latestSelectedAddressRef.set(StampedValue(currentStamp, chosen))
                        CheckoutAddressState.Loaded(addresses = list, selectedAddress = chosen)
                    }
                }
            }

        if (cartItems == null) {
            return CheckoutScreenUiState(
                isLoading = true,
                isMergingGuestCart = isMerging,
                activePendingCheckout = activePending,
                addressState = addressState,
                orderNote = effectiveLocal.orderNote,
                isSubmitting = isSubmitting,
                online = effectiveLocal.online,
                onlinePaymentState = effectiveLocal.onlinePaymentState,
                onlinePaymentUrl = effectiveLocal.onlinePaymentUrl,
                onlinePaymentToken = effectiveLocal.onlinePaymentToken,
                onlinePaymentExpiresAtMillis = effectiveLocal.onlinePaymentExpiresAtMillis,
                isAddressSaving = effectiveLocal.isAddressSaving,
                showAddressPicker = effectiveLocal.showAddressPicker,
                addressEditorDialog = effectiveLocal.addressEditorDialog,
            )
        }

        val selectedAddress = (addressState as? CheckoutAddressState.Loaded)?.selectedAddress
        val estimatedServerNowMillis = menu.serverTimeOffsetMillis?.let { clockMillis() + it }
        val validation =
            validateCheckoutUseCase(
                CheckoutValidationInput(
                    sessionState = customerBundle.session,
                    cartIsolationState = customerBundle.isolation,
                    cartItems = cartItems,
                    categoriesState = menu.categoriesState,
                    foodsState = menu.foodsState,
                    invalidFoodIds = menu.invalidFoodIds,
                    menuSyncState = menu.menuSyncState,
                    isAppInForeground = menu.isAppInForeground,
                    storeSettingsState = menu.storeSettingsState,
                    estimatedServerNowMillis = estimatedServerNowMillis,
                    selectedAddress = selectedAddress,
                    orderNote = effectiveLocal.orderNote,
                    acknowledgedQuote = effectiveLocal.acknowledgedQuote,
                )
            )
        latestValidationResultRef.set(validation)

        val activeQuote: CheckoutQuote?
        val quoteChanges: List<QuoteChangeDetail>
        val blockingReasons: List<CheckoutBlockReason>

        when (validation) {
            is CheckoutValidationResult.Ready -> {
                activeQuote = validation.quote
                quoteChanges = emptyList()
                blockingReasons = emptyList()
                latestPendingQuoteRef.set(StampedValue(currentStamp, validation.quote))
                // Baseline acknowledgedQuote automatically on first clean load so any later live
                // cart, price, or shipping-fee mutation while viewing Checkout triggers TC08
                // reconfirmation.
                if (effectiveLocal.acknowledgedQuote == null && currentStamp != null) {
                    localState.update { current ->
                        if (
                            current.ownerStamp == currentStamp && current.acknowledgedQuote == null
                        ) {
                            current.copy(acknowledgedQuote = validation.quote)
                        } else {
                            current
                        }
                    }
                }
            }

            is CheckoutValidationResult.RequiresQuoteReconfirmation -> {
                activeQuote = validation.newQuote
                quoteChanges = validation.changes
                blockingReasons = emptyList()
                latestPendingQuoteRef.set(StampedValue(currentStamp, validation.newQuote))
            }

            is CheckoutValidationResult.Blocked -> {
                activeQuote = validation.partialQuote
                quoteChanges = emptyList()
                blockingReasons = validation.reasons
                latestPendingQuoteRef.set(StampedValue(currentStamp, validation.partialQuote))
            }
        }

        val displayItems = buildDisplayItems(cartItems, menu, blockingReasons)
        val noteErrorRes =
            if (OrderRules.isValidOrderNote(effectiveLocal.orderNote)) null
            else R.string.checkout_order_note_invalid

        return CheckoutScreenUiState(
            isLoading = false,
            isMergingGuestCart = isMerging,
            isEmptyCart = cartItems.isEmpty() && activePending == null,
            activePendingCheckout = activePending,
            pendingRecoveryQuotePrompt =
                effectiveLocal.pendingRecoveryQuotePrompt?.takeIf {
                    it.orderId == activePending?.orderId
                },
            pendingRecoveryBlockedReasons =
                if (activePending != null) effectiveLocal.pendingRecoveryBlockedReasons
                else emptyList(),
            addressState = addressState,
            items = displayItems,
            orderNote = effectiveLocal.orderNote,
            orderNoteErrorResId = noteErrorRes,
            activeQuote = activeQuote,
            storeSettings = (menu.storeSettingsState as? DataStreamState.Success)?.data,
            quoteChangesRequiringConfirmation = quoteChanges,
            blockingReasons = blockingReasons,
            isSubmitting = isSubmitting,
            online = effectiveLocal.online,
            onlinePaymentState = effectiveLocal.onlinePaymentState,
            onlinePaymentUrl = effectiveLocal.onlinePaymentUrl,
            onlinePaymentToken = effectiveLocal.onlinePaymentToken,
            onlinePaymentExpiresAtMillis = effectiveLocal.onlinePaymentExpiresAtMillis,
            isAddressSaving = effectiveLocal.isAddressSaving,
            showAddressPicker = effectiveLocal.showAddressPicker,
            addressEditorDialog = effectiveLocal.addressEditorDialog,
            feedbackErrorCode = effectiveLocal.feedbackErrorCode,
            feedbackMessageResId = effectiveLocal.feedbackMessageResId,
            isFeedbackError = effectiveLocal.isFeedbackError,
        )
    }

    private fun buildDisplayItems(
        cartItems: List<CartItem>,
        menu: LiveMenuBundle,
        blockingReasons: List<CheckoutBlockReason>,
    ): List<CheckoutLineDisplayItem> {
        val categories = (menu.categoriesState as? DataStreamState.Success)?.data
        val foods = (menu.foodsState as? DataStreamState.Success)?.data
        val unavailableByCartId =
            blockingReasons
                .filterIsInstance<CheckoutBlockReason.UnavailableItems>()
                .flatMap { it.items }
                .associateBy { it.cartItemId }

        return cartItems.map { item ->
            val liveFood =
                if (categories != null && foods != null && item.foodId !in menu.invalidFoodIds) {
                    MenuFilters.findVisibleFoodById(foods, categories, item.foodId)
                } else {
                    null
                }
            val unavailable = unavailableByCartId[item.id]
            val effectivePrice = liveFood?.priceVnd
            val lineTotal =
                effectivePrice?.let { CartRules.multiplyExactVndOrNull(it, item.quantity) }
                    ?: CartRules.multiplyExactVndOrNull(item.unitPriceVnd, item.quantity)
            val label =
                when (unavailable?.reason) {
                    UnavailableCheckoutReason.OUT_OF_STOCK -> "Hết hàng"
                    UnavailableCheckoutReason.HIDDEN_OR_DELETED -> "Ngừng kinh doanh"
                    UnavailableCheckoutReason.INVALID_DATA -> "Dữ liệu lỗi"
                    UnavailableCheckoutReason.INVALID_QUANTITY -> "Số lượng không hợp lệ"
                    null -> null
                }
            CheckoutLineDisplayItem(
                cartItemId = item.id,
                foodId = item.foodId,
                foodName = liveFood?.name ?: item.foodName,
                imagePath = liveFood?.imagePath ?: item.imagePath,
                storedUnitPriceVnd = item.unitPriceVnd,
                liveUnitPriceVnd = effectivePrice,
                quantity = item.quantity,
                note = item.note,
                lineTotalVnd = lineTotal,
                isUnavailable = unavailable != null,
                unavailableLabel = label,
            )
        }
    }

    private fun updateAddressEditor(
        transform: (AddressEditorDialogState) -> AddressEditorDialogState
    ) {
        val stamp = currentCustomerStamp() ?: return
        localState.update { current ->
            if (current.ownerStamp != stamp) return@update current
            val editor = current.addressEditorDialog ?: return@update current
            current.copy(addressEditorDialog = transform(editor))
        }
    }

    private fun clearDraftAfterOrderSuccess(stamp: SessionStamp) {
        persistDraftNote(stamp.uid, "")
        localState.update { current ->
            if (current.ownerStamp != stamp) return@update current
            current.copy(
                orderNote = "",
                acknowledgedQuote = null,
                submitIntentToken = null,
                pendingRecoveryQuotePrompt = null,
                pendingRecoveryBlockedReasons = emptyList(),
                feedbackMessageResId = null,
                feedbackErrorCode = null,
                isFeedbackError = false,
            )
        }
    }

    private fun resetForSessionChange(nextStamp: SessionStamp?) {
        activeActionJob?.cancel()
        activeActionJob = null
        activeAddressJob?.cancel()
        activeAddressJob = null
        latestSelectedAddressRef.set(StampedValue(null, null))
        latestPendingQuoteRef.set(StampedValue(null, null))
        latestActivePendingRef.set(StampedValue(null, null))
        latestValidationResultRef.set(null)
        localState.value = restoreLocalStateForStamp(nextStamp)
    }

    private fun restoreLocalStateForStamp(stamp: SessionStamp?): LocalCheckoutState {
        if (stamp == null) return LocalCheckoutState(ownerStamp = null)
        val savedUid = savedStateHandle.get<String>(KEY_DRAFT_UID)
        return if (savedUid == stamp.uid) {
            LocalCheckoutState(
                ownerStamp = stamp,
                orderNote = savedStateHandle.get<String>(KEY_ORDER_NOTE).orEmpty(),
                selectedAddressId = savedStateHandle.get<String>(KEY_SELECTED_ADDRESS_ID),
            )
        } else {
            savedStateHandle.remove<String>(KEY_DRAFT_UID)
            savedStateHandle.remove<String>(KEY_ORDER_NOTE)
            savedStateHandle.remove<String>(KEY_SELECTED_ADDRESS_ID)
            LocalCheckoutState(ownerStamp = stamp)
        }
    }

    private fun persistDraftNote(uid: String, note: String) {
        savedStateHandle[KEY_DRAFT_UID] = uid
        savedStateHandle[KEY_ORDER_NOTE] = note
    }

    private fun persistSelectedAddressId(uid: String, addressId: String) {
        savedStateHandle[KEY_DRAFT_UID] = uid
        savedStateHandle[KEY_SELECTED_ADDRESS_ID] = addressId
    }

    private fun currentCustomerStamp(): SessionStamp? =
        extractCustomerStamp(userSessionManager.sessionState.value)

    private fun extractCustomerStamp(session: UserSessionState): SessionStamp? =
        (session as? UserSessionState.Customer)?.let {
            SessionStamp(
                uid = it.user.uid,
                generation = userSessionManager.currentSessionGeneration,
            )
        }

    private fun isStampStillCurrent(stamp: SessionStamp): Boolean =
        activeStampRef.get() == stamp && currentCustomerStamp() == stamp

    private data class MenuQuad(
        val categories: DataStreamState<List<Category>>,
        val foods: DataStreamState<List<Food>>,
        val invalidIds: Set<String>,
        val syncState: MenuSyncState,
    )

    companion object {
        private const val STOP_TIMEOUT_MILLIS = 5_000L
        private const val KEY_DRAFT_UID = "checkout_draft_uid"
        private const val KEY_ORDER_NOTE = "checkout_order_note"
        private const val KEY_SELECTED_ADDRESS_ID = "checkout_selected_address_id"
        private val TERMINAL_NON_PAID_ONLINE_STATES = setOf("EXPIRED", "FAILED", "CANCELLED")

        @StringRes
        fun mapErrorCodeToMessageRes(code: OrderErrorCode): Int =
            when (code) {
                OrderErrorCode.NETWORK_OR_OFFLINE -> R.string.checkout_error_network
                OrderErrorCode.TIMEOUT -> R.string.checkout_error_timeout
                OrderErrorCode.PERMISSION_DENIED,
                OrderErrorCode.UNAUTHENTICATED -> R.string.checkout_error_permission
                OrderErrorCode.ORDER_CONFLICT_MISMATCH -> R.string.checkout_error_conflict
                OrderErrorCode.STORAGE_ERROR -> R.string.checkout_error_storage
                OrderErrorCode.INVALID_DATA,
                OrderErrorCode.UNKNOWN -> R.string.checkout_error_generic
            }
    }
}
