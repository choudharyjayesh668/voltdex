package com.jayesh.voltdex.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.jayesh.voltdex.data.local.CompanyLogoStore
import com.jayesh.voltdex.domain.model.Company
import com.jayesh.voltdex.ui.components.CompanyLogoImage
import com.jayesh.voltdex.ui.components.DemoDataBadge
import com.jayesh.voltdex.ui.components.ErrorStateView
import com.jayesh.voltdex.ui.components.LoadingStateView
import com.jayesh.voltdex.ui.components.companyMonogram
import com.jayesh.voltdex.ui.theme.VoltDexDimens
import com.jayesh.voltdex.ui.theme.VoltDexThemeTokens
import com.jayesh.voltdex.viewmodel.HomeUiState

@Composable
fun BrandsScreen(
    uiState: HomeUiState,
    onBack: () -> Unit,
    onBrandClick: (Company) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 8.dp),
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
            Text(
                text = "All companies",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.padding(start = 4.dp)
            )
        }

        when {
            uiState.isLoading -> {
                LoadingStateView(
                    message = "Loading companies...",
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
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        horizontal = VoltDexDimens.ScreenHorizontalPadding,
                        vertical = 8.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (uiState.companies.isNotEmpty() && !uiState.isRealCatalogue && !uiState.syncState.isSyncing) {
                        item(key = "demo_notice") {
                            DemoDataBadge(
                                text = "Demo Data • ${uiState.companies.size} companies available"
                            )
                        }
                    }
                    items(
                        items = uiState.companies,
                        key = { it.id }
                    ) { company ->
                        Surface(
                            onClick = { onBrandClick(company) },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(VoltDexDimens.CardRadius),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(
                                VoltDexDimens.BorderWidth,
                                VoltDexThemeTokens.colors.border
                            )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(VoltDexDimens.CardPadding),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                val logo = CompanyLogoStore.findLogo(
                                    logos = uiState.companyLogos,
                                    remoteId = company.remoteId,
                                    name = company.name
                                )
                                Surface(
                                    modifier = Modifier.size(44.dp),
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (logo != null) Color.White else MaterialTheme.colorScheme.primaryContainer,
                                    border = if (logo != null) BorderStroke(VoltDexDimens.BorderWidth, VoltDexThemeTokens.colors.border) else null
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        if (logo != null) {
                                            CompanyLogoImage(
                                                logo = logo,
                                                contentDescription = "${company.name} logo",
                                                cornerRadius = 12.dp,
                                                innerPadding = 4.dp,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                        } else {
                                            Text(
                                                text = companyMonogram(company.name),
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                    }
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = company.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    if (company.priceListEffectiveDate.isNotBlank()) {
                                        Text(
                                            text = "Price list effective: ${company.priceListEffectiveDate}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = VoltDexThemeTokens.colors.secondaryText
                                        )
                                    }
                                }
                                Icon(
                                    imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                                    contentDescription = null,
                                    tint = VoltDexThemeTokens.colors.secondaryText
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
