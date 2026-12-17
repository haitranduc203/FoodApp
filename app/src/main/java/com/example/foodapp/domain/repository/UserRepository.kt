package com.example.foodapp.domain.repository

import com.example.foodapp.domain.model.AuthResult
import com.example.foodapp.domain.model.DataStreamState
import com.example.foodapp.domain.model.UserAddress
import com.example.foodapp.domain.model.UserProfile
import com.example.foodapp.domain.model.UserRole
import kotlinx.coroutines.flow.Flow

interface UserRepository {
    suspend fun getUserRole(uid: String): AuthResult<UserRole>

    fun observeUserRole(uid: String): Flow<AuthResult<UserRole>>

    fun observeUserProfile(uid: String): Flow<DataStreamState<UserProfile?>>

    suspend fun getUserProfile(uid: String): AuthResult<UserProfile?>

    suspend fun createUserProfileIfAbsent(profile: UserProfile): AuthResult<UserProfile>

    suspend fun upsertUserProfile(profile: UserProfile): AuthResult<UserProfile>

    suspend fun updateUserProfile(
        uid: String,
        fullName: String,
        phone: String,
    ): AuthResult<UserProfile>

    fun observeAddresses(uid: String): Flow<DataStreamState<List<UserAddress>>>

    suspend fun saveAddress(uid: String, address: UserAddress): AuthResult<UserAddress>

    suspend fun setDefaultAddress(uid: String, addressId: String): AuthResult<Unit>

    suspend fun deleteAddress(uid: String, addressId: String): AuthResult<Unit>
}
