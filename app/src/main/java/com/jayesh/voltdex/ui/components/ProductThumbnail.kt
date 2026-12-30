package com.jayesh.voltdex.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ElectricalServices
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Size
import com.jayesh.voltdex.BuildConfig
import com.jayesh.voltdex.R
import com.jayesh.voltdex.data.local.DemoImageCatalog
import com.jayesh.voltdex.data.local.VoltDexImageLoader
import com.jayesh.voltdex.domain.model.Product
import com.jayesh.voltdex.ui.theme.VoltDexThemeTokens
import com.jayesh.voltdex.utils.FailedImageTracker
import com.jayesh.voltdex.utils.ProductImageResolver
import com.jayesh.voltdex.utils.ResolvedImageSource

/**
 * Reusable asynchronous product image component with strict fallback priority:
 * 1. Product-specific remote thumbnail/image (versioned cache key)
 * 2. Associated local demonstration illustration (transparent cutout when available)
 * 3. Category-specific vector icon
 * 4. Generic electrical product icon
 *
 * Uses a fixed bounded container so card layouts never shift during loading.
 */
@Composable
fun ProductThumbnail(
    product: Product,
    modifier: Modifier = Modifier,
    size: Dp = 52.dp,
    cornerRadius: Dp = 10.dp,
    innerPadding: Dp = 4.dp,
    preferFullImage: Boolean = false,
    overrideContainerColor: Color? = null,
    showBorder: Boolean = true
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val imageLoader = remember(context) { VoltDexImageLoader.getInstance(context) }
    val sizePx = remember(size, density) { with(density) { size.roundToPx().coerceAtLeast(1) } }
    val extendedColors = VoltDexThemeTokens.colors

    val resolvedSource = remember(
        product.id,
        product.thumbnailUrl,
        product.imageUrl,
        product.imageVersion,
        product.category,
        product.priceType,
        preferFullImage
    ) {
        if (preferFullImage) {
            ProductImageResolver.resolveFullImage(
                product = product,
                backendBaseUrl = BuildConfig.BACKEND_BASE_URL,
                allowLocalHttp = BuildConfig.ALLOW_LOCAL_HTTP,
                demoKeyProvider = DemoImageCatalog::fallbackKeyForDemoProduct
            )
        } else {
            ProductImageResolver.resolveThumbnail(
                product = product,
                backendBaseUrl = BuildConfig.BACKEND_BASE_URL,
                allowLocalHttp = BuildConfig.ALLOW_LOCAL_HTTP,
                demoKeyProvider = DemoImageCatalog::fallbackKeyForDemoProduct
            )
        }
    }

    var remoteLoadFailed by remember(resolvedSource) { mutableStateOf(false) }

    val transparentDemoDrawable = if (resolvedSource is ResolvedImageSource.DemoAsset) {
        transparentCutoutForDemo(resolvedSource.key, product.colour)
    } else {
        null
    }

    val hasOpaqueRasterImage = when {
        transparentDemoDrawable != null -> false
        resolvedSource is ResolvedImageSource.Remote -> !remoteLoadFailed
        resolvedSource is ResolvedImageSource.DemoAsset -> DemoImageCatalog.drawableForKey(resolvedSource.key) != null
        else -> false
    }

    val containerColor = when {
        overrideContainerColor != null && !hasOpaqueRasterImage -> overrideContainerColor
        hasOpaqueRasterImage -> Color.White
        overrideContainerColor != null -> overrideContainerColor
        else -> MaterialTheme.colorScheme.surfaceVariant
    }

    Surface(
        modifier = modifier.size(size),
        shape = RoundedCornerShape(cornerRadius),
        color = containerColor,
        border = if (showBorder) BorderStroke(1.dp, extendedColors.border) else null,
        shadowElevation = 0.dp,
        tonalElevation = 0.dp
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .clip(RoundedCornerShape((cornerRadius - 2.dp).coerceAtLeast(4.dp))),
            contentAlignment = Alignment.Center
        ) {
            when {
                resolvedSource is ResolvedImageSource.Remote && !remoteLoadFailed -> {
                    val request = remember(resolvedSource.url, resolvedSource.cacheKey, sizePx) {
                        ImageRequest.Builder(context)
                            .data(resolvedSource.url)
                            .memoryCacheKey(resolvedSource.cacheKey)
                            .diskCacheKey(resolvedSource.cacheKey)
                            .size(Size(sizePx, sizePx))
                            .allowHardware(true)
                            .allowRgb565(!preferFullImage)
                            .crossfade(150)
                            .build()
                    }
                    AsyncImage(
                        model = request,
                        imageLoader = imageLoader,
                        contentDescription = product.productName,
                        contentScale = ContentScale.Fit,
                        onError = {
                            FailedImageTracker.markFailed(resolvedSource.cacheKey)
                            remoteLoadFailed = true
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                }

                transparentDemoDrawable != null -> {
                    val request = remember(transparentDemoDrawable, sizePx, preferFullImage) {
                        ImageRequest.Builder(context)
                            .data(transparentDemoDrawable)
                            .size(Size(sizePx, sizePx))
                            .allowHardware(true)
                            .crossfade(false)
                            .build()
                    }
                    AsyncImage(
                        model = request,
                        imageLoader = imageLoader,
                        contentDescription = "${product.category} illustration",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                resolvedSource is ResolvedImageSource.DemoAsset -> {
                    val drawableRes = DemoImageCatalog.drawableForKey(resolvedSource.key)
                    if (drawableRes != null) {
                        val request = remember(drawableRes, sizePx, preferFullImage) {
                            ImageRequest.Builder(context)
                                .data(drawableRes)
                                .size(Size(sizePx, sizePx))
                                .allowHardware(true)
                                .allowRgb565(!preferFullImage)
                                .crossfade(false)
                                .build()
                        }
                        AsyncImage(
                            model = request,
                            imageLoader = imageLoader,
                            contentDescription = "${product.category} demo illustration",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        FallbackCategoryIcon(
                            category = product.category,
                            size = size
                        )
                    }
                }

                resolvedSource is ResolvedImageSource.CategoryFallback -> {
                    FallbackCategoryIcon(
                        category = resolvedSource.category,
                        size = size
                    )
                }

                else -> {
                    Icon(
                        imageVector = Icons.Outlined.ElectricalServices,
                        contentDescription = "Electrical product",
                        tint = extendedColors.secondaryText,
                        modifier = Modifier
                            .size((size * 0.48f).coerceIn(22.dp, 56.dp))
                            .background(Color.Transparent)
                    )
                }
            }
        }
    }
}

private fun transparentCutoutForDemo(key: String, colour: String): Int? = when (key) {
    DemoImageCatalog.KEY_SWITCH -> R.drawable.featured_switch
    DemoImageCatalog.KEY_LED_BULB -> R.drawable.featured_led_bulb
    DemoImageCatalog.KEY_MCB -> R.drawable.featured_mcb
    DemoImageCatalog.KEY_WIRE -> if (colour.equals("Blue", ignoreCase = true)) {
        R.drawable.featured_wire_blue
    } else {
        R.drawable.featured_wire_red
    }
    else -> null
}

@Composable
private fun FallbackCategoryIcon(
    category: String,
    size: Dp
) {
    Icon(
        imageVector = categoryIconFor(category),
        contentDescription = category,
        tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
        modifier = Modifier.size((size * 0.48f).coerceIn(22.dp, 56.dp))
    )
}
