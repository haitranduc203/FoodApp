package com.example.foodapp.feature.fooddetail

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Text
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.constraintlayout.compose.ConstraintLayout
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.foodapp.Helper.ManagmentCart
import com.example.foodapp.R
import com.example.foodapp.core.ui.StoreSettingsUiState
import com.example.foodapp.core.ui.UiState
import com.example.foodapp.core.ui.VndFormatter
import com.example.foodapp.core.ui.components.ErrorStateView
import com.example.foodapp.core.ui.components.LoadingStateView
import com.example.foodapp.core.ui.components.MenuSyncBanner
import com.example.foodapp.core.ui.components.StoreSettingsErrorBanner
import com.example.foodapp.core.ui.components.StoreSettingsLoadingBanner
import com.example.foodapp.core.ui.theme.FoodAppTheme
import com.example.foodapp.domain.model.Food
import com.example.foodapp.domain.model.MenuSyncState
import com.example.foodapp.domain.model.StoreSettings

@Composable
fun FoodDetailRoute(
    onBackClick: () -> Unit,
    onAddToCartClick: () -> Unit,
    onOpenDetail: (foodId: String) -> Unit,
    viewModel: FoodDetailViewModel = hiltViewModel(),
) {
    val foodDetailState by viewModel.foodDetailState.collectAsStateWithLifecycle()
    val storeSettingsState by viewModel.storeSettingsState.collectAsStateWithLifecycle()
    val menuSyncState by viewModel.menuSyncState.collectAsStateWithLifecycle()
    val recommendedFoodsState by viewModel.recommendedFoodsState.collectAsStateWithLifecycle()
    val quantity by viewModel.quantity.collectAsStateWithLifecycle()
    val isVerifyingAddToCart by viewModel.isVerifyingAddToCart.collectAsStateWithLifecycle()
    val addToCartNoticeResId by viewModel.addToCartNoticeResId.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val managmentCart = remember(context) { ManagmentCart(context) }

    BackHandler(enabled = true) { onBackClick() }

    FoodDetailScreen(
        foodDetailState = foodDetailState,
        storeSettingsState = storeSettingsState,
        quantity = quantity,
        recommendedFoodsState = recommendedFoodsState,
        onBackClick = onBackClick,
        onIncrement = viewModel::incrementQuantity,
        onDecrement = viewModel::decrementQuantity,
        onAddToCartClick = {
            viewModel.requestAddToCart(
                persistToCart = { verifiedFood, verifiedQty ->
                    managmentCart.insertItem(verifiedFood, verifiedQty)
                },
                onAdded = onAddToCartClick,
            )
        },
        onOpenDetail = onOpenDetail,
        onRetryDetail = viewModel::retryFoodDetail,
        onRetryRecommended = viewModel::retryRecommendedFoods,
        onRetryStoreSettings = viewModel::retryStoreSettings,
        menuSyncState = menuSyncState,
        isVerifyingAddToCart = isVerifyingAddToCart,
        addToCartNoticeResId = addToCartNoticeResId,
        onRetryMenuSync = viewModel::retryMenuSync,
    )
}

@Composable
fun FoodDetailScreen(
    foodDetailState: FoodDetailUiState,
    storeSettingsState: StoreSettingsUiState,
    quantity: Int,
    recommendedFoodsState: UiState<List<Food>>,
    onBackClick: () -> Unit,
    onIncrement: () -> Unit,
    onDecrement: () -> Unit,
    onAddToCartClick: () -> Unit,
    onOpenDetail: (foodId: String) -> Unit,
    onRetryDetail: () -> Unit,
    onRetryRecommended: () -> Unit,
    onRetryStoreSettings: () -> Unit,
    menuSyncState: MenuSyncState = MenuSyncState.Verified(0L),
    isVerifyingAddToCart: Boolean = false,
    @StringRes addToCartNoticeResId: Int? = null,
    onRetryMenuSync: () -> Unit = {},
) {
    when (foodDetailState) {
        is FoodDetailUiState.Loading -> {
            FoodDetailStatusScaffold(onBackClick = onBackClick) {
                LoadingStateView(modifier = Modifier.fillMaxSize())
            }
        }

        is FoodDetailUiState.Error -> {
            FoodDetailStatusScaffold(onBackClick = onBackClick) {
                ErrorStateView(
                    message = stringResource(foodDetailState.messageResId),
                    onRetry = onRetryDetail,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        is FoodDetailUiState.Unavailable -> {
            FoodDetailStatusScaffold(onBackClick = onBackClick) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = stringResource(R.string.detail_food_unavailable),
                        color = colorResource(R.color.white),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Button(
                        onClick = onBackClick,
                        shape = RoundedCornerShape(24.dp),
                        colors =
                            ButtonDefaults.buttonColors(
                                containerColor = colorResource(R.color.green),
                                contentColor = colorResource(R.color.white),
                            ),
                    ) {
                        Text(
                            text = stringResource(R.string.action_back),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }

        is FoodDetailUiState.Success -> {
            val item = foodDetailState.food
            val totalPriceVnd = VndFormatter.calculateLineTotal(item.priceVnd, quantity)

            ConstraintLayout(modifier = Modifier.fillMaxSize()) {
                val (footer, column) = createRefs()
                Column(
                    modifier =
                        Modifier.fillMaxSize()
                            .background(colorResource(R.color.black2))
                            .verticalScroll(rememberScrollState())
                            .constrainAs(column) {
                                top.linkTo(parent.top)
                                start.linkTo(parent.start)
                            }
                            .padding(bottom = 110.dp)
                ) {
                    HeaderSection(item = item, onBackClick = onBackClick)

                    TitleNumberRow(
                        item = item,
                        quantity = quantity,
                        enabled = item.canBeOrdered,
                        onIncrement = onIncrement,
                        onDecrement = onDecrement,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = VndFormatter.format(item.priceVnd),
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                        )
                        if (!item.isAvailable) {
                            Text(
                                text = stringResource(R.string.label_out_of_stock),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.Black,
                                modifier =
                                    Modifier.background(
                                            color = colorResource(R.color.orange),
                                            shape = RoundedCornerShape(50.dp),
                                        )
                                        .padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                    }

                    if (menuSyncState !is MenuSyncState.Verified) {
                        MenuSyncBanner(
                            menuSyncState = menuSyncState,
                            onRetry = onRetryMenuSync,
                            modifier = Modifier.padding(top = 12.dp, start = 16.dp, end = 16.dp),
                        )
                    }

                    if (addToCartNoticeResId != null) {
                        NoticeBanner(
                            text = stringResource(addToCartNoticeResId),
                            modifier = Modifier.padding(top = 12.dp, start = 16.dp, end = 16.dp),
                        )
                    }

                    if (!item.isAvailable) {
                        NoticeBanner(
                            text = stringResource(R.string.detail_out_of_stock_notice),
                            modifier = Modifier.padding(top = 12.dp, start = 16.dp, end = 16.dp),
                        )
                    }

                    when (storeSettingsState) {
                        is StoreSettingsUiState.Success -> {
                            if (
                                item.isAvailable && !storeSettingsState.settings.isAcceptingOrders
                            ) {
                                NoticeBanner(
                                    text = stringResource(R.string.detail_store_paused_notice),
                                    modifier =
                                        Modifier.padding(top = 12.dp, start = 16.dp, end = 16.dp),
                                )
                            }
                        }

                        is StoreSettingsUiState.Error -> {
                            StoreSettingsErrorBanner(
                                messageResId = storeSettingsState.messageResId,
                                lastKnownAcceptingOrders =
                                    storeSettingsState.lastKnownAcceptingOrders,
                                onRetry = onRetryStoreSettings,
                                modifier = Modifier.padding(top = 12.dp, start = 16.dp, end = 16.dp),
                            )
                        }

                        is StoreSettingsUiState.Loading -> {
                            StoreSettingsLoadingBanner(
                                modifier = Modifier.padding(top = 12.dp, start = 16.dp, end = 16.dp)
                            )
                        }

                        is StoreSettingsUiState.Empty -> Unit
                    }

                    RowDetail(item)
                    DescriptionSection(
                        description = item.description,
                        storeSettingsState = storeSettingsState,
                    )
                    RecommendedList(
                        recommendedFoodsState = recommendedFoodsState,
                        onItemClick = onOpenDetail,
                        onRetry = onRetryRecommended,
                    )
                }
                val canOrderNow =
                    item.canBeOrdered &&
                        menuSyncState is MenuSyncState.Verified &&
                        !isVerifyingAddToCart
                val footerLabelResId =
                    when {
                        !item.canBeOrdered -> R.string.action_out_of_stock
                        isVerifyingAddToCart -> R.string.action_verifying_food
                        menuSyncState is MenuSyncState.Syncing -> R.string.action_syncing_menu
                        menuSyncState is MenuSyncState.Unverified ->
                            R.string.action_cannot_add_unverified
                        else -> R.string.action_add_to_cart
                    }
                FooterSection(
                    onAddToCartClick = onAddToCartClick,
                    totalPriceVnd = totalPriceVnd,
                    enabled = canOrderNow,
                    actionLabel = stringResource(footerLabelResId),
                    modifier =
                        Modifier.constrainAs(footer) {
                            bottom.linkTo(parent.bottom)
                            start.linkTo(parent.start)
                            end.linkTo(parent.end)
                        },
                )
            }
        }
    }
}

@Composable
private fun FoodDetailStatusScaffold(onBackClick: () -> Unit, content: @Composable () -> Unit) {
    Box(modifier = Modifier.fillMaxSize().background(colorResource(R.color.black2))) {
        content()
        Image(
            painter = painterResource(R.drawable.back),
            contentDescription = stringResource(R.string.cd_back),
            modifier = Modifier.padding(start = 16.dp, top = 48.dp).clickable { onBackClick() },
        )
    }
}

@Composable
private fun NoticeBanner(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        color = Color.Black,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        modifier =
            modifier
                .fillMaxWidth()
                .background(colorResource(R.color.orange), RoundedCornerShape(10.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp),
    )
}

@Preview(showBackground = true)
@Composable
private fun FoodDetailScreenPreview() {
    FoodAppTheme {
        val sampleFood =
            Food(
                id = "food_001",
                categoryId = "cat_001",
                name = "Pizza phô mai Margherita",
                description =
                    "Đế bánh mỏng giòn phủ sốt cà chua tươi, phô mai mozzarella và lá húng quế.",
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
        FoodDetailScreen(
            foodDetailState = FoodDetailUiState.Success(food = sampleFood),
            storeSettingsState =
                StoreSettingsUiState.Success(
                    StoreSettings(
                        storeName = "Love Food Kitchen",
                        address = "125 Nguyễn Thị Minh Khai, Quận 1",
                        phone = "0901234567",
                        isAcceptingOrders = true,
                        openingTime = "08:00",
                        closingTime = "22:00",
                        timezone = "Asia/Ho_Chi_Minh",
                        shippingFeeVnd = 15_000L,
                        freeShippingThresholdVnd = 150_000L,
                        minimumOrderVnd = 30_000L,
                        estimatedPreparationMinutes = 20,
                        updatedAt = 1_797_210_000_000L,
                    )
                ),
            quantity = 2,
            recommendedFoodsState = UiState.Success(listOf(sampleFood.copy(id = "food_002"))),
            onBackClick = {},
            onIncrement = {},
            onDecrement = {},
            onAddToCartClick = {},
            onOpenDetail = {},
            onRetryDetail = {},
            onRetryRecommended = {},
            onRetryStoreSettings = {},
        )
    }
}
