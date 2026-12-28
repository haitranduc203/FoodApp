package com.example.foodapp.di

import com.example.foodapp.data.local.AppDatabase
import com.example.foodapp.data.local.dao.CartDao
import com.example.foodapp.data.local.dao.PendingCheckoutDao
import com.example.foodapp.domain.repository.AdminCatalogRepository
import com.example.foodapp.domain.repository.AuthRepository
import com.example.foodapp.domain.repository.CartRepository
import com.example.foodapp.domain.repository.FavoriteRepository
import com.example.foodapp.domain.repository.FoodRepository
import com.example.foodapp.domain.repository.OrderRepository
import com.example.foodapp.domain.repository.SearchHistoryRepository
import com.example.foodapp.domain.repository.StatisticsRepository
import com.example.foodapp.domain.repository.UserRepository
import com.example.foodapp.domain.session.UserSessionManager
import com.example.foodapp.domain.usecase.BestSellingSyncCoordinator
import com.example.foodapp.domain.usecase.BuildReorderPreviewUseCase
import com.example.foodapp.domain.usecase.CalculateCartTotalUseCase
import com.example.foodapp.domain.usecase.CheckoutCoordinator
import com.example.foodapp.domain.usecase.ConfirmReorderUseCase
import com.example.foodapp.domain.usecase.ToggleFavoriteUseCase
import com.example.foodapp.domain.usecase.UpdateOrderStatusUseCase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.FirebaseDatabase
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/**
 * Debug-only Hilt entry point allowing instrumented verification tests to inspect the real
 * [SingletonComponent] bindings for Room, Cart, Firebase Auth/RTDB, and Session without adding
 * test-only hooks to release builds.
 */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface CartFoundationDebugEntryPoint {
    fun appDatabase(): AppDatabase

    fun cartDao(): CartDao

    fun pendingCheckoutDao(): PendingCheckoutDao

    fun cartRepository(): CartRepository

    fun foodRepository(): FoodRepository

    fun orderRepository(): OrderRepository

    fun checkoutCoordinator(): CheckoutCoordinator

    fun calculateCartTotalUseCase(): CalculateCartTotalUseCase

    fun firebaseAuth(): FirebaseAuth

    fun firebaseDatabase(): FirebaseDatabase

    fun authRepository(): AuthRepository

    fun userRepository(): UserRepository

    fun userSessionManager(): UserSessionManager

    fun adminCatalogRepository(): AdminCatalogRepository

    fun favoriteRepository(): FavoriteRepository

    fun searchHistoryRepository(): SearchHistoryRepository

    fun toggleFavoriteUseCase(): ToggleFavoriteUseCase

    fun buildReorderPreviewUseCase(): BuildReorderPreviewUseCase

    fun confirmReorderUseCase(): ConfirmReorderUseCase

    fun statisticsRepository(): StatisticsRepository

    fun bestSellingSyncCoordinator(): BestSellingSyncCoordinator

    fun updateOrderStatusUseCase(): UpdateOrderStatusUseCase
}
