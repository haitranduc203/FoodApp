package com.example.foodapp.domain.model

data class StoreSettings(
    val storeName: String,
    val address: String,
    val phone: String,
    val isAcceptingOrders: Boolean,
    val openingTime: String,
    val closingTime: String,
    val timezone: String,
    val shippingFeeVnd: Long,
    val freeShippingThresholdVnd: Long,
    val minimumOrderVnd: Long,
    val estimatedPreparationMinutes: Int,
    val updatedAt: Long,
)
