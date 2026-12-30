package com.jayesh.voltdex.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.text.font.FontWeight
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
    val formattedPrice = if (product.isAvailable) {
        PriceFormatter.formatPaiseToInr(product.pricePaise).removeSuffix(".00")
    } else {
        "Unavailable"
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
                .padding(start = 10.dp, top = 10.dp, end = 4.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ProductThumbnail(
                product = product,
                size = 58.dp,
                cornerRadius = 11.dp,
                innerPadding = 4.dp,
                overrideContainerColor = extendedColors.thumbnailContainer,
                showBorder = false
            )

            Spacer(modifier = Modifier.width(12.dp))

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = product.companyName,
                    style = MaterialTheme.typography.bodySmall,
                    color = extendedColors.secondaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Text(
                    text = product.productName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                if (!product.isAvailable) {
                    Text(
                        text = "Discontinued",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 1
                    )
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = formattedPrice,
                    style = if (product.isAvailable) {
                        MaterialTheme.typography.titleLarge
                    } else {
                        MaterialTheme.typography.labelLarge
                    },
                    fontWeight = FontWeight.Bold,
                    color = if (product.isAvailable) {
                        extendedColors.price
                    } else {
                        extendedColors.secondaryText
                    },
                    textAlign = TextAlign.End,
                    maxLines = 1
                )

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
                            extendedColors.price
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        modifier = Modifier.size(23.dp)
                    )
                }
            }
        }
    }
}
