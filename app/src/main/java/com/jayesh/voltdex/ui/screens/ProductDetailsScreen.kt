package com.jayesh.voltdex.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.ZoomIn
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jayesh.voltdex.BuildConfig
import com.jayesh.voltdex.data.local.DemoImageCatalog
import com.jayesh.voltdex.domain.model.ProductDetail
import com.jayesh.voltdex.ui.components.DemoDataBadge
import com.jayesh.voltdex.ui.components.ErrorStateView
import com.jayesh.voltdex.ui.components.FullscreenImagePreviewDialog
import com.jayesh.voltdex.ui.components.LoadingStateView
import com.jayesh.voltdex.ui.components.ProductThumbnail
import com.jayesh.voltdex.ui.components.categoryIconFor
import com.jayesh.voltdex.ui.theme.VoltDexDimens
import com.jayesh.voltdex.ui.theme.VoltDexThemeTokens
import com.jayesh.voltdex.utils.PriceFormatter
import com.jayesh.voltdex.utils.ProductImageResolver
import com.jayesh.voltdex.utils.ResolvedImageSource
import com.jayesh.voltdex.viewmodel.ProductDetailsUiState
import kotlinx.coroutines.launch

@Composable
fun ProductDetailsScreen(
    uiState: ProductDetailsUiState,
    onBack: () -> Unit,
    onToggleFavourite: () -> Unit,
    onBuildShareText: () -> String?,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()

    val canShare = uiState.detail?.isAvailable == true

    val copyToClipboard: () -> Unit = {
        val text = if (canShare) onBuildShareText() else null
        if (text != null) {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("VoltDex Product", text))
            coroutineScope.launch {
                snackbarHostState.showSnackbar("Product details copied to clipboard")
            }
        }
    }

    val shareDetails: () -> Unit = {
        val text = if (canShare) onBuildShareText() else null
        if (text != null) {
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, uiState.detail?.product?.productName ?: "VoltDex Product")
                putExtra(Intent.EXTRA_TEXT, text)
            }
            val chooser = Intent.createChooser(sendIntent, "Share product details")
            context.startActivity(chooser)
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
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

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onToggleFavourite,
                        enabled = uiState.detail != null,
                        modifier = Modifier.size(VoltDexDimens.MinTouchTarget)
                    ) {
                        Icon(
                            imageVector = if (uiState.isFavourite) {
                                Icons.Filled.Bookmark
                            } else {
                                Icons.Outlined.BookmarkBorder
                            },
                            contentDescription = if (uiState.isFavourite) {
                                "Remove from saved"
                            } else {
                                "Save product"
                            },
                            tint = if (uiState.isFavourite) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onBackground
                            }
                        )
                    }

                    IconButton(
                        onClick = shareDetails,
                        enabled = canShare,
                        modifier = Modifier.size(VoltDexDimens.MinTouchTarget)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Share,
                            contentDescription = "Share product details",
                            tint = if (canShare) {
                                MaterialTheme.colorScheme.onBackground
                            } else {
                                VoltDexThemeTokens.colors.secondaryText.copy(alpha = 0.4f)
                            }
                        )
                    }
                }
            }
        },
        bottomBar = {
            if (uiState.detail != null) {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(
                        width = VoltDexDimens.BorderWidth,
                        color = VoltDexThemeTokens.colors.border
                    )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                horizontal = VoltDexDimens.ScreenHorizontalPadding,
                                vertical = 12.dp
                            ),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        OutlinedButton(
                            onClick = copyToClipboard,
                            enabled = canShare,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.ContentCopy,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.size(8.dp))
                            Text("Copy details")
                        }

                        Button(
                            onClick = shareDetails,
                            enabled = canShare,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Share,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.size(8.dp))
                            Text("Share")
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        when {
            uiState.isLoading -> {
                LoadingStateView(
                    message = "Loading product details...",
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                )
            }

            uiState.errorMessage != null || uiState.detail == null -> {
                ErrorStateView(
                    message = uiState.errorMessage ?: "Product details unavailable.",
                    onRetry = onRetry,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                )
            }

            else -> {
                ProductDetailBody(
                    detail = uiState.detail,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                )
            }
        }
    }
}

@Composable
private fun ProductDetailBody(
    detail: ProductDetail,
    modifier: Modifier = Modifier
) {
    val product = detail.product
    val extendedColors = VoltDexThemeTokens.colors
    var showFullscreenPreview by remember { mutableStateOf(false) }

    val resolvedImage = remember(
        product.id,
        product.thumbnailUrl,
        product.imageUrl,
        product.imageVersion,
        product.category,
        product.priceType
    ) {
        ProductImageResolver.resolveFullImage(
            product = product,
            backendBaseUrl = BuildConfig.BACKEND_BASE_URL,
            allowLocalHttp = BuildConfig.ALLOW_LOCAL_HTTP,
            demoKeyProvider = DemoImageCatalog::fallbackKeyForDemoProduct
        )
    }
    val hasPreviewableImage = when (resolvedImage) {
        is ResolvedImageSource.Remote -> true
        is ResolvedImageSource.DemoAsset -> DemoImageCatalog.drawableForKey(resolvedImage.key) != null
        else -> false
    }

    val specifications = remember(detail) {
        buildList {
            addIfAvailable("Category", product.category)
            addIfAvailable("Series", product.series)
            addIfAvailable("Colour", product.colour)
            addIfAvailable("Current rating", product.currentRating)
            addIfAvailable("Voltage", product.voltage)
            product.moduleCount?.takeIf { it > 0 }?.let { add("Module count" to "${it}M") }
            if (product.packingQuantity > 0) {
                val unitPart = product.unit.takeIf { it.isNotBlank() }?.let { " $it" }.orEmpty()
                add("Packing quantity" to "${product.packingQuantity}$unitPart")
            }
            addIfAvailable("Unit", product.unit)
            addIfAvailable("Price list effective date", detail.priceListEffectiveDate)
        }
    }

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(
                horizontal = VoltDexDimens.ScreenHorizontalPadding,
                vertical = 8.dp
            ),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        if (!detail.isAvailable) {
            DemoDataBadge(
                text = "Unavailable • This product is no longer active in the catalogue"
            )
        } else if (detail.isDemoData) {
            DemoDataBadge(
                text = if (product.isDemo) {
                    "Demo Data • Synthetic price & illustration for reference"
                } else {
                    "Demo Price • Backend preview catalogue"
                }
            )
        }

        // Product Image Section: 196dp centered preview when image exists,
        // or compact category icon without wasting vertical space when missing.
        if (hasPreviewableImage) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .clickable { showFullscreenPreview = true },
                    contentAlignment = Alignment.BottomEnd
                ) {
                    ProductThumbnail(
                        product = product,
                        size = 196.dp,
                        cornerRadius = VoltDexDimens.CardRadius,
                        innerPadding = 12.dp,
                        preferFullImage = true
                    )
                    Surface(
                        modifier = Modifier.padding(8.dp),
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                        border = BorderStroke(1.dp, extendedColors.border)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.ZoomIn,
                                contentDescription = "Tap to enlarge image",
                                tint = extendedColors.secondaryText,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = "Zoom",
                                style = MaterialTheme.typography.labelSmall,
                                color = extendedColors.secondaryText
                            )
                        }
                    }
                }
                if (product.isDemo) {
                    Text(
                        text = "Representative demo illustration • Not an exact SKU photo",
                        style = MaterialTheme.typography.labelSmall,
                        color = extendedColors.secondaryText
                    )
                }
            }
        } else {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                border = BorderStroke(VoltDexDimens.BorderWidth, extendedColors.border)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = categoryIconFor(product.category),
                        contentDescription = product.category,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = "No product image available for this item",
                        style = MaterialTheme.typography.bodySmall,
                        color = extendedColors.secondaryText
                    )
                }
            }
        }

        // Primary Summary Card
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(VoltDexDimens.CardRadius),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(VoltDexDimens.BorderWidth, extendedColors.border)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(VoltDexDimens.CardPadding),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = product.companyName.uppercase(),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = product.productName,
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (product.productCode.isNotBlank()) {
                    Text(
                        text = "Code: ${product.productCode}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = extendedColors.secondaryText
                    )
                }

                Spacer(modifier = Modifier.height(4.dp))
                HorizontalDivider(color = extendedColors.border)
                Spacer(modifier = Modifier.height(4.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(
                            text = product.priceType,
                            style = MaterialTheme.typography.labelMedium,
                            color = extendedColors.secondaryText
                        )
                        Text(
                            text = PriceFormatter.formatPaiseToInr(product.pricePaise),
                            style = MaterialTheme.typography.headlineSmall.copy(
                                fontSize = 24.sp,
                                fontWeight = FontWeight.Bold
                            ),
                            color = extendedColors.price
                        )
                    }
                    if (product.unit.isNotBlank()) {
                        Text(
                            text = "per ${product.unit}",
                            style = MaterialTheme.typography.bodySmall,
                            color = extendedColors.secondaryText
                        )
                    }
                }
            }
        }

        // Specifications Section
        if (specifications.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Specifications",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(VoltDexDimens.CardRadius),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(VoltDexDimens.BorderWidth, extendedColors.border)
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        specifications.forEachIndexed { index, (label, value) ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(
                                        horizontal = VoltDexDimens.CardPadding,
                                        vertical = 12.dp
                                    ),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.Top
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = extendedColors.secondaryText,
                                    modifier = Modifier.weight(0.45f)
                                )
                                Text(
                                    text = value,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(0.55f)
                                )
                            }
                            if (index < specifications.lastIndex) {
                                HorizontalDivider(
                                    color = extendedColors.border,
                                    modifier = Modifier.padding(horizontal = VoltDexDimens.CardPadding)
                                )
                            }
                        }
                    }
                }
            }
        }

        // Description Section
        val cleanDescription = product.description.trim()
        if (cleanDescription.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Description",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(VoltDexDimens.CardRadius),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(VoltDexDimens.BorderWidth, extendedColors.border)
                ) {
                    Text(
                        text = cleanDescription,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(VoltDexDimens.CardPadding)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
    }

    if (showFullscreenPreview && hasPreviewableImage) {
        FullscreenImagePreviewDialog(
            product = product,
            imageSource = resolvedImage,
            onDismiss = { showFullscreenPreview = false }
        )
    }
}

private fun MutableList<Pair<String, String>>.addIfAvailable(label: String, value: String?) {
    val trimmed = value?.trim().orEmpty()
    if (trimmed.isNotEmpty() && !trimmed.equals("N/A", ignoreCase = true)) {
        add(label to trimmed)
    }
}
