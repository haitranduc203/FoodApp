package com.example.foodapp.data.repository

import com.example.foodapp.R
import com.example.foodapp.domain.model.AdminCatalogValidators
import com.example.foodapp.domain.model.AdminWriteResult
import com.example.foodapp.domain.model.Food
import com.example.foodapp.domain.model.SessionWriteGuard
import com.example.foodapp.domain.model.StoreSettings
import com.example.foodapp.domain.model.ValidatedCategoryPayload
import com.example.foodapp.domain.model.ValidatedFoodPayload
import com.example.foodapp.domain.model.ValidatedStoreSettingsPayload
import com.example.foodapp.domain.repository.AdminCatalogRepository
import com.example.foodapp.domain.repository.FoodRepository
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.MutableData
import com.google.firebase.database.ServerValue
import com.google.firebase.database.Transaction
import com.google.firebase.database.ValueEventListener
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

        val targetRef = firebaseDatabase.getReference("Category").child(payload.id)
        return executeGuardedTransaction(
            targetRef = targetRef,
            sessionWriteGuard = sessionWriteGuard,
            mutate = { currentData ->
                val existing = currentData.value as? Map<*, *>
                if (payload.isCreate) {
                    if (existing == null) {
                        val created = linkedMapOf<String, Any>()
                        created["id"] = payload.id
                        created["name"] = payload.name
                        created["imagePath"] = payload.imagePath
                        currentData.value = created
                        return@executeGuardedTransaction TxAction.Commit
                    }
                    return@executeGuardedTransaction if (
                        matchesCategoryCreateIntent(existing, payload)
                    ) {
                        TxAction.PassThrough
                    } else {
                        TxAction.Conflict
                    }
                }
                if (existing == null) {
                    if (payload.baseName == null && payload.baseImagePath == null) {
                        // Explicit custom-ID create (no base snapshot from an existing record)
                        val created = linkedMapOf<String, Any>()
                        created["id"] = payload.id
                        created["name"] = payload.name
                        created["imagePath"] = payload.imagePath
                        currentData.value = created
                        return@executeGuardedTransaction TxAction.Commit
                    }
                    return@executeGuardedTransaction TxAction.PassThrough
                }
                val serverName = existing["name"]?.toString()
                val serverImage = existing["imagePath"]?.toString()
                if (
                    (payload.baseName != null && serverName != payload.baseName) ||
                        (payload.baseImagePath != null && serverImage != payload.baseImagePath)
                ) {
                    return@executeGuardedTransaction TxAction.Conflict
                }
                val updated = linkedMapOf<String, Any>()
                updated["id"] = payload.id
                updated["name"] = payload.name
                updated["imagePath"] = payload.imagePath
                currentData.value = updated
                TxAction.Commit
            },
            verifySnapshot = { snapshot -> snapshot != null && snapshot.exists() },
            onSuccess = { payload.id },
        )
    }

    override suspend fun saveFood(
        payload: ValidatedFoodPayload,
        sessionWriteGuard: SessionWriteGuard,
    ): AdminWriteResult<String> {
        if (!sessionWriteGuard.isWriteStillAuthorized()) return AdminWriteResult.Unauthorized
        if (!isRtdbConnectedProvider()) return AdminWriteResult.NetworkError

        val targetRef = firebaseDatabase.getReference("Foods").child(payload.id)
        return executeGuardedTransaction(
            targetRef = targetRef,
            sessionWriteGuard = sessionWriteGuard,
            mutate = { currentData ->
                val existing = currentData.value as? Map<*, *>
                if (payload.isCreate) {
                    if (existing == null) {
                        currentData.value = buildNewFoodMap(payload)
                        return@executeGuardedTransaction TxAction.Commit
                    }
                    return@executeGuardedTransaction if (
                        matchesFoodCreateIntent(existing, payload)
                    ) {
                        TxAction.PassThrough
                    } else {
                        TxAction.Conflict
                    }
                }
                if (existing == null) {
                    if (
                        payload.baseSnapshot == null &&
                            payload.baseUpdatedAt == null &&
                            payload.existingCreatedAt == null
                    ) {
                        // Explicit custom-ID create (no base snapshot / createdAt from existing)
                        currentData.value = buildNewFoodMap(payload)
                        return@executeGuardedTransaction TxAction.Commit
                    }
                    return@executeGuardedTransaction TxAction.PassThrough
                }
                val serverCreatedAt = (existing["createdAt"] as? Number)?.toLong()
                if (serverCreatedAt == null || serverCreatedAt <= 0L) {
                    return@executeGuardedTransaction TxAction.Conflict
                }
                if (payload.baseSnapshot != null) {
                    if (!matchesFoodBaseSnapshot(existing, payload.baseSnapshot)) {
                        return@executeGuardedTransaction TxAction.Conflict
                    }
                } else if (payload.baseUpdatedAt != null) {
                    val serverUpdatedAt = (existing["updatedAt"] as? Number)?.toLong()
                    if (serverUpdatedAt != null && serverUpdatedAt != payload.baseUpdatedAt) {
                        return@executeGuardedTransaction TxAction.Conflict
                    }
                }

                val updated = linkedMapOf<String, Any?>()
                updated["id"] = payload.id
                updated["categoryId"] = payload.categoryId
                updated["name"] = payload.name
                updated["description"] = payload.description
                updated["priceVnd"] = payload.priceVnd
                updated["imagePath"] = payload.imagePath
                updated["preparationTimeMinutes"] = payload.preparationTimeMinutes
                if (payload.rating != null) {
                    updated["rating"] = payload.rating
                }
                if (payload.calories != null) {
                    updated["calories"] = payload.calories
                }
                updated["isActive"] = payload.isActive
                updated["isAvailable"] = payload.isAvailable
                updated["isFeatured"] = payload.isFeatured
                // P2-05: Always preserve server-authoritative createdAt, never local estimated
                // timestamp
                updated["createdAt"] = serverCreatedAt
                updated["updatedAt"] = ServerValue.TIMESTAMP
                currentData.value = updated
                TxAction.Commit
            },
            verifySnapshot = { snapshot -> snapshot != null && snapshot.exists() },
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

        val targetRef = firebaseDatabase.getReference("StoreSettings")
        return executeGuardedTransaction(
            targetRef = targetRef,
            sessionWriteGuard = sessionWriteGuard,
            mutate = { currentData ->
                val existing = currentData.value as? Map<*, *>
                if (existing != null) {
                    if (payload.baseSettings != null) {
                        if (!matchesStoreSettingsBase(existing, payload.baseSettings)) {
                            return@executeGuardedTransaction TxAction.Conflict
                        }
                    } else if (payload.baseUpdatedAt != null) {
                        val serverUpdatedAt = (existing["updatedAt"] as? Number)?.toLong()
                        if (serverUpdatedAt != null && serverUpdatedAt != payload.baseUpdatedAt) {
                            return@executeGuardedTransaction TxAction.Conflict
                        }
                    }
                }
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
                currentData.value = nodeMap
                TxAction.Commit
            },
            verifySnapshot = { snapshot -> snapshot != null && snapshot.exists() },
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
            mapDatabaseError(e.error, sessionWriteGuard)
        } catch (e: Exception) {
            AdminWriteResult.StorageError(e.message)
        }
    }

    private enum class TxAction {
        Commit,
        PassThrough,
        Conflict,
    }

    private suspend fun <T> executeGuardedTransaction(
        targetRef: DatabaseReference,
        sessionWriteGuard: SessionWriteGuard,
        mutate: (MutableData) -> TxAction,
        verifySnapshot: (DataSnapshot?) -> Boolean,
        onSuccess: () -> T,
    ): AdminWriteResult<T> {
        return try {
            var conflictDetected = false
            val committedSnapshot =
                withTimeout(writeTimeoutMillis) {
                    suspendCancellableCoroutine<DataSnapshot?> { cont ->
                        if (!sessionWriteGuard.isWriteStillAuthorized()) {
                            cont.resumeWithException(AdminSessionAbortedBeforeWriteException())
                            return@suspendCancellableCoroutine
                        }
                        if (!isRtdbConnectedProvider()) {
                            cont.resumeWithException(AdminOfflineBeforeWriteException())
                            return@suspendCancellableCoroutine
                        }
                        targetRef.runTransaction(
                            object : Transaction.Handler {
                                override fun doTransaction(
                                    currentData: MutableData
                                ): Transaction.Result {
                                    conflictDetected = false
                                    if (!sessionWriteGuard.isWriteStillAuthorized()) {
                                        return Transaction.abort()
                                    }
                                    return when (mutate(currentData)) {
                                        TxAction.Commit,
                                        TxAction.PassThrough -> Transaction.success(currentData)
                                        TxAction.Conflict -> {
                                            conflictDetected = true
                                            Transaction.abort()
                                        }
                                    }
                                }

                                override fun onComplete(
                                    error: DatabaseError?,
                                    committed: Boolean,
                                    currentData: DataSnapshot?,
                                ) {
                                    if (!cont.isActive) return
                                    when {
                                        error != null ->
                                            cont.resumeWithException(
                                                AdminDatabaseWriteException(error)
                                            )
                                        conflictDetected ->
                                            cont.resumeWithException(
                                                AdminConcurrentConflictException()
                                            )
                                        !committed -> {
                                            if (!sessionWriteGuard.isWriteStillAuthorized()) {
                                                cont.resumeWithException(
                                                    AdminSessionAbortedBeforeWriteException()
                                                )
                                            } else {
                                                cont.resumeWithException(
                                                    AdminConcurrentConflictException()
                                                )
                                            }
                                        }
                                        else -> cont.resume(currentData)
                                    }
                                }
                            }
                        )
                    }
                }
            if (!verifySnapshot(committedSnapshot)) {
                AdminWriteResult.Conflict(R.string.admin_write_error_conflict)
            } else {
                AdminWriteResult.Success(onSuccess())
            }
        } catch (_: AdminSessionAbortedBeforeWriteException) {
            AdminWriteResult.Unauthorized
        } catch (_: AdminConcurrentConflictException) {
            AdminWriteResult.Conflict(R.string.admin_write_error_conflict)
        } catch (_: AdminOfflineBeforeWriteException) {
            AdminWriteResult.NetworkError
        } catch (_: TimeoutCancellationException) {
            AdminWriteResult.NetworkError
        } catch (e: CancellationException) {
            throw e
        } catch (e: AdminDatabaseWriteException) {
            mapDatabaseError(e.error, sessionWriteGuard)
        } catch (e: Exception) {
            AdminWriteResult.StorageError(e.message)
        }
    }

    private suspend fun readNodeOnceIfOnline(ref: DatabaseReference): DataSnapshot? {
        return try {
            withTimeout(minOf(writeTimeoutMillis, 5_000L)) {
                suspendCancellableCoroutine { cont ->
                    val listener =
                        object : ValueEventListener {
                            override fun onDataChange(snapshot: DataSnapshot) {
                                if (cont.isActive) cont.resume(snapshot)
                            }

                            override fun onCancelled(error: DatabaseError) {
                                if (cont.isActive) cont.resume(null)
                            }
                        }
                    ref.addListenerForSingleValueEvent(listener)
                    cont.invokeOnCancellation { ref.removeEventListener(listener) }
                }
            }
        } catch (e: CancellationException) {
            if (e is TimeoutCancellationException) null else throw e
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun <T> mapDatabaseError(
        error: DatabaseError,
        sessionWriteGuard: SessionWriteGuard,
    ): AdminWriteResult<T> =
        when (error.code) {
            DatabaseError.PERMISSION_DENIED -> {
                if (!sessionWriteGuard.isWriteStillAuthorized()) {
                    AdminWriteResult.Unauthorized
                } else if (isServerRoleStillAdmin()) {
                    // P2-05: Admin still holds ADMIN role; PERMISSION_DENIED came from a schema
                    // validation rule rather than revocation -> do not wipe editor draft.
                    AdminWriteResult.ValidationError(R.string.admin_write_error_rejected_by_rules)
                } else {
                    AdminWriteResult.Unauthorized
                }
            }
            DatabaseError.DISCONNECTED,
            DatabaseError.NETWORK_ERROR,
            DatabaseError.UNAVAILABLE -> AdminWriteResult.NetworkError
            else -> AdminWriteResult.StorageError(error.message)
        }

    private suspend fun isServerRoleStillAdmin(): Boolean {
        val uid =
            runCatching { FirebaseAuth.getInstance().currentUser?.uid }.getOrNull() ?: return false
        val roleSnap = readNodeOnceIfOnline(firebaseDatabase.getReference("Roles").child(uid))
        return roleSnap?.getValue(String::class.java) == "ADMIN"
    }

    private fun buildNewFoodMap(payload: ValidatedFoodPayload): MutableMap<String, Any?> {
        val created = linkedMapOf<String, Any?>()
        created["id"] = payload.id
        created["categoryId"] = payload.categoryId
        created["name"] = payload.name
        created["description"] = payload.description
        created["priceVnd"] = payload.priceVnd
        created["imagePath"] = payload.imagePath
        created["preparationTimeMinutes"] = payload.preparationTimeMinutes
        if (payload.rating != null) {
            created["rating"] = payload.rating
        }
        if (payload.calories != null) {
            created["calories"] = payload.calories
        }
        created["isActive"] = payload.isActive
        created["isAvailable"] = payload.isAvailable
        created["isFeatured"] = payload.isFeatured
        created["createdAt"] = ServerValue.TIMESTAMP
        created["updatedAt"] = ServerValue.TIMESTAMP
        return created
    }

    private fun matchesCategoryCreateIntent(
        existing: Map<*, *>,
        payload: ValidatedCategoryPayload,
    ): Boolean {
        return existing["id"]?.toString() == payload.id &&
            existing["name"]?.toString() == payload.name &&
            existing["imagePath"]?.toString() == payload.imagePath
    }

    private fun matchesFoodCreateIntent(
        existing: Map<*, *>,
        payload: ValidatedFoodPayload,
    ): Boolean {
        val serverPrice = (existing["priceVnd"] as? Number)?.toLong()
        val serverPrep = (existing["preparationTimeMinutes"] as? Number)?.toInt()
        val serverCalories = parseServerOptionalInt(existing, "calories") ?: return false
        val serverRating = parseServerOptionalFiniteDouble(existing, "rating") ?: return false
        return existing["id"]?.toString() == payload.id &&
            existing["categoryId"]?.toString() == payload.categoryId &&
            existing["name"]?.toString() == payload.name &&
            existing["description"]?.toString() == payload.description &&
            serverPrice == payload.priceVnd &&
            existing["imagePath"]?.toString() == payload.imagePath &&
            serverPrep == payload.preparationTimeMinutes &&
            serverCalories.value == payload.calories &&
            AdminCatalogValidators.ratingsEqual(serverRating.value, payload.rating) &&
            (existing["isActive"] as? Boolean) == payload.isActive &&
            (existing["isAvailable"] as? Boolean) == payload.isAvailable &&
            (existing["isFeatured"] as? Boolean) == payload.isFeatured
    }

    private fun matchesFoodBaseSnapshot(existing: Map<*, *>, base: Food): Boolean {
        val serverPrice = (existing["priceVnd"] as? Number)?.toLong()
        val serverPrep = (existing["preparationTimeMinutes"] as? Number)?.toInt()
        val serverCalories = parseServerOptionalInt(existing, "calories") ?: return false
        val serverRating = parseServerOptionalFiniteDouble(existing, "rating") ?: return false
        return existing["categoryId"]?.toString() == base.categoryId &&
            existing["name"]?.toString() == base.name &&
            existing["description"]?.toString() == base.description &&
            serverPrice == base.priceVnd &&
            existing["imagePath"]?.toString() == base.imagePath &&
            serverPrep == base.preparationTimeMinutes &&
            serverCalories.value == base.calories &&
            AdminCatalogValidators.ratingsEqual(serverRating.value, base.rating) &&
            (existing["isActive"] as? Boolean) == base.isActive &&
            (existing["isAvailable"] as? Boolean) == base.isAvailable &&
            (existing["isFeatured"] as? Boolean) == base.isFeatured
    }

    private data class OptionalParsedValue<T>(val value: T?)

    private fun parseServerOptionalInt(
        existing: Map<*, *>,
        key: String,
    ): OptionalParsedValue<Int>? {
        val raw = existing[key] ?: return OptionalParsedValue(null)
        return when (raw) {
            is Int -> OptionalParsedValue(raw)
            is Long ->
                if (raw in Int.MIN_VALUE..Int.MAX_VALUE) OptionalParsedValue(raw.toInt()) else null
            is Number -> {
                val d = raw.toDouble()
                if (
                    d.isFinite() &&
                        d % 1.0 == 0.0 &&
                        d in Int.MIN_VALUE.toDouble()..Int.MAX_VALUE.toDouble()
                ) {
                    OptionalParsedValue(d.toInt())
                } else {
                    null
                }
            }
            else -> null
        }
    }

    private fun parseServerOptionalFiniteDouble(
        existing: Map<*, *>,
        key: String,
    ): OptionalParsedValue<Double>? {
        val raw = existing[key] ?: return OptionalParsedValue(null)
        val num = raw as? Number ?: return null
        val d = num.toDouble()
        return if (d.isFinite()) OptionalParsedValue(AdminCatalogValidators.normalizeRating(d))
        else null
    }

    private fun matchesStoreSettingsBase(existing: Map<*, *>, base: StoreSettings): Boolean {
        return existing["storeName"]?.toString() == base.storeName &&
            existing["address"]?.toString() == base.address &&
            existing["phone"]?.toString() == base.phone &&
            (existing["isAcceptingOrders"] as? Boolean) == base.isAcceptingOrders &&
            existing["openingTime"]?.toString() == base.openingTime &&
            existing["closingTime"]?.toString() == base.closingTime &&
            existing["timezone"]?.toString() == base.timezone &&
            (existing["shippingFeeVnd"] as? Number)?.toLong() == base.shippingFeeVnd &&
            (existing["freeShippingThresholdVnd"] as? Number)?.toLong() ==
                base.freeShippingThresholdVnd &&
            (existing["minimumOrderVnd"] as? Number)?.toLong() == base.minimumOrderVnd &&
            (existing["estimatedPreparationMinutes"] as? Number)?.toInt() ==
                base.estimatedPreparationMinutes
    }

    private class AdminSessionAbortedBeforeWriteException : Exception()

    private class AdminConcurrentConflictException : Exception()

    private class AdminOfflineBeforeWriteException : Exception()

    private class AdminDatabaseWriteException(val error: DatabaseError) : Exception(error.message)

    companion object {
        private const val DEFAULT_WRITE_TIMEOUT_MILLIS = 15_000L
    }
}
