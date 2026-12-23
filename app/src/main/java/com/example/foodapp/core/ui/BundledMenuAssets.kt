package com.example.foodapp.core.ui

import android.content.Context
import com.example.foodapp.data.mapper.FoodMenuMapper

enum class BundledAssetFolder(val folderName: String) {
    CATEGORY("category"),
    FOOD("food"),
}

data class BundledAssetOption(val fileName: String, val displayLabel: String, val imageUri: String)

object BundledMenuAssets {
    private val IMAGE_EXTENSIONS = setOf("png", "jpg", "jpeg", "webp")

    fun listAssets(context: Context, folder: BundledAssetFolder): List<BundledAssetOption> {
        val rawFiles =
            runCatching { context.assets.list(folder.folderName)?.toList().orEmpty() }
                .getOrDefault(emptyList())
        return rawFiles
            .filter { file ->
                val ext = file.substringAfterLast('.', "").lowercase()
                ext in IMAGE_EXTENSIONS
            }
            .sortedBy { it.lowercase() }
            .mapNotNull { file ->
                val rawUri = "file:///android_asset/${folder.folderName}/$file"
                val safeUri =
                    FoodMenuMapper.normalizeSafeImagePath(rawUri) ?: return@mapNotNull null
                val label =
                    file
                        .substringBeforeLast('.')
                        .replace('_', ' ')
                        .replace('-', ' ')
                        .trim()
                        .ifEmpty { file }
                BundledAssetOption(fileName = file, displayLabel = label, imageUri = safeUri)
            }
    }
}
