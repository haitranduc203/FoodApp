package com.example.foodapp.domain.model

data class Food(
    val id: String,
    val categoryId: String,
    val name: String,
    val description: String,
    val priceVnd: Long,
    val imagePath: String,
    val rating: Double?,
    val preparationTimeMinutes: Int,
    val calories: Int?,
    val isActive: Boolean,
    val isAvailable: Boolean,
    val isFeatured: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
) {
    val canBeOrdered: Boolean
        get() = isActive && isAvailable && priceVnd > 0L
}
