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
import com.example.foodapp.domain.session.SessionScopedSnapshot
import com.example.foodapp.domain.session.UserSessionManager
import com.example.foodapp.domain.session.sessionScopedStateHolder
import com.example.foodapp.domain.session.sessionScopedStateIn
import com.example.foodapp.domain.usecase.ToggleFavoriteUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CompletableJob
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class SearchSessionToken(val ownerKey: String?, val sessionGeneration: Long)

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

@OptIn(ExperimentalCoroutinesApi::class, ExperimentalForInheritanceCoroutinesApi::class)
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

    private data class SearchSessionIdentity(
        val scopeKey: String?,
        val generation: Long,
        val isTransitional: Boolean,
    ) {
        fun toToken(): SearchSessionToken =
            SearchSessionToken(ownerKey = scopeKey, sessionGeneration = generation)
    }

    private data class PendingRestoredDraft(
        val ownerScope: String,
        val filterState: SearchFilterState,
    )

    private data class TaggedDraftState(
        val identity: SearchSessionIdentity,
        val filterState: SearchFilterState,
    )

    private val sessionLock = Any()
    private var activeDraftIdentity: SearchSessionIdentity
    private var pendingRestoredDraft: PendingRestoredDraft? = null

    private val historyWriteMutex = Mutex()
    private var sessionWriteJob: CompletableJob =
        SupervisorJob(viewModelScope.coroutineContext[Job])

    private val _draftState: MutableStateFlow<TaggedDraftState>

    @OptIn(ExperimentalForInheritanceCoroutinesApi::class)
    val filterUiState: StateFlow<SessionScopedSnapshot<SearchFilterState>>

    @OptIn(ExperimentalForInheritanceCoroutinesApi::class)
    val filterState: StateFlow<SearchFilterState>

    val currentSessionToken: SearchSessionToken
        get() = currentSessionIdentity().toToken()

    private val _busyFavoriteFoodIds = MutableStateFlow<Set<String>>(emptySet())
    val busyFavoriteFoodIds: StateFlow<Set<String>> = _busyFavoriteFoodIds.asStateFlow()

    private val _events = Channel<SearchEvent>(Channel.BUFFERED)
    val events: Flow<SearchEvent> = _events.receiveAsFlow()

    init {
        val initialIdentity = currentSessionIdentity()
        activeDraftIdentity = initialIdentity
        val savedOwnerScope =
            savedStateHandle.get<String>(KEY_DRAFT_OWNER_SCOPE)?.takeIf { it.isNotBlank() }
        val savedFilter = restoreFilterState(savedStateHandle)
        val hasSavedDraft = savedOwnerScope != null || savedFilter != SearchFilterState()

        val initialFilter =
            when {
                initialIdentity.scopeKey != null -> {
                    if (savedOwnerScope == initialIdentity.scopeKey) {
                        savedFilter
                    } else {
                        if (hasSavedDraft) {
                            clearFilterState(savedStateHandle)
                        }
                        SearchFilterState()
                    }
                }
                initialIdentity.isTransitional -> {
                    if (savedOwnerScope != null && savedFilter != SearchFilterState()) {
                        pendingRestoredDraft =
                            PendingRestoredDraft(
                                ownerScope = savedOwnerScope,
                                filterState = savedFilter,
                            )
                    } else if (hasSavedDraft) {
                        clearFilterState(savedStateHandle)
                    }
                    SearchFilterState()
                }
                else -> {
                    if (hasSavedDraft) {
                        clearFilterState(savedStateHandle)
                    }
                    SearchFilterState()
                }
            }

        _draftState = MutableStateFlow(TaggedDraftState(initialIdentity, initialFilter))

        fun projectFilterSnapshot(
            tagged: TaggedDraftState
        ): SessionScopedSnapshot<SearchFilterState> {
            val live = currentSessionIdentity()
            val projected =
                if (live.scopeKey != null && tagged.identity == live) {
                    tagged.filterState
                } else {
                    SearchFilterState()
                }
            return SessionScopedSnapshot(
                ownerKey = live.scopeKey,
                sessionGeneration = live.generation,
                value = projected,
            )
        }

        filterUiState =
            object : StateFlow<SessionScopedSnapshot<SearchFilterState>> {
                override val value: SessionScopedSnapshot<SearchFilterState>
                    get() = projectFilterSnapshot(_draftState.value)

                override val replayCache: List<SessionScopedSnapshot<SearchFilterState>>
                    get() = listOf(value)

                override suspend fun collect(
                    collector: FlowCollector<SessionScopedSnapshot<SearchFilterState>>
                ): Nothing {
                    var hasEmitted = false
                    var lastEmitted: SessionScopedSnapshot<SearchFilterState>? = null
                    _draftState.collect { tagged ->
                        val projected = projectFilterSnapshot(tagged)
                        if (!hasEmitted || projected != lastEmitted) {
                            hasEmitted = true
                            lastEmitted = projected
                            collector.emit(projected)
                        }
                    }
                }
            }

        filterState =
            object : StateFlow<SearchFilterState> {
                override val value: SearchFilterState
                    get() = projectFilterSnapshot(_draftState.value).value

                override val replayCache: List<SearchFilterState>
                    get() = listOf(value)

                override suspend fun collect(collector: FlowCollector<SearchFilterState>): Nothing {
                    var hasEmitted = false
                    var lastEmitted: SearchFilterState? = null
                    _draftState.collect { tagged ->
                        val projected = projectFilterSnapshot(tagged).value
                        if (!hasEmitted || projected != lastEmitted) {
                            hasEmitted = true
                            lastEmitted = projected
                            collector.emit(projected)
                        }
                    }
                }
            }

        // Eagerly watch session & generation so draft state, pending session writes, and
        // SavedStateHandle are scrubbed immediately on owner switch / logout / re-login even when
        // no UI collector is active.
        viewModelScope.launch {
            combine(userSessionManager.sessionState, userSessionManager.sessionGenerationFlow) {
                    session,
                    generation ->
                    sessionIdentityFor(session, generation)
                }
                .distinctUntilChanged()
                .collect { identity -> applySessionIdentity(identity) }
        }
    }

    val menuSyncState: StateFlow<MenuSyncState> =
        foodRepository.menuSyncState.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = foodRepository.menuSyncState.value,
        )

    val bestSellingCounts: StateFlow<Map<String, Long>> =
        foodRepository.bestSellingCountsState
            .map { state -> (state as? DataStreamState.Success)?.data.orEmpty() }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = emptyMap(),
            )

    private val historyStateHolder =
        userSessionManager.sessionScopedStateHolder(
            scope = viewModelScope,
            stopTimeoutMillis = STOP_TIMEOUT_MILLIS,
            resolveOwnerKey = ::historyScopeForSession,
            safeValueFor = { emptyList() },
            sourceForOwner = { scopeKey -> searchHistoryRepository.observeHistory(scopeKey) },
        )

    val historyUiState: StateFlow<SessionScopedSnapshot<List<String>>> = historyStateHolder.snapshot

    val searchHistory: StateFlow<List<String>> = historyStateHolder.state

    val categories: StateFlow<List<Category>> =
        foodRepository.categoriesState
            .map { state -> if (state is DataStreamState.Success) state.data else emptyList() }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = emptyList(),
            )

    private val favoriteStateHolder =
        userSessionManager.sessionScopedStateHolder(
            scope = viewModelScope,
            stopTimeoutMillis = STOP_TIMEOUT_MILLIS,
            resolveOwnerKey = ::historyScopeForSession,
            safeValueFor = { emptySet() },
            sourceForOwner = { scopeKey ->
                val uid = uidFromHistoryScope(scopeKey)
                if (uid == null) {
                    flowOf(emptySet())
                } else {
                    favoriteRepository.observeFavoriteIds(uid)
                }
            },
        )

    val favoriteUiState: StateFlow<SessionScopedSnapshot<Set<String>>> =
        favoriteStateHolder.snapshot

    val favoriteFoodIds: StateFlow<Set<String>> = favoriteStateHolder.state

    val resultsState: StateFlow<SearchResultsUiState> =
        userSessionManager.sessionScopedStateIn(
            scope = viewModelScope,
            stopTimeoutMillis = STOP_TIMEOUT_MILLIS,
            resolveOwnerKey = ::historyScopeForSession,
            safeValueFor = { SearchResultsUiState.Loading },
            sourceForOwner = { _ ->
                combine(
                    foodRepository.categoriesState,
                    foodRepository.foodsState,
                    foodRepository.bestSellingCountsState,
                    filterState,
                ) { categoriesStream, foodsStream, bestSellingCounts, filter ->
                    computeSearchResults(
                        categoriesStream = categoriesStream,
                        foodsStream = foodsStream,
                        bestSellingCounts = bestSellingCounts,
                        filter = filter,
                    )
                }
            },
        )

    fun onQueryChange(rawQuery: String, expectedSession: SearchSessionToken) {
        val bounded = rawQuery.take(MenuSearchEngine.MAX_HISTORY_QUERY_LENGTH)
        updateFilterState(expectedSession) { it.copy(query = bounded) }
    }

    fun submitSearch(rawQuery: String? = null, expectedSession: SearchSessionToken) {
        val identity = verifyActionSession(expectedSession) ?: return
        val candidateQuery = rawQuery ?: filterState.value.query
        val sanitized = MenuSearchEngine.sanitizeForHistory(candidateQuery)
        if (sanitized != filterState.value.query) {
            updateFilterState(expectedSession) { it.copy(query = sanitized) }
        }
        if (sanitized.isEmpty()) return
        launchSessionHistoryWrite(identity.toToken()) { scopeKey ->
            searchHistoryRepository.recordQuery(scopeKey, sanitized)
        }
    }

    fun selectHistoryItem(query: String, expectedSession: SearchSessionToken) {
        val identity = verifyActionSession(expectedSession) ?: return
        val sanitized = MenuSearchEngine.sanitizeForHistory(query)
        val normalized = MenuSearchEngine.normalizeQuery(sanitized)
        if (sanitized.isEmpty() || normalized.isEmpty()) return
        if (sanitized !in searchHistory.value) return
        updateFilterState(expectedSession) { it.copy(query = sanitized) }
        launchSessionHistoryWrite(identity.toToken()) { scopeKey ->
            searchHistoryRepository.recordQuery(scopeKey, sanitized)
        }
    }

    fun removeHistoryItem(query: String, expectedSession: SearchSessionToken) {
        val identity = verifyActionSession(expectedSession) ?: return
        if (query !in searchHistory.value) return
        launchSessionHistoryWrite(identity.toToken()) { scopeKey ->
            searchHistoryRepository.removeQuery(scopeKey, query)
        }
    }

    fun clearHistory(expectedSession: SearchSessionToken) {
        val identity = verifyActionSession(expectedSession) ?: return
        if (searchHistory.value.isEmpty()) return
        launchSessionHistoryWrite(identity.toToken()) { scopeKey ->
            searchHistoryRepository.clearHistory(scopeKey)
        }
    }

    fun selectCategory(categoryId: String?, expectedSession: SearchSessionToken) {
        val cleanId = categoryId?.trim()?.takeIf { it.isNotEmpty() }
        updateFilterState(expectedSession) { current ->
            val next = if (current.categoryId == cleanId) null else cleanId
            current.copy(categoryId = next)
        }
    }

    fun selectPriceRange(priceRange: PriceRangeFilter, expectedSession: SearchSessionToken) {
        updateFilterState(expectedSession) { it.copy(priceRange = priceRange) }
    }

    fun selectAvailability(
        availability: FoodAvailabilityFilter,
        expectedSession: SearchSessionToken,
    ) {
        updateFilterState(expectedSession) { it.copy(availability = availability) }
    }

    fun selectSortOption(sortOption: FoodSortOption, expectedSession: SearchSessionToken) {
        updateFilterState(expectedSession) { it.copy(sortOption = sortOption) }
    }

    fun resetFilters(expectedSession: SearchSessionToken) {
        updateFilterState(expectedSession) { SearchFilterState() }
    }

    fun retryMenu() {
        foodRepository.retryMenuSync()
    }

    fun toggleFavorite(foodId: String, expectedSession: SearchSessionToken) {
        val cleanFoodId = foodId.trim()
        if (cleanFoodId.isEmpty()) return
        val identity = verifyActionSession(expectedSession) ?: return
        val session = userSessionManager.sessionState.value
        if (session is UserSessionState.Guest) {
            _events.trySend(SearchEvent.RequireLoginForFavorite)
            return
        }
        val customer = session as? UserSessionState.Customer ?: return
        val expectedUid = customer.user.uid
        val expectedScope = SearchHistoryRepository.accountScopeKey(expectedUid)
        val expectedGen = identity.generation
        if (identity.scopeKey != expectedScope) return
        val currentlyFavorite = cleanFoodId in favoriteFoodIds.value

        val jobForSession =
            synchronized(sessionLock) {
                val liveIdentity = syncDraftWithCurrentSessionLocked()
                if (
                    liveIdentity.scopeKey != expectedScope || liveIdentity.generation != expectedGen
                ) {
                    return
                }
                if (cleanFoodId in _busyFavoriteFoodIds.value) return
                _busyFavoriteFoodIds.update { it + cleanFoodId }
                sessionWriteJob
            }
        viewModelScope.launch(jobForSession) {
            try {
                if (!isIdentityStillActive(expectedScope, expectedGen)) return@launch
                val result =
                    toggleFavoriteUseCase(
                        foodId = cleanFoodId,
                        targetFavorite = !currentlyFavorite,
                        expectedUid = expectedUid,
                        expectedSessionGeneration = expectedGen,
                    )
                if (!isIdentityStillActive(expectedScope, expectedGen)) return@launch
                when (result) {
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
                if (isIdentityStillActive(expectedScope, expectedGen)) {
                    _busyFavoriteFoodIds.update { it - cleanFoodId }
                }
            }
        }
    }

    private fun currentSessionIdentity(): SearchSessionIdentity =
        sessionIdentityFor(
            session = userSessionManager.sessionState.value,
            generation = userSessionManager.currentSessionGeneration,
        )

    private fun isIdentityStillActive(scopeKey: String, expectedGeneration: Long): Boolean {
        val live = currentSessionIdentity()
        return live.scopeKey == scopeKey && live.generation == expectedGeneration
    }

    private fun isSessionTokenActive(expectedSession: SearchSessionToken): Boolean {
        val scopeKey = expectedSession.ownerKey ?: return false
        return isIdentityStillActive(scopeKey, expectedSession.sessionGeneration)
    }

    private fun verifyActionSession(expectedSession: SearchSessionToken): SearchSessionIdentity? =
        synchronized(sessionLock) {
            val liveIdentity = syncDraftWithCurrentSessionLocked()
            val liveScope = liveIdentity.scopeKey ?: return null
            if (
                expectedSession.ownerKey == null ||
                    expectedSession.ownerKey != liveScope ||
                    expectedSession.sessionGeneration != liveIdentity.generation
            ) {
                return null
            }
            liveIdentity
        }

    private fun launchSessionHistoryWrite(
        expectedSession: SearchSessionToken,
        block: suspend (scopeKey: String) -> Unit,
    ) {
        val scopeKey = expectedSession.ownerKey ?: return
        val jobForSession =
            synchronized(sessionLock) {
                val liveIdentity = syncDraftWithCurrentSessionLocked()
                if (
                    liveIdentity.scopeKey != scopeKey ||
                        liveIdentity.generation != expectedSession.sessionGeneration
                ) {
                    return
                }
                sessionWriteJob
            }
        viewModelScope.launch(jobForSession) {
            if (!isSessionTokenActive(expectedSession)) return@launch
            historyWriteMutex.withLock {
                if (!isSessionTokenActive(expectedSession)) return@withLock
                block(scopeKey)
            }
        }
    }

    private fun syncDraftWithCurrentSessionLocked(): SearchSessionIdentity {
        val live = currentSessionIdentity()
        applySessionIdentityLocked(live)
        return live
    }

    private fun applySessionIdentity(identity: SearchSessionIdentity) {
        synchronized(sessionLock) { applySessionIdentityLocked(identity) }
    }

    private fun applySessionIdentityLocked(identity: SearchSessionIdentity) {
        if (identity == activeDraftIdentity) return
        activeDraftIdentity = identity
        sessionWriteJob.cancel()
        sessionWriteJob = SupervisorJob(viewModelScope.coroutineContext[Job])
        _busyFavoriteFoodIds.value = emptySet()
        while (_events.tryReceive().isSuccess) {
            // Drain stale events from the previous session.
        }
        val pending = pendingRestoredDraft
        if (pending != null) {
            when {
                identity.scopeKey != null -> {
                    pendingRestoredDraft = null
                    if (pending.ownerScope == identity.scopeKey) {
                        _draftState.value = TaggedDraftState(identity, pending.filterState)
                        persistFilterState(savedStateHandle, pending.filterState, identity.scopeKey)
                    } else {
                        _draftState.value = TaggedDraftState(identity, SearchFilterState())
                        clearFilterState(savedStateHandle)
                    }
                }
                identity.isTransitional -> {
                    _draftState.value = TaggedDraftState(identity, SearchFilterState())
                }
                else -> {
                    pendingRestoredDraft = null
                    _draftState.value = TaggedDraftState(identity, SearchFilterState())
                    clearFilterState(savedStateHandle)
                }
            }
            return
        }
        _draftState.value = TaggedDraftState(identity, SearchFilterState())
        clearFilterState(savedStateHandle)
    }

    private fun updateFilterState(
        expectedSession: SearchSessionToken,
        transform: (SearchFilterState) -> SearchFilterState,
    ) {
        synchronized(sessionLock) {
            val liveIdentity = verifyActionSession(expectedSession) ?: return
            val ownerScope = liveIdentity.scopeKey ?: return
            val updated = transform(filterState.value)
            _draftState.value = TaggedDraftState(liveIdentity, updated)
            persistFilterState(savedStateHandle, updated, ownerScope)
        }
    }

    companion object {
        private const val STOP_TIMEOUT_MILLIS = 5_000L
        private const val ACCOUNT_SCOPE_PREFIX = "user_"
        internal const val KEY_DRAFT_OWNER_SCOPE = "search_draft_owner_scope"
        internal const val KEY_QUERY = "search_query"
        internal const val KEY_CATEGORY_ID = "search_category_id"
        internal const val KEY_PRICE_RANGE = "search_price_range"
        internal const val KEY_AVAILABILITY = "search_availability"
        internal const val KEY_SORT_OPTION = "search_sort_option"

        private fun computeSearchResults(
            categoriesStream: DataStreamState<List<Category>>,
            foodsStream: DataStreamState<List<Food>>,
            bestSellingCounts: DataStreamState<Map<String, Long>>,
            filter: SearchFilterState,
        ): SearchResultsUiState =
            when {
                foodsStream is DataStreamState.Error || categoriesStream is DataStreamState.Error ->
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

        private fun sessionIdentityFor(
            session: UserSessionState,
            generation: Long,
        ): SearchSessionIdentity =
            SearchSessionIdentity(
                scopeKey = historyScopeForSession(session),
                generation = generation,
                isTransitional =
                    session is UserSessionState.Initializing ||
                        session is UserSessionState.VerifyingRole,
            )

        internal fun historyScopeForSession(session: UserSessionState): String? =
            when (session) {
                UserSessionState.Guest -> SearchHistoryRepository.GUEST_SCOPE_KEY
                is UserSessionState.Customer ->
                    SearchHistoryRepository.accountScopeKey(session.user.uid)
                else -> null
            }

        private fun uidFromHistoryScope(scopeKey: String): String? =
            if (scopeKey.startsWith(ACCOUNT_SCOPE_PREFIX)) {
                scopeKey.removePrefix(ACCOUNT_SCOPE_PREFIX).takeIf { it.isNotEmpty() }
            } else {
                null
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

        private fun persistFilterState(
            handle: SavedStateHandle,
            state: SearchFilterState,
            ownerScope: String,
        ) {
            handle[KEY_DRAFT_OWNER_SCOPE] = ownerScope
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

        private fun clearFilterState(handle: SavedStateHandle) {
            handle.remove<String>(KEY_DRAFT_OWNER_SCOPE)
            handle.remove<String>(KEY_QUERY)
            handle.remove<String>(KEY_CATEGORY_ID)
            handle.remove<String>(KEY_PRICE_RANGE)
            handle.remove<String>(KEY_AVAILABILITY)
            handle.remove<String>(KEY_SORT_OPTION)
        }
    }
}
