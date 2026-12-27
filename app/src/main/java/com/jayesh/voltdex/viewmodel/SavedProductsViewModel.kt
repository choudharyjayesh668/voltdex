package com.jayesh.voltdex.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.jayesh.voltdex.data.local.VoltDexAppContainer
import com.jayesh.voltdex.domain.model.Product
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SavedProductsUiState(
    val query: String = "",
    val products: List<Product> = emptyList(),
    val totalSavedCount: Int = 0,
    val isLoading: Boolean = true,
    val errorMessage: String? = null
)

@OptIn(FlowPreview::class)
class SavedProductsViewModel(application: Application) : AndroidViewModel(application) {
    private val container = VoltDexAppContainer.getInstance(application)
    private val productRepository = container.productRepository
    private val userPreferencesRepository = container.userPreferencesRepository

    private val queryFlow = MutableStateFlow("")

    private val _uiState = MutableStateFlow(SavedProductsUiState())
    val uiState: StateFlow<SavedProductsUiState> = _uiState.asStateFlow()

    init {
        observeSavedProducts()
    }

    private fun observeSavedProducts() {
        viewModelScope.launch {
            combine(
                userPreferencesRepository.favouriteProductIds,
                queryFlow.debounce(120L)
            ) { ids, query -> ids to query }
                .collectLatest { (ids, query) ->
                    _uiState.update { it.copy(totalSavedCount = ids.size, errorMessage = null) }
                    if (ids.isEmpty()) {
                        _uiState.update {
                            it.copy(
                                products = emptyList(),
                                totalSavedCount = 0,
                                isLoading = false
                            )
                        }
                        return@collectLatest
                    }
                    try {
                        productRepository.ensureSeeded()
                        val items = productRepository.getSavedProducts(ids, query)
                        _uiState.update {
                            it.copy(
                                products = items,
                                totalSavedCount = ids.size,
                                isLoading = false,
                                errorMessage = null
                            )
                        }
                    } catch (e: Exception) {
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                errorMessage = e.message ?: "Unable to load saved products."
                            )
                        }
                    }
                }
        }
    }

    fun onQueryChange(newQuery: String) {
        _uiState.update { it.copy(query = newQuery) }
        queryFlow.value = newQuery
    }

    fun removeFavourite(productId: Long) {
        viewModelScope.launch {
            userPreferencesRepository.removeFavourite(productId)
        }
    }
}
