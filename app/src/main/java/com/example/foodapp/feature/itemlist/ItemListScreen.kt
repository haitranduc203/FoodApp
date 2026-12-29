package com.example.foodapp.feature.itemlist

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.constraintlayout.compose.ConstraintLayout
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.foodapp.R
import com.example.foodapp.core.ui.UiState
import com.example.foodapp.core.ui.components.EmptyStateView
import com.example.foodapp.core.ui.components.ErrorStateView
import com.example.foodapp.core.ui.components.LoadingStateView
import com.example.foodapp.core.ui.components.MenuSyncBanner
import com.example.foodapp.core.ui.theme.FoodAppTheme
import com.example.foodapp.domain.model.Food
import com.example.foodapp.domain.model.MenuSyncState

@Composable
fun ItemListRoute(
    fallbackTitle: String,
    onBackClick: () -> Unit,
    onOpenDetail: (foodId: String) -> Unit,
    viewModel: ItemListViewModel = hiltViewModel(),
) {
    val liveTitle by viewModel.categoryTitle.collectAsStateWithLifecycle()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val menuSyncState by viewModel.menuSyncState.collectAsStateWithLifecycle()

    ItemListScreen(
        title = liveTitle ?: fallbackTitle,
        uiState = uiState,
        onBackClick = onBackClick,
        onOpenDetail = onOpenDetail,
        onRetry = viewModel::retry,
        menuSyncState = menuSyncState,
        onRetryMenuSync = viewModel::retryMenuSync,
    )
}

@Composable
fun ItemListScreen(
    title: String,
    uiState: UiState<List<Food>>,
    onBackClick: () -> Unit,
    onOpenDetail: (foodId: String) -> Unit,
    onRetry: () -> Unit,
    menuSyncState: MenuSyncState = MenuSyncState.Verified(0L),
    onRetryMenuSync: () -> Unit = {},
) {
    Column(modifier = Modifier.fillMaxSize().background(color = colorResource(R.color.black2))) {
        ConstraintLayout(
            modifier =
                Modifier.fillMaxWidth()
                    .statusBarsPadding()
                    .padding(top = 12.dp, start = 16.dp, end = 16.dp, bottom = 8.dp)
        ) {
            val (backBtn, titleTxt) = createRefs()
            Text(
                modifier =
                    Modifier.fillMaxWidth().padding(horizontal = 44.dp).constrainAs(titleTxt) {
                        centerTo(parent)
                    },
                textAlign = TextAlign.Center,
                text = title,
                fontSize = 22.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = colorResource(R.color.white),
                fontWeight = FontWeight.Bold,
            )
            Image(
                painter = painterResource(R.drawable.back),
                contentDescription = stringResource(R.string.cd_back),
                modifier =
                    Modifier.clickable { onBackClick() }
                        .constrainAs(backBtn) {
                            top.linkTo(parent.top)
                            bottom.linkTo(parent.bottom)
                            start.linkTo(parent.start)
                        },
            )
        }
        if (menuSyncState !is MenuSyncState.Verified && uiState is UiState.Success) {
            MenuSyncBanner(
                menuSyncState = menuSyncState,
                onRetry = onRetryMenuSync,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
        }
        when (uiState) {
            is UiState.Loading -> {
                LoadingStateView(modifier = Modifier.fillMaxSize())
            }

            is UiState.Empty -> {
                EmptyStateView(
                    message = stringResource(R.string.empty_category_foods),
                    modifier = Modifier.fillMaxSize(),
                )
            }

            is UiState.Error -> {
                ErrorStateView(
                    message = stringResource(uiState.messageResId),
                    onRetry = onRetry,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            is UiState.Success -> {
                ItemsList(items = uiState.data, onItemClick = { food -> onOpenDetail(food.id) })
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun ItemListScreenPreview() {
    FoodAppTheme {
        ItemListScreen(
            title = "Pizza",
            uiState =
                UiState.Success(
                    listOf(
                        Food(
                            id = "food_001",
                            categoryId = "cat_001",
                            name = "Pizza phô mai Margherita",
                            description = "Pizza phô mai mozzarella kéo sợi.",
                            priceVnd = 89_000L,
                            imagePath = "file:///android_asset/food/margherita.jpg",
                            rating = 4.5,
                            preparationTimeMinutes = 15,
                            calories = 550,
                            isActive = true,
                            isAvailable = true,
                            isFeatured = true,
                            createdAt = 1_794_704_400_000L,
                            updatedAt = 1_797_159_600_000L,
                        )
                    )
                ),
            onBackClick = {},
            onOpenDetail = {},
            onRetry = {},
        )
    }
}
