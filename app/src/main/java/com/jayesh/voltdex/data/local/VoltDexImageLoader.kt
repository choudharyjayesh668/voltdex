package com.jayesh.voltdex.data.local

import android.content.Context
import coil.ImageLoader
import coil.disk.DiskCache
import coil.memory.MemoryCache
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Shared singleton Coil [ImageLoader] configured with bounded memory and disk caches,
 * automatic downsampling, and short timeouts for future remote image URLs.
 *
 * Local demo illustrations are loaded from Android resources (`@DrawableRes`) and
 * never trigger network requests.
 */
object VoltDexImageLoader {
    const val MEMORY_CACHE_MAX_SIZE_PERCENT = 0.15
    const val DISK_CACHE_MAX_SIZE_BYTES = 40L * 1024L * 1024L // 40 MB
    const val DISK_CACHE_DIR_NAME = "voltdex_image_cache"

    @Volatile
    private var INSTANCE: ImageLoader? = null

    fun getInstance(context: Context): ImageLoader {
        return INSTANCE ?: synchronized(this) {
            INSTANCE ?: buildImageLoader(context.applicationContext).also { INSTANCE = it }
        }
    }

    private fun buildImageLoader(appContext: Context): ImageLoader {
        val httpClient = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .writeTimeout(5, TimeUnit.SECONDS)
            .build()

        return ImageLoader.Builder(appContext)
            .memoryCache {
                MemoryCache.Builder(appContext)
                    .maxSizePercent(MEMORY_CACHE_MAX_SIZE_PERCENT)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(File(appContext.cacheDir, DISK_CACHE_DIR_NAME))
                    .maxSizeBytes(DISK_CACHE_MAX_SIZE_BYTES)
                    .build()
            }
            .okHttpClient(httpClient)
            .respectCacheHeaders(true)
            .allowHardware(true)
            .crossfade(150)
            .build()
    }
}
