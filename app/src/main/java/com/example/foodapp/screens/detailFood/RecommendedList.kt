package com.example.foodapp.screens.detailFood

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.example.foodapp.domain.FoodModel
import com.example.foodapp.viewModel.MainViewModel
import androidx.compose.runtime.remember

@Composable
fun RecommendedList(
    viewModel: MainViewModel,
    onItemClick: (FoodModel) -> Unit
) {
    val foodsLiveData = remember { viewModel.loadBestFood() }
    val foods by foodsLiveData.observeAsState()
    val isLoading = foods == null

    if(isLoading){
        Box(modifier = Modifier
            .fillMaxWidth()
            .height(50.dp),
            contentAlignment = Alignment.Center
        ){
            CircularProgressIndicator(color = Color.Yellow)
        }
    }else{
        val foodList = foods.orEmpty()
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp)
        ) {
            items(foodList.size) { index ->
                val item = foodList[index]
                AsyncImage(
                    model = item.ImagePath,
                    contentDescription = null,
                    modifier = Modifier
                        .size(70.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable{onItemClick(item)},
                    contentScale = ContentScale.Crop
                )
            }
        }
    }
}