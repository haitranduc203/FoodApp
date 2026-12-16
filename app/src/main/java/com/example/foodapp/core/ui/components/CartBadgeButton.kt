package com.example.foodapp.core.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.foodapp.R
import com.example.foodapp.domain.usecase.CartBadgeFormatter

/**
 * Reusable live cart badge overlay displaying total item quantity from Room:
 * - Hidden when `totalQuantity <= 0`.
 * - Displays exact count for `1..99` and `99+` for `> 99`.
 * - Preserves exact count in accessibility semantics via caller's `contentDescription`.
 */
@Composable
fun CartBadgeBox(
    totalQuantity: Int,
    modifier: Modifier = Modifier,
    badgeModifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val badgeText = CartBadgeFormatter.formatBadgeText(totalQuantity)
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        content()
        if (badgeText != null) {
            Box(
                contentAlignment = Alignment.Center,
                modifier =
                    badgeModifier
                        .align(Alignment.TopEnd)
                        .offset(x = 8.dp, y = (-4).dp)
                        .defaultMinSize(minWidth = 18.dp, minHeight = 18.dp)
                        .background(
                            color = colorResource(R.color.orange),
                            shape = RoundedCornerShape(9.dp),
                        )
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                        .semantics { contentDescription = totalQuantity.toString() },
            ) {
                Text(
                    text = badgeText,
                    color = Color.Black,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                )
            }
        }
    }
}
