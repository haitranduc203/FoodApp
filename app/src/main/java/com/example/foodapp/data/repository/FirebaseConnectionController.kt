package com.example.foodapp.data.repository

import com.google.firebase.database.FirebaseDatabase

/**
 * Abstraction for triggering a controlled reconnect on a shared [FirebaseDatabase] instance.
 *
 * Separating this interface allows the `debug` build variant to work around the Firebase RTDB
 * Emulator handshake `cachedHost = "127.0.0.1:<port>"` poison bug on Android Emulators (`10.0.2.2`)
 * while the `release` build variant uses strictly public [FirebaseDatabase.goOffline] /
 * [FirebaseDatabase.goOnline] APIs with zero emulator or debug-only code.
 */
interface FirebaseConnectionController {
    fun reconnect(firebaseDatabase: FirebaseDatabase, reason: String)
}

object DefaultFirebaseConnectionController : FirebaseConnectionController {
    override fun reconnect(firebaseDatabase: FirebaseDatabase, reason: String) {
        firebaseDatabase.goOffline()
        firebaseDatabase.goOnline()
    }
}
