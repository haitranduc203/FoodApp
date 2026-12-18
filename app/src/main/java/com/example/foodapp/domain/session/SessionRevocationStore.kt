package com.example.foodapp.domain.session

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import java.util.concurrent.atomic.AtomicReference
import java.util.logging.Level
import java.util.logging.Logger

/** Result of reading the durable pending-revocation journal on startup or recovery. */
sealed interface SessionRevocationReadResult {
    /** Confirmed absent: no pending session revocation is recorded. */
    data object Missing : SessionRevocationReadResult

    /** Confirmed present: the recorded UID's prior session was revoked and must not be restored. */
    data class Present(val revokedUid: String) : SessionRevocationReadResult

    /**
     * Reading the revocation record failed (wrong value type, blank/corrupt entry, or storage I/O
     * error). Startup MUST fail closed rather than blindly restoring a persisted Firebase session.
     */
    data class ReadError(val cause: Throwable) : SessionRevocationReadResult
}

/**
 * Durable store recording ONLY the UID of a session whose sign-out/expiration revocation is in
 * progress. Never stores passwords, ID tokens, or any sensitive credentials.
 *
 * Written synchronously BEFORE Room cart parking and Firebase Auth sign-out, and cleared ONLY once
 * Firebase Auth no longer holds the revoked session or a brand-new explicit authentication
 * succeeds.
 */
interface SessionRevocationStore {
    fun readPendingRevocation(): SessionRevocationReadResult

    fun markPendingRevocation(uid: String): Boolean

    fun clearPendingRevocation(): Boolean
}

class InMemorySessionRevocationStore : SessionRevocationStore {
    private val ref = AtomicReference<String?>(null)

    override fun readPendingRevocation(): SessionRevocationReadResult {
        val raw = ref.get() ?: return SessionRevocationReadResult.Missing
        return if (raw.isBlank()) {
            SessionRevocationReadResult.ReadError(
                IllegalStateException("In-memory pending revocation UID is blank")
            )
        } else {
            SessionRevocationReadResult.Present(raw)
        }
    }

    override fun markPendingRevocation(uid: String): Boolean {
        if (uid.isBlank()) return false
        ref.set(uid)
        return true
    }

    override fun clearPendingRevocation(): Boolean {
        ref.set(null)
        return true
    }
}

class SharedPrefsSessionRevocationStore internal constructor(private val prefs: SharedPreferences) :
    SessionRevocationStore {

    constructor(
        context: Context,
        prefsName: String = DEFAULT_PREFS_NAME,
    ) : this(context.applicationContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE))

    override fun readPendingRevocation(): SessionRevocationReadResult =
        try {
            if (!prefs.contains(KEY_PENDING_REVOKED_UID)) {
                SessionRevocationReadResult.Missing
            } else {
                val raw = prefs.getString(KEY_PENDING_REVOKED_UID, null)
                if (raw.isNullOrBlank()) {
                    SessionRevocationReadResult.ReadError(
                        IllegalStateException("Persisted pending revocation UID is blank or null")
                    )
                } else {
                    SessionRevocationReadResult.Present(raw)
                }
            }
        } catch (e: Exception) {
            LOGGER.log(Level.WARNING, "Failed to read persisted session revocation record", e)
            SessionRevocationReadResult.ReadError(e)
        }

    @SuppressLint("ApplySharedPref", "UseKtx")
    override fun markPendingRevocation(uid: String): Boolean {
        if (uid.isBlank()) return false
        return try {
            val committed = prefs.edit().putString(KEY_PENDING_REVOKED_UID, uid).commit()
            if (!committed) {
                LOGGER.log(
                    Level.WARNING,
                    "SharedPreferences.commit() returned false on revocation write",
                )
            }
            committed
        } catch (e: Exception) {
            LOGGER.log(Level.WARNING, "Failed to commit pending session revocation", e)
            false
        }
    }

    @SuppressLint("ApplySharedPref", "UseKtx")
    override fun clearPendingRevocation(): Boolean {
        return try {
            val committed = prefs.edit().remove(KEY_PENDING_REVOKED_UID).commit()
            if (!committed) {
                LOGGER.log(
                    Level.WARNING,
                    "SharedPreferences.commit() returned false on revocation clear",
                )
            }
            committed
        } catch (e: Exception) {
            LOGGER.log(Level.WARNING, "Failed to clear pending session revocation", e)
            false
        }
    }

    internal companion object {
        internal const val DEFAULT_PREFS_NAME = "foodapp_session_revocation"
        internal const val KEY_PENDING_REVOKED_UID = "pending_revoked_uid"
        private val LOGGER =
            Logger.getLogger(SharedPrefsSessionRevocationStore::class.java.simpleName)
    }
}

/**
 * A failed SharedPreferences commit can still update the in-process cache. Consult both files on
 * startup and never prefer an ambiguous UID.
 */
internal class FallbackRevocationStore(
    private val primary: SessionRevocationStore,
    private val backup: SessionRevocationStore,
) : SessionRevocationStore {
    override fun markPendingRevocation(uid: String): Boolean =
        primary.markPendingRevocation(uid) || backup.markPendingRevocation(uid)

    override fun readPendingRevocation(): SessionRevocationReadResult {
        val first = primary.readPendingRevocation()
        val second = backup.readPendingRevocation()
        return when {
            first is SessionRevocationReadResult.ReadError -> first
            second is SessionRevocationReadResult.ReadError -> second
            first == SessionRevocationReadResult.Missing -> second
            second == SessionRevocationReadResult.Missing || first == second -> first
            else ->
                SessionRevocationReadResult.ReadError(
                    IllegalStateException("Conflicting session revocations")
                )
        }
    }

    override fun clearPendingRevocation(): Boolean {
        val cleared = primary.clearPendingRevocation()
        return backup.clearPendingRevocation() && cleared
    }
}
