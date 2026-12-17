package com.example.foodapp.data.repository

import com.example.foodapp.domain.model.AuthError
import com.example.foodapp.domain.model.AuthResult
import com.example.foodapp.domain.model.AuthValidators
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.UserAddress
import com.example.foodapp.domain.model.UserProfile
import com.example.foodapp.domain.model.UserRole
import com.example.foodapp.domain.repository.UserRepository
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseException
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.MutableData
import com.google.firebase.database.Transaction
import com.google.firebase.database.ValueEventListener
import java.util.UUID
import java.util.logging.Level
import java.util.logging.Logger
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout

@Singleton
class FirebaseUserRepositoryImpl
internal constructor(
    private val firebaseDatabase: FirebaseDatabase,
    private val clockMillis: () -> Long,
    private val addressIdGenerator: () -> String,
) : UserRepository {

    @Inject
    constructor(
        firebaseDatabase: FirebaseDatabase
    ) : this(
        firebaseDatabase = firebaseDatabase,
        clockMillis = System::currentTimeMillis,
        addressIdGenerator = { "addr_${UUID.randomUUID()}" },
    )

    override suspend fun getUserRole(uid: String): AuthResult<UserRole> {
        val cleanUid = uid.trim()
        if (cleanUid.isEmpty()) return AuthResult.Error(AuthError.PermissionDenied)
        val ref = firebaseDatabase.getReference(NODE_ROLES).child(cleanUid)
        return when (val snapResult = readSnapshotOnceWithAuthRetry(ref)) {
            is AuthResult.Error -> snapResult
            is AuthResult.Success -> parseRoleSnapshot(snapResult.data)
        }
    }

    override fun observeUserRole(uid: String): Flow<AuthResult<UserRole>> = callbackFlow {
        val cleanUid = uid.trim()
        if (cleanUid.isEmpty()) {
            trySend(AuthResult.Error(AuthError.PermissionDenied))
            close()
            return@callbackFlow
        }
        val ref = firebaseDatabase.getReference(NODE_ROLES).child(cleanUid)
        val listener =
            object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) {
                    trySend(parseRoleSnapshot(snapshot))
                }

                override fun onCancelled(error: DatabaseError) {
                    LOGGER.log(
                        Level.WARNING,
                        "observeUserRole cancelled (code=${error.code}): ${error.message}",
                    )
                    trySend(AuthResult.Error(mapDatabaseError(error)))
                }
            }
        ref.addValueEventListener(listener)
        awaitClose { ref.removeEventListener(listener) }
    }

    override fun observeUserProfile(uid: String): Flow<DataStreamState<UserProfile?>> =
        callbackFlow {
            val cleanUid = uid.trim()
            if (cleanUid.isEmpty()) {
                trySend(DataStreamState.Error(IllegalArgumentException("Blank uid")))
                close()
                return@callbackFlow
            }
            trySend(DataStreamState.Loading)
            val ref = firebaseDatabase.getReference(NODE_USERS).child(cleanUid)
            val listener =
                object : ValueEventListener {
                    override fun onDataChange(snapshot: DataSnapshot) {
                        val parsed = parseUserProfile(cleanUid, snapshot)
                        trySend(DataStreamState.Success(parsed))
                    }

                    override fun onCancelled(error: DatabaseError) {
                        LOGGER.log(
                            Level.WARNING,
                            "observeUserProfile cancelled (code=${error.code}): ${error.message}",
                        )
                        trySend(DataStreamState.Error(error.toException()))
                    }
                }
            ref.addValueEventListener(listener)
            awaitClose { ref.removeEventListener(listener) }
        }

    override suspend fun getUserProfile(uid: String): AuthResult<UserProfile?> {
        val cleanUid = uid.trim()
        if (cleanUid.isEmpty()) return AuthResult.Error(AuthError.PermissionDenied)
        val ref = firebaseDatabase.getReference(NODE_USERS).child(cleanUid)
        return when (val snapResult = readSnapshotOnceWithAuthRetry(ref)) {
            is AuthResult.Error -> snapResult
            is AuthResult.Success -> AuthResult.Success(parseUserProfile(cleanUid, snapResult.data))
        }
    }

    override suspend fun createUserProfileIfAbsent(profile: UserProfile): AuthResult<UserProfile> {
        val cleanUid = profile.uid.trim()
        val cleanName = profile.fullName.trim()
        val cleanEmail = AuthValidators.normalizeEmail(profile.email)
        val cleanPhone = profile.phone.trim()
        if (
            cleanUid.isEmpty() ||
                !AuthValidators.isValidName(cleanName) ||
                !AuthValidators.isValidEmail(cleanEmail) ||
                !AuthValidators.isValidPhone(cleanPhone, required = false)
        ) {
            return AuthResult.Error(AuthError.Unknown)
        }

        val ref = firebaseDatabase.getReference(NODE_USERS).child(cleanUid)
        val now = clockMillis()
        val createdAt = profile.createdAt.takeIf { it > 0L } ?: now
        val payload =
            mapOf<String, Any>(
                FIELD_UID to cleanUid,
                FIELD_FULL_NAME to cleanName,
                FIELD_EMAIL to cleanEmail,
                FIELD_PHONE to cleanPhone,
                FIELD_CREATED_AT to createdAt,
                FIELD_UPDATED_AT to now,
            )

        return runTransactionWithAuthRetry(
            ref = ref,
            doTransaction = { currentData ->
                if (currentData.value != null) {
                    // Existing profile found on server: abort without modifying any existing field.
                    Transaction.abort()
                } else {
                    currentData.value = payload
                    Transaction.success(currentData)
                }
            },
            onCommittedOrAborted = { committed, snapshot ->
                val resolved = snapshot?.let { parseUserProfile(cleanUid, it) }
                when {
                    resolved != null -> AuthResult.Success(resolved)
                    committed ->
                        AuthResult.Success(
                            UserProfile(
                                uid = cleanUid,
                                fullName = cleanName,
                                email = cleanEmail,
                                phone = cleanPhone,
                                createdAt = createdAt,
                                updatedAt = now,
                            )
                        )
                    else -> AuthResult.Error(AuthError.ProfileSyncFailed(cleanUid))
                }
            },
        )
    }

    override suspend fun upsertUserProfile(profile: UserProfile): AuthResult<UserProfile> {
        val cleanUid = profile.uid.trim()
        val cleanName = profile.fullName.trim()
        val cleanEmail = AuthValidators.normalizeEmail(profile.email)
        val cleanPhone = profile.phone.trim()
        if (
            cleanUid.isEmpty() ||
                !AuthValidators.isValidName(cleanName) ||
                !AuthValidators.isValidEmail(cleanEmail) ||
                !AuthValidators.isValidPhone(cleanPhone, required = false)
        ) {
            return AuthResult.Error(AuthError.Unknown)
        }

        val ref = firebaseDatabase.getReference(NODE_USERS).child(cleanUid)
        val existing =
            when (val res = readSnapshotOnceWithAuthRetry(ref)) {
                is AuthResult.Success -> parseUserProfile(cleanUid, res.data)
                is AuthResult.Error -> return res
            }
        val now = clockMillis()
        val preservedCreatedAt =
            existing?.createdAt?.takeIf { it > 0L } ?: profile.createdAt.takeIf { it > 0L } ?: now
        val payload =
            mapOf<String, Any>(
                FIELD_UID to cleanUid,
                FIELD_FULL_NAME to cleanName,
                FIELD_EMAIL to cleanEmail,
                FIELD_PHONE to cleanPhone,
                FIELD_CREATED_AT to preservedCreatedAt,
                FIELD_UPDATED_AT to now,
            )

        val savedProfile =
            UserProfile(
                uid = cleanUid,
                fullName = cleanName,
                email = cleanEmail,
                phone = cleanPhone,
                createdAt = preservedCreatedAt,
                updatedAt = now,
            )

        return writeWithAuthRetry {
            withTimeout(RTDB_TIMEOUT_MILLIS) { ref.setValue(payload).awaitResult() }
            savedProfile
        }
    }

    override suspend fun updateUserProfile(
        uid: String,
        fullName: String,
        phone: String,
    ): AuthResult<UserProfile> {
        val cleanUid = uid.trim()
        val cleanName = fullName.trim()
        val cleanPhone = phone.trim()
        if (
            cleanUid.isEmpty() ||
                !AuthValidators.isValidName(cleanName) ||
                !AuthValidators.isValidPhone(cleanPhone, required = false)
        ) {
            return AuthResult.Error(AuthError.Unknown)
        }
        val existingRes = getUserProfile(cleanUid)
        val existing =
            when (existingRes) {
                is AuthResult.Error -> return existingRes
                is AuthResult.Success ->
                    existingRes.data
                        ?: return AuthResult.Error(AuthError.ProfileSyncFailed(cleanUid))
            }
        return upsertUserProfile(
            existing.copy(fullName = cleanName, phone = cleanPhone, updatedAt = clockMillis())
        )
    }

    override fun observeAddresses(uid: String): Flow<DataStreamState<List<UserAddress>>> =
        callbackFlow {
            val cleanUid = uid.trim()
            if (cleanUid.isEmpty()) {
                trySend(DataStreamState.Error(IllegalArgumentException("Blank uid")))
                close()
                return@callbackFlow
            }
            trySend(DataStreamState.Loading)
            val ref = firebaseDatabase.getReference(NODE_ADDRESSES).child(cleanUid)
            val listener =
                object : ValueEventListener {
                    override fun onDataChange(snapshot: DataSnapshot) {
                        val list = parseAddresses(snapshot)
                        trySend(DataStreamState.Success(list))
                    }

                    override fun onCancelled(error: DatabaseError) {
                        LOGGER.log(
                            Level.WARNING,
                            "observeAddresses cancelled (code=${error.code}): ${error.message}",
                        )
                        trySend(DataStreamState.Error(error.toException()))
                    }
                }
            ref.addValueEventListener(listener)
            awaitClose { ref.removeEventListener(listener) }
        }

    override suspend fun saveAddress(uid: String, address: UserAddress): AuthResult<UserAddress> {
        val cleanUid = uid.trim()
        val cleanRecipient = address.recipientName.trim()
        val cleanPhone = address.phone.trim()
        val cleanAddressLine = address.addressLine.trim()
        val cleanNote = address.note.trim()
        if (
            cleanUid.isEmpty() ||
                !AuthValidators.isValidName(cleanRecipient) ||
                !AuthValidators.isValidPhone(cleanPhone, required = true) ||
                !AuthValidators.isValidAddressLine(cleanAddressLine) ||
                !AuthValidators.isValidAddressNote(cleanNote)
        ) {
            return AuthResult.Error(AuthError.Unknown)
        }

        val targetId = address.id.trim().ifEmpty { addressIdGenerator() }
        if (targetId == FIELD_DEFAULT_ADDRESS_ID) {
            return AuthResult.Error(AuthError.Unknown)
        }
        val userAddressesRef = firebaseDatabase.getReference(NODE_ADDRESSES).child(cleanUid)
        val now = clockMillis()

        return runTransactionWithAuthRetry(
            ref = userAddressesRef,
            doTransaction = { currentData ->
                val (existingDefaultId, existingList) = parseAddressesFromMutableData(currentData)
                val existingTarget = existingList.firstOrNull { it.id == targetId }
                val otherAddresses = existingList.filterNot { it.id == targetId }
                val createdAt =
                    existingTarget?.createdAt?.takeIf { it > 0L }
                        ?: address.createdAt.takeIf { it > 0L }
                        ?: now

                val nextDefaultId =
                    when {
                        otherAddresses.isEmpty() -> targetId
                        address.isDefault -> targetId
                        existingDefaultId != null &&
                            existingDefaultId != targetId &&
                            otherAddresses.any { it.id == existingDefaultId } -> existingDefaultId
                        else -> pickDeterministicDefaultId(otherAddresses)!!
                    }

                val updatedTarget =
                    UserAddress(
                        id = targetId,
                        recipientName = cleanRecipient,
                        phone = cleanPhone,
                        addressLine = cleanAddressLine,
                        note = cleanNote,
                        isDefault = targetId == nextDefaultId,
                        createdAt = createdAt,
                        updatedAt = now,
                    )

                val allAddresses =
                    otherAddresses.map { item ->
                        val desiredDefault = item.id == nextDefaultId
                        if (item.isDefault != desiredDefault) {
                            item.copy(isDefault = desiredDefault, updatedAt = now)
                        } else {
                            item
                        }
                    } + updatedTarget

                currentData.value = buildNormalizedAddressNodeMap(allAddresses, nextDefaultId)
                Transaction.success(currentData)
            },
            onCommittedOrAborted = { committed, snapshot ->
                val saved =
                    snapshot?.let { parseAddresses(it).firstOrNull { a -> a.id == targetId } }
                if (committed && saved != null) {
                    AuthResult.Success(saved)
                } else {
                    AuthResult.Error(AuthError.Unknown)
                }
            },
        )
    }

    override suspend fun setDefaultAddress(uid: String, addressId: String): AuthResult<Unit> {
        val cleanUid = uid.trim()
        val cleanId = addressId.trim()
        if (cleanUid.isEmpty() || cleanId.isEmpty() || cleanId == FIELD_DEFAULT_ADDRESS_ID) {
            return AuthResult.Error(AuthError.Unknown)
        }
        val userAddressesRef = firebaseDatabase.getReference(NODE_ADDRESSES).child(cleanUid)
        val now = clockMillis()

        return runTransactionWithAuthRetry(
            ref = userAddressesRef,
            doTransaction = { currentData ->
                if (currentData.value == null) {
                    // Let RTDB verify against server if cache is cold; no-op if truly absent.
                    return@runTransactionWithAuthRetry Transaction.success(currentData)
                }
                val (_, existingList) = parseAddressesFromMutableData(currentData)
                if (existingList.none { it.id == cleanId }) {
                    return@runTransactionWithAuthRetry Transaction.abort()
                }
                val updated =
                    existingList.map { item ->
                        val targetDefault = item.id == cleanId
                        if (item.isDefault != targetDefault) {
                            item.copy(isDefault = targetDefault, updatedAt = now)
                        } else {
                            item
                        }
                    }
                currentData.value = buildNormalizedAddressNodeMap(updated, cleanId)
                Transaction.success(currentData)
            },
            onCommittedOrAborted = { committed, snapshot ->
                val verified =
                    snapshot != null &&
                        snapshot.child(FIELD_DEFAULT_ADDRESS_ID).value == cleanId &&
                        snapshot.child(cleanId).exists()
                if (committed && verified) {
                    AuthResult.Success(Unit)
                } else {
                    AuthResult.Error(AuthError.Unknown)
                }
            },
        )
    }

    override suspend fun deleteAddress(uid: String, addressId: String): AuthResult<Unit> {
        val cleanUid = uid.trim()
        val cleanId = addressId.trim()
        if (cleanUid.isEmpty() || cleanId.isEmpty() || cleanId == FIELD_DEFAULT_ADDRESS_ID) {
            return AuthResult.Error(AuthError.Unknown)
        }
        val userAddressesRef = firebaseDatabase.getReference(NODE_ADDRESSES).child(cleanUid)
        val now = clockMillis()

        return runTransactionWithAuthRetry(
            ref = userAddressesRef,
            doTransaction = { currentData ->
                if (currentData.value == null) {
                    return@runTransactionWithAuthRetry Transaction.success(currentData)
                }
                val (existingDefaultId, existingList) = parseAddressesFromMutableData(currentData)
                val remaining = existingList.filterNot { it.id == cleanId }
                if (remaining.isEmpty()) {
                    currentData.value = null
                    return@runTransactionWithAuthRetry Transaction.success(currentData)
                }
                val nextDefaultId =
                    if (
                        existingDefaultId != null &&
                            existingDefaultId != cleanId &&
                            remaining.any { it.id == existingDefaultId }
                    ) {
                        existingDefaultId
                    } else {
                        pickDeterministicDefaultId(remaining)!!
                    }
                val normalized =
                    remaining.map { item ->
                        val targetDefault = item.id == nextDefaultId
                        if (item.isDefault != targetDefault) {
                            item.copy(isDefault = targetDefault, updatedAt = now)
                        } else {
                            item
                        }
                    }
                currentData.value = buildNormalizedAddressNodeMap(normalized, nextDefaultId)
                Transaction.success(currentData)
            },
            onCommittedOrAborted = { committed, snapshot ->
                val removed = snapshot == null || !snapshot.child(cleanId).exists()
                if (committed && removed) {
                    AuthResult.Success(Unit)
                } else {
                    AuthResult.Error(AuthError.Unknown)
                }
            },
        )
    }

    private suspend fun <T> runTransactionWithAuthRetry(
        ref: DatabaseReference,
        doTransaction: (MutableData) -> Transaction.Result,
        onCommittedOrAborted: (committed: Boolean, snapshot: DataSnapshot?) -> AuthResult<T>,
    ): AuthResult<T> {
        var lastError: AuthError = AuthError.Unknown
        for (attempt in 0..1) {
            try {
                val (committed, snapshot) =
                    withTimeout(RTDB_TIMEOUT_MILLIS) {
                        suspendCancellableCoroutine<Pair<Boolean, DataSnapshot?>> { cont ->
                            ref.runTransaction(
                                object : Transaction.Handler {
                                    override fun doTransaction(
                                        currentData: MutableData
                                    ): Transaction.Result = doTransaction(currentData)

                                    override fun onComplete(
                                        error: DatabaseError?,
                                        committed: Boolean,
                                        currentData: DataSnapshot?,
                                    ) {
                                        if (!cont.isActive) return
                                        if (error != null) {
                                            cont.resumeWithException(
                                                RtdbDatabaseErrorException(error)
                                            )
                                        } else {
                                            cont.resume(committed to currentData)
                                        }
                                    }
                                },
                                /* fireLocalEvents = */ false,
                            )
                        }
                    }
                return onCommittedOrAborted(committed, snapshot)
            } catch (e: CancellationException) {
                if (e is TimeoutCancellationException) {
                    return AuthResult.Error(AuthError.NetworkError)
                }
                throw e
            } catch (e: RtdbDatabaseErrorException) {
                lastError = mapDatabaseError(e.error)
                if (lastError == AuthError.PermissionDenied && attempt == 0) {
                    delay(AUTH_PROPAGATION_RETRY_DELAY_MILLIS)
                    continue
                }
                LOGGER.log(
                    Level.WARNING,
                    "RTDB transaction failed (code=${e.error.code}): ${e.error.message}",
                )
                return AuthResult.Error(lastError)
            } catch (e: Exception) {
                LOGGER.log(Level.WARNING, "RTDB transaction failed with unexpected exception", e)
                return AuthResult.Error(mapRtdbException(e))
            }
        }
        return AuthResult.Error(lastError)
    }

    private suspend fun readSnapshotOnceWithAuthRetry(
        ref: DatabaseReference
    ): AuthResult<DataSnapshot> {
        var lastError: AuthError = AuthError.Unknown
        for (attempt in 0..1) {
            try {
                val snapshot = withTimeout(RTDB_TIMEOUT_MILLIS) { readSnapshotOnce(ref) }
                return AuthResult.Success(snapshot)
            } catch (e: CancellationException) {
                if (e is TimeoutCancellationException) {
                    return AuthResult.Error(AuthError.NetworkError)
                }
                throw e
            } catch (e: RtdbDatabaseErrorException) {
                lastError = mapDatabaseError(e.error)
                if (lastError == AuthError.PermissionDenied && attempt == 0) {
                    // Brief backoff for FirebaseAuth -> RTDB WebSocket auth handshake right after
                    // sign-in.
                    delay(AUTH_PROPAGATION_RETRY_DELAY_MILLIS)
                    continue
                }
                LOGGER.log(
                    Level.WARNING,
                    "RTDB read failed (code=${e.error.code}): ${e.error.message}",
                )
                return AuthResult.Error(lastError)
            } catch (e: Exception) {
                LOGGER.log(Level.WARNING, "RTDB read failed with unexpected exception", e)
                return AuthResult.Error(mapRtdbException(e))
            }
        }
        return AuthResult.Error(lastError)
    }

    private suspend fun <T> writeWithAuthRetry(block: suspend () -> T): AuthResult<T> {
        var lastError: AuthError = AuthError.Unknown
        for (attempt in 0..1) {
            try {
                return AuthResult.Success(block())
            } catch (e: CancellationException) {
                if (e is TimeoutCancellationException) {
                    return AuthResult.Error(AuthError.NetworkError)
                }
                throw e
            } catch (e: Exception) {
                lastError = mapRtdbException(e)
                if (lastError == AuthError.PermissionDenied && attempt == 0) {
                    delay(AUTH_PROPAGATION_RETRY_DELAY_MILLIS)
                    continue
                }
                LOGGER.log(Level.WARNING, "RTDB write failed", e)
                return AuthResult.Error(lastError)
            }
        }
        return AuthResult.Error(lastError)
    }

    private suspend fun readSnapshotOnce(ref: DatabaseReference): DataSnapshot =
        suspendCancellableCoroutine { cont ->
            lateinit var listener: ValueEventListener
            listener =
                object : ValueEventListener {
                    override fun onDataChange(snapshot: DataSnapshot) {
                        ref.removeEventListener(listener)
                        if (cont.isActive) {
                            cont.resume(snapshot)
                        }
                    }

                    override fun onCancelled(error: DatabaseError) {
                        ref.removeEventListener(listener)
                        if (cont.isActive) {
                            cont.resumeWithException(RtdbDatabaseErrorException(error))
                        }
                    }
                }
            cont.invokeOnCancellation { ref.removeEventListener(listener) }
            ref.addValueEventListener(listener)
        }

    private class RtdbDatabaseErrorException(val error: DatabaseError) :
        RuntimeException(error.message)

    private fun UserAddress.toMap(): Map<String, Any> =
        mapOf(
            FIELD_ID to id,
            FIELD_RECIPIENT_NAME to recipientName,
            FIELD_PHONE to phone,
            FIELD_ADDRESS_LINE to addressLine,
            FIELD_NOTE to note,
            FIELD_IS_DEFAULT to isDefault,
            FIELD_CREATED_AT to createdAt,
            FIELD_UPDATED_AT to updatedAt,
        )

    internal companion object {
        const val NODE_ROLES = "Roles"
        const val NODE_USERS = "Users"
        const val NODE_ADDRESSES = "Addresses"

        private const val FIELD_UID = "uid"
        private const val FIELD_FULL_NAME = "fullName"
        private const val FIELD_EMAIL = "email"
        private const val FIELD_PHONE = "phone"
        private const val FIELD_CREATED_AT = "createdAt"
        private const val FIELD_UPDATED_AT = "updatedAt"

        private const val FIELD_ID = "id"
        private const val FIELD_RECIPIENT_NAME = "recipientName"
        private const val FIELD_ADDRESS_LINE = "addressLine"
        private const val FIELD_NOTE = "note"
        private const val FIELD_IS_DEFAULT = "isDefault"
        internal const val FIELD_DEFAULT_ADDRESS_ID = "defaultAddressId"

        private const val RTDB_TIMEOUT_MILLIS = 10_000L
        private const val AUTH_PROPAGATION_RETRY_DELAY_MILLIS = 250L
        private val LOGGER = Logger.getLogger(FirebaseUserRepositoryImpl::class.java.simpleName)

        internal fun parseRoleSnapshot(snapshot: DataSnapshot): AuthResult<UserRole> {
            val raw = snapshot.value
            return when (raw) {
                null -> AuthResult.Success(UserRole.CUSTOMER)
                "CUSTOMER" -> AuthResult.Success(UserRole.CUSTOMER)
                "ADMIN" -> AuthResult.Success(UserRole.ADMIN)
                else -> AuthResult.Error(AuthError.PermissionDenied)
            }
        }

        internal fun parseUserProfile(uid: String, snapshot: DataSnapshot): UserProfile? {
            if (!snapshot.exists()) return null
            val fullName = snapshot.child(FIELD_FULL_NAME).value as? String ?: return null
            val email = snapshot.child(FIELD_EMAIL).value as? String ?: return null
            val phone = (snapshot.child(FIELD_PHONE).value as? String).orEmpty()
            val createdAt = (snapshot.child(FIELD_CREATED_AT).value as? Number)?.toLong() ?: 0L
            val updatedAt =
                (snapshot.child(FIELD_UPDATED_AT).value as? Number)?.toLong() ?: createdAt
            return UserProfile(
                uid = (snapshot.child(FIELD_UID).value as? String)?.ifBlank { uid } ?: uid,
                fullName = fullName,
                email = email,
                phone = phone,
                createdAt = createdAt,
                updatedAt = updatedAt,
            )
        }

        internal fun parseAddresses(snapshot: DataSnapshot): List<UserAddress> {
            if (!snapshot.exists()) return emptyList()
            val rawDefaultId =
                (snapshot.child(FIELD_DEFAULT_ADDRESS_ID).value as? String)?.trim().orEmpty()
            val rawList = mutableListOf<UserAddress>()
            for (child in snapshot.children) {
                val key = child.key?.trim().orEmpty()
                if (key.isEmpty() || key == FIELD_DEFAULT_ADDRESS_ID) continue
                val id = (child.child(FIELD_ID).value as? String)?.trim().orEmpty().ifEmpty { key }
                val recipientName =
                    (child.child(FIELD_RECIPIENT_NAME).value as? String)?.trim().orEmpty()
                val phone = (child.child(FIELD_PHONE).value as? String)?.trim().orEmpty()
                val addressLine =
                    (child.child(FIELD_ADDRESS_LINE).value as? String)?.trim().orEmpty()
                val note = (child.child(FIELD_NOTE).value as? String)?.trim().orEmpty()
                val isDefault = child.child(FIELD_IS_DEFAULT).value as? Boolean ?: false
                val createdAt = (child.child(FIELD_CREATED_AT).value as? Number)?.toLong() ?: 0L
                val updatedAt =
                    (child.child(FIELD_UPDATED_AT).value as? Number)?.toLong() ?: createdAt
                if (
                    id.isNotEmpty() &&
                        recipientName.isNotEmpty() &&
                        phone.isNotEmpty() &&
                        addressLine.isNotEmpty()
                ) {
                    rawList.add(
                        UserAddress(
                            id = id,
                            recipientName = recipientName,
                            phone = phone,
                            addressLine = addressLine,
                            note = note,
                            isDefault = isDefault,
                            createdAt = createdAt,
                            updatedAt = updatedAt,
                        )
                    )
                }
            }
            return normalizeSingleDefault(rawList, rawDefaultId.ifEmpty { null })
        }

        internal fun normalizeSingleDefault(
            rawAddresses: List<UserAddress>,
            authoritativeDefaultId: String?,
        ): List<UserAddress> {
            if (rawAddresses.isEmpty()) return emptyList()
            val effectiveDefaultId =
                authoritativeDefaultId?.takeIf { id -> rawAddresses.any { it.id == id } }
                    ?: pickDeterministicDefaultId(rawAddresses)
            return rawAddresses
                .map { item -> item.copy(isDefault = item.id == effectiveDefaultId) }
                .sortedWith(
                    compareByDescending<UserAddress> { it.isDefault }
                        .thenByDescending { it.updatedAt }
                        .thenBy { it.id }
                )
        }

        internal fun pickDeterministicDefaultId(addresses: List<UserAddress>): String? {
            if (addresses.isEmpty()) return null
            val existingDefaults = addresses.filter { it.isDefault }
            val candidates = if (existingDefaults.isNotEmpty()) existingDefaults else addresses
            return candidates
                .sortedWith(compareByDescending<UserAddress> { it.updatedAt }.thenBy { it.id })
                .first()
                .id
        }

        private fun parseAddressesFromMutableData(
            currentData: MutableData
        ): Pair<String?, List<UserAddress>> {
            val rawDefaultId =
                (currentData.child(FIELD_DEFAULT_ADDRESS_ID).value as? String)?.trim()?.ifEmpty {
                    null
                }
            val result = mutableListOf<UserAddress>()
            for (child in currentData.children) {
                val key = child.key?.trim().orEmpty()
                if (key.isEmpty() || key == FIELD_DEFAULT_ADDRESS_ID) continue
                val map = child.value as? Map<*, *> ?: continue
                val id = (map[FIELD_ID] as? String)?.trim().orEmpty().ifEmpty { key }
                val recipientName = (map[FIELD_RECIPIENT_NAME] as? String)?.trim().orEmpty()
                val phone = (map[FIELD_PHONE] as? String)?.trim().orEmpty()
                val addressLine = (map[FIELD_ADDRESS_LINE] as? String)?.trim().orEmpty()
                val note = (map[FIELD_NOTE] as? String)?.trim().orEmpty()
                val isDefault = map[FIELD_IS_DEFAULT] as? Boolean ?: false
                val createdAt = (map[FIELD_CREATED_AT] as? Number)?.toLong() ?: 0L
                val updatedAt = (map[FIELD_UPDATED_AT] as? Number)?.toLong() ?: createdAt
                if (
                    id.isNotEmpty() &&
                        recipientName.isNotEmpty() &&
                        phone.isNotEmpty() &&
                        addressLine.isNotEmpty()
                ) {
                    result.add(
                        UserAddress(
                            id = id,
                            recipientName = recipientName,
                            phone = phone,
                            addressLine = addressLine,
                            note = note,
                            isDefault = isDefault,
                            createdAt = createdAt,
                            updatedAt = updatedAt,
                        )
                    )
                }
            }
            val effectiveDefault =
                rawDefaultId?.takeIf { id -> result.any { it.id == id } }
                    ?: pickDeterministicDefaultId(result)
            return effectiveDefault to result
        }

        private fun buildNormalizedAddressNodeMap(
            addresses: List<UserAddress>,
            defaultAddressId: String,
        ): Map<String, Any> {
            val map = LinkedHashMap<String, Any>(addresses.size + 1)
            map[FIELD_DEFAULT_ADDRESS_ID] = defaultAddressId
            addresses.forEach { item ->
                // defaultAddressId is the sole persisted source of truth in RTDB; isDefault is
                // derived on read so sibling records can never hold conflicting default flags.
                map[item.id] =
                    mapOf(
                        FIELD_ID to item.id,
                        FIELD_RECIPIENT_NAME to item.recipientName,
                        FIELD_PHONE to item.phone,
                        FIELD_ADDRESS_LINE to item.addressLine,
                        FIELD_NOTE to item.note,
                        FIELD_CREATED_AT to item.createdAt,
                        FIELD_UPDATED_AT to item.updatedAt,
                    )
            }
            return map
        }

        internal fun mapDatabaseError(error: DatabaseError): AuthError =
            when (error.code) {
                DatabaseError.PERMISSION_DENIED -> AuthError.PermissionDenied
                DatabaseError.DISCONNECTED,
                DatabaseError.NETWORK_ERROR,
                DatabaseError.UNAVAILABLE -> AuthError.NetworkError
                DatabaseError.EXPIRED_TOKEN,
                DatabaseError.INVALID_TOKEN -> AuthError.SessionExpired
                else -> AuthError.Unknown
            }

        internal fun mapRtdbException(e: Throwable): AuthError {
            val msg = e.message.orEmpty().lowercase()
            return when {
                e is DatabaseException && msg.contains("permission denied") ->
                    AuthError.PermissionDenied
                msg.contains("permission denied") -> AuthError.PermissionDenied
                msg.contains("network") || msg.contains("disconnect") || msg.contains("timeout") ->
                    AuthError.NetworkError
                else -> AuthError.Unknown
            }
        }
    }
}
