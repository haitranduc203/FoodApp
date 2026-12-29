package com.example.foodapp.feature.home

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
import com.example.foodapp.core.ui.components.foodAppAnimatedSelectionSurface
import com.example.foodapp.core.ui.components.foodAppPressScale
import com.example.foodapp.core.ui.components.foodAppShimmer
import com.example.foodapp.core.ui.components.rememberShimmerProgress
import com.example.foodapp.core.ui.motion.FoodAppMotionConfig
import com.example.foodapp.core.ui.motion.LocalFoodAppMotion
import com.example.foodapp.domain.model.Category

private val CategoryTileShape = RoundedCornerShape(13.dp)
private val CategoryImageShape = RoundedCornerShape(10.dp)

@Composable
fun CategoryItem(
    category: Category,
    modifier: Modifier = Modifier,
    isHighlighted: Boolean = false,
    motionConfig: FoodAppMotionConfig = LocalFoodAppMotion.current,
    baseColor: Color = colorResource(R.color.black3),
    greenColor: Color = colorResource(R.color.green),
    textColor: Color = colorResource(R.color.white),
    onItemClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val selectedFillColor = remember(greenColor) { greenColor.copy(alpha = 0.22f) }
    val selectedBorderColor = remember(greenColor) { greenColor.copy(alpha = 0.75f) }

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .foodAppPressScale(
                    interactionSource = interactionSource,
                    motionConfig = motionConfig,
                    pressedScale = 0.95f,
                )
                .clip(CategoryTileShape)
                .foodAppAnimatedSelectionSurface(
                    itemKey = category.id,
                    isSelected = isHighlighted,
                    selectedFillColor = selectedFillColor,
                    unselectedFillColor = baseColor,
                    selectedBorderColor = selectedBorderColor,
                    unselectedBorderColor = Color.Transparent,
                    cornerRadius = 13.dp,
                    borderWidth = 1.dp,
                    motionConfig = motionConfig,
                )
                .testTag("home_category_tile_${category.id}")
                .clickable(
                    interactionSource = interactionSource,
                    indication = LocalIndication.current,
                    onClick = onItemClick,
                )
                .padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        FoodAsyncImage(
            imagePath = category.imagePath,
            contentDescription = category.name,
            contentScale = ContentScale.Fit,
            modifier = Modifier.size(72.dp).clip(CategoryImageShape),
        )
        Text(
            text = category.name,
            color = textColor,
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
    highlightedCategoryId: String? = null,
    motionConfig: FoodAppMotionConfig = LocalFoodAppMotion.current,
    shimmerProgress: State<Float>? = null,
) {
    when (categoriesState) {
        is UiState.Loading -> {
            val progress = shimmerProgress ?: rememberShimmerProgress(motionConfig)
            HomeCategoriesSkeleton(
                shimmerProgress = progress,
                motionEnabled = motionConfig.isMotionEnabled,
            )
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
            val baseColor = colorResource(R.color.black3)
            val greenColor = colorResource(R.color.green)
            val textColor = colorResource(R.color.white)
            val rows = remember(categoriesState.data) { categoriesState.data.chunked(3) }
            Column(modifier = Modifier.fillMaxWidth()) {
                rows.forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        row.forEach { category ->
                            CategoryItem(
                                category = category,
                                isHighlighted = category.id == highlightedCategoryId,
                                motionConfig = motionConfig,
                                baseColor = baseColor,
                                greenColor = greenColor,
                                textColor = textColor,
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

@Composable
internal fun HomeCategoriesSkeleton(
    shimmerProgress: State<Float>,
    motionEnabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val loadingCd = stringResource(R.string.home_skeleton_loading_cd)
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .semantics { contentDescription = loadingCd }
                .testTag("home_categories_skeleton")
    ) {
        repeat(2) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                repeat(3) {
                    Box(
                        modifier =
                            Modifier.weight(1f)
                                .padding(horizontal = 6.dp)
                                .height(116.dp)
                                .foodAppShimmer(
                                    progressState = shimmerProgress,
                                    motionEnabled = motionEnabled,
                                    cornerRadius = 13.dp,
                                )
                    )
                }
            }
        }
    }
}
