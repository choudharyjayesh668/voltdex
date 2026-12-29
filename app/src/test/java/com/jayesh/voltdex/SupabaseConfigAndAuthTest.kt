package com.jayesh.voltdex

import com.jayesh.voltdex.data.supabase.AuthResult
import com.jayesh.voltdex.data.supabase.AuthState
import com.jayesh.voltdex.data.supabase.SupabaseAuthClient
import com.jayesh.voltdex.data.supabase.SupabaseConfig
import com.jayesh.voltdex.data.supabase.SupabaseSessionManager
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.util.Base64

class SupabaseConfigAndAuthTest {

    @Test
    fun configValidationFailsClosedWhenMissingOrUnsafe() {
        assertTrue(SupabaseConfig.validate("", "pk", allowLocalHttp = true) is SupabaseConfig.ValidationResult.NotConfigured)
        assertTrue(SupabaseConfig.validate("https://example.supabase.co", "", allowLocalHttp = false) is SupabaseConfig.ValidationResult.NotConfigured)

        // Secret prefix rejected
        assertTrue(
            SupabaseConfig.validate("https://example.supabase.co", "sb_secret_abc123", allowLocalHttp = false)
                is SupabaseConfig.ValidationResult.Invalid
        )

        // service_role JWT rejected
        val header = Base64.getUrlEncoder().withoutPadding().encodeToString("""{"alg":"HS256"}""".toByteArray())
        val payload = Base64.getUrlEncoder().withoutPadding().encodeToString("""{"role":"service_role"}""".toByteArray())
        assertTrue(
            SupabaseConfig.validate("https://example.supabase.co", "$header.$payload.sig", allowLocalHttp = false)
                is SupabaseConfig.ValidationResult.Invalid
        )

        // Cleartext HTTP rejected in release, allowed only on loopback in debug
        assertTrue(
            SupabaseConfig.validate("http://10.0.2.2:54321", "sb_publishable_ok", allowLocalHttp = false)
                is SupabaseConfig.ValidationResult.Invalid
        )
        assertTrue(
            SupabaseConfig.validate("http://10.0.2.2:54321", "sb_publishable_ok", allowLocalHttp = true)
                is SupabaseConfig.ValidationResult.Valid
        )
        assertTrue(
            SupabaseConfig.validate("http://evil.example.com:54321", "sb_publishable_ok", allowLocalHttp = true)
                is SupabaseConfig.ValidationResult.Invalid
        )
        assertTrue(
            SupabaseConfig.validate("https://demo.supabase.co", "sb_publishable_ok", allowLocalHttp = false)
                is SupabaseConfig.ValidationResult.Valid
        )
    }

    @Test
    fun signInTesterAndOwnerRespectServerCheckAndRefreshSafely() = runTest {
        val server = MockWebServer()
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        try {
            var nowSec = 1000L
            val manager = SupabaseSessionManager(
                rawUrl = "http://127.0.0.1:${server.port}/",
                rawPublishableKey = "sb_publishable_test",
                allowLocalHttp = true,
                authClient = SupabaseAuthClient(clockSec = { nowSec }),
                clockSec = { nowSec }
            )

            // Cold start is always SignedOut
            assertTrue(manager.authState.value is AuthState.SignedOut)

            // 1. Tester sign-in -> server returns is_owner = false
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"access_token":"tok1","refresh_token":"ref1","expires_in":300,"user":{"id":"u-tester","email":"t@example.invalid"}}"""
                )
            )
            server.enqueue(MockResponse().setResponseCode(200).setBody("false"))
            val testerRes = manager.signIn("t@example.invalid", "StrongPass1!")
            assertTrue(testerRes is AuthResult.Authenticated)
            assertFalse(manager.isOwner)
            assertTrue(manager.authState.value is AuthState.SignedIn)

            // 2. Owner sign-in -> server returns is_owner = true
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"access_token":"tok2","refresh_token":"ref2","expires_in":120,"user":{"id":"u-owner","email":"o@example.invalid"}}"""
                )
            )
            server.enqueue(MockResponse().setResponseCode(200).setBody("true"))
            val ownerRes = manager.signIn("o@example.invalid", "OwnerPass1!")
            assertTrue(ownerRes is AuthResult.Authenticated)
            assertTrue(manager.isOwner)

            // 3. Advance clock near expiry -> concurrent calls coalesce to a single refresh
            nowSec = 1090L
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"access_token":"tok3","refresh_token":"ref3","expires_in":3600,"user":{"id":"u-owner","email":"o@example.invalid"}}"""
                )
            )
            server.enqueue(MockResponse().setResponseCode(200).setBody("true"))
            val tokens = listOf(
                async { manager.getValidAccessToken() },
                async { manager.getValidAccessToken() },
                async { manager.getValidAccessToken() }
            ).awaitAll()
            assertEquals(listOf("tok3", "tok3", "tok3"), tokens)

            // 4. Server revokes owner -> verifyOwnerLive drops local isOwner immediately
            server.enqueue(MockResponse().setResponseCode(200).setBody("false"))
            assertFalse(manager.verifyOwnerLive())
            assertFalse(manager.isOwner)

            // 5. Sign out clears session completely
            server.enqueue(MockResponse().setResponseCode(204))
            manager.signOut()
            assertFalse(manager.isSignedIn)
            assertTrue(manager.authState.value is AuthState.SignedOut)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun invalidPasswordReturnsNonRevealingError() = runTest {
        val server = MockWebServer()
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        try {
            val manager = SupabaseSessionManager(
                rawUrl = "http://127.0.0.1:${server.port}/",
                rawPublishableKey = "sb_publishable_test",
                allowLocalHttp = true
            )
            server.enqueue(
                MockResponse().setResponseCode(400)
                    .setBody("""{"error":"invalid_grant","error_description":"Invalid login credentials"}""")
            )
            val result = manager.signIn("x@example.invalid", "wrong")
            assertTrue(result is AuthResult.Error)
            assertEquals("Invalid email or password.", (result as AuthResult.Error).message)
            assertFalse(manager.isSignedIn)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun stalePreview40001DoesNotAutoRetryAndSurfacesServerMessage() = runTest {
        val server = MockWebServer()
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        try {
            val manager = SupabaseSessionManager(
                rawUrl = "http://127.0.0.1:${server.port}/",
                rawPublishableKey = "sb_publishable_test",
                allowLocalHttp = true
            )
            // Sign in as owner
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"access_token":"tok1","refresh_token":"ref1","expires_in":3600,"user":{"id":"u-owner","email":"o@example.invalid"}}"""
                )
            )
            server.enqueue(MockResponse().setResponseCode(200).setBody("true"))
            assertTrue(manager.signIn("o@example.invalid", "OwnerPass1!") is AuthResult.Authenticated)
            val beforeCalls = server.requestCount

            val rpc = com.jayesh.voltdex.data.supabase.SupabaseRpcClient(manager)
            server.enqueue(
                MockResponse().setResponseCode(500).setBody(
                    """{"code":"40001","details":null,"hint":null,"message":"Catalogue version changed from v1 to v2 since this preview was generated."}"""
                )
            )

            val thrown = runCatching {
                rpc.callRpcJson("admin_publish_import_preview", com.google.gson.JsonObject())
            }.exceptionOrNull()

            assertTrue(thrown is com.jayesh.voltdex.data.supabase.SupabaseApiException)
            val apiEx = thrown as com.jayesh.voltdex.data.supabase.SupabaseApiException
            assertEquals("40001", apiEx.errorCode)
            assertTrue(apiEx.message!!.contains("Catalogue version changed"))
            // Crucial: exactly ONE HTTP request issued — NO automatic retry on stale preview.
            assertEquals(1, server.requestCount - beforeCalls)
        } finally {
            server.shutdown()
        }
    }
}
