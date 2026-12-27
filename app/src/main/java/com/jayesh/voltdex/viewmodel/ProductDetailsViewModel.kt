package com.jayesh.voltdex.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.jayesh.voltdex.data.local.VoltDexAppContainer
import com.jayesh.voltdex.domain.model.ProductDetail
import com.jayesh.voltdex.utils.ProductShareFormatter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ProductDetailsUiState(
    val isLoading: Boolean = true,
    val detail: ProductDetail? = null,
    val isFavourite: Boolean = false,
    val errorMessage: String? = null
)

class ProductDetailsViewModel(application: Application) : AndroidViewModel(application) {
    private val container = VoltDexAppContainer.getInstance(application)
    private val productRepository = container.productRepository
    private val userPreferencesRepository = container.userPreferencesRepository

    private val _uiState = MutableStateFlow(ProductDetailsUiState())
    val uiState: StateFlow<ProductDetailsUiState> = _uiState.asStateFlow()

    private var loadedProductId: Long? = null

    fun loadProduct(productId: Long) {
        if (loadedProductId == productId && _uiState.value.detail != null) return
        loadedProductId = productId

        viewModelScope.launch {
            userPreferencesRepository.favouriteProductIds.collectLatest { ids ->
                _uiState.update { it.copy(isFavourite = ids.contains(productId)) }
            }
        }

        fetchProduct(productId)
    }

    fun retry() {
        loadedProductId?.let { fetchProduct(it) }
    }

    private fun fetchProduct(productId: Long) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                productRepository.ensureSeeded()
                val detail = productRepository.getProductDetail(productId)
                if (detail == null) {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            detail = null,
                            errorMessage = "Product not found in catalogue."
                        )
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            detail = detail,
                            errorMessage = null
                        )
                    }
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = e.message ?: "Unable to load product details."
                    )
                }
            }
        }
    }

    fun toggleFavourite() {
        val id = loadedProductId ?: return
        viewModelScope.launch {
            userPreferencesRepository.toggleFavourite(id)
        }
    }

    fun buildShareText(): String? {
        val detail = _uiState.value.detail ?: return null
        return ProductShareFormatter.format(detail)
    }
}
