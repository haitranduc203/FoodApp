package com.example.foodapp.feature.search

import androidx.annotation.StringRes
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.foodapp.R
import com.example.foodapp.domain.model.Category
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.FavoriteWriteResult
import com.example.foodapp.domain.model.Food
import com.example.foodapp.domain.model.FoodAvailabilityFilter
import com.example.foodapp.domain.model.FoodSortOption
import com.example.foodapp.domain.model.MenuFilters
import com.example.foodapp.domain.model.MenuSearchEngine
import com.example.foodapp.domain.model.MenuSyncState
import com.example.foodapp.domain.model.PriceRangeFilter
import com.example.foodapp.domain.model.SearchFilterState
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.repository.FavoriteRepository
import com.example.foodapp.domain.repository.FoodRepository
import com.example.foodapp.domain.repository.SearchHistoryRepository
import com.example.foodapp.domain.session.UserSessionManager
import com.example.foodapp.domain.usecase.ToggleFavoriteUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface SearchResultsUiState {
    data object Loading : SearchResultsUiState

    data class Error(@get:StringRes @param:StringRes val messageResId: Int) : SearchResultsUiState

    data object EmptyMenu : SearchResultsUiState

    data object NoResults : SearchResultsUiState

    data class Success(val foods: List<Food>) : SearchResultsUiState
}

sealed interface SearchEvent {
    data object RequireLoginForFavorite : SearchEvent

    data class Message(@get:StringRes @param:StringRes val messageResId: Int) : SearchEvent
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class SearchViewModel
@Inject
constructor(
    private val foodRepository: FoodRepository,
    private val searchHistoryRepository: SearchHistoryRepository,
    private val favoriteRepository: FavoriteRepository,
    private val toggleFavoriteUseCase: ToggleFavoriteUseCase,
    private val userSessionManager: UserSessionManager,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val _filterState = MutableStateFlow(restoreFilterState(savedStateHandle))
    val filterState: StateFlow<SearchFilterState> = _filterState.asStateFlow()

    private val _busyFavoriteFoodIds = MutableStateFlow<Set<String>>(emptySet())
    val busyFavoriteFoodIds: StateFlow<Set<String>> = _busyFavoriteFoodIds.asStateFlow()

    private val _events = Channel<SearchEvent>(Channel.BUFFERED)
    val events: Flow<SearchEvent> = _events.receiveAsFlow()

    val menuSyncState: StateFlow<MenuSyncState> =
        foodRepository.menuSyncState.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = foodRepository.menuSyncState.value,
        )

    private val historyScopeFlow: StateFlow<String?> =
        userSessionManager.sessionState
            .map(::historyScopeForSession)
            .distinctUntilChanged()
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = historyScopeForSession(userSessionManager.sessionState.value),
            )

    val searchHistory: StateFlow<List<String>> =
        historyScopeFlow
            .flatMapLatest { scopeKey ->
                if (scopeKey == null) {
                    flowOf(emptyList())
                } else {
                    searchHistoryRepository.observeHistory(scopeKey)
                }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = emptyList(),
            )

    val categories: StateFlow<List<Category>> =
        foodRepository.categoriesState
            .map { state -> if (state is DataStreamState.Success) state.data else emptyList() }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = emptyList(),
            )

    private val customerUidFlow =
        userSessionManager.sessionState
            .map { (it as? UserSessionState.Customer)?.user?.uid }
            .distinctUntilChanged()

    val favoriteFoodIds: StateFlow<Set<String>> =
        customerUidFlow
            .flatMapLatest { uid ->
                if (uid == null) {
                    flowOf(emptySet())
                } else {
                    favoriteRepository.observeFavoriteIds(uid)
                }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = emptySet(),
            )

    val resultsState: StateFlow<SearchResultsUiState> =
        combine(
                foodRepository.categoriesState,
                foodRepository.foodsState,
                foodRepository.bestSellingCountsState,
                _filterState,
            ) { categoriesStream, foodsStream, bestSellingCounts, filter ->
                when {
                    foodsStream is DataStreamState.Error ||
                        categoriesStream is DataStreamState.Error ->
                        SearchResultsUiState.Error(R.string.search_load_error)

                    foodsStream is DataStreamState.Loading ||
                        categoriesStream is DataStreamState.Loading -> SearchResultsUiState.Loading

                    foodsStream is DataStreamState.Success &&
                        categoriesStream is DataStreamState.Success -> {
                        val allVisible =
                            MenuFilters.visibleFoods(
                                foods = foodsStream.data,
                                categories = categoriesStream.data,
                            )
                        if (allVisible.isEmpty()) {
                            SearchResultsUiState.EmptyMenu
                        } else {
                            val bestSellingMap =
                                (bestSellingCounts as? DataStreamState.Success)?.data.orEmpty()
                            val filtered =
                                MenuSearchEngine.filterAndSort(
                                    foods = foodsStream.data,
                                    categories = categoriesStream.data,
                                    filter = filter,
                                    bestSellingCounts = bestSellingMap,
                                )
                            if (filtered.isEmpty()) {
                                SearchResultsUiState.NoResults
                            } else {
                                SearchResultsUiState.Success(filtered)
                            }
                        }
                    }

                    else -> SearchResultsUiState.Loading
                }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = SearchResultsUiState.Loading,
            )

    fun onQueryChange(rawQuery: String) {
        val bounded = rawQuery.take(MenuSearchEngine.MAX_HISTORY_QUERY_LENGTH)
        updateFilterState { it.copy(query = bounded) }
    }

    fun submitSearch(rawQuery: String = _filterState.value.query) {
        val sanitized = MenuSearchEngine.sanitizeForHistory(rawQuery)
        if (sanitized != _filterState.value.query) {
            updateFilterState { it.copy(query = sanitized) }
        }
        if (sanitized.isEmpty()) return
        val scopeKey = historyScopeForSession(userSessionManager.sessionState.value) ?: return
        viewModelScope.launch { searchHistoryRepository.recordQuery(scopeKey, sanitized) }
    }

    fun selectHistoryItem(query: String) {
        val sanitized = MenuSearchEngine.sanitizeForHistory(query)
        updateFilterState { it.copy(query = sanitized) }
        if (sanitized.isEmpty()) return
        val scopeKey = historyScopeForSession(userSessionManager.sessionState.value) ?: return
        viewModelScope.launch { searchHistoryRepository.recordQuery(scopeKey, sanitized) }
    }

    fun removeHistoryItem(query: String) {
        val scopeKey = historyScopeForSession(userSessionManager.sessionState.value) ?: return
        viewModelScope.launch { searchHistoryRepository.removeQuery(scopeKey, query) }
    }

    fun clearHistory() {
        val scopeKey = historyScopeForSession(userSessionManager.sessionState.value) ?: return
        viewModelScope.launch { searchHistoryRepository.clearHistory(scopeKey) }
    }

    fun selectCategory(categoryId: String?) {
        val cleanId = categoryId?.trim()?.takeIf { it.isNotEmpty() }
        updateFilterState { current ->
            val next = if (current.categoryId == cleanId) null else cleanId
            current.copy(categoryId = next)
        }
    }

    fun selectPriceRange(priceRange: PriceRangeFilter) {
        updateFilterState { it.copy(priceRange = priceRange) }
    }

    fun selectAvailability(availability: FoodAvailabilityFilter) {
        updateFilterState { it.copy(availability = availability) }
    }

    fun selectSortOption(sortOption: FoodSortOption) {
        updateFilterState { it.copy(sortOption = sortOption) }
    }

    fun resetFilters() {
        updateFilterState { SearchFilterState() }
    }

    fun retryMenu() {
        foodRepository.retryMenuSync()
    }

    fun toggleFavorite(foodId: String) {
        val cleanFoodId = foodId.trim()
        if (cleanFoodId.isEmpty()) return
        val session = userSessionManager.sessionState.value
        if (session is UserSessionState.Guest) {
            _events.trySend(SearchEvent.RequireLoginForFavorite)
            return
        }
        val customer = session as? UserSessionState.Customer ?: return
        val expectedUid = customer.user.uid
        val expectedGen = userSessionManager.currentSessionGeneration
        val currentlyFavorite = cleanFoodId in favoriteFoodIds.value

        if (cleanFoodId in _busyFavoriteFoodIds.value) return
        _busyFavoriteFoodIds.update { it + cleanFoodId }

        viewModelScope.launch {
            try {
                when (
                    val result =
                        toggleFavoriteUseCase(
                            foodId = cleanFoodId,
                            targetFavorite = !currentlyFavorite,
                            expectedUid = expectedUid,
                            expectedSessionGeneration = expectedGen,
                        )
                ) {
                    is FavoriteWriteResult.Success -> {
                        val msg =
                            if (result.isFavorite) {
                                R.string.favorite_added_notice
                            } else {
                                R.string.favorite_removed_notice
                            }
                        _events.send(SearchEvent.Message(msg))
                    }
                    FavoriteWriteResult.Unauthenticated -> {
                        _events.send(SearchEvent.RequireLoginForFavorite)
                    }
                    FavoriteWriteResult.Unauthorized -> {
                        _events.send(SearchEvent.Message(R.string.favorite_error_unauthorized))
                    }
                    FavoriteWriteResult.FoodUnavailable -> {
                        _events.send(SearchEvent.Message(R.string.favorite_error_food_unavailable))
                    }
                    FavoriteWriteResult.NetworkError -> {
                        _events.send(SearchEvent.Message(R.string.favorite_error_offline))
                    }
                    FavoriteWriteResult.AlreadyInProgress -> Unit
                    is FavoriteWriteResult.StorageError -> {
                        _events.send(SearchEvent.Message(R.string.favorite_error_generic))
                    }
                }
            } finally {
                _busyFavoriteFoodIds.update { it - cleanFoodId }
            }
        }
    }

    private fun updateFilterState(transform: (SearchFilterState) -> SearchFilterState) {
        val updated = transform(_filterState.value)
        _filterState.value = updated
        persistFilterState(savedStateHandle, updated)
    }

    companion object {
        private const val STOP_TIMEOUT_MILLIS = 5_000L
        internal const val KEY_QUERY = "search_query"
        internal const val KEY_CATEGORY_ID = "search_category_id"
        internal const val KEY_PRICE_RANGE = "search_price_range"
        internal const val KEY_AVAILABILITY = "search_availability"
        internal const val KEY_SORT_OPTION = "search_sort_option"

        internal fun historyScopeForSession(session: UserSessionState): String? =
            when (session) {
                UserSessionState.Guest -> SearchHistoryRepository.GUEST_SCOPE_KEY
                is UserSessionState.Customer ->
                    SearchHistoryRepository.accountScopeKey(session.user.uid)
                else -> null
            }

        private fun restoreFilterState(handle: SavedStateHandle): SearchFilterState {
            val query =
                handle
                    .get<String>(KEY_QUERY)
                    .orEmpty()
                    .take(MenuSearchEngine.MAX_HISTORY_QUERY_LENGTH)
            val categoryId = handle.get<String>(KEY_CATEGORY_ID)?.takeIf { it.isNotBlank() }
            val priceRange =
                handle.get<String>(KEY_PRICE_RANGE)?.let { name ->
                    PriceRangeFilter.entries.firstOrNull { it.name == name }
                } ?: PriceRangeFilter.ALL
            val availability =
                handle.get<String>(KEY_AVAILABILITY)?.let { name ->
                    FoodAvailabilityFilter.entries.firstOrNull { it.name == name }
                } ?: FoodAvailabilityFilter.ALL
            val sortOption =
                handle.get<String>(KEY_SORT_OPTION)?.let { name ->
                    FoodSortOption.entries.firstOrNull { it.name == name }
                } ?: FoodSortOption.POPULAR
            return SearchFilterState(
                query = query,
                categoryId = categoryId,
                priceRange = priceRange,
                availability = availability,
                sortOption = sortOption,
            )
        }

        private fun persistFilterState(handle: SavedStateHandle, state: SearchFilterState) {
            handle[KEY_QUERY] = state.query
            if (state.categoryId != null) {
                handle[KEY_CATEGORY_ID] = state.categoryId
            } else {
                handle.remove<String>(KEY_CATEGORY_ID)
            }
            handle[KEY_PRICE_RANGE] = state.priceRange.name
            handle[KEY_AVAILABILITY] = state.availability.name
            handle[KEY_SORT_OPTION] = state.sortOption.name
        }
    }
}
