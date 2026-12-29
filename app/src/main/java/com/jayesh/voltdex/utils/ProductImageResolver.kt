package com.jayesh.voltdex.utils

import com.jayesh.voltdex.data.remote.BackendUrlConfig
import com.jayesh.voltdex.domain.model.Product
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.Collections

/**
 * Resolved image source following VoltDex's strict fallback priority:
 * 1. Product-specific remote URL matching the configured backend origin
 * 2. Local demonstration asset (`demo://<key>`)
 * 3. Category-specific vector fallback icon
 * 4. Generic electrical product fallback icon
 */
sealed interface ResolvedImageSource {
    data class Remote(
        val url: String,
        val cacheKey: String,
        val version: Int
    ) : ResolvedImageSource

    data class DemoAsset(
        val key: String
    ) : ResolvedImageSource

    data class CategoryFallback(
        val category: String
    ) : ResolvedImageSource

    data object GenericFallback : ResolvedImageSource
}

/**
 * Bounded in-memory tracker that prevents repeatedly requesting broken remote URLs
 * during fast scrolling. Keyed by versioned cacheKey so a bumped imageVersion retries cleanly.
 */
object FailedImageTracker {
    private const val MAX_ENTRIES = 256
    private val failedKeys: MutableSet<String> = Collections.synchronizedSet(
        Collections.newSetFromMap(
            object : LinkedHashMap<String, Boolean>(MAX_ENTRIES, 0.75f, true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?): Boolean {
                    return size > MAX_ENTRIES
                }
            }
        )
    )

    fun markFailed(cacheKey: String) {
        failedKeys.add(cacheKey)
    }

    fun hasFailed(cacheKey: String): Boolean = failedKeys.contains(cacheKey)

    fun clear() {
        failedKeys.clear()
    }
}

object ProductImageResolver {
    const val DEMO_SCHEME = "demo://"
    const val STORAGE_SCHEME = "storage://"
    const val PRODUCT_IMAGES_BUCKET = "product-images"

    private val knownFallbackCategories = setOf(
        "switches",
        "sockets",
        "wires",
        "mcbs",
        "rccbs",
        "distribution boards",
        "fan regulators",
        "modular plates",
        "led lights",
        "extension boards",
        "bell switches",
        "electrical accessories"
    )

    /**
     * Resolves the best source for compact list thumbnails (prefers `thumbnailUrl`, falls back to `imageUrl`).
     */
    fun resolveThumbnail(
        product: Product,
        backendBaseUrl: String? = null,
        allowLocalHttp: Boolean = false,
        demoKeyProvider: (Product) -> String? = { null },
        failedChecker: (String) -> Boolean = FailedImageTracker::hasFailed
    ): ResolvedImageSource = resolve(
        primaryRef = product.thumbnailUrl,
        secondaryRef = product.imageUrl,
        imageVersion = product.imageVersion,
        product = product,
        backendBaseUrl = backendBaseUrl,
        allowLocalHttp = allowLocalHttp,
        demoKeyProvider = demoKeyProvider,
        failedChecker = failedChecker
    )

    /**
     * Resolves the best source for larger Product Details / preview views (prefers `imageUrl`, falls back to `thumbnailUrl`).
     */
    fun resolveFullImage(
        product: Product,
        backendBaseUrl: String? = null,
        allowLocalHttp: Boolean = false,
        demoKeyProvider: (Product) -> String? = { null },
        failedChecker: (String) -> Boolean = FailedImageTracker::hasFailed
    ): ResolvedImageSource = resolve(
        primaryRef = product.imageUrl,
        secondaryRef = product.thumbnailUrl,
        imageVersion = product.imageVersion,
        product = product,
        backendBaseUrl = backendBaseUrl,
        allowLocalHttp = allowLocalHttp,
        demoKeyProvider = demoKeyProvider,
        failedChecker = failedChecker
    )

    /**
     * Builds a deterministic versioned cache key so replacing a remote image on the backend
     * invalidates stale cached copies once `imageVersion` is incremented, while shared assets
     * with identical resolved URLs reuse a single cache entry.
     */
    fun buildVersionedCacheKey(url: String, imageVersion: Int): String {
        val safeVersion = if (imageVersion > 0) imageVersion else 1
        return "$url#v=$safeVersion"
    }

    /**
     * Appends `v=<imageVersion>` query parameter to remote HTTP(S) URLs if not already present,
     * ensuring CDN and disk caches serve immutable updated assets cleanly.
     */
    fun appendVersionQueryIfNeeded(url: String, imageVersion: Int): String {
        val safeVersion = if (imageVersion > 0) imageVersion else 1
        if (url.contains("?v=") || url.contains("&v=")) return url
        val separator = if (url.contains('?')) '&' else '?'
        return "$url${separator}v=$safeVersion"
    }

    /**
     * Resolves a relative backend path (e.g. `/api/v1/images/<uuid>/thumb?v=2`) or absolute URL
     * against [backendBaseUrl], rejecting unsafe schemes, protocol-relative URLs, cleartext HTTP
     * when disallowed, and unexpected origins.
     */
    fun resolveSafeRemoteUrl(
        rawRef: String,
        backendBaseUrl: String?,
        allowLocalHttp: Boolean
    ): String? {
        val candidate = rawRef.trim()
        if (candidate.isEmpty() || candidate.contains(' ') || candidate.startsWith("//")) return null
        if (candidate.startsWith(DEMO_SCHEME, ignoreCase = true)) return null

        val validatedBase = when (val result = BackendUrlConfig.validate(backendBaseUrl, allowLocalHttp)) {
            is BackendUrlConfig.ValidationResult.Valid -> result.baseUrl
            else -> return null
        }

        val resolved: HttpUrl = when {
            candidate.startsWith(STORAGE_SCHEME, ignoreCase = true) -> {
                val remainder = candidate.substring(STORAGE_SCHEME.length).trimStart('/')
                if (remainder.isEmpty() || remainder.contains("..") || remainder.contains("\\")) return null
                val qIdx = remainder.indexOf('?')
                val pathPart = if (qIdx >= 0) remainder.substring(0, qIdx) else remainder
                val queryPart = if (qIdx >= 0) remainder.substring(qIdx + 1) else null
                val builder = validatedBase.newBuilder()
                    .encodedPath("/storage/v1/object/authenticated/$pathPart")
                    .fragment(null)
                if (!queryPart.isNullOrBlank()) {
                    builder.encodedQuery(queryPart)
                } else {
                    builder.query(null)
                }
                builder.build()
            }
            candidate.startsWith("/") -> {
                val originOnly = validatedBase.newBuilder()
                    .encodedPath("/")
                    .query(null)
                    .fragment(null)
                    .build()
                originOnly.resolve(candidate) ?: return null
            }
            candidate.startsWith("https://", ignoreCase = true) ||
                candidate.startsWith("http://", ignoreCase = true) -> {
                candidate.toHttpUrlOrNull() ?: return null
            }
            else -> return null
        }

        if (resolved.username.isNotEmpty() || resolved.password.isNotEmpty()) return null
        if (!BackendUrlConfig.isSameOrigin(validatedBase, resolved)) return null
        if (resolved.scheme.equals("http", ignoreCase = true) && !allowLocalHttp) return null

        return resolved.toString()
    }

    private fun resolve(
        primaryRef: String?,
        secondaryRef: String?,
        imageVersion: Int,
        product: Product,
        backendBaseUrl: String?,
        allowLocalHttp: Boolean,
        demoKeyProvider: (Product) -> String?,
        failedChecker: (String) -> Boolean
    ): ResolvedImageSource {
        // Priority 1: Product-specific remote URL matching the configured backend origin
        val remoteCandidate = listOfNotNull(primaryRef?.trim(), secondaryRef?.trim())
            .firstNotNullOfOrNull { resolveSafeRemoteUrl(it, backendBaseUrl, allowLocalHttp) }
        if (remoteCandidate != null) {
            val versionedUrl = appendVersionQueryIfNeeded(remoteCandidate, imageVersion)
            // When backend already embeds ?v=<assetVersion>, key by URL alone so shared assets
            // assigned to multiple variants at different times reuse one cached copy.
            val cacheKey = if (remoteCandidate.contains("?v=") || remoteCandidate.contains("&v=")) {
                remoteCandidate
            } else {
                buildVersionedCacheKey(remoteCandidate, imageVersion)
            }
            if (!failedChecker(cacheKey)) {
                return ResolvedImageSource.Remote(
                    url = versionedUrl,
                    cacheKey = cacheKey,
                    version = if (imageVersion > 0) imageVersion else 1
                )
            }
        }

        // Priority 2: Explicit local demo reference on the product row
        val demoCandidate = listOfNotNull(primaryRef?.trim(), secondaryRef?.trim())
            .firstOrNull { it.startsWith(DEMO_SCHEME, ignoreCase = true) }
        if (demoCandidate != null) {
            val key = demoCandidate.substring(DEMO_SCHEME.length).trim()
            if (key.isNotEmpty()) {
                return ResolvedImageSource.DemoAsset(key)
            }
        }

        // Priority 2b: Deterministic demo asset fallback for synthetic products upgraded from v1 DB
        if (product.isDemo && primaryRef.isNullOrBlank() && secondaryRef.isNullOrBlank()) {
            val fallbackDemoKey = demoKeyProvider(product)
            if (!fallbackDemoKey.isNullOrBlank()) {
                return ResolvedImageSource.DemoAsset(fallbackDemoKey)
            }
        }

        // Priority 3: Category-specific vector fallback icon
        val normalizedCategory = product.category.trim().lowercase()
        if (normalizedCategory in knownFallbackCategories) {
            return ResolvedImageSource.CategoryFallback(product.category)
        }

        // Priority 4: Generic electrical product icon
        return ResolvedImageSource.GenericFallback
    }
}
