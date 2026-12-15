package com.example.foodapp.domain.model

/**
 * Explicit owner identity for a cart stored in Room.
 *
 * Storage keys are strictly injective and disjoint by prefix:
 * - [Guest] always maps to `"guest:<sessionId>"`.
 * - [Account] always maps to `"user:<uid>"`.
 *
 * Therefore even a hypothetical UID equal to `"guest"` or `"guest:sess_1"` maps to `"user:guest"` /
 * `"user:guest:sess_1"`, and different guest sessions `"guest:old"` vs `"guest:new"` can never
 * collide with each other or with any account.
 */
sealed interface CartOwner {
    val storageKey: String

    data class Guest(val sessionId: String) : CartOwner {
        init {
            require(CartRules.isValidGuestSessionId(sessionId)) {
                "Guest sessionId must be non-blank, trimmed, and free of control characters"
            }
        }

        override val storageKey: String = "$GUEST_STORAGE_KEY_PREFIX$sessionId"
    }

    data class Account(val uid: String) : CartOwner {
        init {
            require(isValidAccountUid(uid)) {
                "Account uid must be non-blank, trimmed, and free of control characters"
            }
        }

        override val storageKey: String = "$USER_STORAGE_KEY_PREFIX$uid"
    }

    companion object {
        const val GUEST_STORAGE_KEY_PREFIX = "guest:"
        const val USER_STORAGE_KEY_PREFIX = "user:"

        /**
         * Legacy unscoped guest storage key used only in Room schema v1 prior to session isolation.
         * Never accepted by [fromStorageKey] for active cart operations; handled exclusively during
         * explicit v1 -> v2 migration.
         */
        internal const val LEGACY_V1_GUEST_STORAGE_KEY = "guest"

        fun isValidAccountUid(uid: String?): Boolean {
            if (uid.isNullOrBlank()) return false
            if (uid != uid.trim()) return false
            if (uid.any { it.code < 0x20 || it.code == 0x7F }) return false
            return true
        }

        fun guestOrNull(rawSessionId: String?): Guest? =
            if (CartRules.isValidGuestSessionId(rawSessionId)) Guest(rawSessionId!!) else null

        fun accountOrNull(rawUid: String?): Account? =
            if (isValidAccountUid(rawUid)) Account(rawUid!!) else null

        fun fromStorageKey(storageKey: String): CartOwner =
            when {
                storageKey.startsWith(GUEST_STORAGE_KEY_PREFIX) -> {
                    val sessionId = storageKey.removePrefix(GUEST_STORAGE_KEY_PREFIX)
                    Guest(sessionId)
                }
                storageKey.startsWith(USER_STORAGE_KEY_PREFIX) -> {
                    val uid = storageKey.removePrefix(USER_STORAGE_KEY_PREFIX)
                    Account(uid)
                }
                else ->
                    throw IllegalArgumentException("Unknown cart owner storage key: $storageKey")
            }
    }
}
