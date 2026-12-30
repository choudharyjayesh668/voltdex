package com.jayesh.voltdex.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.jayesh.voltdex.data.local.CompanyLogoEntry
import com.jayesh.voltdex.data.local.VoltDexAppContainer
import com.jayesh.voltdex.data.sync.SyncUiState
import com.jayesh.voltdex.domain.model.CategorySummary
import com.jayesh.voltdex.domain.model.Company
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class HomeUiState(
    val isLoading: Boolean = true,
    val companies: List<Company> = emptyList(),
    val companyLogos: Map<String, CompanyLogoEntry> = emptyMap(),
    val categories: List<CategorySummary> = emptyList(),
    val recentSearches: List<String> = emptyList(),
    val syncState: SyncUiState = SyncUiState(),
    val isRealCatalogue: Boolean = false,
    val hasLocalProducts: Boolean = false,
    val hasDemoPrices: Boolean = false,
    val errorMessage: String? = null
)

class HomeViewModel(application: Application) : AndroidViewModel(application) {
    private val container = VoltDexAppContainer.getInstance(application)
    private val productRepository = container.productRepository
    private val userPreferencesRepository = container.userPreferencesRepository
    private val companyLogoStore = container.companyLogoStore
    private val syncEngine = container.catalogueSyncEngine
    private val syncScheduler = container.catalogueSyncScheduler

    private val _uiState = MutableStateFlow(HomeUiState())
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    init {
        observeRecentSearches()
        observeCompanyLogos()
        observeSyncState()
        observeCatalogueChanges()
        loadHomeData()
    }

    private fun observeCompanyLogos() {
        viewModelScope.launch {
            companyLogoStore.logos.collectLatest { logos ->
                _uiState.update { it.copy(companyLogos = logos) }
            }
        }
    }

    private fun observeRecentSearches() {
        viewModelScope.launch {
            userPreferencesRepository.recentSearches.collectLatest { recent ->
                _uiState.update { it.copy(recentSearches = recent) }
            }
        }
    }

    private fun observeSyncState() {
        viewModelScope.launch {
            syncEngine.syncState.collectLatest { sync ->
                _uiState.update { it.copy(syncState = sync, isRealCatalogue = sync.isRealCatalogue) }
            }
        }
    }

    private fun observeCatalogueChanges() {
        viewModelScope.launch {
            productRepository.catalogueRevision.drop(1).collectLatest {
                refreshFromLocalDb()
            }
        }
    }

    fun loadHomeData() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                productRepository.ensureSeeded()
                refreshFromLocalDb()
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

    private suspend fun refreshFromLocalDb() {
        val companies = productRepository.getCompanies()
        val categories = productRepository.getCategories()
        val info = productRepository.getCatalogueInfo()
        val sample = productRepository.search("", limit = 1).products
        val hasLocalProducts = sample.isNotEmpty()
        val hasDemoPrices = hasLocalProducts && sample.any { it.priceType.contains("DEMO", ignoreCase = true) }
        _uiState.update {
            it.copy(
                isLoading = false,
                companies = companies,
                categories = categories,
                isRealCatalogue = info.isRealCatalogue,
                hasLocalProducts = hasLocalProducts,
                hasDemoPrices = hasDemoPrices,
                errorMessage = null
            )
        }
    }

    fun retrySync() {
        syncScheduler.triggerManualCheck()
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
