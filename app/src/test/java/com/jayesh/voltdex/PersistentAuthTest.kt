package com.jayesh.voltdex

import com.google.gson.JsonObject
import com.jayesh.voltdex.data.supabase.AuthResult
import com.jayesh.voltdex.data.supabase.AuthState
import com.jayesh.voltdex.data.supabase.StoredSessionCodec
import com.jayesh.voltdex.data.supabase.StoredSupabaseSession
import com.jayesh.voltdex.data.supabase.SupabaseAuthClient
import com.jayesh.voltdex.data.supabase.SupabaseAuthExpiredException
import com.jayesh.voltdex.data.supabase.SupabaseRpcClient
import com.jayesh.voltdex.data.supabase.SupabaseSessionManager
import com.jayesh.voltdex.data.supabase.SupabaseSessionStore
import com.jayesh.voltdex.data.supabase.SupabaseTransientAuthException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.util.concurrent.TimeUnit

class PersistentAuthTest {

    private class InMemorySessionStore : SupabaseSessionStore {
        var saved: StoredSupabaseSession? = null
        var saveCount: Int = 0
        var clearCount: Int = 0

        override fun load(): StoredSupabaseSession? = saved

        override fun save(session: StoredSupabaseSession) {
            saved = session
            saveCount++
        }

        override fun clear() {
            saved = null
            clearCount++
        }
    }

    private fun fastClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(1, TimeUnit.SECONDS)
        .readTimeout(1, TimeUnit.SECONDS)
        .writeTimeout(1, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    @Test
    fun storedSessionCodecRoundTripsWithoutPasswordOrOwnerFlag() {
        val original = StoredSupabaseSession(
            refreshToken = "refresh_abc_123",
            accessToken = "access_xyz_789",
            userId = "user-uuid-1",
            email = "member@example.invalid",
            expiresAtEpochSec = 9999L,
            backendOrigin = "https://demo.supabase.co:443"
        )
        val encoded = StoredSessionCodec.encode(original)
        val json = String(encoded, Charsets.UTF_8)
        assertFalse("Persisted payload must never include password", json.contains("password"))
        assertFalse("Persisted payload must never trust cached isOwner", json.contains("isOwner"))
        assertFalse("Persisted payload must never trust cached is_owner", json.contains("is_owner"))

        val decoded = StoredSessionCodec.decode(encoded)
        assertEquals(original, decoded)

        assertNull(StoredSessionCodec.decode("not valid json".toByteArray()))
        assertNull(
            StoredSessionCodec.decode(
                """{"refresh_token":"","user_id":"u1","backend_origin":"https://a.co:443"}""".toByteArray()
            )
        )
    }

    @Test
    fun normalUserSessionPersistsAcrossProcessRestartAndRotatesRefreshToken() = runTest {
        val server = MockWebServer()
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        try {
            val store = InMemorySessionStore()
            var nowSec = 1000L
            val url = "http://127.0.0.1:${server.port}/"

            // Process 1: sign in as normal user
            val manager1 = SupabaseSessionManager(
                rawUrl = url,
                rawPublishableKey = "sb_publishable_test",
                allowLocalHttp = true,
                authClient = SupabaseAuthClient(httpClient = fastClient(), clockSec = { nowSec }),
                clockSec = { nowSec },
                sessionStore = store
            )
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"access_token":"tok1","refresh_token":"ref1","expires_in":300,"user":{"id":"u-normal","email":"u@example.invalid"}}"""
                )
            )
            server.enqueue(MockResponse().setResponseCode(200).setBody("false"))
            assertTrue(manager1.signIn("u@example.invalid", "SecretPass1!") is AuthResult.Authenticated)
            assertNotNull(store.saved)
            assertEquals("ref1", store.saved?.refreshToken)
            assertFalse(manager1.isOwner)

            // Simulate app killed + phone restarted + time passed past token expiry
            nowSec = 5000L
            var signedInCallbackCount = 0
            val manager2 = SupabaseSessionManager(
                rawUrl = url,
                rawPublishableKey = "sb_publishable_test",
                allowLocalHttp = true,
                authClient = SupabaseAuthClient(httpClient = fastClient(), clockSec = { nowSec }),
                clockSec = { nowSec },
                onSignedIn = { signedInCallbackCount++ },
                sessionStore = store
            )
            // Immediately restored into SignedIn without login prompt
            assertTrue(manager2.isSignedIn)
            assertEquals("u-normal", manager2.currentUserId)
            assertFalse(manager2.isOwner)
            assertTrue(manager2.authState.value is AuthState.SignedIn)

            // Startup restore refreshes expired access token and persists rotated refresh token
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"access_token":"tok2","refresh_token":"ref2","expires_in":3600,"user":{"id":"u-normal","email":"u@example.invalid"}}"""
                )
            )
            server.enqueue(MockResponse().setResponseCode(200).setBody("false"))

            assertTrue(manager2.restoreSessionIfNeeded())
            assertEquals("ref2", store.saved?.refreshToken)
            assertEquals("tok2", store.saved?.accessToken)
            assertEquals("tok2", manager2.getValidAccessToken())
            assertFalse(manager2.isOwner)
            assertEquals(1, signedInCallbackCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun adminSessionAlwaysStartsNonOwnerUntilServerRpcConfirmsOwnership() = runTest {
        val server = MockWebServer()
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        try {
            val store = InMemorySessionStore()
            var nowSec = 1000L
            val url = "http://127.0.0.1:${server.port}/"

            // Process 1: admin signs in
            val manager1 = SupabaseSessionManager(
                rawUrl = url,
                rawPublishableKey = "sb_publishable_test",
                allowLocalHttp = true,
                authClient = SupabaseAuthClient(httpClient = fastClient(), clockSec = { nowSec }),
                clockSec = { nowSec },
                sessionStore = store
            )
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"access_token":"adm1","refresh_token":"adm_ref1","expires_in":3600,"user":{"id":"u-admin","email":"admin@example.invalid"}}"""
                )
            )
            server.enqueue(MockResponse().setResponseCode(200).setBody("true"))
            assertTrue(manager1.signIn("admin@example.invalid", "AdminPass1!") is AuthResult.Authenticated)
            assertTrue(manager1.isOwner)

            // Process 2: cold start with unexpired access token starts fail-closed (isOwner = false)
            nowSec = 1100L
            val manager2 = SupabaseSessionManager(
                rawUrl = url,
                rawPublishableKey = "sb_publishable_test",
                allowLocalHttp = true,
                authClient = SupabaseAuthClient(httpClient = fastClient(), clockSec = { nowSec }),
                clockSec = { nowSec },
                sessionStore = store
            )
            assertTrue(manager2.isSignedIn)
            assertFalse("Restored admin session must fail closed before server RPC", manager2.isOwner)

            // Server confirms owner via is_current_user_owner RPC
            server.enqueue(MockResponse().setResponseCode(200).setBody("true"))
            assertTrue(manager2.restoreSessionIfNeeded())
            assertTrue(manager2.isOwner)
            val state = manager2.authState.value as AuthState.SignedIn
            assertTrue(state.isOwner)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun offlineAndTemporaryServerErrorsNeverLogUserOutOrClearPersistedSession() = runTest {
        val server = MockWebServer()
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        try {
            val store = InMemorySessionStore()
            val url = "http://127.0.0.1:${server.port}/"
            val origin = "http://127.0.0.1:${server.port}"
            store.saved = StoredSupabaseSession(
                refreshToken = "persisted_ref",
                accessToken = "expired_tok",
                userId = "u-offline",
                email = "offline@example.invalid",
                expiresAtEpochSec = 100L, // already expired
                backendOrigin = origin
            )

            val manager = SupabaseSessionManager(
                rawUrl = url,
                rawPublishableKey = "sb_publishable_test",
                allowLocalHttp = true,
                authClient = SupabaseAuthClient(httpClient = fastClient(), clockSec = { 5000L }),
                clockSec = { 5000L },
                sessionStore = store
            )
            assertTrue(manager.isSignedIn)

            // 1. Network disconnect during startup refresh -> stays signed in, token preserved
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
            assertTrue(manager.restoreSessionIfNeeded())
            assertTrue(manager.isSignedIn)
            assertEquals("persisted_ref", store.saved?.refreshToken)
            assertEquals(0, store.clearCount)

            // 2. HTTP 503 outage -> getValidAccessToken throws SupabaseTransientAuthException, NOT logout
            server.enqueue(MockResponse().setResponseCode(503).setBody("""{"message":"Service unavailable"}"""))
            val ex503 = runCatching { manager.getValidAccessToken() }.exceptionOrNull()
            assertTrue(ex503 is SupabaseTransientAuthException)
            assertTrue(manager.isSignedIn)
            assertEquals("persisted_ref", store.saved?.refreshToken)
            assertEquals(0, store.clearCount)

            // 3. HTTP 429 rate limit -> stays signed in
            server.enqueue(MockResponse().setResponseCode(429).setBody("""{"message":"Rate limited"}"""))
            val ex429 = runCatching { manager.getValidAccessToken() }.exceptionOrNull()
            assertTrue(ex429 is SupabaseTransientAuthException)
            assertTrue(manager.isSignedIn)
            assertEquals("persisted_ref", store.saved?.refreshToken)

            // 4. Captive-portal / invalid JSON 200 during refresh -> stays signed in
            server.enqueue(MockResponse().setResponseCode(200).setBody("<html>WiFi Login</html>"))
            val exHtml = runCatching { manager.getValidAccessToken() }.exceptionOrNull()
            assertTrue(exHtml is SupabaseTransientAuthException)
            assertTrue(manager.isSignedIn)
            assertEquals("persisted_ref", store.saved?.refreshToken)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun revokedRefreshTokenClearsSavedSessionAndRequiresLogin() = runTest {
        val server = MockWebServer()
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        try {
            val store = InMemorySessionStore()
            val url = "http://127.0.0.1:${server.port}/"
            store.saved = StoredSupabaseSession(
                refreshToken = "revoked_ref",
                accessToken = "old_tok",
                userId = "u-revoked",
                email = "revoked@example.invalid",
                expiresAtEpochSec = 100L,
                backendOrigin = "http://127.0.0.1:${server.port}"
            )

            var signedOutCalled = false
            val manager = SupabaseSessionManager(
                rawUrl = url,
                rawPublishableKey = "sb_publishable_test",
                allowLocalHttp = true,
                authClient = SupabaseAuthClient(httpClient = fastClient(), clockSec = { 5000L }),
                clockSec = { 5000L },
                onSignedOut = { signedOutCalled = true },
                sessionStore = store
            )
            assertTrue(manager.isSignedIn)

            server.enqueue(
                MockResponse().setResponseCode(400)
                    .setBody("""{"error":"invalid_grant","error_description":"Invalid Refresh Token: Refresh Token Not Found"}""")
            )
            assertFalse(manager.restoreSessionIfNeeded())
            assertFalse(manager.isSignedIn)
            assertTrue(manager.authState.value is AuthState.SignedOut)
            assertNull(store.saved)
            assertTrue(signedOutCalled)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun explicitLogoutClearsSavedSessionEvenWhenOffline() = runTest {
        val server = MockWebServer()
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        try {
            val store = InMemorySessionStore()
            val url = "http://127.0.0.1:${server.port}/"
            store.saved = StoredSupabaseSession(
                refreshToken = "active_ref",
                accessToken = "active_tok",
                userId = "u-logout",
                email = "logout@example.invalid",
                expiresAtEpochSec = 9999L,
                backendOrigin = "http://127.0.0.1:${server.port}"
            )

            val manager = SupabaseSessionManager(
                rawUrl = url,
                rawPublishableKey = "sb_publishable_test",
                allowLocalHttp = true,
                authClient = SupabaseAuthClient(httpClient = fastClient(), clockSec = { 1000L }),
                clockSec = { 1000L },
                sessionStore = store
            )
            assertTrue(manager.isSignedIn)

            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
            manager.signOut()

            assertFalse(manager.isSignedIn)
            assertTrue(manager.authState.value is AuthState.SignedOut)
            assertNull(store.saved)
            assertTrue(store.clearCount >= 1)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun backendOriginMismatchDiscardsPersistedSession() = runTest {
        val store = InMemorySessionStore().apply {
            saved = StoredSupabaseSession(
                refreshToken = "foreign_ref",
                accessToken = "foreign_tok",
                userId = "u-foreign",
                email = "f@example.invalid",
                expiresAtEpochSec = 9999L,
                backendOrigin = "https://other-project.supabase.co:443"
            )
        }
        val manager = SupabaseSessionManager(
            rawUrl = "https://voltdex-project.supabase.co",
            rawPublishableKey = "sb_publishable_test",
            allowLocalHttp = false,
            sessionStore = store
        )
        assertFalse(manager.isSignedIn)
        assertTrue(manager.authState.value is AuthState.SignedOut)
        assertNull(store.saved)
        assertEquals(1, store.clearCount)
    }

    @Test
    fun rpcRetriesOnceAfter401UsingRefreshedTokenAndPreservesSession() = runTest {
        val server = MockWebServer()
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        try {
            val store = InMemorySessionStore()
            var nowSec = 1000L
            val url = "http://127.0.0.1:${server.port}/"
            store.saved = StoredSupabaseSession(
                refreshToken = "ref_1",
                accessToken = "stale_tok",
                userId = "u-rpc",
                email = "rpc@example.invalid",
                expiresAtEpochSec = 5000L, // looks valid locally, server rejects with 401
                backendOrigin = "http://127.0.0.1:${server.port}"
            )
            val manager = SupabaseSessionManager(
                rawUrl = url,
                rawPublishableKey = "sb_publishable_test",
                allowLocalHttp = true,
                authClient = SupabaseAuthClient(httpClient = fastClient(), clockSec = { nowSec }),
                clockSec = { nowSec },
                sessionStore = store
            )
            val rpc = SupabaseRpcClient(manager, httpClient = fastClient())

            // 1. Initial RPC returns 401
            server.enqueue(MockResponse().setResponseCode(401).setBody("""{"message":"JWT expired"}"""))
            // 2. Refresh token succeeds with rotated token
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"access_token":"fresh_tok","refresh_token":"ref_2","expires_in":3600,"user":{"id":"u-rpc","email":"rpc@example.invalid"}}"""
                )
            )
            // 3. Owner check after refresh
            server.enqueue(MockResponse().setResponseCode(200).setBody("true"))
            // 4. Retried RPC succeeds
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true}"""))

            val body = rpc.callRpcJson("get_catalogue_version", JsonObject())
            assertEquals("""{"ok":true}""", body)
            assertEquals("ref_2", store.saved?.refreshToken)
            assertEquals("fresh_tok", store.saved?.accessToken)
            assertTrue(manager.isSignedIn)
            assertTrue(manager.isOwner)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun concurrentRefreshPersistsLatestRotatedTokenOnce() = runTest {
        val server = MockWebServer()
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        try {
            val store = InMemorySessionStore()
            val url = "http://127.0.0.1:${server.port}/"
            store.saved = StoredSupabaseSession(
                refreshToken = "old_ref",
                accessToken = "old_tok",
                userId = "u-concurrent",
                email = "c@example.invalid",
                expiresAtEpochSec = 100L,
                backendOrigin = "http://127.0.0.1:${server.port}"
            )
            val manager = SupabaseSessionManager(
                rawUrl = url,
                rawPublishableKey = "sb_publishable_test",
                allowLocalHttp = true,
                authClient = SupabaseAuthClient(httpClient = fastClient(), clockSec = { 1000L }),
                clockSec = { 1000L },
                sessionStore = store
            )
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"access_token":"new_tok","refresh_token":"new_ref","expires_in":3600,"user":{"id":"u-concurrent","email":"c@example.invalid"}}"""
                )
            )
            server.enqueue(MockResponse().setResponseCode(200).setBody("false"))

            val tokens = listOf(
                async { manager.getValidAccessToken() },
                async { manager.getValidAccessToken() },
                async { manager.getValidAccessToken() }
            ).awaitAll()
            assertEquals(listOf("new_tok", "new_tok", "new_tok"), tokens)
            assertEquals("new_ref", store.saved?.refreshToken)
            assertEquals(1, store.saveCount)
            assertNotEquals("old_ref", store.saved?.refreshToken)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun refreshRejectedAfter401ClearsSessionAndThrowsAuthExpired() = runTest {
        val server = MockWebServer()
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        try {
            val store = InMemorySessionStore()
            val url = "http://127.0.0.1:${server.port}/"
            store.saved = StoredSupabaseSession(
                refreshToken = "revoked_ref",
                accessToken = "stale_tok",
                userId = "u-rpc",
                email = "rpc@example.invalid",
                expiresAtEpochSec = 5000L,
                backendOrigin = "http://127.0.0.1:${server.port}"
            )
            val manager = SupabaseSessionManager(
                rawUrl = url,
                rawPublishableKey = "sb_publishable_test",
                allowLocalHttp = true,
                authClient = SupabaseAuthClient(httpClient = fastClient(), clockSec = { 1000L }),
                clockSec = { 1000L },
                sessionStore = store
            )
            val rpc = SupabaseRpcClient(manager, httpClient = fastClient())

            server.enqueue(MockResponse().setResponseCode(401).setBody("""{"message":"JWT expired"}"""))
            server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":"invalid_grant"}"""))

            val thrown = runCatching {
                rpc.callRpcJson("get_catalogue_version", JsonObject())
            }.exceptionOrNull()
            assertTrue(thrown is SupabaseAuthExpiredException)
            assertFalse(manager.isSignedIn)
            assertNull(store.saved)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun transientOwnerCheckFailureDuringRefreshSavesRotatedTokenAndReverifiesLater() = runTest {
        val server = MockWebServer()
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        try {
            val store = InMemorySessionStore()
            val url = "http://127.0.0.1:${server.port}/"
            store.saved = StoredSupabaseSession(
                refreshToken = "old_adm_ref",
                accessToken = "old_adm_tok",
                userId = "u-admin",
                email = "admin@example.invalid",
                expiresAtEpochSec = 100L, // expired
                backendOrigin = "http://127.0.0.1:${server.port}"
            )
            val manager = SupabaseSessionManager(
                rawUrl = url,
                rawPublishableKey = "sb_publishable_test",
                allowLocalHttp = true,
                authClient = SupabaseAuthClient(httpClient = fastClient(), clockSec = { 1000L }),
                clockSec = { 1000L },
                sessionStore = store
            )

            // 1. Refresh succeeds with rotated token, owner RPC fails transiently (503)
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"access_token":"new_adm_tok","refresh_token":"new_adm_ref","expires_in":3600,"user":{"id":"u-admin","email":"admin@example.invalid"}}"""
                )
            )
            server.enqueue(MockResponse().setResponseCode(503))

            assertTrue(manager.restoreSessionIfNeeded())
            assertTrue(manager.isSignedIn)
            assertEquals("new_adm_ref", store.saved?.refreshToken)
            assertFalse("Owner flag must fail closed on transient RPC failure", manager.isOwner)

            // 2. Next restoreSessionIfNeeded() re-verifies ownership live without re-refreshing
            server.enqueue(MockResponse().setResponseCode(200).setBody("true"))
            assertTrue(manager.restoreSessionIfNeeded())
            assertTrue(manager.isOwner)
            assertEquals("new_adm_ref", store.saved?.refreshToken)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun transientOwnerCheckFailureDoesNotDemoteAlreadyVerifiedAdmin() = runTest {
        val server = MockWebServer()
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        try {
            val store = InMemorySessionStore()
            val url = "http://127.0.0.1:${server.port}/"
            val manager = SupabaseSessionManager(
                rawUrl = url,
                rawPublishableKey = "sb_publishable_test",
                allowLocalHttp = true,
                authClient = SupabaseAuthClient(httpClient = fastClient(), clockSec = { 1000L }),
                clockSec = { 1000L },
                sessionStore = store
            )
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"access_token":"adm_tok","refresh_token":"adm_ref","expires_in":3600,"user":{"id":"u-admin","email":"admin@example.invalid"}}"""
                )
            )
            server.enqueue(MockResponse().setResponseCode(200).setBody("true"))
            assertTrue(manager.signIn("admin@example.invalid", "AdminPass1!") is AuthResult.Authenticated)
            assertTrue(manager.isOwner)

            // Temporary outage during live owner check must keep session & verified status
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
            assertTrue(manager.verifyOwnerLive())
            assertTrue(manager.isSignedIn)
            assertTrue(manager.isOwner)
            assertEquals("adm_ref", store.saved?.refreshToken)

            server.enqueue(MockResponse().setResponseCode(503))
            assertTrue(manager.verifyOwnerLive())
            assertTrue(manager.isSignedIn)
            assertTrue(manager.isOwner)

            // Explicit server false revokes owner immediately while staying signed in
            server.enqueue(MockResponse().setResponseCode(200).setBody("false"))
            assertFalse(manager.verifyOwnerLive())
            assertTrue(manager.isSignedIn)
            assertFalse(manager.isOwner)
        } finally {
            server.shutdown()
        }
    }
}
