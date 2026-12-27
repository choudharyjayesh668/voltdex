package com.jayesh.voltdex.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.jayesh.voltdex.data.local.VoltDexAppContainer
import com.jayesh.voltdex.domain.model.CategorySummary
import com.jayesh.voltdex.domain.model.Company
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class HomeUiState(
    val isLoading: Boolean = true,
    val companies: List<Company> = emptyList(),
    val categories: List<CategorySummary> = emptyList(),
    val recentSearches: List<String> = emptyList(),
    val errorMessage: String? = null
)

class HomeViewModel(application: Application) : AndroidViewModel(application) {
    private val container = VoltDexAppContainer.getInstance(application)
    private val productRepository = container.productRepository
    private val userPreferencesRepository = container.userPreferencesRepository

    private val _uiState = MutableStateFlow(HomeUiState())
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    init {
        observeRecentSearches()
        loadHomeData()
    }

    private fun observeRecentSearches() {
        viewModelScope.launch {
            userPreferencesRepository.recentSearches.collectLatest { recent ->
                _uiState.update { it.copy(recentSearches = recent) }
            }
        }
    }

    fun loadHomeData() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                productRepository.ensureSeeded()
                val companies = productRepository.getCompanies()
                val categories = productRepository.getCategories()
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        companies = companies,
                        categories = categories,
                        errorMessage = null
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = e.message ?: "Unable to load catalogue data"
                    )
                }
            }
        }
    }

    fun removeRecentSearch(query: String) {
        viewModelScope.launch {
            userPreferencesRepository.removeRecentSearch(query)
        }
    }

    fun clearRecentSearches() {
        viewModelScope.launch {
            userPreferencesRepository.clearRecentSearches()
        }
    }
}
