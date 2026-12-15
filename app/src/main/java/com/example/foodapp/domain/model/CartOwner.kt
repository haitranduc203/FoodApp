package com.example.foodapp.domain.model

/**
 * Explicit owner identity for a cart stored in Room.
 *
 * Storage keys are strictly disjoint by construction:
 * - [Guest] always maps to `"guest"`.
 * - [Account] always maps to `"user:<uid>"`.
 *
 * Therefore even a hypothetical UID equal to `"guest"` or `"user:guest"` maps to `"user:guest"` /
 * `"user:user:guest"` and can never collide with [Guest] or another account.
 */
sealed interface CartOwner {
    val storageKey: String

    data object Guest : CartOwner {
        override val storageKey: String = GUEST_STORAGE_KEY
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
        const val GUEST_STORAGE_KEY = "guest"
        const val USER_STORAGE_KEY_PREFIX = "user:"

        fun isValidAccountUid(uid: String?): Boolean {
            if (uid.isNullOrBlank()) return false
            if (uid != uid.trim()) return false
            if (uid.any { it.code < 0x20 || it.code == 0x7F }) return false
            return true
        }

        fun accountOrNull(rawUid: String?): Account? =
            if (isValidAccountUid(rawUid)) Account(rawUid!!) else null

        fun fromStorageKey(storageKey: String): CartOwner =
            when {
                storageKey == GUEST_STORAGE_KEY -> Guest
                storageKey.startsWith(USER_STORAGE_KEY_PREFIX) -> {
                    val uid = storageKey.removePrefix(USER_STORAGE_KEY_PREFIX)
                    Account(uid)
                }
                else ->
                    throw IllegalArgumentException("Unknown cart owner storage key: $storageKey")
            }
    }
}
