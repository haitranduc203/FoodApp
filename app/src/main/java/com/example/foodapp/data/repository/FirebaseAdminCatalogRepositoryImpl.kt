package com.example.foodapp.data.repository

import com.example.foodapp.R
import com.example.foodapp.domain.model.AdminWriteResult
import com.example.foodapp.domain.model.SessionWriteGuard
import com.example.foodapp.domain.model.ValidatedCategoryPayload
import com.example.foodapp.domain.model.ValidatedFoodPayload
import com.example.foodapp.domain.model.ValidatedStoreSettingsPayload
import com.example.foodapp.domain.repository.AdminCatalogRepository
import com.example.foodapp.domain.repository.FoodRepository
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ServerValue
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout

@Singleton
class FirebaseAdminCatalogRepositoryImpl
internal constructor(
    private val firebaseDatabase: FirebaseDatabase,
    private val isRtdbConnectedProvider: () -> Boolean,
    private val writeTimeoutMillis: Long = DEFAULT_WRITE_TIMEOUT_MILLIS,
) : AdminCatalogRepository {

    @Inject
    constructor(
        firebaseDatabase: FirebaseDatabase,
        foodRepository: FoodRepository,
    ) : this(
        firebaseDatabase = firebaseDatabase,
        isRtdbConnectedProvider = { foodRepository.isRtdbConnected.value },
    )

    override suspend fun saveCategory(
        payload: ValidatedCategoryPayload,
        sessionWriteGuard: SessionWriteGuard,
    ): AdminWriteResult<String> {
        if (!sessionWriteGuard.isWriteStillAuthorized()) return AdminWriteResult.Unauthorized
        if (!isRtdbConnectedProvider()) return AdminWriteResult.NetworkError

        val nodeMap =
            mapOf<String, Any>(
                "id" to payload.id,
                "name" to payload.name,
                "imagePath" to payload.imagePath,
            )
        val targetRef = firebaseDatabase.getReference("Category").child(payload.id)
        return executeGuardedWrite(
            sessionWriteGuard = sessionWriteGuard,
            writeBlock = { completion -> targetRef.setValue(nodeMap, completion) },
            onSuccess = { payload.id },
        )
    }

    override suspend fun saveFood(
        payload: ValidatedFoodPayload,
        sessionWriteGuard: SessionWriteGuard,
    ): AdminWriteResult<String> {
        if (!sessionWriteGuard.isWriteStillAuthorized()) return AdminWriteResult.Unauthorized
        if (!isRtdbConnectedProvider()) return AdminWriteResult.NetworkError

        val createdAtValue: Any =
            if (
                payload.isCreate ||
                    payload.existingCreatedAt == null ||
                    payload.existingCreatedAt <= 0L
            ) {
                ServerValue.TIMESTAMP
            } else {
                payload.existingCreatedAt
            }

        val nodeMap =
            linkedMapOf<String, Any?>(
                "id" to payload.id,
                "categoryId" to payload.categoryId,
                "name" to payload.name,
                "description" to payload.description,
                "priceVnd" to payload.priceVnd,
                "imagePath" to payload.imagePath,
                "preparationTimeMinutes" to payload.preparationTimeMinutes,
                "rating" to payload.rating,
                "calories" to payload.calories,
                "isActive" to payload.isActive,
                "isAvailable" to payload.isAvailable,
                "isFeatured" to payload.isFeatured,
                "createdAt" to createdAtValue,
                "updatedAt" to ServerValue.TIMESTAMP,
            )
        val targetRef = firebaseDatabase.getReference("Foods").child(payload.id)
        return executeGuardedWrite(
            sessionWriteGuard = sessionWriteGuard,
            writeBlock = { completion -> targetRef.updateChildren(nodeMap, completion) },
            onSuccess = { payload.id },
        )
    }

    override suspend fun updateFoodFlags(
        foodId: String,
        isActive: Boolean?,
        isAvailable: Boolean?,
        isFeatured: Boolean?,
        sessionWriteGuard: SessionWriteGuard,
    ): AdminWriteResult<Unit> {
        val cleanId = foodId.trim()
        if (cleanId.isEmpty()) {
            return AdminWriteResult.ValidationError(R.string.admin_menu_err_invalid_id)
        }
        if (!sessionWriteGuard.isWriteStillAuthorized()) return AdminWriteResult.Unauthorized
        if (!isRtdbConnectedProvider()) return AdminWriteResult.NetworkError

        val updates = linkedMapOf<String, Any?>()
        if (isActive != null) {
            updates["isActive"] = isActive
            if (!isActive) {
                updates["isFeatured"] = false
            }
        }
        if (isAvailable != null) {
            updates["isAvailable"] = isAvailable
        }
        if (isFeatured != null && isActive != false) {
            updates["isFeatured"] = isFeatured
        }
        if (updates.isEmpty()) return AdminWriteResult.Success(Unit)
        updates["updatedAt"] = ServerValue.TIMESTAMP

        val targetRef = firebaseDatabase.getReference("Foods").child(cleanId)
        return executeGuardedWrite(
            sessionWriteGuard = sessionWriteGuard,
            writeBlock = { completion -> targetRef.updateChildren(updates, completion) },
            onSuccess = { Unit },
        )
    }

    override suspend fun saveStoreSettings(
        payload: ValidatedStoreSettingsPayload,
        sessionWriteGuard: SessionWriteGuard,
    ): AdminWriteResult<Unit> {
        if (!sessionWriteGuard.isWriteStillAuthorized()) return AdminWriteResult.Unauthorized
        if (!isRtdbConnectedProvider()) return AdminWriteResult.NetworkError

        val nodeMap =
            mapOf<String, Any>(
                "storeName" to payload.storeName,
                "address" to payload.address,
                "phone" to payload.phone,
                "isAcceptingOrders" to payload.isAcceptingOrders,
                "openingTime" to payload.openingTime,
                "closingTime" to payload.closingTime,
                "timezone" to payload.timezone,
                "shippingFeeVnd" to payload.shippingFeeVnd,
                "freeShippingThresholdVnd" to payload.freeShippingThresholdVnd,
                "minimumOrderVnd" to payload.minimumOrderVnd,
                "estimatedPreparationMinutes" to payload.estimatedPreparationMinutes,
                "updatedAt" to ServerValue.TIMESTAMP,
            )
        val targetRef = firebaseDatabase.getReference("StoreSettings")
        return executeGuardedWrite(
            sessionWriteGuard = sessionWriteGuard,
            writeBlock = { completion -> targetRef.setValue(nodeMap, completion) },
            onSuccess = { Unit },
        )
    }

    private suspend fun <T> executeGuardedWrite(
        sessionWriteGuard: SessionWriteGuard,
        writeBlock: (DatabaseReference.CompletionListener) -> Unit,
        onSuccess: () -> T,
    ): AdminWriteResult<T> {
        return try {
            withTimeout(writeTimeoutMillis) {
                suspendCancellableCoroutine<Unit> { cont ->
                    // Synchronous guard immediately before dispatching SDK write (zero suspend gap)
                    if (!sessionWriteGuard.isWriteStillAuthorized()) {
                        cont.resumeWithException(AdminSessionAbortedBeforeWriteException())
                        return@suspendCancellableCoroutine
                    }
                    if (!isRtdbConnectedProvider()) {
                        cont.resumeWithException(AdminOfflineBeforeWriteException())
                        return@suspendCancellableCoroutine
                    }
                    writeBlock(
                        DatabaseReference.CompletionListener { error, _ ->
                            if (!cont.isActive) return@CompletionListener
                            if (error == null) {
                                cont.resume(Unit)
                            } else {
                                cont.resumeWithException(AdminDatabaseWriteException(error))
                            }
                        }
                    )
                }
            }
            AdminWriteResult.Success(onSuccess())
        } catch (_: AdminSessionAbortedBeforeWriteException) {
            AdminWriteResult.Unauthorized
        } catch (_: AdminOfflineBeforeWriteException) {
            AdminWriteResult.NetworkError
        } catch (_: TimeoutCancellationException) {
            AdminWriteResult.NetworkError
        } catch (e: CancellationException) {
            throw e
        } catch (e: AdminDatabaseWriteException) {
            mapDatabaseError(e.error)
        } catch (e: Exception) {
            AdminWriteResult.StorageError(e.message)
        }
    }

    private fun <T> mapDatabaseError(error: DatabaseError): AdminWriteResult<T> =
        when (error.code) {
            DatabaseError.PERMISSION_DENIED -> AdminWriteResult.Unauthorized
            DatabaseError.DISCONNECTED,
            DatabaseError.NETWORK_ERROR,
            DatabaseError.UNAVAILABLE -> AdminWriteResult.NetworkError
            else -> AdminWriteResult.StorageError(error.message)
        }

    private class AdminSessionAbortedBeforeWriteException : Exception()

    private class AdminOfflineBeforeWriteException : Exception()

    private class AdminDatabaseWriteException(val error: DatabaseError) : Exception(error.message)

    companion object {
        private const val DEFAULT_WRITE_TIMEOUT_MILLIS = 15_000L
    }
}
