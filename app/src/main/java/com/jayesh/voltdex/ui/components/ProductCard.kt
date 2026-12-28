package com.jayesh.voltdex.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jayesh.voltdex.domain.model.Product
import com.jayesh.voltdex.ui.theme.VoltDexDimens
import com.jayesh.voltdex.ui.theme.VoltDexThemeTokens
import com.jayesh.voltdex.utils.PriceFormatter

@Composable
fun ProductCard(
    product: Product,
    isFavourite: Boolean,
    onClick: () -> Unit,
    onToggleFavourite: () -> Unit,
    modifier: Modifier = Modifier
) {
    val extendedColors = VoltDexThemeTokens.colors
    val colourText = product.colour.takeIf { it.isNotBlank() && !it.equals("N/A", ignoreCase = true) }
    val metadataLine = buildString {
        append(product.productCode)
        if (colourText != null) {
            append(" • ")
            append(colourText)
        }
        if (!product.isAvailable) {
            append(" • Unavailable")
        }
    }

    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(VoltDexDimens.CardRadius),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(VoltDexDimens.BorderWidth, extendedColors.border),
        shadowElevation = 0.dp,
        tonalElevation = 0.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = 12.dp,
                    top = 12.dp,
                    end = 8.dp,
                    bottom = 12.dp
                ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Left: Fixed 52dp x 52dp product thumbnail (prevents layout shift while loading)
            ProductThumbnail(
                product = product,
                size = 52.dp,
                cornerRadius = 10.dp,
                innerPadding = 4.dp
            )

            Spacer(modifier = Modifier.width(12.dp))

            // Centre: Company, product name, product code & colour variant
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = product.companyName.uppercase(),
                    style = MaterialTheme.typography.labelMedium,
                    color = extendedColors.secondaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Text(
                    text = product.productName,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                Spacer(modifier = Modifier.height(1.dp))

                Text(
                    text = metadataLine,
                    style = MaterialTheme.typography.bodySmall,
                    color = extendedColors.secondaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            // Right: Bookmark action + price + price type
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                IconButton(
                    onClick = onToggleFavourite,
                    modifier = Modifier.size(VoltDexDimens.MinTouchTarget)
                ) {
                    Icon(
                        imageVector = if (isFavourite) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
                        contentDescription = if (isFavourite) {
                            "Remove ${product.productName} from saved"
                        } else {
                            "Save ${product.productName}"
                        },
                        tint = if (isFavourite) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            extendedColors.secondaryText
                        }
                    )
                }

                Column(
                    modifier = Modifier.padding(end = 6.dp),
                    horizontalAlignment = Alignment.End
                ) {
                    Text(
                        text = if (product.isAvailable) {
                            PriceFormatter.formatPaiseToInr(product.pricePaise)
                        } else {
                            "Unavailable"
                        },
                        style = if (product.isAvailable) {
                            MaterialTheme.typography.titleLarge
                        } else {
                            MaterialTheme.typography.labelLarge
                        },
                        color = if (product.isAvailable) {
                            extendedColors.price
                        } else {
                            extendedColors.secondaryText
                        },
                        textAlign = TextAlign.End,
                        maxLines = 1
                    )
                    Text(
                        text = if (product.isAvailable) product.priceType else "Discontinued",
                        style = MaterialTheme.typography.labelSmall,
                        color = extendedColors.secondaryText,
                        textAlign = TextAlign.End,
                        maxLines = 1
                    )
                }
            }
        }
    }
}
