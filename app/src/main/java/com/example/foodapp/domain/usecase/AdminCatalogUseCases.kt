package com.example.foodapp.domain.usecase

import com.example.foodapp.domain.model.AdminCatalogIdGenerator
import com.example.foodapp.domain.model.AdminCatalogValidators
import com.example.foodapp.domain.model.AdminCategoryDraft
import com.example.foodapp.domain.model.AdminFoodDraft
import com.example.foodapp.domain.model.AdminStoreSettingsDraft
import com.example.foodapp.domain.model.AdminWriteResult
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.SessionWriteGuard
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.repository.AdminCatalogRepository
import com.example.foodapp.domain.repository.FoodRepository
import com.example.foodapp.domain.session.UserSessionManager
import javax.inject.Inject

private fun buildAdminSessionWriteGuard(
    userSessionManager: UserSessionManager,
    expectedActorUid: String,
    expectedSessionGeneration: Long,
): SessionWriteGuard = SessionWriteGuard {
    val current = userSessionManager.sessionState.value
    current is UserSessionState.Admin &&
        current.user.uid == expectedActorUid &&
        userSessionManager.currentSessionGeneration == expectedSessionGeneration
}

class SaveCategoryUseCase
@Inject
constructor(
    private val adminCatalogRepository: AdminCatalogRepository,
    private val userSessionManager: UserSessionManager,
) {
    suspend operator fun invoke(
        draft: AdminCategoryDraft,
        expectedActorUid: String,
        expectedSessionGeneration: Long,
        idGenerator: (() -> String)? = null,
    ): AdminWriteResult<String> {
        val guard =
            buildAdminSessionWriteGuard(
                userSessionManager = userSessionManager,
                expectedActorUid = expectedActorUid,
                expectedSessionGeneration = expectedSessionGeneration,
            )
        if (!guard.isWriteStillAuthorized()) return AdminWriteResult.Unauthorized

        val stableId =
            idGenerator?.invoke()
                ?: draft.createId.trim().takeIf { it.isNotEmpty() }
                ?: AdminCatalogIdGenerator.newCategoryId()

        val validated =
            when (val res = AdminCatalogValidators.validateCategory(draft, stableId)) {
                is AdminWriteResult.Success -> res.data
                is AdminWriteResult.ValidationError -> return res
                is AdminWriteResult.Conflict -> return res
                AdminWriteResult.Unauthorized -> return AdminWriteResult.Unauthorized
                AdminWriteResult.NetworkError -> return AdminWriteResult.NetworkError
                is AdminWriteResult.StorageError -> return res
            }
        return adminCatalogRepository.saveCategory(validated, guard)
    }
}

class SaveFoodUseCase
@Inject
constructor(
    private val adminCatalogRepository: AdminCatalogRepository,
    private val foodRepository: FoodRepository,
    private val userSessionManager: UserSessionManager,
) {
    suspend operator fun invoke(
        draft: AdminFoodDraft,
        expectedActorUid: String,
        expectedSessionGeneration: Long,
        idGenerator: (() -> String)? = null,
    ): AdminWriteResult<String> {
        val guard =
            buildAdminSessionWriteGuard(
                userSessionManager = userSessionManager,
                expectedActorUid = expectedActorUid,
                expectedSessionGeneration = expectedSessionGeneration,
            )
        if (!guard.isWriteStillAuthorized()) return AdminWriteResult.Unauthorized

        val existingCategoryIds =
            (foodRepository.categoriesState.value as? DataStreamState.Success)
                ?.data
                ?.map { it.id }
                ?.toSet()
                .orEmpty()

        val stableId =
            idGenerator?.invoke()
                ?: draft.createId.trim().takeIf { it.isNotEmpty() }
                ?: AdminCatalogIdGenerator.newFoodId()

        val validated =
            when (
                val res =
                    AdminCatalogValidators.validateFood(
                        draft = draft,
                        existingCategoryIds = existingCategoryIds,
                        generatedId = stableId,
                    )
            ) {
                is AdminWriteResult.Success -> res.data
                is AdminWriteResult.ValidationError -> return res
                is AdminWriteResult.Conflict -> return res
                AdminWriteResult.Unauthorized -> return AdminWriteResult.Unauthorized
                AdminWriteResult.NetworkError -> return AdminWriteResult.NetworkError
                is AdminWriteResult.StorageError -> return res
            }
        return adminCatalogRepository.saveFood(validated, guard)
    }
}

class UpdateFoodFlagsUseCase
@Inject
constructor(
    private val adminCatalogRepository: AdminCatalogRepository,
    private val userSessionManager: UserSessionManager,
) {
    suspend operator fun invoke(
        foodId: String,
        isActive: Boolean? = null,
        isAvailable: Boolean? = null,
        isFeatured: Boolean? = null,
        expectedActorUid: String,
        expectedSessionGeneration: Long,
    ): AdminWriteResult<Unit> {
        val guard =
            buildAdminSessionWriteGuard(
                userSessionManager = userSessionManager,
                expectedActorUid = expectedActorUid,
                expectedSessionGeneration = expectedSessionGeneration,
            )
        if (!guard.isWriteStillAuthorized()) return AdminWriteResult.Unauthorized
        return adminCatalogRepository.updateFoodFlags(
            foodId = foodId,
            isActive = isActive,
            isAvailable = isAvailable,
            isFeatured = isFeatured,
            sessionWriteGuard = guard,
        )
    }
}

class SaveStoreSettingsUseCase
@Inject
constructor(
    private val adminCatalogRepository: AdminCatalogRepository,
    private val userSessionManager: UserSessionManager,
) {
    suspend operator fun invoke(
        draft: AdminStoreSettingsDraft,
        expectedActorUid: String,
        expectedSessionGeneration: Long,
    ): AdminWriteResult<Unit> {
        val guard =
            buildAdminSessionWriteGuard(
                userSessionManager = userSessionManager,
                expectedActorUid = expectedActorUid,
                expectedSessionGeneration = expectedSessionGeneration,
            )
        if (!guard.isWriteStillAuthorized()) return AdminWriteResult.Unauthorized

        val validated =
            when (val res = AdminCatalogValidators.validateStoreSettings(draft)) {
                is AdminWriteResult.Success -> res.data
                is AdminWriteResult.ValidationError -> return res
                is AdminWriteResult.Conflict -> return res
                AdminWriteResult.Unauthorized -> return AdminWriteResult.Unauthorized
                AdminWriteResult.NetworkError -> return AdminWriteResult.NetworkError
                is AdminWriteResult.StorageError -> return res
            }
        return adminCatalogRepository.saveStoreSettings(validated, guard)
    }
}
