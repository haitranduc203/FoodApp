package com.example.foodapp.domain.session

import android.annotation.SuppressLint
import android.content.Context
import androidx.core.content.edit
import com.example.foodapp.domain.model.CartOwner
import java.util.concurrent.atomic.AtomicReference

/**
 * Reactive cart-isolation gate exposed by [SessionStateProvider].
 *
 * When a Room `StorageError` or process crash prevents proving that an account's unmerged guest
 * cart has been durably parked (`PENDING_MERGE`) and rotated to a clean empty Guest session,
 * Firebase Auth sign-out still completes while [RecoveryRequired] locks Guest cart access and
 * blocks any other account from viewing, merging, or discarding the unisolated cart until Room
 * recovery succeeds.
 */
sealed interface CartIsolationState {
    data object Clear : CartIsolationState

    data class RecoveryRequired(
        val ownerToIsolate: CartOwner.Account,
        val cause: Throwable? = null,
    ) : CartIsolationState
}

/**
 * Durable journal storing an account's `ownerKey` (`user:<uid>`) whenever cart-isolation recovery
 * must survive a Room `StorageError` or a hard crash between Firebase Auth `signOut()` and the Room
 * parking transaction.
 */
interface CartIsolationLockStore {
    fun getPendingOwnerKey(): String?

    fun setPendingOwnerKey(ownerKey: String)

    fun clearPendingOwnerKey()
}

class InMemoryCartIsolationLockStore : CartIsolationLockStore {
    private val ref = AtomicReference<String?>(null)

    override fun getPendingOwnerKey(): String? = ref.get()

    override fun setPendingOwnerKey(ownerKey: String) {
        ref.set(ownerKey)
    }

    override fun clearPendingOwnerKey() {
        ref.set(null)
    }
}

class SharedPrefsCartIsolationLockStore(context: Context, prefsName: String = DEFAULT_PREFS_NAME) :
    CartIsolationLockStore {
    private val prefs =
        context.applicationContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE)

    override fun getPendingOwnerKey(): String? = prefs.getString(KEY_PENDING_OWNER, null)

    @SuppressLint("ApplySharedPref")
    override fun setPendingOwnerKey(ownerKey: String) {
        // Synchronous commit is intentional so crash between Auth signOut() and Room stays durable.
        prefs.edit(commit = true) { putString(KEY_PENDING_OWNER, ownerKey) }
    }

    @SuppressLint("ApplySharedPref")
    override fun clearPendingOwnerKey() {
        prefs.edit(commit = true) { remove(KEY_PENDING_OWNER) }
    }

    private companion object {
        private const val DEFAULT_PREFS_NAME = "foodapp_cart_isolation_lock"
        private const val KEY_PENDING_OWNER = "pending_owner_key"
    }
}
