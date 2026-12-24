package com.example.foodapp.domain.model

import androidx.annotation.StringRes
import com.example.foodapp.R
import com.example.foodapp.data.mapper.FoodMenuMapper
import java.text.Normalizer
import java.util.TimeZone
import java.util.UUID

object AdminCatalogIdGenerator {
    fun newCategoryId(): String = "cat_${UUID.randomUUID().toString().replace("-", "").take(8)}"

    fun newFoodId(): String = "food_${UUID.randomUUID().toString().replace("-", "").take(8)}"
}

sealed interface AdminWriteResult<out T> {
    data class Success<T>(val data: T) : AdminWriteResult<T>

    data class ValidationError(@param:StringRes val messageResId: Int) : AdminWriteResult<Nothing>

    data object Unauthorized : AdminWriteResult<Nothing>

    data class Conflict(@param:StringRes val messageResId: Int) : AdminWriteResult<Nothing>

    data object NetworkError : AdminWriteResult<Nothing>

    data class StorageError(val message: String? = null) : AdminWriteResult<Nothing>
}

enum class AdminFoodStatusFilter {
    ALL,
    ACTIVE_AVAILABLE,
    OUT_OF_STOCK,
    HIDDEN,
    FEATURED,
}

data class AdminCategoryDraft(
    val id: String? = null,
    val name: String = "",
    val imagePath: String = "",
    val createId: String = AdminCatalogIdGenerator.newCategoryId(),
    val baseName: String? = null,
    val baseImagePath: String? = null,
)

data class AdminFoodDraft(
    val id: String? = null,
    val categoryId: String = "",
    val name: String = "",
    val description: String = "",
    val priceVndText: String = "",
    val imagePath: String = "",
    val preparationTimeMinutesText: String = "15",
    val caloriesText: String = "",
    val ratingText: String = "",
    val isActive: Boolean = true,
    val isAvailable: Boolean = true,
    val isFeatured: Boolean = false,
    val existingCreatedAt: Long? = null,
    val createId: String = AdminCatalogIdGenerator.newFoodId(),
    val baseUpdatedAt: Long? = null,
    val baseSnapshot: Food? = null,
)

data class ValidatedCategoryPayload(
    val id: String,
    val name: String,
    val imagePath: String,
    val isCreate: Boolean,
    val baseName: String? = null,
    val baseImagePath: String? = null,
)

data class ValidatedFoodPayload(
    val id: String,
    val categoryId: String,
    val name: String,
    val description: String,
    val priceVnd: Long,
    val imagePath: String,
    val preparationTimeMinutes: Int,
    val calories: Int?,
    val rating: Double?,
    val isActive: Boolean,
    val isAvailable: Boolean,
    val isFeatured: Boolean,
    val existingCreatedAt: Long?,
    val isCreate: Boolean,
    val baseUpdatedAt: Long? = null,
    val baseSnapshot: Food? = null,
)

data class AdminStoreSettingsDraft(
    val storeName: String = "",
    val address: String = "",
    val phone: String = "",
    val openingTime: String = "08:00",
    val closingTime: String = "22:00",
    val timezone: String = AdminCatalogValidators.DEFAULT_TIMEZONE,
    val isAcceptingOrders: Boolean = true,
    val shippingFeeVndText: String = "15000",
    val freeShippingThresholdVndText: String = "150000",
    val minimumOrderVndText: String = "30000",
    val estimatedPreparationMinutesText: String = "20",
    val baseUpdatedAt: Long? = null,
    val baseSettings: StoreSettings? = null,
)

data class ValidatedStoreSettingsPayload(
    val storeName: String,
    val address: String,
    val phone: String,
    val openingTime: String,
    val closingTime: String,
    val timezone: String,
    val isAcceptingOrders: Boolean,
    val shippingFeeVnd: Long,
    val freeShippingThresholdVnd: Long,
    val minimumOrderVnd: Long,
    val estimatedPreparationMinutes: Int,
    val baseUpdatedAt: Long? = null,
    val baseSettings: StoreSettings? = null,
)

object VietnameseTextNormalizer {
    private val DIACRITICS_REGEX = Regex("\\p{InCombiningDiacriticalMarks}+")

    fun normalizeForSearch(input: String): String {
        val decomposed = Normalizer.normalize(input.trim(), Normalizer.Form.NFD)
        return DIACRITICS_REGEX.replace(decomposed, "")
            .replace('đ', 'd')
            .replace('Đ', 'd')
            .lowercase()
    }
}

object AdminCatalogValidators {
    private val TIME_24H_REGEX = Regex("^([01]\\d|2[0-3]):[0-5]\\d$")
    private val PHONE_REGEX = Regex("^[0-9+\\- ().]{8,20}$")
    private val TIMEZONE_REGEX = Regex("^[A-Za-z0-9_+\\-]+(/[A-Za-z0-9_+\\-]+)*$")
    private val FIREBASE_FORBIDDEN_KEY_CHARS = Regex("[.\$#\\[\\]/\\u0000-\\u001F\\u007F]")
    private val VALID_TIMEZONE_IDS: Set<String> by lazy { TimeZone.getAvailableIDs().toSet() }

    const val DEFAULT_TIMEZONE = "Asia/Ho_Chi_Minh"
    const val MAX_CATEGORY_NAME_LEN = 100
    const val MAX_FOOD_NAME_LEN = 150
    const val MAX_FOOD_DESC_LEN = 1000
    const val MAX_PRICE_VND = 100_000_000L
    const val MAX_SHIPPING_FEE_VND = 10_000_000L
    const val MAX_PREP_MINUTES = 300
    const val MAX_CALORIES = 10_000
    const val MAX_IMAGE_PATH_LEN = 500

    fun validateCategory(
        draft: AdminCategoryDraft,
        generatedId: String,
    ): AdminWriteResult<ValidatedCategoryPayload> {
        val resolvedId = draft.id?.trim()?.takeIf { it.isNotEmpty() } ?: generatedId.trim()
        if (
            resolvedId.isEmpty() ||
                resolvedId.length > 100 ||
                FIREBASE_FORBIDDEN_KEY_CHARS.containsMatchIn(resolvedId)
        ) {
            return AdminWriteResult.ValidationError(R.string.admin_menu_err_invalid_id)
        }
        val cleanName = draft.name.trim()
        if (cleanName.isEmpty() || cleanName.length > MAX_CATEGORY_NAME_LEN) {
            return AdminWriteResult.ValidationError(R.string.admin_menu_err_category_name)
        }
        val safeImage =
            FoodMenuMapper.normalizeSafeImagePath(draft.imagePath)?.takeIf {
                it.length <= MAX_IMAGE_PATH_LEN
            } ?: return AdminWriteResult.ValidationError(R.string.admin_menu_err_image_path)

        return AdminWriteResult.Success(
            ValidatedCategoryPayload(
                id = resolvedId,
                name = cleanName,
                imagePath = safeImage,
                isCreate = draft.id.isNullOrBlank(),
                baseName = draft.baseName,
                baseImagePath = draft.baseImagePath,
            )
        )
    }

    fun validateFood(
        draft: AdminFoodDraft,
        existingCategoryIds: Set<String>,
        generatedId: String,
    ): AdminWriteResult<ValidatedFoodPayload> {
        val resolvedId = draft.id?.trim()?.takeIf { it.isNotEmpty() } ?: generatedId.trim()
        if (
            resolvedId.isEmpty() ||
                resolvedId.length > 100 ||
                FIREBASE_FORBIDDEN_KEY_CHARS.containsMatchIn(resolvedId)
        ) {
            return AdminWriteResult.ValidationError(R.string.admin_menu_err_invalid_id)
        }
        val cleanCategoryId = draft.categoryId.trim()
        if (cleanCategoryId.isEmpty() || cleanCategoryId !in existingCategoryIds) {
            return AdminWriteResult.ValidationError(R.string.admin_menu_err_category_required)
        }
        val cleanName = draft.name.trim()
        if (cleanName.isEmpty() || cleanName.length > MAX_FOOD_NAME_LEN) {
            return AdminWriteResult.ValidationError(R.string.admin_menu_err_food_name)
        }
        val cleanDesc = draft.description.trim()
        if (cleanDesc.isEmpty() || cleanDesc.length > MAX_FOOD_DESC_LEN) {
            return AdminWriteResult.ValidationError(R.string.admin_menu_err_food_description)
        }
        val priceVnd = parseStrictLong(draft.priceVndText)
        if (priceVnd == null || priceVnd <= 0L || priceVnd > MAX_PRICE_VND) {
            return AdminWriteResult.ValidationError(R.string.admin_menu_err_food_price)
        }
        val safeImage =
            FoodMenuMapper.normalizeSafeImagePath(draft.imagePath)?.takeIf {
                it.length <= MAX_IMAGE_PATH_LEN
            } ?: return AdminWriteResult.ValidationError(R.string.admin_menu_err_image_path)

        val prepMinutes = parseStrictInt(draft.preparationTimeMinutesText)
        if (prepMinutes == null || prepMinutes !in 1..MAX_PREP_MINUTES) {
            return AdminWriteResult.ValidationError(R.string.admin_menu_err_prep_time)
        }

        val caloriesRaw = draft.caloriesText.trim()
        val calories =
            if (caloriesRaw.isEmpty()) {
                null
            } else {
                val parsed = parseStrictInt(caloriesRaw)
                if (parsed == null || parsed !in 0..MAX_CALORIES) {
                    return AdminWriteResult.ValidationError(R.string.admin_menu_err_calories)
                }
                parsed
            }

        val ratingRaw = draft.ratingText.trim()
        val rating =
            if (ratingRaw.isEmpty()) {
                null
            } else {
                if (ratingRaw.startsWith("-")) {
                    return AdminWriteResult.ValidationError(R.string.admin_menu_err_rating)
                }
                val parsed = ratingRaw.replace(',', '.').toDoubleOrNull()
                if (parsed == null || !parsed.isFinite() || parsed < 0.0 || parsed > 5.0) {
                    return AdminWriteResult.ValidationError(R.string.admin_menu_err_rating)
                }
                normalizeRating(parsed)
            }

        val effectiveFeatured = if (draft.isActive) draft.isFeatured else false
        return AdminWriteResult.Success(
            ValidatedFoodPayload(
                id = resolvedId,
                categoryId = cleanCategoryId,
                name = cleanName,
                description = cleanDesc,
                priceVnd = priceVnd,
                imagePath = safeImage,
                preparationTimeMinutes = prepMinutes,
                calories = calories,
                rating = rating,
                isActive = draft.isActive,
                isAvailable = draft.isAvailable,
                isFeatured = effectiveFeatured,
                existingCreatedAt = draft.existingCreatedAt,
                isCreate = draft.id.isNullOrBlank(),
                baseUpdatedAt = draft.baseUpdatedAt,
                baseSnapshot = draft.baseSnapshot,
            )
        )
    }

    fun validateStoreSettings(
        draft: AdminStoreSettingsDraft
    ): AdminWriteResult<ValidatedStoreSettingsPayload> {
        val cleanName = draft.storeName.trim()
        if (cleanName.isEmpty() || cleanName.length > 120) {
            return AdminWriteResult.ValidationError(R.string.admin_settings_err_store_name)
        }
        val cleanAddress = draft.address.trim()
        if (cleanAddress.isEmpty() || cleanAddress.length > 300) {
            return AdminWriteResult.ValidationError(R.string.admin_settings_err_address)
        }
        val cleanPhone = draft.phone.trim()
        if (
            cleanPhone.isEmpty() ||
                !PHONE_REGEX.matches(cleanPhone) ||
                cleanPhone.count { it.isDigit() } < 8
        ) {
            return AdminWriteResult.ValidationError(R.string.admin_settings_err_phone)
        }
        val openTime = draft.openingTime.trim()
        val closeTime = draft.closingTime.trim()
        if (!TIME_24H_REGEX.matches(openTime) || !TIME_24H_REGEX.matches(closeTime)) {
            return AdminWriteResult.ValidationError(R.string.admin_settings_err_hours_format)
        }
        if (openTime == closeTime) {
            return AdminWriteResult.ValidationError(R.string.admin_settings_err_hours_equal)
        }
        val timezone =
            draft.timezone
                .trim()
                .ifEmpty { DEFAULT_TIMEZONE }
                .takeIf {
                    it.length <= 64 && TIMEZONE_REGEX.matches(it) && it in VALID_TIMEZONE_IDS
                } ?: return AdminWriteResult.ValidationError(R.string.admin_settings_err_timezone)

        val shippingFee = parseStrictLong(draft.shippingFeeVndText)
        if (shippingFee == null || shippingFee < 0L || shippingFee > MAX_SHIPPING_FEE_VND) {
            return AdminWriteResult.ValidationError(R.string.admin_settings_err_shipping_fee)
        }
        val freeThreshold = parseStrictLong(draft.freeShippingThresholdVndText)
        if (freeThreshold == null || freeThreshold < 0L || freeThreshold > MAX_PRICE_VND) {
            return AdminWriteResult.ValidationError(R.string.admin_settings_err_free_threshold)
        }
        val minOrder = parseStrictLong(draft.minimumOrderVndText)
        if (minOrder == null || minOrder < 0L || minOrder > MAX_PRICE_VND) {
            return AdminWriteResult.ValidationError(R.string.admin_settings_err_minimum_order)
        }
        val prepMinutes = parseStrictInt(draft.estimatedPreparationMinutesText)
        if (prepMinutes == null || prepMinutes !in 1..MAX_PREP_MINUTES) {
            return AdminWriteResult.ValidationError(R.string.admin_settings_err_prep_time)
        }

        return AdminWriteResult.Success(
            ValidatedStoreSettingsPayload(
                storeName = cleanName,
                address = cleanAddress,
                phone = cleanPhone,
                openingTime = openTime,
                closingTime = closeTime,
                timezone = timezone,
                isAcceptingOrders = draft.isAcceptingOrders,
                shippingFeeVnd = shippingFee,
                freeShippingThresholdVnd = freeThreshold,
                minimumOrderVnd = minOrder,
                estimatedPreparationMinutes = prepMinutes,
                baseUpdatedAt = draft.baseUpdatedAt,
                baseSettings = draft.baseSettings,
            )
        )
    }

    fun normalizeRating(value: Double): Double = if (value == 0.0) 0.0 else value

    fun ratingsEqual(first: Double?, second: Double?): Boolean =
        when {
            first == null && second == null -> true
            first != null && second != null ->
                first.isFinite() &&
                    second.isFinite() &&
                    normalizeRating(first) == normalizeRating(second)
            else -> false
        }

    private fun parseStrictLong(raw: String): Long? {
        val cleaned = raw.trim().replace(".", "").replace(",", "")
        if (cleaned.isEmpty() || !cleaned.all { it.isDigit() }) return null
        return cleaned.toLongOrNull()
    }

    private fun parseStrictInt(raw: String): Int? {
        val cleaned = raw.trim()
        if (cleaned.isEmpty() || !cleaned.all { it.isDigit() }) return null
        return cleaned.toIntOrNull()
    }
}
