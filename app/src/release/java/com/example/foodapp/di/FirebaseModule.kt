package com.example.foodapp.di

import com.example.foodapp.BuildConfig
import com.example.foodapp.data.repository.DefaultFirebaseConnectionController
import com.example.foodapp.data.repository.FirebaseConnectionController
import com.example.foodapp.data.repository.OrderServerRestConfig
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.FirebaseDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object FirebaseModule {

    @Provides
    @Singleton
    fun provideFirebaseAuth(): FirebaseAuth {
        // Release builds use production Firebase Authentication with zero useEmulator() calls.
        return FirebaseAuth.getInstance()
    }

    @Provides
    @Singleton
    fun provideFirebaseDatabase(): FirebaseDatabase {
        // Release builds retain the production Firebase Realtime Database URL
        // with zero useEmulator() calls and zero cleartext debug configuration.
        return FirebaseDatabase.getInstance(BuildConfig.FIREBASE_DATABASE_URL)
    }

    @Provides
    @Singleton
    fun provideOrderServerRestConfig(): OrderServerRestConfig =
        OrderServerRestConfig(
            baseUrl = BuildConfig.FIREBASE_DATABASE_URL.trim().trimEnd('/'),
            namespace = null,
        )

    @Provides
    @Singleton
    fun provideFirebaseConnectionController(): FirebaseConnectionController =
        DefaultFirebaseConnectionController
}
