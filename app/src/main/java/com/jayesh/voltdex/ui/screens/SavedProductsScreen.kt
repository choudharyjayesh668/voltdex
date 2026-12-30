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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SearchOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jayesh.voltdex.ui.components.DemoDataBadge
import com.jayesh.voltdex.ui.components.EmptyStateView
import com.jayesh.voltdex.ui.components.LoadingStateView
import com.jayesh.voltdex.ui.components.ProductCard
import com.jayesh.voltdex.ui.theme.VoltDexDimens
import com.jayesh.voltdex.ui.theme.VoltDexThemeTokens
import com.jayesh.voltdex.viewmodel.SavedProductsUiState

@Composable
fun SavedProductsScreen(
    uiState: SavedProductsUiState,
    listState: LazyListState,
    onQueryChange: (String) -> Unit,
    onProductClick: (Long) -> Unit,
    onRemoveFavourite: (Long) -> Unit,
    modifier: Modifier = Modifier,
    bottomContentPadding: androidx.compose.ui.unit.Dp = VoltDexDimens.FloatingNavBottomClearance
) {
    val extendedColors = VoltDexThemeTokens.colors

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = VoltDexDimens.ScreenHorizontalPadding,
                    vertical = 14.dp
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Saved",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onBackground
            )
            if (uiState.products.any { it.isDemoData }) {
                DemoDataBadge(text = "Demo Data")
            }
        }

        if (uiState.totalSavedCount > 0) {
            SavedSearchBar(
                query = uiState.query,
                onQueryChange = onQueryChange,
                modifier = Modifier.padding(horizontal = VoltDexDimens.ScreenHorizontalPadding)
            )
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = if (uiState.query.isBlank()) {
                    val base = "${uiState.totalSavedCount} saved ${if (uiState.totalSavedCount == 1) "product" else "products"}"
                    if (uiState.unavailableCount > 0) "$base • ${uiState.unavailableCount} unavailable" else base
                } else {
                    "${uiState.products.size} of ${uiState.totalSavedCount} saved products"
                },
                style = MaterialTheme.typography.bodySmall,
                color = extendedColors.secondaryText,
                modifier = Modifier.padding(horizontal = VoltDexDimens.ScreenHorizontalPadding)
            )
            Spacer(modifier = Modifier.height(8.dp))
        }

        when {
            uiState.isLoading -> {
                LoadingStateView(
                    message = "Loading saved products...",
                    modifier = Modifier.weight(1f)
                )
            }

            uiState.totalSavedCount == 0 -> {
                EmptyStateView(
                    icon = Icons.Outlined.BookmarkBorder,
                    title = "No saved products yet",
                    description = "Bookmark frequently quoted switches, wires, or MCBs to access them quickly during billing.",
                    modifier = Modifier.weight(1f)
                )
            }

            uiState.products.isEmpty() -> {
                EmptyStateView(
                    icon = Icons.Outlined.SearchOff,
                    title = "No saved matches",
                    description = "None of your saved products match \"${uiState.query}\".",
                    actionLabel = "Clear search",
                    onAction = { onQueryChange("") },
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
                            isFavourite = true,
                            onClick = { onProductClick(product.id) },
                            onToggleFavourite = { onRemoveFavourite(product.id) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SavedSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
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
                        text = "Search saved products",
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
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { isFocused = it.isFocused }
                )
            }
            if (query.isNotEmpty()) {
                IconButton(
                    onClick = { onQueryChange("") },
                    modifier = Modifier.size(VoltDexDimens.MinTouchTarget)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Clear search",
                        tint = extendedColors.secondaryText,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}
