package com.example.foodapp.core.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.example.foodapp.R
import com.example.foodapp.data.mapper.FoodMenuMapper

@Composable
fun FoodAsyncImage(
    imagePath: String?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
) {
    val context = LocalContext.current
    val safeUri = remember(imagePath) { FoodMenuMapper.normalizeSafeImagePath(imagePath) }
    val request =
        remember(context, safeUri) {
            ImageRequest.Builder(context).data(safeUri).crossfade(true).build()
        }
    val placeholderPainter = painterResource(R.drawable.ic_food_placeholder)

    AsyncImage(
        model = request,
        contentDescription = contentDescription,
        placeholder = placeholderPainter,
        error = placeholderPainter,
        fallback = placeholderPainter,
        contentScale = contentScale,
        modifier = modifier,
    )
}
