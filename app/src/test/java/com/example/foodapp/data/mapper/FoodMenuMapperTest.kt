package com.example.foodapp.data.mapper

import com.example.foodapp.data.remote.dto.CategoryDto
import com.example.foodapp.data.remote.dto.FoodDto
import com.example.foodapp.data.remote.dto.StoreSettingsDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FoodMenuMapperTest {

    private fun validFoodDto(
        id: String? = "food_001",
        categoryId: String? = "cat_001",
        priceVnd: Long? = 89_000L,
        imagePath: String? = "file:///android_asset/food/margherita.jpg",
        rating: Double? = 4.5,
        calories: Int? = 550,
        isActive: Boolean? = true,
        isAvailable: Boolean? = true,
        isFeatured: Boolean? = true,
        createdAt: Long? = 1_794_704_400_000L,
        updatedAt: Long? = 1_797_159_600_000L,
    ) =
        FoodDto(
            id = id,
            categoryId = categoryId,
            name = "Pizza phô mai Margherita",
            description = "Đế bánh mỏng giòn phủ phô mai mozzarella.",
            priceVnd = priceVnd,
            imagePath = imagePath,
            rating = rating,
            preparationTimeMinutes = 15,
            calories = calories,
            isActive = isActive,
            isAvailable = isAvailable,
            isFeatured = isFeatured,
            createdAt = createdAt,
            updatedAt = updatedAt,
        )

    @Test
    fun mapCategory_validAndKeyFallback_andConflictRejected() {
        val exact =
            FoodMenuMapper.mapCategory(
                snapshotKey = "cat_001",
                dto =
                    CategoryDto(
                        id = "cat_001",
                        name = " Pizza ",
                        imagePath = "file:///android_asset/category/cat1.png",
                    ),
            )
        assertNotNull(exact)
        assertEquals("cat_001", exact!!.id)
        assertEquals("Pizza", exact.name)

        // Missing or blank dto.id falls back to snapshotKey
        val fallback =
            FoodMenuMapper.mapCategory(
                snapshotKey = "cat_002",
                dto =
                    CategoryDto(
                        id = "  ",
                        name = "Burger",
                        imagePath = "file:///android_asset/category/cat2.png",
                    ),
            )
        assertNotNull(fallback)
        assertEquals("cat_002", fallback!!.id)

        // Explicit key vs id mismatch is rejected
        val conflict =
            FoodMenuMapper.mapCategory(
                snapshotKey = "cat_001",
                dto =
                    CategoryDto(
                        id = "cat_999",
                        name = "Pizza",
                        imagePath = "file:///android_asset/category/cat1.png",
                    ),
            )
        assertNull(conflict)
    }

    @Test
    fun mapFood_preservesBooleanTrueFalseAndRejectsMissingBooleans() {
        val activeAvailableFeatured =
            FoodMenuMapper.mapFood(
                "food_001",
                validFoodDto(isActive = true, isAvailable = true, isFeatured = true),
            )
        assertNotNull(activeAvailableFeatured)
        assertTrue(activeAvailableFeatured!!.isActive)
        assertTrue(activeAvailableFeatured.isAvailable)
        assertTrue(activeAvailableFeatured.isFeatured)
        assertTrue(activeAvailableFeatured.canBeOrdered)

        val hiddenOutOfStock =
            FoodMenuMapper.mapFood(
                "food_027",
                validFoodDto(
                    id = "food_027",
                    isActive = false,
                    isAvailable = false,
                    isFeatured = false,
                ),
            )
        assertNotNull(hiddenOutOfStock)
        assertFalse(hiddenOutOfStock!!.isActive)
        assertFalse(hiddenOutOfStock.isAvailable)
        assertFalse(hiddenOutOfStock.isFeatured)
        assertFalse(hiddenOutOfStock.canBeOrdered)

        // Missing required Boolean flags must be rejected (never silently defaulted to orderable)
        assertNull(FoodMenuMapper.mapFood("food_001", validFoodDto(isActive = null)))
        assertNull(FoodMenuMapper.mapFood("food_001", validFoodDto(isAvailable = null)))
        assertNull(FoodMenuMapper.mapFood("food_001", validFoodDto(isFeatured = null)))
    }

    @Test
    fun mapFood_distinguishesMissingOptionalFromZeroAndRejectsInvalidRanges() {
        val withNullOptionals =
            FoodMenuMapper.mapFood("food_001", validFoodDto(rating = null, calories = null))
        assertNotNull(withNullOptionals)
        assertNull(withNullOptionals!!.rating)
        assertNull(withNullOptionals.calories)

        val withZeroOptionals =
            FoodMenuMapper.mapFood("food_001", validFoodDto(rating = 0.0, calories = 0))
        assertNotNull(withZeroOptionals)
        assertEquals(0.0, withZeroOptionals!!.rating!!, 0.0)
        assertEquals(0, withZeroOptionals.calories)

        // Out-of-range rating or negative calories rejected
        assertNull(FoodMenuMapper.mapFood("food_001", validFoodDto(rating = -0.1)))
        assertNull(FoodMenuMapper.mapFood("food_001", validFoodDto(rating = 5.1)))
        assertNull(FoodMenuMapper.mapFood("food_001", validFoodDto(rating = Double.NaN)))
        assertNull(FoodMenuMapper.mapFood("food_001", validFoodDto(calories = -1)))
    }

    @Test
    fun mapFood_rejectsZeroPriceNegativePriceTimestampInversionAndForbiddenKeys() {
        assertNull(FoodMenuMapper.mapFood("food_001", validFoodDto(priceVnd = 0L)))
        assertNull(FoodMenuMapper.mapFood("food_001", validFoodDto(priceVnd = -10_000L)))
        assertNull(FoodMenuMapper.mapFood("food_001", validFoodDto(priceVnd = null)))
        assertNull(
            FoodMenuMapper.mapFood("food_001", validFoodDto(createdAt = 2000L, updatedAt = 1000L))
        )
        assertNull(FoodMenuMapper.mapFood("food.001", validFoodDto(id = "food.001")))
        assertNull(FoodMenuMapper.mapFood("food#001", validFoodDto(id = "food#001")))
        assertNull(
            FoodMenuMapper.mapFood(
                "food_001",
                validFoodDto(id = "food_001", categoryId = "cat/001"),
            )
        )
    }

    @Test
    fun normalizeSafeImagePath_handlesCaseEncodingSpecialCharsAndBlocksUnsafePaths() {
        assertEquals(
            "file:///android_asset/food/margherita.jpg",
            FoodMenuMapper.normalizeSafeImagePath("file:///android_asset/food/margherita.jpg"),
        )
        // Percent-encoded paths preserved verbatim (no double encoding, case preserved)
        assertEquals(
            "file:///android_asset/food/Meat%20Feast%20pizza.jpg",
            FoodMenuMapper.normalizeSafeImagePath(
                "file:///android_asset/food/Meat%20Feast%20pizza.jpg"
            ),
        )
        assertEquals(
            "file:///android_asset/food/Spicy%20Jalape%C3%B1o%20Burger.jpg",
            FoodMenuMapper.normalizeSafeImagePath(
                "file:///android_asset/food/Spicy%20Jalape%C3%B1o%20Burger.jpg"
            ),
        )
        // Literal spaces and UTF-8 ñ encoded consistently into RFC 3986 URI
        assertEquals(
            "file:///android_asset/food/Meat%20Feast%20pizza.jpg",
            FoodMenuMapper.normalizeSafeImagePath("file:///android_asset/food/Meat Feast pizza.jpg"),
        )
        assertEquals(
            "file:///android_asset/food/Spicy%20Jalape%C3%B1o%20Burger.jpg",
            FoodMenuMapper.normalizeSafeImagePath(
                "file:///android_asset/food/Spicy Jalapeño Burger.jpg"
            ),
        )
        // Hyphens preserved
        assertEquals(
            "file:///android_asset/food/bbq-chicken-delight.jpg",
            FoodMenuMapper.normalizeSafeImagePath(
                "file:///android_asset/food/bbq-chicken-delight.jpg"
            ),
        )
        // HTTPS allowed
        assertEquals(
            "https://cdn.example.com/menu/pho-bo.jpg?w=400",
            FoodMenuMapper.normalizeSafeImagePath("https://cdn.example.com/menu/pho-bo.jpg?w=400"),
        )

        // Unsafe schemes & traversal rejected
        val unsafePaths =
            listOf(
                null,
                "",
                "   ",
                "http://example.com/food.jpg",
                "file:///etc/passwd",
                "content://media/external/images/1",
                "javascript:alert(1)",
                "file:///android_asset/food/../secret.txt",
                "file:///android_asset/food/%2e%2e/secret.txt",
                "file:///android_asset/food/..%2fsecret.txt",
                "file:///android_asset/food/a%5cb.jpg",
                "file:///android_asset/food\\a.jpg",
                "file:///android_asset/food/bad%ZZ.jpg",
                "file:///android_asset/food/a.jpg?query=1",
                "file:///android_asset/food/a.jpg#frag",
                "https://",
            )
        for (unsafe in unsafePaths) {
            assertFalse(
                "Expected unsafe path rejected: $unsafe",
                FoodMenuMapper.isSafeImagePath(unsafe),
            )
        }
    }

    @Test
    fun normalizeSafeImagePath_rejectsHttpsUrlsWithUserInfoAndAbnormalAuthorities_whilePreservingValidUrls() {
        val rejectedHttpsUrls =
            listOf(
                // Exact Codex P3-01 sample (username + password + query + fragment)
                "https://demo:dummy@example.org/image.png?test=yes#preview",
                // Single username without password
                "https://demo@example.org/image.png",
                // Empty userinfo prefix
                "https://@example.org/image.png",
                // Encoded userinfo variants
                "https://demo%3Adummy@example.org/image.png",
                "https://demo%3Adummy%40example.org/image.png",
                "https://demo%20user:pass%231@example.org/image.png",
                "https://user%2Fpass@example.org/image.png",
                // Multiple '@' or backslash authority confusion
                "https://demo@evil@example.org/image.png",
                "https://demo:dummy\\@example.org/image.png",
                // Malformed / abnormal authorities and ports
                "https://example.org:/image.png",
                "https://example.org:0/image.png",
                "https://example.org:70000/image.png",
                "https://example.org:0443/image.png",
                "https://example.org:abc/image.png",
                "https://:443/image.png",
                "https:///image.png",
                "https://..example.org/image.png",
                "https://.example.org/image.png",
                "https://example.org./image.png",
                "https://ex%61mple.org/image.png",
                "https://example org/image.png",
            )
        for (url in rejectedHttpsUrls) {
            assertNull(
                "Expected unsafe HTTPS URL rejected: $url",
                FoodMenuMapper.normalizeSafeImagePath(url),
            )
            assertFalse(
                "Expected isSafeImagePath=false for: $url",
                FoodMenuMapper.isSafeImagePath(url),
            )
        }

        // Category and Food mappers also reject records carrying userinfo URLs
        assertNull(
            FoodMenuMapper.mapCategory(
                snapshotKey = "cat_001",
                dto =
                    CategoryDto(
                        id = "cat_001",
                        name = "Pizza",
                        imagePath = "https://demo:dummy@example.org/cat.png?test=yes#preview",
                    ),
            )
        )
        assertNull(
            FoodMenuMapper.mapFood(
                snapshotKey = "food_001",
                dto =
                    validFoodDto(
                        imagePath = "https://demo:dummy@example.org/food.png?test=yes#preview"
                    ),
            )
        )

        // Valid HTTPS URLs (including explicit port and '@' in path, NOT authority) remain accepted
        val validHttpsUrls =
            listOf(
                "https://cdn.example.com/menu/pho-bo.jpg?w=400",
                "https://cdn.example.com:8443/menu/pho-bo.jpg",
                "https://placehold.co/600x400/0D47A1/FFD600.png?text=TC28+TEST",
                "https://example.org/assets/photo@2x.png",
                "HTTPS://CDN.Example.org/images/pizza.webp",
            )
        for (url in validHttpsUrls) {
            assertEquals(url, FoodMenuMapper.normalizeSafeImagePath(url))
        }
    }

    @Test
    fun mapFoods_skipsInvalidRecordsWithoutCrashingOrDroppingValidOnes() {
        val result =
            FoodMenuMapper.mapFoods(
                listOf(
                    "food_002" to validFoodDto(id = "food_002"),
                    "food_bad" to validFoodDto(id = "food_bad", priceVnd = 0L),
                    "food_null" to null,
                    "food_001" to validFoodDto(id = "food_001"),
                )
            )
        assertEquals(4, result.rawCount)
        assertEquals(2, result.skippedCount)
        assertEquals(listOf("food_001", "food_002"), result.items.map { it.id })
    }

    @Test
    fun mapStoreSettings_preservesZeroAndFalseAndRejectsInvalidFields() {
        val dto =
            StoreSettingsDto(
                storeName = "Love Food Kitchen",
                address = "125 Nguyễn Thị Minh Khai",
                phone = "0901234567",
                isAcceptingOrders = false,
                openingTime = "08:00",
                closingTime = "22:00",
                timezone = "Asia/Ho_Chi_Minh",
                shippingFeeVnd = 0L,
                freeShippingThresholdVnd = 0L,
                minimumOrderVnd = 0L,
                estimatedPreparationMinutes = 20,
                updatedAt = 1_797_210_000_000L,
            )
        val mapped = FoodMenuMapper.mapStoreSettings(dto)
        assertNotNull(mapped)
        assertFalse(mapped!!.isAcceptingOrders)
        assertEquals(0L, mapped.shippingFeeVnd)
        assertEquals(0L, mapped.minimumOrderVnd)

        assertNull(FoodMenuMapper.mapStoreSettings(dto.copy(isAcceptingOrders = null)))
        assertNull(FoodMenuMapper.mapStoreSettings(dto.copy(openingTime = "25:00")))
        assertNull(FoodMenuMapper.mapStoreSettings(dto.copy(shippingFeeVnd = -1L)))
        assertNull(FoodMenuMapper.mapStoreSettings(dto.copy(estimatedPreparationMinutes = 0)))
    }
}
