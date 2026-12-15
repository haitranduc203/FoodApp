package com.example.foodapp.feature.fooddetail

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.foodapp.R
import com.example.foodapp.core.ui.StoreSettingsUiState
import com.example.foodapp.core.ui.VndFormatter

@Composable
fun DescriptionSection(
    description: String,
    storeSettingsState: StoreSettingsUiState = StoreSettingsUiState.Empty,
) {
    Column {
        Text(
            text = stringResource(R.string.detail_description_title),
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            color = colorResource(R.color.orange),
            modifier = Modifier.padding(horizontal = 16.dp),
        )

        Text(
            text = description,
            fontSize = 15.sp,
            color = Color.White,
            modifier = Modifier.padding(16.dp),
        )

        val shippingNotice: String? =
            when (storeSettingsState) {
                is StoreSettingsUiState.Success -> {
                    val threshold = storeSettingsState.settings.freeShippingThresholdVnd
                    if (threshold > 0L) {
                        stringResource(
                            R.string.detail_free_shipping_threshold,
                            VndFormatter.format(threshold),
                        )
                    } else {
                        stringResource(R.string.detail_free_shipping_fallback)
                    }
                }

                is StoreSettingsUiState.Empty -> {
                    stringResource(R.string.detail_free_shipping_fallback)
                }

                is StoreSettingsUiState.Loading,
                is StoreSettingsUiState.Error -> null
            }
        if (shippingNotice != null) {
            Text(
                text = shippingNotice,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = colorResource(R.color.orange),
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }

        Text(
            text = stringResource(R.string.detail_recommended_title),
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            color = Color.White,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
        )
    }
}
