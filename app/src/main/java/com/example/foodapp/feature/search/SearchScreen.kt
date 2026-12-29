package com.example.foodapp.feature.search

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.foodapp.R
import com.example.foodapp.core.ui.VndFormatter
import com.example.foodapp.core.ui.components.EmptyStateView
import com.example.foodapp.core.ui.components.ErrorStateView
import com.example.foodapp.core.ui.components.FoodAppAnimatedSnackbarHost
import com.example.foodapp.core.ui.components.FoodAsyncImage
import com.example.foodapp.core.ui.components.LoadingStateView
import com.example.foodapp.core.ui.components.MenuSyncBanner
import com.example.foodapp.core.ui.components.pressScaleLayer
import com.example.foodapp.core.ui.components.rememberPressScaleState
import com.example.foodapp.core.ui.motion.FoodAppMotionConfig
import com.example.foodapp.core.ui.motion.FoodAppMotionDurations
import com.example.foodapp.core.ui.motion.FoodAppMotionEasings
import com.example.foodapp.core.ui.motion.FoodAppMotionSprings
import com.example.foodapp.core.ui.motion.LocalFoodAppMotion
import com.example.foodapp.core.ui.motion.LocalNavAnimatedVisibilityScope
import com.example.foodapp.core.ui.motion.LocalSharedTransitionScope
import com.example.foodapp.core.ui.motion.MotionSessionKey
import com.example.foodapp.core.ui.motion.MotionTransitionPlan
import com.example.foodapp.core.ui.motion.foodAppSharedFoodImage
import com.example.foodapp.core.ui.motion.resolveSessionTransitionPlan
import com.example.foodapp.domain.model.Category
import com.example.foodapp.domain.model.Food
import com.example.foodapp.domain.model.FoodAvailabilityFilter
import com.example.foodapp.domain.model.FoodSortOption
import com.example.foodapp.domain.model.MenuSyncState
import com.example.foodapp.domain.model.PriceRangeFilter
import com.example.foodapp.domain.model.SearchFilterState
import java.util.Locale

@Composable
fun SearchRoute(
    onBackClick: () -> Unit,
    onOpenDetail: (foodId: String) -> Unit,
    onRequireLoginForFavorite: () -> Unit,
    viewModel: SearchViewModel = hiltViewModel(),
) {
    val filterUiState by viewModel.filterUiState.collectAsStateWithLifecycle()
    val historyUiState by viewModel.historyUiState.collectAsStateWithLifecycle()
    val favoriteUiState by viewModel.favoriteUiState.collectAsStateWithLifecycle()
    val categories by viewModel.categories.collectAsStateWithLifecycle()
    val resultsState by viewModel.resultsState.collectAsStateWithLifecycle()
    val bestSellingCounts by viewModel.bestSellingCounts.collectAsStateWithLifecycle()
    val busyFavoriteFoodIds by viewModel.busyFavoriteFoodIds.collectAsStateWithLifecycle()
    val menuSyncState by viewModel.menuSyncState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current

    val filterToken =
        SearchSessionToken(
            ownerKey = filterUiState.ownerKey,
            sessionGeneration = filterUiState.sessionGeneration,
        )
    val historyToken =
        SearchSessionToken(
            ownerKey = historyUiState.ownerKey,
            sessionGeneration = historyUiState.sessionGeneration,
        )
    val favoriteToken =
        SearchSessionToken(
            ownerKey = favoriteUiState.ownerKey,
            sessionGeneration = favoriteUiState.sessionGeneration,
        )
    val historySessionKey = "${historyToken.ownerKey.orEmpty()}:${historyToken.sessionGeneration}"

    LaunchedEffect(viewModel, resources) {
        viewModel.events.collect { event ->
            when (event) {
                SearchEvent.RequireLoginForFavorite -> onRequireLoginForFavorite()
                is SearchEvent.Message -> {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(
                        message = resources.getString(event.messageResId),
                        duration = SnackbarDuration.Short,
                    )
                }
            }
        }
    }

    SearchScreen(
        filterState = filterUiState.value,
        searchHistory = historyUiState.value,
        historySessionKey = historySessionKey,
        categories = categories,
        resultsState = resultsState,
        bestSellingCounts = bestSellingCounts,
        favoriteFoodIds = favoriteUiState.value,
        busyFavoriteFoodIds = busyFavoriteFoodIds,
        menuSyncState = menuSyncState,
        snackbarHostState = snackbarHostState,
        onBackClick = onBackClick,
        onQueryChange = { query -> viewModel.onQueryChange(query, filterToken) },
        onSubmitSearch = { viewModel.submitSearch(expectedSession = filterToken) },
        onSelectHistory = { query -> viewModel.selectHistoryItem(query, historyToken) },
        onRemoveHistory = { query -> viewModel.removeHistoryItem(query, historyToken) },
        onClearHistory = { viewModel.clearHistory(historyToken) },
        onSelectCategory = { categoryId -> viewModel.selectCategory(categoryId, filterToken) },
        onSelectPriceRange = { range -> viewModel.selectPriceRange(range, filterToken) },
        onSelectAvailability = { avail -> viewModel.selectAvailability(avail, filterToken) },
        onSelectSortOption = { sort -> viewModel.selectSortOption(sort, filterToken) },
        onResetFilters = { viewModel.resetFilters(filterToken) },
        onRetryMenu = viewModel::retryMenu,
        onOpenDetail = onOpenDetail,
        onToggleFavorite = { foodId -> viewModel.toggleFavorite(foodId, favoriteToken) },
    )
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun SearchScreen(
    filterState: SearchFilterState,
    searchHistory: List<String>,
    categories: List<Category>,
    resultsState: SearchResultsUiState,
    bestSellingCounts: Map<String, Long> = emptyMap(),
    historySessionKey: String = "",
    favoriteFoodIds: Set<String> = emptySet(),
    busyFavoriteFoodIds: Set<String> = emptySet(),
    menuSyncState: MenuSyncState = MenuSyncState.Verified(0L),
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    onBackClick: () -> Unit,
    onQueryChange: (String) -> Unit,
    onSubmitSearch: () -> Unit,
    onSelectHistory: (String) -> Unit,
    onRemoveHistory: (String) -> Unit,
    onClearHistory: () -> Unit,
    onSelectCategory: (String?) -> Unit,
    onSelectPriceRange: (PriceRangeFilter) -> Unit,
    onSelectAvailability: (FoodAvailabilityFilter) -> Unit,
    onSelectSortOption: (FoodSortOption) -> Unit,
    onResetFilters: () -> Unit,
    onRetryMenu: () -> Unit,
    onOpenDetail: (String) -> Unit,
    onToggleFavorite: (String) -> Unit,
) {
    val focusManager = LocalFocusManager.current
    val motionConfig = LocalFoodAppMotion.current
    val sharedTransitionScope = LocalSharedTransitionScope.current
    val animatedVisibilityScope = LocalNavAnimatedVisibilityScope.current
    val greenColor = colorResource(R.color.green)
    val surfaceColor = colorResource(R.color.black3)

    // Strict session isolation (TC30): switching accounts or session generation performs an
    // immediate 0ms cut without keeping prior-session history or results alive for exit animations.
    val currentMotionSession =
        remember(historySessionKey) {
            val parts = historySessionKey.split(':', limit = 2)
            MotionSessionKey(
                ownerKey = parts.firstOrNull().orEmpty(),
                sessionGeneration = parts.getOrNull(1)?.toLongOrNull() ?: 0L,
            )
        }
    val previousSessionHolder = remember { arrayOf<MotionSessionKey?>(currentMotionSession) }
    val transitionPlan =
        resolveSessionTransitionPlan(
            previousSession = previousSessionHolder[0],
            currentSession = currentMotionSession,
            motionConfig = motionConfig,
        )
    SideEffect { previousSessionHolder[0] = currentMotionSession }

    val allowListAnimations = transitionPlan == MotionTransitionPlan.ANIMATE
    val itemFadeSpec =
        remember(motionConfig, allowListAnimations) {
            if (allowListAnimations) {
                motionConfig.tweenSpec<Float>(durationMillis = FoodAppMotionDurations.SELECTION_MS)
            } else {
                null
            }
        }
    val itemPlacementSpec =
        remember(motionConfig, allowListAnimations) {
            if (allowListAnimations) {
                motionConfig.springSpec<IntOffset>(FoodAppMotionSprings.Spatial)
            } else {
                null
            }
        }

    // Subtle search bar expansion on entry / focus without ever blocking input on frame 1.
    var searchBarExpanded by remember { mutableStateOf(!motionConfig.isMotionEnabled) }
    var isSearchFocused by remember { mutableStateOf(false) }
    LaunchedEffect(motionConfig.isMotionEnabled) { searchBarExpanded = true }

    val searchBarExpandScale =
        animateFloatAsState(
            targetValue =
                when {
                    !motionConfig.isMotionEnabled -> 1f
                    isSearchFocused -> 1f
                    searchBarExpanded -> 1f
                    else -> 0.94f
                },
            animationSpec =
                motionConfig.tweenSpec(
                    durationMillis = FoodAppMotionDurations.SELECTION_MS,
                    easing = FoodAppMotionEasings.EmphasizedDecelerate,
                ),
            label = "search_bar_expand_scale",
        )
    val searchContainerColor by
        animateColorAsState(
            targetValue = if (isSearchFocused) Color(0xFF383838) else surfaceColor,
            animationSpec =
                motionConfig.tweenSpec(durationMillis = FoodAppMotionDurations.SELECTION_MS),
            label = "search_bar_container_color",
        )

    Scaffold(
        containerColor = colorResource(R.color.black2),
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal),
        snackbarHost = {
            FoodAppAnimatedSnackbarHost(hostState = snackbarHostState, motionConfig = motionConfig)
        },
        topBar = {
            Row(
                modifier =
                    Modifier.fillMaxWidth()
                        .background(colorResource(R.color.black2))
                        .statusBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                IconButton(
                    onClick = onBackClick,
                    modifier = Modifier.testTag("search_back_button"),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.back),
                        contentDescription = stringResource(R.string.cd_back),
                        tint = Color.Unspecified,
                    )
                }
                OutlinedTextField(
                    value = filterState.query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    placeholder = {
                        Text(
                            text = stringResource(R.string.search_input_placeholder),
                            color = Color.White.copy(alpha = 0.6f),
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Filled.Search,
                            contentDescription = null,
                            tint =
                                if (isSearchFocused) greenColor else Color.White.copy(alpha = 0.75f),
                        )
                    },
                    trailingIcon = {
                        AnimatedVisibility(
                            visible = filterState.query.isNotEmpty(),
                            enter =
                                if (motionConfig.isMotionEnabled) {
                                    fadeIn(
                                        motionConfig.tweenSpec(
                                            FoodAppMotionDurations.PRESS_FEEDBACK_MS
                                        )
                                    ) +
                                        scaleIn(
                                            motionConfig.tweenSpec(
                                                FoodAppMotionDurations.PRESS_FEEDBACK_MS
                                            ),
                                            initialScale = 0.8f,
                                        )
                                } else {
                                    EnterTransition.None
                                },
                            exit =
                                if (motionConfig.isMotionEnabled) {
                                    fadeOut(
                                        motionConfig.tweenSpec(
                                            FoodAppMotionDurations.PRESS_FEEDBACK_MS
                                        )
                                    ) +
                                        scaleOut(
                                            motionConfig.tweenSpec(
                                                FoodAppMotionDurations.PRESS_FEEDBACK_MS
                                            ),
                                            targetScale = 0.8f,
                                        )
                                } else {
                                    ExitTransition.None
                                },
                        ) {
                            IconButton(
                                onClick = { onQueryChange("") },
                                modifier = Modifier.testTag("search_clear_query_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription =
                                        stringResource(R.string.search_clear_query_cd),
                                    tint = Color.White.copy(alpha = 0.8f),
                                )
                            }
                        }
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions =
                        KeyboardActions(
                            onSearch = {
                                focusManager.clearFocus()
                                onSubmitSearch()
                            }
                        ),
                    shape = RoundedCornerShape(24.dp),
                    colors =
                        OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = searchContainerColor,
                            unfocusedContainerColor = searchContainerColor,
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White,
                            focusedBorderColor = greenColor,
                            unfocusedBorderColor = Color.White.copy(alpha = 0.2f),
                            cursorColor = greenColor,
                        ),
                    modifier =
                        Modifier.weight(1f)
                            .graphicsLayer {
                                scaleX = searchBarExpandScale.value
                                transformOrigin = TransformOrigin(0f, 0.5f)
                            }
                            .onFocusChanged { isSearchFocused = it.isFocused }
                            .testTag("search_query_input"),
                )
            }
        },
    ) { innerPadding ->
        // Keyed by session identity so account switches discard the entire previous list subtree in
        // 0ms without playing exit animations on old-account history or search results.
        key(historySessionKey) {
            LazyColumn(
                modifier =
                    Modifier.fillMaxSize()
                        .padding(innerPadding)
                        .navigationBarsPadding()
                        .testTag("search_results_list"),
                contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (menuSyncState !is MenuSyncState.Verified) {
                    item(key = "sync_banner", contentType = "sync_banner") {
                        MenuSyncBanner(
                            menuSyncState = menuSyncState,
                            onRetry = onRetryMenu,
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }
                }

                if (searchHistory.isNotEmpty()) {
                    item(key = "history_section", contentType = "history_section") {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = stringResource(R.string.search_history_title),
                                    color = Color.White,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                                TextButton(
                                    onClick = onClearHistory,
                                    modifier = Modifier.testTag("search_clear_history_button"),
                                ) {
                                    Text(
                                        text = stringResource(R.string.search_history_clear_all),
                                        color = colorResource(R.color.orange),
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 16.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth().testTag("search_history_row"),
                            ) {
                                items(
                                    items = searchHistory,
                                    key = { "hist_${historySessionKey}_$it" },
                                    contentType = { "history_chip" },
                                ) { historyItem ->
                                    InputChip(
                                        selected = false,
                                        onClick = {
                                            focusManager.clearFocus()
                                            onSelectHistory(historyItem)
                                        },
                                        label = {
                                            Text(
                                                text = historyItem,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        },
                                        trailingIcon = {
                                            Box(
                                                contentAlignment = Alignment.Center,
                                                modifier =
                                                    Modifier.sizeIn(
                                                            minWidth = 36.dp,
                                                            minHeight = 36.dp,
                                                        )
                                                        .clip(CircleShape)
                                                        .testTag(
                                                            "search_history_remove_$historyItem"
                                                        )
                                                        .clickable(role = Role.Button) {
                                                            onRemoveHistory(historyItem)
                                                        },
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Filled.Close,
                                                    contentDescription =
                                                        stringResource(
                                                            R.string.search_history_remove_cd,
                                                            historyItem,
                                                        ),
                                                    modifier = Modifier.size(16.dp),
                                                )
                                            }
                                        },
                                        colors =
                                            InputChipDefaults.inputChipColors(
                                                containerColor = surfaceColor,
                                                labelColor = Color.White,
                                                trailingIconColor = Color.White.copy(alpha = 0.75f),
                                            ),
                                        modifier =
                                            Modifier.animateItem(
                                                    fadeInSpec = itemFadeSpec,
                                                    placementSpec = itemPlacementSpec,
                                                    fadeOutSpec = itemFadeSpec,
                                                )
                                                .testTag("search_history_chip_$historyItem"),
                                    )
                                }
                            }
                        }
                    }
                }

                if (categories.isNotEmpty()) {
                    item(key = "category_filters", contentType = "category_filters") {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            item(key = "cat_all", contentType = "filter_chip") {
                                SearchAnimatedFilterChip(
                                    label = stringResource(R.string.search_filter_category_all),
                                    isSelected = filterState.categoryId == null,
                                    selectedColor = greenColor,
                                    unselectedColor = surfaceColor,
                                    motionConfig = motionConfig,
                                    onClick = { onSelectCategory(null) },
                                    modifier = Modifier.testTag("search_cat_all"),
                                )
                            }
                            items(
                                items = categories,
                                key = { "cat_${it.id}" },
                                contentType = { "filter_chip" },
                            ) { cat ->
                                SearchAnimatedFilterChip(
                                    label = cat.name,
                                    isSelected = filterState.categoryId == cat.id,
                                    selectedColor = greenColor,
                                    unselectedColor = surfaceColor,
                                    motionConfig = motionConfig,
                                    onClick = { onSelectCategory(cat.id) },
                                    modifier = Modifier.testTag("search_cat_${cat.id}"),
                                )
                            }
                        }
                    }
                }

                item(key = "price_filters", contentType = "price_filters") {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        items(
                            items = PriceRangeFilter.entries,
                            key = { "price_${it.name}" },
                            contentType = { "filter_chip" },
                        ) { range ->
                            val labelRes =
                                when (range) {
                                    PriceRangeFilter.ALL -> R.string.search_filter_price_all
                                    PriceRangeFilter.UNDER_50K ->
                                        R.string.search_filter_price_under_50k
                                    PriceRangeFilter.FROM_50K_TO_100K ->
                                        R.string.search_filter_price_50k_100k
                                    PriceRangeFilter.OVER_100K ->
                                        R.string.search_filter_price_over_100k
                                }
                            SearchAnimatedFilterChip(
                                label = stringResource(labelRes),
                                isSelected = filterState.priceRange == range,
                                selectedColor = greenColor,
                                unselectedColor = surfaceColor,
                                motionConfig = motionConfig,
                                onClick = { onSelectPriceRange(range) },
                                modifier = Modifier.testTag("search_price_${range.name}"),
                            )
                        }
                    }
                }

                item(
                    key = "availability_and_sort_filters",
                    contentType = "availability_and_sort_filters",
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            items(
                                items = FoodAvailabilityFilter.entries,
                                key = { "avail_${it.name}" },
                                contentType = { "filter_chip" },
                            ) { avail ->
                                val labelRes =
                                    when (avail) {
                                        FoodAvailabilityFilter.ALL ->
                                            R.string.search_filter_avail_all
                                        FoodAvailabilityFilter.AVAILABLE_ONLY ->
                                            R.string.search_filter_avail_available
                                        FoodAvailabilityFilter.OUT_OF_STOCK_ONLY ->
                                            R.string.search_filter_avail_out_of_stock
                                    }
                                SearchAnimatedFilterChip(
                                    label = stringResource(labelRes),
                                    isSelected = filterState.availability == avail,
                                    selectedColor = greenColor,
                                    unselectedColor = surfaceColor,
                                    motionConfig = motionConfig,
                                    onClick = { onSelectAvailability(avail) },
                                    modifier = Modifier.testTag("search_avail_${avail.name}"),
                                )
                            }
                        }

                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            items(
                                items = FoodSortOption.entries,
                                key = { "sort_${it.name}" },
                                contentType = { "sort_chip" },
                            ) { sort ->
                                val labelRes =
                                    when (sort) {
                                        FoodSortOption.POPULAR -> R.string.search_sort_popular
                                        FoodSortOption.PRICE_ASC -> R.string.search_sort_price_asc
                                        FoodSortOption.PRICE_DESC -> R.string.search_sort_price_desc
                                    }
                                SearchAnimatedFilterChip(
                                    label = stringResource(labelRes),
                                    isSelected = filterState.sortOption == sort,
                                    selectedColor = greenColor,
                                    unselectedColor = surfaceColor,
                                    motionConfig = motionConfig,
                                    onClick = { onSelectSortOption(sort) },
                                    modifier = Modifier.testTag("search_sort_${sort.name}"),
                                )
                            }
                        }
                    }
                }

                if (filterState.hasActiveFilters || filterState.query.isNotBlank()) {
                    item(key = "reset_bar", contentType = "reset_bar") {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (resultsState is SearchResultsUiState.Success) {
                                Text(
                                    text =
                                        stringResource(
                                            R.string.search_results_count,
                                            resultsState.foods.size,
                                        ),
                                    color = Color.White.copy(alpha = 0.78f),
                                    fontSize = 13.sp,
                                )
                            } else {
                                Spacer(modifier = Modifier.width(1.dp))
                            }
                            TextButton(
                                onClick = {
                                    focusManager.clearFocus()
                                    onResetFilters()
                                },
                                modifier = Modifier.testTag("search_reset_filters_button"),
                            ) {
                                Text(
                                    text = stringResource(R.string.search_reset_filters),
                                    color = colorResource(R.color.orange),
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                } else if (resultsState is SearchResultsUiState.Success) {
                    item(key = "results_count_only", contentType = "results_count") {
                        Text(
                            text =
                                stringResource(
                                    R.string.search_results_count,
                                    resultsState.foods.size,
                                ),
                            color = Color.White.copy(alpha = 0.78f),
                            fontSize = 13.sp,
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }
                }

                when (resultsState) {
                    SearchResultsUiState.Loading -> {
                        item(key = "state_loading", contentType = "state_loading") {
                            LoadingStateView(
                                modifier =
                                    Modifier.fillMaxWidth().height(200.dp).testTag("search_loading")
                            )
                        }
                    }

                    is SearchResultsUiState.Error -> {
                        item(key = "state_error", contentType = "state_error") {
                            ErrorStateView(
                                message = stringResource(resultsState.messageResId),
                                onRetry = onRetryMenu,
                                modifier =
                                    Modifier.fillMaxWidth().height(220.dp).testTag("search_error"),
                            )
                        }
                    }

                    SearchResultsUiState.EmptyMenu -> {
                        item(key = "state_empty_menu", contentType = "state_empty") {
                            EmptyStateView(
                                message = stringResource(R.string.search_empty_menu),
                                modifier =
                                    Modifier.fillMaxWidth()
                                        .height(200.dp)
                                        .testTag("search_empty_menu"),
                            )
                        }
                    }

                    SearchResultsUiState.NoResults -> {
                        item(key = "state_no_results", contentType = "state_no_results") {
                            Column(
                                modifier =
                                    Modifier.fillMaxWidth()
                                        .padding(horizontal = 24.dp, vertical = 32.dp)
                                        .testTag("search_no_results"),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                EmptyStateView(message = stringResource(R.string.search_no_results))
                                Button(
                                    onClick = {
                                        focusManager.clearFocus()
                                        onResetFilters()
                                    },
                                    colors =
                                        ButtonDefaults.buttonColors(
                                            containerColor = greenColor,
                                            contentColor = Color.White,
                                        ),
                                    shape = RoundedCornerShape(24.dp),
                                ) {
                                    Text(text = stringResource(R.string.search_reset_filters))
                                }
                            }
                        }
                    }

                    is SearchResultsUiState.Success -> {
                        items(
                            items = resultsState.foods,
                            key = { "food_${it.id}" },
                            contentType = { "search_food_card" },
                        ) { food ->
                            SearchFoodResultCard(
                                food = food,
                                soldCount = bestSellingCounts[food.id] ?: 0L,
                                isFavorite = food.id in favoriteFoodIds,
                                isFavoriteBusy = food.id in busyFavoriteFoodIds,
                                motionConfig = motionConfig,
                                sharedTransitionScope = sharedTransitionScope,
                                animatedVisibilityScope = animatedVisibilityScope,
                                onClick = { onOpenDetail(food.id) },
                                onToggleFavorite = { onToggleFavorite(food.id) },
                                modifier =
                                    Modifier.animateItem(
                                            fadeInSpec = itemFadeSpec,
                                            placementSpec = itemPlacementSpec,
                                            fadeOutSpec = itemFadeSpec,
                                        )
                                        .padding(horizontal = 16.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchAnimatedFilterChip(
    label: String,
    isSelected: Boolean,
    selectedColor: Color,
    unselectedColor: Color,
    motionConfig: FoodAppMotionConfig,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val containerColor by
        animateColorAsState(
            targetValue = if (isSelected) selectedColor else unselectedColor,
            animationSpec =
                motionConfig.tweenSpec(durationMillis = FoodAppMotionDurations.SELECTION_MS),
            label = "search_chip_bg",
        )
    FilterChip(
        selected = isSelected,
        onClick = onClick,
        label = { Text(label) },
        colors =
            FilterChipDefaults.filterChipColors(
                containerColor = containerColor,
                labelColor = Color.White,
                selectedContainerColor = containerColor,
                selectedLabelColor = Color.White,
            ),
        modifier = modifier,
    )
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun SearchFoodResultCard(
    food: Food,
    soldCount: Long,
    isFavorite: Boolean,
    isFavoriteBusy: Boolean,
    motionConfig: FoodAppMotionConfig,
    sharedTransitionScope: SharedTransitionScope? = null,
    animatedVisibilityScope: AnimatedVisibilityScope? = null,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val favDesc =
        stringResource(if (isFavorite) R.string.cd_favorite_remove else R.string.cd_favorite_add)
    val cardInteraction = remember { MutableInteractionSource() }
    val cardPressScale =
        rememberPressScaleState(
            interactionSource = cardInteraction,
            motionConfig = motionConfig,
            pressedScale = 0.98f,
        )
    val favInteraction = remember { MutableInteractionSource() }
    val favPressScale =
        rememberPressScaleState(
            interactionSource = favInteraction,
            motionConfig = motionConfig,
            pressedScale = 0.86f,
        )
    val favActiveScale =
        animateFloatAsState(
            targetValue = if (isFavorite) 1.12f else 1f,
            animationSpec = motionConfig.springSpec(FoodAppMotionSprings.SubtleBounce),
            label = "search_fav_scale_${food.id}",
        )
    val favTint by
        animateColorAsState(
            targetValue = if (isFavorite) Color(0xFFFF5252) else Color.White,
            animationSpec =
                motionConfig.tweenSpec(durationMillis = FoodAppMotionDurations.SELECTION_MS),
            label = "search_fav_tint_${food.id}",
        )

    Surface(
        color = colorResource(R.color.black3),
        shape = RoundedCornerShape(14.dp),
        modifier =
            modifier
                .fillMaxWidth()
                .pressScaleLayer(cardPressScale)
                .testTag("search_food_card_${food.id}")
                .clickable(
                    interactionSource = cardInteraction,
                    indication = LocalIndication.current,
                    onClick = onClick,
                ),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            FoodAsyncImage(
                imagePath = food.imagePath,
                contentDescription = food.name,
                contentScale = ContentScale.Crop,
                modifier =
                    Modifier.size(84.dp)
                        .foodAppSharedFoodImage(
                            foodId = food.id,
                            imagePath = food.imagePath,
                            sharedTransitionScope = sharedTransitionScope,
                            animatedVisibilityScope = animatedVisibilityScope,
                            motionConfig = motionConfig,
                            deferUntilVisible = true,
                        )
                        .clip(RoundedCornerShape(10.dp)),
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = food.name,
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = VndFormatter.format(food.priceVnd),
                        color = colorResource(R.color.green),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    if (!food.isAvailable) {
                        Text(
                            text = stringResource(R.string.label_out_of_stock),
                            color = Color.Black,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier =
                                Modifier.background(
                                        colorResource(R.color.orange),
                                        RoundedCornerShape(50.dp),
                                    )
                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (food.rating != null) {
                        Text(
                            text = "★ ${String.format(Locale.US, "%.1f", food.rating)}",
                            color = colorResource(R.color.orange),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Text(
                        text =
                            stringResource(
                                R.string.label_minutes_format,
                                food.preparationTimeMinutes,
                            ),
                        color = Color.White.copy(alpha = 0.7f),
                        fontSize = 12.sp,
                    )
                    if (soldCount > 0L) {
                        Text(
                            text = stringResource(R.string.food_sold_count_badge, soldCount),
                            color = colorResource(R.color.green),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.testTag("search_food_sold_${food.id}"),
                        )
                    }
                }
            }

            Box(
                contentAlignment = Alignment.Center,
                modifier =
                    Modifier.size(48.dp)
                        .pressScaleLayer(favPressScale)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.08f))
                        .semantics(mergeDescendants = true) { contentDescription = favDesc }
                        .testTag("search_favorite_btn_${food.id}")
                        .clickable(
                            interactionSource = favInteraction,
                            indication = null,
                            enabled = !isFavoriteBusy,
                            role = Role.Button,
                            onClick = onToggleFavorite,
                        ),
            ) {
                Icon(
                    imageVector =
                        if (isFavorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                    contentDescription = null,
                    tint = favTint,
                    modifier =
                        Modifier.size(22.dp).graphicsLayer {
                            val s = favActiveScale.value
                            scaleX = s
                            scaleY = s
                            alpha = if (isFavoriteBusy) 0.6f else 1f
                        },
                )
            }
        }
    }
}
