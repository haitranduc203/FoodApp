package com.example.foodapp.repository

import android.util.Log
import com.example.foodapp.domain.CategoryModel
import com.example.foodapp.domain.FoodModel
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.Query
import com.google.firebase.database.ValueEventListener
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

class MainRepository {
    private val firebaseDatabase =
        FirebaseDatabase.getInstance("https://foodapp-6ac14-default-rtdb.asia-southeast1.firebasedatabase.app")

    fun loadCategory(): Flow<List<CategoryModel>> = callbackFlow {
        val ref = firebaseDatabase.getReference("Category")
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val list = snapshot.children.mapNotNull { it.getValue(CategoryModel::class.java) }
                trySend(list)
            }

            override fun onCancelled(error: DatabaseError) {
                Log.e("MainRepository", "loadCategory cancelled: ${error.message}")
                trySend(emptyList())
            }
        }
        ref.addValueEventListener(listener)
        awaitClose { ref.removeEventListener(listener) }
    }

    fun loadBestFood(): Flow<List<FoodModel>> = callbackFlow {
        val ref = firebaseDatabase.getReference("Foods")
        val query: Query = ref.orderByChild("BestFood").equalTo(true)
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val list = snapshot.children.mapNotNull { it.getValue(FoodModel::class.java) }
                trySend(list)
            }

            override fun onCancelled(error: DatabaseError) {
                Log.e("MainRepository", "loadBestFood cancelled: ${error.message}")
                trySend(emptyList())
            }
        }
        query.addListenerForSingleValueEvent(listener)
        awaitClose { query.removeEventListener(listener) }
    }

    fun loadFiltered(id: String): Flow<List<FoodModel>> = callbackFlow {
        val ref = firebaseDatabase.getReference("Foods")
        val query: Query = ref.orderByChild("CategoryId").equalTo(id)
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val list = snapshot.children.mapNotNull { it.getValue(FoodModel::class.java) }
                trySend(list)
            }

            override fun onCancelled(error: DatabaseError) {
                Log.e("MainRepository", "loadFiltered cancelled: ${error.message}")
                trySend(emptyList())
            }
        }
        query.addListenerForSingleValueEvent(listener)
        awaitClose { query.removeEventListener(listener) }
    }
}