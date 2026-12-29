package com.jayesh.voltdex.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.jayesh.voltdex.ui.theme.VoltDexThemeTokens
import com.jayesh.voltdex.viewmodel.AdminUiState
import com.jayesh.voltdex.viewmodel.AdminViewModel

@Composable
fun AdminImagesTab(uiState: AdminUiState, viewModel: AdminViewModel) {
    var confirmBulkReplace by remember { mutableStateOf(false) }
    var confirmSharedReplace by remember { mutableStateOf(false) }

    val bulkPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetMultipleContents()
    ) { uris ->
        if (uris.isNotEmpty()) viewModel.prepareBulkImages(uris)
    }

    val storage = uiState.storageUsage
    val projectedBytes = uiState.bulkDrafts.sumOf { it.processed.totalOutputBytes.toLong() }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            AdminCard(title = "Private Storage & Orphans") {
                AdminMetricRow("Unique WebP assets", (storage?.assetCount ?: 0L).toString())
                AdminMetricRow("Total image bytes", formatMb(storage?.totalImageBytes ?: 0L))
                AdminMetricRow("Orphaned assets", (storage?.orphanCount ?: 0L).toString())
                OutlinedButton(
                    onClick = viewModel::cleanupOrphans,
                    enabled = !uiState.isWorking,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp)
                ) { Text("Cleanup Orphan Images") }
            }
        }

        item {
            AdminCard(title = "Bulk Upload (Match by variant_key filename)") {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(uiState.companies.filter { it.active }, key = { it.id }) { c ->
                        FilterChip(
                            selected = uiState.bulkCompanyId == c.id,
                            onClick = { viewModel.selectBulkCompany(c.id) },
                            label = { Text(c.displayName) }
                        )
                    }
                }
                Button(
                    onClick = { bulkPicker.launch("image/*") },
                    enabled = uiState.bulkCompanyId != null && !uiState.isWorking,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp)
                ) { Text("Select multiple images (max 100)") }

                if (uiState.bulkDrafts.isNotEmpty()) {
                    Text(
                        "Projected WebP upload: ${formatMb(projectedBytes)} • Matched: ${uiState.bulkDrafts.count { it.matchedVariant != null }}/${uiState.bulkDrafts.size}",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium
                    )
                    val anyReplace = uiState.bulkDrafts.any { it.isReplacement }
                    if (anyReplace) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = confirmBulkReplace, onCheckedChange = { confirmBulkReplace = it })
                            Text("Confirm replacing existing images", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { viewModel.publishBulkDrafts(confirmBulkReplace) },
                            enabled = (!anyReplace || confirmBulkReplace) && !uiState.isWorking,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp)
                        ) { Text("Publish matched") }
                        TextButton(onClick = viewModel::clearBulkDrafts) { Text("Clear") }
                    }
                }
            }
        }

        items(uiState.bulkDrafts, key = { it.id }) { draft ->
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, VoltDexThemeTokens.colors.border)
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        "${draft.filename} (${draft.processed.totalOutputBytes / 1024} KB WebP)",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        draft.matchedVariant?.let {
                            "Matched: ${it.variantKey}" + if (draft.isReplacement) " (REPLACES)" else " (NEW)"
                        } ?: "Unmatched — rename to variant_key or upload individually from Products tab",
                        style = MaterialTheme.typography.bodySmall,
                        color = VoltDexThemeTokens.colors.secondaryText
                    )
                }
            }
        }

        item {
            AdminCard(title = "Shared Image Library") {
                if (uiState.selectedProductIds.isNotEmpty()) {
                    Text(
                        "${uiState.selectedProductIds.size} product(s) selected for shared assignment.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = confirmSharedReplace, onCheckedChange = { confirmSharedReplace = it })
                        Text("Allow replacing existing images", style = MaterialTheme.typography.bodySmall)
                    }
                } else {
                    Text(
                        "Select products in the Products tab to assign an existing shared image without duplicating storage.",
                        style = MaterialTheme.typography.bodySmall,
                        color = VoltDexThemeTokens.colors.secondaryText
                    )
                }
            }
        }

        items(uiState.sharedAssets, key = { it.id }) { asset ->
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, VoltDexThemeTokens.colors.border)
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            asset.sampleProductName ?: "Unassigned asset",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            "Refs: ${asset.refCount} • ${(asset.thumbBytes + asset.detailBytes) / 1024} KB • ${asset.companies.joinToString(", ")}",
                            style = MaterialTheme.typography.bodySmall,
                            color = VoltDexThemeTokens.colors.secondaryText
                        )
                    }
                    if (uiState.selectedProductIds.isNotEmpty()) {
                        OutlinedButton(
                            onClick = { viewModel.assignSharedAssetToSelected(asset.id, confirmSharedReplace) },
                            shape = RoundedCornerShape(8.dp)
                        ) { Text("Assign") }
                    }
                }
            }
        }
    }
}
