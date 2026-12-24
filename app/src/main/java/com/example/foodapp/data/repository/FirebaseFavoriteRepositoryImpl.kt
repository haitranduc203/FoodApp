package com.example.foodapp.data.repository

import com.example.foodapp.di.ApplicationScope
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.FavoriteRecord
import com.example.foodapp.domain.model.FavoriteWriteResult
import com.example.foodapp.domain.model.SessionWriteGuard
import com.example.foodapp.domain.repository.FavoriteRepository
import com.example.foodapp.domain.repository.FoodRepository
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout

@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class FirebaseFavoriteRepositoryImpl
internal constructor(
    private val firebaseDatabase: FirebaseDatabase,
    @param:ApplicationScope private val applicationScope: CoroutineScope,
    private val isRtdbConnectedProvider: () -> Boolean,
    private val stopTimeoutMillis: Long = DEFAULT_STOP_TIMEOUT_MILLIS,
    private val writeTimeoutMillis: Long = DEFAULT_WRITE_TIMEOUT_MILLIS,
) : FavoriteRepository {

    @Inject
    constructor(
        firebaseDatabase: FirebaseDatabase,
        @ApplicationScope applicationScope: CoroutineScope,
        foodRepository: FoodRepository,
    ) : this(
        firebaseDatabase = firebaseDatabase,
        applicationScope = applicationScope,
        isRtdbConnectedProvider = { foodRepository.isRtdbConnected.value },
    )

    private data class SharedUidStream(
        val uid: String,
        val retryTrigger: MutableStateFlow<Long>,
        val stateFlow: StateFlow<DataStreamState<List<FavoriteRecord>>>,
    )

    private val streamLock = Any()
    private var activeSharedStream: SharedUidStream? = null

    override fun observeFavorites(uid: String): Flow<DataStreamState<List<FavoriteRecord>>> {
        val cleanUid = uid.trim()
        if (cleanUid.isEmpty()) {
            return MutableStateFlow(DataStreamState.Success(emptyList()))
        }
        return getOrCreateSharedStream(cleanUid).stateFlow
    }

    override fun retryFavorites(uid: String) {
        val cleanUid = uid.trim()
        if (cleanUid.isEmpty()) return
        synchronized(streamLock) {
            val existing = activeSharedStream
            if (existing != null && existing.uid == cleanUid) {
                existing.retryTrigger.update { it + 1L }
            }
        }
    }

    override suspend fun setFavorite(
        uid: String,
        foodId: String,
        favorite: Boolean,
        sessionWriteGuard: SessionWriteGuard,
    ): FavoriteWriteResult {
        val cleanUid = uid.trim()
        val cleanFoodId = foodId.trim()
        if (cleanUid.isEmpty() || cleanFoodId.isEmpty() || cleanFoodId.length > 100) {
            return FavoriteWriteResult.StorageError("Invalid favorite key")
        }
        if (!sessionWriteGuard.isWriteStillAuthorized()) {
            return FavoriteWriteResult.Unauthorized
        }
        if (!isRtdbConnectedProvider()) {
            return FavoriteWriteResult.NetworkError
        }

        val targetRef =
            firebaseDatabase.getReference(NODE_FAVORITES).child(cleanUid).child(cleanFoodId)
        return if (favorite) {
            addFavoriteAtomic(targetRef, cleanFoodId, sessionWriteGuard)
        } else {
            removeFavoriteGuarded(targetRef, cleanFoodId, sessionWriteGuard)
        }
    }

    private suspend fun addFavoriteAtomic(
        targetRef: DatabaseReference,
        foodId: String,
        sessionWriteGuard: SessionWriteGuard,
    ): FavoriteWriteResult {
        return try {
            withTimeout(writeTimeoutMillis) {
                suspendCancellableCoroutine<Unit> { cont ->
                    if (!sessionWriteGuard.isWriteStillAuthorized()) {
                        cont.resumeWithException(FavoriteSessionAbortedException())
                        return@suspendCancellableCoroutine
                    }
                    if (!isRtdbConnectedProvider()) {
                        cont.resumeWithException(FavoriteOfflineException())
                        return@suspendCancellableCoroutine
                    }
                    targetRef.runTransaction(
                        object : Transaction.Handler {
                            override fun doTransaction(
                                currentData: MutableData
                            ): Transaction.Result {
                                if (!sessionWriteGuard.isWriteStillAuthorized()) {
                                    return Transaction.abort()
                                }
                                val existing = currentData.value as? Map<*, *>
                                val existingCreatedAt =
                                    (existing?.get("createdAt") as? Number)?.toLong()
                                if (
                                    existing != null &&
                                        existing["foodId"]?.toString() == foodId &&
                                        existingCreatedAt != null &&
                                        existingCreatedAt > 0L
                                ) {
                                    // Idempotent: already favorited, preserve authoritative
                                    // createdAt
                                    return Transaction.success(currentData)
                                }
                                currentData.value =
                                    mapOf<String, Any>(
                                        "foodId" to foodId,
                                        "createdAt" to ServerValue.TIMESTAMP,
                                    )
                                return Transaction.success(currentData)
                            }

                            override fun onComplete(
                                error: DatabaseError?,
                                committed: Boolean,
                                currentData: DataSnapshot?,
                            ) {
                                if (!cont.isActive) return
                                when {
                                    error != null ->
                                        cont.resumeWithException(FavoriteDatabaseException(error))
                                    !committed ->
                                        if (!sessionWriteGuard.isWriteStillAuthorized()) {
                                            cont.resumeWithException(
                                                FavoriteSessionAbortedException()
                                            )
                                        } else {
                                            cont.resumeWithException(
                                                IllegalStateException(
                                                    "Favorite transaction aborted"
                                                )
                                            )
                                        }
                                    else -> cont.resume(Unit)
                                }
                            }
                        }
                    )
                }
            }
            FavoriteWriteResult.Success(foodId = foodId, isFavorite = true)
        } catch (_: FavoriteSessionAbortedException) {
            FavoriteWriteResult.Unauthorized
        } catch (_: FavoriteOfflineException) {
            FavoriteWriteResult.NetworkError
        } catch (_: TimeoutCancellationException) {
            FavoriteWriteResult.NetworkError
        } catch (e: CancellationException) {
            throw e
        } catch (e: FavoriteDatabaseException) {
            mapDatabaseError(e.error, adding = true, sessionWriteGuard = sessionWriteGuard)
        } catch (e: Exception) {
            FavoriteWriteResult.StorageError(e.message)
        }
    }

    private suspend fun removeFavoriteGuarded(
        targetRef: DatabaseReference,
        foodId: String,
        sessionWriteGuard: SessionWriteGuard,
    ): FavoriteWriteResult {
        return try {
            withTimeout(writeTimeoutMillis) {
                suspendCancellableCoroutine<Unit> { cont ->
                    if (!sessionWriteGuard.isWriteStillAuthorized()) {
                        cont.resumeWithException(FavoriteSessionAbortedException())
                        return@suspendCancellableCoroutine
                    }
                    if (!isRtdbConnectedProvider()) {
                        cont.resumeWithException(FavoriteOfflineException())
                        return@suspendCancellableCoroutine
                    }
                    targetRef.removeValue { error, _ ->
                        if (!cont.isActive) return@removeValue
                        if (error == null) {
                            cont.resume(Unit)
                        } else {
                            cont.resumeWithException(FavoriteDatabaseException(error))
                        }
                    }
                }
            }
            FavoriteWriteResult.Success(foodId = foodId, isFavorite = false)
        } catch (_: FavoriteSessionAbortedException) {
            FavoriteWriteResult.Unauthorized
        } catch (_: FavoriteOfflineException) {
            FavoriteWriteResult.NetworkError
        } catch (_: TimeoutCancellationException) {
            FavoriteWriteResult.NetworkError
        } catch (e: CancellationException) {
            throw e
        } catch (e: FavoriteDatabaseException) {
            mapDatabaseError(e.error, adding = false, sessionWriteGuard = sessionWriteGuard)
        } catch (e: Exception) {
            FavoriteWriteResult.StorageError(e.message)
        }
    }

    private fun mapDatabaseError(
        error: DatabaseError,
        adding: Boolean,
        sessionWriteGuard: SessionWriteGuard,
    ): FavoriteWriteResult =
        when (error.code) {
            DatabaseError.PERMISSION_DENIED -> {
                if (!sessionWriteGuard.isWriteStillAuthorized()) {
                    FavoriteWriteResult.Unauthorized
                } else if (adding) {
                    // Authenticated owner rejected by validation rule -> food hidden or removed
                    FavoriteWriteResult.FoodUnavailable
                } else {
                    FavoriteWriteResult.Unauthorized
                }
            }
            DatabaseError.DISCONNECTED,
            DatabaseError.NETWORK_ERROR,
            DatabaseError.UNAVAILABLE -> FavoriteWriteResult.NetworkError
            else -> FavoriteWriteResult.StorageError(error.message)
        }

    private fun getOrCreateSharedStream(uid: String): SharedUidStream {
        synchronized(streamLock) {
            val current = activeSharedStream
            if (current != null && current.uid == uid) {
                return current
            }
            val retryTrigger = MutableStateFlow(0L)
            val ref = firebaseDatabase.getReference(NODE_FAVORITES).child(uid)
            val sharedFlow =
                retryTrigger
                    .flatMapLatest {
                        callbackFlow<DataStreamState<List<FavoriteRecord>>> {
                            trySend(DataStreamState.Loading)
                            val listener =
                                object : ValueEventListener {
                                    override fun onDataChange(snapshot: DataSnapshot) {
                                        trySend(DataStreamState.Success(parseFavorites(snapshot)))
                                    }

                                    override fun onCancelled(error: DatabaseError) {
                                        trySend(DataStreamState.Error(error.toException()))
                                    }
                                }
                            ref.addValueEventListener(listener)
                            awaitClose { ref.removeEventListener(listener) }
                        }
                    }
                    .stateIn(
                        scope = applicationScope,
                        started = SharingStarted.WhileSubscribed(stopTimeoutMillis),
                        initialValue = DataStreamState.Loading,
                    )
            val created =
                SharedUidStream(uid = uid, retryTrigger = retryTrigger, stateFlow = sharedFlow)
            activeSharedStream = created
            return created
        }
    }

    private fun parseFavorites(snapshot: DataSnapshot): List<FavoriteRecord> {
        if (!snapshot.exists()) return emptyList()
        val records = mutableListOf<FavoriteRecord>()
        for (child in snapshot.children) {
            val key = child.key?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            val map = child.value as? Map<*, *>
            val foodId = map?.get("foodId")?.toString()?.trim()?.takeIf { it == key } ?: continue
            val createdAt = (map["createdAt"] as? Number)?.toLong()?.takeIf { it > 0L } ?: continue
            records.add(FavoriteRecord(foodId = foodId, createdAt = createdAt))
        }
        return records.sortedWith(
            compareByDescending<FavoriteRecord> { it.createdAt }.thenBy { it.foodId }
        )
    }

    private class FavoriteSessionAbortedException : Exception()

    private class FavoriteOfflineException : Exception()

    private class FavoriteDatabaseException(val error: DatabaseError) : Exception(error.message)

    companion object {
        const val NODE_FAVORITES = "Favorites"
        private const val DEFAULT_STOP_TIMEOUT_MILLIS = 5_000L
        private const val DEFAULT_WRITE_TIMEOUT_MILLIS = 12_000L
    }
}
