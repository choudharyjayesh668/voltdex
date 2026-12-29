package com.jayesh.voltdex.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.jayesh.voltdex.data.local.VoltDexAppContainer
import com.jayesh.voltdex.data.sync.SyncUiState
import com.jayesh.voltdex.domain.model.CatalogueInfo
import com.jayesh.voltdex.domain.model.ThemeMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SettingsUiState(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val catalogueInfo: CatalogueInfo? = null,
    val syncState: SyncUiState = SyncUiState(),
    val recentSearchCount: Int = 0,
    val isLoading: Boolean = true,
    val errorMessage: String? = null
)

class SettingsViewModel(application: Application) : AndroidViewModel(application) {
    private val container = VoltDexAppContainer.getInstance(application)
    private val productRepository = container.productRepository
    private val userPreferencesRepository = container.userPreferencesRepository
    private val deviceThemeRepository = container.deviceThemeRepository
    private val syncEngine = container.catalogueSyncEngine
    private val syncScheduler = container.catalogueSyncScheduler

    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    init {
        observePreferences()
        observeSyncState()
        observeCatalogueChanges()
        loadCatalogueInfo()
    }

    private fun observePreferences() {
        viewModelScope.launch {
            deviceThemeRepository.themeMode.collectLatest { mode ->
                _uiState.update { it.copy(themeMode = mode) }
            }
        }
        viewModelScope.launch {
            userPreferencesRepository.recentSearches.collectLatest { recent ->
                _uiState.update { it.copy(recentSearchCount = recent.size) }
            }
        }
    }

    private fun observeSyncState() {
        viewModelScope.launch {
            syncEngine.syncState.collectLatest { sync ->
                _uiState.update { it.copy(syncState = sync) }
            }
        }
    }

    private fun observeCatalogueChanges() {
        viewModelScope.launch {
            productRepository.catalogueRevision.drop(1).collectLatest {
                refreshCatalogueInfo()
            }
        }
    }

    fun loadCatalogueInfo() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                productRepository.ensureSeeded()
                syncEngine.hydrateStateFromDb()
                refreshCatalogueInfo()
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = e.message ?: "Unable to load catalogue info."
                    )
                }
            }
        }
    }

    private suspend fun refreshCatalogueInfo() {
        val info = productRepository.getCatalogueInfo()
        _uiState.update {
            it.copy(
                catalogueInfo = info,
                isLoading = false,
                errorMessage = null
            )
        }
    }

    fun checkForUpdates() {
        syncScheduler.triggerManualCheck()
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch {
            deviceThemeRepository.setThemeMode(mode)
        }
    }

    fun clearSearchHistory() {
        viewModelScope.launch {
            userPreferencesRepository.clearRecentSearches()
        }
    }
}
