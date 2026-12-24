package com.example.foodapp.feature.fooddetail

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.unit.dp
import androidx.constraintlayout.compose.ConstraintLayout
import com.example.foodapp.R
import com.example.foodapp.core.ui.components.CartBadgeBox
import com.example.foodapp.core.ui.components.FoodAsyncImage
import com.example.foodapp.domain.model.Food

@Composable
fun HeaderSection(
    item: Food,
    onBackClick: () -> Unit = {},
    cartBadgeCount: Int = 0,
    onOpenCart: () -> Unit = {},
    isFavorite: Boolean = false,
    isFavoriteBusy: Boolean = false,
    onFavoriteClick: () -> Unit = {},
) {
    ConstraintLayout(modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
        val (back, favBtn, cartBtn, mainImage, arc) = createRefs()
        FoodAsyncImage(
            imagePath = item.imagePath,
            contentDescription = item.name,
            contentScale = ContentScale.Crop,
            modifier =
                Modifier.fillMaxWidth()
                    .height(380.dp)
                    .clip(RoundedCornerShape(bottomStart = 30.dp, bottomEnd = 30.dp))
                    .constrainAs(mainImage) {
                        top.linkTo(parent.top)
                        start.linkTo(parent.start)
                        end.linkTo(parent.end)
                    },
        )

        BackButton(
            onClick = onBackClick,
            modifier =
                Modifier.constrainAs(back) {
                    top.linkTo(parent.top)
                    start.linkTo(parent.start)
                },
        )
        DetailFavoriteButton(
            isFavorite = isFavorite,
            isFavoriteBusy = isFavoriteBusy,
            onClick = onFavoriteClick,
            modifier =
                Modifier.constrainAs(favBtn) {
                    top.linkTo(parent.top)
                    end.linkTo(cartBtn.start)
                },
        )
        DetailCartButton(
            cartBadgeCount = cartBadgeCount,
            onClick = onOpenCart,
            modifier =
                Modifier.constrainAs(cartBtn) {
                    top.linkTo(parent.top)
                    end.linkTo(parent.end)
                },
        )

        Image(
            painter = painterResource(R.drawable.arc),
            contentDescription = null,
            modifier =
                Modifier.constrainAs(arc) {
                    bottom.linkTo(parent.bottom)
                    start.linkTo(parent.start)
                    end.linkTo(parent.end)
                },
        )
    }
}

@Composable
private fun BackButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Image(
        painter = painterResource(R.drawable.back),
        contentDescription = stringResource(R.string.cd_back),
        modifier = modifier.padding(start = 16.dp, top = 48.dp).clickable { onClick() },
    )
}

@Composable
private fun DetailFavoriteButton(
    isFavorite: Boolean,
    isFavoriteBusy: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val description =
        stringResource(if (isFavorite) R.string.cd_favorite_remove else R.string.cd_favorite_add)
    Box(
        contentAlignment = Alignment.Center,
        modifier =
            modifier
                .padding(end = 6.dp, top = 48.dp)
                .size(48.dp)
                .semantics(mergeDescendants = true) { contentDescription = description }
                .testTag("detail_favorite_button")
                .clickable(enabled = !isFavoriteBusy, role = Role.Button, onClick = onClick),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier =
                Modifier.size(40.dp)
                    .background(
                        color = colorResource(R.color.black3).copy(alpha = 0.88f),
                        shape = CircleShape,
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

@Composable
private fun DetailCartButton(
    cartBadgeCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cartDescription =
        if (cartBadgeCount > 0) {
            stringResource(R.string.cd_cart_with_count, cartBadgeCount)
        } else {
            stringResource(R.string.cd_cart_empty)
        }
    Box(
        contentAlignment = Alignment.Center,
        modifier =
            modifier
                .padding(end = 16.dp, top = 48.dp)
                .size(48.dp)
                .semantics(mergeDescendants = true) { contentDescription = cartDescription }
                .testTag("detail_cart_button")
                .clickable(role = Role.Button, onClick = onClick),
    ) {
        CartBadgeBox(totalQuantity = cartBadgeCount) {
            Box(
                contentAlignment = Alignment.Center,
                modifier =
                    Modifier.size(40.dp)
                        .background(
                            color = colorResource(R.color.black3).copy(alpha = 0.88f),
                            shape = CircleShape,
                        ),
            ) {
                Image(
                    painter = painterResource(R.drawable.btn_2),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}
