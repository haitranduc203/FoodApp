package com.example.foodapp.feature.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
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
import com.example.foodapp.domain.model.Category

@Composable
fun CategoryItem(category: Category, modifier: Modifier = Modifier, onItemClick: () -> Unit) {
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .background(
                    color = colorResource(R.color.black3),
                    shape = RoundedCornerShape(13.dp),
                )
                .clip(RoundedCornerShape(13.dp))
                .clickable(onClick = onItemClick)
                .padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        FoodAsyncImage(
            imagePath = category.imagePath,
            contentDescription = category.name,
            contentScale = ContentScale.Fit,
            modifier = Modifier.size(72.dp).clip(RoundedCornerShape(10.dp)),
        )
        Text(
            text = category.name,
            color = colorResource(R.color.white),
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 2,
            minLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

@Composable
fun CategorySection(
    categoriesState: UiState<List<Category>>,
    onCategoryClick: (Category) -> Unit,
    onRetry: () -> Unit,
) {
    when (categoriesState) {
        is UiState.Loading -> {
            LoadingStateView(modifier = Modifier.fillMaxWidth().height(350.dp))
        }

        is UiState.Empty -> {
            EmptyStateView(
                message = stringResource(R.string.empty_categories),
                modifier = Modifier.fillMaxWidth().height(140.dp),
            )
        }

        is UiState.Error -> {
            ErrorStateView(
                message = stringResource(categoriesState.messageResId),
                onRetry = onRetry,
                modifier = Modifier.fillMaxWidth().height(160.dp),
            )
        }

        is UiState.Success -> {
            val rows = categoriesState.data.chunked(3)
            Column(modifier = Modifier.fillMaxWidth()) {
                rows.forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        row.forEach { category ->
                            CategoryItem(
                                category = category,
                                modifier = Modifier.weight(1f).padding(horizontal = 6.dp),
                                onItemClick = { onCategoryClick(category) },
                            )
                        }
                        if (row.size < 3) {
                            repeat(3 - row.size) {
                                Spacer(modifier = Modifier.weight(1f).padding(horizontal = 6.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}
