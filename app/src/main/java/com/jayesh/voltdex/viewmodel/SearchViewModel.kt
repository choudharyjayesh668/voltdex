package com.jayesh.voltdex.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.jayesh.voltdex.data.local.VoltDexAppContainer
import com.jayesh.voltdex.data.repository.ProductRepository
import com.jayesh.voltdex.domain.model.Company
import com.jayesh.voltdex.domain.model.PriceRangePreset
import com.jayesh.voltdex.domain.model.Product
import com.jayesh.voltdex.domain.model.SearchFilter
import com.jayesh.voltdex.domain.model.SortOption
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SearchUiState(
    val query: String = "",
    val filter: SearchFilter = SearchFilter(),
    val products: List<Product> = emptyList(),
    val totalCount: Int = 0,
    val hasMore: Boolean = false,
    val isLoading: Boolean = true,
    val isLoadingMore: Boolean = false,
    val availableCompanies: List<Company> = emptyList(),
    val availableCategories: List<String> = emptyList(),
    val availableColours: List<String> = emptyList(),
    val recentSearches: List<String> = emptyList(),
    val favouriteIds: Set<Long> = emptySet(),
    val errorMessage: String? = null
)

@OptIn(FlowPreview::class)
class SearchViewModel(application: Application) : AndroidViewModel(application) {

    private val container = VoltDexAppContainer.getInstance(application)
    private val productRepository = container.productRepository
    private val userPreferencesRepository = container.userPreferencesRepository

    private val searchTrigger = MutableStateFlow(SearchRequest(query = "", filter = SearchFilter()))
    private var activeSearchJob: Job? = null
    private var loadMoreJob: Job? = null
    private var initialized = false

    private val _uiState = MutableStateFlow(SearchUiState())
    val uiState: StateFlow<SearchUiState> = _uiState.asStateFlow()

    init {
        observePreferences()
        observeSearchTriggers()
        observeCatalogueChanges()
    }

    private fun observeCatalogueChanges() {
        viewModelScope.launch {
            productRepository.catalogueRevision.drop(1).collectLatest {
                if (!initialized) return@collectLatest
                val companies = productRepository.getCompanies()
                val categories = productRepository.getCategories().map { it.name }
                val colours = productRepository.getColours()
                val currentFilter = _uiState.value.filter
                val validCompany = currentFilter.companyId?.let { cid -> companies.firstOrNull { it.id == cid } }
                val refreshedFilter = currentFilter.copy(
                    companyId = validCompany?.id,
                    companyName = validCompany?.name
                )
                _uiState.update {
                    it.copy(
                        filter = refreshedFilter,
                        availableCompanies = companies,
                        availableCategories = categories,
                        availableColours = colours
                    )
                }
                executeFirstPage(_uiState.value.query, refreshedFilter)
            }
        }
    }

    fun initialize(
        initialQuery: String = "",
        initialCompanyId: Long? = null,
        initialCategory: String? = null
    ) {
        if (initialized) return
        initialized = true

        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                productRepository.ensureSeeded()
                val companies = productRepository.getCompanies()
                val categories = productRepository.getCategories().map { it.name }
                val colours = productRepository.getColours()
                val matchedCompany = initialCompanyId?.let { id -> companies.firstOrNull { it.id == id } }

                val initialFilter = SearchFilter(
                    companyId = matchedCompany?.id,
                    companyName = matchedCompany?.name,
                    category = initialCategory?.takeIf { it.isNotBlank() }
                )

                _uiState.update {
                    it.copy(
                        query = initialQuery,
                        filter = initialFilter,
                        availableCompanies = companies,
                        availableCategories = categories,
                        availableColours = colours
                    )
                }

                if (initialQuery.trim().length >= 2) {
                    userPreferencesRepository.addRecentSearch(initialQuery)
                }

                executeFirstPage(initialQuery, initialFilter)
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = e.message ?: "Unable to initialize search"
                    )
                }
            }
        }
    }

    private fun observePreferences() {
        viewModelScope.launch {
            userPreferencesRepository.favouriteProductIds.collectLatest { ids ->
                _uiState.update { it.copy(favouriteIds = ids) }
            }
        }
        viewModelScope.launch {
            userPreferencesRepository.recentSearches.collectLatest { recent ->
                _uiState.update { it.copy(recentSearches = recent) }
            }
        }
    }

    private fun observeSearchTriggers() {
        viewModelScope.launch {
            searchTrigger
                .debounce(150L)
                .distinctUntilChanged()
                .collectLatest { request ->
                    if (!initialized) return@collectLatest
                    executeFirstPage(request.query, request.filter)
                }
        }
    }

    fun onQueryChange(newQuery: String) {
        _uiState.update { it.copy(query = newQuery) }
        searchTrigger.value = SearchRequest(query = newQuery, filter = _uiState.value.filter)
    }

    fun onClearQuery() {
        onQueryChange("")
    }

    fun onSearchSubmitted() {
        val current = _uiState.value
        val trimmed = current.query.trim()
        if (trimmed.length >= 2) {
            viewModelScope.launch {
                userPreferencesRepository.addRecentSearch(trimmed)
            }
        }
        executeFirstPage(current.query, current.filter)
    }

    fun onProductOpened() {
        val trimmed = _uiState.value.query.trim()
        if (trimmed.length >= 2) {
            viewModelScope.launch {
                userPreferencesRepository.addRecentSearch(trimmed)
            }
        }
    }

    fun onRecentSearchSelected(recentQuery: String) {
        _uiState.update { it.copy(query = recentQuery) }
        viewModelScope.launch {
            userPreferencesRepository.addRecentSearch(recentQuery)
        }
        executeFirstPage(recentQuery, _uiState.value.filter)
    }

    fun onBrandFilterSelected(company: Company?) {
        val updated = _uiState.value.filter.copy(
            companyId = company?.id,
            companyName = company?.name
        )
        applyFilter(updated)
    }

    fun onCategoryFilterSelected(category: String?) {
        val updated = _uiState.value.filter.copy(category = category)
        applyFilter(updated)
    }

    fun onColourFilterSelected(colour: String?) {
        val updated = _uiState.value.filter.copy(colour = colour)
        applyFilter(updated)
    }

    fun onPriceFilterSelected(
        preset: PriceRangePreset?,
        minPriceRupees: Long?,
        maxPriceRupees: Long?
    ) {
        val updated = if (preset != null) {
            _uiState.value.filter.copy(
                pricePreset = preset,
                minPricePaise = null,
                maxPricePaise = null
            )
        } else {
            val minP = minPriceRupees?.coerceAtLeast(0L)?.times(100L)
            val maxP = maxPriceRupees?.coerceAtLeast(0L)?.times(100L)
            val normalizedMin = if (minP != null && maxP != null && minP > maxP) maxP else minP
            val normalizedMax = if (minP != null && maxP != null && minP > maxP) minP else maxP
            _uiState.value.filter.copy(
                pricePreset = null,
                minPricePaise = normalizedMin,
                maxPricePaise = normalizedMax
            )
        }
        applyFilter(updated)
    }

    fun onSortSelected(sortOption: SortOption) {
        val updated = _uiState.value.filter.copy(sortOption = sortOption)
        applyFilter(updated)
    }

    fun clearAllFilters() {
        applyFilter(SearchFilter())
    }

    private fun applyFilter(updatedFilter: SearchFilter) {
        _uiState.update { it.copy(filter = updatedFilter) }
        executeFirstPage(_uiState.value.query, updatedFilter)
    }

    fun retry() {
        executeFirstPage(_uiState.value.query, _uiState.value.filter)
    }

    private fun executeFirstPage(query: String, filter: SearchFilter) {
        activeSearchJob?.cancel()
        loadMoreJob?.cancel()
        activeSearchJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, isLoadingMore = false, errorMessage = null) }
            try {
                val result = productRepository.searchPaged(
                    rawQuery = query,
                    filter = filter,
                    limit = ProductRepository.PAGE_SIZE,
                    offset = 0
                )
                _uiState.update {
                    it.copy(
                        products = result.products,
                        totalCount = result.totalCount,
                        hasMore = result.hasMore,
                        isLoading = false,
                        errorMessage = null
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = e.message ?: "Search failed. Please try again."
                    )
                }
            }
        }
    }

    fun loadNextPage() {
        val current = _uiState.value
        if (current.isLoading || current.isLoadingMore || !current.hasMore) return

        loadMoreJob?.cancel()
        loadMoreJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoadingMore = true) }
            try {
                val nextOffset = current.products.size
                val result = productRepository.searchPaged(
                    rawQuery = current.query,
                    filter = current.filter,
                    limit = ProductRepository.PAGE_SIZE,
                    offset = nextOffset
                )
                _uiState.update { state ->
                    val merged = (state.products + result.products).distinctBy { it.id }
                    state.copy(
                        products = merged,
                        totalCount = result.totalCount,
                        hasMore = result.hasMore,
                        isLoadingMore = false
                    )
                }
            } catch (_: Exception) {
                _uiState.update { it.copy(isLoadingMore = false) }
            }
        }
    }

    fun toggleFavourite(productId: Long) {
        val remoteUuid = _uiState.value.products.firstOrNull { it.id == productId }?.remoteId
        viewModelScope.launch {
            userPreferencesRepository.toggleFavourite(productId, remoteUuid)
        }
    }

    private data class SearchRequest(
        val query: String,
        val filter: SearchFilter
    )
}
