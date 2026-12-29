package com.example.foodapp.feature.favorite

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.foodapp.R
import com.example.foodapp.core.ui.motion.MotionSessionKey
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.FavoriteWriteResult
import com.example.foodapp.domain.model.Food
import com.example.foodapp.domain.model.MenuFilters
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.repository.FavoriteRepository
import com.example.foodapp.domain.repository.FoodRepository
import com.example.foodapp.domain.session.UserSessionManager
import com.example.foodapp.domain.session.sessionScopedStateIn
import com.example.foodapp.domain.usecase.ToggleFavoriteUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class FavoriteFoodItem(val food: Food, val favoritedAt: Long)

data class UnavailableFavoriteItem(val foodId: String, val favoritedAt: Long)

sealed interface FavoritesUiState {
    data object Loading : FavoritesUiState

    data class Error(@get:StringRes @param:StringRes val messageResId: Int) : FavoritesUiState

    data object Empty : FavoritesUiState

    data class Content(
        val activeItems: List<FavoriteFoodItem>,
        val unavailableItems: List<UnavailableFavoriteItem>,
        val isOnline: Boolean,
        val busyFoodIds: Set<String>,
        val sessionKey: MotionSessionKey? = null,
    ) : FavoritesUiState
}

sealed interface FavoritesEvent {
    data class Message(@get:StringRes @param:StringRes val messageResId: Int) : FavoritesEvent
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class FavoritesViewModel
@Inject
constructor(
    private val favoriteRepository: FavoriteRepository,
    private val foodRepository: FoodRepository,
    private val toggleFavoriteUseCase: ToggleFavoriteUseCase,
    private val userSessionManager: UserSessionManager,
) : ViewModel() {

    private val retryTrigger = MutableStateFlow(0L)
    private val busyFoodIds = MutableStateFlow<Set<String>>(emptySet())
    private val _events = Channel<FavoritesEvent>(Channel.BUFFERED)
    val events: Flow<FavoritesEvent> = _events.receiveAsFlow()

    val uiState: StateFlow<FavoritesUiState> =
        userSessionManager.sessionScopedStateIn(
            scope = viewModelScope,
            stopTimeoutMillis = STOP_TIMEOUT_MILLIS,
            resolveOwnerKey = { (it as? UserSessionState.Customer)?.user?.uid },
            safeValueFor = { session ->
                when (session) {
                    is UserSessionState.Customer,
                    UserSessionState.Initializing,
                    is UserSessionState.VerifyingRole -> FavoritesUiState.Loading
                    else -> FavoritesUiState.Empty
                }
            },
            sourceForOwner = { uid ->
                val favoritesStream =
                    retryTrigger.flatMapLatest { favoriteRepository.observeFavorites(uid) }
                combine(
                    favoritesStream,
                    foodRepository.categoriesState,
                    foodRepository.foodsState,
                    foodRepository.isRtdbConnected,
                    busyFoodIds,
                ) { favoritesState, categoriesState, foodsState, isOnline, busy ->
                    when {
                        favoritesState is DataStreamState.Error ||
                            foodsState is DataStreamState.Error ||
                            categoriesState is DataStreamState.Error ->
                            FavoritesUiState.Error(R.string.favorites_load_error)

                        favoritesState is DataStreamState.Loading ||
                            foodsState is DataStreamState.Loading ||
                            categoriesState is DataStreamState.Loading -> FavoritesUiState.Loading

                        favoritesState is DataStreamState.Success &&
                            foodsState is DataStreamState.Success &&
                            categoriesState is DataStreamState.Success -> {
                            val records = favoritesState.data
                            if (records.isEmpty()) {
                                FavoritesUiState.Empty
                            } else {
                                val active = mutableListOf<FavoriteFoodItem>()
                                val unavailable = mutableListOf<UnavailableFavoriteItem>()
                                for (record in records) {
                                    val visibleFood =
                                        MenuFilters.findVisibleFoodById(
                                            foods = foodsState.data,
                                            categories = categoriesState.data,
                                            foodId = record.foodId,
                                        )
                                    if (visibleFood != null) {
                                        active.add(
                                            FavoriteFoodItem(
                                                food = visibleFood,
                                                favoritedAt = record.createdAt,
                                            )
                                        )
                                    } else {
                                        unavailable.add(
                                            UnavailableFavoriteItem(
                                                foodId = record.foodId,
                                                favoritedAt = record.createdAt,
                                            )
                                        )
                                    }
                                }
                                FavoritesUiState.Content(
                                    activeItems = active,
                                    unavailableItems = unavailable,
                                    isOnline = isOnline,
                                    busyFoodIds = busy,
                                    sessionKey =
                                        MotionSessionKey(
                                            ownerKey = uid,
                                            sessionGeneration =
                                                userSessionManager.currentSessionGeneration,
                                        ),
                                )
                            }
                        }

                        else -> FavoritesUiState.Loading
                    }
                }
            },
        )

    fun removeFavorite(foodId: String) {
        val cleanFoodId = foodId.trim()
        if (cleanFoodId.isEmpty()) return
        val customer = userSessionManager.sessionState.value as? UserSessionState.Customer ?: return
        val expectedUid = customer.user.uid
        val expectedGen = userSessionManager.currentSessionGeneration

        if (cleanFoodId in busyFoodIds.value) return
        busyFoodIds.update { it + cleanFoodId }

        viewModelScope.launch {
            try {
                val result =
                    toggleFavoriteUseCase(
                        foodId = cleanFoodId,
                        targetFavorite = false,
                        expectedUid = expectedUid,
                        expectedSessionGeneration = expectedGen,
                    )
                val liveCustomer =
                    userSessionManager.sessionState.value as? UserSessionState.Customer
                if (
                    liveCustomer?.user?.uid != expectedUid ||
                        userSessionManager.currentSessionGeneration != expectedGen
                ) {
                    return@launch
                }
                when (result) {
                    is FavoriteWriteResult.Success -> {
                        _events.send(FavoritesEvent.Message(R.string.favorite_removed_notice))
                    }
                    FavoriteWriteResult.NetworkError -> {
                        _events.send(FavoritesEvent.Message(R.string.favorite_error_offline))
                    }
                    FavoriteWriteResult.FoodUnavailable -> {
                        _events.send(
                            FavoritesEvent.Message(R.string.favorite_error_food_unavailable)
                        )
                    }
                    FavoriteWriteResult.Unauthenticated,
                    FavoriteWriteResult.Unauthorized -> {
                        _events.send(FavoritesEvent.Message(R.string.favorite_error_unauthorized))
                    }
                    FavoriteWriteResult.AlreadyInProgress -> Unit
                    is FavoriteWriteResult.StorageError -> {
                        _events.send(FavoritesEvent.Message(R.string.favorite_error_generic))
                    }
                }
            } finally {
                busyFoodIds.update { it - cleanFoodId }
            }
        }
    }

    fun retry() {
        foodRepository.retryMenuSync()
        (userSessionManager.sessionState.value as? UserSessionState.Customer)?.user?.uid?.let { uid
            ->
            favoriteRepository.retryFavorites(uid)
        }
        retryTrigger.update { it + 1L }
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
