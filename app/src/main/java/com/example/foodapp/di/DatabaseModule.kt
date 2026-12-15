package com.example.foodapp.di

import android.content.Context
import androidx.room.Room
import com.example.foodapp.data.local.AppDatabase
import com.example.foodapp.data.local.dao.CartDao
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
            .addMigrations(AppDatabase.MIGRATION_1_2)
            .build()

    @Provides fun provideCartDao(database: AppDatabase): CartDao = database.cartDao()
}
