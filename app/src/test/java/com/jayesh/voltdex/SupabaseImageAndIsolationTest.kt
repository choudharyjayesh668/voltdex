package com.jayesh.voltdex

import com.jayesh.voltdex.data.admin.ProductImageProcessor
import com.jayesh.voltdex.data.local.AccountPreferencesManager
import com.jayesh.voltdex.utils.ProductImageResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SupabaseImageAndIsolationTest {

    @Test
    fun storageSchemeResolvesToAuthenticatedPathAndRejectsTraversal() {
        val resolved = ProductImageResolver.resolveSafeRemoteUrl(
            rawRef = "storage://product-images/ab/cd/1234-thumb.webp?v=2",
            backendBaseUrl = "https://proj.supabase.co",
            allowLocalHttp = false
        )
        assertEquals(
            "https://proj.supabase.co/storage/v1/object/authenticated/product-images/ab/cd/1234-thumb.webp?v=2",
            resolved
        )

        assertNull(
            ProductImageResolver.resolveSafeRemoteUrl(
                rawRef = "storage://product-images/../secrets/key.txt",
                backendBaseUrl = "https://proj.supabase.co",
                allowLocalHttp = false
            )
        )

        assertNull(
            ProductImageResolver.resolveSafeRemoteUrl(
                rawRef = "https://evil.example.com/storage/v1/object/public/x.webp",
                backendBaseUrl = "https://proj.supabase.co",
                allowLocalHttp = false
            )
        )
    }

    @Test
    fun accountKeysAreSanitizedAndDistinct() {
        val a = AccountPreferencesManager.sanitizeAccountKey("AAA-111")
        val b = AccountPreferencesManager.sanitizeAccountKey("BBB-222")
        assertTrue(a != b)
        assertEquals("aaa-111", a)
        assertEquals("user_1_2", AccountPreferencesManager.sanitizeAccountKey("user/1:2"))
    }

    @Test
    fun imageMagicBytesAcceptOnlyJpegPngWebpAndRejectSvg() {
        assertEquals("JPEG", ProductImageProcessor.detectFormatByMagicBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0, 0, 0, 0, 0, 0, 0, 0)))
        assertEquals("PNG", ProductImageProcessor.detectFormatByMagicBytes(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0)))
        assertEquals("WEBP", ProductImageProcessor.detectFormatByMagicBytes("RIFFxxxxWEBP".toByteArray()))

        val svgThrown = runCatching {
            ProductImageProcessor.detectFormatByMagicBytes("<svg xmlns='http://www.w3.org/2000/svg'></svg>".toByteArray())
        }.exceptionOrNull()
        assertTrue(svgThrown is IllegalArgumentException)
        assertTrue(svgThrown!!.message!!.contains("SVG"))
    }
}
