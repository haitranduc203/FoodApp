package com.example.foodapp.domain.repository

import com.example.foodapp.domain.model.AuthResult
import com.example.foodapp.domain.model.AuthState
import com.example.foodapp.domain.model.AuthUser
import kotlinx.coroutines.flow.StateFlow

interface AuthRepository {
    val authState: StateFlow<AuthState>

    fun currentUser(): AuthUser?

    suspend fun reloadCurrentUser(): AuthResult<AuthUser?>

    suspend fun signInWithEmail(email: String, password: String): AuthResult<AuthUser>

    suspend fun registerWithEmail(
        fullName: String,
        email: String,
        password: String,
    ): AuthResult<AuthUser>

    suspend fun sendPasswordResetEmail(email: String): AuthResult<Unit>

    suspend fun changePassword(currentPassword: String, newPassword: String): AuthResult<Unit>

    suspend fun signOut(): AuthResult<Unit>
}
