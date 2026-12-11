package com.example.foodapp.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Scaffold
import androidx.compose.material.Text
import androidx.compose.material.rememberScaffoldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.foodapp.R
import com.example.foodapp.domain.FoodModel
import com.example.foodapp.viewModel.MainViewModel

@Composable
fun MainScreen(
    viewModel: MainViewModel,
    onOpenItems: (id: String, title: String) -> Unit,
    onOpenDetail: (FoodModel) -> Unit
) {
    val scaffoldState = rememberScaffoldState()
    val categories by viewModel.categories.collectAsState()
    val bestFood by viewModel.bestFood.collectAsState()
    val showCategoryLoading = categories == null
    val showBestFoodLoading = bestFood == null
    Scaffold(
        bottomBar = { MyBottomBar() },
        scaffoldState = scaffoldState
    ) { paddingValues ->
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier
                .fillMaxSize()
                .background(colorResource(R.color.black2))
                .padding(paddingValues),
            contentPadding = PaddingValues(8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item(span = { GridItemSpan(2) })
            { TopBar() }
            item(span = { GridItemSpan(2) }) {
                CategorySection(
                    categories = categories.orEmpty(),
                    showCategoryLoading = showCategoryLoading,
                    onCategoryClick = { cat -> onOpenItems(cat.Id.toString(), cat.Name) }
                )
            }
            item(
                span = { GridItemSpan(2)}){
                Text(
                    text = "Foods for you",
                    color = colorResource(R.color.white),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 16.dp, top = 16.dp)
                )
            }

            if(showBestFoodLoading){
                item(span = {GridItemSpan(2)}){
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(200.dp),
                        contentAlignment = Alignment.Center
                    ){
                        CircularProgressIndicator(color = colorResource(R.color.orange))
                    }
                }
            } else {
                val bestFoodList = bestFood.orEmpty()
                items(bestFoodList.size) { index ->
                    FoodItemCardGrid(
                        item = bestFoodList[index],
                        onClick = { onOpenDetail(bestFoodList[index]) }
                    )
                }
            }
        }
    }
}