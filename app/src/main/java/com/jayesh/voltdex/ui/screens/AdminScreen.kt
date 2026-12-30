package com.jayesh.voltdex.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Storefront
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.jayesh.voltdex.data.admin.AdminCompanySummary
import com.jayesh.voltdex.data.admin.AdminProductItem
import com.jayesh.voltdex.data.local.CompanyLogoStore
import com.jayesh.voltdex.ui.components.CompanyLogoImage
import com.jayesh.voltdex.ui.components.companyMonogram
import com.jayesh.voltdex.ui.theme.VoltDexDimens
import com.jayesh.voltdex.ui.theme.VoltDexThemeTokens
import com.jayesh.voltdex.utils.PriceFormatter
import com.jayesh.voltdex.viewmodel.AdminTab
import com.jayesh.voltdex.viewmodel.AdminUiState
import com.jayesh.voltdex.viewmodel.AdminViewModel
import java.math.RoundingMode

@Composable
fun AdminScreen(
    uiState: AdminUiState,
    viewModel: AdminViewModel,
    onReturnToCatalogue: () -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier
) {
    LaunchedEffect(Unit) {
        viewModel.loadOverview()
    }

    LaunchedEffect(uiState.accessRevoked) {
        if (uiState.accessRevoked) {
            onReturnToCatalogue()
        }
    }

    val extendedColors = VoltDexThemeTokens.colors
    var exportCompanyId by remember { mutableStateOf<String?>(null) }
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
    ) { uri: Uri? ->
        val cid = exportCompanyId
        if (uri != null && cid != null) {
            viewModel.exportCompanyToUri(cid, uri)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // Header bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = VoltDexDimens.ScreenHorizontalPadding, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Owner Admin",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = "Live server-verified owner console",
                    style = MaterialTheme.typography.bodySmall,
                    color = extendedColors.secondaryText
                )
            }
            Row {
                IconButton(onClick = onReturnToCatalogue) {
                    Icon(Icons.Outlined.Storefront, contentDescription = "Return to catalogue")
                }
                IconButton(onClick = { viewModel.selectTab(uiState.activeTab) }) {
                    Icon(Icons.Outlined.Refresh, contentDescription = "Refresh")
                }
                IconButton(onClick = onSignOut) {
                    Icon(Icons.AutoMirrored.Outlined.Logout, contentDescription = "Sign out")
                }
            }
        }

        PrimaryScrollableTabRow(
            selectedTabIndex = uiState.activeTab.ordinal,
            containerColor = MaterialTheme.colorScheme.surface,
            edgePadding = 12.dp
        ) {
            AdminTab.entries.forEach { tab ->
                Tab(
                    selected = uiState.activeTab == tab,
                    onClick = { viewModel.selectTab(tab) },
                    text = { Text(tab.label, maxLines = 1) }
                )
            }
        }

        if (uiState.isLoading || uiState.isWorking) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            if (!uiState.progressMessage.isNullOrBlank()) {
                Text(
                    text = uiState.progressMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = extendedColors.secondaryText,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                )
            }
        }

        if (!uiState.errorMessage.isNullOrBlank()) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.errorContainer
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = uiState.errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = viewModel::clearMessages) { Text("Dismiss") }
                }
            }
        }

        if (!uiState.successMessage.isNullOrBlank()) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.primaryContainer
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = uiState.successMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = viewModel::clearMessages) { Text("OK") }
                }
            }
        }

        when (uiState.activeTab) {
            AdminTab.OVERVIEW -> AdminOverviewTab(uiState, viewModel)
            AdminTab.COMPANIES -> AdminCompaniesTab(
                uiState = uiState,
                onCreate = viewModel::createCompany,
                onUpdate = viewModel::updateCompany,
                onUploadLogo = viewModel::uploadCompanyLogo,
                onRemoveLogo = viewModel::removeCompanyLogo,
                onExport = { cid ->
                    exportCompanyId = cid
                    exportLauncher.launch("voltdex-$cid.xlsx")
                },
                onImportForCompany = { cid ->
                    viewModel.selectImportCompany(cid)
                    viewModel.selectTab(AdminTab.IMPORT)
                }
            )
            AdminTab.PRODUCTS -> AdminProductsTab(uiState, viewModel)
            AdminTab.IMPORT -> AdminImportTab(uiState, viewModel)
            AdminTab.IMAGES -> AdminImagesTab(uiState, viewModel)
            AdminTab.HISTORY -> AdminHistoryTab(uiState, viewModel)
        }
    }
}

@Composable
private fun AdminOverviewTab(uiState: AdminUiState, viewModel: AdminViewModel) {
    val summary = uiState.summary
    val storage = uiState.storageUsage
    val extendedColors = VoltDexThemeTokens.colors

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            AdminCard(title = "Catalogue Summary") {
                AdminMetricRow("Catalogue version", summary?.let { "v${it.catalogueVersion}" } ?: "—")
                AdminMetricRow("Active companies", summary?.activeCompanies?.toString() ?: "—")
                AdminMetricRow("Active variants", summary?.activeVariants?.toString() ?: "—")
                AdminMetricRow("Retired variants", summary?.retiredVariants?.toString() ?: "—")
                AdminMetricRow("FCM push hints", if (summary?.fcmEnabled == true) "Enabled (pending: ${summary.fcmPendingCount}, failed: ${summary.fcmFailedCount})" else "Disabled")
            }
        }

        item {
            val imgBytes = storage?.totalImageBytes ?: summary?.imageStorageBytes ?: 0L
            val imgQuota = storage?.storageQuotaBytes ?: 1073741824L
            val dbBytes = storage?.databaseSizeBytes ?: 0L
            val dbQuota = storage?.databaseQuotaBytes ?: 524288000L
            AdminCard(title = "Supabase Free-Plan Budget") {
                AdminMetricRow("Unique image pairs", (storage?.assetCount ?: summary?.imageAssetCount ?: 0L).toString())
                AdminMetricRow("Image storage", "${formatMb(imgBytes)} / ${formatMb(imgQuota)}")
                LinearProgressIndicator(
                    progress = { (imgBytes.toFloat() / imgQuota.toFloat()).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                )
                AdminMetricRow("Database size", "${formatMb(dbBytes)} / ${formatMb(dbQuota)}")
                LinearProgressIndicator(
                    progress = { (dbBytes.toFloat() / dbQuota.toFloat()).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                )
                AdminMetricRow("Orphan image assets", (storage?.orphanCount ?: summary?.orphanImageCount ?: 0L).toString())
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = { viewModel.selectTab(AdminTab.IMPORT) },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp)
                ) { Text("Import Excel") }
                OutlinedButton(
                    onClick = { viewModel.selectTab(AdminTab.IMAGES) },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp)
                ) { Text("Images") }
            }
        }

        item {
            AdminCard(title = "Recent Activity") {
                val recent = summary?.recentImports.orEmpty()
                if (recent.isEmpty()) {
                    Text("No imports recorded yet.", style = MaterialTheme.typography.bodySmall, color = extendedColors.secondaryText)
                } else {
                    recent.forEach { h ->
                        Text(
                            text = "${h.companyName} • ${h.status} • +${h.addedCount} / ~${h.updatedCount} / -${h.retiredCount}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = h.changeSummary ?: h.originalFilename,
                            style = MaterialTheme.typography.bodySmall,
                            color = extendedColors.secondaryText
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun AdminCompaniesTab(
    uiState: AdminUiState,
    onCreate: (id: String, name: String, active: Boolean) -> Unit,
    onUpdate: (id: String, name: String, active: Boolean) -> Unit,
    onUploadLogo: (AdminCompanySummary, Uri) -> Unit,
    onRemoveLogo: (AdminCompanySummary) -> Unit,
    onExport: (String) -> Unit,
    onImportForCompany: (String) -> Unit
) {
    var showCreate by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<AdminCompanySummary?>(null) }
    var logoTarget by remember { mutableStateOf<AdminCompanySummary?>(null) }
    var confirmRemoveLogo by remember { mutableStateOf<AdminCompanySummary?>(null) }

    val logoPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val target = logoTarget
        if (uri != null && target != null) {
            onUploadLogo(target, uri)
        }
        logoTarget = null
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Button(
                onClick = { showCreate = true },
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Add company")
            }
        }
        items(uiState.companies, key = { it.id }) { company ->
            val logo = CompanyLogoStore.findLogo(
                logos = uiState.companyLogos,
                remoteId = company.id,
                name = company.displayName
            )
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(VoltDexDimens.CardRadius),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, VoltDexThemeTokens.colors.border)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Surface(
                            modifier = Modifier.size(48.dp),
                            shape = RoundedCornerShape(12.dp),
                            color = if (logo != null) Color.White else MaterialTheme.colorScheme.primaryContainer,
                            border = if (logo != null) BorderStroke(1.dp, VoltDexThemeTokens.colors.border) else null
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                if (logo != null) {
                                    CompanyLogoImage(
                                        logo = logo,
                                        contentDescription = "${company.displayName} logo",
                                        cornerRadius = 12.dp,
                                        innerPadding = 4.dp,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                } else {
                                    Text(
                                        text = companyMonogram(company.displayName),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(company.displayName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text(
                                "${company.id} • ${if (company.active) "Active" else "Inactive"}",
                                style = MaterialTheme.typography.bodySmall,
                                color = VoltDexThemeTokens.colors.secondaryText
                            )
                        }
                        IconButton(onClick = { editing = company }) {
                            Icon(Icons.Outlined.Edit, contentDescription = "Edit company")
                        }
                        IconButton(onClick = { onExport(company.id) }) {
                            Icon(Icons.Outlined.FileDownload, contentDescription = "Export XLSX")
                        }
                    }
                    Text(
                        "Active: ${company.activeProductCount} • Retired: ${company.retiredProductCount}",
                        style = MaterialTheme.typography.bodySmall,
                        color = VoltDexThemeTokens.colors.secondaryText
                    )
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        itemVerticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = { onImportForCompany(company.id) },
                            enabled = company.active,
                            shape = RoundedCornerShape(10.dp)
                        ) { Text("Import Excel", maxLines = 1) }
                        OutlinedButton(
                            onClick = {
                                logoTarget = company
                                logoPicker.launch("image/*")
                            },
                            enabled = !uiState.isWorking,
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(Icons.Outlined.Image, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (logo != null) "Change logo" else "Upload logo", maxLines = 1)
                        }
                        if (logo != null) {
                            IconButton(
                                onClick = { confirmRemoveLogo = company },
                                enabled = !uiState.isWorking
                            ) {
                                Icon(
                                    Icons.Outlined.DeleteOutline,
                                    contentDescription = "Remove logo",
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    confirmRemoveLogo?.let { company ->
        AlertDialog(
            onDismissRequest = { confirmRemoveLogo = null },
            title = { Text("Remove company logo?") },
            text = { Text("Remove the logo for '${company.displayName}' for all devices?") },
            confirmButton = {
                Button(
                    onClick = {
                        confirmRemoveLogo = null
                        onRemoveLogo(company)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { confirmRemoveLogo = null }) { Text("Cancel") } }
        )
    }

    if (showCreate) {
        CompanyEditorDialog(
            title = "Create company",
            initialId = "",
            initialName = "",
            initialActive = true,
            idEditable = true,
            onDismiss = { showCreate = false },
            onSave = { id, name, active ->
                showCreate = false
                onCreate(id, name, active)
            }
        )
    }

    editing?.let { c ->
        CompanyEditorDialog(
            title = "Edit ${c.id}",
            initialId = c.id,
            initialName = c.displayName,
            initialActive = c.active,
            idEditable = false,
            onDismiss = { editing = null },
            onSave = { id, name, active ->
                editing = null
                onUpdate(id, name, active)
            }
        )
    }
}

@Composable
private fun AdminProductsTab(uiState: AdminUiState, viewModel: AdminViewModel) {
    var searchDraft by remember { mutableStateOf(uiState.productsSearch) }
    var imageTarget by remember { mutableStateOf<AdminProductItem?>(null) }
    var confirmRemoveImage by remember { mutableStateOf<AdminProductItem?>(null) }
    var showRetireDialog by remember { mutableStateOf(false) }
    var retireReason by remember { mutableStateOf("Discontinued") }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val target = imageTarget
        if (uri != null && target != null) {
            viewModel.uploadSingleImage(target, uri, confirmReplace = target.imageAssetId != null)
        }
        imageTarget = null
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = searchDraft,
                onValueChange = { searchDraft = it },
                label = { Text("Search key, code, name, category") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                trailingIcon = {
                    TextButton(onClick = { viewModel.setProductsFilters(search = searchDraft) }) { Text("Search") }
                }
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    FilterChip(
                        selected = uiState.productsImageFilter == null,
                        onClick = { viewModel.setProductsFilters(hasImage = null) },
                        label = { Text("All") }
                    )
                }
                item {
                    FilterChip(
                        selected = uiState.productsImageFilter == true,
                        onClick = { viewModel.setProductsFilters(hasImage = true) },
                        label = { Text("With image") }
                    )
                }
                item {
                    FilterChip(
                        selected = uiState.productsImageFilter == false,
                        onClick = { viewModel.setProductsFilters(hasImage = false) },
                        label = { Text("Without image") }
                    )
                }
                items(uiState.companies, key = { it.id }) { c ->
                    FilterChip(
                        selected = uiState.productsCompanyFilter == c.id,
                        onClick = {
                            viewModel.setProductsFilters(companyId = if (uiState.productsCompanyFilter == c.id) null else c.id)
                        },
                        label = { Text(c.displayName) }
                    )
                }
            }

            if (uiState.selectedProductIds.isNotEmpty()) {
                val distinctCompanies = uiState.products.filter { it.id in uiState.selectedProductIds }.map { it.companyId }.distinct()
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${uiState.selectedProductIds.size} selected", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                    Button(
                        onClick = { showRetireDialog = true },
                        enabled = distinctCompanies.size == 1,
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                        shape = RoundedCornerShape(8.dp)
                    ) { Text("Retire") }
                    TextButton(onClick = { viewModel.selectTab(AdminTab.IMAGES) }) { Text("Assign shared image") }
                    TextButton(onClick = viewModel::clearProductSelection) { Text("Clear") }
                }
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(uiState.products, key = { it.id }) { item ->
                val selected = item.id in uiState.selectedProductIds
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, if (selected) MaterialTheme.colorScheme.primary else VoltDexThemeTokens.colors.border)
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(checked = selected, onCheckedChange = { viewModel.toggleProductSelection(item.id) })
                        Column(modifier = Modifier.weight(1f)) {
                            Text(item.productName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Text(
                                "${item.companyName} • ${item.variantKey} • ${PriceFormatter.formatPaiseToInr(item.priceInr.movePointRight(2).setScale(0, RoundingMode.HALF_UP).toLong())}",
                                style = MaterialTheme.typography.bodySmall,
                                color = VoltDexThemeTokens.colors.secondaryText
                            )
                            Text(
                                if (item.imageAssetId != null) "Image v${item.imageVersion}" else "No image",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (item.imageAssetId != null) VoltDexThemeTokens.colors.price else VoltDexThemeTokens.colors.secondaryText
                            )
                        }
                        IconButton(onClick = {
                            imageTarget = item
                            imagePicker.launch("image/*")
                        }) {
                            Icon(Icons.Outlined.Image, contentDescription = "Upload/replace image")
                        }
                        if (item.imageAssetId != null) {
                            IconButton(onClick = { confirmRemoveImage = item }) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = "Remove image", tint = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }
    }

    confirmRemoveImage?.let { item ->
        AlertDialog(
            onDismissRequest = { confirmRemoveImage = null },
            title = { Text("Remove product image?") },
            text = { Text("Remove the assigned image from '${item.variantKey}'? Other variants sharing this asset will not be affected.") },
            confirmButton = {
                Button(
                    onClick = {
                        confirmRemoveImage = null
                        viewModel.removeSingleImage(item)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { confirmRemoveImage = null }) { Text("Cancel") } }
        )
    }

    if (showRetireDialog) {
        val companyId = uiState.products.firstOrNull { it.id in uiState.selectedProductIds }?.companyId
        AlertDialog(
            onDismissRequest = { showRetireDialog = false },
            title = { Text("Confirm product retirement") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Soft-retire ${uiState.selectedProductIds.size} selected variant(s)? Devices will mark them unavailable on next sync.")
                    OutlinedTextField(
                        value = retireReason,
                        onValueChange = { retireReason = it },
                        label = { Text("Reason") },
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showRetireDialog = false
                        if (companyId != null) viewModel.retireSelectedProducts(companyId, retireReason)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) { Text("Confirm retire") }
            },
            dismissButton = { TextButton(onClick = { showRetireDialog = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun AdminHistoryTab(uiState: AdminUiState, viewModel: AdminViewModel) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    FilterChip(
                        selected = uiState.historyCompanyFilter == null,
                        onClick = { viewModel.loadHistory(null) },
                        label = { Text("All companies") }
                    )
                }
                items(uiState.companies, key = { it.id }) { c ->
                    FilterChip(
                        selected = uiState.historyCompanyFilter == c.id,
                        onClick = { viewModel.loadHistory(c.id) },
                        label = { Text(c.displayName) }
                    )
                }
            }
        }
        items(uiState.history, key = { it.id }) { h ->
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, VoltDexThemeTokens.colors.border)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        "${h.companyName} • ${h.status}" + (h.catalogueVersion?.let { " (v$it)" } ?: ""),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(h.changeSummary ?: h.originalFilename, style = MaterialTheme.typography.bodySmall)
                    Text(
                        "Added: ${h.addedCount} • Updated: ${h.updatedCount} • Unchanged: ${h.unchangedCount} • Retired: ${h.retiredCount}",
                        style = MaterialTheme.typography.labelSmall,
                        color = VoltDexThemeTokens.colors.secondaryText
                    )
                }
            }
        }
    }
}

@Composable
internal fun AdminCard(title: String, content: @Composable () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(VoltDexDimens.CardRadius),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, VoltDexThemeTokens.colors.border)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            HorizontalDivider(color = VoltDexThemeTokens.colors.border)
            Spacer(Modifier.height(2.dp))
            content()
        }
    }
}

@Composable
internal fun AdminMetricRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = VoltDexThemeTokens.colors.secondaryText)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun CompanyEditorDialog(
    title: String,
    initialId: String,
    initialName: String,
    initialActive: Boolean,
    idEditable: Boolean,
    onDismiss: () -> Unit,
    onSave: (String, String, Boolean) -> Unit
) {
    var id by remember { mutableStateOf(initialId) }
    var name by remember { mutableStateOf(initialName) }
    var active by remember { mutableStateOf(initialActive) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (idEditable) {
                    OutlinedTextField(
                        value = id,
                        onValueChange = { id = it.lowercase() },
                        label = { Text("Company ID (slug, e.g. voltline-demo)") },
                        singleLine = true
                    )
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Display name") },
                    singleLine = true
                )
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { active = !active },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Active")
                    Switch(checked = active, onCheckedChange = { active = it })
                }
            }
        },
        confirmButton = {
            Button(onClick = { onSave(id, name, active) }) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

internal fun formatMb(bytes: Long): String = "%.2f MB".format(bytes / (1024.0 * 1024.0))
