package com.jayesh.voltdex.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.jayesh.voltdex.data.local.CompanyLogoEntry

@Composable
fun CompanyLogoImage(
    logo: CompanyLogoEntry,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 10.dp,
    innerPadding: Dp = 4.dp,
    contentScale: ContentScale = ContentScale.Fit
) {
    val context = LocalContext.current
    val shape = RoundedCornerShape(cornerRadius)
    val request = remember(logo.cacheKey) {
        ImageRequest.Builder(context)
            .data(logo.file)
            .memoryCacheKey(logo.cacheKey)
            .diskCacheKey(logo.cacheKey)
            .crossfade(false)
            .build()
    }
    Box(
        modifier = modifier
            .clip(shape)
            .background(Color.White),
        contentAlignment = Alignment.Center
    ) {
        AsyncImage(
            model = request,
            contentDescription = contentDescription,
            contentScale = contentScale,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .clip(shape)
        )
    }
}
