package com.example.foodapp.data.mapper

import com.example.foodapp.data.local.entity.CartEntity
import com.example.foodapp.domain.model.CartItem
import com.example.foodapp.domain.model.CartOwner
import com.example.foodapp.domain.model.CartRules

object CartEntityMapper {

    fun toDomain(entity: CartEntity): CartItem =
        CartItem(
            foodId = entity.foodId,
            foodName = entity.foodName,
            imagePath = entity.imagePath,
            unitPriceVnd = entity.unitPriceVnd,
            quantity = entity.quantity,
            note = entity.normalizedNote,
            id = entity.id,
            owner = CartOwner.fromStorageKey(entity.ownerKey),
            createdAt = entity.createdAt,
            updatedAt = entity.updatedAt,
        )

    fun toEntity(item: CartItem): CartEntity =
        CartEntity(
            id = item.id,
            ownerKey = item.owner.storageKey,
            foodId = item.foodId,
            foodName = item.foodName,
            imagePath = item.imagePath,
            unitPriceVnd = item.unitPriceVnd,
            quantity = item.quantity,
            normalizedNote = CartRules.normalizeNote(item.note),
            createdAt = item.createdAt,
            updatedAt = item.updatedAt,
        )
}
