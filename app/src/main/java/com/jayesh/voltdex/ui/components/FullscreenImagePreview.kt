package com.jayesh.voltdex.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Size
import com.jayesh.voltdex.data.local.DemoImageCatalog
import com.jayesh.voltdex.data.local.VoltDexImageLoader
import com.jayesh.voltdex.domain.model.Product
import com.jayesh.voltdex.ui.theme.VoltDexDimens
import com.jayesh.voltdex.utils.FailedImageTracker
import com.jayesh.voltdex.utils.ResolvedImageSource

/**
 * Fullscreen interactive image preview with pinch-to-zoom, pan, double-tap zoom,
 * close button, and system back dismissal.
 */
@Composable
fun FullscreenImagePreviewDialog(
    product: Product,
    imageSource: ResolvedImageSource,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val imageLoader = remember(context) { VoltDexImageLoader.getInstance(context) }

    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var failed by remember(imageSource) { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onDoubleTap = {
                                if (scale > 1.1f) {
                                    scale = 1f
                                    offset = Offset.Zero
                                } else {
                                    scale = 2.5f
                                }
                            }
                        )
                    }
                    .pointerInput(Unit) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            val newScale = (scale * zoom).coerceIn(1f, 4f)
                            scale = newScale
                            if (newScale > 1f) {
                                val maxOffset = (newScale - 1f) * 500f
                                offset = Offset(
                                    x = (offset.x + pan.x).coerceIn(-maxOffset, maxOffset),
                                    y = (offset.y + pan.y).coerceIn(-maxOffset, maxOffset)
                                )
                            } else {
                                offset = Offset.Zero
                            }
                        }
                    }
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offset.x
                        translationY = offset.y
                    },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .background(Color.White),
                    contentAlignment = Alignment.Center
                ) {
                    when {
                        imageSource is ResolvedImageSource.Remote && !failed -> {
                            val request = remember(imageSource.url, imageSource.cacheKey) {
                                ImageRequest.Builder(context)
                                    .data(imageSource.url)
                                    .memoryCacheKey(imageSource.cacheKey)
                                    .diskCacheKey(imageSource.cacheKey)
                                    .size(Size(1200, 1200))
                                    .crossfade(150)
                                    .build()
                            }
                            AsyncImage(
                                model = request,
                                imageLoader = imageLoader,
                                contentDescription = product.productName,
                                contentScale = ContentScale.Fit,
                                onError = {
                                    FailedImageTracker.markFailed(imageSource.cacheKey)
                                    failed = true
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp)
                            )
                        }

                        imageSource is ResolvedImageSource.DemoAsset -> {
                            val drawableRes = DemoImageCatalog.drawableForKey(imageSource.key)
                            if (drawableRes != null) {
                                val request = remember(drawableRes) {
                                    ImageRequest.Builder(context)
                                        .data(drawableRes)
                                        .size(Size(1200, 1200))
                                        .crossfade(false)
                                        .build()
                                }
                                AsyncImage(
                                    model = request,
                                    imageLoader = imageLoader,
                                    contentDescription = "${product.category} demo illustration",
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp)
                                )
                            } else {
                                onDismiss()
                            }
                        }

                        else -> onDismiss()
                    }
                }
            }

            // Top overlay bar with title and close button
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 12.dp, end = 8.dp)
                ) {
                    Text(
                        text = product.productName,
                        style = MaterialTheme.typography.titleSmall,
                        color = Color.White,
                        maxLines = 1
                    )
                    if (product.isDemoData) {
                        Text(
                            text = "Demo illustration • Not an exact SKU photo",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.78f)
                        )
                    }
                }

                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(VoltDexDimens.MinTouchTarget)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Close image preview",
                        tint = Color.White
                    )
                }
            }
        }
    }
}
