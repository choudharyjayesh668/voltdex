package com.jayesh.voltdex.ui.screens

import android.content.res.Configuration
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jayesh.voltdex.R
import com.jayesh.voltdex.data.local.CompanyLogoEntry
import com.jayesh.voltdex.data.local.CompanyLogoStore
import com.jayesh.voltdex.data.sync.SyncPhase
import com.jayesh.voltdex.domain.model.CategorySummary
import com.jayesh.voltdex.domain.model.Company
import com.jayesh.voltdex.domain.model.Product
import com.jayesh.voltdex.ui.components.CompanyLogoImage
import com.jayesh.voltdex.ui.components.DemoDataBadge
import com.jayesh.voltdex.ui.components.ErrorStateView
import com.jayesh.voltdex.ui.components.LoadingStateView
import com.jayesh.voltdex.ui.components.ProductThumbnail
import com.jayesh.voltdex.ui.components.SyncStatusPill
import com.jayesh.voltdex.ui.components.VoltDexBrandMark
import com.jayesh.voltdex.ui.components.companyMonogram
import com.jayesh.voltdex.ui.theme.VoltDexDimens
import com.jayesh.voltdex.ui.theme.VoltDexTheme
import com.jayesh.voltdex.ui.theme.VoltDexThemeTokens
import com.jayesh.voltdex.utils.PriceFormatter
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
    recentlyViewed: List<Product>,
    onProductClick: (Long) -> Unit,
    modifier: Modifier = Modifier,
    signedInEmail: String? = null,
    onProfileClick: () -> Unit = {},
    onRetrySync: () -> Unit = {},
    bottomContentPadding: Dp = VoltDexDimens.FloatingNavBottomClearance
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        HomeTopAppBar(
            userInitial = userInitialFromEmail(signedInEmail),
            onProfileClick = onProfileClick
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
                    contentPadding = PaddingValues(bottom = bottomContentPadding)
                ) {
                    item(key = "search_hero") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = VoltDexDimens.ScreenHorizontalPadding)
                        ) {
                            HomeSearchBanner(onClick = onSearchBarClick)
                            if (!uiState.isRealCatalogue && uiState.hasLocalProducts && !uiState.syncState.isSyncing) {
                                Spacer(modifier = Modifier.height(8.dp))
                                DemoDataBadge(
                                    text = "Demo Data • Synthetic prices for preview"
                                )
                            } else if (uiState.isRealCatalogue && uiState.hasDemoPrices) {
                                Spacer(modifier = Modifier.height(8.dp))
                                DemoDataBadge(
                                    text = "Demo Catalogue • Backend preview prices"
                                )
                            }
                            // Only surface active sync, offline, or failure states — no permanent "Up to date" badge.
                            val showSyncPill = uiState.syncState.isSyncing ||
                                uiState.syncState.phase is SyncPhase.Offline ||
                                uiState.syncState.phase is SyncPhase.Failed
                            if (showSyncPill) {
                                Spacer(modifier = Modifier.height(8.dp))
                                SyncStatusPill(
                                    syncState = uiState.syncState,
                                    onRetry = onRetrySync
                                )
                            }
                        }
                    }

                    if (uiState.companies.isNotEmpty()) {
                        item(key = "brands_section") {
                            Spacer(modifier = Modifier.height(20.dp))
                            BrandsSection(
                                companies = uiState.companies,
                                companyLogos = uiState.companyLogos,
                                onBrandClick = onBrandClick,
                                onViewAllClick = onViewAllBrandsClick
                            )
                        }
                    }

                    if (recentlyViewed.isNotEmpty()) {
                        item(key = "viewed_title") {
                            Text(
                                text = "Recently viewed",
                                color = MaterialTheme.colorScheme.onBackground,
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(
                                    start = VoltDexDimens.ScreenHorizontalPadding,
                                    end = VoltDexDimens.ScreenHorizontalPadding,
                                    top = 20.dp,
                                    bottom = 8.dp
                                )
                            )
                        }
                        items(recentlyViewed, key = { "viewed_${it.id}" }) { product ->
                            ViewedRow(
                                product = product,
                                onClick = { onProductClick(product.id) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeTopAppBar(
    userInitial: String,
    onProfileClick: () -> Unit
) {
    val extendedColors = VoltDexThemeTokens.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = VoltDexDimens.ScreenHorizontalPadding,
                end = VoltDexDimens.ScreenHorizontalPadding,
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
            VoltDexBrandMark(size = 40.dp)
            Text(
                text = "VoltDex",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground
            )
        }

        Surface(
            onClick = onProfileClick,
            modifier = Modifier
                .size(40.dp)
                .semantics {
                    contentDescription = "Profile"
                },
            shape = CircleShape,
            color = extendedColors.avatarBackground
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = userInitial,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground
                )
            }
        }
    }
}

@Composable
private fun HomeSearchBanner(
    onClick: () -> Unit
) {
    val extendedColors = VoltDexThemeTokens.colors
    val bannerGradient = Brush.linearGradient(
        colors = listOf(extendedColors.searchBannerStart, extendedColors.searchBannerEnd)
    )

    // Top headroom allows the coiled blue wire illustration to peek slightly above the banner edge.
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 10.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(bannerGradient)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 18.dp, end = 18.dp, top = 22.dp, bottom = 16.dp)
            ) {
                Text(
                    text = "Find a\nproduct",
                    color = MaterialTheme.colorScheme.onBackground,
                    fontSize = 33.sp,
                    lineHeight = 35.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-0.8).sp,
                    modifier = Modifier.fillMaxWidth(0.58f)
                )
                Spacer(modifier = Modifier.height(18.dp))
                // Reserve space for the overlapping search field rendered above the wire artwork.
                Spacer(modifier = Modifier.height(48.dp))
            }
        }

        // Wire illustration sits on the right, breaking subtly above the top-right banner edge.
        Image(
            painter = painterResource(R.drawable.featured_wire_blue),
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .offset(x = (-6).dp, y = (-12).dp)
                .fillMaxWidth(0.49f)
                .aspectRatio(1.22f)
        )

        SearchField(
            onClick = onClick,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(start = 14.dp, end = 14.dp, bottom = 14.dp)
        )
    }
}

@Composable
private fun SearchField(
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val extendedColors = VoltDexThemeTokens.colors
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    Surface(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .height(48.dp),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surface,
        border = if (dark) BorderStroke(VoltDexDimens.BorderWidth, extendedColors.border) else null,
        shadowElevation = if (dark) 0.dp else 2.dp,
        tonalElevation = 0.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.Search,
                contentDescription = "Search",
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(21.dp)
            )
            Text(
                text = "Search by name or code",
                style = MaterialTheme.typography.bodyLarge.copy(fontStyle = FontStyle.Italic),
                color = extendedColors.secondaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun BrandsSection(
    companies: List<Company>,
    companyLogos: Map<String, CompanyLogoEntry>,
    onBrandClick: (Company) -> Unit,
    onViewAllClick: () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = VoltDexDimens.ScreenHorizontalPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Companies",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground
            )
            Text(
                text = "View all",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(role = Role.Button, onClick = onViewAllClick)
                    .padding(horizontal = 6.dp, vertical = 4.dp)
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        val featuredOrder = listOf("Anchor", "Havells", "Finolex", "Polycab", "Legrand", "Wipro")
        val ordered = featuredOrder.mapNotNull { name -> companies.find { it.name.equals(name, true) } }
        val visible = (ordered + companies).distinctBy { it.id }.take(6)

        Column(
            modifier = Modifier.padding(horizontal = VoltDexDimens.ScreenHorizontalPadding),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            visible.chunked(3).forEachIndexed { row, group ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    group.forEachIndexed { index, company ->
                        CompanyTile(
                            company = company,
                            logo = CompanyLogoStore.findLogo(
                                logos = companyLogos,
                                remoteId = company.remoteId,
                                name = company.name
                            ),
                            index = row * 3 + index,
                            modifier = Modifier.weight(1f),
                            onClick = { onBrandClick(company) }
                        )
                    }
                    repeat(3 - group.size) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

private val lightTilePalette = listOf(
    0xFFFFCB8E, // Anchor — pastel orange
    0xFFD2F3A9, // Havells — pastel green
    0xFFBCCBFF, // Finolex — pastel lavender blue
    0xFFFFC3D0, // Polycab — pastel pink
    0xFFD4EEFF, // Legrand — pastel sky blue
    0xFFFFF0A8  // Wipro — pastel yellow
)
private val darkTilePalette = listOf(
    0xFF6E431D,
    0xFF2E5734,
    0xFF333F78,
    0xFF6E3249,
    0xFF194B64,
    0xFF705312
)

@Composable
private fun CompanyTile(
    company: Company,
    logo: CompanyLogoEntry?,
    index: Int,
    modifier: Modifier,
    onClick: () -> Unit
) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val palette = if (dark) darkTilePalette else lightTilePalette
    val tileStyle = when (company.name.trim().lowercase()) {
        "anchor" -> palette[0] to R.drawable.featured_switch
        "havells" -> palette[1] to R.drawable.featured_led_bulb
        "finolex" -> palette[2] to R.drawable.featured_wire_blue
        "polycab" -> palette[3] to R.drawable.featured_wire_red
        "legrand" -> palette[4] to R.drawable.featured_mcb
        "wipro" -> palette[5] to R.drawable.featured_recessed_led
        else -> palette[index % palette.size] to null
    }

    val hasCustomLogo = logo != null
    val tileBackground = if (hasCustomLogo) Color.White else Color(tileStyle.first)
    val tileContentColor = if (hasCustomLogo) Color(0xFF14181F) else MaterialTheme.colorScheme.onBackground
    val tileBorder = if (hasCustomLogo) {
        BorderStroke(VoltDexDimens.BorderWidth, VoltDexThemeTokens.colors.border)
    } else {
        null
    }

    Surface(
        onClick = onClick,
        modifier = modifier.aspectRatio(0.92f),
        shape = RoundedCornerShape(13.dp),
        color = tileBackground,
        contentColor = tileContentColor,
        border = tileBorder
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 6.dp, end = 6.dp, top = 8.dp, bottom = 7.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                contentAlignment = Alignment.Center
            ) {
                when {
                    logo != null -> {
                        CompanyLogoImage(
                            logo = logo,
                            contentDescription = "${company.name} logo",
                            cornerRadius = 12.dp,
                            innerPadding = 4.dp,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    tileStyle.second != null -> {
                        Image(
                            painter = painterResource(tileStyle.second!!),
                            contentDescription = null,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    else -> {
                        Text(
                            text = companyMonogram(company.name),
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.8f)
                        )
                    }
                }
            }
            Text(
                text = company.name,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                lineHeight = 16.sp,
                color = tileContentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ViewedRow(
    product: Product,
    onClick: () -> Unit
) {
    val extendedColors = VoltDexThemeTokens.colors
    Surface(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                horizontal = VoltDexDimens.ScreenHorizontalPadding,
                vertical = 4.dp
            ),
        shape = RoundedCornerShape(VoltDexDimens.CardRadius),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(VoltDexDimens.BorderWidth, extendedColors.border)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 66.dp)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (LocalInspectionMode.current) {
                val res = when {
                    product.category.equals("LED lights", ignoreCase = true) -> R.drawable.featured_led_bulb
                    product.category.equals("Wires", ignoreCase = true) -> R.drawable.featured_wire_blue
                    product.category.equals("MCBs", ignoreCase = true) -> R.drawable.featured_mcb
                    else -> R.drawable.featured_switch
                }
                Image(
                    painter = painterResource(res),
                    contentDescription = product.productName,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.size(48.dp)
                )
            } else {
                ProductThumbnail(
                    product = product,
                    size = 48.dp,
                    cornerRadius = 10.dp,
                    innerPadding = 2.dp,
                    overrideContainerColor = Color.Transparent,
                    showBorder = false
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = product.productName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = product.companyName,
                    style = MaterialTheme.typography.bodySmall,
                    color = extendedColors.secondaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = PriceFormatter.formatPaiseToInr(product.pricePaise).removeSuffix(".00"),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = extendedColors.price
            )
        }
    }
}

@Preview(name = "Home • Light", widthDp = 390, heightDp = 820)
@Preview(
    name = "Home • Dark",
    widthDp = 390,
    heightDp = 820,
    uiMode = Configuration.UI_MODE_NIGHT_YES
)
@Composable
private fun HomePreview() {
    val companies = listOf("Anchor", "Havells", "Finolex", "Polycab", "Legrand", "Wipro")
        .mapIndexed { index, name -> Company(index.toLong() + 1L, name, "", 0L) }
    val sample = Product(
        id = 1L, companyId = 1L, companyName = "Anchor", productName = "6A One Way Switch",
        productCode = "P6", category = "Switches", series = "Penta", description = "",
        colour = "White", currentRating = "6A", voltage = "240V", moduleCount = 1,
        pricePaise = 6500L, priceType = "DEMO", packingQuantity = 1, unit = "piece",
        lastUpdatedTimestamp = 0L, isDemo = true
    )
    VoltDexTheme {
        HomeScreen(
            uiState = HomeUiState(isLoading = false, companies = companies),
            listState = rememberLazyListState(),
            recentlyViewed = listOf(
                sample,
                sample.copy(
                    id = 2L, companyId = 2L, companyName = "Philips", productName = "9W LED Bulb",
                    category = "LED lights", pricePaise = 12000L
                )
            ),
            signedInEmail = "user@example.invalid",
            onSearchBarClick = {},
            onRecentSearchClick = {},
            onRemoveRecentSearch = {},
            onClearRecentSearches = {},
            onBrandClick = {},
            onViewAllBrandsClick = {},
            onCategoryClick = {},
            onRetry = {},
            onProductClick = {},
            bottomContentPadding = 24.dp
        )
    }
}
