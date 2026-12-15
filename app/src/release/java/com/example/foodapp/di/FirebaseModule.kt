package com.example.foodapp.di

import com.example.foodapp.BuildConfig
import com.example.foodapp.data.repository.DefaultFirebaseConnectionController
import com.example.foodapp.data.repository.FirebaseConnectionController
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
    fun provideFirebaseDatabase(): FirebaseDatabase {
        // Release builds retain the production Firebase Realtime Database URL
        // with zero useEmulator() calls and zero cleartext debug configuration.
        return FirebaseDatabase.getInstance(BuildConfig.FIREBASE_DATABASE_URL)
    }

    @Provides
    @Singleton
    fun provideFirebaseConnectionController(): FirebaseConnectionController =
        DefaultFirebaseConnectionController
}
