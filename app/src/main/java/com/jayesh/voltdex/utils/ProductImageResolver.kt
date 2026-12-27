package com.jayesh.voltdex.utils

import com.jayesh.voltdex.domain.model.Product
import java.util.Collections

/**
 * Resolved image source following VoltDex's strict fallback priority:
 * 1. Product-specific remote URL (`http://` or `https://`)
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
        demoKeyProvider: (Product) -> String? = { null },
        failedChecker: (String) -> Boolean = FailedImageTracker::hasFailed
    ): ResolvedImageSource = resolve(
        primaryRef = product.thumbnailUrl,
        secondaryRef = product.imageUrl,
        imageVersion = product.imageVersion,
        product = product,
        demoKeyProvider = demoKeyProvider,
        failedChecker = failedChecker
    )

    /**
     * Resolves the best source for larger Product Details / preview views (prefers `imageUrl`, falls back to `thumbnailUrl`).
     */
    fun resolveFullImage(
        product: Product,
        demoKeyProvider: (Product) -> String? = { null },
        failedChecker: (String) -> Boolean = FailedImageTracker::hasFailed
    ): ResolvedImageSource = resolve(
        primaryRef = product.imageUrl,
        secondaryRef = product.thumbnailUrl,
        imageVersion = product.imageVersion,
        product = product,
        demoKeyProvider = demoKeyProvider,
        failedChecker = failedChecker
    )

    /**
     * Builds a deterministic versioned cache key so replacing a remote image on the backend
     * invalidates stale cached copies once `imageVersion` is incremented.
     */
    fun buildVersionedCacheKey(url: String, imageVersion: Int): String {
        val safeVersion = if (imageVersion > 0) imageVersion else 1
        return "$url#v=$safeVersion"
    }

    /**
     * Appends `v=<imageVersion>` query parameter to remote HTTP(S) URLs if not already present,
     * ensuring CDN and disk caches serve updated assets cleanly.
     */
    fun appendVersionQueryIfNeeded(url: String, imageVersion: Int): String {
        val safeVersion = if (imageVersion > 0) imageVersion else 1
        if (url.contains("?v=") || url.contains("&v=")) return url
        val separator = if (url.contains('?')) '&' else '?'
        return "$url${separator}v=$safeVersion"
    }

    private fun resolve(
        primaryRef: String?,
        secondaryRef: String?,
        imageVersion: Int,
        product: Product,
        demoKeyProvider: (Product) -> String?,
        failedChecker: (String) -> Boolean
    ): ResolvedImageSource {
        // Priority 1: Product-specific remote URL
        val remoteCandidate = listOfNotNull(primaryRef?.trim(), secondaryRef?.trim())
            .firstOrNull { isValidRemoteUrl(it) }
        if (remoteCandidate != null) {
            val cacheKey = buildVersionedCacheKey(remoteCandidate, imageVersion)
            if (!failedChecker(cacheKey)) {
                return ResolvedImageSource.Remote(
                    url = appendVersionQueryIfNeeded(remoteCandidate, imageVersion),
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
        // (Only invoked when both image columns are null AND caller supplies a demoKeyProvider.)
        if (product.isDemoData && primaryRef.isNullOrBlank() && secondaryRef.isNullOrBlank()) {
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

    internal fun isValidRemoteUrl(raw: String): Boolean {
        if (raw.isBlank()) return false
        val lower = raw.lowercase()
        if (!lower.startsWith("https://") && !lower.startsWith("http://")) return false
        val afterScheme = raw.substringAfter("://", "")
        if (afterScheme.isBlank() || afterScheme.contains(' ')) return false
        val host = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
        return host.isNotBlank() && host.contains('.')
    }
}
