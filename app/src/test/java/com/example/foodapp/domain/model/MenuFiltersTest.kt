package com.example.foodapp.domain.model

import com.example.foodapp.data.mapper.FoodMenuMapper
import com.example.foodapp.data.remote.dto.CategoryDto
import com.example.foodapp.data.remote.dto.FoodDto
import com.example.foodapp.data.remote.dto.StoreSettingsDto
import com.example.foodapp.testutil.TestMenuFixtures
import com.google.gson.Gson
import com.google.gson.JsonParser
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MenuFiltersTest {

    @Test
    fun filteringRules_excludeHiddenAndOrphanKeepOutOfStockAndExcludeCurrentInRecommendations() {
        val categories =
            listOf(
                TestMenuFixtures.category(id = "cat_001", name = "Pizza"),
                TestMenuFixtures.category(id = "cat_002", name = "Burger"),
            )
        val foods =
            listOf(
                TestMenuFixtures.food(
                    id = "food_001",
                    categoryId = "cat_001",
                    isActive = true,
                    isAvailable = true,
                    isFeatured = true,
                ),
                TestMenuFixtures.food(
                    id = "food_002",
                    categoryId = "cat_001",
                    isActive = true,
                    isAvailable = false,
                    isFeatured = true,
                ),
                TestMenuFixtures.food(
                    id = "food_003",
                    categoryId = "cat_001",
                    isActive = false,
                    isAvailable = true,
                    isFeatured = true,
                ),
                TestMenuFixtures.food(
                    id = "food_004",
                    categoryId = "cat_002",
                    isActive = true,
                    isAvailable = true,
                    isFeatured = false,
                ),
                TestMenuFixtures.food(
                    id = "food_orphan",
                    categoryId = "cat_999",
                    isActive = true,
                    isAvailable = true,
                    isFeatured = true,
                ),
            )

        val visible = MenuFilters.visibleFoods(foods, categories)
        assertEquals(listOf("food_001", "food_002", "food_004"), visible.map { it.id })

        // Featured must be active, available, featured, and belong to a valid category
        val featured = MenuFilters.featuredFoods(foods, categories)
        assertEquals(listOf("food_001"), featured.map { it.id })

        // Category filter keeps out-of-stock (food_002), hides inactive (food_003)
        val pizzaFoods = MenuFilters.foodsByCategory(foods, categories, "cat_001")
        assertEquals(listOf("food_001", "food_002"), pizzaFoods.map { it.id })

        // Direct lookup by id blocks hidden and orphan foods
        assertNotNull(MenuFilters.findVisibleFoodById(foods, categories, "food_001"))
        assertNotNull(MenuFilters.findVisibleFoodById(foods, categories, "food_002"))
        assertNull(MenuFilters.findVisibleFoodById(foods, categories, "food_003"))
        assertNull(MenuFilters.findVisibleFoodById(foods, categories, "food_orphan"))

        // Recommendations exclude current food, hidden, and out-of-stock
        val recommended =
            MenuFilters.recommendedFoodsFor(
                foods = foods,
                categories = categories,
                currentFoodId = "food_001",
                currentCategoryId = "cat_001",
            )
        assertEquals(listOf("food_004"), recommended.map { it.id })
    }

    @Test
    fun officialSeedJson_matchesExpectedCountsThroughMapperAndFilters() {
        val seedFile =
            listOf(File("docs/seed/firebase-seed.json"), File("../docs/seed/firebase-seed.json"))
                .firstOrNull { it.exists() }
        assertNotNull("Expected docs/seed/firebase-seed.json to exist", seedFile)

        val gson = Gson()
        val root = JsonParser.parseString(seedFile!!.readText(Charsets.UTF_8)).asJsonObject

        val categoryEntries =
            root.getAsJsonObject("Category").entrySet().map { (key, value) ->
                key to gson.fromJson(value, CategoryDto::class.java)
            }
        val foodEntries =
            root.getAsJsonObject("Foods").entrySet().map { (key, value) ->
                key to gson.fromJson(value, FoodDto::class.java)
            }
        val settingsDto =
            gson.fromJson(root.getAsJsonObject("StoreSettings"), StoreSettingsDto::class.java)

        val mappedCategories = FoodMenuMapper.mapCategories(categoryEntries)
        val mappedFoods = FoodMenuMapper.mapFoods(foodEntries)
        val mappedSettings = FoodMenuMapper.mapStoreSettings(settingsDto)

        assertEquals(0, mappedCategories.skippedCount)
        assertEquals(9, mappedCategories.items.size)
        assertEquals(0, mappedFoods.skippedCount)
        assertEquals(64, mappedFoods.items.size)

        val visible = MenuFilters.visibleFoods(mappedFoods.items, mappedCategories.items)
        val available = visible.filter { it.isAvailable }
        val outOfStock = visible.filter { !it.isAvailable }
        val hidden = mappedFoods.items.filter { !it.isActive }
        val featured = MenuFilters.featuredFoods(mappedFoods.items, mappedCategories.items)

        assertEquals(61, visible.size)
        assertEquals(56, available.size)
        assertEquals(5, outOfStock.size)
        assertEquals(3, hidden.size)
        assertEquals(listOf("food_027", "food_048", "food_060"), hidden.map { it.id })
        assertEquals(12, featured.size)

        assertNotNull(mappedSettings)
        assertEquals(15_000L, mappedSettings!!.shippingFeeVnd)
        assertEquals(150_000L, mappedSettings.freeShippingThresholdVnd)
        assertTrue(mappedSettings.isAcceptingOrders)
    }
}
