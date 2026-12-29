package com.jayesh.voltdex

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Regression guards for the hosted/release build configuration.
 */
class HostedReleaseConfigTest {

    private fun appFile(relativePath: String): File {
        val candidates = listOf(
            File(relativePath),
            File("app/$relativePath")
        )
        return candidates.firstOrNull { it.isFile }
            ?: throw AssertionError("Could not locate $relativePath from ${File(".").absolutePath}")
    }

    @Test
    fun keepRules_disableRepackagingForAgpPackageScope() {
        val rules = appFile("src/main/keepRules/rules.keep").readText()
        val activeLines = rules.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .toList()
        assertTrue(
            "rules.keep must contain -dontrepackage to prevent AGP 9.5.3 / R8 cross-package IllegalAccessError " +
                "in Kotlin stdlib facade hierarchies (e.g. StringsKt__StringNumberConversionsJVMKt -> kotlin.text.h)",
            activeLines.contains("-dontrepackage")
        )
    }

    @Test
    fun mainNetworkSecurityConfig_disallowsCleartextTraffic() {
        val nsc = appFile("src/main/res/xml/network_security_config.xml").readText()
        assertTrue(
            "Main network_security_config.xml must disallow cleartext traffic",
            nsc.contains("cleartextTrafficPermitted=\"false\"")
        )
        assertFalse(
            "Main network_security_config.xml must not allow cleartext traffic",
            nsc.contains("cleartextTrafficPermitted=\"true\"")
        )
    }

    @Test
    fun mainManifest_disablesBackupAndOmitsLocalNetworkPermission() {
        val manifest = appFile("src/main/AndroidManifest.xml").readText()
        assertTrue(
            "Main AndroidManifest.xml must disable backup",
            manifest.contains("android:allowBackup=\"false\"")
        )
        assertFalse(
            "Main AndroidManifest.xml must omit ACCESS_LOCAL_NETWORK",
            manifest.contains("ACCESS_LOCAL_NETWORK")
        )
    }

    @Test
    fun hostedTestBuildType_enforcesHttpsAndIgnoresDebugSettings() {
        val gradle = appFile("build.gradle.kts").readText()
        val buildTypesIdx = gradle.indexOf("buildTypes {")
        assertTrue("build.gradle.kts must define a buildTypes block", buildTypesIdx >= 0)
        val hostedIdx = gradle.indexOf("create(\"hostedTest\")", startIndex = buildTypesIdx)
        assertTrue("build.gradle.kts must define a hostedTest buildType", hostedIdx >= 0)
        val endIdx = gradle.indexOf("compileOptions {", startIndex = hostedIdx).let {
            if (it >= 0) it else minOf(gradle.length, hostedIdx + 900)
        }
        val block = gradle.substring(hostedIdx, endIdx)
        assertTrue(block.contains("\"ALLOW_LOCAL_HTTP\", \"false\""))
        assertTrue(block.contains("isDebuggable = false"))
        assertFalse(
            "hostedTest buildType must never read debugSupabaseUrl/debugSupabasePublishableKey",
            block.contains("debugSupabase")
        )
    }
}
