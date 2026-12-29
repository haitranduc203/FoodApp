package com.example.foodapp.feature.home

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.foodapp.R
import com.example.foodapp.core.ui.StoreSettingsUiState
import com.example.foodapp.core.ui.UiState
import com.example.foodapp.core.ui.toStoreSettingsUiState
import com.example.foodapp.domain.model.BestSellingFoodItem
import com.example.foodapp.domain.model.Category
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.FavoriteWriteResult
import com.example.foodapp.domain.model.Food
import com.example.foodapp.domain.model.MenuFilters
import com.example.foodapp.domain.model.MenuSyncState
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.repository.FavoriteRepository
import com.example.foodapp.domain.repository.FoodRepository
import com.example.foodapp.domain.session.UserSessionManager
import com.example.foodapp.domain.session.sessionScopedStateIn
import com.example.foodapp.domain.usecase.ObserveActiveGuestCartUseCase
import com.example.foodapp.domain.usecase.ToggleFavoriteUseCase
import com.example.foodapp.domain.usecase.stateInResettingOnStop
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface HomeEvent {
    data object RequireLoginForFavorite : HomeEvent

    data class Message(@get:StringRes @param:StringRes val messageResId: Int) : HomeEvent
}

@HiltViewModel
class HomeViewModel
private constructor(
    private val foodRepository: FoodRepository,
    observeActiveGuestCartUseCase: ObserveActiveGuestCartUseCase,
    private val favoriteRepository: FavoriteRepository?,
    private val toggleFavoriteUseCase: ToggleFavoriteUseCase?,
    private val userSessionManager: UserSessionManager?,
    @Suppress("UNUSED_PARAMETER") unused: Unit,
) : ViewModel() {

    @Inject
    constructor(
        foodRepository: FoodRepository,
        observeActiveGuestCartUseCase: ObserveActiveGuestCartUseCase,
        favoriteRepository: FavoriteRepository,
        toggleFavoriteUseCase: ToggleFavoriteUseCase,
        userSessionManager: UserSessionManager,
    ) : this(
        foodRepository = foodRepository,
        observeActiveGuestCartUseCase = observeActiveGuestCartUseCase,
        favoriteRepository = favoriteRepository,
        toggleFavoriteUseCase = toggleFavoriteUseCase,
        userSessionManager = userSessionManager,
        unused = Unit,
    )

    internal constructor(
        foodRepository: FoodRepository,
        observeActiveGuestCartUseCase: ObserveActiveGuestCartUseCase,
    ) : this(
        foodRepository = foodRepository,
        observeActiveGuestCartUseCase = observeActiveGuestCartUseCase,
        favoriteRepository = null,
        toggleFavoriteUseCase = null,
        userSessionManager = null,
        unused = Unit,
    )

    private val _busyFavoriteFoodIds = MutableStateFlow<Set<String>>(emptySet())
    val busyFavoriteFoodIds: StateFlow<Set<String>> = _busyFavoriteFoodIds.asStateFlow()

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    private val _events = Channel<HomeEvent>(Channel.BUFFERED)
    val events: Flow<HomeEvent> = _events.receiveAsFlow()

    val favoriteFoodIds: StateFlow<Set<String>> =
        if (favoriteRepository != null && userSessionManager != null) {
            userSessionManager.sessionScopedStateIn(
                scope = viewModelScope,
                stopTimeoutMillis = STOP_TIMEOUT_MILLIS,
                resolveOwnerKey = { (it as? UserSessionState.Customer)?.user?.uid },
                safeValueFor = { emptySet() },
                sourceForOwner = { uid -> favoriteRepository.observeFavoriteIds(uid) },
            )
        } else {
            MutableStateFlow(emptySet())
        }

    val cartBadgeCount: StateFlow<Int> =
        observeActiveGuestCartUseCase
            .observeCartStateVerifiedOnStart()
            .map { it.badgeQuantity }
            .stateInResettingOnStop(
                scope = viewModelScope,
                stopTimeoutMillis = STOP_TIMEOUT_MILLIS,
                initialValue = 0,
            )

    val storeSettingsState: StateFlow<StoreSettingsUiState> =
        foodRepository.storeSettingsState
            .toStoreSettingsUiState { foodRepository.lastKnownStoreSettings?.isAcceptingOrders }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = StoreSettingsUiState.Loading,
            )

    val menuSyncState: StateFlow<MenuSyncState> =
        foodRepository.menuSyncState.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = foodRepository.menuSyncState.value,
        )

    val categoriesState: StateFlow<UiState<List<Category>>> =
        foodRepository.categoriesState
            .map { state ->
                when (state) {
                    is DataStreamState.Loading -> UiState.Loading
                    is DataStreamState.Error -> UiState.Error(R.string.error_load_categories)
                    is DataStreamState.Success -> {
                        if (state.data.isEmpty()) UiState.Empty else UiState.Success(state.data)
                    }
                }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = UiState.Loading,
            )

    val featuredFoodsState: StateFlow<UiState<List<Food>>> =
        combine(foodRepository.categoriesState, foodRepository.foodsState) {
                categoriesStream,
                foodsStream ->
                when {
                    foodsStream is DataStreamState.Error ||
                        categoriesStream is DataStreamState.Error -> {
                        UiState.Error(R.string.error_load_foods)
                    }

                    foodsStream is DataStreamState.Loading ||
                        categoriesStream is DataStreamState.Loading -> {
                        UiState.Loading
                    }

                    foodsStream is DataStreamState.Success &&
                        categoriesStream is DataStreamState.Success -> {
                        val featured =
                            MenuFilters.featuredFoods(
                                foods = foodsStream.data,
                                categories = categoriesStream.data,
                            )
                        if (featured.isEmpty()) UiState.Empty else UiState.Success(featured)
                    }

                    else -> UiState.Loading
                }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = UiState.Loading,
            )

    val bestSellingFoodsState: StateFlow<List<BestSellingFoodItem>> =
        combine(
                foodRepository.categoriesState,
                foodRepository.foodsState,
                foodRepository.bestSellingCountsState,
            ) { categoriesStream, foodsStream, countsStream ->
                val categories = (categoriesStream as? DataStreamState.Success)?.data.orEmpty()
                val foods = (foodsStream as? DataStreamState.Success)?.data.orEmpty()
                val counts = (countsStream as? DataStreamState.Success)?.data.orEmpty()
                if (categories.isEmpty() || foods.isEmpty() || counts.isEmpty()) {
                    emptyList()
                } else {
                    MenuFilters.bestSellingFoods(
                        foods = foods,
                        categories = categories,
                        bestSellingCounts = counts,
                    )
                }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = emptyList(),
            )

    fun toggleFavorite(foodId: String) {
        val cleanFoodId = foodId.trim()
        val sessionManager = userSessionManager ?: return
        val useCase = toggleFavoriteUseCase ?: return
        if (cleanFoodId.isEmpty()) return

        val session = sessionManager.sessionState.value
        if (session is UserSessionState.Guest) {
            _events.trySend(HomeEvent.RequireLoginForFavorite)
            return
        }
        val customer = session as? UserSessionState.Customer ?: return
        val expectedUid = customer.user.uid
        val expectedGen = sessionManager.currentSessionGeneration
        val currentlyFavorite = cleanFoodId in favoriteFoodIds.value

        if (cleanFoodId in _busyFavoriteFoodIds.value) return
        _busyFavoriteFoodIds.update { it + cleanFoodId }

        viewModelScope.launch {
            try {
                val result =
                    useCase(
                        foodId = cleanFoodId,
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
                        _events.send(HomeEvent.Message(msg))
                    }
                    FavoriteWriteResult.Unauthenticated -> {
                        _events.send(HomeEvent.RequireLoginForFavorite)
                    }
                    FavoriteWriteResult.Unauthorized -> {
                        _events.send(HomeEvent.Message(R.string.favorite_error_unauthorized))
                    }
                    FavoriteWriteResult.FoodUnavailable -> {
                        _events.send(HomeEvent.Message(R.string.favorite_error_food_unavailable))
                    }
                    FavoriteWriteResult.NetworkError -> {
                        _events.send(HomeEvent.Message(R.string.favorite_error_offline))
                    }
                    FavoriteWriteResult.AlreadyInProgress -> Unit
                    is FavoriteWriteResult.StorageError -> {
                        _events.send(HomeEvent.Message(R.string.favorite_error_generic))
                    }
                }
            } finally {
                _busyFavoriteFoodIds.update { it - cleanFoodId }
            }
        }
    }

    fun retryCategories() {
        foodRepository.retryCategories()
    }

    fun retryFeaturedFoods() {
        val foodsFailed = foodRepository.foodsState.value is DataStreamState.Error
        val categoriesFailed = foodRepository.categoriesState.value is DataStreamState.Error
        when {
            foodsFailed && categoriesFailed -> foodRepository.retryMenuSync()
            foodsFailed -> foodRepository.retryFoods()
            categoriesFailed -> foodRepository.retryCategories()
            else -> foodRepository.retryFoods()
        }
    }

    fun retryStoreSettings() {
        foodRepository.retryStoreSettings()
    }

    fun retryMenuSync() {
        foodRepository.retryMenuSync()
    }

    fun refreshHome() {
        if (_isRefreshing.value) return
        _isRefreshing.value = true
        foodRepository.retryMenuSync()
        foodRepository.retryStoreSettings()
        viewModelScope.launch {
            try {
                delay(320L)
            } finally {
                _isRefreshing.value = false
            }
        }
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
