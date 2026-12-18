package com.example.foodapp.domain.session

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import com.example.foodapp.domain.model.CartOwner
import java.util.concurrent.atomic.AtomicReference
import java.util.logging.Level
import java.util.logging.Logger

/**
 * Reactive cart-isolation gate exposed by [SessionStateProvider].
 *
 * When a Room `StorageError`, persistence failure, or process crash prevents proving that an
 * account's unmerged guest cart has been durably parked (`PENDING_MERGE`) and rotated to a clean
 * empty Guest session, Firebase Auth sign-out still completes while [RecoveryRequired] locks Guest
 * cart access and blocks any other account from viewing, merging, or discarding the unisolated cart
 * until Room recovery succeeds.
 */
sealed interface CartIsolationState {
    data object Clear : CartIsolationState

    data class RecoveryRequired(
        val ownerToIsolate: CartOwner.Account,
        val cause: Throwable? = null,
    ) : CartIsolationState

    /**
     * Persisted lock journal could not be read or contained a malformed/corrupted owner key.
     * Ownership of any existing ACTIVE guest cart cannot be verified, so cart access fails closed
     * without clearing journal evidence until recovery succeeds or the unverified guest cart is
     * explicitly quarantined/reset.
     */
    data class JournalReadError(val cause: Throwable) : CartIsolationState
}

/** Result of reading the persisted cart-isolation lock journal. */
sealed interface CartIsolationLockReadResult {
    /** Lock key is confirmed absent from persistent storage. */
    data object Missing : CartIsolationLockReadResult

    /** Lock key is present with a non-blank raw string value. */
    data class Present(val ownerKey: String) : CartIsolationLockReadResult

    /**
     * Reading the lock key failed (wrong stored value type, blank/null value under an existing key,
     * or storage I/O/runtime exception). Callers MUST NOT treat this as [Missing].
     */
    data class ReadError(val cause: Throwable) : CartIsolationLockReadResult
}

/**
 * Durable journal storing an account's `ownerKey` (`user:<uid>`) whenever cart-isolation recovery
 * must survive a Room `StorageError` or a hard crash between Firebase Auth `signOut()` and the Room
 * parking transaction.
 */
interface CartIsolationLockStore {
    fun getPendingOwnerKey(): String?

    /**
     * Reads the persisted lock journal while explicitly distinguishing [Missing], [Present], and
     * [ReadError]. Default implementation delegates to [getPendingOwnerKey] so existing
     * implementations remain source/binary compatible.
     */
    fun readPendingOwnerKey(): CartIsolationLockReadResult =
        try {
            val raw = getPendingOwnerKey()
            if (raw == null) {
                CartIsolationLockReadResult.Missing
            } else if (raw.isBlank()) {
                CartIsolationLockReadResult.ReadError(
                    IllegalStateException("Persisted cart isolation lock key is blank")
                )
            } else {
                CartIsolationLockReadResult.Present(raw)
            }
        } catch (e: Exception) {
            CartIsolationLockReadResult.ReadError(e)
        }

    /** Persists [ownerKey] synchronously. Returns `true` iff durably committed to storage. */
    fun setPendingOwnerKey(ownerKey: String): Boolean

    /** Clears any persisted pending owner key synchronously. Returns `true` iff committed. */
    fun clearPendingOwnerKey(): Boolean
}

class InMemoryCartIsolationLockStore : CartIsolationLockStore {
    private val ref = AtomicReference<String?>(null)

    override fun getPendingOwnerKey(): String? = ref.get()

    override fun readPendingOwnerKey(): CartIsolationLockReadResult {
        val raw = ref.get() ?: return CartIsolationLockReadResult.Missing
        return if (raw.isBlank()) {
            CartIsolationLockReadResult.ReadError(
                IllegalStateException("In-memory cart isolation lock key is blank")
            )
        } else {
            CartIsolationLockReadResult.Present(raw)
        }
    }

    override fun setPendingOwnerKey(ownerKey: String): Boolean {
        ref.set(ownerKey)
        return true
    }

    override fun clearPendingOwnerKey(): Boolean {
        ref.set(null)
        return true
    }
}

class SharedPrefsCartIsolationLockStore internal constructor(private val prefs: SharedPreferences) :
    CartIsolationLockStore {

    constructor(
        context: Context,
        prefsName: String = DEFAULT_PREFS_NAME,
    ) : this(context.applicationContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE))

    override fun getPendingOwnerKey(): String? =
        (readPendingOwnerKey() as? CartIsolationLockReadResult.Present)?.ownerKey

    override fun readPendingOwnerKey(): CartIsolationLockReadResult =
        try {
            if (!prefs.contains(KEY_PENDING_OWNER)) {
                CartIsolationLockReadResult.Missing
            } else {
                val raw = prefs.getString(KEY_PENDING_OWNER, null)
                if (raw.isNullOrBlank()) {
                    CartIsolationLockReadResult.ReadError(
                        IllegalStateException("Persisted cart isolation lock key is blank or null")
                    )
                } else {
                    CartIsolationLockReadResult.Present(raw)
                }
            }
        } catch (e: Exception) {
            LOGGER.log(Level.WARNING, "Failed to read persisted cart isolation lock", e)
            CartIsolationLockReadResult.ReadError(e)
        }

    @SuppressLint("ApplySharedPref", "UseKtx")
    override fun setPendingOwnerKey(ownerKey: String): Boolean {
        // Explicit Editor.commit() result check is required so callers never assume durability when
        // disk persistence returns false or throws.
        return try {
            val committed = prefs.edit().putString(KEY_PENDING_OWNER, ownerKey).commit()
            if (!committed) {
                LOGGER.log(Level.WARNING, "SharedPreferences.commit() returned false on lock write")
            }
            committed
        } catch (e: Exception) {
            LOGGER.log(Level.WARNING, "Failed to commit cart isolation lock", e)
            false
        }
    }

    @SuppressLint("ApplySharedPref", "UseKtx")
    override fun clearPendingOwnerKey(): Boolean {
        return try {
            val committed = prefs.edit().remove(KEY_PENDING_OWNER).commit()
            if (!committed) {
                LOGGER.log(Level.WARNING, "SharedPreferences.commit() returned false on lock clear")
            }
            committed
        } catch (e: Exception) {
            LOGGER.log(Level.WARNING, "Failed to clear cart isolation lock", e)
            false
        }
    }

    private companion object {
        private const val DEFAULT_PREFS_NAME = "foodapp_cart_isolation_lock"
        private const val KEY_PENDING_OWNER = "pending_owner_key"
        private val LOGGER =
            Logger.getLogger(SharedPrefsCartIsolationLockStore::class.java.simpleName)
    }
}
