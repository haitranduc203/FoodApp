package com.example.foodapp.feature.fooddetail

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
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
) {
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
                Modifier.width(100.dp)
                    .alpha(if (enabled) 1f else 0.45f)
                    .background(
                        shape = RoundedCornerShape(100.dp),
                        color = colorResource(R.color.black3),
                    )
        ) {
            val (plusCartBtn, minusCartBtn, numberItemText) = createRefs()
            Text(
                text = "$quantity",
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                modifier =
                    Modifier.size(28.dp).wrapContentSize(Alignment.Center).constrainAs(
                        numberItemText
                    ) {
                        top.linkTo(parent.top)
                        bottom.linkTo(parent.bottom)
                        start.linkTo(parent.start)
                        end.linkTo(parent.end)
                    },
            )
            val canIncrement = enabled && quantity < CartRules.MAX_LINE_QUANTITY
            val canDecrement = enabled && quantity > CartRules.MIN_LINE_QUANTITY
            val incrementLabel = stringResource(R.string.cd_increase_quantity)
            val decrementLabel = stringResource(R.string.cd_decrease_quantity)
            Box(
                modifier =
                    Modifier.padding(2.dp)
                        .size(28.dp)
                        .background(
                            color = if (canIncrement) colorResource(R.color.green) else Color.Gray,
                            RoundedCornerShape(100.dp),
                        )
                        .constrainAs(plusCartBtn) {
                            end.linkTo(parent.end)
                            top.linkTo(parent.top)
                            bottom.linkTo(parent.bottom)
                        }
                        .semantics { contentDescription = incrementLabel }
                        .clickable(enabled = canIncrement, role = Role.Button) { onIncrement() }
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
                        .size(28.dp)
                        .background(
                            color = if (canDecrement) colorResource(R.color.green) else Color.Gray,
                            RoundedCornerShape(100.dp),
                        )
                        .constrainAs(minusCartBtn) {
                            start.linkTo(parent.start)
                            top.linkTo(parent.top)
                            bottom.linkTo(parent.bottom)
                        }
                        .semantics { contentDescription = decrementLabel }
                        .clickable(enabled = canDecrement, role = Role.Button) { onDecrement() }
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
