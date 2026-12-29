package com.example.foodapp.feature.admin

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.example.foodapp.R
import com.example.foodapp.core.ui.BundledAssetFolder
import com.example.foodapp.core.ui.VndFormatter
import com.example.foodapp.core.ui.components.FoodAppAnimatedSnackbarHost
import com.example.foodapp.core.ui.components.FoodAppBanner
import com.example.foodapp.core.ui.components.FoodAppDialogSurface
import com.example.foodapp.core.ui.components.FoodAppPrimaryButton
import com.example.foodapp.core.ui.components.FoodAppScreenHeader
import com.example.foodapp.domain.model.AdminCategoryDraft
import com.example.foodapp.domain.model.AdminFoodDraft
import com.example.foodapp.domain.model.AdminFoodStatusFilter
import com.example.foodapp.domain.model.Category
import com.example.foodapp.domain.model.Food

@Composable
fun AdminMenuRoute(
    onBackClick: () -> Unit,
    onSelectAdminTab: ((AdminNavTab) -> Unit)? = null,
    viewModel: AdminMenuViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current

    LaunchedEffect(viewModel, resources) {
        viewModel.messages.collect { messageResId ->
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(
                message = resources.getString(messageResId),
                duration = SnackbarDuration.Short,
            )
        }
    }

    AdminMenuScreen(
        uiState = uiState,
        snackbarHostState = snackbarHostState,
        onBackClick = onBackClick,
        onSelectTab = viewModel::selectTab,
        onSearchQueryChange = viewModel::updateSearchQuery,
        onSelectCategoryFilter = viewModel::selectCategoryFilter,
        onSelectStatusFilter = viewModel::selectStatusFilter,
        onRetryLoad = viewModel::retryLoad,
        onOpenAddCategory = viewModel::openAddCategory,
        onOpenEditCategory = viewModel::openEditCategory,
        onUpdateCategoryDraft = viewModel::updateCategoryDraft,
        onDismissCategoryEditor = viewModel::dismissCategoryEditor,
        onSubmitCategory = viewModel::submitCategory,
        onReloadEditingCategory = viewModel::reloadEditingCategoryFromServer,
        onOpenAddFood = { viewModel.openAddFood() },
        onOpenEditFood = viewModel::openEditFood,
        onUpdateFoodDraft = viewModel::updateFoodDraft,
        onDismissFoodEditor = viewModel::dismissFoodEditor,
        onSubmitFood = viewModel::submitFood,
        onReloadEditingFood = viewModel::reloadEditingFoodFromServer,
        onRequestToggleActive = viewModel::requestToggleActive,
        onDismissHideFood = viewModel::dismissHideFoodDialog,
        onConfirmHideFood = viewModel::confirmHideFood,
        onToggleAvailable = viewModel::toggleFoodAvailable,
        onToggleFeatured = viewModel::toggleFoodFeatured,
        onSelectAdminTab = onSelectAdminTab,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AdminMenuScreen(
    uiState: AdminMenuUiState,
    snackbarHostState: SnackbarHostState,
    onBackClick: () -> Unit,
    onSelectTab: (AdminMenuTab) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onSelectCategoryFilter: (String?) -> Unit,
    onSelectStatusFilter: (AdminFoodStatusFilter) -> Unit,
    onRetryLoad: () -> Unit,
    onOpenAddCategory: () -> Unit,
    onOpenEditCategory: (Category) -> Unit,
    onUpdateCategoryDraft: ((AdminCategoryDraft) -> AdminCategoryDraft) -> Unit,
    onDismissCategoryEditor: () -> Unit,
    onSubmitCategory: () -> Unit,
    onOpenAddFood: () -> Unit,
    onOpenEditFood: (Food) -> Unit,
    onUpdateFoodDraft: ((AdminFoodDraft) -> AdminFoodDraft) -> Unit,
    onDismissFoodEditor: () -> Unit,
    onSubmitFood: () -> Unit,
    onRequestToggleActive: (Food) -> Unit,
    onDismissHideFood: () -> Unit,
    onConfirmHideFood: () -> Unit,
    onToggleAvailable: (Food) -> Unit,
    onToggleFeatured: (Food) -> Unit,
    onReloadEditingCategory: () -> Unit = {},
    onReloadEditingFood: () -> Unit = {},
    onSelectAdminTab: ((AdminNavTab) -> Unit)? = null,
) {
    Scaffold(
        containerColor = colorResource(R.color.black2),
        topBar = {
            FoodAppScreenHeader(
                title = stringResource(R.string.admin_menu_title),
                onBackClick = onBackClick,
            )
        },
        bottomBar = {
            if (onSelectAdminTab != null) {
                AdminBottomBar(selectedTab = AdminNavTab.MENU, onSelectTab = onSelectAdminTab)
            }
        },
        snackbarHost = {
            FoodAppAnimatedSnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.navigationBarsPadding(),
            )
        },
    ) { paddingValues ->
        Box(
            modifier =
                Modifier.fillMaxSize()
                    .background(colorResource(R.color.black2))
                    .padding(paddingValues)
                    .navigationBarsPadding()
                    .testTag("admin_menu_root")
        ) {
            when (uiState) {
                AdminMenuUiState.Loading,
                AdminMenuUiState.Unauthorized -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = colorResource(R.color.green))
                    }
                }
                is AdminMenuUiState.Error -> {
                    Column(
                        modifier = Modifier.align(Alignment.Center).padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = stringResource(uiState.messageResId),
                            color = Color.White,
                            fontSize = 15.sp,
                        )
                        FoodAppPrimaryButton(
                            text = stringResource(R.string.action_retry),
                            onClick = onRetryLoad,
                            modifier = Modifier.testTag("admin_menu_retry_button"),
                        )
                    }
                }
                is AdminMenuUiState.Content -> {
                    AdminMenuContent(
                        content = uiState,
                        onSelectTab = onSelectTab,
                        onSearchQueryChange = onSearchQueryChange,
                        onSelectCategoryFilter = onSelectCategoryFilter,
                        onSelectStatusFilter = onSelectStatusFilter,
                        onOpenAddCategory = onOpenAddCategory,
                        onOpenEditCategory = onOpenEditCategory,
                        onOpenAddFood = onOpenAddFood,
                        onOpenEditFood = onOpenEditFood,
                        onRequestToggleActive = onRequestToggleActive,
                        onToggleAvailable = onToggleAvailable,
                        onToggleFeatured = onToggleFeatured,
                    )

                    val editor = uiState.editorState
                    if (editor.categoryDraft != null) {
                        CategoryEditorDialog(
                            draft = editor.categoryDraft,
                            hasRemoteChange = editor.hasRemoteChangeWhileEditing,
                            errorResId = editor.formErrorResId,
                            isSubmitting = editor.isSubmitting,
                            onUpdateDraft = onUpdateCategoryDraft,
                            onReloadFromServer = onReloadEditingCategory,
                            onDismiss = onDismissCategoryEditor,
                            onSubmit = onSubmitCategory,
                        )
                    }

                    if (editor.foodDraft != null) {
                        FoodEditorDialog(
                            draft = editor.foodDraft,
                            categories = uiState.categories,
                            hasRemoteChange = editor.hasRemoteChangeWhileEditing,
                            errorResId = editor.formErrorResId,
                            isSubmitting = editor.isSubmitting,
                            onUpdateDraft = onUpdateFoodDraft,
                            onReloadFromServer = onReloadEditingFood,
                            onDismiss = onDismissFoodEditor,
                            onSubmit = onSubmitFood,
                        )
                    }

                    if (editor.pendingHideFood != null) {
                        AlertDialog(
                            onDismissRequest = onDismissHideFood,
                            containerColor = colorResource(R.color.black3),
                            titleContentColor = Color.White,
                            textContentColor = Color.White,
                            title = {
                                Text(
                                    text = stringResource(R.string.admin_menu_hide_dialog_title),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 17.sp,
                                )
                            },
                            text = {
                                Text(
                                    text =
                                        stringResource(
                                            R.string.admin_menu_hide_dialog_message,
                                            editor.pendingHideFood.name,
                                        ),
                                    color = Color.White.copy(alpha = 0.85f),
                                    fontSize = 14.sp,
                                )
                            },
                            confirmButton = {
                                Button(
                                    onClick = onConfirmHideFood,
                                    colors =
                                        ButtonDefaults.buttonColors(
                                            containerColor = colorResource(R.color.orange),
                                            contentColor = Color.Black,
                                        ),
                                    modifier = Modifier.testTag("admin_menu_confirm_hide_button"),
                                ) {
                                    Text(
                                        text = stringResource(R.string.admin_menu_hide_confirm),
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            },
                            dismissButton = {
                                TextButton(onClick = onDismissHideFood) {
                                    Text(
                                        text = stringResource(R.string.cart_dialog_cancel),
                                        color = Color.White,
                                    )
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AdminMenuContent(
    content: AdminMenuUiState.Content,
    onSelectTab: (AdminMenuTab) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onSelectCategoryFilter: (String?) -> Unit,
    onSelectStatusFilter: (AdminFoodStatusFilter) -> Unit,
    onOpenAddCategory: () -> Unit,
    onOpenEditCategory: (Category) -> Unit,
    onOpenAddFood: () -> Unit,
    onOpenEditFood: (Food) -> Unit,
    onRequestToggleActive: (Food) -> Unit,
    onToggleAvailable: (Food) -> Unit,
    onToggleFeatured: (Food) -> Unit,
) {
    val categoryNameById =
        remember(content.categories) { content.categories.associate { it.id to it.name } }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (!content.isOnline) {
            item(key = "offline_banner") {
                FoodAppBanner(
                    message = stringResource(R.string.admin_menu_offline_banner),
                    isError = true,
                )
            }
        }

        item(key = "tabs_and_add") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilterChip(
                    selected = content.selectedTab == AdminMenuTab.FOODS,
                    onClick = { onSelectTab(AdminMenuTab.FOODS) },
                    label = {
                        Text(
                            text =
                                "${stringResource(R.string.admin_menu_tab_foods)} (${content.allFoods.size})",
                            fontWeight = FontWeight.SemiBold,
                        )
                    },
                    colors = adminChipColors(),
                    modifier = Modifier.testTag("admin_menu_tab_foods"),
                )
                FilterChip(
                    selected = content.selectedTab == AdminMenuTab.CATEGORIES,
                    onClick = { onSelectTab(AdminMenuTab.CATEGORIES) },
                    label = {
                        Text(
                            text =
                                "${stringResource(R.string.admin_menu_tab_categories)} (${content.categories.size})",
                            fontWeight = FontWeight.SemiBold,
                        )
                    },
                    colors = adminChipColors(),
                    modifier = Modifier.testTag("admin_menu_tab_categories"),
                )
            }
        }

        item(key = "primary_add_action") {
            if (content.selectedTab == AdminMenuTab.FOODS) {
                FoodAppPrimaryButton(
                    text = stringResource(R.string.admin_menu_add_food),
                    onClick = onOpenAddFood,
                    enabled = content.categories.isNotEmpty() && content.isOnline,
                    modifier = Modifier.testTag("admin_menu_add_food_button"),
                )
            } else {
                FoodAppPrimaryButton(
                    text = stringResource(R.string.admin_menu_add_category),
                    onClick = onOpenAddCategory,
                    enabled = content.isOnline,
                    modifier = Modifier.testTag("admin_menu_add_category_button"),
                )
            }
        }

        if (content.selectedTab == AdminMenuTab.FOODS) {
            item(key = "search_and_filters") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = content.searchQuery,
                        onValueChange = onSearchQueryChange,
                        singleLine = true,
                        placeholder = {
                            Text(
                                text = stringResource(R.string.admin_menu_search_placeholder),
                                color = Color.White.copy(alpha = 0.55f),
                            )
                        },
                        colors = adminTextFieldColors(),
                        modifier = Modifier.fillMaxWidth().testTag("admin_menu_search_input"),
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val statusOptions =
                            listOf(
                                AdminFoodStatusFilter.ALL to R.string.admin_menu_filter_all,
                                AdminFoodStatusFilter.ACTIVE_AVAILABLE to
                                    R.string.admin_menu_filter_available,
                                AdminFoodStatusFilter.OUT_OF_STOCK to
                                    R.string.admin_menu_filter_oos,
                                AdminFoodStatusFilter.HIDDEN to R.string.admin_menu_filter_hidden,
                                AdminFoodStatusFilter.FEATURED to
                                    R.string.admin_menu_filter_featured,
                            )
                        statusOptions.forEach { (filter, labelRes) ->
                            FilterChip(
                                selected = content.statusFilter == filter,
                                onClick = { onSelectStatusFilter(filter) },
                                label = { Text(stringResource(labelRes), fontSize = 12.sp) },
                                colors = adminChipColors(),
                                modifier = Modifier.testTag("admin_menu_status_${filter.name}"),
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = content.selectedCategoryId == null,
                            onClick = { onSelectCategoryFilter(null) },
                            label = {
                                Text(
                                    stringResource(R.string.admin_menu_filter_all),
                                    fontSize = 12.sp,
                                )
                            },
                            colors = adminChipColors(),
                        )
                        content.categories.forEach { cat ->
                            FilterChip(
                                selected = content.selectedCategoryId == cat.id,
                                onClick = { onSelectCategoryFilter(cat.id) },
                                label = { Text(cat.name, fontSize = 12.sp) },
                                colors = adminChipColors(),
                                modifier = Modifier.testTag("admin_menu_cat_filter_${cat.id}"),
                            )
                        }
                    }
                }
            }

            if (content.filteredFoods.isEmpty()) {
                item(key = "empty_foods") {
                    Surface(
                        color = colorResource(R.color.black3),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = stringResource(R.string.admin_menu_empty_foods),
                            color = Color.White.copy(alpha = 0.75f),
                            fontSize = 14.sp,
                            modifier = Modifier.padding(20.dp),
                        )
                    }
                }
            } else {
                items(content.filteredFoods, key = { it.id }) { food ->
                    AdminFoodCard(
                        food = food,
                        categoryName = categoryNameById[food.categoryId] ?: food.categoryId,
                        isBusy = food.id in content.editorState.busyFoodIds,
                        isOnline = content.isOnline,
                        onEdit = { onOpenEditFood(food) },
                        onToggleActive = { onRequestToggleActive(food) },
                        onToggleAvailable = { onToggleAvailable(food) },
                        onToggleFeatured = { onToggleFeatured(food) },
                    )
                }
            }
        } else {
            if (content.categories.isEmpty()) {
                item(key = "empty_categories") {
                    Surface(
                        color = colorResource(R.color.black3),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = stringResource(R.string.admin_menu_empty_categories),
                            color = Color.White.copy(alpha = 0.75f),
                            fontSize = 14.sp,
                            modifier = Modifier.padding(20.dp),
                        )
                    }
                }
            } else {
                items(content.categories, key = { it.id }) { category ->
                    AdminCategoryCard(
                        category = category,
                        foodCount = content.foodCountByCategory[category.id] ?: 0,
                        isOnline = content.isOnline,
                        onEdit = { onOpenEditCategory(category) },
                    )
                }
            }
        }

        item(key = "bottom_spacer") { Spacer(modifier = Modifier.height(16.dp)) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AdminFoodCard(
    food: Food,
    categoryName: String,
    isBusy: Boolean,
    isOnline: Boolean,
    onEdit: () -> Unit,
    onToggleActive: () -> Unit,
    onToggleAvailable: () -> Unit,
    onToggleFeatured: () -> Unit,
) {
    Surface(
        color = colorResource(R.color.black3),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth().testTag("admin_food_card_${food.id}"),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AsyncImage(
                    model = food.imagePath,
                    contentDescription = food.name,
                    placeholder = painterResource(R.drawable.ic_launcher_foreground),
                    error = painterResource(R.drawable.ic_launcher_foreground),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(68.dp).clip(RoundedCornerShape(10.dp)),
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
                    Text(
                        text = "$categoryName • ${food.id}",
                        color = Color.White.copy(alpha = 0.65f),
                        fontSize = 12.sp,
                    )
                    Text(
                        text = VndFormatter.format(food.priceVnd),
                        color = colorResource(R.color.green),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                StatusPill(
                    text =
                        stringResource(
                            if (food.isActive) R.string.admin_menu_badge_active
                            else R.string.admin_menu_badge_hidden
                        ),
                    bgColor =
                        if (food.isActive) colorResource(R.color.green).copy(alpha = 0.25f)
                        else Color(0xFFD32F2F).copy(alpha = 0.35f),
                )
                StatusPill(
                    text =
                        stringResource(
                            if (food.isAvailable) R.string.admin_menu_badge_available
                            else R.string.admin_menu_badge_oos
                        ),
                    bgColor =
                        if (food.isAvailable) colorResource(R.color.black2)
                        else colorResource(R.color.orange).copy(alpha = 0.35f),
                )
                if (food.isFeatured) {
                    StatusPill(
                        text = stringResource(R.string.admin_menu_badge_featured),
                        bgColor = colorResource(R.color.orange).copy(alpha = 0.4f),
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onEdit,
                    enabled = !isBusy && isOnline,
                    modifier = Modifier.testTag("admin_food_edit_${food.id}"),
                ) {
                    Text(
                        text = stringResource(R.string.admin_menu_action_edit),
                        color = Color.White,
                        fontSize = 12.sp,
                    )
                }
                OutlinedButton(
                    onClick = onToggleAvailable,
                    enabled = !isBusy && isOnline,
                    modifier = Modifier.testTag("admin_food_toggle_avail_${food.id}"),
                ) {
                    Text(
                        text =
                            stringResource(
                                if (food.isAvailable) R.string.admin_menu_action_mark_oos
                                else R.string.admin_menu_action_mark_available
                            ),
                        color = colorResource(R.color.orange),
                        fontSize = 12.sp,
                    )
                }
                OutlinedButton(
                    onClick = onToggleActive,
                    enabled = !isBusy && isOnline,
                    modifier = Modifier.testTag("admin_food_toggle_active_${food.id}"),
                ) {
                    Text(
                        text =
                            stringResource(
                                if (food.isActive) R.string.admin_menu_action_hide
                                else R.string.admin_menu_action_show
                            ),
                        color =
                            if (food.isActive) Color(0xFFFF8A80) else colorResource(R.color.green),
                        fontSize = 12.sp,
                    )
                }
                OutlinedButton(
                    onClick = onToggleFeatured,
                    enabled = !isBusy && isOnline,
                    modifier = Modifier.testTag("admin_food_toggle_featured_${food.id}"),
                ) {
                    Text(
                        text =
                            stringResource(
                                if (food.isFeatured) R.string.admin_menu_action_unfeature
                                else R.string.admin_menu_action_feature
                            ),
                        color = Color.White,
                        fontSize = 12.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun AdminCategoryCard(
    category: Category,
    foodCount: Int,
    isOnline: Boolean,
    onEdit: () -> Unit,
) {
    Surface(
        color = colorResource(R.color.black3),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth().testTag("admin_category_card_${category.id}"),
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AsyncImage(
                model = category.imagePath,
                contentDescription = category.name,
                placeholder = painterResource(R.drawable.ic_launcher_foreground),
                error = painterResource(R.drawable.ic_launcher_foreground),
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(56.dp).clip(RoundedCornerShape(10.dp)),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = category.name,
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text =
                        "${category.id} • ${stringResource(R.string.admin_menu_category_food_count, foodCount)}",
                    color = Color.White.copy(alpha = 0.65f),
                    fontSize = 12.sp,
                )
            }
            OutlinedButton(
                onClick = onEdit,
                enabled = isOnline,
                modifier = Modifier.testTag("admin_category_edit_${category.id}"),
            ) {
                Text(
                    text = stringResource(R.string.admin_menu_action_edit),
                    color = Color.White,
                    fontSize = 12.sp,
                )
            }
        }
    }
}

@Composable
private fun CategoryEditorDialog(
    draft: AdminCategoryDraft,
    hasRemoteChange: Boolean,
    errorResId: Int?,
    isSubmitting: Boolean,
    onUpdateDraft: ((AdminCategoryDraft) -> AdminCategoryDraft) -> Unit,
    onReloadFromServer: () -> Unit,
    onDismiss: () -> Unit,
    onSubmit: () -> Unit,
) {
    var showImagePicker by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = { if (!isSubmitting) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        FoodAppDialogSurface(
            containerColor = colorResource(R.color.black3),
            shape = RoundedCornerShape(16.dp),
            modifier =
                Modifier.fillMaxWidth(0.94f)
                    .heightIn(max = 640.dp)
                    .imePadding()
                    .testTag("admin_category_editor_dialog"),
        ) {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()).padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text =
                        stringResource(
                            if (draft.id.isNullOrBlank()) R.string.admin_menu_add_category
                            else R.string.admin_menu_edit_category
                        ),
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                )

                if (hasRemoteChange) {
                    RemoteChangedEditorBanner(
                        isCreateMode = draft.id.isNullOrBlank(),
                        enabled = !isSubmitting,
                        onReload = onReloadFromServer,
                        buttonTag = "admin_category_reload_server_button",
                    )
                }

                if (errorResId != null) {
                    FoodAppBanner(message = stringResource(errorResId), isError = true)
                }

                OutlinedTextField(
                    value = draft.name,
                    onValueChange = { v -> onUpdateDraft { it.copy(name = v) } },
                    label = { Text(stringResource(R.string.admin_menu_field_category_name)) },
                    singleLine = true,
                    colors = adminTextFieldColors(),
                    modifier = Modifier.fillMaxWidth().testTag("admin_category_name_input"),
                )

                ImageFieldWithPreview(
                    imagePath = draft.imagePath,
                    onImagePathChange = { v -> onUpdateDraft { it.copy(imagePath = v) } },
                    onPickBundled = { showImagePicker = true },
                    inputTag = "admin_category_image_input",
                    pickButtonTag = "admin_category_pick_asset_button",
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        enabled = !isSubmitting,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(stringResource(R.string.cart_dialog_cancel), color = Color.White)
                    }
                    FoodAppPrimaryButton(
                        text = stringResource(R.string.admin_menu_action_save),
                        onClick = onSubmit,
                        isLoading = isSubmitting,
                        modifier = Modifier.weight(1f).testTag("admin_category_save_button"),
                    )
                }
            }
        }
    }

    if (showImagePicker) {
        AdminImagePickerSheet(
            folder = BundledAssetFolder.CATEGORY,
            selectedUri = draft.imagePath,
            onSelect = { uri ->
                onUpdateDraft { it.copy(imagePath = uri) }
                showImagePicker = false
            },
            onDismiss = { showImagePicker = false },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FoodEditorDialog(
    draft: AdminFoodDraft,
    categories: List<Category>,
    hasRemoteChange: Boolean,
    errorResId: Int?,
    isSubmitting: Boolean,
    onUpdateDraft: ((AdminFoodDraft) -> AdminFoodDraft) -> Unit,
    onReloadFromServer: () -> Unit,
    onDismiss: () -> Unit,
    onSubmit: () -> Unit,
) {
    var showImagePicker by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = { if (!isSubmitting) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        FoodAppDialogSurface(
            containerColor = colorResource(R.color.black3),
            shape = RoundedCornerShape(16.dp),
            modifier =
                Modifier.fillMaxWidth(0.95f)
                    .heightIn(max = 720.dp)
                    .imePadding()
                    .testTag("admin_food_editor_dialog"),
        ) {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()).padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text =
                        stringResource(
                            if (draft.id.isNullOrBlank()) R.string.admin_menu_add_food
                            else R.string.admin_menu_edit_food
                        ),
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                )

                if (hasRemoteChange) {
                    RemoteChangedEditorBanner(
                        isCreateMode = draft.id.isNullOrBlank(),
                        enabled = !isSubmitting,
                        onReload = onReloadFromServer,
                        buttonTag = "admin_food_reload_server_button",
                    )
                }

                if (errorResId != null) {
                    FoodAppBanner(message = stringResource(errorResId), isError = true)
                }

                OutlinedTextField(
                    value = draft.name,
                    onValueChange = { v -> onUpdateDraft { it.copy(name = v) } },
                    label = { Text(stringResource(R.string.admin_menu_field_food_name)) },
                    singleLine = true,
                    colors = adminTextFieldColors(),
                    modifier = Modifier.fillMaxWidth().testTag("admin_food_name_input"),
                )

                Text(
                    text = stringResource(R.string.admin_menu_field_food_category),
                    color = Color.White.copy(alpha = 0.85f),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    categories.forEach { cat ->
                        FilterChip(
                            selected = draft.categoryId == cat.id,
                            onClick = { onUpdateDraft { it.copy(categoryId = cat.id) } },
                            label = { Text(cat.name, fontSize = 12.sp) },
                            colors = adminChipColors(),
                            modifier = Modifier.testTag("admin_food_cat_choice_${cat.id}"),
                        )
                    }
                }

                OutlinedTextField(
                    value = draft.priceVndText,
                    onValueChange = { v -> onUpdateDraft { it.copy(priceVndText = v) } },
                    label = { Text(stringResource(R.string.admin_menu_field_food_price)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    colors = adminTextFieldColors(),
                    modifier = Modifier.fillMaxWidth().testTag("admin_food_price_input"),
                )

                OutlinedTextField(
                    value = draft.description,
                    onValueChange = { v -> onUpdateDraft { it.copy(description = v) } },
                    label = { Text(stringResource(R.string.admin_menu_field_food_desc)) },
                    minLines = 2,
                    maxLines = 4,
                    colors = adminTextFieldColors(),
                    modifier = Modifier.fillMaxWidth().testTag("admin_food_desc_input"),
                )

                ImageFieldWithPreview(
                    imagePath = draft.imagePath,
                    onImagePathChange = { v -> onUpdateDraft { it.copy(imagePath = v) } },
                    onPickBundled = { showImagePicker = true },
                    inputTag = "admin_food_image_input",
                    pickButtonTag = "admin_food_pick_asset_button",
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedTextField(
                        value = draft.preparationTimeMinutesText,
                        onValueChange = { v ->
                            onUpdateDraft { it.copy(preparationTimeMinutesText = v) }
                        },
                        label = { Text(stringResource(R.string.admin_menu_field_food_prep)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        colors = adminTextFieldColors(),
                        modifier = Modifier.weight(1f).testTag("admin_food_prep_input"),
                    )
                    OutlinedTextField(
                        value = draft.caloriesText,
                        onValueChange = { v -> onUpdateDraft { it.copy(caloriesText = v) } },
                        label = { Text(stringResource(R.string.admin_menu_field_food_calories)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        colors = adminTextFieldColors(),
                        modifier = Modifier.weight(1f).testTag("admin_food_calories_input"),
                    )
                }

                OutlinedTextField(
                    value = draft.ratingText,
                    onValueChange = { v -> onUpdateDraft { it.copy(ratingText = v) } },
                    label = { Text(stringResource(R.string.admin_menu_field_food_rating)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    colors = adminTextFieldColors(),
                    modifier = Modifier.fillMaxWidth().testTag("admin_food_rating_input"),
                )

                AdminSwitchRow(
                    label = stringResource(R.string.admin_menu_switch_active),
                    checked = draft.isActive,
                    onCheckedChange = { checked ->
                        onUpdateDraft {
                            it.copy(
                                isActive = checked,
                                isFeatured = if (checked) it.isFeatured else false,
                            )
                        }
                    },
                    tag = "admin_food_switch_active",
                )
                AdminSwitchRow(
                    label = stringResource(R.string.admin_menu_switch_available),
                    checked = draft.isAvailable,
                    onCheckedChange = { checked ->
                        onUpdateDraft { it.copy(isAvailable = checked) }
                    },
                    tag = "admin_food_switch_available",
                )
                AdminSwitchRow(
                    label = stringResource(R.string.admin_menu_switch_featured),
                    checked = draft.isFeatured,
                    enabled = draft.isActive,
                    onCheckedChange = { checked ->
                        onUpdateDraft { it.copy(isFeatured = checked) }
                    },
                    tag = "admin_food_switch_featured",
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        enabled = !isSubmitting,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(stringResource(R.string.cart_dialog_cancel), color = Color.White)
                    }
                    FoodAppPrimaryButton(
                        text = stringResource(R.string.admin_menu_action_save),
                        onClick = onSubmit,
                        isLoading = isSubmitting,
                        modifier = Modifier.weight(1f).testTag("admin_food_save_button"),
                    )
                }
            }
        }
    }

    if (showImagePicker) {
        AdminImagePickerSheet(
            folder = BundledAssetFolder.FOOD,
            selectedUri = draft.imagePath,
            onSelect = { uri ->
                onUpdateDraft { it.copy(imagePath = uri) }
                showImagePicker = false
            },
            onDismiss = { showImagePicker = false },
        )
    }
}

@Composable
private fun ImageFieldWithPreview(
    imagePath: String,
    onImagePathChange: (String) -> Unit,
    onPickBundled: () -> Unit,
    inputTag: String,
    pickButtonTag: String,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = imagePath,
            onValueChange = onImagePathChange,
            label = { Text(stringResource(R.string.admin_menu_field_image_url)) },
            singleLine = true,
            colors = adminTextFieldColors(),
            modifier = Modifier.fillMaxWidth().testTag(inputTag),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AsyncImage(
                model = imagePath.ifBlank { null },
                contentDescription = stringResource(R.string.admin_menu_image_preview),
                placeholder = painterResource(R.drawable.ic_launcher_foreground),
                error = painterResource(R.drawable.ic_launcher_foreground),
                contentScale = ContentScale.Crop,
                modifier =
                    Modifier.size(64.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(colorResource(R.color.black2)),
            )
            OutlinedButton(
                onClick = onPickBundled,
                modifier = Modifier.weight(1f).testTag(pickButtonTag),
            ) {
                Text(
                    text = stringResource(R.string.admin_menu_pick_asset_button),
                    color = colorResource(R.color.green),
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
private fun AdminSwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    tag: String,
    enabled: Boolean = true,
) {
    Row(
        modifier =
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(colorResource(R.color.black2))
                .clickable(enabled = enabled) { onCheckedChange(!checked) }
                .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = if (enabled) Color.White else Color.White.copy(alpha = 0.45f),
            fontSize = 13.sp,
            modifier = Modifier.weight(1f).padding(end = 8.dp),
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
            colors =
                SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = colorResource(R.color.green),
                ),
            modifier = Modifier.testTag(tag),
        )
    }
}

@Composable
private fun StatusPill(text: String, bgColor: Color) {
    Text(
        text = text,
        color = Color.White,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        modifier =
            Modifier.background(bgColor, RoundedCornerShape(50.dp))
                .padding(horizontal = 9.dp, vertical = 3.dp),
    )
}

@Composable
private fun RemoteChangedEditorBanner(
    isCreateMode: Boolean,
    enabled: Boolean,
    onReload: () -> Unit,
    buttonTag: String,
) {
    Surface(
        color = colorResource(R.color.orange).copy(alpha = 0.18f),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text =
                    stringResource(
                        if (isCreateMode) R.string.admin_menu_remote_exists_banner
                        else R.string.admin_menu_remote_changed_banner
                    ),
                color = Color.White,
                fontSize = 13.sp,
            )
            OutlinedButton(
                onClick = onReload,
                enabled = enabled,
                modifier = Modifier.testTag(buttonTag),
            ) {
                Text(
                    text = stringResource(R.string.admin_menu_action_reload_record),
                    color = colorResource(R.color.orange),
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
internal fun adminTextFieldColors() =
    OutlinedTextFieldDefaults.colors(
        focusedTextColor = Color.White,
        unfocusedTextColor = Color.White,
        focusedLabelColor = colorResource(R.color.green),
        unfocusedLabelColor = Color.White.copy(alpha = 0.65f),
        focusedBorderColor = colorResource(R.color.green),
        unfocusedBorderColor = Color.White.copy(alpha = 0.3f),
        cursorColor = colorResource(R.color.green),
    )

@Composable
internal fun adminChipColors() =
    FilterChipDefaults.filterChipColors(
        containerColor = colorResource(R.color.black3),
        labelColor = Color.White,
        selectedContainerColor = colorResource(R.color.green),
        selectedLabelColor = Color.White,
    )
