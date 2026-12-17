package com.example.foodapp.core.ui

import androidx.annotation.StringRes
import com.example.foodapp.R
import com.example.foodapp.domain.model.AuthError

@StringRes
fun AuthError.toMessageResId(): Int =
    when (this) {
        AuthError.InvalidCredentials -> R.string.auth_error_invalid_credentials
        AuthError.UserNotFound -> R.string.auth_error_user_not_found
        AuthError.EmailAlreadyInUse -> R.string.auth_error_email_in_use
        AuthError.WeakPassword -> R.string.auth_error_weak_password
        AuthError.InvalidEmail -> R.string.auth_error_invalid_email
        AuthError.TooManyRequests -> R.string.auth_error_too_many_requests
        AuthError.NetworkError -> R.string.auth_error_network
        AuthError.RequiresRecentLogin -> R.string.auth_error_requires_recent_login
        AuthError.SessionExpired -> R.string.auth_error_session_expired
        AuthError.PermissionDenied -> R.string.auth_error_permission_denied
        is AuthError.ProfileSyncFailed -> R.string.auth_error_profile_sync
        AuthError.Unknown -> R.string.auth_error_unknown
    }
