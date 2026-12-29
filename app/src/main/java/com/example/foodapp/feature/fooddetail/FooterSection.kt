package com.example.foodapp.feature.fooddetail

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.foodapp.R
import com.example.foodapp.core.ui.components.FoodAppAnimatedVndText
import com.example.foodapp.core.ui.components.foodAppPressScale
import com.example.foodapp.core.ui.motion.FoodAppMotionConfig
import com.example.foodapp.core.ui.motion.FoodAppMotionDurations
import com.example.foodapp.core.ui.motion.LocalFoodAppMotion

private val FooterBarShape = RoundedCornerShape(50.dp)

@Composable
@Preview
fun FooterSection(
    modifier: Modifier = Modifier,
    onAddToCartClick: () -> Unit = {},
    totalPriceVnd: Long = 178_000L,
    enabled: Boolean = true,
    actionLabel: String? = null,
    motionConfig: FoodAppMotionConfig = LocalFoodAppMotion.current,
    onActionBoundsPlaced: ((Rect) -> Unit)? = null,
) {
    val greenColor = colorResource(R.color.green)
    val barColor by
        animateColorAsState(
            targetValue = if (enabled) greenColor else Color(0xFF555555),
            animationSpec =
                motionConfig.tweenSpec(durationMillis = FoodAppMotionDurations.SELECTION_MS),
            label = "detail_footer_bar_color",
        )
    val resolvedLabel =
        actionLabel
            ?: if (enabled) {
                stringResource(R.string.action_add_to_cart)
            } else {
                stringResource(R.string.action_out_of_stock)
            }
    val interactionSource = remember { MutableInteractionSource() }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier =
            modifier
                .padding(16.dp)
                .height(60.dp)
                .fillMaxWidth()
                .foodAppPressScale(
                    interactionSource = interactionSource,
                    motionConfig = motionConfig,
                    pressedScale = 0.97f,
                )
                .onPlaced { coords ->
                    if (coords.isAttached) {
                        onActionBoundsPlaced?.invoke(coords.boundsInRoot())
                    }
                }
                .clip(FooterBarShape)
                .background(color = barColor, shape = FooterBarShape)
                .testTag("detail_add_to_cart_bar")
                .clickable(
                    interactionSource = interactionSource,
                    indication = LocalIndication.current,
                    enabled = enabled,
                    role = Role.Button,
                    onClick = onAddToCartClick,
                )
                .padding(horizontal = 6.dp),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier =
                Modifier.height(48.dp)
                    .background(color = colorResource(R.color.white), shape = FooterBarShape)
                    .padding(horizontal = 14.dp),
        ) {
            FoodAppAnimatedVndText(
                amountVnd = totalPriceVnd,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = colorResource(R.color.black),
                textAlign = TextAlign.Center,
                maxLines = 1,
                motionConfig = motionConfig,
                modifier = Modifier.testTag("detail_footer_total_price"),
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
