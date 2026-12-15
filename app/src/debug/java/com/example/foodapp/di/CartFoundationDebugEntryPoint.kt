package com.example.foodapp.di

import com.example.foodapp.data.local.AppDatabase
import com.example.foodapp.data.local.dao.CartDao
import com.example.foodapp.domain.repository.CartRepository
import com.example.foodapp.domain.usecase.CalculateCartTotalUseCase
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/**
 * Debug-only Hilt entry point allowing instrumented verification tests to inspect the real
 * [SingletonComponent] bindings for Room [AppDatabase], [CartDao], [CartRepository], and
 * [CalculateCartTotalUseCase] without adding test-only hooks to release builds.
 */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface CartFoundationDebugEntryPoint {
    fun appDatabase(): AppDatabase

    fun cartDao(): CartDao

    fun cartRepository(): CartRepository

    fun calculateCartTotalUseCase(): CalculateCartTotalUseCase
}
