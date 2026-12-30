package com.jayesh.voltdex

import com.jayesh.voltdex.data.local.CompanyLogoStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class CompanyLogoStoreTest {

    @Test
    fun normalizeKey_sanitizesSlugsAndBlocksTraversal() {
        assertEquals("anchor", CompanyLogoStore.normalizeKey(" Anchor "))
        assertEquals("anchor-by-panasonic", CompanyLogoStore.normalizeKey("Anchor by Panasonic"))
        assertEquals("anchor-logo", CompanyLogoStore.normalizeKey("../anchor/logo"))
        assertNull(CompanyLogoStore.normalizeKey("   "))
        assertNull(CompanyLogoStore.normalizeKey(null))
        val hashFallback = CompanyLogoStore.normalizeKey("///")
        assertNotNull(hashFallback)
        assertTrue(hashFallback!!.startsWith("c-"))
    }

    @Test
    fun saveReplaceAndRemove_updatesStateFlowAndPrefersRemoteId() {
        val dir = Files.createTempDirectory("voltdex-logo-test").toFile()
        try {
            val store = CompanyLogoStore(dir)
            assertTrue(store.logos.value.isEmpty())

            val anchorEntry = store.writeLogoBytes("anchor-slug", byteArrayOf(1, 2, 3))
            val nameFallback = store.writeLogoBytes("Havells", byteArrayOf(4, 5, 6))

            assertTrue(anchorEntry.file.exists())
            assertEquals(anchorEntry, CompanyLogoStore.findLogo(store.logos.value, "anchor-slug", "Anchor"))
            assertEquals(nameFallback, CompanyLogoStore.findLogo(store.logos.value, null, "Havells"))
            assertNull(CompanyLogoStore.findLogo(store.logos.value, "missing", "Unknown"))

            assertTrue(store.removeLogoSync("anchor-slug"))
            assertFalse(anchorEntry.file.exists())
            assertNull(CompanyLogoStore.findLogo(store.logos.value, "anchor-slug", "Anchor"))
        } finally {
            dir.deleteRecursively()
        }
    }
}
