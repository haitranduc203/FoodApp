package com.example.foodapp.data.remote.dto

import androidx.annotation.Keep
import com.google.firebase.database.IgnoreExtraProperties
import com.google.firebase.database.PropertyName

@Keep
@IgnoreExtraProperties
data class StoreSettingsDto(
    var storeName: String? = null,
    var address: String? = null,
    var phone: String? = null,
    @get:PropertyName("isAcceptingOrders")
    @set:PropertyName("isAcceptingOrders")
    var isAcceptingOrders: Boolean? = null,
    var openingTime: String? = null,
    var closingTime: String? = null,
    var timezone: String? = null,
    var shippingFeeVnd: Long? = null,
    var freeShippingThresholdVnd: Long? = null,
    var minimumOrderVnd: Long? = null,
    var estimatedPreparationMinutes: Int? = null,
    var updatedAt: Long? = null,
)
