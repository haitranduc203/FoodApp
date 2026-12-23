package com.example.foodapp.di

import android.util.Log
import com.example.foodapp.BuildConfig
import com.example.foodapp.data.repository.FirebaseConnectionController
import com.example.foodapp.data.repository.OrderServerRestConfig
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.Logger
import com.google.firebase.database.ValueEventListener
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.net.URI
import java.util.logging.Level
import java.util.logging.Logger as JulLogger
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object FirebaseModule {

    private val emulatorLock = Any()
    private val logger = JulLogger.getLogger("DebugFirebaseModule")

    @Volatile private var cachedEmulatorDatabase: FirebaseDatabase? = null
    @Volatile private var cachedEmulatorAuth: FirebaseAuth? = null

    @Provides
    @Singleton
    fun provideFirebaseAuth(): FirebaseAuth {
        // Debug builds unconditionally target the local Firebase Auth Emulator
        // and NEVER authenticate against production Firebase Auth.
        cachedEmulatorAuth?.let {
            return it
        }
        return synchronized(emulatorLock) {
            cachedEmulatorAuth
                ?: FirebaseAuth.getInstance().also { auth ->
                    auth.useEmulator(
                        BuildConfig.FIREBASE_EMULATOR_HOST,
                        BuildConfig.FIREBASE_AUTH_EMULATOR_PORT,
                    )
                    cachedEmulatorAuth = auth
                }
        }
    }

    @Provides
    @Singleton
    fun provideFirebaseDatabase(): FirebaseDatabase {
        // Debug builds unconditionally target the dedicated local demo namespace on
        // Firebase Realtime Database Emulator and NEVER fall back to production.
        // Caching the configured instance avoids FirebaseDatabaseComponent's mutated
        // RepoInfo HashMap key cache-miss when called across multiple containers/tests.
        cachedEmulatorDatabase?.let {
            return it
        }
        return synchronized(emulatorLock) {
            cachedEmulatorDatabase
                ?: FirebaseDatabase.getInstance(BuildConfig.FIREBASE_DATABASE_URL).also { db ->
                    if (Log.isLoggable("FoodAppFirebase", Log.DEBUG)) {
                        db.setLogLevel(Logger.Level.DEBUG)
                    }
                    db.useEmulator(
                        BuildConfig.FIREBASE_EMULATOR_HOST,
                        BuildConfig.FIREBASE_EMULATOR_PORT,
                    )
                    DebugEmulatorFirebaseConnectionController.installEmulatorCachedHostGuard(db)
                    cachedEmulatorDatabase = db
                }
        }
    }

    @Provides
    @Singleton
    fun provideOrderServerRestConfig(): OrderServerRestConfig {
        val namespace =
            runCatching { URI(BuildConfig.FIREBASE_DATABASE_URL).host }
                .getOrNull()
                ?.substringBefore('.')
                ?.takeIf { it.isNotBlank() }
        return OrderServerRestConfig(
            baseUrl =
                "http://${BuildConfig.FIREBASE_EMULATOR_HOST}:${BuildConfig.FIREBASE_EMULATOR_PORT}",
            namespace = namespace,
        )
    }

    @Provides
    @Singleton
    fun provideFirebaseConnectionController(): FirebaseConnectionController =
        DebugEmulatorFirebaseConnectionController

    internal object DebugEmulatorFirebaseConnectionController : FirebaseConnectionController {
        override fun reconnect(firebaseDatabase: FirebaseDatabase, reason: String) {
            logger.log(
                Level.INFO,
                "Reconnecting debug FirebaseDatabase (reason=$reason, emulatorHost=${BuildConfig.FIREBASE_EMULATOR_HOST}:${BuildConfig.FIREBASE_EMULATOR_PORT})",
            )
            firebaseDatabase.goOffline()
            clearPoisonedEmulatorCachedHostIfNeeded(firebaseDatabase)
            firebaseDatabase.goOnline()
        }

        /**
         * Firebase RTDB Emulator (`127.0.0.1:<port>` on host) returns `"h": "127.0.0.1:<port>"` in
         * its WebSocket handshake. In `firebase-database:23.0.0`, `PersistentConnectionImpl` stores
         * that host in `cachedHost` and never clears it on disconnect. When Android AVDs connect
         * through `10.0.2.2:<port>`, any subsequent disconnect (such as Android 15/16
         * `APP_BACKGROUND` socket teardown after ~5s) leaves the SDK stuck reconnecting to the
         * AVD's own `127.0.0.1:<port>` (`ECONNREFUSED`) forever.
         *
         * Scheduling `onCacheHost(null)` on the `Repo`'s single-threaded FIFO `RunLoop` between
         * `goOffline()` (`interrupt`) and `goOnline()` (`resume`) resets `cachedHost` to `null` so
         * the next WebSocket attempt uses the configured `HostInfo` (`10.0.2.2:<port>`).
         */
        /**
         * Proactively clears `PersistentConnectionImpl.cachedHost` (`"127.0.0.1:<port>"`) after
         * every RTDB Emulator handshake (`connected == true`) and on disconnect (`connected ==
         * false`), without ever calling `goOnline()`. That way, when `FirebaseAuth` triggers
         * `interrupt("token_refresh")` + `resume("token_refresh")` on login/register/logout or
         * after an idle disconnect, the SDK immediately reconnects to `10.0.2.2:<port>` instead of
         * looping on `ECONNREFUSED` against `127.0.0.1:<port>` inside the AVD.
         */
        internal fun installEmulatorCachedHostGuard(firebaseDatabase: FirebaseDatabase) {
            val configuredHost = BuildConfig.FIREBASE_EMULATOR_HOST.lowercase()
            if (configuredHost == "127.0.0.1" || configuredHost == "localhost") {
                return
            }
            firebaseDatabase
                .getReference(".info/connected")
                .addValueEventListener(
                    object : ValueEventListener {
                        override fun onDataChange(snapshot: DataSnapshot) {
                            clearPoisonedEmulatorCachedHostIfNeeded(firebaseDatabase)
                        }

                        override fun onCancelled(error: DatabaseError) = Unit
                    }
                )
        }

        internal fun clearPoisonedEmulatorCachedHostIfNeeded(firebaseDatabase: FirebaseDatabase) {
            val configuredHost = BuildConfig.FIREBASE_EMULATOR_HOST.lowercase()
            if (configuredHost == "127.0.0.1" || configuredHost == "localhost") {
                return
            }
            runCatching {
                    val repoField =
                        FirebaseDatabase::class.java.getDeclaredField("repo").apply {
                            isAccessible = true
                        }
                    val repo = repoField.get(firebaseDatabase) ?: return
                    val repoClass = repo.javaClass
                    val connectionField =
                        repoClass.getDeclaredField("connection").apply { isAccessible = true }
                    val scheduleNow = repoClass.getMethod("scheduleNow", Runnable::class.java)
                    scheduleNow.invoke(
                        repo,
                        Runnable {
                            runCatching {
                                    val connection = connectionField.get(repo) ?: return@Runnable
                                    val onCacheHost =
                                        connection.javaClass.getMethod(
                                            "onCacheHost",
                                            String::class.java,
                                        )
                                    onCacheHost.invoke(connection, null)
                                    logger.log(
                                        Level.INFO,
                                        "Cleared poisoned emulator cachedHost on Firebase RunLoop; next reconnect will target ${BuildConfig.FIREBASE_EMULATOR_HOST}:${BuildConfig.FIREBASE_EMULATOR_PORT}",
                                    )
                                }
                                .onFailure { err ->
                                    logger.log(
                                        Level.WARNING,
                                        "Failed clearing emulator cachedHost on RunLoop",
                                        err,
                                    )
                                }
                        },
                    )
                }
                .onFailure { err ->
                    logger.log(
                        Level.WARNING,
                        "Unable to schedule emulator cachedHost reset; falling back to standard goOffline/goOnline",
                        err,
                    )
                }
        }
    }
}
