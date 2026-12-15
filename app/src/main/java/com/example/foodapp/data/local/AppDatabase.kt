package com.example.foodapp.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import com.example.foodapp.data.local.dao.CartDao
import com.example.foodapp.data.local.entity.CartEntity
import com.example.foodapp.data.local.entity.GuestCartMergeEntity

@Database(
    entities = [CartEntity::class, GuestCartMergeEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun cartDao(): CartDao

    companion object {
        const val DATABASE_NAME: String = "foodapp.db"
    }
}
