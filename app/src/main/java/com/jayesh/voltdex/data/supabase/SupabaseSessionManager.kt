package com.jayesh.voltdex.data.supabase

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl

/**
 * In-memory-only session coordinator.
 *
 * Guarantees:
 * - Cold start (including process recreation) ALWAYS starts at [AuthState.SignedOut].
 * - Rotation, file picker return, and resuming an active process keep the session in memory.
 * - Concurrent API callers share a single Mutex-protected token refresh.
 * - Any refresh/auth failure clears privileged state and returns to [AuthState.SignedOut].
 * - Owner status is always confirmed server-side before exposing admin operations.
 */
class SupabaseSessionManager(
    private val rawUrl: String?,
    private val rawPublishableKey: String?,
    private val allowLocalHttp: Boolean,
    private val authClient: SupabaseAuthClient = SupabaseAuthClient(),
    private val clockSec: () -> Long = { System.currentTimeMillis() / 1000L },
    private val onSignedIn: ((SupabaseSession) -> Unit)? = null,
    private val onSignedOut: (() -> Unit)? = null
) {
    private val refreshMutex = Mutex()

    @Volatile
    private var currentSession: SupabaseSession? = null

    private val _authState = MutableStateFlow<AuthState>(AuthState.SignedOut)
    val authState: StateFlow<AuthState> = _authState.asStateFlow()

    val configValidation: SupabaseConfig.ValidationResult =
        SupabaseConfig.validate(rawUrl, rawPublishableKey, allowLocalHttp)

    val validConfig: SupabaseConfig.ValidationResult.Valid?
        get() = configValidation as? SupabaseConfig.ValidationResult.Valid

    val baseUrl: HttpUrl?
        get() = validConfig?.baseUrl

    val publishableKey: String?
        get() = validConfig?.publishableKey

    val isSignedIn: Boolean
        get() = currentSession != null

    val isOwner: Boolean
        get() = currentSession?.isOwner == true

    val currentUserId: String?
        get() = currentSession?.userId

    val currentEmail: String?
        get() = currentSession?.email

    suspend fun signIn(email: String, password: String): AuthResult {
        val cfg = validConfig ?: return unconfiguredResult()
        _authState.value = AuthState.Loading
        val result = authClient.signIn(cfg.baseUrl, cfg.publishableKey, email, password)
        return handleAuthResult(result)
    }

    suspend fun signUp(email: String, password: String): AuthResult {
        val cfg = validConfig ?: return unconfiguredResult()
        _authState.value = AuthState.Loading
        val result = authClient.signUp(cfg.baseUrl, cfg.publishableKey, email, password)
        return handleAuthResult(result)
    }

    private fun handleAuthResult(result: AuthResult): AuthResult {
        return when (result) {
            is AuthResult.Authenticated -> {
                currentSession = result.session
                _authState.value = AuthState.SignedIn(
                    userId = result.session.userId,
                    email = result.session.email,
                    isOwner = result.session.isOwner,
                    expiresAtEpochSec = result.session.expiresAtEpochSec
                )
                onSignedIn?.invoke(result.session)
                result
            }
            is AuthResult.ConfirmationRequired,
            is AuthResult.Error -> {
                currentSession = null
                _authState.value = AuthState.SignedOut
                result
            }
        }
    }

    /**
     * Returns a fresh valid access token for the current in-memory session, refreshing safely
     * under a Mutex if near expiry. Throws [SupabaseAuthExpiredException] when signed out or
     * when refresh fails so callers never silently proceed unauthenticated.
     */
    suspend fun getValidAccessToken(): String {
        val cfg = validConfig ?: throw SupabaseAuthExpiredException("Supabase is not configured.")
        val snapshot = currentSession ?: throw SupabaseAuthExpiredException("Not signed in.")
        if (clockSec() + REFRESH_SKEW_SECONDS < snapshot.expiresAtEpochSec) {
            return snapshot.accessToken
        }

        return refreshMutex.withLock {
            val latest = currentSession ?: throw SupabaseAuthExpiredException("Not signed in.")
            if (clockSec() + REFRESH_SKEW_SECONDS < latest.expiresAtEpochSec) {
                return@withLock latest.accessToken
            }

            when (val refreshed = authClient.refreshSession(cfg.baseUrl, cfg.publishableKey, latest.refreshToken)) {
                is AuthResult.Authenticated -> {
                    currentSession = refreshed.session
                    _authState.value = AuthState.SignedIn(
                        userId = refreshed.session.userId,
                        email = refreshed.session.email,
                        isOwner = refreshed.session.isOwner,
                        expiresAtEpochSec = refreshed.session.expiresAtEpochSec
                    )
                    refreshed.session.accessToken
                }
                is AuthResult.Error -> {
                    if (!refreshed.isOffline) {
                        clearSessionLocally()
                    }
                    throw SupabaseAuthExpiredException(refreshed.message)
                }
                is AuthResult.ConfirmationRequired -> {
                    clearSessionLocally()
                    throw SupabaseAuthExpiredException()
                }
            }
        }
    }

    /**
     * Performs a live server-side check confirming the current session belongs to the
     * designated owner bound in `private.app_owner`. Immediately revokes local admin UI
     * state if ownership has been removed or expired.
     */
    suspend fun verifyOwnerLive(): Boolean {
        val cfg = validConfig ?: return false
        val token = try {
            getValidAccessToken()
        } catch (_: SupabaseAuthExpiredException) {
            return false
        }
        return try {
            val serverSaysOwner = authClient.checkIsOwner(cfg.baseUrl, cfg.publishableKey, token)
            val latest = currentSession
            if (latest != null && latest.isOwner != serverSaysOwner) {
                currentSession = latest.copy(isOwner = serverSaysOwner)
                _authState.value = AuthState.SignedIn(
                    userId = latest.userId,
                    email = latest.email,
                    isOwner = serverSaysOwner,
                    expiresAtEpochSec = latest.expiresAtEpochSec
                )
            }
            serverSaysOwner
        } catch (_: SupabaseAuthExpiredException) {
            clearSessionLocally()
            false
        }
    }

    suspend fun signOut() {
        val cfg = validConfig
        val tokenToRevoke = currentSession?.accessToken
        clearSessionLocally()
        if (cfg != null && !tokenToRevoke.isNullOrBlank()) {
            authClient.signOut(cfg.baseUrl, cfg.publishableKey, tokenToRevoke)
        }
    }

    fun clearSessionLocally() {
        currentSession = null
        _authState.value = AuthState.SignedOut
        onSignedOut?.invoke()
    }

    private fun unconfiguredResult(): AuthResult.Error = when (val c = configValidation) {
        is SupabaseConfig.ValidationResult.NotConfigured ->
            AuthResult.Error(message = c.reason, isNotConfigured = true)
        is SupabaseConfig.ValidationResult.Invalid ->
            AuthResult.Error(message = c.reason, isNotConfigured = true)
        is SupabaseConfig.ValidationResult.Valid ->
            AuthResult.Error(message = "Configuration error.", isNotConfigured = true)
    }

    companion object {
        private const val REFRESH_SKEW_SECONDS = 60L
    }
}
