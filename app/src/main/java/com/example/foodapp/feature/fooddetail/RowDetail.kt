package com.example.foodapp.feature.fooddetail

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.foodapp.R
import com.example.foodapp.domain.model.Food
import java.util.Locale

@Composable
fun RowDetail(item: Food, modifier: Modifier = Modifier) {
    Row(
        modifier =
            modifier
                .padding(16.dp)
                .height(45.dp)
                .fillMaxWidth()
                .background(color = colorResource(R.color.black3), RoundedCornerShape(50.dp)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Image(painter = painterResource(R.drawable.time_color), contentDescription = null)
        Text(
            text = stringResource(R.string.label_minutes_format, item.preparationTimeMinutes),
            modifier = Modifier.padding(start = 6.dp),
            fontWeight = FontWeight.Bold,
            fontSize = 14.sp,
            color = Color.White,
        )
        if (item.calories != null) {
            Spacer(modifier = Modifier.width(28.dp))
            Image(painter = painterResource(R.drawable.flame), contentDescription = null)
            Text(
                text = stringResource(R.string.label_calories_format, item.calories),
                modifier = Modifier.padding(start = 6.dp),
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                color = Color.White,
            )
        }
        if (item.rating != null) {
            Spacer(modifier = Modifier.width(28.dp))
            Image(
                painter = painterResource(R.drawable.star),
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = String.format(Locale.US, "%.1f", item.rating),
                modifier = Modifier.padding(start = 6.dp),
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                color = Color.White,
            )
        }
    }
}
