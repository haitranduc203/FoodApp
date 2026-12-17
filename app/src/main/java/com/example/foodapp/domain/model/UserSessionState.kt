package com.example.foodapp.domain.model

enum class CartMergeConflictReason {
    QUANTITY_LIMIT_EXCEEDED,
    PRICE_CONFLICT,
    SESSION_CONFLICT,
    INVALID_DATA,
}

sealed interface GuestCartMergeStatus {
    data object None : GuestCartMergeStatus

    data object Merging : GuestCartMergeStatus

    data class Merged(val mergedLineCount: Int, val mergedTotalQuantity: Int) :
        GuestCartMergeStatus

    data class Conflict(
        val reason: CartMergeConflictReason,
        val guestSessionId: String,
        val foodId: String? = null,
        val storedPriceVnd: Long? = null,
        val guestPriceVnd: Long? = null,
        val existingQuantity: Int? = null,
        val guestQuantity: Int? = null,
    ) : GuestCartMergeStatus

    data class Failed(val guestSessionId: String) : GuestCartMergeStatus
}

sealed interface UserSessionState {
    /** Startup initialization while checking persisted FirebaseAuth state. */
    data object Initializing : UserSessionState

    /** Unauthenticated browsing state with Room guest cart support. */
    data object Guest : UserSessionState

    /** Signed-in user whose role in `Roles/{uid}` is currently being verified. */
    data class VerifyingRole(val user: AuthUser) : UserSessionState

    /**
     * Signed-in user whose role could not be verified (e.g. offline/network error/invalid value).
     * Never grants ADMIN access and never merges guest cart until role is verified.
     */
    data class RoleVerificationFailed(val user: AuthUser, val error: AuthError) : UserSessionState

    /** Verified CUSTOMER session with UID-scoped Room cart (`CartOwner.Account(user.uid)`). */
    data class Customer(
        val user: AuthUser,
        val profile: UserProfile? = null,
        val isProfileSyncPending: Boolean = false,
        val mergeStatus: GuestCartMergeStatus = GuestCartMergeStatus.None,
    ) : UserSessionState {
        val cartOwner: CartOwner.Account
            get() = CartOwner.Account(user.uid)
    }

    /** Verified ADMIN session routed exclusively to the Admin area (never merges guest cart). */
    data class Admin(val user: AuthUser, val profile: UserProfile? = null) : UserSessionState
}

sealed interface SessionEvent {
    data object SessionExpired : SessionEvent

    data class GuestCartMerged(val mergedLineCount: Int, val mergedTotalQuantity: Int) :
        SessionEvent

    data object SignedOut : SessionEvent

    data object AdminRoleRevoked : SessionEvent
}
