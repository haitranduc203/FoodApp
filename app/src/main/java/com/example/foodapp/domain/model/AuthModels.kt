package com.example.foodapp.domain.model

enum class UserRole {
    CUSTOMER,
    ADMIN,
}

data class AuthUser(val uid: String, val email: String, val displayName: String? = null)

sealed interface AuthState {
    data object Loading : AuthState

    data object Unauthenticated : AuthState

    data class Authenticated(val user: AuthUser) : AuthState
}

sealed interface AuthError {
    data object InvalidCredentials : AuthError

    data object UserNotFound : AuthError

    data object EmailAlreadyInUse : AuthError

    data object WeakPassword : AuthError

    data object InvalidEmail : AuthError

    data object TooManyRequests : AuthError

    data object NetworkError : AuthError

    data object RequiresRecentLogin : AuthError

    data object SessionExpired : AuthError

    data object PermissionDenied : AuthError

    data class ProfileSyncFailed(val uid: String) : AuthError

    data object Unknown : AuthError
}

sealed interface AuthResult<out T> {
    data class Success<T>(val data: T) : AuthResult<T>

    data class Error(val error: AuthError) : AuthResult<Nothing>
}

data class UserProfile(
    val uid: String,
    val fullName: String,
    val email: String,
    val phone: String = "",
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
)

data class UserAddress(
    val id: String,
    val recipientName: String,
    val phone: String,
    val addressLine: String,
    val note: String = "",
    val isDefault: Boolean = false,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
)

object AuthValidators {
    const val MIN_PASSWORD_LENGTH = 6
    const val MAX_NAME_LENGTH = 100
    const val MAX_EMAIL_LENGTH = 254
    const val MAX_PHONE_LENGTH = 20
    const val MAX_ADDRESS_LINE_LENGTH = 300
    const val MAX_ADDRESS_NOTE_LENGTH = 200

    private val EMAIL_REGEX = Regex("^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$")
    private val PHONE_ALLOWED_CHARS_REGEX = Regex("^[+]?[0-9\\s.-]{9,20}$")

    fun normalizeEmail(raw: String): String = raw.trim().lowercase()

    fun isValidEmail(raw: String): Boolean {
        val email = normalizeEmail(raw)
        return email.isNotEmpty() && email.length <= MAX_EMAIL_LENGTH && EMAIL_REGEX.matches(email)
    }

    fun isValidPassword(raw: String): Boolean =
        raw.length >= MIN_PASSWORD_LENGTH && raw.none { it.code < 0x20 || it.code == 0x7F }

    fun isValidName(raw: String): Boolean {
        val trimmed = raw.trim()
        return trimmed.length in 2..MAX_NAME_LENGTH &&
            trimmed.none { it.code < 0x20 || it.code == 0x7F }
    }

    fun isValidPhone(raw: String, required: Boolean): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return !required
        if (trimmed.length > MAX_PHONE_LENGTH) return false
        if (!PHONE_ALLOWED_CHARS_REGEX.matches(trimmed)) return false
        val digits = trimmed.count { it.isDigit() }
        return digits in 9..15
    }

    fun isValidAddressLine(raw: String): Boolean {
        val trimmed = raw.trim()
        return trimmed.length in 5..MAX_ADDRESS_LINE_LENGTH &&
            trimmed.none { it.code < 0x20 || it.code == 0x7F }
    }

    fun isValidAddressNote(raw: String): Boolean {
        val trimmed = raw.trim()
        return trimmed.length <= MAX_ADDRESS_NOTE_LENGTH &&
            trimmed.none { it.code < 0x20 && it != '\n' || it.code == 0x7F }
    }
}
