package com.jayesh.voltdex

import com.jayesh.voltdex.data.local.DemoImageCatalog
import com.jayesh.voltdex.domain.model.Product
import com.jayesh.voltdex.utils.FailedImageTracker
import com.jayesh.voltdex.utils.ProductImageResolver
import com.jayesh.voltdex.utils.ResolvedImageSource
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProductImageResolverTest {

    @After
    fun tearDown() {
        FailedImageTracker.clear()
    }

    private fun sampleProduct(
        id: Long = 1L,
        category: String = "Switches",
        priceType: String = "DEMO MRP",
        thumbnailUrl: String? = null,
        imageUrl: String? = null,
        imageVersion: Int = 1
    ) = Product(
        id = id,
        companyId = 1L,
        companyName = "Anchor",
        productName = "6A 1-Way Modular Switch",
        productCode = "ANC-SW-1001",
        category = category,
        series = "Roma",
        description = "Demo switch",
        colour = "White",
        currentRating = "6A",
        voltage = "240V",
        moduleCount = 1,
        pricePaise = 8500L,
        priceType = priceType,
        packingQuantity = 20,
        unit = "Pcs",
        lastUpdatedTimestamp = 0L,
        thumbnailUrl = thumbnailUrl,
        imageUrl = imageUrl,
        imageVersion = imageVersion
    )

    @Test
    fun remoteThumbnailTakesPriorityAndIncludesVersionedCacheKey() {
        val product = sampleProduct(
            thumbnailUrl = "https://cdn.example.com/img/sw_thumb.webp",
            imageUrl = "https://cdn.example.com/img/sw_full.webp",
            imageVersion = 3
        )
        val thumb = ProductImageResolver.resolveThumbnail(product)
        val full = ProductImageResolver.resolveFullImage(product)

        assertTrue(thumb is ResolvedImageSource.Remote)
        thumb as ResolvedImageSource.Remote
        assertEquals("https://cdn.example.com/img/sw_thumb.webp?v=3", thumb.url)
        assertEquals("https://cdn.example.com/img/sw_thumb.webp#v=3", thumb.cacheKey)

        assertTrue(full is ResolvedImageSource.Remote)
        full as ResolvedImageSource.Remote
        assertEquals("https://cdn.example.com/img/sw_full.webp?v=3", full.url)
    }

    @Test
    fun bumpedImageVersionInvalidatesPreviousFailureAndCacheKey() {
        val v1 = sampleProduct(
            thumbnailUrl = "https://cdn.example.com/img/switch.webp",
            imageVersion = 1
        )
        val v1Resolved = ProductImageResolver.resolveThumbnail(v1) as ResolvedImageSource.Remote
        FailedImageTracker.markFailed(v1Resolved.cacheKey)

        // Same version now skips failed remote URL and falls back to category icon
        val afterFail = ProductImageResolver.resolveThumbnail(v1)
        assertTrue(afterFail is ResolvedImageSource.CategoryFallback)

        // Bumped version produces a brand-new cacheKey and retries cleanly
        val v2 = v1.copy(imageVersion = 2)
        val v2Resolved = ProductImageResolver.resolveThumbnail(v2)
        assertTrue(v2Resolved is ResolvedImageSource.Remote)
        assertNotEquals(v1Resolved.cacheKey, (v2Resolved as ResolvedImageSource.Remote).cacheKey)
    }

    @Test
    fun demoRefResolvesToDemoAssetAndInvalidUrlsFallbackSafely() {
        val demoProduct = sampleProduct(thumbnailUrl = "demo://switch")
        assertEquals(
            ResolvedImageSource.DemoAsset("switch"),
            ProductImageResolver.resolveThumbnail(demoProduct)
        )

        val invalidUrlProduct = sampleProduct(
            thumbnailUrl = "not-a-valid-url",
            imageUrl = "javascript:alert(1)"
        )
        assertEquals(
            ResolvedImageSource.CategoryFallback("Switches"),
            ProductImageResolver.resolveThumbnail(invalidUrlProduct)
        )
    }

    @Test
    fun unknownCategoryWithoutImageFallsBackToGenericIcon() {
        val product = sampleProduct(
            category = "Industrial Transformers",
            priceType = "MRP",
            thumbnailUrl = null,
            imageUrl = null
        )
        assertEquals(
            ResolvedImageSource.GenericFallback,
            ProductImageResolver.resolveThumbnail(
                product = product,
                demoKeyProvider = DemoImageCatalog::fallbackKeyForDemoProduct
            )
        )
    }

    @Test
    fun demoProductsIntentionallyLeaveSomeRecordsWithoutImages() {
        val withImage = sampleProduct(id = 1L, category = "Switches", priceType = "DEMO MRP")
        val withoutImage = sampleProduct(id = 5L, category = "Switches", priceType = "DEMO MRP")
        val realProduct = sampleProduct(id = 1L, category = "Switches", priceType = "MRP")

        assertEquals("switch", DemoImageCatalog.fallbackKeyForDemoProduct(withImage))
        assertNull(DemoImageCatalog.fallbackKeyForDemoProduct(withoutImage))
        assertNull(DemoImageCatalog.fallbackKeyForDemoProduct(realProduct))

        assertEquals(
            ResolvedImageSource.CategoryFallback("Switches"),
            ProductImageResolver.resolveThumbnail(
                product = withoutImage,
                demoKeyProvider = DemoImageCatalog::fallbackKeyForDemoProduct
            )
        )
        assertFalse(ProductImageResolver.isValidRemoteUrl("ftp://example.com/a.webp"))
        assertFalse(ProductImageResolver.isValidRemoteUrl("file:///sdcard/a.png"))
        assertTrue(ProductImageResolver.isValidRemoteUrl("https://images.voltdex.in/a.webp"))
    }
}
