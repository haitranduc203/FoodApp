package com.example.foodapp.feature.fooddetail

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.foodapp.R
import com.example.foodapp.core.ui.UiState
import com.example.foodapp.core.ui.components.EmptyStateView
import com.example.foodapp.core.ui.components.ErrorStateView
import com.example.foodapp.core.ui.components.FoodAsyncImage
import com.example.foodapp.core.ui.components.LoadingStateView
import com.example.foodapp.domain.model.Food

@Composable
fun RecommendedList(
    recommendedFoodsState: UiState<List<Food>>,
    onItemClick: (foodId: String) -> Unit,
    onRetry: () -> Unit,
) {
    when (recommendedFoodsState) {
        is UiState.Loading -> {
            LoadingStateView(
                modifier = Modifier.fillMaxWidth().height(60.dp),
                indicatorColor = Color.Yellow,
            )
        }

        is UiState.Empty -> {
            EmptyStateView(
                message = stringResource(R.string.empty_recommended_foods),
                modifier = Modifier.fillMaxWidth(),
            )
        }

        is UiState.Error -> {
            ErrorStateView(
                message = stringResource(recommendedFoodsState.messageResId),
                onRetry = onRetry,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        is UiState.Success -> {
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp),
            ) {
                items(
                    items = recommendedFoodsState.data,
                    key = { item -> item.id },
                    contentType = { "recommended_food" },
                ) { item ->
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier =
                            Modifier.width(84.dp).clip(RoundedCornerShape(10.dp)).clickable {
                                onItemClick(item.id)
                            },
                    ) {
                        FoodAsyncImage(
                            imagePath = item.imagePath,
                            contentDescription = item.name,
                            modifier = Modifier.size(76.dp).clip(RoundedCornerShape(10.dp)),
                            contentScale = ContentScale.Crop,
                        )
                        Text(
                            text = item.name,
                            color = Color.White,
                            fontSize = 11.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
            }
        }
    }
}
