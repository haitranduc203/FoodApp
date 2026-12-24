package com.example.foodapp.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.room.Room
import com.example.foodapp.data.local.AppDatabase
import com.example.foodapp.data.local.dao.CartDao
import com.example.foodapp.data.local.dao.PendingCheckoutDao
import com.example.foodapp.domain.session.CartIsolationLockStore
import com.example.foodapp.domain.session.SessionRevocationStore
import com.example.foodapp.domain.session.SharedPrefsCartIsolationLockStore
import com.example.foodapp.domain.session.SharedPrefsSessionRevocationStore
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideAppDatabase(@ApplicationContext context: Context): AppDatabase =
        Room.databaseBuilder(
                context = context,
                klass = AppDatabase::class.java,
                name = AppDatabase.DATABASE_NAME,
            )
            .addMigrations(*AppDatabase.ALL_MIGRATIONS)
            .build()

    @Provides fun provideCartDao(database: AppDatabase): CartDao = database.cartDao()

    @Provides
    fun providePendingCheckoutDao(database: AppDatabase): PendingCheckoutDao =
        database.pendingCheckoutDao()

    @Provides
    @Singleton
    fun provideCartIsolationLockStore(
        @ApplicationContext context: Context
    ): CartIsolationLockStore = SharedPrefsCartIsolationLockStore(context)

    @Provides
    @Singleton
    fun provideSessionRevocationStore(
        @ApplicationContext context: Context
    ): SessionRevocationStore = SharedPrefsSessionRevocationStore(context)

    @Provides
    @Singleton
    fun provideSearchHistoryPreferencesDataStore(
        @ApplicationContext context: Context
    ): DataStore<Preferences> =
        PreferenceDataStoreFactory.create(
            produceFile = { context.preferencesDataStoreFile("foodapp_search_history") }
        )
}
