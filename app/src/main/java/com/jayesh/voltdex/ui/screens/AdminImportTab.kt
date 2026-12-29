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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.jayesh.voltdex.ui.theme.VoltDexThemeTokens
import com.jayesh.voltdex.viewmodel.AdminUiState
import com.jayesh.voltdex.viewmodel.AdminViewModel

@Composable
fun AdminImportTab(uiState: AdminUiState, viewModel: AdminViewModel) {
    val xlsxMime = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
    val pickWorkbookLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.startExcelImport(uri)
    }
    val saveTemplateLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(xlsxMime)
    ) { uri -> if (uri != null) viewModel.writeTemplateToUri(uri) }
    val saveExampleLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(xlsxMime)
    ) { uri -> if (uri != null) viewModel.writeSyntheticExampleToUri(uri) }
    val saveReportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(xlsxMime)
    ) { uri -> if (uri != null) viewModel.exportErrorReportToUri(uri) }

    val preview = uiState.importPreview
    val activeCompanies = uiState.companies.filter { it.active }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            AdminCard(title = "Excel Templates") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { saveTemplateLauncher.launch("voltdex-template.xlsx") },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp)
                    ) { Text("Blank template") }
                    OutlinedButton(
                        onClick = { saveExampleLauncher.launch("voltdex-synthetic-example.xlsx") },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp)
                    ) { Text("Synthetic example") }
                }
            }
        }

        if (preview == null) {
            item {
                AdminCard(title = "1. Select Company & Workbook") {
                    if (activeCompanies.isEmpty()) {
                        Text("Create an active company in the Companies tab first.", style = MaterialTheme.typography.bodySmall)
                    } else {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(activeCompanies, key = { it.id }) { c ->
                                FilterChip(
                                    selected = uiState.importCompanyId == c.id,
                                    onClick = { viewModel.selectImportCompany(c.id) },
                                    label = { Text(c.displayName) }
                                )
                            }
                        }
                        Button(
                            onClick = { pickWorkbookLauncher.launch(arrayOf(xlsxMime, "application/octet-stream")) },
                            enabled = uiState.importCompanyId != null && !uiState.isWorking,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp)
                        ) { Text("Pick .xlsx workbook") }
                    }
                    if (uiState.isWorking) {
                        TextButton(onClick = viewModel::cancelCurrentPreview) { Text("Cancel import") }
                    }
                    Text(
                        "Rejects macros, formulas, external links, embedded objects, and unsafe ZIPs. Max 25 MB / 60,000 rows.",
                        style = MaterialTheme.typography.bodySmall,
                        color = VoltDexThemeTokens.colors.secondaryText
                    )
                }
            }
        } else {
            item {
                AdminCard(title = "Preview: ${preview.originalFilename}") {
                    AdminMetricRow("Company", preview.companyDisplayName)
                    AdminMetricRow("Status", preview.status)
                    AdminMetricRow("Total rows", preview.totalDataRows.toString())
                    AdminMetricRow("New", preview.newCount.toString())
                    AdminMetricRow("Updated", preview.updatedCount.toString())
                    AdminMetricRow("Unchanged", preview.unchangedCount.toString())
                    AdminMetricRow("Missing existing (kept active)", preview.missingCount.toString())
                    AdminMetricRow("Large price changes (>=20%)", preview.largePriceChangeCount.toString())
                    AdminMetricRow("Invalid rows / Errors", "${preview.invalidRowCount} / ${preview.errorCount}")

                    if (!preview.previousDuplicateImportAt.isNullOrBlank()) {
                        Text(
                            "Warning: This exact file digest was previously published.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = viewModel::publishCurrentPreview,
                            enabled = preview.status == "READY" && preview.errorCount == 0 && !uiState.isWorking,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp)
                        ) { Text("Confirm Publish") }
                        OutlinedButton(
                            onClick = viewModel::cancelCurrentPreview,
                            enabled = !uiState.isWorking,
                            shape = RoundedCornerShape(10.dp)
                        ) { Text("Cancel") }
                    }

                    if (preview.errorCount > 0) {
                        OutlinedButton(
                            onClick = { saveReportLauncher.launch("validation-report.xlsx") },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp)
                        ) { Text("Download error report (.xlsx)") }
                    }
                }
            }

            if (uiState.validationErrors.isNotEmpty()) {
                item {
                    AdminCard(title = "Validation Errors") {
                        uiState.validationErrors.take(30).forEach { e ->
                            Text(
                                "Row ${e.rowNumber} [${e.columnName}]: ${e.message}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }

            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("CHANGES", "NEW", "UPDATED", "LARGE", "MISSING", "UNCHANGED").forEach { mode ->
                        item {
                            FilterChip(
                                selected = uiState.diffFilter == mode,
                                onClick = { viewModel.loadDiffFilter(mode) },
                                label = { Text(mode) }
                            )
                        }
                    }
                }
            }

            items(uiState.diffRows, key = { "${it.kind}-${it.variantKey}-${it.rowNumber}" }) { d ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(
                        1.dp,
                        if (d.largePriceChange) MaterialTheme.colorScheme.error else VoltDexThemeTokens.colors.border
                    )
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            "${d.kind} • ${d.variantKey}" + (if (d.largePriceChange) " [LARGE CHANGE]" else ""),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = if (d.largePriceChange) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                        )
                        Text("${d.productName} (${d.productCode})", style = MaterialTheme.typography.bodySmall)
                        val oldStr = d.oldPriceInr?.toPlainString() ?: "—"
                        val newStr = d.newPriceInr?.toPlainString() ?: "—"
                        val pctStr = d.priceChangePercent?.let { " (${it.toPlainString()}%)" }
                            ?: if (d.oldPriceInr?.signum() == 0 && d.newPriceInr != null && d.newPriceInr.signum() > 0) " (from 0.00)" else ""
                        Text(
                            "Price INR: $oldStr → $newStr$pctStr",
                            style = MaterialTheme.typography.bodySmall,
                            color = VoltDexThemeTokens.colors.secondaryText
                        )
                    }
                }
            }
        }
    }
}
