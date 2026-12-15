package com.example.foodapp.data.remote.dto

import androidx.annotation.Keep
import com.google.firebase.database.IgnoreExtraProperties

@Keep
@IgnoreExtraProperties
data class CategoryDto(
    var id: String? = null,
    var name: String? = null,
    var imagePath: String? = null,
)
