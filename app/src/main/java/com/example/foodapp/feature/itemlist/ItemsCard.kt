package com.example.foodapp.feature.itemlist

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Text
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.foodapp.R
import com.example.foodapp.core.ui.VndFormatter
import com.example.foodapp.core.ui.components.FoodAsyncImage
import com.example.foodapp.core.ui.components.foodAppPressScale
import com.example.foodapp.core.ui.motion.FoodAppMotionConfig
import com.example.foodapp.core.ui.motion.LocalFoodAppMotion
import com.example.foodapp.core.ui.motion.LocalNavAnimatedVisibilityScope
import com.example.foodapp.core.ui.motion.LocalSharedTransitionScope
import com.example.foodapp.core.ui.motion.foodAppSharedFoodImage
import com.example.foodapp.domain.model.Food
import java.util.Locale

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun ItemsList(items: List<Food>, onItemClick: (Food) -> Unit) {
    val motionConfig = LocalFoodAppMotion.current
    val sharedTransitionScope = LocalSharedTransitionScope.current
    val animatedVisibilityScope = LocalNavAnimatedVisibilityScope.current
    LazyColumn(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        items(items = items, key = { item -> item.id }, contentType = { "food_list_item" }) { item
            ->
            FoodListItemCard(
                item = item,
                motionConfig = motionConfig,
                sharedTransitionScope = sharedTransitionScope,
                animatedVisibilityScope = animatedVisibilityScope,
                onItemClick = { onItemClick(item) },
            )
        }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun FoodListItemCard(
    item: Food,
    onItemClick: () -> Unit,
    motionConfig: FoodAppMotionConfig = LocalFoodAppMotion.current,
    sharedTransitionScope: SharedTransitionScope? = null,
    animatedVisibilityScope: AnimatedVisibilityScope? = null,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Row(
        modifier =
            Modifier.padding(vertical = 8.dp)
                .fillMaxWidth()
                .foodAppPressScale(
                    interactionSource = interactionSource,
                    motionConfig = motionConfig,
                    pressedScale = 0.98f,
                )
                .background(colorResource(R.color.black3), shape = RoundedCornerShape(10.dp))
                .clip(RoundedCornerShape(10.dp))
                .wrapContentHeight()
                .clickable(
                    interactionSource = interactionSource,
                    indication = LocalIndication.current,
                    onClick = onItemClick,
                )
    ) {
        FoodImage(
            item = item,
            motionConfig = motionConfig,
            sharedTransitionScope = sharedTransitionScope,
            animatedVisibilityScope = animatedVisibilityScope,
        )
        FoodDetail(item = item)
    }
}

@Composable
fun RowScope.FoodDetail(item: Food) {
    Column(modifier = Modifier.padding(start = 10.dp, end = 8.dp).fillMaxWidth().weight(1f)) {
        Text(
            text = item.name,
            color = colorResource(R.color.white),
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 8.dp),
        )
        TimingRow(item.preparationTimeMinutes)
        if (item.rating != null) {
            RatingBarRow(item.rating)
        }
        PriceRow(priceVnd = item.priceVnd, canBeOrdered = item.canBeOrdered)
    }
}

@Composable
fun PriceRow(priceVnd: Long, canBeOrdered: Boolean) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(top = 8.dp, bottom = 8.dp),
    ) {
        Text(
            text = VndFormatter.format(priceVnd),
            color = Color.White,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        if (canBeOrdered) {
            Text(
                text = stringResource(R.string.action_add_short),
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                modifier =
                    Modifier.background(
                            color = colorResource(R.color.green),
                            shape = RoundedCornerShape(50.dp),
                        )
                        .padding(horizontal = 10.dp, vertical = 4.dp),
            )
        } else {
            Text(
                text = stringResource(R.string.label_out_of_stock),
                color = Color.Black,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                modifier =
                    Modifier.background(
                            color = colorResource(R.color.orange),
                            shape = RoundedCornerShape(50.dp),
                        )
                        .padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
fun RatingBarRow(rating: Double) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
        Image(
            painter = painterResource(R.drawable.star),
            contentDescription = null,
            modifier = Modifier.padding(end = 6.dp),
        )
        Text(
            text = String.format(Locale.US, "%.1f", rating),
            color = Color.White,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
fun TimingRow(preparationTimeMinutes: Int) {
    Row(modifier = Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Image(
            painter = painterResource(R.drawable.time),
            contentDescription = null,
            modifier = Modifier.padding(end = 6.dp),
        )
        Text(
            text = stringResource(R.string.label_minutes_format, preparationTimeMinutes),
            color = Color.White,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun FoodImage(
    item: Food,
    motionConfig: FoodAppMotionConfig = LocalFoodAppMotion.current,
    sharedTransitionScope: SharedTransitionScope? = null,
    animatedVisibilityScope: AnimatedVisibilityScope? = null,
) {
    FoodAsyncImage(
        imagePath = item.imagePath,
        contentDescription = item.name,
        modifier =
            Modifier.size(125.dp)
                .foodAppSharedFoodImage(
                    foodId = item.id,
                    imagePath = item.imagePath,
                    sharedTransitionScope = sharedTransitionScope,
                    animatedVisibilityScope = animatedVisibilityScope,
                    motionConfig = motionConfig,
                    deferUntilVisible = true,
                )
                .clip(RoundedCornerShape(10.dp))
                .alpha(if (item.canBeOrdered) 1f else 0.55f),
        contentScale = ContentScale.Crop,
    )
}
