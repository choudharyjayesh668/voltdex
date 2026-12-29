package com.jayesh.voltdex

import com.google.gson.JsonObject
import com.jayesh.voltdex.data.supabase.AndroidKeystoreSessionStore
import com.jayesh.voltdex.data.supabase.AuthResult
import com.jayesh.voltdex.data.supabase.AuthState
import com.jayesh.voltdex.data.supabase.SessionCipher
import com.jayesh.voltdex.data.supabase.SessionPreferences
import com.jayesh.voltdex.data.supabase.StoredSessionCodec
import com.jayesh.voltdex.data.supabase.StoredSupabaseSession
import com.jayesh.voltdex.data.supabase.SupabaseAuthClient
import com.jayesh.voltdex.data.supabase.SupabaseAuthExpiredException
import com.jayesh.voltdex.data.supabase.SupabaseRpcClient
import com.jayesh.voltdex.data.supabase.SupabaseSessionManager
import com.jayesh.voltdex.data.supabase.SupabaseSessionStore
import com.jayesh.voltdex.data.supabase.SupabaseTransientAuthException
import com.jayesh.voltdex.viewmodel.AdminUiState
import com.jayesh.voltdex.viewmodel.reduceAdminError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import okhttp3.Interceptor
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class PersistentAuthTest {

    private class InMemorySessionStore(
        private val saveResult: Boolean = true,
        private val clearResult: Boolean = true
    ) : SupabaseSessionStore {
        var saved: StoredSupabaseSession? = null
        var saveCount: Int = 0
        var clearCount: Int = 0

        override fun load(): StoredSupabaseSession? = saved

        override fun save(session: StoredSupabaseSession): Boolean {
            saveCount++
            if (!saveResult) return false
            saved = session
            return true
        }

        override fun clear(): Boolean {
            clearCount++
            if (!clearResult) return false
            saved = null
            return true
        }
    }

    private class FakeSessionPreferences(
        var failNextPuts: Int = 0,
        var failNextRemoves: Int = 0
    ) : SessionPreferences {
        val map = mutableMapOf<String, String>()
        var putAttempts = 0
        var removeAttempts = 0

        override fun getString(key: String): String? = map[key]

        override fun putStringCommit(key: String, value: String): Boolean {
            putAttempts++
            if (failNextPuts > 0) {
                failNextPuts--
                return false
            }
            map[key] = value
            return true
        }

        override fun removeCommit(key: String): Boolean {
            removeAttempts++
            if (failNextRemoves > 0) {
                failNextRemoves--
                return false
            }
            map.remove(key)
            return true
        }
    }

    private class FakeSessionCipher : SessionCipher {
        var keyVersion = 1
        var resetCount = 0

        override fun encrypt(plaintext: ByteArray): ByteArray {
            val tag = keyVersion.toByte()
            return ByteArray(1 + plaintext.size).also { out ->
                out[0] = tag
                for (i in plaintext.indices) {
                    out[i + 1] = (plaintext[i].toInt() xor tag.toInt() xor 0x5A).toByte()
                }
            }
        }

        override fun decrypt(ciphertext: ByteArray): ByteArray {
            require(ciphertext.size > 1) { "Truncated" }
            val tag = ciphertext[0]
            require(tag == keyVersion.toByte()) { "Key was reset / unrecoverable" }
            return ByteArray(ciphertext.size - 1).also { out ->
                for (i in out.indices) {
                    out[i] = (ciphertext[i + 1].toInt() xor tag.toInt() xor 0x5A).toByte()
                }
            }
        }

        override fun resetKey() {
            resetCount++
            keyVersion++
        }
    }

    private fun fastClient(interceptor: Interceptor? = null): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(2, TimeUnit.SECONDS)
        .readTimeout(2, TimeUnit.SECONDS)
        .writeTimeout(2, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .followRedirects(false)
        .followSslRedirects(false)
        .apply { if (interceptor != null) addInterceptor(interceptor) }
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
            assertTrue(manager2.isSignedIn)
            assertEquals("u-normal", manager2.currentUserId)
            assertFalse(manager2.isOwner)
            assertTrue(manager2.authState.value is AuthState.SignedIn)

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
            store.saved = StoredSupabaseSession(
                refreshToken = "persisted_ref",
                accessToken = "expired_tok",
                userId = "u-offline",
                email = "offline@example.invalid",
                expiresAtEpochSec = 100L,
                backendOrigin = "http://127.0.0.1:${server.port}"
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

            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
            assertTrue(manager.restoreSessionIfNeeded())
            assertTrue(manager.isSignedIn)
            assertEquals("persisted_ref", store.saved?.refreshToken)
            assertEquals(0, store.clearCount)

            server.enqueue(MockResponse().setResponseCode(503).setBody("""{"message":"Service unavailable"}"""))
            val ex503 = runCatching { manager.getValidAccessToken() }.exceptionOrNull()
            assertTrue(ex503 is SupabaseTransientAuthException)
            assertTrue(manager.isSignedIn)
            assertEquals("persisted_ref", store.saved?.refreshToken)
            assertEquals(0, store.clearCount)

            server.enqueue(MockResponse().setResponseCode(429).setBody("""{"message":"Rate limited"}"""))
            val ex429 = runCatching { manager.getValidAccessToken() }.exceptionOrNull()
            assertTrue(ex429 is SupabaseTransientAuthException)
            assertTrue(manager.isSignedIn)
            assertEquals("persisted_ref", store.saved?.refreshToken)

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
    fun http408DuringRefreshAndOwnerCheckPreservesSavedSession() = runTest {
        val server = MockWebServer()
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        try {
            val store = InMemorySessionStore()
            val url = "http://127.0.0.1:${server.port}/"
            store.saved = StoredSupabaseSession(
                refreshToken = "timeout_ref",
                accessToken = "expired_tok",
                userId = "u-timeout",
                email = "timeout@example.invalid",
                expiresAtEpochSec = 100L,
                backendOrigin = "http://127.0.0.1:${server.port}"
            )
            val manager = SupabaseSessionManager(
                rawUrl = url,
                rawPublishableKey = "sb_publishable_test",
                allowLocalHttp = true,
                authClient = SupabaseAuthClient(httpClient = fastClient(), clockSec = { 5000L }),
                clockSec = { 5000L },
                sessionStore = store
            )

            // 1. HTTP 408 during startup refresh keeps session intact
            server.enqueue(MockResponse().setResponseCode(408).setBody("""{"message":"Request Timeout"}"""))
            assertTrue(manager.restoreSessionIfNeeded())
            assertTrue(manager.isSignedIn)
            assertEquals("timeout_ref", store.saved?.refreshToken)
            assertEquals(0, store.clearCount)

            // 2. HTTP 408 during getValidAccessToken throws SupabaseTransientAuthException, NOT logout
            server.enqueue(MockResponse().setResponseCode(408).setBody("""{"message":"Request Timeout"}"""))
            val ex408 = runCatching { manager.getValidAccessToken() }.exceptionOrNull()
            assertTrue(ex408 is SupabaseTransientAuthException)
            assertTrue(manager.isSignedIn)
            assertEquals("timeout_ref", store.saved?.refreshToken)
            assertEquals(0, store.clearCount)

            // 3. HTTP 408 during owner check preserves session and fails closed (returns false)
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"access_token":"fresh_tok","refresh_token":"timeout_ref_2","expires_in":3600,"user":{"id":"u-timeout","email":"timeout@example.invalid"}}"""
                )
            )
            server.enqueue(MockResponse().setResponseCode(408))
            assertFalse(manager.verifyOwnerLive())
            assertTrue(manager.isSignedIn)
            assertEquals("timeout_ref_2", store.saved?.refreshToken)
            assertEquals(0, store.clearCount)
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
    fun logoutDuringInFlightRefreshDoesNotRestoreOrPersistSession() = runTest {
        val server = MockWebServer()
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        try {
            val store = InMemorySessionStore()
            val url = "http://127.0.0.1:${server.port}/"
            store.saved = StoredSupabaseSession(
                refreshToken = "ref_before_logout",
                accessToken = "expired_tok",
                userId = "u-race",
                email = "race@example.invalid",
                expiresAtEpochSec = 100L,
                backendOrigin = "http://127.0.0.1:${server.port}"
            )

            val refreshInFlight = CountDownLatch(1)
            val allowRefreshToReturn = CountDownLatch(1)
            val gateInterceptor = Interceptor { chain ->
                val req = chain.request()
                val response = chain.proceed(req)
                if (req.url.queryParameter("grant_type") == "refresh_token") {
                    refreshInFlight.countDown()
                    check(allowRefreshToReturn.await(5, TimeUnit.SECONDS))
                }
                response
            }

            var signedInCallbacks = 0
            val manager = SupabaseSessionManager(
                rawUrl = url,
                rawPublishableKey = "sb_publishable_test",
                allowLocalHttp = true,
                authClient = SupabaseAuthClient(httpClient = fastClient(gateInterceptor), clockSec = { 5000L }),
                clockSec = { 5000L },
                onSignedIn = { signedInCallbacks++ },
                sessionStore = store
            )

            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"access_token":"resurrected_tok","refresh_token":"resurrected_ref","expires_in":3600,"user":{"id":"u-race","email":"race@example.invalid"}}"""
                )
            )

            val refreshJob = async(Dispatchers.IO) {
                manager.restoreSessionIfNeeded()
            }

            assertTrue(withContext(Dispatchers.IO) { refreshInFlight.await(5, TimeUnit.SECONDS) })

            // Explicit logout happens while refresh HTTP call is already in flight
            manager.clearSessionLocally()
            assertFalse(manager.isSignedIn)
            assertNull(store.saved)

            // Now let the delayed refresh 200 OK finish
            allowRefreshToReturn.countDown()
            assertFalse(refreshJob.await())

            assertFalse("Logged-out session must NOT be resurrected by delayed refresh", manager.isSignedIn)
            assertTrue(manager.authState.value is AuthState.SignedOut)
            assertNull("Delayed refresh must NOT persist token after logout", store.saved)
            assertEquals(0, store.saveCount)
            assertEquals(0, signedInCallbacks)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun accountSwitchDuringRefreshDoesNotOverwriteOrClearNewAccount() = runTest {
        val server = MockWebServer()
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        try {
            val store = InMemorySessionStore()
            val url = "http://127.0.0.1:${server.port}/"
            store.saved = StoredSupabaseSession(
                refreshToken = "ref_a",
                accessToken = "expired_a",
                userId = "user-a",
                email = "a@example.invalid",
                expiresAtEpochSec = 100L,
                backendOrigin = "http://127.0.0.1:${server.port}"
            )

            val refreshAInFlight = CountDownLatch(1)
            val allowRefreshAToReturn = CountDownLatch(1)
            val refreshCalls = AtomicInteger(0)
            val gateInterceptor = Interceptor { chain ->
                val req = chain.request()
                val isRefresh = req.url.queryParameter("grant_type") == "refresh_token"
                val response = chain.proceed(req)
                if (isRefresh && refreshCalls.incrementAndGet() == 1) {
                    refreshAInFlight.countDown()
                    check(allowRefreshAToReturn.await(5, TimeUnit.SECONDS))
                }
                response
            }

            val manager = SupabaseSessionManager(
                rawUrl = url,
                rawPublishableKey = "sb_publishable_test",
                allowLocalHttp = true,
                authClient = SupabaseAuthClient(httpClient = fastClient(gateInterceptor), clockSec = { 5000L }),
                clockSec = { 5000L },
                sessionStore = store
            )

            // Queue response for A's refresh, then B's sign-in + owner check
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"access_token":"tok_a_new","refresh_token":"ref_a_new","expires_in":3600,"user":{"id":"user-a","email":"a@example.invalid"}}"""
                )
            )
            val refreshAJob = async(Dispatchers.IO) {
                runCatching { manager.getValidAccessToken() }
            }

            assertTrue(withContext(Dispatchers.IO) { refreshAInFlight.await(5, TimeUnit.SECONDS) })

            // Switch account: logout A and sign in as B while A's refresh response is in flight
            manager.clearSessionLocally()
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"access_token":"tok_b","refresh_token":"ref_b","expires_in":3600,"user":{"id":"user-b","email":"b@example.invalid"}}"""
                )
            )
            server.enqueue(MockResponse().setResponseCode(200).setBody("false"))
            assertTrue(manager.signIn("b@example.invalid", "PassB123!") is AuthResult.Authenticated)
            assertEquals("user-b", manager.currentUserId)

            // Release A's delayed refresh response
            allowRefreshAToReturn.countDown()
            val refreshAResult = refreshAJob.await()
            assertTrue(refreshAResult.exceptionOrNull() is SupabaseAuthExpiredException)

            // Account B must be completely untouched
            assertTrue(manager.isSignedIn)
            assertEquals("user-b", manager.currentUserId)
            assertEquals("b@example.invalid", manager.currentEmail)
            assertFalse(manager.isOwner)
            assertEquals("ref_b", store.saved?.refreshToken)
            assertEquals("user-b", store.saved?.userId)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun delayedOwnerVerificationAfterAccountSwitchDoesNotEscalateOrLogoutNewAccount() = runTest {
        val server = MockWebServer()
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        try {
            val store = InMemorySessionStore()
            val url = "http://127.0.0.1:${server.port}/"
            val adminRpcInFlight = CountDownLatch(1)
            val allowAdminRpcToReturn = CountDownLatch(1)
            val ownerChecks = AtomicInteger(0)

            val gateInterceptor = Interceptor { chain ->
                val req = chain.request()
                val isOwnerRpc = req.url.encodedPath.endsWith("/rpc/is_current_user_owner")
                val callIdx = if (isOwnerRpc) ownerChecks.incrementAndGet() else 0
                if (callIdx == 2) {
                    adminRpcInFlight.countDown()
                    check(allowAdminRpcToReturn.await(5, TimeUnit.SECONDS))
                }
                chain.proceed(req)
            }

            val manager = SupabaseSessionManager(
                rawUrl = url,
                rawPublishableKey = "sb_publishable_test",
                allowLocalHttp = true,
                authClient = SupabaseAuthClient(httpClient = fastClient(gateInterceptor), clockSec = { 1000L }),
                clockSec = { 1000L },
                sessionStore = store
            )

            // 1. Sign in as admin A
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"access_token":"tok_admin","refresh_token":"ref_admin","expires_in":3600,"user":{"id":"admin-a","email":"admin@example.invalid"}}"""
                )
            )
            server.enqueue(MockResponse().setResponseCode(200).setBody("true")) // ownerCheck #1
            assertTrue(manager.signIn("admin@example.invalid", "AdminPass1!") is AuthResult.Authenticated)
            assertTrue(manager.isOwner)

            // 2. Start verifyOwnerLive() for admin A (ownerCheck #2 pauses before reaching server)
            val verifyJob = async(Dispatchers.IO) { manager.verifyOwnerLive() }
            assertTrue(withContext(Dispatchers.IO) { adminRpcInFlight.await(5, TimeUnit.SECONDS) })

            // 3. Switch to normal user B while admin A's owner check is in flight
            manager.clearSessionLocally()
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"access_token":"tok_b","refresh_token":"ref_b","expires_in":3600,"user":{"id":"user-b","email":"b@example.invalid"}}"""
                )
            )
            server.enqueue(MockResponse().setResponseCode(200).setBody("false")) // ownerCheck #3
            assertTrue(manager.signIn("b@example.invalid", "UserPass1!") is AuthResult.Authenticated)
            assertEquals("user-b", manager.currentUserId)
            assertFalse(manager.isOwner)

            // 4. Queue delayed `true` for admin A's paused request and release it
            server.enqueue(MockResponse().setResponseCode(200).setBody("true"))
            allowAdminRpcToReturn.countDown()
            assertFalse("Stale owner verification must not succeed for new account", verifyJob.await())

            assertEquals("user-b", manager.currentUserId)
            assertFalse("Delayed admin RPC must NEVER escalate User B to owner", manager.isOwner)
            assertTrue(manager.isSignedIn)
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
            val url = "http://127.0.0.1:${server.port}/"
            store.saved = StoredSupabaseSession(
                refreshToken = "ref_1",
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
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"access_token":"fresh_tok","refresh_token":"ref_2","expires_in":3600,"user":{"id":"u-rpc","email":"rpc@example.invalid"}}"""
                )
            )
            server.enqueue(MockResponse().setResponseCode(200).setBody("true"))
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
                    """{"access_token":"new_adm_tok","refresh_token":"new_adm_ref","expires_in":3600,"user":{"id":"u-admin","email":"admin@example.invalid"}}"""
                )
            )
            server.enqueue(MockResponse().setResponseCode(503))

            assertTrue(manager.restoreSessionIfNeeded())
            assertTrue(manager.isSignedIn)
            assertEquals("new_adm_ref", store.saved?.refreshToken)
            assertFalse("Owner flag must fail closed on transient RPC failure", manager.isOwner)

            server.enqueue(MockResponse().setResponseCode(200).setBody("true"))
            assertTrue(manager.restoreSessionIfNeeded())
            assertTrue(manager.isOwner)
            assertEquals("new_adm_ref", store.saved?.refreshToken)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun adminVerificationFailsClosedDuringTemporaryOutagesWhileKeepingSession() = runTest {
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

            // Disconnect must block privileged verification (return false) while preserving session
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
            assertFalse(manager.verifyOwnerLive())
            assertTrue(manager.isSignedIn)
            assertEquals("adm_ref", store.saved?.refreshToken)

            // HTTP 503 must also block privileged verification while preserving session
            server.enqueue(MockResponse().setResponseCode(503))
            assertFalse(manager.verifyOwnerLive())
            assertTrue(manager.isSignedIn)
            assertEquals("adm_ref", store.saved?.refreshToken)

            // HTTP 408 must also block privileged verification while preserving session
            server.enqueue(MockResponse().setResponseCode(408))
            assertFalse(manager.verifyOwnerLive())
            assertTrue(manager.isSignedIn)
            assertEquals("adm_ref", store.saved?.refreshToken)

            // Once server recovers with 200 true, live verification succeeds again
            server.enqueue(MockResponse().setResponseCode(200).setBody("true"))
            assertTrue(manager.verifyOwnerLive())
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

    @Test
    fun failedEncryptedStorageWriteRetriesClearsStaleAndReportsUnpersisted() = runTest {
        val prefs = FakeSessionPreferences()
        val cipher = FakeSessionCipher()
        val store = AndroidKeystoreSessionStore(preferences = prefs, cipher = cipher)

        val session1 = StoredSupabaseSession(
            refreshToken = "stale_ref",
            accessToken = "stale_tok",
            userId = "u1",
            email = "u1@example.invalid",
            expiresAtEpochSec = 5000L,
            backendOrigin = "https://demo.supabase.co:443"
        )
        assertTrue(store.save(session1))
        assertEquals(session1, store.load())

        // Next save fails both commit() attempts -> clears stale token and returns false
        prefs.failNextPuts = 2
        val session2 = session1.copy(refreshToken = "new_ref", accessToken = "new_tok")
        assertFalse(store.save(session2))
        assertEquals(3, prefs.putAttempts) // 1 initial + 2 failed attempts
        assertNull("Stale session must be cleared after failed write", store.load())

        // SessionManager reflects unpersisted state when store.save returns false
        val server = MockWebServer()
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        try {
            val failingSaveStore = InMemorySessionStore(saveResult = false)
            val manager = SupabaseSessionManager(
                rawUrl = "http://127.0.0.1:${server.port}/",
                rawPublishableKey = "sb_publishable_test",
                allowLocalHttp = true,
                authClient = SupabaseAuthClient(httpClient = fastClient(), clockSec = { 1000L }),
                clockSec = { 1000L },
                sessionStore = failingSaveStore
            )
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"access_token":"tok","refresh_token":"ref","expires_in":3600,"user":{"id":"u-mem","email":"m@example.invalid"}}"""
                )
            )
            server.enqueue(MockResponse().setResponseCode(200).setBody("false"))
            assertTrue(manager.signIn("m@example.invalid", "Pass1234!") is AuthResult.Authenticated)
            assertTrue(manager.isSignedIn)
            assertFalse(manager.isSessionPersisted)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun failedEncryptedStorageDeleteDestroysKeySoBlobIsUnrecoverable() = runTest {
        val prefs = FakeSessionPreferences()
        val cipher = FakeSessionCipher()
        val store = AndroidKeystoreSessionStore(preferences = prefs, cipher = cipher)

        val session = StoredSupabaseSession(
            refreshToken = "secret_ref",
            accessToken = "secret_tok",
            userId = "u-delete",
            email = "del@example.invalid",
            expiresAtEpochSec = 9999L,
            backendOrigin = "https://demo.supabase.co:443"
        )
        assertTrue(store.save(session))
        assertNotNull(prefs.getString(AndroidKeystoreSessionStore.KEY_SESSION_BLOB))

        // Both removeCommit() calls fail -> key must be reset so leftover blob cannot be decrypted
        prefs.failNextRemoves = 2
        assertFalse(store.clear())
        assertEquals(2, prefs.removeAttempts)
        assertEquals(1, cipher.resetCount)
        assertNull("Leftover ciphertext must be unrecoverable after key reset", store.load())

        // SessionManager still clears in-memory state cleanly even if store.clear returns false
        val failingClearStore = InMemorySessionStore(clearResult = false).apply {
            saved = session.copy(backendOrigin = "https://demo.supabase.co:443")
        }
        val manager = SupabaseSessionManager(
            rawUrl = "https://demo.supabase.co",
            rawPublishableKey = "sb_publishable_test",
            allowLocalHttp = false,
            sessionStore = failingClearStore
        )
        assertTrue(manager.isSignedIn)
        manager.clearSessionLocally()
        assertFalse(manager.isSignedIn)
        assertTrue(manager.authState.value is AuthState.SignedOut)
        assertFalse(manager.isSessionPersisted)
        assertEquals(1, failingClearStore.clearCount)
    }

    @Test
    fun staleRpc401AfterAccountSwitchDoesNotRefreshOrClearNewAccount() = runTest {
        val server = MockWebServer()
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        try {
            val store = InMemorySessionStore()
            val url = "http://127.0.0.1:${server.port}/"
            val rpc401Arrived = CountDownLatch(1)
            val allowRpc401ToReturn = CountDownLatch(1)

            val gateInterceptor = Interceptor { chain ->
                val req = chain.request()
                val res = chain.proceed(req)
                if (req.url.encodedPath.endsWith("/rpc/get_catalogue_version")) {
                    rpc401Arrived.countDown()
                    check(allowRpc401ToReturn.await(5, TimeUnit.SECONDS))
                }
                res
            }

            val manager = SupabaseSessionManager(
                rawUrl = url,
                rawPublishableKey = "sb_publishable_test",
                allowLocalHttp = true,
                authClient = SupabaseAuthClient(httpClient = fastClient(), clockSec = { 1000L }),
                clockSec = { 1000L },
                sessionStore = store
            )
            val rpc = SupabaseRpcClient(manager, httpClient = fastClient(gateInterceptor))

            // Sign in as User A
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"access_token":"tok_a","refresh_token":"ref_a","expires_in":3600,"user":{"id":"user-a","email":"a@example.invalid"}}"""
                )
            )
            server.enqueue(MockResponse().setResponseCode(200).setBody("false"))
            assertTrue(manager.signIn("a@example.invalid", "PassA123!") is AuthResult.Authenticated)

            // Queue 401 for User A's RPC call
            server.enqueue(MockResponse().setResponseCode(401).setBody("""{"message":"JWT expired"}"""))
            val rpcJob = async(Dispatchers.IO) {
                runCatching { rpc.callRpcJson("get_catalogue_version", JsonObject()) }
            }
            assertTrue(withContext(Dispatchers.IO) { rpc401Arrived.await(5, TimeUnit.SECONDS) })

            // Switch to User B before User A's 401 is handled
            manager.clearSessionLocally()
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"access_token":"tok_b","refresh_token":"ref_b","expires_in":3600,"user":{"id":"user-b","email":"b@example.invalid"}}"""
                )
            )
            server.enqueue(MockResponse().setResponseCode(200).setBody("false"))
            assertTrue(manager.signIn("b@example.invalid", "PassB123!") is AuthResult.Authenticated)

            // Release User A's 401
            allowRpc401ToReturn.countDown()
            val thrown = rpcJob.await().exceptionOrNull()
            assertTrue(thrown is SupabaseAuthExpiredException)

            // User B must remain signed in and untouched
            assertTrue(manager.isSignedIn)
            assertEquals("user-b", manager.currentUserId)
            assertEquals("ref_b", store.saved?.refreshToken)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun oldAdminResponseCannotSignOutNewUser() = runTest {
        val server = MockWebServer()
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        try {
            val store = InMemorySessionStore()
            val url = "http://127.0.0.1:${server.port}/"
            val adminRpcArrived = CountDownLatch(1)
            val allowAdminRpcToReturn = CountDownLatch(1)

            val gateInterceptor = Interceptor { chain ->
                val req = chain.request()
                val res = chain.proceed(req)
                if (req.url.encodedPath.endsWith("/rpc/admin_list_companies")) {
                    adminRpcArrived.countDown()
                    check(allowAdminRpcToReturn.await(5, TimeUnit.SECONDS))
                }
                res
            }

            val manager = SupabaseSessionManager(
                rawUrl = url,
                rawPublishableKey = "sb_publishable_test",
                allowLocalHttp = true,
                authClient = SupabaseAuthClient(httpClient = fastClient(), clockSec = { 1000L }),
                clockSec = { 1000L },
                sessionStore = store
            )
            val rpc = SupabaseRpcClient(manager, httpClient = fastClient(gateInterceptor))

            // 1. Admin A signs in
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"access_token":"tok_admin_a","refresh_token":"ref_admin_a","expires_in":3600,"user":{"id":"admin-a","email":"admin@example.invalid"}}"""
                )
            )
            server.enqueue(MockResponse().setResponseCode(200).setBody("true"))
            assertTrue(manager.signIn("admin@example.invalid", "AdminPass1!") is AuthResult.Authenticated)
            assertTrue(manager.isOwner)

            // 2. Admin A starts an admin RPC that will return HTTP 401
            server.enqueue(MockResponse().setResponseCode(401).setBody("""{"message":"JWT expired"}"""))
            val adminCallJob = async(Dispatchers.IO) {
                runCatching { rpc.callRpcJson("admin_list_companies", JsonObject()) }
            }
            assertTrue(withContext(Dispatchers.IO) { adminRpcArrived.await(5, TimeUnit.SECONDS) })

            // 3. Switch accounts: sign out Admin A and sign in User B
            manager.clearSessionLocally()
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"access_token":"tok_user_b","refresh_token":"ref_user_b","expires_in":3600,"user":{"id":"user-b","email":"b@example.invalid"}}"""
                )
            )
            server.enqueue(MockResponse().setResponseCode(200).setBody("false"))
            assertTrue(manager.signIn("b@example.invalid", "UserPass1!") is AuthResult.Authenticated)
            assertEquals("user-b", manager.currentUserId)
            assertFalse(manager.isOwner)

            // 4. Release Admin A's delayed 401 and pass it through AdminViewModel's error handler
            allowAdminRpcToReturn.countDown()
            val error = adminCallJob.await().exceptionOrNull()
            assertTrue(error is SupabaseAuthExpiredException)

            val updatedAdminState = reduceAdminError(
                AdminUiState(isLoading = true, isWorking = true, progressMessage = "Loading companies..."),
                error!!
            )
            assertFalse(updatedAdminState.isLoading)
            assertFalse(updatedAdminState.isWorking)
            assertNull(updatedAdminState.progressMessage)
            assertEquals(error.message, updatedAdminState.errorMessage)
            assertFalse(updatedAdminState.accessRevoked)

            // 5. User B's session and persisted token must remain completely intact
            assertTrue("Stale admin error must NOT sign out User B", manager.isSignedIn)
            assertTrue(manager.authState.value is AuthState.SignedIn)
            assertEquals("user-b", manager.currentUserId)
            assertEquals("ref_user_b", store.saved?.refreshToken)
            assertEquals("tok_user_b", store.saved?.accessToken)
            assertFalse(manager.isOwner)
        } finally {
            server.shutdown()
        }
    }
}
