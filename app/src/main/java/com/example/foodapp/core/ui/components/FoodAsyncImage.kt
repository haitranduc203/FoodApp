package com.example.foodapp.core.ui.components

import android.content.Context
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.example.foodapp.BuildConfig
import com.example.foodapp.R
import com.example.foodapp.core.ui.motion.LocalFoodAppMotion
import com.example.foodapp.data.mapper.FoodMenuMapper
import java.net.URI

private const val TAG = "FoodAsyncImage"

internal fun foodImageSharedCacheKey(safeUri: String): String = "food_shared_img_$safeUri"

internal fun isFoodImageInMemoryCache(context: Context, cacheKey: String): Boolean =
    SingletonImageLoader.get(context).memoryCache?.get(MemoryCache.Key(cacheKey)) != null

@Composable
fun FoodAsyncImage(
    imagePath: String?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    memoryCacheKey: String? = null,
    placeholderMemoryCacheKey: String? = null,
    disableCrossfade: Boolean = false,
    onImageReadyChanged: ((Boolean) -> Unit)? = null,
) {
    val context = LocalContext.current
    val isMotionEnabled = LocalFoodAppMotion.current.isMotionEnabled
    val safeUri = remember(imagePath) { FoodMenuMapper.normalizeSafeImagePath(imagePath) }
    val enableCrossfade = isMotionEnabled && !disableCrossfade
    val request =
        remember(context, safeUri, enableCrossfade, memoryCacheKey, placeholderMemoryCacheKey) {
            ImageRequest.Builder(context)
                .data(safeUri)
                .crossfade(enableCrossfade)
                .apply {
                    if (memoryCacheKey != null) {
                        memoryCacheKey(memoryCacheKey)
                    }
                    if (placeholderMemoryCacheKey != null) {
                        placeholderMemoryCacheKey(placeholderMemoryCacheKey)
                    }
                }
                .build()
        }
    val placeholderPainter = painterResource(R.drawable.ic_food_placeholder)
    val latestOnImageReadyChanged by rememberUpdatedState(onImageReadyChanged)

    AsyncImage(
        model = request,
        contentDescription = contentDescription,
        placeholder = placeholderPainter,
        error = placeholderPainter,
        fallback = placeholderPainter,
        contentScale = contentScale,
        onLoading = { state ->
            val hasCachedPlaceholder =
                placeholderMemoryCacheKey != null &&
                    state.painter != null &&
                    state.painter != placeholderPainter
            latestOnImageReadyChanged?.invoke(hasCachedPlaceholder)
        },
        onSuccess = { state ->
            latestOnImageReadyChanged?.invoke(true)
            if (BuildConfig.DEBUG) {
                Log.d(
                    TAG,
                    FoodImageDebugLogFormatter.formatSuccessLog(
                        rawUri = safeUri,
                        dataSourceName = state.result.dataSource.toString(),
                        width = state.result.image.width,
                        height = state.result.image.height,
                    ),
                )
            }
        },
        onError = { state ->
            latestOnImageReadyChanged?.invoke(false)
            if (BuildConfig.DEBUG) {
                Log.w(
                    TAG,
                    FoodImageDebugLogFormatter.formatErrorLog(
                        rawUri = safeUri,
                        throwable = state.result.throwable,
                    ),
                )
            }
        },
        modifier = modifier,
    )
}

/**
 * Pure, independently testable sanitizer for debug-only image load diagnostics.
 *
 * Never echoes raw URLs, userinfo (`user:pass@`), URL paths (which may embed tokens/signatures),
 * query strings, fragments, unparseable inputs, or exception messages. Emits only structured
 * non-sensitive fields (`source`, `scheme`, validated `host`, dimensions, and error class name).
 */
internal object FoodImageDebugLogFormatter {
    private const val ANDROID_ASSET_PREFIX = "file:///android_asset/"
    private val SAFE_SCHEME_REGEX = Regex("^[a-z][a-z0-9+.-]{0,15}$")
    private val SAFE_HOST_REGEX =
        Regex("^[a-z0-9](?:[a-z0-9-]*[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]*[a-z0-9])?)*$")
    private val SAFE_IPV6_HOST_REGEX = Regex("^\\[[0-9a-f:]+\\]$")

    fun summarizeSourceForDebugLog(rawUri: String?): String {
        val trimmed = rawUri?.trim()
        if (trimmed.isNullOrEmpty()) return "source=none"
        if (trimmed.any { it.code < 0x20 || it.code == 0x7F }) {
            return "source=invalid"
        }

        if (trimmed.startsWith(ANDROID_ASSET_PREFIX)) {
            val relative = trimmed.removePrefix(ANDROID_ASSET_PREFIX)
            val isMalformedAsset =
                relative.isEmpty() ||
                    relative.contains('?') ||
                    relative.contains('#') ||
                    relative.contains('\\') ||
                    relative.split('/').any { it.isEmpty() || it == "." || it == ".." }
            return if (isMalformedAsset) {
                "source=invalid scheme=file"
            } else {
                "source=asset scheme=file"
            }
        }

        if (trimmed.any { it.isWhitespace() }) {
            return "source=invalid"
        }

        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return "source=invalid"
        val scheme = uri.scheme?.lowercase() ?: return "source=invalid"
        if (!SAFE_SCHEME_REGEX.matches(scheme)) return "source=invalid"

        return when (scheme) {
            "https",
            "http" -> summarizeNetworkUri(trimmed, scheme, uri)
            "file" -> "source=other scheme=file"
            else -> "source=other scheme=$scheme"
        }
    }

    private fun summarizeNetworkUri(trimmed: String, scheme: String, uri: URI): String {
        val schemePrefix = "$scheme://"
        if (!trimmed.startsWith(schemePrefix, ignoreCase = true)) {
            return "source=invalid scheme=$scheme"
        }
        val rawAuthority =
            trimmed.substring(schemePrefix.length).takeWhile { it != '/' && it != '?' && it != '#' }
        if (rawAuthority.isEmpty() || rawAuthority.count { it == '@' } > 1) {
            return "source=invalid scheme=$scheme"
        }
        val hostCandidate = uri.host?.lowercase()
        val hasSafeHost =
            hostCandidate != null &&
                !hostCandidate.contains("..") &&
                (SAFE_HOST_REGEX.matches(hostCandidate) ||
                    SAFE_IPV6_HOST_REGEX.matches(hostCandidate))
        if (!hasSafeHost) {
            return "source=invalid scheme=$scheme"
        }
        val hasUserInfo =
            uri.rawUserInfo != null ||
                uri.userInfo != null ||
                rawAuthority.contains('@') ||
                rawAuthority.contains("%40", ignoreCase = true)
        return if (hasUserInfo) {
            "source=network scheme=$scheme host=$hostCandidate userinfo=redacted"
        } else {
            "source=network scheme=$scheme host=$hostCandidate"
        }
    }

    fun formatSuccessLog(rawUri: String?, dataSourceName: String, width: Int, height: Int): String =
        "onSuccess dataSource=$dataSourceName size=${width}x${height} ${summarizeSourceForDebugLog(rawUri)}"

    fun formatErrorLog(rawUri: String?, throwable: Throwable): String {
        val errorType = throwable::class.java.simpleName.ifBlank { "Throwable" }
        return "onError error=$errorType ${summarizeSourceForDebugLog(rawUri)}"
    }
}
