package com.example.foodapp.feature.cart

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.foodapp.R
import com.example.foodapp.core.ui.StoreSettingsUiState
import com.example.foodapp.core.ui.toStoreSettingsUiState
import com.example.foodapp.data.mapper.SchemaMappingException
import com.example.foodapp.domain.model.CartItem
import com.example.foodapp.domain.model.CartOperationResult
import com.example.foodapp.domain.model.CartOwner
import com.example.foodapp.domain.model.CartRules
import com.example.foodapp.domain.model.Category
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.Food
import com.example.foodapp.domain.model.FoodVerificationResult
import com.example.foodapp.domain.model.GuestCartMergeStatus
import com.example.foodapp.domain.model.LiveFoodWriteValidity
import com.example.foodapp.domain.model.MenuSyncState
import com.example.foodapp.domain.model.StoreSettings
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.repository.CartRepository
import com.example.foodapp.domain.repository.FoodRepository
import com.example.foodapp.domain.session.CartIsolationState
import com.example.foodapp.domain.usecase.ActiveGuestCartState
import com.example.foodapp.domain.usecase.CalculateCartEstimateUseCase
import com.example.foodapp.domain.usecase.LiveCartOwnerResolution
import com.example.foodapp.domain.usecase.ObserveActiveGuestCartUseCase
import com.example.foodapp.domain.usecase.StoreSettingsEstimateInput
import com.example.foodapp.domain.usecase.stateInResettingOnStop
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@HiltViewModel
class CartViewModel
@Inject
constructor(
    private val cartRepository: CartRepository,
    private val foodRepository: FoodRepository,
    private val observeActiveGuestCartUseCase: ObserveActiveGuestCartUseCase,
    private val calculateCartEstimateUseCase: CalculateCartEstimateUseCase,
) : ViewModel() {

    private data class LocalInteractionState(
        val busyItemIds: Set<Long> = emptySet(),
        val isClearingAll: Boolean = false,
        val dialogState: CartDialogState = CartDialogState.None,
        val actionMessage: CartActionMessage? = null,
        val actionMessageOwnerKey: String? = null,
    )

    private data class MenuSnapshot(
        val categoriesStream: DataStreamState<List<Category>>,
        val foodsStream: DataStreamState<List<Food>>,
        val menuSyncState: MenuSyncState,
        val invalidFoodIds: Set<String>,
        val storeSettingsStream: DataStreamState<StoreSettings?>,
        val storeSettingsUiState: StoreSettingsUiState,
    )

    private val localState = MutableStateFlow(LocalInteractionState())
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val observedOwnerRef = AtomicReference<CartOwner?>(null)
    private val hasObservedAnyOwner = AtomicBoolean(false)
    private val observedSessionScopeRef = AtomicReference<String?>(null)
    private val cartSessionGeneration = AtomicLong(0L)
    private val undoInvalidationEpoch = AtomicLong(0L)
    private val isClearingAllRef = AtomicBoolean(false)
    private val undoEventSeq = AtomicLong(0L)
    private val activeUndoCandidateRef = AtomicReference<CartUndoCandidate?>(null)
    private val _events = Channel<CartEvent>(Channel.BUFFERED)
    val events: Flow<CartEvent> = _events.receiveAsFlow()

    init {
        val initialScope =
            resolveSessionScopeKey(
                session = observeActiveGuestCartUseCase.sessionState.value,
                isolationState = observeActiveGuestCartUseCase.cartIsolationState.value,
                providerSessionGen = observeActiveGuestCartUseCase.sessionGenerationFlow.value,
            )
        observedSessionScopeRef.set(initialScope)

        viewModelScope.launch {
            combine(
                    observeActiveGuestCartUseCase.sessionState,
                    observeActiveGuestCartUseCase.cartIsolationState,
                    observeActiveGuestCartUseCase.sessionGenerationFlow,
                    ::resolveSessionScopeKey,
                )
                .collect { incomingScope ->
                    val previousScope = observedSessionScopeRef.getAndSet(incomingScope)
                    if (previousScope != incomingScope) {
                        if (incomingScope == null) {
                            observedOwnerRef.set(null)
                        } else {
                            val currentObserved = observedOwnerRef.get()
                            if (
                                currentObserved != null &&
                                    !isOwnerMatchingScope(currentObserved, incomingScope)
                            ) {
                                observedOwnerRef.compareAndSet(currentObserved, null)
                            }
                        }
                        cartSessionGeneration.incrementAndGet()
                        undoInvalidationEpoch.incrementAndGet()
                        cancelAllPendingOperationsAndDialogs()
                    }
                }
        }
    }

    private val storeSettingsUiFlow =
        foodRepository.storeSettingsState.toStoreSettingsUiState {
            foodRepository.lastKnownStoreSettings?.isAcceptingOrders
        }

    private val menuSnapshotFlow =
        combine(
            combine(
                foodRepository.categoriesState,
                foodRepository.foodsState,
                foodRepository.menuSyncState,
                foodRepository.invalidFoodIds,
            ) { categories, foods, syncState, invalidIds ->
                Quad(categories, foods, syncState, invalidIds)
            },
            foodRepository.storeSettingsState,
            storeSettingsUiFlow,
        ) { menu, storeSettingsStream, storeSettingsUiState ->
            MenuSnapshot(
                categoriesStream = menu.first,
                foodsStream = menu.second,
                menuSyncState = menu.third,
                invalidFoodIds = menu.fourth,
                storeSettingsStream = storeSettingsStream,
                storeSettingsUiState = storeSettingsUiState,
            )
        }

    private val observedCartFlow =
        observeActiveGuestCartUseCase.observeCartStateVerifiedOnStart().onEach { cartState ->
            handleOwnerChangeIfNeeded(cartState)
        }

    val uiState: StateFlow<CartScreenUiState> =
        combine(
                observedCartFlow,
                menuSnapshotFlow,
                localState,
                observeActiveGuestCartUseCase.sessionState,
            ) { cartState, menu, interaction, session ->
                buildUiState(
                    cartState = cartState,
                    menu = menu,
                    interaction = interaction,
                    session = session,
                )
            }
            .stateInResettingOnStop(
                scope = viewModelScope,
                stopTimeoutMillis = STOP_TIMEOUT_MILLIS,
                initialValue = CartScreenUiState(),
            )

    fun dismissMessage() {
        localState.update { it.copy(actionMessage = null, actionMessageOwnerKey = null) }
    }

    fun retryCartRead() {
        localState.update { it.copy(actionMessage = null, actionMessageOwnerKey = null) }
        observeActiveGuestCartUseCase.retry()
    }

    fun retryMenuSync() {
        localState.update { it.copy(actionMessage = null, actionMessageOwnerKey = null) }
        foodRepository.retryMenuSync()
    }

    fun retryStoreSettings() {
        foodRepository.retryStoreSettings()
    }

    fun incrementQuantity(cartItemId: Long) {
        val content = uiState.value.contentState as? CartContentState.Content ?: return
        val line = content.items.firstOrNull { it.cartItemId == cartItemId } ?: return
        if (localState.value.isClearingAll || cartItemId in localState.value.busyItemIds) return

        val expectedOwner = content.activeOwner
        val expectedStoredPrice = line.storedUnitPriceVnd

        if (line.availability !is CartLineAvailability.Available) {
            setMessageIfOwnerMatches(
                expectedOwner,
                CartActionMessage.Resource(R.string.cart_error_cannot_increase_unavailable),
            )
            return
        }
        if (line.quantity >= CartRules.MAX_LINE_QUANTITY) {
            setMessageIfOwnerMatches(
                expectedOwner,
                CartActionMessage.Resource(R.string.cart_error_max_quantity_reached),
            )
            return
        }

        val syncSnapshot = foodRepository.menuSyncState.value as? MenuSyncState.Verified
        val requestEpoch = foodRepository.verificationEpoch
        val requestFoodEpoch = foodRepository.foodMutationEpoch(line.foodId)
        if (syncSnapshot == null) {
            setMessageIfOwnerMatches(
                expectedOwner,
                CartActionMessage.Resource(R.string.cart_error_cannot_increase_unavailable),
            )
            return
        }
        val requestSyncGen = syncSnapshot.syncGeneration
        if (
            !ensureLiveFoodStillValidForIncrement(
                expectedOwner = expectedOwner,
                foodId = line.foodId,
                expectedPriceVnd = expectedStoredPrice,
                verifiedSyncGeneration = requestSyncGen,
                verifiedEpoch = requestEpoch,
                verifiedFoodMutationEpoch = requestFoodEpoch,
            )
        ) {
            return
        }

        launchItemMutation(expectedOwner = expectedOwner, cartItemId = cartItemId) {
            if (observedOwnerRef.get() != expectedOwner) {
                return@launchItemMutation
            }
            if (
                !ensureLiveFoodStillValidForIncrement(
                    expectedOwner = expectedOwner,
                    foodId = line.foodId,
                    expectedPriceVnd = expectedStoredPrice,
                    verifiedSyncGeneration = requestSyncGen,
                    verifiedEpoch = requestEpoch,
                    verifiedFoodMutationEpoch = requestFoodEpoch,
                )
            ) {
                return@launchItemMutation
            }
            when (val verifyResult = foodRepository.verifyOrderableFoodForCart(line.foodId)) {
                is FoodVerificationResult.Orderable -> {
                    val verifiedFood = verifyResult.food
                    val verifiedGen = verifyResult.verifiedSyncGeneration
                    val verifiedEpoch = verifyResult.verificationEpoch
                    val verifiedFoodEpoch = verifyResult.foodMutationEpoch
                    if (verifiedFood.id != line.foodId || !verifiedFood.canBeOrdered) {
                        setMessageIfOwnerMatches(
                            expectedOwner,
                            CartActionMessage.Resource(
                                R.string.cart_error_cannot_increase_unavailable
                            ),
                        )
                        return@launchItemMutation
                    }
                    if (verifiedFood.priceVnd != expectedStoredPrice) {
                        setMessageIfOwnerMatches(
                            expectedOwner,
                            CartActionMessage.PriceChangedAgain(
                                foodName = verifiedFood.name,
                                newPriceVnd = verifiedFood.priceVnd,
                            ),
                        )
                        return@launchItemMutation
                    }
                    if (
                        (verifiedEpoch != null && verifiedEpoch != requestEpoch) ||
                            (verifiedFoodEpoch != null && verifiedFoodEpoch != requestFoodEpoch) ||
                            !ensureLiveFoodStillValidForIncrement(
                                expectedOwner = expectedOwner,
                                foodId = verifiedFood.id,
                                expectedPriceVnd = expectedStoredPrice,
                                verifiedSyncGeneration = verifiedGen,
                                verifiedEpoch = requestEpoch,
                                verifiedFoodMutationEpoch = requestFoodEpoch,
                            )
                    ) {
                        if (
                            (verifiedEpoch != null && verifiedEpoch != requestEpoch) ||
                                (verifiedFoodEpoch != null && verifiedFoodEpoch != requestFoodEpoch)
                        ) {
                            setMessageIfOwnerMatches(
                                expectedOwner,
                                CartActionMessage.Resource(
                                    R.string.cart_error_cannot_increase_unavailable
                                ),
                            )
                        }
                        return@launchItemMutation
                    }

                    val currentOwnerResolution =
                        try {
                            observeActiveGuestCartUseCase.resolveCurrentLiveCartOwner()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            setMessageIfOwnerMatches(
                                expectedOwner,
                                CartActionMessage.Resource(R.string.cart_error_action_storage),
                            )
                            return@launchItemMutation
                        }
                    val currentOwner = currentOwnerResolution.toCartOwnerOrNull()
                    if (
                        currentOwnerResolution is LiveCartOwnerResolution.Unavailable ||
                            currentOwner != expectedOwner ||
                            !observeActiveGuestCartUseCase.isOwnerCurrentlyAllowed(expectedOwner) ||
                            observedOwnerRef.get() != expectedOwner
                    ) {
                        return@launchItemMutation
                    }

                    if (
                        !ensureLiveFoodStillValidForIncrement(
                            expectedOwner = expectedOwner,
                            foodId = verifiedFood.id,
                            expectedPriceVnd = expectedStoredPrice,
                            verifiedSyncGeneration = verifiedGen,
                            verifiedEpoch = requestEpoch,
                            verifiedFoodMutationEpoch = requestFoodEpoch,
                        )
                    ) {
                        return@launchItemMutation
                    }

                    when (
                        val result =
                            cartRepository.adjustItemQuantity(
                                owner = expectedOwner,
                                cartItemId = cartItemId,
                                delta = 1,
                                expectedFoodId = verifiedFood.id,
                                expectedUnitPriceVnd = expectedStoredPrice,
                                isWriteStillValid = {
                                    observeActiveGuestCartUseCase.isOwnerCurrentlyAllowed(
                                        expectedOwner
                                    ) &&
                                        observedOwnerRef.get() == expectedOwner &&
                                        foodRepository.isVerificationContinuityIntact(
                                            foodId = verifiedFood.id,
                                            verifiedEpoch = requestEpoch,
                                            verifiedFoodMutationEpoch = requestFoodEpoch,
                                        ) &&
                                        foodRepository.validateLiveFoodForCartWrite(
                                            foodId = verifiedFood.id,
                                            expectedPriceVnd = expectedStoredPrice,
                                            verifiedSyncGeneration = verifiedGen,
                                        ) is LiveFoodWriteValidity.Valid
                                },
                            )
                    ) {
                        is CartOperationResult.Success -> clearMessageIfOwnerMatches(expectedOwner)

                        is CartOperationResult.QuantityLimitExceeded ->
                            setMessageIfOwnerMatches(
                                expectedOwner,
                                CartActionMessage.QuantityLimitExceeded(
                                    currentQuantity = result.currentQuantity,
                                    requestedQuantity = result.requestedQuantity,
                                    maxQuantity = result.maxQuantity,
                                ),
                            )

                        is CartOperationResult.PriceChangedConflict ->
                            setMessageIfOwnerMatches(
                                expectedOwner,
                                CartActionMessage.PriceChangedAgain(
                                    foodName = verifiedFood.name,
                                    newPriceVnd = result.attemptedUnitPriceVnd,
                                ),
                            )

                        is CartOperationResult.WriteAborted -> {
                            val stillValid =
                                ensureLiveFoodStillValidForIncrement(
                                    expectedOwner = expectedOwner,
                                    foodId = verifiedFood.id,
                                    expectedPriceVnd = expectedStoredPrice,
                                    verifiedSyncGeneration = verifiedGen,
                                    verifiedEpoch = requestEpoch,
                                    verifiedFoodMutationEpoch = requestFoodEpoch,
                                )
                            if (stillValid) {
                                setMessageIfOwnerMatches(
                                    expectedOwner,
                                    CartActionMessage.Resource(
                                        R.string.cart_error_cannot_increase_unavailable
                                    ),
                                )
                            }
                        }

                        else -> handleCommonFailure(expectedOwner, result)
                    }
                }

                is FoodVerificationResult.OutOfStock,
                is FoodVerificationResult.Unavailable,
                is FoodVerificationResult.Unverified -> {
                    setMessageIfOwnerMatches(
                        expectedOwner,
                        CartActionMessage.Resource(R.string.cart_error_cannot_increase_unavailable),
                    )
                }
            }
        }
    }

    fun decrementQuantity(cartItemId: Long) {
        val content = uiState.value.contentState as? CartContentState.Content ?: return
        val line = content.items.firstOrNull { it.cartItemId == cartItemId } ?: return
        if (localState.value.isClearingAll || cartItemId in localState.value.busyItemIds) return
        // Never write quantity 0 to Room; at quantity 1 user removes explicitly via the Delete
        // icon. Decrementing remains allowed even while offline or when an item is out of stock.
        if (line.quantity <= CartRules.MIN_LINE_QUANTITY) return

        val expectedOwner = content.activeOwner
        launchItemMutation(expectedOwner = expectedOwner, cartItemId = cartItemId) {
            if (
                !observeActiveGuestCartUseCase.isOwnerCurrentlyAllowed(expectedOwner) ||
                    observedOwnerRef.get() != expectedOwner
            ) {
                return@launchItemMutation
            }
            when (
                val result =
                    cartRepository.adjustItemQuantity(
                        owner = expectedOwner,
                        cartItemId = cartItemId,
                        delta = -1,
                        expectedFoodId = line.foodId,
                        isWriteStillValid = {
                            observeActiveGuestCartUseCase.isOwnerCurrentlyAllowed(expectedOwner) &&
                                observedOwnerRef.get() == expectedOwner
                        },
                    )
            ) {
                is CartOperationResult.Success -> clearMessageIfOwnerMatches(expectedOwner)
                is CartOperationResult.InvalidQuantity -> clearMessageIfOwnerMatches(expectedOwner)
                else -> handleCommonFailure(expectedOwner, result)
            }
        }
    }

    fun removeItem(cartItemId: Long) {
        val content = uiState.value.contentState as? CartContentState.Content ?: return
        if (content.items.none { it.cartItemId == cartItemId }) return
        if (
            localState.value.isClearingAll ||
                isClearingAllRef.get() ||
                cartItemId in localState.value.busyItemIds
        ) {
            return
        }

        val expectedOwner = content.activeOwner
        val expectedSessionGen = cartSessionGeneration.get()
        val expectedUndoEpoch = undoInvalidationEpoch.get()
        val expectedProviderGen = observeActiveGuestCartUseCase.sessionGenerationFlow.value
        launchItemMutation(expectedOwner = expectedOwner, cartItemId = cartItemId) {
            if (
                isClearingAllRef.get() ||
                    !observeActiveGuestCartUseCase.isOwnerCurrentlyAllowed(expectedOwner) ||
                    observedOwnerRef.get() != expectedOwner ||
                    cartSessionGeneration.get() != expectedSessionGen ||
                    observeActiveGuestCartUseCase.sessionGenerationFlow.value != expectedProviderGen
            ) {
                return@launchItemMutation
            }
            when (val result = cartRepository.removeItem(expectedOwner, cartItemId)) {
                is CartOperationResult.Success -> {
                    val deletedItem = result.value
                    clearMessageIfOwnerMatches(expectedOwner, expectedSessionGen)
                    if (
                        deletedItem.owner == expectedOwner &&
                            !isClearingAllRef.get() &&
                            observedOwnerRef.get() == expectedOwner &&
                            cartSessionGeneration.get() == expectedSessionGen &&
                            undoInvalidationEpoch.get() == expectedUndoEpoch &&
                            observeActiveGuestCartUseCase.sessionGenerationFlow.value ==
                                expectedProviderGen &&
                            observeActiveGuestCartUseCase.isOwnerCurrentlyAllowed(expectedOwner)
                    ) {
                        val candidate =
                            CartUndoCandidate(
                                undoId = undoEventSeq.incrementAndGet(),
                                owner = deletedItem.owner,
                                sessionGeneration = expectedSessionGen,
                                foodId = deletedItem.foodId,
                                foodName = deletedItem.foodName,
                                expectedUnitPriceVnd = deletedItem.unitPriceVnd,
                                quantity = deletedItem.quantity,
                                note = deletedItem.note,
                                undoEpoch = expectedUndoEpoch,
                                providerSessionGeneration = expectedProviderGen,
                            )
                        activeUndoCandidateRef.set(candidate)
                        _events.send(CartEvent.ItemRemovedUndoable(candidate))
                    }
                }
                else -> handleCommonFailure(expectedOwner, result)
            }
        }
    }

    /**
     * Restores a single recently-removed cart line ONLY inside the exact same owner, verified
     * session generation, and pre-clear mutation epoch after re-verifying live availability, live
     * price equality, quantity cap (<= 99), and live Room cart ownership before and inside the
     * storage transaction.
     */
    fun undoRemoveItem(candidate: CartUndoCandidate) {
        if (!activeUndoCandidateRef.compareAndSet(candidate, null)) {
            return
        }
        val expectedOwner = candidate.owner
        val expectedSessionGen = candidate.sessionGeneration
        if (!isUndoContextStillValid(candidate)) {
            return
        }

        val syncSnapshot = foodRepository.menuSyncState.value as? MenuSyncState.Verified
        val requestEpoch = foodRepository.verificationEpoch
        val requestFoodEpoch = foodRepository.foodMutationEpoch(candidate.foodId)
        if (syncSnapshot == null) {
            setMessageIfOwnerMatches(
                expectedOwner,
                CartActionMessage.Resource(R.string.cart_undo_blocked_unverified),
                expectedSessionGen,
            )
            return
        }
        val requestSyncGen = syncSnapshot.syncGeneration
        if (
            !ensureLiveFoodStillValidForUndo(
                expectedOwner = expectedOwner,
                expectedSessionGen = expectedSessionGen,
                foodId = candidate.foodId,
                expectedPriceVnd = candidate.expectedUnitPriceVnd,
                verifiedSyncGeneration = requestSyncGen,
                verifiedEpoch = requestEpoch,
                verifiedFoodMutationEpoch = requestFoodEpoch,
            )
        ) {
            return
        }

        val jobKey = "undo:${candidate.undoId}"
        val job =
            viewModelScope.launch {
                try {
                    if (!isUndoContextStillValid(candidate)) {
                        return@launch
                    }
                    when (
                        val verifyResult =
                            foodRepository.verifyOrderableFoodForCart(candidate.foodId)
                    ) {
                        is FoodVerificationResult.Orderable -> {
                            if (!isUndoContextStillValid(candidate)) {
                                return@launch
                            }
                            val verifiedFood = verifyResult.food
                            val verifiedGen = verifyResult.verifiedSyncGeneration
                            val verifiedEpoch = verifyResult.verificationEpoch
                            val verifiedFoodEpoch = verifyResult.foodMutationEpoch
                            if (verifiedFood.id != candidate.foodId || !verifiedFood.canBeOrdered) {
                                setMessageIfOwnerMatches(
                                    expectedOwner,
                                    CartActionMessage.Resource(
                                        R.string.cart_undo_blocked_unavailable
                                    ),
                                    expectedSessionGen,
                                )
                                return@launch
                            }
                            if (verifiedFood.priceVnd != candidate.expectedUnitPriceVnd) {
                                setMessageIfOwnerMatches(
                                    expectedOwner,
                                    CartActionMessage.UndoPriceChanged(
                                        foodName = verifiedFood.name,
                                        newPriceVnd = verifiedFood.priceVnd,
                                    ),
                                    expectedSessionGen,
                                )
                                return@launch
                            }
                            if (
                                (verifiedEpoch != null && verifiedEpoch != requestEpoch) ||
                                    (verifiedFoodEpoch != null &&
                                        verifiedFoodEpoch != requestFoodEpoch) ||
                                    !ensureLiveFoodStillValidForUndo(
                                        expectedOwner = expectedOwner,
                                        expectedSessionGen = expectedSessionGen,
                                        foodId = verifiedFood.id,
                                        expectedPriceVnd = candidate.expectedUnitPriceVnd,
                                        verifiedSyncGeneration = verifiedGen,
                                        verifiedEpoch = requestEpoch,
                                        verifiedFoodMutationEpoch = requestFoodEpoch,
                                    )
                            ) {
                                if (
                                    (verifiedEpoch != null && verifiedEpoch != requestEpoch) ||
                                        (verifiedFoodEpoch != null &&
                                            verifiedFoodEpoch != requestFoodEpoch)
                                ) {
                                    setMessageIfOwnerMatches(
                                        expectedOwner,
                                        CartActionMessage.Resource(
                                            R.string.cart_undo_blocked_unverified
                                        ),
                                        expectedSessionGen,
                                    )
                                }
                                return@launch
                            }

                            val currentOwnerResolution =
                                try {
                                    observeActiveGuestCartUseCase.resolveCurrentLiveCartOwner()
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    if (isUndoContextStillValid(candidate)) {
                                        setMessageIfOwnerMatches(
                                            expectedOwner,
                                            CartActionMessage.Resource(
                                                R.string.cart_error_action_storage
                                            ),
                                            expectedSessionGen,
                                        )
                                    }
                                    return@launch
                                }
                            val currentOwner = currentOwnerResolution.toCartOwnerOrNull()
                            if (
                                currentOwnerResolution is LiveCartOwnerResolution.Unavailable ||
                                    currentOwner != expectedOwner ||
                                    !isUndoContextStillValid(candidate)
                            ) {
                                return@launch
                            }

                            when (
                                val addResult =
                                    cartRepository.addItem(
                                        owner = expectedOwner,
                                        food = verifiedFood,
                                        quantity = candidate.quantity,
                                        note = candidate.note,
                                        rejectIfExistingPriceDiffers = true,
                                        isWriteStillValid = {
                                            isUndoContextStillValid(candidate) &&
                                                foodRepository.isVerificationContinuityIntact(
                                                    foodId = verifiedFood.id,
                                                    verifiedEpoch = requestEpoch,
                                                    verifiedFoodMutationEpoch = requestFoodEpoch,
                                                ) &&
                                                foodRepository.validateLiveFoodForCartWrite(
                                                    foodId = verifiedFood.id,
                                                    expectedPriceVnd =
                                                        candidate.expectedUnitPriceVnd,
                                                    verifiedSyncGeneration = verifiedGen,
                                                ) is LiveFoodWriteValidity.Valid
                                        },
                                    )
                            ) {
                                is CartOperationResult.Success ->
                                    if (isUndoContextStillValid(candidate)) {
                                        setMessageIfOwnerMatches(
                                            expectedOwner,
                                            CartActionMessage.UndoRestored(verifiedFood.name),
                                            expectedSessionGen,
                                        )
                                    }

                                is CartOperationResult.QuantityLimitExceeded ->
                                    if (isUndoContextStillValid(candidate)) {
                                        setMessageIfOwnerMatches(
                                            expectedOwner,
                                            CartActionMessage.QuantityLimitExceeded(
                                                currentQuantity = addResult.currentQuantity,
                                                requestedQuantity = addResult.requestedQuantity,
                                                maxQuantity = addResult.maxQuantity,
                                            ),
                                            expectedSessionGen,
                                        )
                                    }

                                is CartOperationResult.PriceChangedConflict ->
                                    if (isUndoContextStillValid(candidate)) {
                                        setMessageIfOwnerMatches(
                                            expectedOwner,
                                            CartActionMessage.UndoPriceChanged(
                                                foodName = verifiedFood.name,
                                                newPriceVnd = addResult.attemptedUnitPriceVnd,
                                            ),
                                            expectedSessionGen,
                                        )
                                    }

                                is CartOperationResult.WriteAborted -> {
                                    if (isUndoContextStillValid(candidate)) {
                                        setMessageIfOwnerMatches(
                                            expectedOwner,
                                            CartActionMessage.Resource(
                                                R.string.cart_undo_blocked_unavailable
                                            ),
                                            expectedSessionGen,
                                        )
                                    }
                                }

                                else ->
                                    if (isUndoContextStillValid(candidate)) {
                                        handleCommonFailure(expectedOwner, addResult)
                                    }
                            }
                        }

                        is FoodVerificationResult.OutOfStock,
                        is FoodVerificationResult.Unavailable -> {
                            if (isUndoContextStillValid(candidate)) {
                                setMessageIfOwnerMatches(
                                    expectedOwner,
                                    CartActionMessage.Resource(
                                        R.string.cart_undo_blocked_unavailable
                                    ),
                                    expectedSessionGen,
                                )
                            }
                        }

                        is FoodVerificationResult.Unverified -> {
                            if (isUndoContextStillValid(candidate)) {
                                setMessageIfOwnerMatches(
                                    expectedOwner,
                                    CartActionMessage.Resource(
                                        R.string.cart_undo_blocked_unverified
                                    ),
                                    expectedSessionGen,
                                )
                            }
                        }
                    }
                } finally {
                    activeJobs.remove(jobKey)
                }
            }
        activeJobs[jobKey] = job
        if (!job.isActive) {
            activeJobs.remove(jobKey, job)
        }
    }

    fun dismissPendingUndo(undoId: Long? = null) {
        val current = activeUndoCandidateRef.get() ?: return
        if (undoId == null || current.undoId == undoId) {
            activeUndoCandidateRef.compareAndSet(current, null)
        }
    }

    fun openEditNoteDialog(cartItemId: Long) {
        val content = uiState.value.contentState as? CartContentState.Content ?: return
        val line = content.items.firstOrNull { it.cartItemId == cartItemId } ?: return
        if (localState.value.isClearingAll || cartItemId in localState.value.busyItemIds) return

        localState.update {
            it.copy(
                actionMessage = null,
                actionMessageOwnerKey = null,
                dialogState =
                    CartDialogState.EditNote(
                        ownerKey = content.activeOwner.storageKey,
                        cartItemId = cartItemId,
                        foodName = line.foodName,
                        draftNote = line.note,
                    ),
            )
        }
    }

    fun updateDraftNote(rawNote: String) {
        val bounded = rawNote.take(MAX_NOTE_LENGTH)
        localState.update { state ->
            val currentDialog =
                state.dialogState as? CartDialogState.EditNote ?: return@update state
            state.copy(dialogState = currentDialog.copy(draftNote = bounded))
        }
    }

    fun dismissDialog() {
        localState.update { it.copy(dialogState = CartDialogState.None) }
    }

    fun saveEditedNote() {
        val dialog = localState.value.dialogState as? CartDialogState.EditNote ?: return
        val content = uiState.value.contentState as? CartContentState.Content
        if (content == null || content.activeOwner.storageKey != dialog.ownerKey) {
            localState.update { it.copy(dialogState = CartDialogState.None) }
            return
        }
        val sourceLine = content.items.firstOrNull { it.cartItemId == dialog.cartItemId }
        if (sourceLine == null) {
            localState.update {
                it.copy(
                    dialogState = CartDialogState.None,
                    actionMessage = CartActionMessage.Resource(R.string.cart_error_item_not_found),
                    actionMessageOwnerKey = content.activeOwner.storageKey,
                )
            }
            return
        }
        if (localState.value.isClearingAll || dialog.cartItemId in localState.value.busyItemIds) {
            return
        }

        val normalizedTargetNote = CartRules.normalizeNote(dialog.draftNote)
        val collidingTarget =
            content.items.firstOrNull { other ->
                other.cartItemId != sourceLine.cartItemId &&
                    other.foodId == sourceLine.foodId &&
                    other.note == normalizedTargetNote
            }
        if (collidingTarget != null) {
            val priceMismatch =
                sourceLine.storedUnitPriceVnd != collidingTarget.storedUnitPriceVnd ||
                    sourceLine.availability is CartLineAvailability.PriceChanged ||
                    collidingTarget.availability is CartLineAvailability.PriceChanged
            if (priceMismatch) {
                localState.update {
                    it.copy(
                        dialogState = CartDialogState.None,
                        actionMessage =
                            CartActionMessage.Resource(R.string.cart_error_merge_price_mismatch),
                        actionMessageOwnerKey = content.activeOwner.storageKey,
                    )
                }
                return
            }
        }

        val expectedOwner = content.activeOwner
        activeUndoCandidateRef.set(null)
        _events.trySend(CartEvent.DismissUndoSnackbar)
        localState.update { it.copy(dialogState = CartDialogState.None) }
        launchItemMutation(expectedOwner = expectedOwner, cartItemId = dialog.cartItemId) {
            if (
                !observeActiveGuestCartUseCase.isOwnerCurrentlyAllowed(expectedOwner) ||
                    observedOwnerRef.get() != expectedOwner
            ) {
                return@launchItemMutation
            }
            when (
                val result =
                    cartRepository.updateItemNote(
                        owner = expectedOwner,
                        cartItemId = dialog.cartItemId,
                        newNote = dialog.draftNote,
                        rejectIfMergedPriceDiffers = true,
                    )
            ) {
                is CartOperationResult.Success -> {
                    val wasMerged = result.value.id != dialog.cartItemId
                    if (wasMerged) {
                        setMessageIfOwnerMatches(
                            expectedOwner,
                            CartActionMessage.Resource(R.string.cart_note_merged_message),
                        )
                    } else {
                        clearMessageIfOwnerMatches(expectedOwner)
                    }
                }

                is CartOperationResult.PriceChangedConflict ->
                    setMessageIfOwnerMatches(
                        expectedOwner,
                        CartActionMessage.Resource(R.string.cart_error_merge_price_mismatch),
                    )

                is CartOperationResult.QuantityLimitExceeded ->
                    setMessageIfOwnerMatches(
                        expectedOwner,
                        CartActionMessage.QuantityLimitExceeded(
                            currentQuantity = result.currentQuantity,
                            requestedQuantity = result.requestedQuantity,
                            maxQuantity = result.maxQuantity,
                        ),
                    )

                else -> handleCommonFailure(expectedOwner, result)
            }
        }
    }

    /**
     * Re-verifies the line item against live RTDB outside any Room transaction, confirms the live
     * price still matches what the user acknowledged, and applies a conditional in-place update
     * inside a Room transaction preserving line ID, owner, quantity, note, and `createdAt`. If the
     * price changed a second time during confirmation, aborts the write and prompts a new
     * confirmation.
     */
    fun confirmUpdateItemPrice(cartItemId: Long) {
        val content = uiState.value.contentState as? CartContentState.Content ?: return
        val line = content.items.firstOrNull { it.cartItemId == cartItemId } ?: return
        val priceChanged = line.availability as? CartLineAvailability.PriceChanged ?: return
        if (localState.value.isClearingAll || cartItemId in localState.value.busyItemIds) return

        val expectedOwner = content.activeOwner
        val expectedStoredPrice = line.storedUnitPriceVnd
        val acknowledgedLivePrice = priceChanged.livePriceVnd

        val syncSnapshot = foodRepository.menuSyncState.value as? MenuSyncState.Verified
        val requestEpoch = foodRepository.verificationEpoch
        val requestFoodEpoch = foodRepository.foodMutationEpoch(line.foodId)
        if (syncSnapshot == null) {
            setMessageIfOwnerMatches(
                expectedOwner,
                CartActionMessage.Resource(R.string.cart_price_update_unavailable_message),
            )
            return
        }
        val requestSyncGen = syncSnapshot.syncGeneration
        if (
            !ensureLiveFoodStillValidForPriceUpdate(
                expectedOwner = expectedOwner,
                foodId = line.foodId,
                expectedLivePriceVnd = acknowledgedLivePrice,
                verifiedSyncGeneration = requestSyncGen,
                verifiedEpoch = requestEpoch,
                verifiedFoodMutationEpoch = requestFoodEpoch,
            )
        ) {
            return
        }

        launchItemMutation(expectedOwner = expectedOwner, cartItemId = cartItemId) {
            if (observedOwnerRef.get() != expectedOwner) {
                return@launchItemMutation
            }
            if (
                !ensureLiveFoodStillValidForPriceUpdate(
                    expectedOwner = expectedOwner,
                    foodId = line.foodId,
                    expectedLivePriceVnd = acknowledgedLivePrice,
                    verifiedSyncGeneration = requestSyncGen,
                    verifiedEpoch = requestEpoch,
                    verifiedFoodMutationEpoch = requestFoodEpoch,
                )
            ) {
                return@launchItemMutation
            }
            when (val verifyResult = foodRepository.verifyOrderableFoodForCart(line.foodId)) {
                is FoodVerificationResult.Orderable -> {
                    val verifiedFood = verifyResult.food
                    val verifiedGen = verifyResult.verifiedSyncGeneration
                    val verifiedEpoch = verifyResult.verificationEpoch
                    val verifiedFoodEpoch = verifyResult.foodMutationEpoch
                    if (verifiedFood.priceVnd != acknowledgedLivePrice) {
                        setMessageIfOwnerMatches(
                            expectedOwner,
                            CartActionMessage.PriceChangedAgain(
                                foodName = verifiedFood.name,
                                newPriceVnd = verifiedFood.priceVnd,
                            ),
                        )
                        return@launchItemMutation
                    }
                    if (
                        (verifiedEpoch != null && verifiedEpoch != requestEpoch) ||
                            (verifiedFoodEpoch != null && verifiedFoodEpoch != requestFoodEpoch) ||
                            !ensureLiveFoodStillValidForPriceUpdate(
                                expectedOwner = expectedOwner,
                                foodId = verifiedFood.id,
                                expectedLivePriceVnd = acknowledgedLivePrice,
                                verifiedSyncGeneration = verifiedGen,
                                verifiedEpoch = requestEpoch,
                                verifiedFoodMutationEpoch = requestFoodEpoch,
                            )
                    ) {
                        if (
                            (verifiedEpoch != null && verifiedEpoch != requestEpoch) ||
                                (verifiedFoodEpoch != null && verifiedFoodEpoch != requestFoodEpoch)
                        ) {
                            setMessageIfOwnerMatches(
                                expectedOwner,
                                CartActionMessage.Resource(
                                    R.string.cart_price_update_unavailable_message
                                ),
                            )
                        }
                        return@launchItemMutation
                    }

                    val currentOwnerResolution =
                        try {
                            observeActiveGuestCartUseCase.resolveCurrentLiveCartOwner()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            setMessageIfOwnerMatches(
                                expectedOwner,
                                CartActionMessage.Resource(R.string.cart_error_action_storage),
                            )
                            return@launchItemMutation
                        }
                    val currentOwner = currentOwnerResolution.toCartOwnerOrNull()
                    if (
                        currentOwnerResolution is LiveCartOwnerResolution.Unavailable ||
                            currentOwner != expectedOwner ||
                            !observeActiveGuestCartUseCase.isOwnerCurrentlyAllowed(expectedOwner) ||
                            observedOwnerRef.get() != expectedOwner
                    ) {
                        return@launchItemMutation
                    }

                    if (
                        !ensureLiveFoodStillValidForPriceUpdate(
                            expectedOwner = expectedOwner,
                            foodId = verifiedFood.id,
                            expectedLivePriceVnd = acknowledgedLivePrice,
                            verifiedSyncGeneration = verifiedGen,
                            verifiedEpoch = requestEpoch,
                            verifiedFoodMutationEpoch = requestFoodEpoch,
                        )
                    ) {
                        return@launchItemMutation
                    }

                    when (
                        val updateResult =
                            cartRepository.updateItemPriceSnapshot(
                                owner = expectedOwner,
                                cartItemId = cartItemId,
                                expectedCurrentUnitPriceVnd = expectedStoredPrice,
                                verifiedFood = verifiedFood,
                                isWriteStillValid = {
                                    observeActiveGuestCartUseCase.isOwnerCurrentlyAllowed(
                                        expectedOwner
                                    ) &&
                                        observedOwnerRef.get() == expectedOwner &&
                                        foodRepository.isVerificationContinuityIntact(
                                            foodId = verifiedFood.id,
                                            verifiedEpoch = requestEpoch,
                                            verifiedFoodMutationEpoch = requestFoodEpoch,
                                        ) &&
                                        foodRepository.validateLiveFoodForCartWrite(
                                            foodId = verifiedFood.id,
                                            expectedPriceVnd = acknowledgedLivePrice,
                                            verifiedSyncGeneration = verifiedGen,
                                        ) is LiveFoodWriteValidity.Valid
                                },
                            )
                    ) {
                        is CartOperationResult.Success ->
                            setMessageIfOwnerMatches(
                                expectedOwner,
                                CartActionMessage.PriceUpdated(verifiedFood.name),
                            )

                        is CartOperationResult.PriceChangedConflict ->
                            setMessageIfOwnerMatches(
                                expectedOwner,
                                CartActionMessage.PriceChangedAgain(
                                    foodName = verifiedFood.name,
                                    newPriceVnd = updateResult.attemptedUnitPriceVnd,
                                ),
                            )

                        is CartOperationResult.WriteAborted -> {
                            val stillValid =
                                ensureLiveFoodStillValidForPriceUpdate(
                                    expectedOwner = expectedOwner,
                                    foodId = verifiedFood.id,
                                    expectedLivePriceVnd = acknowledgedLivePrice,
                                    verifiedSyncGeneration = verifiedGen,
                                    verifiedEpoch = requestEpoch,
                                    verifiedFoodMutationEpoch = requestFoodEpoch,
                                )
                            if (stillValid) {
                                setMessageIfOwnerMatches(
                                    expectedOwner,
                                    CartActionMessage.Resource(
                                        R.string.cart_price_update_unavailable_message
                                    ),
                                )
                            }
                        }

                        else -> handleCommonFailure(expectedOwner, updateResult)
                    }
                }

                is FoodVerificationResult.OutOfStock,
                is FoodVerificationResult.Unavailable,
                is FoodVerificationResult.Unverified -> {
                    setMessageIfOwnerMatches(
                        expectedOwner,
                        CartActionMessage.Resource(R.string.cart_price_update_unavailable_message),
                    )
                }
            }
        }
    }

    fun requestClearAllConfirmation() {
        val content = uiState.value.contentState as? CartContentState.Content ?: return
        if (content.items.isEmpty() || localState.value.isClearingAll) return
        localState.update {
            it.copy(
                dialogState =
                    CartDialogState.ConfirmClearAll(ownerKey = content.activeOwner.storageKey)
            )
        }
    }

    fun confirmClearAll() {
        val dialog = localState.value.dialogState as? CartDialogState.ConfirmClearAll ?: return
        val content = uiState.value.contentState as? CartContentState.Content
        if (content == null || content.activeOwner.storageKey != dialog.ownerKey) {
            localState.update { it.copy(dialogState = CartDialogState.None) }
            return
        }
        if (localState.value.isClearingAll || isClearingAllRef.get()) return

        val expectedOwner = content.activeOwner
        val expectedSessionGen = cartSessionGeneration.get()
        val expectedProviderGen = observeActiveGuestCartUseCase.sessionGenerationFlow.value
        undoInvalidationEpoch.incrementAndGet()
        activeUndoCandidateRef.set(null)
        _events.trySend(CartEvent.DismissUndoSnackbar)
        cancelInFlightUndoJobs()
        isClearingAllRef.set(true)
        localState.update {
            it.copy(
                dialogState = CartDialogState.None,
                isClearingAll = true,
                actionMessage = null,
                actionMessageOwnerKey = null,
            )
        }
        val jobKey = "clear"
        val job =
            viewModelScope.launch {
                try {
                    if (
                        !observeActiveGuestCartUseCase.isOwnerCurrentlyAllowed(expectedOwner) ||
                            observedOwnerRef.get() != expectedOwner ||
                            cartSessionGeneration.get() != expectedSessionGen ||
                            observeActiveGuestCartUseCase.sessionGenerationFlow.value !=
                                expectedProviderGen
                    ) {
                        return@launch
                    }
                    // Uses clearCart(owner), preserving the active guest session (never calls
                    // startNewGuestSession).
                    when (val result = cartRepository.clearCart(expectedOwner)) {
                        is CartOperationResult.Success -> {
                            undoInvalidationEpoch.incrementAndGet()
                            activeUndoCandidateRef.set(null)
                            _events.trySend(CartEvent.DismissUndoSnackbar)
                            clearMessageIfOwnerMatches(expectedOwner, expectedSessionGen)
                        }
                        else -> handleCommonFailure(expectedOwner, result)
                    }
                } finally {
                    activeJobs.remove(jobKey)
                    isClearingAllRef.set(false)
                    localState.update { it.copy(isClearingAll = false) }
                }
            }
        activeJobs[jobKey] = job
        if (!job.isActive) {
            activeJobs.remove(jobKey, job)
        }
    }

    private fun launchItemMutation(
        expectedOwner: CartOwner,
        cartItemId: Long,
        block: suspend () -> Unit,
    ) {
        val jobKey = "item:$cartItemId"
        localState.update { it.copy(busyItemIds = it.busyItemIds + cartItemId) }
        val job =
            viewModelScope.launch {
                try {
                    block()
                } finally {
                    activeJobs.remove(jobKey)
                    localState.update { it.copy(busyItemIds = it.busyItemIds - cartItemId) }
                }
            }
        activeJobs[jobKey] = job
        if (!job.isActive) {
            activeJobs.remove(jobKey, job)
        }
    }

    private fun handleOwnerChangeIfNeeded(cartState: ActiveGuestCartState) {
        when (cartState) {
            is ActiveGuestCartState.Loading -> {
                val incomingOwner = cartState.activeOwner
                if (incomingOwner == null) {
                    val currentOwner = observedOwnerRef.get()
                    if (
                        currentOwner != null &&
                            !observeActiveGuestCartUseCase.isOwnerCurrentlyAllowed(currentOwner)
                    ) {
                        observedOwnerRef.set(null)
                        cartSessionGeneration.incrementAndGet()
                        undoInvalidationEpoch.incrementAndGet()
                        cancelAllPendingOperationsAndDialogs()
                    }
                    return
                }
                val previousOwner = observedOwnerRef.getAndSet(incomingOwner)
                val wasInitialized = hasObservedAnyOwner.getAndSet(true)
                if (wasInitialized && previousOwner != incomingOwner) {
                    cartSessionGeneration.incrementAndGet()
                    undoInvalidationEpoch.incrementAndGet()
                    cancelAllPendingOperationsAndDialogs()
                }
            }
            is ActiveGuestCartState.ReadError -> {
                undoInvalidationEpoch.incrementAndGet()
                activeUndoCandidateRef.set(null)
                _events.trySend(CartEvent.DismissUndoSnackbar)
                cancelInFlightUndoJobs()
                val incomingOwner = cartState.activeOwner
                if (incomingOwner == null) {
                    val currentOwner = observedOwnerRef.get()
                    if (
                        currentOwner != null &&
                            !observeActiveGuestCartUseCase.isOwnerCurrentlyAllowed(currentOwner)
                    ) {
                        observedOwnerRef.set(null)
                        cartSessionGeneration.incrementAndGet()
                        cancelAllPendingOperationsAndDialogs()
                    }
                    return
                }
                val previousOwner = observedOwnerRef.getAndSet(incomingOwner)
                val wasInitialized = hasObservedAnyOwner.getAndSet(true)
                if (wasInitialized && previousOwner != incomingOwner) {
                    cartSessionGeneration.incrementAndGet()
                    cancelAllPendingOperationsAndDialogs()
                }
            }
            is ActiveGuestCartState.Ready -> {
                val incomingOwner = cartState.activeOwner
                val previousOwner = observedOwnerRef.getAndSet(incomingOwner)
                val wasInitialized = hasObservedAnyOwner.getAndSet(true)
                if (wasInitialized && previousOwner != incomingOwner) {
                    cartSessionGeneration.incrementAndGet()
                    undoInvalidationEpoch.incrementAndGet()
                    cancelAllPendingOperationsAndDialogs()
                }
            }
        }
    }

    private fun cancelInFlightUndoJobs() {
        val undoKeys = activeJobs.keys.filter { it.startsWith("undo:") }
        for (key in undoKeys) {
            activeJobs.remove(key)?.cancel()
        }
    }

    private fun cancelAllPendingOperationsAndDialogs() {
        activeUndoCandidateRef.set(null)
        _events.trySend(CartEvent.DismissUndoSnackbar)
        val snapshotJobs = activeJobs.values.toList()
        activeJobs.clear()
        snapshotJobs.forEach { it.cancel() }
        isClearingAllRef.set(false)
        localState.value = LocalInteractionState()
    }

    private fun isUndoContextStillValid(candidate: CartUndoCandidate): Boolean =
        !isClearingAllRef.get() &&
            !localState.value.isClearingAll &&
            observedOwnerRef.get() == candidate.owner &&
            cartSessionGeneration.get() == candidate.sessionGeneration &&
            undoInvalidationEpoch.get() == candidate.undoEpoch &&
            observeActiveGuestCartUseCase.sessionGenerationFlow.value ==
                candidate.providerSessionGeneration &&
            observeActiveGuestCartUseCase.isOwnerCurrentlyAllowed(candidate.owner)

    private fun resolveSessionScopeKey(
        session: UserSessionState,
        isolationState: CartIsolationState,
        providerSessionGen: Long,
    ): String? =
        when (session) {
            UserSessionState.Guest ->
                if (isolationState is CartIsolationState.Clear) {
                    "guest:$providerSessionGen"
                } else {
                    null
                }
            is UserSessionState.Customer ->
                if (session.mergeStatus is GuestCartMergeStatus.Merging) {
                    null
                } else {
                    "account:${session.user.uid}:$providerSessionGen"
                }
            UserSessionState.Initializing,
            is UserSessionState.VerifyingRole,
            is UserSessionState.RoleVerificationFailed,
            is UserSessionState.Admin -> null
        }

    private fun isOwnerMatchingScope(owner: CartOwner, scopeKey: String): Boolean =
        when (owner) {
            is CartOwner.Guest -> scopeKey.startsWith("guest:")
            is CartOwner.Account -> scopeKey.startsWith("account:${owner.uid}:")
        }

    private fun ensureLiveFoodStillValidForUndo(
        expectedOwner: CartOwner,
        expectedSessionGen: Long,
        foodId: String,
        expectedPriceVnd: Long,
        verifiedSyncGeneration: Long?,
        verifiedEpoch: Long?,
        verifiedFoodMutationEpoch: Long?,
    ): Boolean =
        when (
            val validity =
                foodRepository.validateLiveFoodForCartWrite(
                    foodId = foodId,
                    expectedPriceVnd = expectedPriceVnd,
                    verifiedSyncGeneration = verifiedSyncGeneration,
                )
        ) {
            is LiveFoodWriteValidity.Valid -> {
                if (
                    foodRepository.isVerificationContinuityIntact(
                        foodId = foodId,
                        verifiedEpoch = verifiedEpoch,
                        verifiedFoodMutationEpoch = verifiedFoodMutationEpoch,
                    )
                ) {
                    true
                } else {
                    setMessageIfOwnerMatches(
                        expectedOwner,
                        CartActionMessage.Resource(R.string.cart_undo_blocked_unverified),
                        expectedSessionGen,
                    )
                    false
                }
            }
            is LiveFoodWriteValidity.PriceChanged -> {
                setMessageIfOwnerMatches(
                    expectedOwner,
                    CartActionMessage.UndoPriceChanged(
                        foodName = validity.food.name,
                        newPriceVnd = validity.food.priceVnd,
                    ),
                    expectedSessionGen,
                )
                false
            }
            is LiveFoodWriteValidity.OutOfStock,
            is LiveFoodWriteValidity.Unavailable -> {
                setMessageIfOwnerMatches(
                    expectedOwner,
                    CartActionMessage.Resource(R.string.cart_undo_blocked_unavailable),
                    expectedSessionGen,
                )
                false
            }
            is LiveFoodWriteValidity.Unverified -> {
                setMessageIfOwnerMatches(
                    expectedOwner,
                    CartActionMessage.Resource(R.string.cart_undo_blocked_unverified),
                    expectedSessionGen,
                )
                false
            }
        }

    private fun ensureLiveFoodStillValidForIncrement(
        expectedOwner: CartOwner,
        foodId: String,
        expectedPriceVnd: Long,
        verifiedSyncGeneration: Long?,
        verifiedEpoch: Long?,
        verifiedFoodMutationEpoch: Long?,
    ): Boolean =
        when (
            val validity =
                foodRepository.validateLiveFoodForCartWrite(
                    foodId = foodId,
                    expectedPriceVnd = expectedPriceVnd,
                    verifiedSyncGeneration = verifiedSyncGeneration,
                )
        ) {
            is LiveFoodWriteValidity.Valid -> {
                if (
                    foodRepository.isVerificationContinuityIntact(
                        foodId = foodId,
                        verifiedEpoch = verifiedEpoch,
                        verifiedFoodMutationEpoch = verifiedFoodMutationEpoch,
                    )
                ) {
                    true
                } else {
                    setMessageIfOwnerMatches(
                        expectedOwner,
                        CartActionMessage.Resource(R.string.cart_error_cannot_increase_unavailable),
                    )
                    false
                }
            }
            is LiveFoodWriteValidity.PriceChanged -> {
                setMessageIfOwnerMatches(
                    expectedOwner,
                    CartActionMessage.PriceChangedAgain(
                        foodName = validity.food.name,
                        newPriceVnd = validity.food.priceVnd,
                    ),
                )
                false
            }
            is LiveFoodWriteValidity.OutOfStock,
            is LiveFoodWriteValidity.Unavailable,
            is LiveFoodWriteValidity.Unverified -> {
                setMessageIfOwnerMatches(
                    expectedOwner,
                    CartActionMessage.Resource(R.string.cart_error_cannot_increase_unavailable),
                )
                false
            }
        }

    private fun ensureLiveFoodStillValidForPriceUpdate(
        expectedOwner: CartOwner,
        foodId: String,
        expectedLivePriceVnd: Long,
        verifiedSyncGeneration: Long?,
        verifiedEpoch: Long?,
        verifiedFoodMutationEpoch: Long?,
    ): Boolean =
        when (
            val validity =
                foodRepository.validateLiveFoodForCartWrite(
                    foodId = foodId,
                    expectedPriceVnd = expectedLivePriceVnd,
                    verifiedSyncGeneration = verifiedSyncGeneration,
                )
        ) {
            is LiveFoodWriteValidity.Valid -> {
                if (
                    foodRepository.isVerificationContinuityIntact(
                        foodId = foodId,
                        verifiedEpoch = verifiedEpoch,
                        verifiedFoodMutationEpoch = verifiedFoodMutationEpoch,
                    )
                ) {
                    true
                } else {
                    setMessageIfOwnerMatches(
                        expectedOwner,
                        CartActionMessage.Resource(R.string.cart_price_update_unavailable_message),
                    )
                    false
                }
            }
            is LiveFoodWriteValidity.PriceChanged -> {
                setMessageIfOwnerMatches(
                    expectedOwner,
                    CartActionMessage.PriceChangedAgain(
                        foodName = validity.food.name,
                        newPriceVnd = validity.food.priceVnd,
                    ),
                )
                false
            }
            is LiveFoodWriteValidity.OutOfStock,
            is LiveFoodWriteValidity.Unavailable,
            is LiveFoodWriteValidity.Unverified -> {
                setMessageIfOwnerMatches(
                    expectedOwner,
                    CartActionMessage.Resource(R.string.cart_price_update_unavailable_message),
                )
                false
            }
        }

    private fun handleCommonFailure(expectedOwner: CartOwner, result: CartOperationResult<*>) {
        val message =
            when (result) {
                is CartOperationResult.SessionInactive ->
                    CartActionMessage.Resource(R.string.cart_error_session_changed)
                is CartOperationResult.NotFound ->
                    CartActionMessage.Resource(R.string.cart_error_item_not_found)
                is CartOperationResult.InvalidFood ->
                    CartActionMessage.Resource(R.string.toast_item_unavailable)
                is CartOperationResult.QuantityLimitExceeded ->
                    CartActionMessage.QuantityLimitExceeded(
                        currentQuantity = result.currentQuantity,
                        requestedQuantity = result.requestedQuantity,
                        maxQuantity = result.maxQuantity,
                    )
                is CartOperationResult.PriceChangedConflict ->
                    CartActionMessage.Resource(R.string.cart_error_merge_price_mismatch)
                is CartOperationResult.WriteAborted ->
                    CartActionMessage.Resource(R.string.cart_error_cannot_increase_unavailable)
                is CartOperationResult.PendingCheckoutBlocked ->
                    CartActionMessage.Resource(R.string.reorder_dialog_pending_checkout_blocked)
                is CartOperationResult.InvalidQuantity,
                is CartOperationResult.InvalidInput,
                is CartOperationResult.StorageError ->
                    CartActionMessage.Resource(R.string.cart_error_action_storage)
                is CartOperationResult.Success -> return
            }
        setMessageIfOwnerMatches(expectedOwner, message)
    }

    private fun setMessageIfOwnerMatches(
        expectedOwner: CartOwner,
        message: CartActionMessage,
        expectedSessionGen: Long? = null,
    ) {
        if (
            observedOwnerRef.get() == expectedOwner &&
                (expectedSessionGen == null || cartSessionGeneration.get() == expectedSessionGen)
        ) {
            localState.update {
                it.copy(actionMessage = message, actionMessageOwnerKey = expectedOwner.storageKey)
            }
        }
    }

    private fun clearMessageIfOwnerMatches(
        expectedOwner: CartOwner,
        expectedSessionGen: Long? = null,
    ) {
        if (
            observedOwnerRef.get() == expectedOwner &&
                (expectedSessionGen == null || cartSessionGeneration.get() == expectedSessionGen)
        ) {
            localState.update { it.copy(actionMessage = null, actionMessageOwnerKey = null) }
        }
    }

    private fun buildUiState(
        cartState: ActiveGuestCartState,
        menu: MenuSnapshot,
        interaction: LocalInteractionState,
        session: UserSessionState,
    ): CartScreenUiState {
        val isStorePaused =
            when (val settings = menu.storeSettingsUiState) {
                is StoreSettingsUiState.Success -> !settings.settings.isAcceptingOrders
                is StoreSettingsUiState.Error -> settings.lastKnownAcceptingOrders == false
                is StoreSettingsUiState.Loading,
                is StoreSettingsUiState.Empty -> false
            }

        val contentState =
            when (cartState) {
                is ActiveGuestCartState.Loading -> CartContentState.Loading

                is ActiveGuestCartState.ReadError ->
                    CartContentState.ReadError(R.string.cart_error_read_db)

                is ActiveGuestCartState.Ready -> {
                    val owner = cartState.activeOwner
                    if (owner == null || cartState.items.isEmpty()) {
                        CartContentState.Empty
                    } else {
                        val lines =
                            buildCartLines(
                                items = cartState.items,
                                menu = menu,
                                busyItemIds = interaction.busyItemIds,
                            )
                        val livePricesIfAllPriced = extractVerifiedLivePrices(lines)
                        val settingsInput = toEstimateInput(menu.storeSettingsStream)
                        val estimate =
                            calculateCartEstimateUseCase(
                                items = cartState.items,
                                livePricesByFoodId = livePricesIfAllPriced,
                                storeSettingsInput = settingsInput,
                            )
                        CartContentState.Content(
                            activeOwner = owner,
                            items = lines,
                            estimate = estimate,
                            sessionGeneration = cartSessionGeneration.get(),
                        )
                    }
                }
            }

        val confirmedOwnerKey = (cartState as? ActiveGuestCartState.Ready)?.activeOwner?.storageKey
        val safeDialogState =
            when (val dialog = interaction.dialogState) {
                CartDialogState.None -> CartDialogState.None
                is CartDialogState.EditNote ->
                    if (confirmedOwnerKey != null && dialog.ownerKey == confirmedOwnerKey) {
                        dialog
                    } else {
                        CartDialogState.None
                    }
                is CartDialogState.ConfirmClearAll ->
                    if (confirmedOwnerKey != null && dialog.ownerKey == confirmedOwnerKey) {
                        dialog
                    } else {
                        CartDialogState.None
                    }
            }
        val safeActionMessage =
            if (
                confirmedOwnerKey != null && interaction.actionMessageOwnerKey == confirmedOwnerKey
            ) {
                interaction.actionMessage
            } else {
                null
            }

        val isGuestSession = session is UserSessionState.Guest
        val mergeStatus =
            (session as? UserSessionState.Customer)?.mergeStatus ?: GuestCartMergeStatus.None

        return CartScreenUiState(
            contentState = contentState,
            totalBadgeQuantity = cartState.badgeQuantity,
            menuSyncState = menu.menuSyncState,
            storeSettingsState = menu.storeSettingsUiState,
            isStorePaused = isStorePaused,
            isClearingAll = interaction.isClearingAll,
            dialogState = safeDialogState,
            actionMessage = safeActionMessage,
            isGuestSession = isGuestSession,
            guestCartMergeStatus = mergeStatus,
        )
    }

    private fun buildCartLines(
        items: List<CartItem>,
        menu: MenuSnapshot,
        busyItemIds: Set<Long>,
    ): List<CartLineUiModel> {
        val validCategoryIds =
            (menu.categoriesStream as? DataStreamState.Success)?.data?.map { it.id }?.toSet()
        val foodsById = (menu.foodsStream as? DataStreamState.Success)?.data?.associateBy { it.id }
        val wholeFoodsNodeSchemaError =
            (menu.foodsStream as? DataStreamState.Error)?.cause is SchemaMappingException ||
                (menu.categoriesStream as? DataStreamState.Error)?.cause is SchemaMappingException

        return items.map { item ->
            val availability =
                resolveLineAvailability(
                    item = item,
                    menuSyncState = menu.menuSyncState,
                    validCategoryIds = validCategoryIds,
                    foodsById = foodsById,
                    invalidFoodIds = menu.invalidFoodIds,
                    wholeFoodsNodeSchemaError = wholeFoodsNodeSchemaError,
                )
            val savedLineTotal = CartRules.multiplyExactVndOrNull(item.unitPriceVnd, item.quantity)
            val liveLineTotal =
                when (availability) {
                    is CartLineAvailability.PriceChanged ->
                        CartRules.multiplyExactVndOrNull(availability.livePriceVnd, item.quantity)
                    else -> null
                }
            CartLineUiModel(
                cartItemId = item.id,
                foodId = item.foodId,
                foodName = item.foodName,
                imagePath = item.imagePath,
                storedUnitPriceVnd = item.unitPriceVnd,
                quantity = item.quantity,
                note = item.note,
                savedLineTotalVnd = savedLineTotal,
                liveLineTotalVnd = liveLineTotal,
                availability = availability,
                isBusy = item.id in busyItemIds,
            )
        }
    }

    private fun resolveLineAvailability(
        item: CartItem,
        menuSyncState: MenuSyncState,
        validCategoryIds: Set<String>?,
        foodsById: Map<String, Food>?,
        invalidFoodIds: Set<String>,
        wholeFoodsNodeSchemaError: Boolean,
    ): CartLineAvailability {
        if (wholeFoodsNodeSchemaError) {
            return CartLineAvailability.InvalidData
        }
        if (menuSyncState is MenuSyncState.Syncing) {
            return CartLineAvailability.Syncing
        }
        if (menuSyncState !is MenuSyncState.Verified) {
            return CartLineAvailability.Unverified
        }
        if (validCategoryIds == null || foodsById == null) {
            return CartLineAvailability.Unverified
        }
        if (item.foodId in invalidFoodIds) {
            return CartLineAvailability.InvalidData
        }
        val liveFood = foodsById[item.foodId] ?: return CartLineAvailability.HiddenOrDeleted
        if (!liveFood.isActive || liveFood.categoryId !in validCategoryIds) {
            return CartLineAvailability.HiddenOrDeleted
        }
        if (!liveFood.isAvailable) {
            return CartLineAvailability.OutOfStock
        }
        if (liveFood.priceVnd <= 0L) {
            return CartLineAvailability.InvalidData
        }
        return if (liveFood.priceVnd != item.unitPriceVnd) {
            CartLineAvailability.PriceChanged(liveFood = liveFood, livePriceVnd = liveFood.priceVnd)
        } else {
            CartLineAvailability.Available(liveFood = liveFood)
        }
    }

    private fun extractVerifiedLivePrices(lines: List<CartLineUiModel>): Map<String, Long>? {
        val result = HashMap<String, Long>(lines.size)
        for (line in lines) {
            when (val availability = line.availability) {
                is CartLineAvailability.Available ->
                    result[line.foodId] = availability.liveFood.priceVnd
                is CartLineAvailability.PriceChanged ->
                    result[line.foodId] = availability.livePriceVnd
                is CartLineAvailability.OutOfStock,
                is CartLineAvailability.HiddenOrDeleted,
                is CartLineAvailability.InvalidData,
                is CartLineAvailability.Syncing,
                is CartLineAvailability.Unverified -> return null
            }
        }
        return result
    }

    private fun toEstimateInput(
        stream: DataStreamState<StoreSettings?>
    ): StoreSettingsEstimateInput =
        when (stream) {
            is DataStreamState.Loading -> StoreSettingsEstimateInput.Loading
            is DataStreamState.Error -> StoreSettingsEstimateInput.Error
            is DataStreamState.Success -> {
                val settings = stream.data
                if (settings == null) {
                    StoreSettingsEstimateInput.Missing
                } else {
                    StoreSettingsEstimateInput.Verified(settings)
                }
            }
        }

    private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

    internal companion object {
        const val MAX_NOTE_LENGTH = 200
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
