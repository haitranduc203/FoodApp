package com.example.foodapp.viewModel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.foodapp.domain.CategoryModel
import com.example.foodapp.domain.FoodModel
import com.example.foodapp.repository.MainRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class MainViewModel : ViewModel() {
    private val repository = MainRepository()

    val categories: StateFlow<List<CategoryModel>?> = repository.loadCategory()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val bestFood: StateFlow<List<FoodModel>?> = repository.loadBestFood()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _filteredFoods = MutableStateFlow<List<FoodModel>?>(null)
    val filteredFoods: StateFlow<List<FoodModel>?> = _filteredFoods.asStateFlow()

    private var filterJob: Job? = null

    fun loadFiltered(id: String) {
        filterJob?.cancel()
        _filteredFoods.value = null
        filterJob = viewModelScope.launch {
            repository.loadFiltered(id).collect { items ->
                _filteredFoods.value = items
            }
        }
    }

    private val _selectedFood = MutableStateFlow<FoodModel?>(null)
    val selectedFood: StateFlow<FoodModel?> = _selectedFood.asStateFlow()

    fun selectedFood(foodModel: FoodModel?) {
        _selectedFood.value = foodModel
    }
}