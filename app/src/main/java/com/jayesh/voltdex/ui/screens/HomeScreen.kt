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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jayesh.voltdex.domain.model.CategorySummary
import com.jayesh.voltdex.domain.model.Company
import com.jayesh.voltdex.ui.components.DemoDataBadge
import com.jayesh.voltdex.ui.components.ErrorStateView
import com.jayesh.voltdex.ui.components.LoadingStateView
import com.jayesh.voltdex.ui.components.RecentSearchesSheet
import com.jayesh.voltdex.ui.components.SyncStatusPill
import com.jayesh.voltdex.ui.components.VoltDexBrandMark
import com.jayesh.voltdex.ui.components.categoryDisplayLabel
import com.jayesh.voltdex.ui.components.categoryIconFor
import com.jayesh.voltdex.ui.components.companyMonogram
import com.jayesh.voltdex.ui.theme.VoltDexDimens
import com.jayesh.voltdex.ui.theme.VoltDexThemeTokens
import com.jayesh.voltdex.viewmodel.HomeUiState

@Composable
fun HomeScreen(
    uiState: HomeUiState,
    listState: LazyListState,
    onSearchBarClick: () -> Unit,
    onRecentSearchClick: (String) -> Unit,
    onRemoveRecentSearch: (String) -> Unit,
    onClearRecentSearches: () -> Unit,
    onBrandClick: (Company) -> Unit,
    onViewAllBrandsClick: () -> Unit,
    onCategoryClick: (CategorySummary) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    onRetrySync: () -> Unit = {}
) {
    var showHistorySheet by rememberSaveable { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        HomeTopAppBar(
            onHistoryClick = { showHistorySheet = true }
        )

        when {
            uiState.isLoading -> {
                LoadingStateView(
                    message = "Loading catalogue...",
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

            else -> {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 24.dp)
                ) {
                    item(key = "search_hero") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = VoltDexDimens.ScreenHorizontalPadding)
                        ) {
                            Spacer(modifier = Modifier.height(6.dp))
                            HomeSearchBar(onClick = onSearchBarClick)
                            Spacer(modifier = Modifier.height(10.dp))
                            if (!uiState.isRealCatalogue && uiState.hasLocalProducts && !uiState.syncState.isSyncing) {
                                DemoDataBadge(
                                    text = "Demo Data • Synthetic prices for preview"
                                )
                            } else if (uiState.isRealCatalogue && uiState.hasDemoPrices) {
                                DemoDataBadge(
                                    text = "Demo Catalogue • Backend preview prices"
                                )
                            }
                            val showSyncPill = uiState.syncState.isSyncing ||
                                uiState.syncState.phase is com.jayesh.voltdex.data.sync.SyncPhase.Offline ||
                                uiState.syncState.phase is com.jayesh.voltdex.data.sync.SyncPhase.Failed ||
                                (uiState.isRealCatalogue && uiState.syncState.catalogueVersion != null)
                            if (showSyncPill) {
                                Spacer(modifier = Modifier.height(6.dp))
                                SyncStatusPill(
                                    syncState = uiState.syncState,
                                    onRetry = onRetrySync
                                )
                            }
                        }
                    }

                    if (uiState.recentSearches.isNotEmpty()) {
                        item(key = "recent_searches") {
                            Spacer(modifier = Modifier.height(VoltDexDimens.SectionSpacing))
                            RecentSearchesSection(
                                recentSearches = uiState.recentSearches,
                                onSelect = onRecentSearchClick,
                                onRemove = onRemoveRecentSearch,
                                onClearAll = onClearRecentSearches
                            )
                        }
                    }

                    if (uiState.companies.isNotEmpty()) {
                        item(key = "brands_section") {
                            Spacer(modifier = Modifier.height(VoltDexDimens.SectionSpacing))
                            BrandsSection(
                                companies = uiState.companies,
                                onBrandClick = onBrandClick,
                                onViewAllClick = onViewAllBrandsClick
                            )
                        }
                    }

                    if (uiState.categories.isNotEmpty()) {
                        item(key = "categories_header") {
                            Spacer(modifier = Modifier.height(VoltDexDimens.SectionSpacing))
                            Text(
                                text = "Categories",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onBackground,
                                modifier = Modifier.padding(horizontal = VoltDexDimens.ScreenHorizontalPadding)
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                        }

                        val categoryRows = uiState.categories.chunked(3)
                        items(
                            items = categoryRows,
                            key = { row -> row.joinToString("|") { it.name } }
                        ) { rowItems ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(
                                        horizontal = VoltDexDimens.ScreenHorizontalPadding,
                                        vertical = 5.dp
                                    ),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                rowItems.forEach { category ->
                                    CategoryTile(
                                        category = category,
                                        onClick = { onCategoryClick(category) },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                repeat(3 - rowItems.size) {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showHistorySheet) {
        RecentSearchesSheet(
            recentSearches = uiState.recentSearches,
            onSelect = onRecentSearchClick,
            onRemove = onRemoveRecentSearch,
            onClearAll = onClearRecentSearches,
            onDismiss = { showHistorySheet = false }
        )
    }
}

@Composable
private fun HomeTopAppBar(
    onHistoryClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = VoltDexDimens.ScreenHorizontalPadding,
                end = 8.dp,
                top = 12.dp,
                bottom = 8.dp
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            VoltDexBrandMark(size = 34.dp)
            Text(
                text = "VoltDex",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground
            )
        }

        IconButton(
            onClick = onHistoryClick,
            modifier = Modifier.size(VoltDexDimens.MinTouchTarget)
        ) {
            Icon(
                imageVector = Icons.Outlined.History,
                contentDescription = "Recent searches",
                tint = MaterialTheme.colorScheme.onBackground
            )
        }
    }
}

@Composable
private fun HomeSearchBar(
    onClick: () -> Unit
) {
    val extendedColors = VoltDexThemeTokens.colors
    Surface(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .height(VoltDexDimens.SearchBarHeight),
        shape = RoundedCornerShape(VoltDexDimens.SearchBarRadius),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(VoltDexDimens.BorderWidth, extendedColors.border),
        shadowElevation = 0.dp,
        tonalElevation = 0.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.Search,
                contentDescription = "Search",
                tint = extendedColors.secondaryText,
                modifier = Modifier.size(22.dp)
            )
            Text(
                text = "Search products, codes or brands",
                style = MaterialTheme.typography.bodyLarge,
                color = extendedColors.secondaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun RecentSearchesSection(
    recentSearches: List<String>,
    onSelect: (String) -> Unit,
    onRemove: (String) -> Unit,
    onClearAll: () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = VoltDexDimens.ScreenHorizontalPadding, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Recent searches",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground
            )
            TextButton(onClick = onClearAll) {
                Text(
                    text = "Clear all",
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }

        LazyRow(
            contentPadding = PaddingValues(horizontal = VoltDexDimens.ScreenHorizontalPadding),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(
                items = recentSearches,
                key = { it }
            ) { query ->
                InputChip(
                    selected = false,
                    onClick = { onSelect(query) },
                    label = {
                        Text(
                            text = query,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    trailingIcon = {
                        IconButton(
                            onClick = { onRemove(query) },
                            modifier = Modifier.size(20.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = "Remove $query",
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    },
                    colors = InputChipDefaults.inputChipColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    ),
                    border = InputChipDefaults.inputChipBorder(
                        enabled = true,
                        selected = false,
                        borderColor = VoltDexThemeTokens.colors.border
                    )
                )
            }
        }
    }
}

@Composable
private fun BrandsSection(
    companies: List<Company>,
    onBrandClick: (Company) -> Unit,
    onViewAllClick: () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = VoltDexDimens.ScreenHorizontalPadding, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Brands",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground
            )
            TextButton(onClick = onViewAllClick) {
                Text(
                    text = "View all",
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        LazyRow(
            contentPadding = PaddingValues(horizontal = VoltDexDimens.ScreenHorizontalPadding),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(
                items = companies,
                key = { it.id }
            ) { company ->
                BrandTile(
                    company = company,
                    onClick = { onBrandClick(company) }
                )
            }
        }
    }
}

@Composable
private fun BrandTile(
    company: Company,
    onClick: () -> Unit
) {
    val extendedColors = VoltDexThemeTokens.colors
    Surface(
        onClick = onClick,
        modifier = Modifier.width(104.dp),
        shape = RoundedCornerShape(VoltDexDimens.CardRadius),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(VoltDexDimens.BorderWidth, extendedColors.border),
        shadowElevation = 0.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = companyMonogram(company.name),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Text(
                text = company.name,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun CategoryTile(
    category: CategorySummary,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val extendedColors = VoltDexThemeTokens.colors
    Surface(
        onClick = onClick,
        modifier = modifier.height(98.dp),
        shape = RoundedCornerShape(VoltDexDimens.CardRadius),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(VoltDexDimens.BorderWidth, extendedColors.border),
        shadowElevation = 0.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = categoryIconFor(category.name),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(24.dp)
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = categoryDisplayLabel(category.name),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
