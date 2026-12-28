package com.jayesh.voltdex

import com.jayesh.voltdex.data.local.DemoImageCatalog
import com.jayesh.voltdex.domain.model.Product
import com.jayesh.voltdex.utils.FailedImageTracker
import com.jayesh.voltdex.utils.ProductImageResolver
import com.jayesh.voltdex.utils.ResolvedImageSource
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProductImageResolverTest {

    private val cdnBase = "https://cdn.example.com/"
    private val localDevBase = "http://10.0.2.2:8080/"

    @After
    fun tearDown() {
        FailedImageTracker.clear()
    }

    private fun sampleProduct(
        id: Long = 1L,
        category: String = "Switches",
        priceType: String = "DEMO MRP",
        isDemo: Boolean = true,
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
        imageVersion = imageVersion,
        isDemo = isDemo
    )

    @Test
    fun remoteThumbnailTakesPriorityAndIncludesVersionedCacheKey() {
        val product = sampleProduct(
            isDemo = false,
            thumbnailUrl = "https://cdn.example.com/img/sw_thumb.webp",
            imageUrl = "https://cdn.example.com/img/sw_full.webp",
            imageVersion = 3
        )
        val thumb = ProductImageResolver.resolveThumbnail(product, backendBaseUrl = cdnBase)
        val full = ProductImageResolver.resolveFullImage(product, backendBaseUrl = cdnBase)

        assertTrue(thumb is ResolvedImageSource.Remote)
        thumb as ResolvedImageSource.Remote
        assertEquals("https://cdn.example.com/img/sw_thumb.webp?v=3", thumb.url)
        assertEquals("https://cdn.example.com/img/sw_thumb.webp#v=3", thumb.cacheKey)

        assertTrue(full is ResolvedImageSource.Remote)
        full as ResolvedImageSource.Remote
        assertEquals("https://cdn.example.com/img/sw_full.webp?v=3", full.url)
    }

    @Test
    fun relativeBackendUrlsResolveSafelyAndShareCacheKey() {
        val p1 = sampleProduct(
            id = 100_001L,
            isDemo = false,
            thumbnailUrl = "/api/v1/images/8f4a3599-94ff-4dde-b30b-e2905b7b63af/thumb?v=2",
            imageUrl = "/api/v1/images/8f4a3599-94ff-4dde-b30b-e2905b7b63af/detail?v=2",
            imageVersion = 2
        )
        val p2 = sampleProduct(
            id = 100_002L,
            isDemo = false,
            thumbnailUrl = "/api/v1/images/8f4a3599-94ff-4dde-b30b-e2905b7b63af/thumb?v=2",
            imageUrl = "/api/v1/images/8f4a3599-94ff-4dde-b30b-e2905b7b63af/detail?v=2",
            imageVersion = 5
        )
        val r1 = ProductImageResolver.resolveThumbnail(p1, backendBaseUrl = localDevBase, allowLocalHttp = true) as ResolvedImageSource.Remote
        val r2 = ProductImageResolver.resolveThumbnail(p2, backendBaseUrl = localDevBase, allowLocalHttp = true) as ResolvedImageSource.Remote

        assertEquals("http://10.0.2.2:8080/api/v1/images/8f4a3599-94ff-4dde-b30b-e2905b7b63af/thumb?v=2", r1.url)
        assertEquals(r1.cacheKey, r2.cacheKey)

        // Same local HTTP URL must be rejected when allowLocalHttp is false (release builds)
        assertNull(
            ProductImageResolver.resolveSafeRemoteUrl(
                "/api/v1/images/8f4a3599-94ff-4dde-b30b-e2905b7b63af/thumb?v=2",
                backendBaseUrl = localDevBase,
                allowLocalHttp = false
            )
        )
    }

    @Test
    fun rejectsUnexpectedOriginsAndProtocolRelativeUrls() {
        assertNull(
            ProductImageResolver.resolveSafeRemoteUrl(
                "https://evil.example.org/tracker.webp",
                backendBaseUrl = cdnBase,
                allowLocalHttp = false
            )
        )
        assertNull(
            ProductImageResolver.resolveSafeRemoteUrl(
                "//evil.example.org/tracker.webp",
                backendBaseUrl = cdnBase,
                allowLocalHttp = false
            )
        )
        assertNull(
            ProductImageResolver.resolveSafeRemoteUrl(
                "javascript:alert(1)",
                backendBaseUrl = cdnBase,
                allowLocalHttp = false
            )
        )
        assertNull(
            ProductImageResolver.resolveSafeRemoteUrl(
                "file:///sdcard/secret.png",
                backendBaseUrl = cdnBase,
                allowLocalHttp = true
            )
        )
    }

    @Test
    fun bumpedImageVersionInvalidatesPreviousFailureAndCacheKey() {
        val v1 = sampleProduct(
            isDemo = false,
            thumbnailUrl = "https://cdn.example.com/img/switch.webp",
            imageVersion = 1
        )
        val v1Resolved = ProductImageResolver.resolveThumbnail(v1, backendBaseUrl = cdnBase) as ResolvedImageSource.Remote
        FailedImageTracker.markFailed(v1Resolved.cacheKey)

        val afterFail = ProductImageResolver.resolveThumbnail(v1, backendBaseUrl = cdnBase)
        assertTrue(afterFail is ResolvedImageSource.CategoryFallback)

        val v2 = v1.copy(imageVersion = 2)
        val v2Resolved = ProductImageResolver.resolveThumbnail(v2, backendBaseUrl = cdnBase)
        assertTrue(v2Resolved is ResolvedImageSource.Remote)
        assertNotEquals(v1Resolved.cacheKey, (v2Resolved as ResolvedImageSource.Remote).cacheKey)
    }

    @Test
    fun demoRefResolvesToDemoAssetAndInvalidUrlsFallbackSafely() {
        val demoProduct = sampleProduct(thumbnailUrl = "demo://switch")
        assertEquals(
            ResolvedImageSource.DemoAsset("switch"),
            ProductImageResolver.resolveThumbnail(demoProduct, backendBaseUrl = cdnBase)
        )

        val invalidUrlProduct = sampleProduct(
            isDemo = false,
            thumbnailUrl = "not-a-valid-url",
            imageUrl = "javascript:alert(1)"
        )
        assertEquals(
            ResolvedImageSource.CategoryFallback("Switches"),
            ProductImageResolver.resolveThumbnail(invalidUrlProduct, backendBaseUrl = cdnBase)
        )
    }

    @Test
    fun unknownCategoryWithoutImageFallsBackToGenericIcon() {
        val product = sampleProduct(
            category = "Industrial Transformers",
            priceType = "MRP",
            isDemo = false,
            thumbnailUrl = null,
            imageUrl = null
        )
        assertEquals(
            ResolvedImageSource.GenericFallback,
            ProductImageResolver.resolveThumbnail(
                product = product,
                backendBaseUrl = cdnBase,
                demoKeyProvider = DemoImageCatalog::fallbackKeyForDemoProduct
            )
        )
    }

    @Test
    fun demoProductsIntentionallyLeaveSomeRecordsWithoutImagesAndBackendDemoNeverUsesLocalDemoArt() {
        val withImage = sampleProduct(id = 1L, category = "Switches", priceType = "DEMO MRP", isDemo = true)
        val withoutImage = sampleProduct(id = 5L, category = "Switches", priceType = "DEMO MRP", isDemo = true)
        val backendDemoPriced = sampleProduct(id = 100_001L, category = "Switches", priceType = "DEMO_MRP", isDemo = false)

        assertEquals("switch", DemoImageCatalog.fallbackKeyForDemoProduct(withImage))
        assertNull(DemoImageCatalog.fallbackKeyForDemoProduct(withoutImage))
        assertNull(DemoImageCatalog.fallbackKeyForDemoProduct(backendDemoPriced))

        assertEquals(
            ResolvedImageSource.CategoryFallback("Switches"),
            ProductImageResolver.resolveThumbnail(
                product = backendDemoPriced,
                backendBaseUrl = localDevBase,
                allowLocalHttp = true,
                demoKeyProvider = DemoImageCatalog::fallbackKeyForDemoProduct
            )
        )
    }
}
