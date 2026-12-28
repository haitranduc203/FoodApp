package com.example.foodapp.domain.model

data class BestSellingFoodItem(val food: Food, val soldCount: Long)

object MenuFilters {

    fun visibleFoods(foods: List<Food>, categories: List<Category>): List<Food> {
        val validCategoryIds = categories.mapTo(HashSet(categories.size)) { it.id }
        return foods.filter { food -> food.isActive && food.categoryId in validCategoryIds }
    }

    fun featuredFoods(foods: List<Food>, categories: List<Category>): List<Food> {
        return visibleFoods(foods, categories).filter { food ->
            food.isAvailable && food.isFeatured
        }
    }

    /**
     * Joins public `PublicStats/BestSelling/{foodId}/soldCount` with customer-visible menu items
     * (`isActive == true`, valid category) for both Guest and Customer Home screens.
     */
    fun bestSellingFoods(
        foods: List<Food>,
        categories: List<Category>,
        bestSellingCounts: Map<String, Long>,
        limit: Int = 10,
    ): List<BestSellingFoodItem> {
        if (bestSellingCounts.isEmpty() || limit <= 0) return emptyList()
        return visibleFoods(foods, categories)
            .mapNotNull { food ->
                val sold = bestSellingCounts[food.id] ?: 0L
                if (sold > 0L) BestSellingFoodItem(food = food, soldCount = sold) else null
            }
            .sortedWith(
                compareByDescending<BestSellingFoodItem> { it.soldCount }
                    .thenByDescending { it.food.isFeatured }
                    .thenByDescending { it.food.rating ?: -1.0 }
                    .thenBy { it.food.id }
            )
            .take(limit)
    }

    fun foodsByCategory(
        foods: List<Food>,
        categories: List<Category>,
        categoryId: String,
    ): List<Food> {
        if (categoryId.isBlank()) return emptyList()
        return visibleFoods(foods, categories).filter { food -> food.categoryId == categoryId }
    }

    fun findVisibleFoodById(foods: List<Food>, categories: List<Category>, foodId: String): Food? {
        if (foodId.isBlank()) return null
        return visibleFoods(foods, categories).firstOrNull { it.id == foodId }
    }

    fun recommendedFoodsFor(
        foods: List<Food>,
        categories: List<Category>,
        currentFoodId: String,
        currentCategoryId: String? = null,
    ): List<Food> {
        val candidates =
            visibleFoods(foods, categories).filter { food ->
                food.id != currentFoodId && food.isAvailable
            }
        return candidates.sortedWith(
            compareByDescending<Food> {
                    currentCategoryId != null && it.categoryId == currentCategoryId
                }
                .thenByDescending { it.isFeatured }
                .thenBy { it.id }
        )
    }
}
