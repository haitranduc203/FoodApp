package com.example.foodapp.feature.admin

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.example.foodapp.R
import com.example.foodapp.core.ui.BundledAssetFolder
import com.example.foodapp.core.ui.BundledMenuAssets
import com.example.foodapp.core.ui.components.pressScaleLayer
import com.example.foodapp.core.ui.components.rememberPressScaleState
import com.example.foodapp.core.ui.motion.FoodAppMotionDurations
import com.example.foodapp.core.ui.motion.LocalFoodAppMotion
import com.example.foodapp.domain.model.VietnameseTextNormalizer

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdminImagePickerSheet(
    folder: BundledAssetFolder,
    selectedUri: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val motionConfig = LocalFoodAppMotion.current
    val greenColor = colorResource(R.color.green)
    val allAssets = remember(context, folder) { BundledMenuAssets.listAssets(context, folder) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    val filteredAssets =
        remember(allAssets, searchQuery) {
            val q = VietnameseTextNormalizer.normalizeForSearch(searchQuery)
            if (q.isEmpty()) {
                allAssets
            } else {
                allAssets.filter { asset ->
                    VietnameseTextNormalizer.normalizeForSearch(asset.displayLabel).contains(q) ||
                        asset.fileName.lowercase().contains(q)
                }
            }
        }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colorResource(R.color.black3),
        contentColor = Color.White,
    ) {
        Column(
            modifier =
                Modifier.fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .testTag("admin_image_picker_sheet"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.admin_menu_pick_asset_title),
                color = Color.White,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
            )

            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                singleLine = true,
                placeholder = {
                    Text(
                        text = stringResource(R.string.admin_menu_pick_asset_search),
                        color = Color.White.copy(alpha = 0.55f),
                    )
                },
                colors =
                    OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        focusedBorderColor = colorResource(R.color.green),
                        unfocusedBorderColor = Color.White.copy(alpha = 0.3f),
                        cursorColor = colorResource(R.color.green),
                    ),
                modifier = Modifier.fillMaxWidth().testTag("admin_image_picker_search"),
            )

            if (filteredAssets.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.admin_menu_pick_asset_empty),
                        color = Color.White.copy(alpha = 0.7f),
                        fontSize = 14.sp,
                    )
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 104.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(max = 380.dp),
                    contentPadding = PaddingValues(bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(
                        items = filteredAssets,
                        key = { it.imageUri },
                        contentType = { "asset_option" },
                    ) { option ->
                        val isSelected = option.imageUri == selectedUri
                        val interactionSource = remember { MutableInteractionSource() }
                        val pressScale =
                            rememberPressScaleState(
                                interactionSource = interactionSource,
                                motionConfig = motionConfig,
                                pressedScale = 0.96f,
                            )
                        val borderColor by
                            animateColorAsState(
                                targetValue =
                                    if (isSelected) greenColor else Color.White.copy(alpha = 0.14f),
                                animationSpec =
                                    motionConfig.tweenSpec(
                                        durationMillis = FoodAppMotionDurations.SELECTION_MS
                                    ),
                                label = "asset_option_border",
                            )
                        Column(
                            modifier =
                                Modifier.pressScaleLayer(pressScale)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(colorResource(R.color.black2))
                                    .border(
                                        width = if (isSelected) 2.dp else 1.dp,
                                        color = borderColor,
                                        shape = RoundedCornerShape(12.dp),
                                    )
                                    .clickable(
                                        interactionSource = interactionSource,
                                        indication = null,
                                    ) {
                                        onSelect(option.imageUri)
                                    }
                                    .padding(8.dp)
                                    .testTag("admin_asset_option_${option.fileName}"),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            AsyncImage(
                                model = option.imageUri,
                                contentDescription = option.displayLabel,
                                placeholder = painterResource(R.drawable.ic_launcher_foreground),
                                error = painterResource(R.drawable.ic_launcher_foreground),
                                contentScale = ContentScale.Crop,
                                modifier =
                                    Modifier.fillMaxWidth()
                                        .aspectRatio(1f)
                                        .clip(RoundedCornerShape(8.dp)),
                            )
                            Text(
                                text = option.displayLabel,
                                color = Color.White,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}
