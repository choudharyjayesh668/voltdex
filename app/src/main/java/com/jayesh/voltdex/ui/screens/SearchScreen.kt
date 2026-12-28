package com.jayesh.voltdex.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SearchOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jayesh.voltdex.domain.model.Company
import com.jayesh.voltdex.domain.model.PriceRangePreset
import com.jayesh.voltdex.domain.model.SearchFilter
import com.jayesh.voltdex.domain.model.SortOption
import com.jayesh.voltdex.ui.components.DemoDataBadge
import com.jayesh.voltdex.ui.components.EmptyStateView
import com.jayesh.voltdex.ui.components.ErrorStateView
import com.jayesh.voltdex.ui.components.LoadingStateView
import com.jayesh.voltdex.ui.components.PriceFilterSheet
import com.jayesh.voltdex.ui.components.ProductCard
import com.jayesh.voltdex.ui.components.SelectionFilterSheet
import com.jayesh.voltdex.ui.components.SortFilterSheet
import com.jayesh.voltdex.ui.components.categoryDisplayLabel
import com.jayesh.voltdex.ui.theme.VoltDexDimens
import com.jayesh.voltdex.ui.theme.VoltDexThemeTokens
import com.jayesh.voltdex.viewmodel.SearchUiState

private enum class ActiveFilterSheet {
    BRAND, CATEGORY, COLOUR, PRICE, SORT
}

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
    modifier: Modifier = Modifier
) {
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    var hasAutoFocused by rememberSaveable { mutableStateOf(false) }
    var activeSheet by remember { mutableStateOf<ActiveFilterSheet?>(null) }
    val listState = rememberLazyListState()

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

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        SearchInputHeader(
            query = uiState.query,
            focusRequester = focusRequester,
            onBack = {
                keyboardController?.hide()
                onBack()
            },
            onQueryChange = onQueryChange,
            onClearQuery = onClearQuery,
            onSubmit = {
                keyboardController?.hide()
                onSearchSubmitted()
            }
        )

        FilterChipsRow(
            filter = uiState.filter,
            onOpenSheet = { activeSheet = it },
            onClearAllFilters = onClearAllFilters
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = VoltDexDimens.ScreenHorizontalPadding,
                    vertical = 8.dp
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
                style = MaterialTheme.typography.bodySmall,
                color = VoltDexThemeTokens.colors.secondaryText
            )
            if (uiState.products.any { it.isDemoData }) {
                DemoDataBadge(text = "Demo Data")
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
                        top = 4.dp,
                        bottom = 24.dp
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
        ActiveFilterSheet.BRAND -> {
            SelectionFilterSheet(
                title = "Select Brand",
                options = uiState.availableCompanies,
                selectedOption = uiState.availableCompanies.firstOrNull { it.id == uiState.filter.companyId },
                optionLabel = { it.name },
                allOptionLabel = "All brands",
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
}

@Composable
private fun SearchInputHeader(
    query: String,
    focusRequester: FocusRequester,
    onBack: () -> Unit,
    onQueryChange: (String) -> Unit,
    onClearQuery: () -> Unit,
    onSubmit: () -> Unit
) {
    var isFocused by remember { mutableStateOf(false) }
    val extendedColors = VoltDexThemeTokens.colors
    val borderColor = if (isFocused) MaterialTheme.colorScheme.primary else extendedColors.border
    val borderWidth = if (isFocused) 1.5.dp else VoltDexDimens.BorderWidth

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = 4.dp,
                end = VoltDexDimens.ScreenHorizontalPadding,
                top = 8.dp,
                bottom = 8.dp
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(
            onClick = onBack,
            modifier = Modifier.size(VoltDexDimens.MinTouchTarget)
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                contentDescription = "Navigate back",
                tint = MaterialTheme.colorScheme.onBackground
            )
        }

        Surface(
            modifier = Modifier
                .weight(1f)
                .height(VoltDexDimens.SearchBarHeight),
            shape = RoundedCornerShape(VoltDexDimens.SearchBarRadius),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(borderWidth, borderColor)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 14.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Outlined.Search,
                    contentDescription = null,
                    tint = if (isFocused) MaterialTheme.colorScheme.primary else extendedColors.secondaryText,
                    modifier = Modifier.size(20.dp)
                )

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (query.isEmpty()) {
                        Text(
                            text = "Search products, codes or brands",
                            style = MaterialTheme.typography.bodyLarge,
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
                            color = MaterialTheme.colorScheme.onSurface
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
                            tint = extendedColors.secondaryText,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FilterChipsRow(
    filter: SearchFilter,
    onOpenSheet: (ActiveFilterSheet) -> Unit,
    onClearAllFilters: () -> Unit
) {
    val priceLabel = when {
        filter.pricePreset != null -> filter.pricePreset.label
        filter.minPricePaise != null && filter.maxPricePaise != null ->
            "₹${filter.minPricePaise / 100} – ₹${filter.maxPricePaise / 100}"
        filter.minPricePaise != null -> "From ₹${filter.minPricePaise / 100}"
        filter.maxPricePaise != null -> "Up to ₹${filter.maxPricePaise / 100}"
        else -> "Price"
    }

    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = VoltDexDimens.ScreenHorizontalPadding),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        item(key = "chip_brand") {
            VoltDexFilterChip(
                label = filter.companyName ?: "Brand",
                selected = filter.companyId != null,
                onClick = { onOpenSheet(ActiveFilterSheet.BRAND) }
            )
        }
        item(key = "chip_category") {
            VoltDexFilterChip(
                label = filter.category?.let { categoryDisplayLabel(it) } ?: "Category",
                selected = filter.category != null,
                onClick = { onOpenSheet(ActiveFilterSheet.CATEGORY) }
            )
        }
        item(key = "chip_colour") {
            VoltDexFilterChip(
                label = filter.colour ?: "Colour",
                selected = filter.colour != null,
                onClick = { onOpenSheet(ActiveFilterSheet.COLOUR) }
            )
        }
        item(key = "chip_price") {
            VoltDexFilterChip(
                label = priceLabel,
                selected = filter.hasPriceFilter,
                onClick = { onOpenSheet(ActiveFilterSheet.PRICE) }
            )
        }
        item(key = "chip_sort") {
            VoltDexFilterChip(
                label = if (filter.sortOption == SortOption.DEFAULT) "Sort" else filter.sortOption.label,
                selected = filter.sortOption != SortOption.DEFAULT,
                onClick = { onOpenSheet(ActiveFilterSheet.SORT) }
            )
        }
        if (filter.hasActiveFilters) {
            item(key = "chip_clear") {
                TextButton(onClick = onClearAllFilters) {
                    Text(
                        text = "Clear all",
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        }
    }
}

@Composable
private fun VoltDexFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        trailingIcon = {
            Icon(
                imageVector = Icons.Outlined.KeyboardArrowDown,
                contentDescription = null,
                modifier = Modifier.size(16.dp)
            )
        },
        colors = FilterChipDefaults.filterChipColors(
            containerColor = MaterialTheme.colorScheme.surface,
            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
            selectedLabelColor = MaterialTheme.colorScheme.primary,
            selectedTrailingIconColor = MaterialTheme.colorScheme.primary
        ),
        border = FilterChipDefaults.filterChipBorder(
            enabled = true,
            selected = selected,
            borderColor = VoltDexThemeTokens.colors.border,
            selectedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
        )
    )
}
