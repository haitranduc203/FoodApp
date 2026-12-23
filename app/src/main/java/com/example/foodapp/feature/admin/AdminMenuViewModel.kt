package com.example.foodapp.feature.admin

import androidx.annotation.StringRes
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.foodapp.R
import com.example.foodapp.domain.model.AdminCategoryDraft
import com.example.foodapp.domain.model.AdminFoodDraft
import com.example.foodapp.domain.model.AdminFoodStatusFilter
import com.example.foodapp.domain.model.AdminWriteResult
import com.example.foodapp.domain.model.Category
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.Food
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.model.VietnameseTextNormalizer
import com.example.foodapp.domain.repository.FoodRepository
import com.example.foodapp.domain.session.UserSessionManager
import com.example.foodapp.domain.usecase.SaveCategoryUseCase
import com.example.foodapp.domain.usecase.SaveFoodUseCase
import com.example.foodapp.domain.usecase.UpdateFoodFlagsUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class AdminMenuTab {
    FOODS,
    CATEGORIES,
}

data class AdminMenuEditorState(
    val categoryDraft: AdminCategoryDraft? = null,
    val foodDraft: AdminFoodDraft? = null,
    val pendingHideFood: Food? = null,
    val formErrorResId: Int? = null,
    val isSubmitting: Boolean = false,
    val busyFoodIds: Set<String> = emptySet(),
)

sealed interface AdminMenuUiState {
    data object Loading : AdminMenuUiState

    data object Unauthorized : AdminMenuUiState

    data class Error(@param:StringRes val messageResId: Int) : AdminMenuUiState

    data class Content(
        val adminUid: String,
        val sessionGeneration: Long,
        val selectedTab: AdminMenuTab,
        val searchQuery: String,
        val selectedCategoryId: String?,
        val statusFilter: AdminFoodStatusFilter,
        val categories: List<Category>,
        val allFoods: List<Food>,
        val filteredFoods: List<Food>,
        val foodCountByCategory: Map<String, Int>,
        val isOnline: Boolean,
        val editorState: AdminMenuEditorState,
    ) : AdminMenuUiState
}

@HiltViewModel
class AdminMenuViewModel
@Inject
constructor(
    private val savedStateHandle: SavedStateHandle,
    private val foodRepository: FoodRepository,
    private val userSessionManager: UserSessionManager,
    private val saveCategoryUseCase: SaveCategoryUseCase,
    private val saveFoodUseCase: SaveFoodUseCase,
    private val updateFoodFlagsUseCase: UpdateFoodFlagsUseCase,
) : ViewModel() {

    private val _selectedTab =
        MutableStateFlow(
            savedStateHandle.get<String>(KEY_TAB)?.let {
                runCatching { AdminMenuTab.valueOf(it) }.getOrNull()
            } ?: AdminMenuTab.FOODS
        )
    private val _searchQuery = MutableStateFlow(savedStateHandle.get<String>(KEY_QUERY).orEmpty())
    private val _selectedCategoryId =
        MutableStateFlow(savedStateHandle.get<String>(KEY_CATEGORY_ID))
    private val _statusFilter =
        MutableStateFlow(
            savedStateHandle.get<String>(KEY_STATUS_FILTER)?.let {
                runCatching { AdminFoodStatusFilter.valueOf(it) }.getOrNull()
            } ?: AdminFoodStatusFilter.ALL
        )
    private val _editorState = MutableStateFlow(AdminMenuEditorState())
    val editorState: StateFlow<AdminMenuEditorState> = _editorState.asStateFlow()

    private val _messages = MutableSharedFlow<Int>(extraBufferCapacity = 8)
    val messages: SharedFlow<Int> = _messages.asSharedFlow()

    private var boundAdminUid: String? = null
    private var boundSessionGeneration: Long = -1L

    init {
        // Strictly clear all drafts/dialogs whenever session changes, logs out, or loses ADMIN,
        // even if the UI temporarily stops collecting (e.g. backgrounded).
        viewModelScope.launch {
            combine(userSessionManager.sessionState, userSessionManager.sessionGenerationFlow) {
                    session,
                    gen ->
                    session to gen
                }
                .collect { (session, gen) ->
                    val adminUid = (session as? UserSessionState.Admin)?.user?.uid
                    if (
                        adminUid == null ||
                            (boundAdminUid != null &&
                                (boundAdminUid != adminUid || boundSessionGeneration != gen))
                    ) {
                        clearAllDrafts()
                    }
                    boundAdminUid = adminUid
                    boundSessionGeneration = if (adminUid != null) gen else -1L
                }
        }
    }

    private data class FilterInputs(
        val tab: AdminMenuTab,
        val query: String,
        val categoryId: String?,
        val statusFilter: AdminFoodStatusFilter,
    )

    private val filterInputs =
        combine(_selectedTab, _searchQuery, _selectedCategoryId, _statusFilter) {
            tab,
            query,
            categoryId,
            statusFilter ->
            FilterInputs(tab, query, categoryId, statusFilter)
        }

    private val sessionInputs =
        combine(
            userSessionManager.sessionState,
            userSessionManager.sessionGenerationFlow,
            foodRepository.isRtdbConnected,
        ) { session, gen, isOnline ->
            Triple(session, gen, isOnline)
        }

    val uiState: StateFlow<AdminMenuUiState> =
        combine(
                sessionInputs,
                foodRepository.categoriesState,
                foodRepository.foodsState,
                filterInputs,
                _editorState,
            ) { (session, gen, isOnline), categoriesState, foodsState, filters, editor ->
                val adminSession = session as? UserSessionState.Admin
                if (adminSession == null) {
                    return@combine AdminMenuUiState.Unauthorized
                }
                if (
                    categoriesState is DataStreamState.Error || foodsState is DataStreamState.Error
                ) {
                    return@combine AdminMenuUiState.Error(R.string.error_load_foods)
                }
                if (
                    categoriesState !is DataStreamState.Success ||
                        foodsState !is DataStreamState.Success
                ) {
                    return@combine AdminMenuUiState.Loading
                }

                val categories = categoriesState.data
                val allFoods = foodsState.data
                val normalizedQuery = VietnameseTextNormalizer.normalizeForSearch(filters.query)
                val filteredFoods =
                    allFoods.filter { food ->
                        val matchesCategory =
                            filters.categoryId == null || food.categoryId == filters.categoryId
                        val matchesStatus =
                            when (filters.statusFilter) {
                                AdminFoodStatusFilter.ALL -> true
                                AdminFoodStatusFilter.ACTIVE_AVAILABLE ->
                                    food.isActive && food.isAvailable
                                AdminFoodStatusFilter.OUT_OF_STOCK ->
                                    food.isActive && !food.isAvailable
                                AdminFoodStatusFilter.HIDDEN -> !food.isActive
                                AdminFoodStatusFilter.FEATURED -> food.isFeatured
                            }
                        val matchesQuery =
                            normalizedQuery.isEmpty() ||
                                VietnameseTextNormalizer.normalizeForSearch(food.name)
                                    .contains(normalizedQuery) ||
                                food.id.lowercase().contains(normalizedQuery)
                        matchesCategory && matchesStatus && matchesQuery
                    }

                val countByCategory = allFoods.groupingBy { it.categoryId }.eachCount()

                AdminMenuUiState.Content(
                    adminUid = adminSession.user.uid,
                    sessionGeneration = gen,
                    selectedTab = filters.tab,
                    searchQuery = filters.query,
                    selectedCategoryId = filters.categoryId,
                    statusFilter = filters.statusFilter,
                    categories = categories,
                    allFoods = allFoods,
                    filteredFoods = filteredFoods,
                    foodCountByCategory = countByCategory,
                    isOnline = isOnline,
                    editorState = editor,
                )
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000L),
                initialValue = AdminMenuUiState.Loading,
            )

    fun selectTab(tab: AdminMenuTab) {
        _selectedTab.value = tab
        savedStateHandle[KEY_TAB] = tab.name
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
        savedStateHandle[KEY_QUERY] = query
    }

    fun selectCategoryFilter(categoryId: String?) {
        _selectedCategoryId.value = categoryId
        savedStateHandle[KEY_CATEGORY_ID] = categoryId
    }

    fun selectStatusFilter(filter: AdminFoodStatusFilter) {
        _statusFilter.value = filter
        savedStateHandle[KEY_STATUS_FILTER] = filter.name
    }

    fun retryLoad() {
        foodRepository.retryMenuSync()
    }

    fun openAddCategory() {
        if (currentVerifiedAdmin() == null) return
        _editorState.update {
            it.copy(
                categoryDraft = AdminCategoryDraft(),
                foodDraft = null,
                pendingHideFood = null,
                formErrorResId = null,
            )
        }
    }

    fun openEditCategory(category: Category) {
        if (currentVerifiedAdmin() == null) return
        _editorState.update {
            it.copy(
                categoryDraft =
                    AdminCategoryDraft(
                        id = category.id,
                        name = category.name,
                        imagePath = category.imagePath,
                    ),
                foodDraft = null,
                pendingHideFood = null,
                formErrorResId = null,
            )
        }
    }

    fun updateCategoryDraft(transform: (AdminCategoryDraft) -> AdminCategoryDraft) {
        _editorState.update { state ->
            val current = state.categoryDraft ?: return@update state
            state.copy(categoryDraft = transform(current), formErrorResId = null)
        }
    }

    fun dismissCategoryEditor() {
        _editorState.update { it.copy(categoryDraft = null, formErrorResId = null) }
    }

    fun submitCategory() {
        val state = _editorState.value
        val draft = state.categoryDraft ?: return
        if (state.isSubmitting) return
        val (uid, gen) =
            currentVerifiedAdmin()
                ?: run {
                    clearAllDrafts()
                    _messages.tryEmit(R.string.admin_write_error_unauthorized)
                    return
                }
        _editorState.update { it.copy(isSubmitting = true, formErrorResId = null) }
        viewModelScope.launch {
            val result =
                saveCategoryUseCase(
                    draft = draft,
                    expectedActorUid = uid,
                    expectedSessionGeneration = gen,
                )
            handleEditorWriteResult(
                result = result,
                expectedUid = uid,
                expectedGen = gen,
                successMsgResId =
                    if (draft.id.isNullOrBlank()) R.string.admin_menu_category_created
                    else R.string.admin_menu_category_updated,
                closeOnSuccess = { it.copy(categoryDraft = null, formErrorResId = null) },
            )
        }
    }

    fun openAddFood(defaultCategoryId: String? = null) {
        if (currentVerifiedAdmin() == null) return
        val fallbackCategoryId =
            defaultCategoryId
                ?: _selectedCategoryId.value
                ?: (foodRepository.categoriesState.value as? DataStreamState.Success)
                    ?.data
                    ?.firstOrNull()
                    ?.id
                ?: ""
        _editorState.update {
            it.copy(
                foodDraft = AdminFoodDraft(categoryId = fallbackCategoryId),
                categoryDraft = null,
                pendingHideFood = null,
                formErrorResId = null,
            )
        }
    }

    fun openEditFood(food: Food) {
        if (currentVerifiedAdmin() == null) return
        _editorState.update {
            it.copy(
                foodDraft =
                    AdminFoodDraft(
                        id = food.id,
                        categoryId = food.categoryId,
                        name = food.name,
                        description = food.description,
                        priceVndText = food.priceVnd.toString(),
                        imagePath = food.imagePath,
                        preparationTimeMinutesText = food.preparationTimeMinutes.toString(),
                        caloriesText = food.calories?.toString().orEmpty(),
                        ratingText = food.rating?.toString().orEmpty(),
                        isActive = food.isActive,
                        isAvailable = food.isAvailable,
                        isFeatured = food.isFeatured,
                        existingCreatedAt = food.createdAt,
                    ),
                categoryDraft = null,
                pendingHideFood = null,
                formErrorResId = null,
            )
        }
    }

    fun updateFoodDraft(transform: (AdminFoodDraft) -> AdminFoodDraft) {
        _editorState.update { state ->
            val current = state.foodDraft ?: return@update state
            state.copy(foodDraft = transform(current), formErrorResId = null)
        }
    }

    fun dismissFoodEditor() {
        _editorState.update { it.copy(foodDraft = null, formErrorResId = null) }
    }

    fun submitFood() {
        val state = _editorState.value
        val draft = state.foodDraft ?: return
        if (state.isSubmitting) return
        val (uid, gen) =
            currentVerifiedAdmin()
                ?: run {
                    clearAllDrafts()
                    _messages.tryEmit(R.string.admin_write_error_unauthorized)
                    return
                }
        _editorState.update { it.copy(isSubmitting = true, formErrorResId = null) }
        viewModelScope.launch {
            val result =
                saveFoodUseCase(
                    draft = draft,
                    expectedActorUid = uid,
                    expectedSessionGeneration = gen,
                )
            handleEditorWriteResult(
                result = result,
                expectedUid = uid,
                expectedGen = gen,
                successMsgResId =
                    if (draft.id.isNullOrBlank()) R.string.admin_menu_food_created
                    else R.string.admin_menu_food_updated,
                closeOnSuccess = { it.copy(foodDraft = null, formErrorResId = null) },
            )
        }
    }

    fun requestToggleActive(food: Food) {
        if (currentVerifiedAdmin() == null) return
        if (food.isActive) {
            // Confirm before hiding food from customer menu
            _editorState.update { it.copy(pendingHideFood = food) }
        } else {
            toggleFoodFlag(food = food, isActive = true)
        }
    }

    fun dismissHideFoodDialog() {
        _editorState.update { it.copy(pendingHideFood = null) }
    }

    fun confirmHideFood() {
        val food = _editorState.value.pendingHideFood ?: return
        _editorState.update { it.copy(pendingHideFood = null) }
        toggleFoodFlag(food = food, isActive = false)
    }

    fun toggleFoodAvailable(food: Food) {
        toggleFoodFlag(food = food, isAvailable = !food.isAvailable)
    }

    fun toggleFoodFeatured(food: Food) {
        if (!food.isActive && !food.isFeatured) {
            _messages.tryEmit(R.string.admin_menu_err_featured_requires_active)
            return
        }
        toggleFoodFlag(food = food, isFeatured = !food.isFeatured)
    }

    private fun toggleFoodFlag(
        food: Food,
        isActive: Boolean? = null,
        isAvailable: Boolean? = null,
        isFeatured: Boolean? = null,
    ) {
        if (food.id in _editorState.value.busyFoodIds) return
        val (uid, gen) =
            currentVerifiedAdmin()
                ?: run {
                    clearAllDrafts()
                    _messages.tryEmit(R.string.admin_write_error_unauthorized)
                    return
                }
        _editorState.update { it.copy(busyFoodIds = it.busyFoodIds + food.id) }
        viewModelScope.launch {
            val result =
                updateFoodFlagsUseCase(
                    foodId = food.id,
                    isActive = isActive,
                    isAvailable = isAvailable,
                    isFeatured = isFeatured,
                    expectedActorUid = uid,
                    expectedSessionGeneration = gen,
                )
            _editorState.update { it.copy(busyFoodIds = it.busyFoodIds - food.id) }
            if (!isSameAdminSession(uid, gen)) return@launch
            when (result) {
                is AdminWriteResult.Success -> _messages.tryEmit(R.string.admin_menu_status_updated)
                is AdminWriteResult.ValidationError -> _messages.tryEmit(result.messageResId)
                is AdminWriteResult.Conflict -> _messages.tryEmit(result.messageResId)
                AdminWriteResult.Unauthorized -> {
                    clearAllDrafts()
                    _messages.tryEmit(R.string.admin_write_error_unauthorized)
                }
                AdminWriteResult.NetworkError ->
                    _messages.tryEmit(R.string.admin_write_error_network)
                is AdminWriteResult.StorageError ->
                    _messages.tryEmit(R.string.admin_write_error_generic)
            }
        }
    }

    private fun <T> handleEditorWriteResult(
        result: AdminWriteResult<T>,
        expectedUid: String,
        expectedGen: Long,
        @StringRes successMsgResId: Int,
        closeOnSuccess: (AdminMenuEditorState) -> AdminMenuEditorState,
    ) {
        if (!isSameAdminSession(expectedUid, expectedGen)) {
            clearAllDrafts()
            return
        }
        when (result) {
            is AdminWriteResult.Success -> {
                _editorState.update { closeOnSuccess(it.copy(isSubmitting = false)) }
                _messages.tryEmit(successMsgResId)
            }
            is AdminWriteResult.ValidationError -> {
                _editorState.update {
                    it.copy(isSubmitting = false, formErrorResId = result.messageResId)
                }
            }
            is AdminWriteResult.Conflict -> {
                _editorState.update {
                    it.copy(isSubmitting = false, formErrorResId = result.messageResId)
                }
            }
            AdminWriteResult.Unauthorized -> {
                clearAllDrafts()
                _messages.tryEmit(R.string.admin_write_error_unauthorized)
            }
            AdminWriteResult.NetworkError -> {
                _editorState.update {
                    it.copy(
                        isSubmitting = false,
                        formErrorResId = R.string.admin_write_error_network,
                    )
                }
            }
            is AdminWriteResult.StorageError -> {
                _editorState.update {
                    it.copy(
                        isSubmitting = false,
                        formErrorResId = R.string.admin_write_error_generic,
                    )
                }
            }
        }
    }

    private fun currentVerifiedAdmin(): Pair<String, Long>? {
        val admin = userSessionManager.sessionState.value as? UserSessionState.Admin ?: return null
        return admin.user.uid to userSessionManager.currentSessionGeneration
    }

    private fun isSameAdminSession(expectedUid: String, expectedGen: Long): Boolean {
        val admin = userSessionManager.sessionState.value as? UserSessionState.Admin ?: return false
        return admin.user.uid == expectedUid &&
            userSessionManager.currentSessionGeneration == expectedGen
    }

    private fun clearAllDrafts() {
        _editorState.value = AdminMenuEditorState()
    }

    companion object {
        private const val KEY_TAB = "admin_menu_tab"
        private const val KEY_QUERY = "admin_menu_query"
        private const val KEY_CATEGORY_ID = "admin_menu_category_id"
        private const val KEY_STATUS_FILTER = "admin_menu_status_filter"
    }
}
