package com.example.foodapp.domain.model

enum class PriceRangeFilter {
    ALL,
    UNDER_50K,
    FROM_50K_TO_100K,
    OVER_100K,
}

enum class FoodAvailabilityFilter {
    ALL,
    AVAILABLE_ONLY,
    OUT_OF_STOCK_ONLY,
}

enum class FoodSortOption {
    POPULAR,
    PRICE_ASC,
    PRICE_DESC,
}

data class SearchFilterState(
    val query: String = "",
    val categoryId: String? = null,
    val priceRange: PriceRangeFilter = PriceRangeFilter.ALL,
    val availability: FoodAvailabilityFilter = FoodAvailabilityFilter.ALL,
    val sortOption: FoodSortOption = FoodSortOption.POPULAR,
) {
    val hasActiveFilters: Boolean
        get() =
            categoryId != null ||
                priceRange != PriceRangeFilter.ALL ||
                availability != FoodAvailabilityFilter.ALL ||
                sortOption != FoodSortOption.POPULAR

    val activeFilterCount: Int
        get() {
            var count = 0
            if (categoryId != null) count++
            if (priceRange != PriceRangeFilter.ALL) count++
            if (availability != FoodAvailabilityFilter.ALL) count++
            if (sortOption != FoodSortOption.POPULAR) count++
            return count
        }
}

object MenuSearchEngine {
    private val MULTI_WHITESPACE_REGEX = Regex("\\s+")

    /**
     * Normalizes Vietnamese food names and search queries for accent-insensitive, case-insensitive,
     * whitespace-normalized matching (including `đ`/`Đ` -> `d`).
     */
    fun normalizeQuery(raw: String): String {
        val collapsed = raw.trim().replace(MULTI_WHITESPACE_REGEX, " ")
        if (collapsed.isEmpty()) return ""
        return VietnameseTextNormalizer.normalizeForSearch(collapsed)
            .replace(MULTI_WHITESPACE_REGEX, " ")
    }

    /** Preserves user diacritics for history display while collapsing surrounding/inner spaces. */
    fun sanitizeForHistory(raw: String): String =
        raw.trim().replace(MULTI_WHITESPACE_REGEX, " ").take(MAX_HISTORY_QUERY_LENGTH)

    /**
     * Filters and sorts only customer-visible foods (`isActive == true` with valid category).
     * Hidden foods are never returned regardless of query or filters.
     */
    fun filterAndSort(
        foods: List<Food>,
        categories: List<Category>,
        filter: SearchFilterState,
        bestSellingCounts: Map<String, Long> = emptyMap(),
    ): List<Food> {
        val visible = MenuFilters.visibleFoods(foods = foods, categories = categories)
        val normalizedQuery = normalizeQuery(filter.query)
        val queryTokens = if (normalizedQuery.isEmpty()) emptyList() else normalizedQuery.split(' ')

        val filtered =
            visible.filter { food ->
                val matchesCategory =
                    filter.categoryId == null || food.categoryId == filter.categoryId
                val matchesPrice =
                    when (filter.priceRange) {
                        PriceRangeFilter.ALL -> true
                        PriceRangeFilter.UNDER_50K -> food.priceVnd < 50_000L
                        PriceRangeFilter.FROM_50K_TO_100K -> food.priceVnd in 50_000L..100_000L
                        PriceRangeFilter.OVER_100K -> food.priceVnd > 100_000L
                    }
                val matchesAvailability =
                    when (filter.availability) {
                        FoodAvailabilityFilter.ALL -> true
                        FoodAvailabilityFilter.AVAILABLE_ONLY -> food.isAvailable
                        FoodAvailabilityFilter.OUT_OF_STOCK_ONLY -> !food.isAvailable
                    }
                val matchesQuery =
                    if (queryTokens.isEmpty()) {
                        true
                    } else {
                        val normalizedName = normalizeQuery(food.name)
                        normalizedName.contains(normalizedQuery) ||
                            queryTokens.all { token -> normalizedName.contains(token) }
                    }
                matchesCategory && matchesPrice && matchesAvailability && matchesQuery
            }

        return when (filter.sortOption) {
            FoodSortOption.PRICE_ASC ->
                filtered.sortedWith(compareBy<Food> { it.priceVnd }.thenBy { it.id })
            FoodSortOption.PRICE_DESC ->
                filtered.sortedWith(compareByDescending<Food> { it.priceVnd }.thenBy { it.id })
            FoodSortOption.POPULAR ->
                filtered.sortedWith(
                    compareByDescending<Food> { bestSellingCounts[it.id] ?: 0L }
                        .thenByDescending { it.isFeatured }
                        .thenByDescending { it.rating ?: -1.0 }
                        .thenBy { it.id }
                )
        }
    }

    const val MAX_HISTORY_QUERY_LENGTH = 100
    const val MAX_HISTORY_ITEMS = 10
}
