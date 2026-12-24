package com.example.foodapp.domain.usecase

import com.example.foodapp.domain.model.FavoriteWriteResult
import com.example.foodapp.domain.model.SessionWriteGuard
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.repository.FavoriteRepository
import com.example.foodapp.domain.session.UserSessionManager
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ToggleFavoriteUseCase
@Inject
constructor(
    private val favoriteRepository: FavoriteRepository,
    private val userSessionManager: UserSessionManager,
) {
    private val inFlightKeys: MutableSet<String> = ConcurrentHashMap.newKeySet()

    suspend operator fun invoke(
        foodId: String,
        targetFavorite: Boolean,
        expectedUid: String? = null,
        expectedSessionGeneration: Long? = null,
    ): FavoriteWriteResult {
        val cleanFoodId = foodId.trim()
        if (cleanFoodId.isEmpty()) {
            return FavoriteWriteResult.StorageError("Invalid foodId")
        }
        val session = userSessionManager.sessionState.value
        val customer =
            when (session) {
                is UserSessionState.Customer -> session
                UserSessionState.Guest -> return FavoriteWriteResult.Unauthenticated
                else -> return FavoriteWriteResult.Unauthorized
            }
        val uid = customer.user.uid
        val gen = userSessionManager.currentSessionGeneration
        if (
            (expectedUid != null && expectedUid != uid) ||
                (expectedSessionGeneration != null && expectedSessionGeneration != gen)
        ) {
            return FavoriteWriteResult.Unauthorized
        }

        val flightKey = "$uid:$cleanFoodId"
        if (!inFlightKeys.add(flightKey)) {
            return FavoriteWriteResult.AlreadyInProgress
        }
        return try {
            val guard = SessionWriteGuard {
                val live = userSessionManager.sessionState.value
                live is UserSessionState.Customer &&
                    live.user.uid == uid &&
                    userSessionManager.currentSessionGeneration == gen
            }
            favoriteRepository.setFavorite(
                uid = uid,
                foodId = cleanFoodId,
                favorite = targetFavorite,
                sessionWriteGuard = guard,
            )
        } finally {
            inFlightKeys.remove(flightKey)
        }
    }
}
