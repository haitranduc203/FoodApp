package com.example.foodapp.domain.model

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
