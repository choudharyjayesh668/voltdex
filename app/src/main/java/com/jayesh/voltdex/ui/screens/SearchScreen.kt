package com.jayesh.voltdex.ui.screens

import android.content.res.Configuration
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SearchOff
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.jayesh.voltdex.domain.model.Company
import com.jayesh.voltdex.domain.model.PriceRangePreset
import com.jayesh.voltdex.domain.model.Product
import com.jayesh.voltdex.domain.model.SearchFilter
import com.jayesh.voltdex.domain.model.SortOption
import com.jayesh.voltdex.ui.components.EmptyStateView
import com.jayesh.voltdex.ui.components.ErrorStateView
import com.jayesh.voltdex.ui.components.LoadingStateView
import com.jayesh.voltdex.ui.components.PriceFilterSheet
import com.jayesh.voltdex.ui.components.ProductCard
import com.jayesh.voltdex.ui.components.RecentSearchesSheet
import com.jayesh.voltdex.ui.components.SelectionFilterSheet
import com.jayesh.voltdex.ui.components.SortFilterSheet
import com.jayesh.voltdex.ui.components.categoryDisplayLabel
import com.jayesh.voltdex.ui.theme.VoltDexDimens
import com.jayesh.voltdex.ui.theme.VoltDexTheme
import com.jayesh.voltdex.ui.theme.VoltDexThemeTokens
import com.jayesh.voltdex.viewmodel.SearchUiState

private enum class ActiveFilterSheet {
    HUB, BRAND, CATEGORY, COLOUR, PRICE, SORT
}

private val searchFeaturedCompanies = listOf("Anchor", "Legrand", "Havells", "Finolex", "Polycab", "Wipro")

@Composable
fun SearchScreen(
    uiState: SearchUiState,
    autoFocusKeyboard: Boolean,
    onBack: () -> Unit,
    onQueryChange: (String) -> Unit,
    onClearQuery: () -> Unit,
    onSearchSubmitted: () -> Unit,
    onBrandSelected: (Company?) -> Unit,
    onCategorySelected: (String?) -> Unit,
    onColourSelected: (String?) -> Unit,
    onPriceSelected: (PriceRangePreset?, Long?, Long?) -> Unit,
    onSortSelected: (SortOption) -> Unit,
    onClearAllFilters: () -> Unit,
    onLoadNextPage: () -> Unit,
    onProductClick: (Long) -> Unit,
    onToggleFavourite: (Long) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    onRecentSearchSelected: (String) -> Unit = {},
    onRemoveRecentSearch: (String) -> Unit = {},
    onClearRecentSearches: () -> Unit = {},
    bottomContentPadding: Dp = VoltDexDimens.FloatingNavBottomClearance
) {
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    var hasAutoFocused by rememberSaveable { mutableStateOf(false) }
    var activeSheet by remember { mutableStateOf<ActiveFilterSheet?>(null) }
    var showRecentSheet by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val extendedColors = VoltDexThemeTokens.colors

    LaunchedEffect(autoFocusKeyboard) {
        if (autoFocusKeyboard && !hasAutoFocused) {
            hasAutoFocused = true
            focusRequester.requestFocus()
            keyboardController?.show()
        }
    }

    val shouldLoadMore by remember(uiState.products.size, uiState.hasMore, uiState.isLoadingMore) {
        derivedStateOf {
            val totalItems = listState.layoutInfo.totalItemsCount
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            uiState.hasMore && !uiState.isLoadingMore && totalItems > 0 && lastVisible >= totalItems - 6
        }
    }

    LaunchedEffect(shouldLoadMore) {
        if (shouldLoadMore) {
            onLoadNextPage()
        }
    }

    val secondaryFilterCount = remember(uiState.filter) {
        var count = 0
        if (uiState.filter.category != null) count++
        if (uiState.filter.colour != null) count++
        if (uiState.filter.hasPriceFilter) count++
        if (uiState.filter.sortOption != SortOption.DEFAULT) count++
        count
    }

    val orderedCompanies = remember(uiState.availableCompanies) {
        val preferred = searchFeaturedCompanies.mapNotNull { name ->
            uiState.availableCompanies.find { it.name.equals(name, ignoreCase = true) }
        }
        (preferred + uiState.availableCompanies).distinctBy { it.id }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // Header: Circular outlined back button + bold Search heading
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = VoltDexDimens.ScreenHorizontalPadding,
                    end = VoltDexDimens.ScreenHorizontalPadding,
                    top = 12.dp,
                    bottom = 10.dp
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    onClick = {
                        keyboardController?.hide()
                        onBack()
                    },
                    modifier = Modifier.size(42.dp),
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(VoltDexDimens.BorderWidth, extendedColors.border)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = "Navigate back",
                            tint = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Text(
                    text = "Search",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground
                )
            }

            if (uiState.recentSearches.isNotEmpty()) {
                IconButton(
                    onClick = { showRecentSheet = true },
                    modifier = Modifier.size(42.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.History,
                        contentDescription = "Recent searches",
                        tint = extendedColors.secondaryText,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }

        // Large rounded search input pill
        SearchInputField(
            query = uiState.query,
            focusRequester = focusRequester,
            onQueryChange = onQueryChange,
            onClearQuery = onClearQuery,
            onSubmit = {
                keyboardController?.hide()
                onSearchSubmitted()
            },
            modifier = Modifier.padding(horizontal = VoltDexDimens.ScreenHorizontalPadding)
        )

        Spacer(modifier = Modifier.height(12.dp))

        // Horizontally scrollable company filter chips
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = VoltDexDimens.ScreenHorizontalPadding),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            item(key = "company_all") {
                CompanyFilterPill(
                    label = "All",
                    selected = uiState.filter.companyId == null,
                    onClick = { onBrandSelected(null) }
                )
            }
            items(
                items = orderedCompanies,
                key = { "company_${it.id}" }
            ) { company ->
                CompanyFilterPill(
                    label = company.name,
                    selected = uiState.filter.companyId == company.id,
                    onClick = {
                        onBrandSelected(
                            if (uiState.filter.companyId == company.id) null else company
                        )
                    }
                )
            }
        }

        // Result count on left, rounded Filters button on right
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = VoltDexDimens.ScreenHorizontalPadding,
                    end = VoltDexDimens.ScreenHorizontalPadding,
                    top = 12.dp,
                    bottom = 10.dp
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            val countText = when {
                uiState.isLoading -> "Searching..."
                uiState.totalCount == 0 -> "0 results"
                uiState.products.size < uiState.totalCount ->
                    "Showing ${uiState.products.size} of ${uiState.totalCount} results"
                uiState.totalCount == 1 -> "1 result"
                else -> "${uiState.totalCount} results"
            }
            Text(
                text = countText,
                style = MaterialTheme.typography.bodyMedium,
                color = extendedColors.secondaryText
            )

            Surface(
                onClick = { activeSheet = ActiveFilterSheet.HUB },
                shape = RoundedCornerShape(50),
                color = if (secondaryFilterCount > 0) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surface
                },
                border = BorderStroke(
                    VoltDexDimens.BorderWidth,
                    if (secondaryFilterCount > 0) {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
                    } else {
                        extendedColors.border
                    }
                )
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Tune,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = if (secondaryFilterCount > 0) "Filters ($secondaryFilterCount)" else "Filters",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                }
            }
        }

        // Inline recent searches when query is blank so search history is immediately reachable
        if (uiState.query.isBlank() && uiState.recentSearches.isNotEmpty() && !uiState.isLoading) {
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                contentPadding = PaddingValues(horizontal = VoltDexDimens.ScreenHorizontalPadding),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(
                    items = uiState.recentSearches.take(6),
                    key = { "recent_$it" }
                ) { recent ->
                    Surface(
                        onClick = {
                            keyboardController?.hide()
                            onRecentSearchSelected(recent)
                        },
                        shape = RoundedCornerShape(50),
                        color = extendedColors.searchFieldFill,
                        border = BorderStroke(VoltDexDimens.BorderWidth, extendedColors.border)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.History,
                                contentDescription = null,
                                tint = extendedColors.secondaryText,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = recent,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        when {
            uiState.isLoading -> {
                LoadingStateView(
                    message = "Searching catalogue...",
                    modifier = Modifier.weight(1f)
                )
            }

            uiState.errorMessage != null -> {
                ErrorStateView(
                    message = uiState.errorMessage,
                    onRetry = onRetry,
                    modifier = Modifier.weight(1f)
                )
            }

            uiState.products.isEmpty() -> {
                EmptyStateView(
                    icon = Icons.Outlined.SearchOff,
                    title = "No matching products",
                    description = if (uiState.filter.hasActiveFilters) {
                        "Try adjusting your search keywords or clearing active filters."
                    } else {
                        "Try searching by product name, code, rating (e.g. 6A switch), or brand."
                    },
                    actionLabel = if (uiState.filter.hasActiveFilters) "Clear filters" else null,
                    onAction = if (uiState.filter.hasActiveFilters) onClearAllFilters else null,
                    modifier = Modifier.weight(1f)
                )
            }

            else -> {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = VoltDexDimens.ScreenHorizontalPadding,
                        end = VoltDexDimens.ScreenHorizontalPadding,
                        top = 2.dp,
                        bottom = bottomContentPadding
                    ),
                    verticalArrangement = Arrangement.spacedBy(VoltDexDimens.CardGap)
                ) {
                    items(
                        items = uiState.products,
                        key = { it.id }
                    ) { product ->
                        ProductCard(
                            product = product,
                            isFavourite = uiState.favouriteIds.contains(product.id),
                            onClick = {
                                keyboardController?.hide()
                                onProductClick(product.id)
                            },
                            onToggleFavourite = { onToggleFavourite(product.id) }
                        )
                    }

                    if (uiState.isLoadingMore) {
                        item(key = "loading_more") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 16.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(24.dp),
                                    strokeWidth = 2.5.dp
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    when (activeSheet) {
        ActiveFilterSheet.HUB -> {
            FiltersHubSheet(
                filter = uiState.filter,
                onSelectBrand = { activeSheet = ActiveFilterSheet.BRAND },
                onSelectCategory = { activeSheet = ActiveFilterSheet.CATEGORY },
                onSelectColour = { activeSheet = ActiveFilterSheet.COLOUR },
                onSelectPrice = { activeSheet = ActiveFilterSheet.PRICE },
                onSelectSort = { activeSheet = ActiveFilterSheet.SORT },
                onClearAll = {
                    onClearAllFilters()
                    activeSheet = null
                },
                onDismiss = { activeSheet = null }
            )
        }

        ActiveFilterSheet.BRAND -> {
            SelectionFilterSheet(
                title = "Select Company",
                options = uiState.availableCompanies,
                selectedOption = uiState.availableCompanies.firstOrNull { it.id == uiState.filter.companyId },
                optionLabel = { it.name },
                allOptionLabel = "All companies",
                onSelect = onBrandSelected,
                onDismiss = { activeSheet = null }
            )
        }

        ActiveFilterSheet.CATEGORY -> {
            SelectionFilterSheet(
                title = "Select Category",
                options = uiState.availableCategories,
                selectedOption = uiState.filter.category,
                optionLabel = { categoryDisplayLabel(it) },
                allOptionLabel = "All categories",
                onSelect = onCategorySelected,
                onDismiss = { activeSheet = null }
            )
        }

        ActiveFilterSheet.COLOUR -> {
            SelectionFilterSheet(
                title = "Select Colour",
                options = uiState.availableColours,
                selectedOption = uiState.filter.colour,
                optionLabel = { it },
                allOptionLabel = "All colours",
                onSelect = onColourSelected,
                onDismiss = { activeSheet = null }
            )
        }

        ActiveFilterSheet.PRICE -> {
            PriceFilterSheet(
                currentFilter = uiState.filter,
                onApply = onPriceSelected,
                onDismiss = { activeSheet = null }
            )
        }

        ActiveFilterSheet.SORT -> {
            SortFilterSheet(
                selectedSort = uiState.filter.sortOption,
                onSelect = onSortSelected,
                onDismiss = { activeSheet = null }
            )
        }

        null -> Unit
    }

    if (showRecentSheet) {
        RecentSearchesSheet(
            recentSearches = uiState.recentSearches,
            onSelect = { query ->
                keyboardController?.hide()
                onRecentSearchSelected(query)
            },
            onRemove = onRemoveRecentSearch,
            onClearAll = onClearRecentSearches,
            onDismiss = { showRecentSheet = false }
        )
    }
}

@Composable
private fun SearchInputField(
    query: String,
    focusRequester: FocusRequester,
    onQueryChange: (String) -> Unit,
    onClearQuery: () -> Unit,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier
) {
    var isFocused by remember { mutableStateOf(false) }
    val extendedColors = VoltDexThemeTokens.colors
    val borderColor = if (isFocused) MaterialTheme.colorScheme.primary else extendedColors.border
    val borderWidth = if (isFocused) 1.5.dp else VoltDexDimens.BorderWidth

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .height(VoltDexDimens.SearchBarHeight),
        shape = RoundedCornerShape(VoltDexDimens.SearchBarRadius),
        color = extendedColors.searchFieldFill,
        border = BorderStroke(borderWidth, borderColor)
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Outlined.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(22.dp)
            )

            Box(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                if (query.isEmpty()) {
                    Text(
                        text = "Search by name or code",
                        style = MaterialTheme.typography.bodyLarge.copy(fontStyle = FontStyle.Italic),
                        color = extendedColors.secondaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.Medium
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                        .onFocusChanged { isFocused = it.isFocused }
                )
            }

            if (query.isNotEmpty()) {
                IconButton(
                    onClick = onClearQuery,
                    modifier = Modifier.size(VoltDexDimens.MinTouchTarget)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Clear search text",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun CompanyFilterPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val extendedColors = VoltDexThemeTokens.colors
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = if (selected) {
            MaterialTheme.colorScheme.primary
        } else {
            extendedColors.searchFieldFill
        },
        border = if (selected) {
            null
        } else {
            BorderStroke(VoltDexDimens.BorderWidth, extendedColors.border)
        }
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) {
                MaterialTheme.colorScheme.onPrimary
            } else {
                MaterialTheme.colorScheme.onSurface
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FiltersHubSheet(
    filter: SearchFilter,
    onSelectBrand: () -> Unit,
    onSelectCategory: () -> Unit,
    onSelectColour: () -> Unit,
    onSelectPrice: () -> Unit,
    onSelectSort: () -> Unit,
    onClearAll: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val priceLabel = when {
        filter.pricePreset != null -> filter.pricePreset.label
        filter.minPricePaise != null && filter.maxPricePaise != null ->
            "₹${filter.minPricePaise / 100} – ₹${filter.maxPricePaise / 100}"
        filter.minPricePaise != null -> "From ₹${filter.minPricePaise / 100}"
        filter.maxPricePaise != null -> "Up to ₹${filter.maxPricePaise / 100}"
        else -> "Any price"
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 20.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = VoltDexDimens.ScreenHorizontalPadding, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Filters",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (filter.hasActiveFilters) {
                    TextButton(onClick = onClearAll) {
                        Text("Clear all")
                    }
                }
            }

            HorizontalDivider(color = VoltDexThemeTokens.colors.border)

            FilterHubRow(
                label = "Brand",
                value = filter.companyName ?: "All companies",
                active = filter.companyId != null,
                onClick = onSelectBrand
            )
            HorizontalDivider(
                color = VoltDexThemeTokens.colors.border,
                modifier = Modifier.padding(horizontal = VoltDexDimens.ScreenHorizontalPadding)
            )
            FilterHubRow(
                label = "Category",
                value = filter.category?.let { categoryDisplayLabel(it) } ?: "All categories",
                active = filter.category != null,
                onClick = onSelectCategory
            )
            HorizontalDivider(
                color = VoltDexThemeTokens.colors.border,
                modifier = Modifier.padding(horizontal = VoltDexDimens.ScreenHorizontalPadding)
            )
            FilterHubRow(
                label = "Colour",
                value = filter.colour ?: "All colours",
                active = filter.colour != null,
                onClick = onSelectColour
            )
            HorizontalDivider(
                color = VoltDexThemeTokens.colors.border,
                modifier = Modifier.padding(horizontal = VoltDexDimens.ScreenHorizontalPadding)
            )
            FilterHubRow(
                label = "Price",
                value = priceLabel,
                active = filter.hasPriceFilter,
                onClick = onSelectPrice
            )
            HorizontalDivider(
                color = VoltDexThemeTokens.colors.border,
                modifier = Modifier.padding(horizontal = VoltDexDimens.ScreenHorizontalPadding)
            )
            FilterHubRow(
                label = "Sort",
                value = filter.sortOption.label,
                active = filter.sortOption != SortOption.DEFAULT,
                onClick = onSelectSort
            )
        }
    }
}

@Composable
private fun FilterHubRow(
    label: String,
    value: String,
    active: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = VoltDexDimens.ScreenHorizontalPadding, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                color = if (active) {
                    MaterialTheme.colorScheme.primary
                } else {
                    VoltDexThemeTokens.colors.secondaryText
                }
            )
            Spacer(modifier = Modifier.width(6.dp))
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                contentDescription = null,
                tint = VoltDexThemeTokens.colors.secondaryText,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Preview(name = "Search • Light", widthDp = 390, heightDp = 820)
@Preview(
    name = "Search • Dark",
    widthDp = 390,
    heightDp = 820,
    uiMode = Configuration.UI_MODE_NIGHT_YES
)
@Composable
private fun SearchPreview() {
    val companies = listOf("Anchor", "Legrand", "Havells", "Finolex")
        .mapIndexed { idx, name -> Company(idx.toLong() + 1L, name, "", 0L) }
    val products = listOf(
        Triple(1L, "Anchor" to "Penta 6A One Way", 6500L),
        Triple(2L, "Legrand" to "Myrius 6A One Way", 11500L),
        Triple(3L, "Havells" to "Fabio 6A Two Way", 14500L),
        Triple(4L, "Anchor" to "Roma 6A Two Way", 9500L)
    ).map { (id, info, price) ->
        Product(
            id = id, companyId = id, companyName = info.first, productName = info.second,
            productCode = "SW-$id", category = "Switches", series = "", description = "",
            colour = "White", currentRating = "6A", voltage = "240V", moduleCount = 1,
            pricePaise = price, priceType = "DEMO", packingQuantity = 1, unit = "piece",
            lastUpdatedTimestamp = 0L, isDemo = true
        )
    }
    VoltDexTheme {
        SearchScreen(
            uiState = SearchUiState(
                query = "6A switch",
                products = products,
                totalCount = 4,
                isLoading = false,
                availableCompanies = companies
            ),
            autoFocusKeyboard = false,
            onBack = {},
            onQueryChange = {},
            onClearQuery = {},
            onSearchSubmitted = {},
            onBrandSelected = {},
            onCategorySelected = {},
            onColourSelected = {},
            onPriceSelected = { _, _, _ -> },
            onSortSelected = {},
            onClearAllFilters = {},
            onLoadNextPage = {},
            onProductClick = {},
            onToggleFavourite = {},
            onRetry = {},
            bottomContentPadding = 24.dp
        )
    }
}
