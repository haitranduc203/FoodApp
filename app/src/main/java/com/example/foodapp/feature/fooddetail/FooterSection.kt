package com.example.foodapp.feature.fooddetail

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.foodapp.R
import com.example.foodapp.core.ui.VndFormatter

@Composable
@Preview
fun FooterSection(
    modifier: Modifier = Modifier,
    onAddToCartClick: () -> Unit = {},
    totalPriceVnd: Long = 178_000L,
    enabled: Boolean = true,
    actionLabel: String? = null,
) {
    val barColor = if (enabled) colorResource(R.color.green) else Color(0xFF555555)
    val resolvedLabel =
        actionLabel
            ?: if (enabled) {
                stringResource(R.string.action_add_to_cart)
            } else {
                stringResource(R.string.action_out_of_stock)
            }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier =
            modifier
                .padding(16.dp)
                .height(60.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(50.dp))
                .background(color = barColor, shape = RoundedCornerShape(50.dp))
                .clickable(enabled = enabled) { onAddToCartClick() }
                .padding(horizontal = 6.dp),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier =
                Modifier.height(48.dp)
                    .background(color = colorResource(R.color.white), RoundedCornerShape(50.dp))
                    .padding(horizontal = 14.dp),
        ) {
            Text(
                text = VndFormatter.format(totalPriceVnd),
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = colorResource(R.color.black),
                textAlign = TextAlign.Center,
                maxLines = 1,
            )
        }
        Text(
            text = resolvedLabel,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f),
            textAlign = TextAlign.Center,
            color = Color.White,
        )
        Image(
            painter = painterResource(R.drawable.cart),
            contentDescription = stringResource(R.string.cd_cart),
            modifier =
                Modifier.size(48.dp)
                    .background(color = colorResource(R.color.white), RoundedCornerShape(100.dp))
                    .padding(12.dp),
        )
    }
}
