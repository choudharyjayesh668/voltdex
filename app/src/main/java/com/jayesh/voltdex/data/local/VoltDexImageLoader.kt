package com.jayesh.voltdex.data.local

import android.content.Context
import coil.ImageLoader
import coil.annotation.ExperimentalCoilApi
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.jayesh.voltdex.data.supabase.SupabaseConfig
import com.jayesh.voltdex.data.supabase.SupabaseSessionManager
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Shared singleton Coil [ImageLoader] configured with bounded memory and disk caches,
 * authenticated private Supabase Storage headers restricted strictly to the configured
 * Supabase origin and `/storage/v1/object/authenticated/` path, and no redirects so
 * tokens are never forwarded to untrusted URLs.
 */
object VoltDexImageLoader {
    const val MEMORY_CACHE_MAX_SIZE_PERCENT = 0.15
    const val DISK_CACHE_MAX_SIZE_BYTES = 40L * 1024L * 1024L // 40 MB
    const val DISK_CACHE_DIR_NAME = "voltdex_image_cache"

    @Volatile
    private var INSTANCE: ImageLoader? = null

    @Volatile
    private var sessionManagerRef: SupabaseSessionManager? = null

    fun attachSessionManager(manager: SupabaseSessionManager) {
        sessionManagerRef = manager
    }

    fun getInstance(context: Context): ImageLoader {
        return INSTANCE ?: synchronized(this) {
            INSTANCE ?: buildImageLoader(context.applicationContext).also { INSTANCE = it }
        }
    }

    @OptIn(ExperimentalCoilApi::class)
    fun clearCaches(context: Context) {
        val loader = INSTANCE ?: getInstance(context.applicationContext)
        loader.memoryCache?.clear()
        loader.diskCache?.clear()
    }

    private fun buildImageLoader(appContext: Context): ImageLoader {
        val httpClient = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .writeTimeout(5, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .addInterceptor { chain ->
                val request = chain.request()
                val mgr = sessionManagerRef
                val validCfg = mgr?.validConfig
                if (validCfg != null &&
                    SupabaseConfig.isSameOrigin(validCfg.baseUrl, request.url) &&
                    request.url.encodedPath.startsWith("/storage/v1/object/authenticated/")
                ) {
                    val token = runCatching {
                        runBlocking { mgr.getValidAccessToken() }
                    }.getOrNull()
                    if (!token.isNullOrBlank()) {
                        val authedRequest = request.newBuilder()
                            .header("apikey", validCfg.publishableKey)
                            .header("Authorization", "Bearer $token")
                            .build()
                        return@addInterceptor chain.proceed(authedRequest)
                    }
                }
                chain.proceed(request)
            }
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
            .respectCacheHeaders(false) // Private Storage uses authenticated GET with stable versioned keys.
            .allowHardware(true)
            .crossfade(150)
            .build()
    }
}
