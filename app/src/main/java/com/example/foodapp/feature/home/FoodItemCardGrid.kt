package com.example.foodapp.feature.home

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.foodapp.R
import com.example.foodapp.core.ui.VndFormatter
import com.example.foodapp.core.ui.components.FoodAsyncImage
import com.example.foodapp.core.ui.components.foodAppFavoriteBounce
import com.example.foodapp.core.ui.components.foodAppPressScale
import com.example.foodapp.core.ui.motion.FoodAppMotionConfig
import com.example.foodapp.core.ui.motion.LocalFoodAppMotion
import com.example.foodapp.core.ui.motion.foodAppSharedFoodImage
import com.example.foodapp.core.ui.theme.FoodAppTheme
import com.example.foodapp.domain.model.Food
import java.util.Locale

private val FoodCardShape = RoundedCornerShape(14.dp)
private val FoodImageShape = RoundedCornerShape(10.dp)
private val FavoriteActiveTint = Color(0xFFFF5252)

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun FoodItemCardGrid(
    item: Food,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isFavorite: Boolean = false,
    isFavoriteBusy: Boolean = false,
    motionConfig: FoodAppMotionConfig = LocalFoodAppMotion.current,
    cardBackgroundColor: Color = colorResource(R.color.black3),
    textColor: Color = colorResource(R.color.white),
    starPainter: Painter = painterResource(R.drawable.star),
    timePainter: Painter = painterResource(R.drawable.time),
    favAddCd: String = stringResource(R.string.cd_favorite_add),
    favRemoveCd: String = stringResource(R.string.cd_favorite_remove),
    sharedTransitionScope: SharedTransitionScope? = null,
    animatedVisibilityScope: AnimatedVisibilityScope? = null,
    onToggleFavorite: (() -> Unit)? = null,
) {
    val cardInteraction = remember { MutableInteractionSource() }
    val formattedPrice = remember(item.priceVnd) { VndFormatter.format(item.priceVnd) }
    val formattedRating =
        remember(item.rating) { item.rating?.let { String.format(Locale.US, "%.1f", it) } }

    Column(
        modifier =
            modifier
                .padding(4.dp)
                .fillMaxWidth()
                .foodAppPressScale(
                    interactionSource = cardInteraction,
                    motionConfig = motionConfig,
                    pressedScale = 0.97f,
                )
                .background(cardBackgroundColor, shape = FoodCardShape)
                .clip(FoodCardShape)
                .clickable(
                    interactionSource = cardInteraction,
                    indication = LocalIndication.current,
                    onClick = onClick,
                ),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(modifier = Modifier.fillMaxWidth().height(110.dp)) {
            FoodAsyncImage(
                imagePath = item.imagePath,
                contentDescription = item.name,
                modifier =
                    Modifier.fillMaxWidth()
                        .height(110.dp)
                        .foodAppSharedFoodImage(
                            foodId = item.id,
                            imagePath = item.imagePath,
                            sharedTransitionScope = sharedTransitionScope,
                            animatedVisibilityScope = animatedVisibilityScope,
                            motionConfig = motionConfig,
                            deferUntilVisible = true,
                        )
                        .clip(FoodImageShape),
                contentScale = ContentScale.Crop,
            )
            if (onToggleFavorite != null) {
                FoodCardFavoriteButton(
                    itemId = item.id,
                    isFavorite = isFavorite,
                    isFavoriteBusy = isFavoriteBusy,
                    motionConfig = motionConfig,
                    badgeBgColor = cardBackgroundColor,
                    favDesc = if (isFavorite) favRemoveCd else favAddCd,
                    onToggleFavorite = onToggleFavorite,
                    modifier = Modifier.align(Alignment.TopEnd).padding(2.dp),
                )
            }
        }
        Text(
            text = item.name,
            color = textColor,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp, start = 8.dp, end = 8.dp),
        )
        if (formattedRating != null) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 5.dp, start = 8.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Image(
                    painter = starPainter,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = formattedRating,
                    color = textColor,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(start = 4.dp),
                )
            }
        }
        Row(
            modifier =
                Modifier.fillMaxWidth()
                    .padding(top = 6.dp, bottom = 8.dp, start = 8.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = formattedPrice,
                color = textColor,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (item.preparationTimeMinutes > 0) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(start = 4.dp),
                ) {
                    Image(
                        painter = timePainter,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text =
                            stringResource(
                                R.string.label_minutes_format,
                                item.preparationTimeMinutes,
                            ),
                        color = textColor.copy(alpha = 0.85f),
                        fontSize = 12.sp,
                        maxLines = 1,
                        modifier = Modifier.padding(start = 3.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun FoodCardFavoriteButton(
    itemId: String,
    isFavorite: Boolean,
    isFavoriteBusy: Boolean,
    motionConfig: FoodAppMotionConfig,
    badgeBgColor: Color,
    favDesc: String,
    onToggleFavorite: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val baseTint = if (isFavorite) FavoriteActiveTint else Color.White
    val favTint = if (isFavoriteBusy) baseTint.copy(alpha = 0.6f) else baseTint

    Box(
        contentAlignment = Alignment.Center,
        modifier =
            modifier
                .size(44.dp)
                .semantics(mergeDescendants = true) { contentDescription = favDesc }
                .testTag("home_favorite_btn_$itemId")
                .clickable(
                    enabled = !isFavoriteBusy,
                    role = Role.Button,
                    onClick = onToggleFavorite,
                ),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier =
                Modifier.size(34.dp).clip(CircleShape).background(badgeBgColor.copy(alpha = 0.86f)),
        ) {
            Icon(
                imageVector =
                    if (isFavorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                contentDescription = null,
                tint = favTint,
                modifier =
                    Modifier.size(18.dp)
                        .foodAppFavoriteBounce(
                            itemId = itemId,
                            isFavorite = isFavorite,
                            motionConfig = motionConfig,
                        ),
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun FoodItemCardGridPreview() {
    FoodAppTheme {
        FoodItemCardGrid(
            item =
                Food(
                    id = "food_001",
                    categoryId = "cat_001",
                    name = "Pizza phô mai Margherita",
                    description = "Pizza phô mai mozzarella thơm ngon.",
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
                ),
            onClick = {},
            onToggleFavorite = {},
        )
    }
}
