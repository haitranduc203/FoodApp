package com.example.foodapp.data.mapper

import com.example.foodapp.data.remote.dto.CategoryDto
import com.example.foodapp.data.remote.dto.FoodDto
import com.example.foodapp.data.remote.dto.StoreSettingsDto
import com.example.foodapp.domain.model.Category
import com.example.foodapp.domain.model.Food
import com.example.foodapp.domain.model.StoreSettings
import java.io.ByteArrayOutputStream
import java.net.URI

class SchemaMappingException(message: String) : IllegalStateException(message)

data class MappedCollection<T>(
    val items: List<T>,
    val rawCount: Int,
    val skippedCount: Int,
    val skippedKeys: Set<String> = emptySet(),
)

object FoodMenuMapper {

    private const val ANDROID_ASSET_PREFIX = "file:///android_asset/"
    private val TIME_24H_REGEX = Regex("^([01]\\d|2[0-3]):[0-5]\\d$")
    private val FIREBASE_FORBIDDEN_KEY_CHARS = Regex("[.\$#\\[\\]/\\u0000-\\u001F\\u007F]")

    fun resolveRecordId(snapshotKey: String?, dtoId: String?): String? {
        val cleanKey = snapshotKey?.trim()?.takeIf { it.isNotEmpty() }
        val cleanDtoId = dtoId?.trim()?.takeIf { it.isNotEmpty() }

        val resolved =
            when {
                cleanDtoId == null -> cleanKey
                cleanKey == null -> cleanDtoId
                cleanDtoId != cleanKey -> return null // explicit key vs id conflict
                else -> cleanDtoId
            } ?: return null

        if (FIREBASE_FORBIDDEN_KEY_CHARS.containsMatchIn(resolved)) return null
        return resolved
    }

    fun isSafeImagePath(rawPath: String?): Boolean = normalizeSafeImagePath(rawPath) != null

    /**
     * Validates and canonicalizes an image path according to the Task 3.1/3.2 schema:
     * - `file:///android_asset/...`: preserves exact case, hyphens, and existing valid `%HH`
     *   sequences, while percent-encoding unencoded spaces/UTF-8 bytes (e.g. ` ` -> `%20`, `ñ` ->
     *   `%C3%B1`). Rejects path traversal (`..`, `.`), backslashes, query/fragment, malformed
     *   percent sequences, and control characters.
     * - `https://...`: validates scheme, non-empty host without `..`, rejects any userinfo
     *   (`user@`, `user:pass@`, encoded userinfo, or malformed authority), validates optional port
     *   (`1..65535`), and forbids control characters.
     * - Rejects `http://`, `file:///` outside `android_asset/`, `content://`, `data:`, etc.
     */
    fun normalizeSafeImagePath(rawPath: String?): String? {
        val path = rawPath?.trim() ?: return null
        if (path.isEmpty() || path.contains('\\')) return null
        if (path.any { it.code < 0x20 || it.code == 0x7F }) return null

        if (path.startsWith(ANDROID_ASSET_PREFIX)) {
            val relative = path.removePrefix(ANDROID_ASSET_PREFIX)
            if (relative.isEmpty() || relative.contains('?') || relative.contains('#')) return null
            val segments = relative.split('/')
            if (segments.any { it.isEmpty() }) return null

            val normalizedSegments = ArrayList<String>(segments.size)
            for (segment in segments) {
                val decoded = decodePercentStrict(segment) ?: return null
                if (
                    decoded.isEmpty() ||
                        decoded == "." ||
                        decoded == ".." ||
                        decoded.contains('/') ||
                        decoded.contains('\\') ||
                        decoded.any { it.code < 0x20 || it.code == 0x7F }
                ) {
                    return null
                }
                normalizedSegments.add(encodeAssetSegmentPreservingEscapes(segment))
            }
            return ANDROID_ASSET_PREFIX + normalizedSegments.joinToString("/")
        }

        if (path.startsWith("https://", ignoreCase = true)) {
            val afterScheme = path.substring("https://".length)
            val rawAuthority = afterScheme.takeWhile { it != '/' && it != '?' && it != '#' }
            if (
                rawAuthority.isEmpty() ||
                    rawAuthority.contains('@') ||
                    rawAuthority.contains('%') ||
                    rawAuthority.any { it.isWhitespace() }
            ) {
                return null
            }

            val uri = runCatching { URI(path) }.getOrNull() ?: return null
            if (
                !uri.scheme.equals("https", ignoreCase = true) ||
                    uri.rawUserInfo != null ||
                    uri.userInfo != null ||
                    uri.rawAuthority != rawAuthority
            ) {
                return null
            }

            val host = uri.host
            if (
                host.isNullOrBlank() ||
                    host.contains("..") ||
                    host.startsWith('.') ||
                    host.endsWith('.') ||
                    host.contains('@')
            ) {
                return null
            }

            val port = uri.port
            if (port != -1 && port !in 1..65535) {
                return null
            }
            val expectedAuthority = if (port == -1) host else "$host:$port"
            if (rawAuthority != expectedAuthority) {
                return null
            }
            return path
        }

        return null
    }

    private fun decodePercentStrict(segment: String): String? {
        val out = ByteArrayOutputStream(segment.length)
        var i = 0
        while (i < segment.length) {
            val ch = segment[i]
            if (ch == '%') {
                if (i + 2 >= segment.length) return null
                val hi = Character.digit(segment[i + 1], 16)
                val lo = Character.digit(segment[i + 2], 16)
                if (hi == -1 || lo == -1) return null
                out.write((hi shl 4) or lo)
                i += 3
            } else {
                val bytes = ch.toString().toByteArray(Charsets.UTF_8)
                out.write(bytes)
                i += 1
            }
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private fun encodeAssetSegmentPreservingEscapes(segment: String): String {
        val sb = StringBuilder(segment.length)
        var i = 0
        while (i < segment.length) {
            val ch = segment[i]
            if (
                ch == '%' &&
                    i + 2 < segment.length &&
                    Character.digit(segment[i + 1], 16) != -1 &&
                    Character.digit(segment[i + 2], 16) != -1
            ) {
                sb.append('%')
                sb.append(segment[i + 1].uppercaseChar())
                sb.append(segment[i + 2].uppercaseChar())
                i += 3
            } else if (isRfc3986SegmentChar(ch)) {
                sb.append(ch)
                i += 1
            } else {
                val utf8 = ch.toString().toByteArray(Charsets.UTF_8)
                for (b in utf8) {
                    val v = b.toInt() and 0xFF
                    sb.append('%')
                    sb.append(HEX_DIGITS[v ushr 4])
                    sb.append(HEX_DIGITS[v and 0x0F])
                }
                i += 1
            }
        }
        return sb.toString()
    }

    private fun isRfc3986SegmentChar(ch: Char): Boolean {
        return ch in 'A'..'Z' ||
            ch in 'a'..'z' ||
            ch in '0'..'9' ||
            ch == '-' ||
            ch == '.' ||
            ch == '_' ||
            ch == '~' ||
            ch == '!' ||
            ch == '$' ||
            ch == '&' ||
            ch == '\'' ||
            ch == '(' ||
            ch == ')' ||
            ch == '*' ||
            ch == '+' ||
            ch == ',' ||
            ch == ';' ||
            ch == '=' ||
            ch == ':' ||
            ch == '@'
    }

    private val HEX_DIGITS =
        charArrayOf('0', '1', '2', '3', '4', '5', '6', '7', '8', '9', 'A', 'B', 'C', 'D', 'E', 'F')

    fun mapCategory(snapshotKey: String?, dto: CategoryDto?): Category? {
        if (dto == null) return null
        val id = resolveRecordId(snapshotKey, dto.id) ?: return null
        val name = dto.name?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val imagePath = normalizeSafeImagePath(dto.imagePath) ?: return null
        return Category(id = id, name = name, imagePath = imagePath)
    }

    fun mapCategories(entries: List<Pair<String?, CategoryDto?>>): MappedCollection<Category> {
        val valid = mutableListOf<Category>()
        val seenIds = HashSet<String>()
        val skippedKeys = LinkedHashSet<String>()
        var skipped = 0
        for ((key, dto) in entries) {
            val mapped = mapCategory(key, dto)
            if (mapped != null && seenIds.add(mapped.id)) {
                valid.add(mapped)
            } else {
                skipped++
                key?.trim()?.takeIf { it.isNotEmpty() }?.let(skippedKeys::add)
            }
        }
        return MappedCollection(
            items = valid.sortedBy { it.id },
            rawCount = entries.size,
            skippedCount = skipped,
            skippedKeys = skippedKeys,
        )
    }

    fun mapFood(snapshotKey: String?, dto: FoodDto?): Food? {
        if (dto == null) return null
        val id = resolveRecordId(snapshotKey, dto.id) ?: return null
        val categoryId =
            dto.categoryId?.trim()?.takeIf {
                it.isNotEmpty() && !FIREBASE_FORBIDDEN_KEY_CHARS.containsMatchIn(it)
            } ?: return null
        val name = dto.name?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val description = dto.description?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val priceVnd = dto.priceVnd?.takeIf { it > 0L } ?: return null
        val imagePath = normalizeSafeImagePath(dto.imagePath) ?: return null
        val prepMinutes = dto.preparationTimeMinutes?.takeIf { it > 0 } ?: return null
        val isActive = dto.isActive ?: return null
        val isAvailable = dto.isAvailable ?: return null
        val isFeatured = dto.isFeatured ?: return null
        val createdAt = dto.createdAt?.takeIf { it > 0L } ?: return null
        val updatedAt = dto.updatedAt?.takeIf { it >= createdAt } ?: return null

        val rating = dto.rating
        if (rating != null && (!rating.isFinite() || rating < 0.0 || rating > 5.0)) {
            return null
        }

        val calories = dto.calories
        if (calories != null && calories < 0) {
            return null
        }

        return Food(
            id = id,
            categoryId = categoryId,
            name = name,
            description = description,
            priceVnd = priceVnd,
            imagePath = imagePath,
            rating = rating,
            preparationTimeMinutes = prepMinutes,
            calories = calories,
            isActive = isActive,
            isAvailable = isAvailable,
            isFeatured = isFeatured,
            createdAt = createdAt,
            updatedAt = updatedAt,
        )
    }

    fun mapFoods(entries: List<Pair<String?, FoodDto?>>): MappedCollection<Food> {
        val valid = mutableListOf<Food>()
        val seenIds = HashSet<String>()
        val skippedKeys = LinkedHashSet<String>()
        var skipped = 0
        for ((key, dto) in entries) {
            val mapped = mapFood(key, dto)
            if (mapped != null && seenIds.add(mapped.id)) {
                valid.add(mapped)
            } else {
                skipped++
                key?.trim()?.takeIf { it.isNotEmpty() }?.let(skippedKeys::add)
            }
        }
        return MappedCollection(
            items = valid.sortedBy { it.id },
            rawCount = entries.size,
            skippedCount = skipped,
            skippedKeys = skippedKeys,
        )
    }

    fun mapStoreSettings(dto: StoreSettingsDto?): StoreSettings? {
        if (dto == null) return null
        val storeName = dto.storeName?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val address = dto.address?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val phone = dto.phone?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val isAcceptingOrders = dto.isAcceptingOrders ?: return null
        val openingTime =
            dto.openingTime?.trim()?.takeIf { TIME_24H_REGEX.matches(it) } ?: return null
        val closingTime =
            dto.closingTime?.trim()?.takeIf { TIME_24H_REGEX.matches(it) } ?: return null
        val timezone = dto.timezone?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val shippingFeeVnd = dto.shippingFeeVnd?.takeIf { it >= 0L } ?: return null
        val freeShippingThresholdVnd =
            dto.freeShippingThresholdVnd?.takeIf { it >= 0L } ?: return null
        val minimumOrderVnd = dto.minimumOrderVnd?.takeIf { it >= 0L } ?: return null
        val estimatedPreparationMinutes =
            dto.estimatedPreparationMinutes?.takeIf { it > 0 } ?: return null
        val updatedAt = dto.updatedAt?.takeIf { it > 0L } ?: return null

        return StoreSettings(
            storeName = storeName,
            address = address,
            phone = phone,
            isAcceptingOrders = isAcceptingOrders,
            openingTime = openingTime,
            closingTime = closingTime,
            timezone = timezone,
            shippingFeeVnd = shippingFeeVnd,
            freeShippingThresholdVnd = freeShippingThresholdVnd,
            minimumOrderVnd = minimumOrderVnd,
            estimatedPreparationMinutes = estimatedPreparationMinutes,
            updatedAt = updatedAt,
        )
    }
}
