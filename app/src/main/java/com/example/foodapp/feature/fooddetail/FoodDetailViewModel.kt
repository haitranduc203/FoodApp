package com.example.foodapp.feature.fooddetail

import androidx.annotation.StringRes
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.foodapp.R
import com.example.foodapp.core.navigation.Screen
import com.example.foodapp.core.ui.StoreSettingsUiState
import com.example.foodapp.core.ui.UiState
import com.example.foodapp.core.ui.toStoreSettingsUiState
import com.example.foodapp.domain.model.CartOperationResult
import com.example.foodapp.domain.model.CartOwner
import com.example.foodapp.domain.model.CartRules
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.FavoriteWriteResult
import com.example.foodapp.domain.model.Food
import com.example.foodapp.domain.model.FoodVerificationResult
import com.example.foodapp.domain.model.LiveFoodWriteValidity
import com.example.foodapp.domain.model.MenuFilters
import com.example.foodapp.domain.model.MenuSyncState
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.repository.CartRepository
import com.example.foodapp.domain.repository.FavoriteRepository
import com.example.foodapp.domain.repository.FoodRepository
import com.example.foodapp.domain.session.UserSessionManager
import com.example.foodapp.domain.session.sessionScopedStateIn
import com.example.foodapp.domain.usecase.ActiveGuestCartState
import com.example.foodapp.domain.usecase.LiveCartOwnerResolution
import com.example.foodapp.domain.usecase.ObserveActiveGuestCartUseCase
import com.example.foodapp.domain.usecase.ToggleFavoriteUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface FoodDetailUiState {
    data object Loading : FoodDetailUiState

    data class Success(val food: Food) : FoodDetailUiState

    data object Unavailable : FoodDetailUiState

    data class Error(@get:StringRes @param:StringRes val messageResId: Int) : FoodDetailUiState
}

sealed interface AddToCartNotice {
    data class Resource(@get:StringRes @param:StringRes val messageResId: Int) : AddToCartNotice

    data class LivePriceChanged(val oldPriceVnd: Long, val newPriceVnd: Long) : AddToCartNotice

    data class CartLinePriceConflict(val storedPriceVnd: Long, val newPriceVnd: Long) :
        AddToCartNotice

    data class QuantityLimitExceeded(
        val currentQuantity: Int,
        val requestedQuantity: Int,
        val maxQuantity: Int = CartRules.MAX_LINE_QUANTITY,
    ) : AddToCartNotice
}

sealed interface FoodDetailEvent {
    data class AddedToCart(
        val foodName: String,
        val quantity: Int,
        val eventId: Long = 0L,
        val foodId: String = "",
        val imagePath: String = "",
    ) : FoodDetailEvent

    data object RequireLoginForFavorite : FoodDetailEvent

    data class NoticeMessage(@get:StringRes @param:StringRes val messageResId: Int) :
        FoodDetailEvent
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class FoodDetailViewModel
private constructor(
    private val foodRepository: FoodRepository,
    private val cartRepository: CartRepository,
    private val observeActiveGuestCartUseCase: ObserveActiveGuestCartUseCase,
    private val savedStateHandle: SavedStateHandle,
    private val favoriteRepository: FavoriteRepository?,
    private val toggleFavoriteUseCase: ToggleFavoriteUseCase?,
    private val userSessionManager: UserSessionManager?,
    @Suppress("UNUSED_PARAMETER") unused: Unit,
) : ViewModel() {

    @Inject
    constructor(
        foodRepository: FoodRepository,
        cartRepository: CartRepository,
        observeActiveGuestCartUseCase: ObserveActiveGuestCartUseCase,
        savedStateHandle: SavedStateHandle,
        favoriteRepository: FavoriteRepository,
        toggleFavoriteUseCase: ToggleFavoriteUseCase,
        userSessionManager: UserSessionManager,
    ) : this(
        foodRepository = foodRepository,
        cartRepository = cartRepository,
        observeActiveGuestCartUseCase = observeActiveGuestCartUseCase,
        savedStateHandle = savedStateHandle,
        favoriteRepository = favoriteRepository,
        toggleFavoriteUseCase = toggleFavoriteUseCase,
        userSessionManager = userSessionManager,
        unused = Unit,
    )

    internal constructor(
        foodRepository: FoodRepository,
        cartRepository: CartRepository,
        observeActiveGuestCartUseCase: ObserveActiveGuestCartUseCase,
        savedStateHandle: SavedStateHandle,
    ) : this(
        foodRepository = foodRepository,
        cartRepository = cartRepository,
        observeActiveGuestCartUseCase = observeActiveGuestCartUseCase,
        savedStateHandle = savedStateHandle,
        favoriteRepository = null,
        toggleFavoriteUseCase = null,
        userSessionManager = null,
        unused = Unit,
    )

    private sealed interface DraftOwnerState {
        data object Pending : DraftOwnerState

        data object ReadError : DraftOwnerState

        data class Confirmed(val owner: CartOwner?) : DraftOwnerState
    }

    private sealed interface DraftOwnership {
        data object Unconfirmed : DraftOwnership

        data class Confirmed(val owner: CartOwner?) : DraftOwnership
    }

    private data class ConfirmedCartLinePrice(
        val ownerKey: String,
        val foodId: String,
        val normalizedNote: String,
        val confirmedPriceVnd: Long,
    )

    private data class PendingRestoredDraft(
        val ownerMarker: String,
        val foodId: String,
        val quantity: Int,
        val note: String,
    )

    private val _foodId =
        MutableStateFlow(savedStateHandle.get<String>(Screen.Detail.ARG_FOOD_ID)?.trim().orEmpty())
    val foodId: StateFlow<String> = _foodId.asStateFlow()

    private val _quantity = MutableStateFlow(MIN_QUANTITY)
    val quantity: StateFlow<Int> = _quantity.asStateFlow()

    private val _note = MutableStateFlow("")
    val note: StateFlow<String> = _note.asStateFlow()

    private val _isVerifyingAddToCart = MutableStateFlow(false)
    val isVerifyingAddToCart: StateFlow<Boolean> = _isVerifyingAddToCart.asStateFlow()

    private val _addToCartNotice = MutableStateFlow<AddToCartNotice?>(null)
    val addToCartNotice: StateFlow<AddToCartNotice?> = _addToCartNotice.asStateFlow()

    private val _isCartSessionError = MutableStateFlow(false)
    val isCartSessionError: StateFlow<Boolean> = _isCartSessionError.asStateFlow()

    private val _isDraftSessionReady = MutableStateFlow(false)
    val isDraftSessionReady: StateFlow<Boolean> = _isDraftSessionReady.asStateFlow()

    private val _events = Channel<FoodDetailEvent>(Channel.BUFFERED)
    val events: Flow<FoodDetailEvent> = _events.receiveAsFlow()
    private val addedToCartEventSeq = AtomicLong(0L)

    private val _isFavoriteBusy = MutableStateFlow(false)
    val isFavoriteBusy: StateFlow<Boolean> = _isFavoriteBusy.asStateFlow()

    val isFavorite: StateFlow<Boolean> =
        if (favoriteRepository != null && userSessionManager != null) {
            userSessionManager.sessionScopedStateIn(
                scope = viewModelScope,
                stopTimeoutMillis = STOP_TIMEOUT_MILLIS,
                resolveOwnerKey = { (it as? UserSessionState.Customer)?.user?.uid },
                safeValueFor = { false },
                sourceForOwner = { uid ->
                    combine(_foodId, favoriteRepository.observeFavoriteIds(uid)) { id, favIds ->
                        id.isNotBlank() && id in favIds
                    }
                },
            )
        } else {
            MutableStateFlow(false)
        }

    @Volatile private var confirmedCartLinePrice: ConfirmedCartLinePrice? = null
    private val draftOwnerStateRef = AtomicReference<DraftOwnerState>(DraftOwnerState.Pending)
    private val draftOwnershipRef = AtomicReference<DraftOwnership>(DraftOwnership.Unconfirmed)
    private val hasEverConfirmedOwner = AtomicBoolean(false)
    private val lastConfirmedOwnerRef = AtomicReference<CartOwner?>(null)
    private val isExecutingAtomicFirstAdd = AtomicBoolean(false)
    private val pendingCartStateDuringFirstAdd = AtomicReference<ActiveGuestCartState?>(null)
    @Volatile private var activeAddToCartJob: Job? = null
    private val pendingRestoredDraftRef =
        AtomicReference<PendingRestoredDraft?>(extractPendingRestoredDraft())

    private val verifiedBadgeBacking = MutableStateFlow(0)
    private val activeBadgeCollectors = AtomicInteger(0)
    private val hasBadgeDroppedToZeroAfterAttach = AtomicBoolean(false)
    private val sessionGeneration = AtomicLong(0L)
    private val sessionLifecycleEvents = MutableStateFlow(0L)

    /**
     * Single verified cart badge state backed by the exact same
     * [ObserveActiveGuestCartUseCase.observeCartStateVerifiedOnStart] collector that updates draft
     * ownership, error state, and add-to-cart gating. Synchronously resets to 0 and hides any
     * confirmed draft behind owner-matched restoration whenever all UI collectors stop, then
     * triggers a single fresh verification pass on resume so returning after a background session
     * switch never leaks either the previous badge or the previous draft for even one frame.
     */
    @OptIn(ExperimentalForInheritanceCoroutinesApi::class)
    val cartBadgeCount: StateFlow<Int> =
        object : StateFlow<Int> {
            override val value: Int
                get() = if (activeBadgeCollectors.get() > 0) verifiedBadgeBacking.value else 0

            override val replayCache: List<Int>
                get() = listOf(value)

            override suspend fun collect(collector: FlowCollector<Int>): Nothing {
                val count = activeBadgeCollectors.incrementAndGet()
                if (count == 1 && hasBadgeDroppedToZeroAfterAttach.get()) {
                    sessionGeneration.incrementAndGet()
                    verifiedBadgeBacking.value = 0
                    parkDraftForPendingVerification()
                    sessionLifecycleEvents.update { it + 1L }
                }
                try {
                    verifiedBadgeBacking.collect(collector)
                } finally {
                    val remaining = activeBadgeCollectors.decrementAndGet()
                    if (remaining == 0) {
                        hasBadgeDroppedToZeroAfterAttach.set(true)
                        sessionGeneration.incrementAndGet()
                        verifiedBadgeBacking.value = 0
                        parkDraftForPendingVerification()
                        sessionLifecycleEvents.update { it + 1L }
                    }
                }
            }
        }

    init {
        viewModelScope.launch {
            var sessionJob: Job? = null
            var runningGen = -1L
            sessionLifecycleEvents.collect {
                val shouldRun =
                    !hasBadgeDroppedToZeroAfterAttach.get() || activeBadgeCollectors.get() > 0
                if (shouldRun) {
                    val targetGen = sessionGeneration.get()
                    if (
                        sessionJob == null ||
                            sessionJob?.isActive != true ||
                            runningGen != targetGen
                    ) {
                        sessionJob?.cancel()
                        runningGen = targetGen
                        sessionJob = launch {
                            observeActiveGuestCartUseCase
                                .observeCartStateVerifiedOnStart()
                                .collect { state ->
                                    if (
                                        sessionGeneration.get() == targetGen &&
                                            (!hasBadgeDroppedToZeroAfterAttach.get() ||
                                                activeBadgeCollectors.get() > 0)
                                    ) {
                                        applyObservedCartState(state)
                                    }
                                }
                        }
                    }
                } else {
                    sessionJob?.cancel()
                    sessionJob = null
                    runningGen = -1L
                }
            }
        }
    }

    val menuSyncState: StateFlow<MenuSyncState> =
        foodRepository.menuSyncState.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = foodRepository.menuSyncState.value,
        )

    val storeSettingsState: StateFlow<StoreSettingsUiState> =
        foodRepository.storeSettingsState
            .toStoreSettingsUiState { foodRepository.lastKnownStoreSettings?.isAcceptingOrders }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = StoreSettingsUiState.Loading,
            )

    val foodDetailState: StateFlow<FoodDetailUiState> =
        combine(
                _foodId,
                foodRepository.categoriesState,
                foodRepository.foodsState,
                menuSyncState,
            ) { currentFoodId, categoriesStream, foodsStream, _ ->
                when {
                    currentFoodId.isBlank() -> FoodDetailUiState.Unavailable

                    foodsStream is DataStreamState.Error ||
                        categoriesStream is DataStreamState.Error -> {
                        FoodDetailUiState.Error(R.string.error_load_food_detail)
                    }

                    foodsStream is DataStreamState.Loading ||
                        categoriesStream is DataStreamState.Loading -> {
                        FoodDetailUiState.Loading
                    }

                    foodsStream is DataStreamState.Success &&
                        categoriesStream is DataStreamState.Success -> {
                        val food =
                            MenuFilters.findVisibleFoodById(
                                foods = foodsStream.data,
                                categories = categoriesStream.data,
                                foodId = currentFoodId,
                            )
                        if (food == null) {
                            FoodDetailUiState.Unavailable
                        } else {
                            FoodDetailUiState.Success(food = food)
                        }
                    }

                    else -> FoodDetailUiState.Loading
                }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue =
                    if (_foodId.value.isBlank()) {
                        FoodDetailUiState.Unavailable
                    } else {
                        FoodDetailUiState.Loading
                    },
            )

    val recommendedFoodsState: StateFlow<UiState<List<Food>>> =
        combine(_foodId, foodRepository.categoriesState, foodRepository.foodsState) {
                currentFoodId,
                categoriesStream,
                foodsStream ->
                when {
                    foodsStream is DataStreamState.Error ||
                        categoriesStream is DataStreamState.Error -> {
                        UiState.Error(R.string.error_load_recommended_foods)
                    }

                    foodsStream is DataStreamState.Loading ||
                        categoriesStream is DataStreamState.Loading -> {
                        UiState.Loading
                    }

                    foodsStream is DataStreamState.Success &&
                        categoriesStream is DataStreamState.Success -> {
                        val currentFood =
                            MenuFilters.findVisibleFoodById(
                                foods = foodsStream.data,
                                categories = categoriesStream.data,
                                foodId = currentFoodId,
                            )
                        val recommended =
                            MenuFilters.recommendedFoodsFor(
                                foods = foodsStream.data,
                                categories = categoriesStream.data,
                                currentFoodId = currentFoodId,
                                currentCategoryId = currentFood?.categoryId,
                            )
                        if (recommended.isEmpty()) UiState.Empty else UiState.Success(recommended)
                    }

                    else -> UiState.Loading
                }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = UiState.Loading,
            )

    fun selectFoodId(nextFoodId: String) {
        val cleanId = nextFoodId.trim()
        if (cleanId.isBlank() || cleanId == _foodId.value) return
        cancelActiveAddToCartAndDrainEvents()
        pendingRestoredDraftRef.set(null)
        _foodId.value = cleanId
        savedStateHandle[Screen.Detail.ARG_FOOD_ID] = cleanId
        _addToCartNotice.value = null
        confirmedCartLinePrice = null
        when (val ownerState = draftOwnerStateRef.get()) {
            is DraftOwnerState.Confirmed -> resetDraftStateForConfirmedOwner(ownerState.owner)
            DraftOwnerState.Pending,
            DraftOwnerState.ReadError -> {
                _quantity.value = MIN_QUANTITY
                _note.value = ""
                draftOwnershipRef.set(DraftOwnership.Unconfirmed)
                scrubInvalidSavedDraft()
            }
        }
    }

    fun updateNote(rawNote: String) {
        val bounded = rawNote.take(MAX_NOTE_LENGTH)
        when (val ownerState = draftOwnerStateRef.get()) {
            is DraftOwnerState.Confirmed -> {
                pendingRestoredDraftRef.set(null)
                if (bounded == _note.value) {
                    if (draftOwnershipRef.get() != DraftOwnership.Confirmed(ownerState.owner)) {
                        draftOwnershipRef.set(DraftOwnership.Confirmed(ownerState.owner))
                        syncDraftToSavedState(ownerState.owner)
                    }
                    return
                }
                _addToCartNotice.value = null
                confirmedCartLinePrice = null
                draftOwnershipRef.set(DraftOwnership.Confirmed(ownerState.owner))
                setNote(bounded, ownerState.owner)
            }

            DraftOwnerState.Pending,
            DraftOwnerState.ReadError -> {
                // Reject unconfirmed draft edits while session ownership is pending or errored so
                // private input can never linger in UI state, ViewModel state, or SavedStateHandle.
                _note.value = ""
                _quantity.value = MIN_QUANTITY
                draftOwnershipRef.set(DraftOwnership.Unconfirmed)
                if (pendingRestoredDraftRef.get() == null) {
                    scrubInvalidSavedDraft()
                }
            }
        }
    }

    fun incrementQuantity() {
        val currentFood = (foodDetailState.value as? FoodDetailUiState.Success)?.food
        if (currentFood != null && !currentFood.canBeOrdered) return
        val nextQty = (_quantity.value + 1).coerceAtMost(MAX_QUANTITY)
        applyQuantityEdit(nextQty)
    }

    fun decrementQuantity() {
        val currentFood = (foodDetailState.value as? FoodDetailUiState.Success)?.food
        if (currentFood != null && !currentFood.canBeOrdered) return
        val nextQty = (_quantity.value - 1).coerceAtLeast(MIN_QUANTITY)
        applyQuantityEdit(nextQty)
    }

    private fun applyQuantityEdit(nextQuantity: Int) {
        val clamped = nextQuantity.coerceIn(MIN_QUANTITY, MAX_QUANTITY)
        when (val ownerState = draftOwnerStateRef.get()) {
            is DraftOwnerState.Confirmed -> {
                _addToCartNotice.value = null
                pendingRestoredDraftRef.set(null)
                draftOwnershipRef.set(DraftOwnership.Confirmed(ownerState.owner))
                setQuantity(clamped, ownerState.owner)
            }

            DraftOwnerState.Pending,
            DraftOwnerState.ReadError -> {
                _quantity.value = MIN_QUANTITY
                _note.value = ""
                draftOwnershipRef.set(DraftOwnership.Unconfirmed)
                if (pendingRestoredDraftRef.get() == null) {
                    scrubInvalidSavedDraft()
                }
            }
        }
    }

    fun currentOrderableFood(): Food? {
        if (draftOwnerStateRef.get() !is DraftOwnerState.Confirmed) return null
        if (menuSyncState.value !is MenuSyncState.Verified) return null
        if (_isVerifyingAddToCart.value) return null
        val currentState = foodDetailState.value as? FoodDetailUiState.Success ?: return null
        if (!currentState.food.canBeOrdered || _quantity.value < MIN_QUANTITY) return null
        return currentState.food
    }

    fun canAddCurrentFoodToCart(): Boolean = currentOrderableFood() != null

    /**
     * Verifies the currently displayed food item against live Firebase RTDB data before writing to
     * the Room cart:
     * - Locks during both verification and Room write to prevent double-adds from rapid taps.
     * - Never holds a Room transaction open across network verification.
     * - Captures active guest owner before verification; if the session rotates or another guest
     *   appears while verification or first-owner creation is in flight, aborts cleanly without
     *   writing to the new session.
     * - Uses atomic [CartRepository.addItemToNewFirstGuestIfNone] when no active guest exists yet
     *   so there is zero gap between checking owner absence, creating the session, and inserting
     *   the cart item.
     * - Requires verification continuity (`verificationEpoch` + `foodMutationEpoch`) to remain
     *   intact through commit so background/disconnect/recovery cycles permanently invalidate
     *   in-flight requests.
     * - Emits a single [FoodDetailEvent.AddedToCart] only after Room confirms commit.
     */
    fun requestAddToCart() {
        if (!_isVerifyingAddToCart.compareAndSet(false, true)) return

        val ownerStateAtTap = draftOwnerStateRef.get()
        val expectedOwner: CartOwner? =
            when (ownerStateAtTap) {
                DraftOwnerState.ReadError -> {
                    _addToCartNotice.value =
                        AddToCartNotice.Resource(R.string.detail_cart_storage_error)
                    _isVerifyingAddToCart.value = false
                    return
                }

                DraftOwnerState.Pending -> {
                    _quantity.value = MIN_QUANTITY
                    _note.value = ""
                    draftOwnershipRef.set(DraftOwnership.Unconfirmed)
                    if (pendingRestoredDraftRef.get() == null) {
                        scrubInvalidSavedDraft()
                    }
                    _addToCartNotice.value =
                        AddToCartNotice.Resource(R.string.detail_cart_session_changed)
                    _isVerifyingAddToCart.value = false
                    return
                }

                is DraftOwnerState.Confirmed -> {
                    val confirmedOwner = ownerStateAtTap.owner
                    if (draftOwnershipRef.get() != DraftOwnership.Confirmed(confirmedOwner)) {
                        resetDraftStateForConfirmedOwner(confirmedOwner)
                        _addToCartNotice.value =
                            AddToCartNotice.Resource(R.string.detail_cart_session_changed)
                        _isVerifyingAddToCart.value = false
                        return
                    }
                    confirmedOwner
                }
            }

        val syncSnapshot = menuSyncState.value
        val displayedFood = (foodDetailState.value as? FoodDetailUiState.Success)?.food
        val requestedQuantity = _quantity.value
        val requestedNote = _note.value

        if (syncSnapshot !is MenuSyncState.Verified || !foodRepository.isAppInForeground.value) {
            _addToCartNotice.value =
                AddToCartNotice.Resource(R.string.detail_cart_blocked_unverified)
            _isVerifyingAddToCart.value = false
            return
        }
        if (
            displayedFood == null ||
                !displayedFood.canBeOrdered ||
                !CartRules.isValidLineQuantity(requestedQuantity)
        ) {
            _addToCartNotice.value = AddToCartNotice.Resource(R.string.toast_item_unavailable)
            _isVerifyingAddToCart.value = false
            return
        }
        val requestEpoch = foodRepository.verificationEpoch
        val requestFoodEpoch = foodRepository.foodMutationEpoch(displayedFood.id)
        val requestSyncGen = syncSnapshot.syncGeneration
        if (
            !ensureLiveFoodStillValidForDetailWrite(
                foodId = displayedFood.id,
                expectedPriceVnd = displayedFood.priceVnd,
                displayedPriceVnd = displayedFood.priceVnd,
                verifiedSyncGeneration = requestSyncGen,
                verifiedEpoch = requestEpoch,
                verifiedFoodMutationEpoch = requestFoodEpoch,
            )
        ) {
            _isVerifyingAddToCart.value = false
            return
        }

        _addToCartNotice.value = null
        val job =
            viewModelScope.launch {
                try {
                    val ownerBeforeVerifyResolution =
                        try {
                            observeActiveGuestCartUseCase.resolveCurrentLiveCartOwner(
                                cartRepository
                            )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            _addToCartNotice.value =
                                AddToCartNotice.Resource(R.string.detail_cart_storage_error)
                            return@launch
                        }
                    val ownerBeforeVerify = ownerBeforeVerifyResolution.toCartOwnerOrNull()

                    if (
                        ownerBeforeVerifyResolution is LiveCartOwnerResolution.Unavailable ||
                            ownerBeforeVerify != expectedOwner ||
                            !observeActiveGuestCartUseCase.isOwnerCurrentlyAllowed(expectedOwner) ||
                            !isCurrentConfirmedOwner(expectedOwner) ||
                            draftOwnershipRef.get() != DraftOwnership.Confirmed(expectedOwner)
                    ) {
                        confirmedCartLinePrice = null
                        _addToCartNotice.value =
                            AddToCartNotice.Resource(R.string.detail_cart_session_changed)
                        return@launch
                    }

                    if (_foodId.value != displayedFood.id) return@launch
                    if (
                        !ensureLiveFoodStillValidForDetailWrite(
                            foodId = displayedFood.id,
                            expectedPriceVnd = displayedFood.priceVnd,
                            displayedPriceVnd = displayedFood.priceVnd,
                            verifiedSyncGeneration = requestSyncGen,
                            verifiedEpoch = requestEpoch,
                            verifiedFoodMutationEpoch = requestFoodEpoch,
                        )
                    ) {
                        return@launch
                    }

                    when (
                        val result = foodRepository.verifyOrderableFoodForCart(displayedFood.id)
                    ) {
                        is FoodVerificationResult.Orderable -> {
                            if (_foodId.value != displayedFood.id) return@launch
                            val verifiedFood = result.food
                            val verifiedGen = result.verifiedSyncGeneration
                            val verifiedEpoch = result.verificationEpoch
                            val verifiedFoodEpoch = result.foodMutationEpoch
                            if (!verifiedFood.canBeOrdered) {
                                _addToCartNotice.value =
                                    AddToCartNotice.Resource(R.string.toast_item_unavailable)
                                return@launch
                            }
                            if (verifiedFood.priceVnd != displayedFood.priceVnd) {
                                confirmedCartLinePrice = null
                                _addToCartNotice.value =
                                    AddToCartNotice.LivePriceChanged(
                                        oldPriceVnd = displayedFood.priceVnd,
                                        newPriceVnd = verifiedFood.priceVnd,
                                    )
                                return@launch
                            }
                            if (
                                (verifiedEpoch != null && verifiedEpoch != requestEpoch) ||
                                    (verifiedFoodEpoch != null &&
                                        verifiedFoodEpoch != requestFoodEpoch) ||
                                    !ensureLiveFoodStillValidForDetailWrite(
                                        foodId = verifiedFood.id,
                                        expectedPriceVnd = verifiedFood.priceVnd,
                                        displayedPriceVnd = displayedFood.priceVnd,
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
                                    confirmedCartLinePrice = null
                                    _addToCartNotice.value =
                                        AddToCartNotice.Resource(
                                            R.string.detail_cart_blocked_unverified
                                        )
                                }
                                return@launch
                            }

                            val ownerAfterVerifyResolution =
                                try {
                                    observeActiveGuestCartUseCase.resolveCurrentLiveCartOwner(
                                        cartRepository
                                    )
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    _addToCartNotice.value =
                                        AddToCartNotice.Resource(R.string.detail_cart_storage_error)
                                    return@launch
                                }
                            val ownerAfterVerify = ownerAfterVerifyResolution.toCartOwnerOrNull()

                            if (_foodId.value != displayedFood.id) return@launch
                            if (
                                ownerAfterVerifyResolution is LiveCartOwnerResolution.Unavailable ||
                                    ownerAfterVerify != expectedOwner ||
                                    !observeActiveGuestCartUseCase.isOwnerCurrentlyAllowed(
                                        expectedOwner
                                    ) ||
                                    !isCurrentConfirmedOwner(expectedOwner) ||
                                    draftOwnershipRef.get() !=
                                        DraftOwnership.Confirmed(expectedOwner)
                            ) {
                                confirmedCartLinePrice = null
                                _addToCartNotice.value =
                                    AddToCartNotice.Resource(R.string.detail_cart_session_changed)
                                return@launch
                            }
                            if (
                                !ensureLiveFoodStillValidForDetailWrite(
                                    foodId = verifiedFood.id,
                                    expectedPriceVnd = verifiedFood.priceVnd,
                                    displayedPriceVnd = displayedFood.priceVnd,
                                    verifiedSyncGeneration = verifiedGen,
                                    verifiedEpoch = requestEpoch,
                                    verifiedFoodMutationEpoch = requestFoodEpoch,
                                )
                            ) {
                                return@launch
                            }

                            val writeStillValid: () -> Boolean = {
                                _foodId.value == displayedFood.id &&
                                    observeActiveGuestCartUseCase.isOwnerCurrentlyAllowed(
                                        expectedOwner
                                    ) &&
                                    isCurrentConfirmedOwner(expectedOwner) &&
                                    draftOwnershipRef.get() ==
                                        DraftOwnership.Confirmed(expectedOwner) &&
                                    foodRepository.isVerificationContinuityIntact(
                                        foodId = verifiedFood.id,
                                        verifiedEpoch = requestEpoch,
                                        verifiedFoodMutationEpoch = requestFoodEpoch,
                                    ) &&
                                    foodRepository.validateLiveFoodForCartWrite(
                                        foodId = verifiedFood.id,
                                        expectedPriceVnd = verifiedFood.priceVnd,
                                        verifiedSyncGeneration = verifiedGen,
                                    ) is LiveFoodWriteValidity.Valid
                            }

                            val writeResult =
                                if (expectedOwner != null) {
                                    val normalizedNote = CartRules.normalizeNote(requestedNote)
                                    val alreadyConfirmed =
                                        confirmedCartLinePrice ==
                                            ConfirmedCartLinePrice(
                                                ownerKey = expectedOwner.storageKey,
                                                foodId = verifiedFood.id,
                                                normalizedNote = normalizedNote,
                                                confirmedPriceVnd = verifiedFood.priceVnd,
                                            )
                                    cartRepository.addItem(
                                        owner = expectedOwner,
                                        food = verifiedFood,
                                        quantity = requestedQuantity,
                                        note = requestedNote,
                                        rejectIfExistingPriceDiffers = !alreadyConfirmed,
                                        isWriteStillValid = writeStillValid,
                                    )
                                } else {
                                    pendingCartStateDuringFirstAdd.set(null)
                                    isExecutingAtomicFirstAdd.set(true)
                                    try {
                                        cartRepository.addItemToNewFirstGuestIfNone(
                                            food = verifiedFood,
                                            quantity = requestedQuantity,
                                            note = requestedNote,
                                            isWriteStillValid = writeStillValid,
                                        )
                                    } finally {
                                        isExecutingAtomicFirstAdd.set(false)
                                    }
                                }

                            if (expectedOwner == null) {
                                val createdOwner =
                                    (writeResult as? CartOperationResult.Success)?.value?.owner
                                        as? CartOwner.Guest
                                val deferredState = pendingCartStateDuringFirstAdd.getAndSet(null)
                                if (createdOwner != null) {
                                    hasEverConfirmedOwner.set(true)
                                    lastConfirmedOwnerRef.set(createdOwner)
                                    draftOwnerStateRef.set(DraftOwnerState.Confirmed(createdOwner))
                                    draftOwnershipRef.set(DraftOwnership.Confirmed(createdOwner))
                                    _isDraftSessionReady.value = true
                                    syncDraftToSavedState(createdOwner)
                                    if (deferredState != null) {
                                        when (deferredState) {
                                            is ActiveGuestCartState.Ready -> {
                                                if (deferredState.activeOwner == createdOwner) {
                                                    verifiedBadgeBacking.value =
                                                        deferredState.badgeQuantity
                                                } else {
                                                    applyObservedCartState(deferredState)
                                                }
                                            }
                                            is ActiveGuestCartState.Loading -> {
                                                if (
                                                    deferredState.activeOwner != null &&
                                                        deferredState.activeOwner != createdOwner
                                                ) {
                                                    applyObservedCartState(deferredState)
                                                }
                                            }
                                            is ActiveGuestCartState.ReadError -> {
                                                applyObservedCartState(deferredState)
                                            }
                                        }
                                    }
                                } else if (deferredState != null) {
                                    applyObservedCartState(deferredState)
                                }
                            }

                            when (writeResult) {
                                is CartOperationResult.Success -> {
                                    confirmedCartLinePrice = null
                                    _addToCartNotice.value = null
                                    _events.send(
                                        FoodDetailEvent.AddedToCart(
                                            foodName = verifiedFood.name,
                                            quantity = requestedQuantity,
                                            eventId = addedToCartEventSeq.incrementAndGet(),
                                            foodId = verifiedFood.id,
                                            imagePath = verifiedFood.imagePath,
                                        )
                                    )
                                }

                                is CartOperationResult.PriceChangedConflict -> {
                                    val conflictOwnerKey =
                                        ownerBeforeVerify?.storageKey ?: return@launch
                                    val normalizedNote = CartRules.normalizeNote(requestedNote)
                                    confirmedCartLinePrice =
                                        ConfirmedCartLinePrice(
                                            ownerKey = conflictOwnerKey,
                                            foodId = verifiedFood.id,
                                            normalizedNote = normalizedNote,
                                            confirmedPriceVnd = writeResult.attemptedUnitPriceVnd,
                                        )
                                    _addToCartNotice.value =
                                        AddToCartNotice.CartLinePriceConflict(
                                            storedPriceVnd = writeResult.storedUnitPriceVnd,
                                            newPriceVnd = writeResult.attemptedUnitPriceVnd,
                                        )
                                }

                                is CartOperationResult.QuantityLimitExceeded -> {
                                    _addToCartNotice.value =
                                        AddToCartNotice.QuantityLimitExceeded(
                                            currentQuantity = writeResult.currentQuantity,
                                            requestedQuantity = writeResult.requestedQuantity,
                                            maxQuantity = writeResult.maxQuantity,
                                        )
                                }

                                is CartOperationResult.SessionInactive -> {
                                    confirmedCartLinePrice = null
                                    _addToCartNotice.value =
                                        AddToCartNotice.Resource(
                                            R.string.detail_cart_session_changed
                                        )
                                }

                                is CartOperationResult.InvalidFood -> {
                                    _addToCartNotice.value =
                                        AddToCartNotice.Resource(R.string.toast_item_unavailable)
                                }

                                is CartOperationResult.WriteAborted -> {
                                    if (_foodId.value == displayedFood.id) {
                                        val stillValid =
                                            ensureLiveFoodStillValidForDetailWrite(
                                                foodId = verifiedFood.id,
                                                expectedPriceVnd = verifiedFood.priceVnd,
                                                displayedPriceVnd = displayedFood.priceVnd,
                                                verifiedSyncGeneration = verifiedGen,
                                                verifiedEpoch = requestEpoch,
                                                verifiedFoodMutationEpoch = requestFoodEpoch,
                                            )
                                        if (stillValid) {
                                            _addToCartNotice.value =
                                                AddToCartNotice.Resource(
                                                    R.string.detail_cart_blocked_unverified
                                                )
                                        }
                                    }
                                }

                                is CartOperationResult.PendingCheckoutBlocked -> {
                                    _addToCartNotice.value =
                                        AddToCartNotice.Resource(
                                            R.string.reorder_dialog_pending_checkout_blocked
                                        )
                                }

                                is CartOperationResult.InvalidQuantity,
                                is CartOperationResult.InvalidInput,
                                is CartOperationResult.NotFound,
                                is CartOperationResult.StorageError -> {
                                    _addToCartNotice.value =
                                        AddToCartNotice.Resource(R.string.detail_cart_storage_error)
                                }
                            }
                        }

                        is FoodVerificationResult.OutOfStock -> {
                            _addToCartNotice.value =
                                AddToCartNotice.Resource(R.string.toast_item_unavailable)
                        }

                        is FoodVerificationResult.Unavailable -> {
                            _addToCartNotice.value =
                                AddToCartNotice.Resource(R.string.detail_food_unavailable)
                        }

                        is FoodVerificationResult.Unverified -> {
                            _addToCartNotice.value =
                                AddToCartNotice.Resource(R.string.detail_cart_blocked_unverified)
                        }
                    }
                } finally {
                    activeAddToCartJob = null
                    _isVerifyingAddToCart.value = false
                }
            }
        activeAddToCartJob = job
    }

    fun toggleFavorite() {
        val currentFoodId = _foodId.value.trim()
        val sessionManager = userSessionManager ?: return
        val useCase = toggleFavoriteUseCase ?: return
        if (currentFoodId.isEmpty()) return

        val session = sessionManager.sessionState.value
        if (session is UserSessionState.Guest) {
            _events.trySend(FoodDetailEvent.RequireLoginForFavorite)
            return
        }
        val customer = session as? UserSessionState.Customer ?: return
        val expectedUid = customer.user.uid
        val expectedGen = sessionManager.currentSessionGeneration
        val currentlyFavorite = isFavorite.value

        if (!_isFavoriteBusy.compareAndSet(false, true)) return
        viewModelScope.launch {
            try {
                val result =
                    useCase(
                        foodId = currentFoodId,
                        targetFavorite = !currentlyFavorite,
                        expectedUid = expectedUid,
                        expectedSessionGeneration = expectedGen,
                    )
                val liveCustomer = sessionManager.sessionState.value as? UserSessionState.Customer
                if (
                    liveCustomer?.user?.uid != expectedUid ||
                        sessionManager.currentSessionGeneration != expectedGen
                ) {
                    return@launch
                }
                when (result) {
                    is FavoriteWriteResult.Success -> {
                        val msg =
                            if (result.isFavorite) R.string.favorite_added_notice
                            else R.string.favorite_removed_notice
                        _events.send(FoodDetailEvent.NoticeMessage(msg))
                    }
                    FavoriteWriteResult.Unauthenticated -> {
                        _events.send(FoodDetailEvent.RequireLoginForFavorite)
                    }
                    FavoriteWriteResult.Unauthorized -> {
                        _events.send(
                            FoodDetailEvent.NoticeMessage(R.string.favorite_error_unauthorized)
                        )
                    }
                    FavoriteWriteResult.FoodUnavailable -> {
                        _events.send(
                            FoodDetailEvent.NoticeMessage(R.string.favorite_error_food_unavailable)
                        )
                    }
                    FavoriteWriteResult.NetworkError -> {
                        _events.send(FoodDetailEvent.NoticeMessage(R.string.favorite_error_offline))
                    }
                    FavoriteWriteResult.AlreadyInProgress -> Unit
                    is FavoriteWriteResult.StorageError -> {
                        _events.send(FoodDetailEvent.NoticeMessage(R.string.favorite_error_generic))
                    }
                }
            } finally {
                _isFavoriteBusy.value = false
            }
        }
    }

    fun retryFoodDetail() {
        retryUpstreamStreams()
    }

    fun retryRecommendedFoods() {
        retryUpstreamStreams()
    }

    fun retryMenuSync() {
        _addToCartNotice.value = null
        foodRepository.retryMenuSync()
    }

    fun retryStoreSettings() {
        foodRepository.retryStoreSettings()
    }

    fun retryCartSession() {
        _addToCartNotice.value = null
        observeActiveGuestCartUseCase.retry()
    }

    private fun retryUpstreamStreams() {
        _addToCartNotice.value = null
        val foodsFailed = foodRepository.foodsState.value is DataStreamState.Error
        val categoriesFailed = foodRepository.categoriesState.value is DataStreamState.Error
        when {
            foodsFailed && categoriesFailed -> foodRepository.retryMenuSync()
            foodsFailed -> foodRepository.retryFoods()
            categoriesFailed -> foodRepository.retryCategories()
            else -> foodRepository.retryMenuSync()
        }
    }

    private fun applyObservedCartState(state: ActiveGuestCartState) {
        if (isExecutingAtomicFirstAdd.get()) {
            pendingCartStateDuringFirstAdd.set(state)
            return
        }
        verifiedBadgeBacking.value = state.badgeQuantity
        onCartSessionStateObserved(state)
    }

    private fun parkDraftForPendingVerification() {
        val currentOwnerState = draftOwnerStateRef.get()
        if (
            currentOwnerState is DraftOwnerState.Confirmed &&
                draftOwnershipRef.get() == DraftOwnership.Confirmed(currentOwnerState.owner)
        ) {
            val qty = _quantity.value
            val currentNote = _note.value
            if (qty != MIN_QUANTITY || currentNote.isNotEmpty()) {
                pendingRestoredDraftRef.set(
                    PendingRestoredDraft(
                        ownerMarker = ownerMarkerFor(currentOwnerState.owner),
                        foodId = _foodId.value,
                        quantity = qty,
                        note = currentNote,
                    )
                )
            }
        }
        draftOwnerStateRef.set(DraftOwnerState.Pending)
        draftOwnershipRef.set(DraftOwnership.Unconfirmed)
        _isDraftSessionReady.value = false
        _isCartSessionError.value = false
        _quantity.value = MIN_QUANTITY
        _note.value = ""
        cancelActiveAddToCartAndDrainEvents()
        confirmedCartLinePrice = null
        _addToCartNotice.value = null
    }

    private fun onCartSessionStateObserved(state: ActiveGuestCartState) {
        when (state) {
            is ActiveGuestCartState.Loading -> {
                _isCartSessionError.value = false
                val loadingOwner = state.activeOwner
                if (loadingOwner != null) {
                    onConfirmedOwnerObserved(loadingOwner)
                } else {
                    parkDraftForPendingVerification()
                }
            }

            is ActiveGuestCartState.Ready -> {
                _isCartSessionError.value = false
                onConfirmedOwnerObserved(state.activeOwner)
            }

            is ActiveGuestCartState.ReadError -> {
                _isCartSessionError.value = true
                _isDraftSessionReady.value = false
                draftOwnerStateRef.set(DraftOwnerState.ReadError)
                pendingRestoredDraftRef.set(null)
                cancelActiveAddToCartAndDrainEvents()
                confirmedCartLinePrice = null
                _quantity.value = MIN_QUANTITY
                _note.value = ""
                draftOwnershipRef.set(DraftOwnership.Unconfirmed)
                scrubInvalidSavedDraft()
            }
        }
    }

    private fun onConfirmedOwnerObserved(incomingOwner: CartOwner?) {
        val wasEverConfirmed = hasEverConfirmedOwner.getAndSet(true)
        val previousOwner = lastConfirmedOwnerRef.getAndSet(incomingOwner)
        val restored = pendingRestoredDraftRef.getAndSet(null)
        draftOwnerStateRef.set(DraftOwnerState.Confirmed(incomingOwner))

        if (wasEverConfirmed && previousOwner != incomingOwner) {
            cancelActiveAddToCartAndDrainEvents()
            confirmedCartLinePrice = null
            _addToCartNotice.value = null
            resetDraftStateForConfirmedOwner(incomingOwner)
            _isDraftSessionReady.value = true
            return
        }

        if (restored != null) {
            val incomingMarker = ownerMarkerFor(incomingOwner)
            if (restored.ownerMarker == incomingMarker && restored.foodId == _foodId.value) {
                _quantity.value = restored.quantity
                _note.value = restored.note
                draftOwnershipRef.set(DraftOwnership.Confirmed(incomingOwner))
                syncDraftToSavedState(incomingOwner)
            } else {
                cancelActiveAddToCartAndDrainEvents()
                confirmedCartLinePrice = null
                _addToCartNotice.value = null
                resetDraftStateForConfirmedOwner(incomingOwner)
            }
            _isDraftSessionReady.value = true
            return
        }

        if (
            !wasEverConfirmed || draftOwnershipRef.get() != DraftOwnership.Confirmed(incomingOwner)
        ) {
            resetDraftStateForConfirmedOwner(incomingOwner)
        }
        _isDraftSessionReady.value = true
    }

    private fun isCurrentConfirmedOwner(expectedOwner: CartOwner?): Boolean {
        val currentState = draftOwnerStateRef.get()
        return currentState is DraftOwnerState.Confirmed && currentState.owner == expectedOwner
    }

    private fun extractPendingRestoredDraft(): PendingRestoredDraft? {
        val rawQty = savedStateHandle.get<Int>(KEY_QUANTITY)
        val rawNote = savedStateHandle.get<String>(KEY_NOTE).orEmpty().take(MAX_NOTE_LENGTH)
        val clampedQty = (rawQty ?: MIN_QUANTITY).coerceIn(MIN_QUANTITY, MAX_QUANTITY)
        val hasNonDefaultDraft = clampedQty != MIN_QUANTITY || rawNote.isNotEmpty()
        val savedOwnerMarker = savedStateHandle.get<String>(KEY_DRAFT_OWNER_KEY)
        val savedFoodId = savedStateHandle.get<String>(KEY_DRAFT_FOOD_ID)
        val isTupleValid =
            savedOwnerMarker != null && savedFoodId != null && savedFoodId == _foodId.value
        if (!isTupleValid) {
            scrubInvalidSavedDraft()
            return null
        }
        if (!hasNonDefaultDraft) {
            return null
        }
        return PendingRestoredDraft(
            ownerMarker = savedOwnerMarker,
            foodId = savedFoodId,
            quantity = clampedQty,
            note = rawNote,
        )
    }

    private fun scrubInvalidSavedDraft() {
        savedStateHandle[KEY_QUANTITY] = MIN_QUANTITY
        savedStateHandle[KEY_NOTE] = ""
        savedStateHandle[KEY_DRAFT_FOOD_ID] = _foodId.value
        savedStateHandle.remove<String>(KEY_DRAFT_OWNER_KEY)
    }

    private fun cancelActiveAddToCartAndDrainEvents() {
        activeAddToCartJob?.cancel()
        activeAddToCartJob = null
        while (_events.tryReceive().isSuccess) {
            // Drain stale AddedToCart events from a previous owner or dish.
        }
    }

    private fun resetDraftStateForConfirmedOwner(owner: CartOwner?) {
        _quantity.value = MIN_QUANTITY
        _note.value = ""
        draftOwnershipRef.set(DraftOwnership.Confirmed(owner))
        syncDraftToSavedState(owner)
    }

    /**
     * Atomically writes all draft fields (`quantity`, `note`, `foodId`, and confirmed
     * `ownerMarker`) from current in-memory state so `SavedStateHandle` can never combine a new
     * owner marker with unconfirmed or stale fields from a previous guest session.
     */
    private fun syncDraftToSavedState(owner: CartOwner?) {
        savedStateHandle[KEY_QUANTITY] = _quantity.value
        savedStateHandle[KEY_NOTE] = _note.value
        savedStateHandle[KEY_DRAFT_FOOD_ID] = _foodId.value
        savedStateHandle[KEY_DRAFT_OWNER_KEY] = ownerMarkerFor(owner)
    }

    private fun ownerMarkerFor(owner: CartOwner?): String = owner?.storageKey ?: OWNER_NONE_MARKER

    private fun ensureLiveFoodStillValidForDetailWrite(
        foodId: String,
        expectedPriceVnd: Long,
        displayedPriceVnd: Long,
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
                    confirmedCartLinePrice = null
                    _addToCartNotice.value =
                        AddToCartNotice.Resource(R.string.detail_cart_blocked_unverified)
                    false
                }
            }
            is LiveFoodWriteValidity.PriceChanged -> {
                confirmedCartLinePrice = null
                _addToCartNotice.value =
                    AddToCartNotice.LivePriceChanged(
                        oldPriceVnd = displayedPriceVnd,
                        newPriceVnd = validity.food.priceVnd,
                    )
                false
            }
            is LiveFoodWriteValidity.OutOfStock -> {
                _addToCartNotice.value = AddToCartNotice.Resource(R.string.toast_item_unavailable)
                false
            }
            is LiveFoodWriteValidity.Unavailable -> {
                _addToCartNotice.value = AddToCartNotice.Resource(R.string.detail_food_unavailable)
                false
            }
            is LiveFoodWriteValidity.Unverified -> {
                _addToCartNotice.value =
                    AddToCartNotice.Resource(R.string.detail_cart_blocked_unverified)
                false
            }
        }

    private fun setQuantity(value: Int, confirmedOwner: CartOwner?) {
        val clamped = value.coerceIn(MIN_QUANTITY, MAX_QUANTITY)
        _quantity.value = clamped
        syncDraftToSavedState(confirmedOwner)
    }

    private fun setNote(value: String, confirmedOwner: CartOwner?) {
        _note.value = value
        syncDraftToSavedState(confirmedOwner)
    }

    internal companion object {
        const val KEY_QUANTITY = "food_detail_quantity"
        const val KEY_NOTE = "food_detail_note"
        const val KEY_DRAFT_OWNER_KEY = "food_detail_draft_owner_key"
        const val KEY_DRAFT_FOOD_ID = "food_detail_draft_food_id"
        const val OWNER_NONE_MARKER = ""
        const val MIN_QUANTITY = CartRules.MIN_LINE_QUANTITY
        const val MAX_QUANTITY = CartRules.MAX_LINE_QUANTITY
        const val MAX_NOTE_LENGTH = 200
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
