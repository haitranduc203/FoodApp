package com.example.foodapp.feature.fooddetail

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.constraintlayout.compose.ConstraintLayout
import com.example.foodapp.R
import com.example.foodapp.core.ui.components.FoodAsyncImage
import com.example.foodapp.domain.model.Food

@Composable
fun HeaderSection(item: Food, onBackClick: () -> Unit = {}) {
    ConstraintLayout(modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
        val (back, fav, mainImage, arc) = createRefs()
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
        FavoriteButton(
            onClick = {},
            modifier =
                Modifier.constrainAs(fav) {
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
private fun FavoriteButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Image(
        painter = painterResource(R.drawable.fav_icon),
        contentDescription = stringResource(R.string.cd_favorite),
        modifier = modifier.padding(end = 16.dp, top = 48.dp).clickable { onClick() },
    )
}
