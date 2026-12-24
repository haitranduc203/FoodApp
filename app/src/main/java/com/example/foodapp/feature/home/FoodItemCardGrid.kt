package com.example.foodapp.feature.home

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
import com.example.foodapp.core.ui.theme.FoodAppTheme
import com.example.foodapp.domain.model.Food
import java.util.Locale

@Composable
fun FoodItemCardGrid(
    item: Food,
    onClick: () -> Unit,
    isFavorite: Boolean = false,
    isFavoriteBusy: Boolean = false,
    onToggleFavorite: (() -> Unit)? = null,
) {
    Column(
        modifier =
            Modifier.padding(4.dp)
                .fillMaxWidth()
                .background(colorResource(R.color.black3), shape = RoundedCornerShape(14.dp))
                .clip(RoundedCornerShape(14.dp))
                .clickable { onClick() },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(modifier = Modifier.fillMaxWidth().height(110.dp)) {
            FoodAsyncImage(
                imagePath = item.imagePath,
                contentDescription = item.name,
                modifier = Modifier.fillMaxWidth().height(110.dp).clip(RoundedCornerShape(10.dp)),
                contentScale = ContentScale.Crop,
            )
            if (onToggleFavorite != null) {
                val favDesc =
                    stringResource(
                        if (isFavorite) R.string.cd_favorite_remove else R.string.cd_favorite_add
                    )
                Box(
                    contentAlignment = Alignment.Center,
                    modifier =
                        Modifier.align(Alignment.TopEnd)
                            .padding(6.dp)
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(colorResource(R.color.black3).copy(alpha = 0.85f))
                            .semantics(mergeDescendants = true) { contentDescription = favDesc }
                            .testTag("home_favorite_btn_${item.id}")
                            .clickable(
                                enabled = !isFavoriteBusy,
                                role = Role.Button,
                                onClick = onToggleFavorite,
                            ),
                ) {
                    Icon(
                        imageVector =
                            if (isFavorite) Icons.Filled.Favorite
                            else Icons.Outlined.FavoriteBorder,
                        contentDescription = null,
                        tint = if (isFavorite) Color(0xFFFF5252) else Color.White,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
        Text(
            text = item.name,
            color = colorResource(R.color.white),
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp, start = 8.dp, end = 8.dp),
        )
        if (item.rating != null) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 5.dp, start = 8.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Image(
                    painter = painterResource(R.drawable.star),
                    contentDescription = null,
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    text = String.format(Locale.US, "%.1f", item.rating),
                    color = Color.White,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(start = 2.dp),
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
                text = VndFormatter.format(item.priceVnd),
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Image(
                    painter = painterResource(R.drawable.time),
                    contentDescription = null,
                    modifier = Modifier.size(13.dp),
                )
                Text(
                    text =
                        stringResource(R.string.label_minutes_format, item.preparationTimeMinutes),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(start = 2.dp),
                    color = Color.White,
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
fun FoodItemCardGridPreview() {
    FoodAppTheme {
        FoodItemCardGrid(
            item =
                Food(
                    id = "food_001",
                    categoryId = "cat_001",
                    name = "Pizza phô mai Margherita",
                    description = "Đế bánh mỏng giòn phủ phô mai mozzarella.",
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
        )
    }
}
