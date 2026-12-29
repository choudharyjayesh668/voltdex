package com.jayesh.voltdex.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.jayesh.voltdex.data.sync.SyncPhase
import com.jayesh.voltdex.domain.model.ThemeMode
import com.jayesh.voltdex.ui.components.SyncStatusText
import com.jayesh.voltdex.ui.components.VoltDexBrandMark
import com.jayesh.voltdex.ui.theme.VoltDexDimens
import com.jayesh.voltdex.ui.theme.VoltDexThemeTokens
import com.jayesh.voltdex.viewmodel.SettingsUiState
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.Locale

@Composable
fun SettingsScreen(
    uiState: SettingsUiState,
    listState: LazyListState,
    onSelectTheme: (ThemeMode) -> Unit,
    onClearSearchHistory: () -> Unit,
    modifier: Modifier = Modifier,
    onCheckForUpdates: () -> Unit = {},
    signedInEmail: String? = null,
    onSignOut: () -> Unit = {}
) {
    val context = LocalContext.current
    val extendedColors = VoltDexThemeTokens.colors
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()

    val appVersion = remember(context) {
        try {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "1.0"
        } catch (_: Exception) {
            "1.0"
        }
    }

    val numberFormat = remember {
        NumberFormat.getIntegerInstance(
            Locale.Builder().setLanguage("en").setRegion("IN").build()
        )
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) }
    ) { innerPadding ->
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .padding(innerPadding),
            contentPadding = PaddingValues(
                horizontal = VoltDexDimens.ScreenHorizontalPadding,
                vertical = 14.dp
            ),
            verticalArrangement = Arrangement.spacedBy(VoltDexDimens.SectionSpacing)
        ) {
            item(key = "settings_title") {
                Text(
                    text = "Settings",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onBackground
                )
            }

            // Appearance
            item(key = "section_appearance") {
                SettingsSection(title = "Appearance") {
                    ThemeMode.entries.forEachIndexed { index, mode ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelectTheme(mode) }
                                .padding(
                                    horizontal = VoltDexDimens.CardPadding,
                                    vertical = 10.dp
                                ),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = mode.label,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            RadioButton(
                                selected = uiState.themeMode == mode,
                                onClick = { onSelectTheme(mode) }
                            )
                        }
                        if (index < ThemeMode.entries.lastIndex) {
                            HorizontalDivider(
                                color = extendedColors.border,
                                modifier = Modifier.padding(horizontal = VoltDexDimens.CardPadding)
                            )
                        }
                    }
                }
            }

            // Catalogue Information (Strictly Read-Only)
            item(key = "section_catalogue") {
                val info = uiState.catalogueInfo
                SettingsSection(title = "Catalogue Information") {
                    SettingsInfoRow(
                        label = "Total products",
                        value = info?.let { numberFormat.format(it.totalProducts) } ?: "—"
                    )
                    HorizontalDivider(
                        color = extendedColors.border,
                        modifier = Modifier.padding(horizontal = VoltDexDimens.CardPadding)
                    )
                    SettingsInfoRow(
                        label = "Total companies",
                        value = info?.let { numberFormat.format(it.totalCompanies) } ?: "—"
                    )
                    HorizontalDivider(
                        color = extendedColors.border,
                        modifier = Modifier.padding(horizontal = VoltDexDimens.CardPadding)
                    )
                    SettingsInfoRow(
                        label = "Dataset type",
                        value = info?.datasetType ?: "—"
                    )
                    val effectiveDates = info?.effectiveDates?.takeIf { it.isNotEmpty() }
                    if (effectiveDates != null) {
                        HorizontalDivider(
                            color = extendedColors.border,
                            modifier = Modifier.padding(horizontal = VoltDexDimens.CardPadding)
                        )
                        SettingsInfoRow(
                            label = "Price list effective dates",
                            value = effectiveDates.joinToString(", ")
                        )
                    }
                    HorizontalDivider(
                        color = extendedColors.border,
                        modifier = Modifier.padding(horizontal = VoltDexDimens.CardPadding)
                    )
                    val versionText = (uiState.syncState.catalogueVersion ?: info?.catalogueVersion)
                        ?.let { "v$it" } ?: "Not synced yet"
                    SettingsInfoRow(
                        label = "Catalogue version",
                        value = versionText
                    )
                    val publishedAt = uiState.syncState.lastPublishedAt ?: info?.lastPublishedAt
                    if (!publishedAt.isNullOrBlank()) {
                        HorizontalDivider(
                            color = extendedColors.border,
                            modifier = Modifier.padding(horizontal = VoltDexDimens.CardPadding)
                        )
                        SettingsInfoRow(
                            label = "Catalogue published",
                            value = SyncStatusText.formatPublishedAt(publishedAt)
                        )
                    }
                    HorizontalDivider(
                        color = extendedColors.border,
                        modifier = Modifier.padding(horizontal = VoltDexDimens.CardPadding)
                    )
                    val lastUpdatedMs = uiState.syncState.lastSyncTimestampMs ?: info?.lastSyncTimestampMs
                    SettingsInfoRow(
                        label = "Last synced",
                        value = SyncStatusText.formatLastUpdated(lastUpdatedMs)
                    )
                    HorizontalDivider(
                        color = extendedColors.border,
                        modifier = Modifier.padding(horizontal = VoltDexDimens.CardPadding)
                    )
                    SettingsInfoRow(
                        label = "Sync status",
                        value = SyncStatusText.formatPhase(uiState.syncState)
                    )
                    val downloading = uiState.syncState.phase as? SyncPhase.Downloading
                    if (downloading != null) {
                        val total = downloading.totalCount
                        if (total != null && total > 0) {
                            val progress = (downloading.downloadedCount.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                            LinearProgressIndicator(
                                progress = { progress },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = VoltDexDimens.CardPadding)
                            )
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = VoltDexDimens.CardPadding)
                            )
                        }
                    }
                    OutlinedButton(
                        onClick = onCheckForUpdates,
                        enabled = !uiState.syncState.isSyncing,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                horizontal = VoltDexDimens.CardPadding,
                                vertical = 12.dp
                            ),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.outlinedButtonColors()
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Sync,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.size(8.dp))
                        Text(
                            text = if (uiState.syncState.isSyncing) {
                                "Checking for updates..."
                            } else {
                                "Check for updates"
                            }
                        )
                    }
                }
            }

            // Preferences
            item(key = "section_preferences") {
                SettingsSection(title = "Preferences") {
                    val hasHistory = uiState.recentSearchCount > 0
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = hasHistory) {
                                onClearSearchHistory()
                                coroutineScope.launch {
                                    snackbarHostState.showSnackbar("Recent search history cleared")
                                }
                            }
                            .padding(VoltDexDimens.CardPadding),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Clear search history",
                                style = MaterialTheme.typography.bodyLarge,
                                color = if (hasHistory) {
                                    MaterialTheme.colorScheme.onSurface
                                } else {
                                    extendedColors.secondaryText
                                }
                            )
                            Text(
                                text = if (hasHistory) {
                                    "${uiState.recentSearchCount} recent ${if (uiState.recentSearchCount == 1) "search" else "searches"} stored locally"
                                } else {
                                    "No recent searches saved"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = extendedColors.secondaryText
                            )
                        }
                        Icon(
                            imageVector = Icons.Outlined.DeleteOutline,
                            contentDescription = "Clear search history",
                            tint = if (hasHistory) {
                                MaterialTheme.colorScheme.error
                            } else {
                                extendedColors.secondaryText.copy(alpha = 0.5f)
                            },
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }

            // Account
            item(key = "section_account") {
                SettingsSection(title = "Account") {
                    if (!signedInEmail.isNullOrBlank()) {
                        SettingsInfoRow(
                            label = "Signed in as",
                            value = signedInEmail
                        )
                        HorizontalDivider(
                            color = extendedColors.border,
                            modifier = Modifier.padding(horizontal = VoltDexDimens.CardPadding)
                        )
                    }
                    OutlinedButton(
                        onClick = onSignOut,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                horizontal = VoltDexDimens.CardPadding,
                                vertical = 12.dp
                            ),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.error
                        )
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.Logout,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.size(8.dp))
                        Text("Sign out")
                    }
                }
            }

            // About
            item(key = "section_about") {
                SettingsSection(title = "About") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(VoltDexDimens.CardPadding),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            VoltDexBrandMark(size = 38.dp)
                            Column {
                                Text(
                                    text = "VoltDex",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Version $appVersion",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = extendedColors.secondaryText
                                )
                            }
                        }
                        Text(
                            text = "Offline electrical product catalogue and rapid price reference built for Indian wholesalers and retailers.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = extendedColors.secondaryText
                        )
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun SettingsSection(
    title: String,
    content: @Composable () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground
        )
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(VoltDexDimens.CardRadius),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(VoltDexDimens.BorderWidth, VoltDexThemeTokens.colors.border)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                content()
            }
        }
    }
}

@Composable
private fun SettingsInfoRow(
    label: String,
    value: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                horizontal = VoltDexDimens.CardPadding,
                vertical = 13.dp
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = VoltDexThemeTokens.colors.secondaryText,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}
