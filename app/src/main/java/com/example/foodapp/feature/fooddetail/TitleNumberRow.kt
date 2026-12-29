package com.example.foodapp.feature.fooddetail

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.constraintlayout.compose.ConstraintLayout
import com.example.foodapp.R
import com.example.foodapp.core.ui.components.FoodAppAnimatedCountText
import com.example.foodapp.core.ui.components.foodAppPressScale
import com.example.foodapp.core.ui.motion.FoodAppMotionConfig
import com.example.foodapp.core.ui.motion.FoodAppMotionDurations
import com.example.foodapp.core.ui.motion.LocalFoodAppMotion
import com.example.foodapp.domain.model.CartRules
import com.example.foodapp.domain.model.Food

@Composable
fun TitleNumberRow(
    item: Food,
    quantity: Int,
    onIncrement: () -> Unit,
    onDecrement: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    motionConfig: FoodAppMotionConfig = LocalFoodAppMotion.current,
) {
    val greenColor = colorResource(R.color.green)
    val canIncrement = enabled && quantity < CartRules.MAX_LINE_QUANTITY
    val canDecrement = enabled && quantity > CartRules.MIN_LINE_QUANTITY
    val incBg by
        animateColorAsState(
            targetValue = if (canIncrement) greenColor else Color.Gray,
            animationSpec =
                motionConfig.tweenSpec(durationMillis = FoodAppMotionDurations.PRESS_FEEDBACK_MS),
            label = "detail_inc_bg",
        )
    val decBg by
        animateColorAsState(
            targetValue = if (canDecrement) greenColor else Color.Gray,
            animationSpec =
                motionConfig.tweenSpec(durationMillis = FoodAppMotionDurations.PRESS_FEEDBACK_MS),
            label = "detail_dec_bg",
        )
    val incInteraction = remember { MutableInteractionSource() }
    val decInteraction = remember { MutableInteractionSource() }

    Row(
        modifier = modifier.fillMaxWidth().padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = item.name,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            color = Color.White,
            modifier = Modifier.weight(1f).padding(end = 8.dp),
        )
        ConstraintLayout(
            modifier =
                Modifier.width(108.dp)
                    .alpha(if (enabled) 1f else 0.45f)
                    .background(
                        shape = RoundedCornerShape(100.dp),
                        color = colorResource(R.color.black3),
                    )
                    .padding(vertical = 2.dp)
        ) {
            val (plusCartBtn, minusCartBtn, numberItemText) = createRefs()
            FoodAppAnimatedCountText(
                count = quantity,
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                motionConfig = motionConfig,
                modifier =
                    Modifier.size(32.dp)
                        .wrapContentSize(Alignment.Center)
                        .testTag("detail_quantity_value")
                        .constrainAs(numberItemText) {
                            top.linkTo(parent.top)
                            bottom.linkTo(parent.bottom)
                            start.linkTo(parent.start)
                            end.linkTo(parent.end)
                        },
            )
            val incrementLabel = stringResource(R.string.cd_increase_quantity)
            val decrementLabel = stringResource(R.string.cd_decrease_quantity)
            Box(
                modifier =
                    Modifier.padding(2.dp)
                        .size(32.dp)
                        .foodAppPressScale(
                            interactionSource = incInteraction,
                            motionConfig = motionConfig,
                            pressedScale = 0.88f,
                        )
                        .background(color = incBg, shape = RoundedCornerShape(100.dp))
                        .constrainAs(plusCartBtn) {
                            end.linkTo(parent.end)
                            top.linkTo(parent.top)
                            bottom.linkTo(parent.bottom)
                        }
                        .semantics { contentDescription = incrementLabel }
                        .testTag("detail_increment_button")
                        .clickable(
                            interactionSource = incInteraction,
                            indication = LocalIndication.current,
                            enabled = canIncrement,
                            role = Role.Button,
                            onClick = onIncrement,
                        )
            ) {
                Text(
                    text = "+",
                    color = Color.Black,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.Center),
                    textAlign = TextAlign.Center,
                )
            }

            Box(
                modifier =
                    Modifier.padding(2.dp)
                        .size(32.dp)
                        .foodAppPressScale(
                            interactionSource = decInteraction,
                            motionConfig = motionConfig,
                            pressedScale = 0.88f,
                        )
                        .background(color = decBg, shape = RoundedCornerShape(100.dp))
                        .constrainAs(minusCartBtn) {
                            start.linkTo(parent.start)
                            top.linkTo(parent.top)
                            bottom.linkTo(parent.bottom)
                        }
                        .semantics { contentDescription = decrementLabel }
                        .testTag("detail_decrement_button")
                        .clickable(
                            interactionSource = decInteraction,
                            indication = LocalIndication.current,
                            enabled = canDecrement,
                            role = Role.Button,
                            onClick = onDecrement,
                        )
            ) {
                Text(
                    text = "-",
                    color = Color.Black,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.Center),
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}
