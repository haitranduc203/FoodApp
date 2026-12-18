package com.example.foodapp.testutil

import com.example.foodapp.domain.model.AuthError
import com.example.foodapp.domain.model.AuthResult
import com.example.foodapp.domain.model.AuthState
import com.example.foodapp.domain.model.AuthUser
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.UserAddress
import com.example.foodapp.domain.model.UserProfile
import com.example.foodapp.domain.model.UserRole
import com.example.foodapp.domain.model.UserSessionState
import com.example.foodapp.domain.repository.AuthRepository
import com.example.foodapp.domain.repository.UserRepository
import com.example.foodapp.domain.session.SessionStateProvider
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update

class FakeSessionStateProvider(initial: UserSessionState = UserSessionState.Guest) :
    SessionStateProvider {
    val mutableState = MutableStateFlow(initial)
    override val sessionState: StateFlow<UserSessionState> = mutableState.asStateFlow()
}

class FakeAuthRepository(initialState: AuthState = AuthState.Unauthenticated) : AuthRepository {
    private val _authState = MutableStateFlow(initialState)
    override val authState: StateFlow<AuthState> = _authState.asStateFlow()

    val registeredUsers = LinkedHashMap<String, Pair<AuthUser, String>>()
    var forcedSignInError: AuthError? = null
    var forcedRegisterError: AuthError? = null
    var forcedReloadError: AuthError? = null
    var forcedResetError: AuthError? = null
    var forcedChangePasswordError: AuthError? = null
    var signInHook: (suspend () -> Unit)? = null
    var registerHook: (suspend () -> Unit)? = null
    var changePasswordHook: (suspend () -> Unit)? = null
    var resetPasswordHook: (suspend () -> Unit)? = null

    val signInCallCount = AtomicInteger(0)
    val registerCallCount = AtomicInteger(0)
    val reloadCallCount = AtomicInteger(0)
    val signOutCallCount = AtomicInteger(0)
    val resetCallCount = AtomicInteger(0)
    val changePasswordCallCount = AtomicInteger(0)

    private val uidCounter = AtomicInteger(1)
    private val authEpoch = AtomicLong(0L)

    override fun currentAuthEpoch(): Long = authEpoch.get()

    fun seedAccount(uid: String, email: String, password: String, displayName: String? = null) {
        val normEmail = email.trim().lowercase()
        registeredUsers[normEmail] = AuthUser(uid, normEmail, displayName) to password
    }

    fun setAuthenticated(user: AuthUser) {
        authEpoch.incrementAndGet()
        _authState.value = AuthState.Authenticated(user)
    }

    fun setUnauthenticated() {
        _authState.value = AuthState.Unauthenticated
    }

    override fun currentUser(): AuthUser? = (_authState.value as? AuthState.Authenticated)?.user

    override suspend fun reloadCurrentUser(): AuthResult<AuthUser?> {
        reloadCallCount.incrementAndGet()
        forcedReloadError?.let { err ->
            if (err == AuthError.SessionExpired) {
                _authState.value = AuthState.Unauthenticated
            }
            return AuthResult.Error(err)
        }
        return AuthResult.Success(currentUser())
    }

    override suspend fun signInWithEmail(email: String, password: String): AuthResult<AuthUser> {
        signInCallCount.incrementAndGet()
        signInHook?.invoke()
        forcedSignInError?.let {
            return AuthResult.Error(it)
        }
        val norm = email.trim().lowercase()
        val pair = registeredUsers[norm] ?: return AuthResult.Error(AuthError.InvalidCredentials)
        if (pair.second != password) return AuthResult.Error(AuthError.InvalidCredentials)
        authEpoch.incrementAndGet()
        _authState.value = AuthState.Authenticated(pair.first)
        return AuthResult.Success(pair.first)
    }

    override suspend fun registerWithEmail(
        fullName: String,
        email: String,
        password: String,
    ): AuthResult<AuthUser> {
        registerCallCount.incrementAndGet()
        registerHook?.invoke()
        forcedRegisterError?.let {
            return AuthResult.Error(it)
        }
        val norm = email.trim().lowercase()
        if (registeredUsers.containsKey(norm)) {
            return AuthResult.Error(AuthError.EmailAlreadyInUse)
        }
        val user =
            AuthUser(
                uid = "uid_${uidCounter.getAndIncrement()}",
                email = norm,
                displayName = fullName.trim(),
            )
        registeredUsers[norm] = user to password
        authEpoch.incrementAndGet()
        _authState.value = AuthState.Authenticated(user)
        return AuthResult.Success(user)
    }

    override suspend fun sendPasswordResetEmail(email: String): AuthResult<Unit> {
        resetCallCount.incrementAndGet()
        resetPasswordHook?.invoke()
        forcedResetError?.let {
            return AuthResult.Error(it)
        }
        return AuthResult.Success(Unit)
    }

    override suspend fun changePassword(
        currentPassword: String,
        newPassword: String,
    ): AuthResult<Unit> {
        changePasswordCallCount.incrementAndGet()
        changePasswordHook?.invoke()
        forcedChangePasswordError?.let {
            return AuthResult.Error(it)
        }
        val user = currentUser() ?: return AuthResult.Error(AuthError.SessionExpired)
        val entry =
            registeredUsers[user.email.lowercase()]
                ?: return AuthResult.Error(AuthError.SessionExpired)
        if (entry.second != currentPassword) {
            return AuthResult.Error(AuthError.InvalidCredentials)
        }
        registeredUsers[user.email.lowercase()] = entry.first to newPassword
        return AuthResult.Success(Unit)
    }

    override suspend fun signOut(): AuthResult<Unit> {
        signOutCallCount.incrementAndGet()
        _authState.value = AuthState.Unauthenticated
        return AuthResult.Success(Unit)
    }
}

class FakeUserRepository : UserRepository {
    private val backingRoles = LinkedHashMap<String, UserRole>()
    private val roleRevision = MutableStateFlow(0L)

    val rolesByUid: MutableMap<String, UserRole> =
        object : MutableMap<String, UserRole> by backingRoles {
            override fun put(key: String, value: UserRole): UserRole? =
                backingRoles.put(key, value).also { roleRevision.update { it + 1L } }

            override fun remove(key: String): UserRole? =
                backingRoles.remove(key).also { roleRevision.update { it + 1L } }

            override fun clear() {
                backingRoles.clear()
                roleRevision.update { it + 1L }
            }

            override fun putAll(from: Map<out String, UserRole>) {
                backingRoles.putAll(from)
                roleRevision.update { it + 1L }
            }
        }

    val profilesByUid = MutableStateFlow<Map<String, UserProfile>>(emptyMap())
    val addressesByUid = MutableStateFlow<Map<String, List<UserAddress>>>(emptyMap())

    var forcedRoleError: AuthError? = null
    var forcedLiveRoleError: AuthError? = null
        set(value) {
            field = value
            roleRevision.update { it + 1L }
        }

    var forcedProfileWriteError: AuthError? = null
    var forcedProfileReadError: AuthError? = null
    var forcedAddressError: AuthError? = null
    var roleHook: (suspend (String) -> Unit)? = null
    var upsertProfileHook: (suspend (UserProfile) -> Unit)? = null
    var saveAddressHook: (suspend (String, UserAddress) -> Unit)? = null
    var setDefaultAddressHook: (suspend (String, String) -> Unit)? = null
    var deleteAddressHook: (suspend (String, String) -> Unit)? = null

    val roleReadCount = AtomicInteger(0)
    val activeRoleObserverCount = AtomicInteger(0)
    val profileWriteCount = AtomicInteger(0)
    private val addrIdSeq = AtomicInteger(1)
    private val clock = AtomicLong(1_700_000_000_000L)

    override suspend fun getUserRole(uid: String): AuthResult<UserRole> {
        roleReadCount.incrementAndGet()
        roleHook?.invoke(uid)
        forcedRoleError?.let {
            return AuthResult.Error(it)
        }
        return AuthResult.Success(backingRoles[uid] ?: UserRole.CUSTOMER)
    }

    override fun observeUserRole(uid: String): Flow<AuthResult<UserRole>> =
        roleRevision
            .map {
                val err = forcedLiveRoleError ?: forcedRoleError
                if (err != null) {
                    AuthResult.Error(err)
                } else {
                    AuthResult.Success(backingRoles[uid] ?: UserRole.CUSTOMER)
                }
            }
            .onStart { activeRoleObserverCount.incrementAndGet() }
            .onCompletion { activeRoleObserverCount.decrementAndGet() }

    override fun observeUserProfile(uid: String): Flow<DataStreamState<UserProfile?>> =
        profilesByUid.map { map ->
            if (forcedProfileReadError != null) {
                DataStreamState.Error(IllegalStateException("forced read error"))
            } else {
                DataStreamState.Success(map[uid])
            }
        }

    override suspend fun getUserProfile(uid: String): AuthResult<UserProfile?> {
        forcedProfileReadError?.let {
            return AuthResult.Error(it)
        }
        return AuthResult.Success(profilesByUid.value[uid])
    }

    override suspend fun createUserProfileIfAbsent(profile: UserProfile): AuthResult<UserProfile> {
        forcedProfileWriteError?.let {
            return AuthResult.Error(it)
        }
        val existing = profilesByUid.value[profile.uid]
        if (existing != null) {
            return AuthResult.Success(existing)
        }
        return upsertUserProfile(profile)
    }

    override suspend fun upsertUserProfile(profile: UserProfile): AuthResult<UserProfile> {
        upsertProfileHook?.invoke(profile)
        profileWriteCount.incrementAndGet()
        forcedProfileWriteError?.let {
            return AuthResult.Error(it)
        }
        val existing = profilesByUid.value[profile.uid]
        val now = clock.getAndAdd(100L)
        val saved =
            profile.copy(
                createdAt =
                    existing?.createdAt?.takeIf { it > 0L }
                        ?: profile.createdAt.takeIf { it > 0L }
                        ?: now,
                updatedAt = now,
            )
        profilesByUid.value = profilesByUid.value + (profile.uid to saved)
        return AuthResult.Success(saved)
    }

    override suspend fun updateUserProfile(
        uid: String,
        fullName: String,
        phone: String,
    ): AuthResult<UserProfile> {
        val existing =
            profilesByUid.value[uid] ?: return AuthResult.Error(AuthError.ProfileSyncFailed(uid))
        return upsertUserProfile(existing.copy(fullName = fullName.trim(), phone = phone.trim()))
    }

    override fun observeAddresses(uid: String): Flow<DataStreamState<List<UserAddress>>> =
        addressesByUid.map { map ->
            if (forcedAddressError != null) {
                DataStreamState.Error(IllegalStateException("forced address error"))
            } else {
                DataStreamState.Success(map[uid].orEmpty())
            }
        }

    override suspend fun saveAddress(uid: String, address: UserAddress): AuthResult<UserAddress> {
        saveAddressHook?.invoke(uid, address)
        forcedAddressError?.let {
            return AuthResult.Error(it)
        }
        val current = addressesByUid.value[uid].orEmpty()
        val id = address.id.ifBlank { "addr_${addrIdSeq.getAndIncrement()}" }
        val now = clock.getAndAdd(100L)
        val others = current.filterNot { it.id == id }
        val makeDefault = others.isEmpty() || address.isDefault
        val saved = address.copy(id = id, isDefault = makeDefault, createdAt = now, updatedAt = now)
        val updatedOthers =
            if (makeDefault) others.map { it.copy(isDefault = false) }
            else if (others.none { it.isDefault })
                others.mapIndexed { idx, a -> if (idx == 0) a.copy(isDefault = true) else a }
            else others
        val sorted =
            (updatedOthers + saved).sortedWith(
                compareByDescending<UserAddress> { it.isDefault }.thenByDescending { it.updatedAt }
            )
        addressesByUid.value = addressesByUid.value + (uid to sorted)
        return AuthResult.Success(saved)
    }

    override suspend fun setDefaultAddress(uid: String, addressId: String): AuthResult<Unit> {
        setDefaultAddressHook?.invoke(uid, addressId)
        forcedAddressError?.let {
            return AuthResult.Error(it)
        }
        val current = addressesByUid.value[uid].orEmpty()
        if (current.none { it.id == addressId }) return AuthResult.Error(AuthError.Unknown)
        val updated =
            current
                .map { it.copy(isDefault = it.id == addressId) }
                .sortedByDescending { it.isDefault }
        addressesByUid.value = addressesByUid.value + (uid to updated)
        return AuthResult.Success(Unit)
    }

    override suspend fun deleteAddress(uid: String, addressId: String): AuthResult<Unit> {
        deleteAddressHook?.invoke(uid, addressId)
        forcedAddressError?.let {
            return AuthResult.Error(it)
        }
        val current = addressesByUid.value[uid].orEmpty()
        val target = current.firstOrNull { it.id == addressId } ?: return AuthResult.Success(Unit)
        val remaining = current.filterNot { it.id == addressId }
        val adjusted =
            if (target.isDefault && remaining.isNotEmpty() && remaining.none { it.isDefault }) {
                remaining.mapIndexed { idx, a -> if (idx == 0) a.copy(isDefault = true) else a }
            } else {
                remaining
            }
        addressesByUid.value = addressesByUid.value + (uid to adjusted)
        return AuthResult.Success(Unit)
    }
}
