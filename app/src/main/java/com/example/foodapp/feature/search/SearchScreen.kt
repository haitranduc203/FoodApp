package com.example.foodapp.feature.search

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.foodapp.R
import com.example.foodapp.core.ui.VndFormatter
import com.example.foodapp.core.ui.components.EmptyStateView
import com.example.foodapp.core.ui.components.ErrorStateView
import com.example.foodapp.core.ui.components.FoodAsyncImage
import com.example.foodapp.core.ui.components.LoadingStateView
import com.example.foodapp.core.ui.components.MenuSyncBanner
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
    val chipColors =
        FilterChipDefaults.filterChipColors(
            containerColor = colorResource(R.color.black3),
            labelColor = Color.White,
            selectedContainerColor = colorResource(R.color.green),
            selectedLabelColor = Color.White,
        )

    Scaffold(
        containerColor = colorResource(R.color.black2),
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal),
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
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
                            tint = Color.White.copy(alpha = 0.75f),
                        )
                    },
                    trailingIcon = {
                        if (filterState.query.isNotEmpty()) {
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
                            focusedContainerColor = colorResource(R.color.black3),
                            unfocusedContainerColor = colorResource(R.color.black3),
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White,
                            focusedBorderColor = colorResource(R.color.green),
                            unfocusedBorderColor = Color.White.copy(alpha = 0.2f),
                            cursorColor = colorResource(R.color.green),
                        ),
                    modifier = Modifier.weight(1f).testTag("search_query_input"),
                )
            }
        },
    ) { innerPadding ->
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
                item(key = "sync_banner") {
                    MenuSyncBanner(
                        menuSyncState = menuSyncState,
                        onRetry = onRetryMenu,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
            }

            if (searchHistory.isNotEmpty()) {
                item(key = "history_section") {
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
                                        Icon(
                                            imageVector = Icons.Filled.Close,
                                            contentDescription =
                                                stringResource(
                                                    R.string.search_history_remove_cd,
                                                    historyItem,
                                                ),
                                            modifier =
                                                Modifier.size(16.dp)
                                                    .testTag("search_history_remove_$historyItem")
                                                    .clickable { onRemoveHistory(historyItem) },
                                        )
                                    },
                                    colors =
                                        InputChipDefaults.inputChipColors(
                                            containerColor = colorResource(R.color.black3),
                                            labelColor = Color.White,
                                            trailingIconColor = Color.White.copy(alpha = 0.75f),
                                        ),
                                    modifier = Modifier.testTag("search_history_chip_$historyItem"),
                                )
                            }
                        }
                    }
                }
            }

            if (categories.isNotEmpty()) {
                item(key = "category_filters") {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        item(key = "cat_all") {
                            FilterChip(
                                selected = filterState.categoryId == null,
                                onClick = { onSelectCategory(null) },
                                label = {
                                    Text(stringResource(R.string.search_filter_category_all))
                                },
                                colors = chipColors,
                                modifier = Modifier.testTag("search_cat_all"),
                            )
                        }
                        items(items = categories, key = { "cat_${it.id}" }) { cat ->
                            FilterChip(
                                selected = filterState.categoryId == cat.id,
                                onClick = { onSelectCategory(cat.id) },
                                label = { Text(cat.name) },
                                colors = chipColors,
                                modifier = Modifier.testTag("search_cat_${cat.id}"),
                            )
                        }
                    }
                }
            }

            item(key = "price_filters") {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    items(PriceRangeFilter.entries, key = { "price_${it.name}" }) { range ->
                        val labelRes =
                            when (range) {
                                PriceRangeFilter.ALL -> R.string.search_filter_price_all
                                PriceRangeFilter.UNDER_50K -> R.string.search_filter_price_under_50k
                                PriceRangeFilter.FROM_50K_TO_100K ->
                                    R.string.search_filter_price_50k_100k
                                PriceRangeFilter.OVER_100K -> R.string.search_filter_price_over_100k
                            }
                        FilterChip(
                            selected = filterState.priceRange == range,
                            onClick = { onSelectPriceRange(range) },
                            label = { Text(stringResource(labelRes)) },
                            colors = chipColors,
                            modifier = Modifier.testTag("search_price_${range.name}"),
                        )
                    }
                }
            }

            item(key = "availability_and_sort_filters") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        items(FoodAvailabilityFilter.entries, key = { "avail_${it.name}" }) { avail
                            ->
                            val labelRes =
                                when (avail) {
                                    FoodAvailabilityFilter.ALL -> R.string.search_filter_avail_all
                                    FoodAvailabilityFilter.AVAILABLE_ONLY ->
                                        R.string.search_filter_avail_available
                                    FoodAvailabilityFilter.OUT_OF_STOCK_ONLY ->
                                        R.string.search_filter_avail_out_of_stock
                                }
                            FilterChip(
                                selected = filterState.availability == avail,
                                onClick = { onSelectAvailability(avail) },
                                label = { Text(stringResource(labelRes)) },
                                colors = chipColors,
                                modifier = Modifier.testTag("search_avail_${avail.name}"),
                            )
                        }
                    }

                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        items(FoodSortOption.entries, key = { "sort_${it.name}" }) { sort ->
                            val labelRes =
                                when (sort) {
                                    FoodSortOption.POPULAR -> R.string.search_sort_popular
                                    FoodSortOption.PRICE_ASC -> R.string.search_sort_price_asc
                                    FoodSortOption.PRICE_DESC -> R.string.search_sort_price_desc
                                }
                            FilterChip(
                                selected = filterState.sortOption == sort,
                                onClick = { onSelectSortOption(sort) },
                                label = { Text(stringResource(labelRes)) },
                                colors = chipColors,
                                modifier = Modifier.testTag("search_sort_${sort.name}"),
                            )
                        }
                    }
                }
            }

            if (filterState.hasActiveFilters || filterState.query.isNotBlank()) {
                item(key = "reset_bar") {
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
                item(key = "results_count_only") {
                    Text(
                        text =
                            stringResource(R.string.search_results_count, resultsState.foods.size),
                        color = Color.White.copy(alpha = 0.78f),
                        fontSize = 13.sp,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
            }

            when (resultsState) {
                SearchResultsUiState.Loading -> {
                    item(key = "state_loading") {
                        LoadingStateView(
                            modifier =
                                Modifier.fillMaxWidth().height(200.dp).testTag("search_loading")
                        )
                    }
                }

                is SearchResultsUiState.Error -> {
                    item(key = "state_error") {
                        ErrorStateView(
                            message = stringResource(resultsState.messageResId),
                            onRetry = onRetryMenu,
                            modifier =
                                Modifier.fillMaxWidth().height(220.dp).testTag("search_error"),
                        )
                    }
                }

                SearchResultsUiState.EmptyMenu -> {
                    item(key = "state_empty_menu") {
                        EmptyStateView(
                            message = stringResource(R.string.search_empty_menu),
                            modifier =
                                Modifier.fillMaxWidth().height(200.dp).testTag("search_empty_menu"),
                        )
                    }
                }

                SearchResultsUiState.NoResults -> {
                    item(key = "state_no_results") {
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
                                        containerColor = colorResource(R.color.green),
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
                    items(items = resultsState.foods, key = { "food_${it.id}" }) { food ->
                        SearchFoodResultCard(
                            food = food,
                            soldCount = bestSellingCounts[food.id] ?: 0L,
                            isFavorite = food.id in favoriteFoodIds,
                            isFavoriteBusy = food.id in busyFavoriteFoodIds,
                            onClick = { onOpenDetail(food.id) },
                            onToggleFavorite = { onToggleFavorite(food.id) },
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchFoodResultCard(
    food: Food,
    soldCount: Long,
    isFavorite: Boolean,
    isFavoriteBusy: Boolean,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val favDesc =
        stringResource(if (isFavorite) R.string.cd_favorite_remove else R.string.cd_favorite_add)
    Surface(
        color = colorResource(R.color.black3),
        shape = RoundedCornerShape(14.dp),
        modifier =
            modifier
                .fillMaxWidth()
                .testTag("search_food_card_${food.id}")
                .clickable(onClick = onClick),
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
                modifier = Modifier.size(84.dp).clip(RoundedCornerShape(10.dp)),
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
                    Modifier.size(44.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.08f))
                        .semantics(mergeDescendants = true) { contentDescription = favDesc }
                        .testTag("search_favorite_btn_${food.id}")
                        .clickable(
                            enabled = !isFavoriteBusy,
                            role = Role.Button,
                            onClick = onToggleFavorite,
                        ),
            ) {
                Icon(
                    imageVector =
                        if (isFavorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                    contentDescription = null,
                    tint = if (isFavorite) Color(0xFFFF5252) else Color.White,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}
