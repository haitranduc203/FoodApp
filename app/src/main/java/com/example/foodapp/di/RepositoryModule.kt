package com.example.foodapp.di

import com.example.foodapp.data.local.SearchHistoryDataStore
import com.example.foodapp.data.repository.CartRepositoryImpl
import com.example.foodapp.data.repository.FirebaseAdminCatalogRepositoryImpl
import com.example.foodapp.data.repository.FirebaseAuthRepositoryImpl
import com.example.foodapp.data.repository.FirebaseFavoriteRepositoryImpl
import com.example.foodapp.data.repository.FirebaseOrderRepositoryImpl
import com.example.foodapp.data.repository.FirebaseStatisticsRepositoryImpl
import com.example.foodapp.data.repository.FirebaseUserRepositoryImpl
import com.example.foodapp.data.repository.FoodRepositoryImpl
import com.example.foodapp.domain.repository.AdminCatalogRepository
import com.example.foodapp.domain.repository.AuthRepository
import com.example.foodapp.domain.repository.CartRepository
import com.example.foodapp.domain.repository.FavoriteRepository
import com.example.foodapp.domain.repository.FoodRepository
import com.example.foodapp.domain.repository.OrderRepository
import com.example.foodapp.domain.repository.SearchHistoryRepository
import com.example.foodapp.domain.repository.StatisticsRepository
import com.example.foodapp.domain.repository.UserRepository
import com.example.foodapp.domain.session.SessionStateProvider
import com.example.foodapp.domain.session.UserSessionManager
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class RepositoryModule {

    @Binds
    @Singleton
    abstract fun bindAuthRepository(authRepositoryImpl: FirebaseAuthRepositoryImpl): AuthRepository

    @Binds
    @Singleton
    abstract fun bindUserRepository(userRepositoryImpl: FirebaseUserRepositoryImpl): UserRepository

    @Binds
    @Singleton
    abstract fun bindSessionStateProvider(
        userSessionManager: UserSessionManager
    ): SessionStateProvider

    @Binds
    @Singleton
    abstract fun bindFoodRepository(foodRepositoryImpl: FoodRepositoryImpl): FoodRepository

    @Binds
    @Singleton
    abstract fun bindCartRepository(cartRepositoryImpl: CartRepositoryImpl): CartRepository

    @Binds
    @Singleton
    abstract fun bindOrderRepository(
        orderRepositoryImpl: FirebaseOrderRepositoryImpl
    ): OrderRepository

    @Binds
    @Singleton
    abstract fun bindAdminCatalogRepository(
        adminCatalogRepositoryImpl: FirebaseAdminCatalogRepositoryImpl
    ): AdminCatalogRepository

    @Binds
    @Singleton
    abstract fun bindFavoriteRepository(
        favoriteRepositoryImpl: FirebaseFavoriteRepositoryImpl
    ): FavoriteRepository

    @Binds
    @Singleton
    abstract fun bindSearchHistoryRepository(
        searchHistoryDataStore: SearchHistoryDataStore
    ): SearchHistoryRepository

    @Binds
    @Singleton
    abstract fun bindStatisticsRepository(
        statisticsRepositoryImpl: FirebaseStatisticsRepositoryImpl
    ): StatisticsRepository
}
