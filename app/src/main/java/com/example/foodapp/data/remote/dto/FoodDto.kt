package com.example.foodapp.data.remote.dto

import androidx.annotation.Keep
import com.google.firebase.database.IgnoreExtraProperties
import com.google.firebase.database.PropertyName

@Keep
@IgnoreExtraProperties
data class FoodDto(
    var id: String? = null,
    var categoryId: String? = null,
    var name: String? = null,
    var description: String? = null,
    var priceVnd: Long? = null,
    var imagePath: String? = null,
    var rating: Double? = null,
    var preparationTimeMinutes: Int? = null,
    var calories: Int? = null,
    @get:PropertyName("isActive") @set:PropertyName("isActive") var isActive: Boolean? = null,
    @get:PropertyName("isAvailable")
    @set:PropertyName("isAvailable")
    var isAvailable: Boolean? = null,
    @get:PropertyName("isFeatured") @set:PropertyName("isFeatured") var isFeatured: Boolean? = null,
    var createdAt: Long? = null,
    var updatedAt: Long? = null,
)
