package com.jayesh.voltdex.data.supabase

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl

/**
 * Coordinates authenticated Supabase sessions with optional encrypted persistence.
 *
 * Guarantees:
 * - When a [SupabaseSessionStore] is attached, valid sessions restore immediately across
 *   process death, reboot, and APK upgrades without storing user passwords.
 * - Restored sessions ALWAYS start with `isOwner = false` until confirmed server-side
 *   by the `is_current_user_owner` RPC.
 * - Concurrent callers share a single Mutex-protected token refresh, and rotated refresh
 *   tokens are immediately persisted to encrypted storage.
 * - Temporary offline/network/5xx/429 failures NEVER log users out or erase saved tokens.
 * - Invalid/revoked sessions and explicit sign-out completely clear memory and disk state.
 */
class SupabaseSessionManager(
    private val rawUrl: String?,
    private val rawPublishableKey: String?,
    private val allowLocalHttp: Boolean,
    private val authClient: SupabaseAuthClient = SupabaseAuthClient(),
    private val clockSec: () -> Long = { System.currentTimeMillis() / 1000L },
    private val onSignedIn: ((SupabaseSession) -> Unit)? = null,
    private val onSignedOut: (() -> Unit)? = null,
    private val sessionStore: SupabaseSessionStore? = null
) {
    private val refreshMutex = Mutex()

    @Volatile
    private var currentSession: SupabaseSession? = null

    @Volatile
    private var needsLiveVerification: Boolean = false

    @Volatile
    private var hasNotifiedSignedIn: Boolean = false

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

    init {
        restorePersistedSessionSync()
    }

    private fun restorePersistedSessionSync() {
        val cfg = validConfig ?: return
        val store = sessionStore ?: return
        val stored = store.load() ?: return
        val expectedOrigin = StoredSessionCodecOrigin.from(cfg.baseUrl)
        if (!stored.isStructurallyValid() || stored.backendOrigin != expectedOrigin) {
            store.clear()
            return
        }
        // Fail closed on admin privilege until live server RPC confirms ownership.
        val restored = SupabaseSession(
            accessToken = stored.accessToken,
            refreshToken = stored.refreshToken,
            userId = stored.userId,
            email = stored.email,
            expiresAtEpochSec = stored.expiresAtEpochSec,
            isOwner = false
        )
        currentSession = restored
        needsLiveVerification = true
        hasNotifiedSignedIn = false
        _authState.value = restored.toSignedInState()
    }

    suspend fun signIn(email: String, password: String): AuthResult {
        val cfg = validConfig ?: return unconfiguredResult()
        _authState.value = AuthState.Loading
        val result = authClient.signIn(cfg.baseUrl, cfg.publishableKey, email, password)
        return handleAuthResult(cfg, result)
    }

    suspend fun signUp(email: String, password: String): AuthResult {
        val cfg = validConfig ?: return unconfiguredResult()
        _authState.value = AuthState.Loading
        val result = authClient.signUp(cfg.baseUrl, cfg.publishableKey, email, password)
        return handleAuthResult(cfg, result)
    }

    private fun handleAuthResult(
        cfg: SupabaseConfig.ValidationResult.Valid,
        result: AuthResult
    ): AuthResult {
        return when (result) {
            is AuthResult.Authenticated -> {
                applyAuthenticatedSession(cfg, result.session, forceNotifySignedIn = true)
                needsLiveVerification = false
                result
            }
            is AuthResult.ConfirmationRequired,
            is AuthResult.Error -> {
                currentSession = null
                needsLiveVerification = false
                hasNotifiedSignedIn = false
                sessionStore?.clear()
                _authState.value = AuthState.SignedOut
                result
            }
        }
    }

    /**
     * Restores and refreshes a persisted session on cold start or reconnect, and verifies
     * owner status through the server-side RPC. Temporary network/5xx/429 failures keep
     * the user signed in with saved encrypted credentials intact.
     */
    suspend fun restoreSessionIfNeeded(): Boolean {
        val cfg = validConfig ?: return false
        val snapshot = currentSession ?: return false
        if (!needsLiveVerification && hasNotifiedSignedIn && !isTokenNearExpiry(snapshot)) {
            return true
        }

        return refreshMutex.withLock {
            val latest = currentSession ?: return@withLock false
            if (!needsLiveVerification && hasNotifiedSignedIn && !isTokenNearExpiry(latest)) {
                return@withLock true
            }

            if (latest.accessToken.isBlank() || isTokenNearExpiry(latest)) {
                return@withLock when (refreshLocked(cfg, latest)) {
                    RefreshOutcome.Refreshed -> {
                        notifySignedInIfNeeded()
                        true
                    }
                    RefreshOutcome.TransientFailure -> {
                        needsLiveVerification = true
                        notifySignedInIfNeeded()
                        true
                    }
                    RefreshOutcome.Rejected -> false
                }
            }

            when (authClient.checkOwnerStatus(cfg.baseUrl, cfg.publishableKey, latest.accessToken)) {
                OwnerCheckResult.Owner -> {
                    updateOwnerStatusLocked(true)
                    needsLiveVerification = false
                    notifySignedInIfNeeded()
                    true
                }
                OwnerCheckResult.NotOwner -> {
                    updateOwnerStatusLocked(false)
                    needsLiveVerification = false
                    notifySignedInIfNeeded()
                    true
                }
                OwnerCheckResult.Unauthorized -> {
                    when (refreshLocked(cfg, latest)) {
                        RefreshOutcome.Refreshed -> {
                            notifySignedInIfNeeded()
                            true
                        }
                        RefreshOutcome.TransientFailure -> {
                            needsLiveVerification = true
                            notifySignedInIfNeeded()
                            true
                        }
                        RefreshOutcome.Rejected -> false
                    }
                }
                OwnerCheckResult.TransientFailure -> {
                    needsLiveVerification = true
                    notifySignedInIfNeeded()
                    true
                }
            }
        }
    }

    /**
     * Returns a fresh valid access token for the current session, refreshing safely
     * under a Mutex if near expiry.
     * - Throws [SupabaseTransientAuthException] on temporary offline/5xx/429 failures
     *   (never logs the user out or clears saved tokens).
     * - Throws [SupabaseAuthExpiredException] when signed out or when refresh is rejected
     *   as invalid/revoked (clears saved session).
     */
    suspend fun getValidAccessToken(): String {
        val cfg = validConfig ?: throw SupabaseAuthExpiredException("Supabase is not configured.")
        val snapshot = currentSession ?: throw SupabaseAuthExpiredException("Not signed in.")
        if (snapshot.accessToken.isNotBlank() && !isTokenNearExpiry(snapshot)) {
            return snapshot.accessToken
        }

        return refreshMutex.withLock {
            val latest = currentSession ?: throw SupabaseAuthExpiredException("Not signed in.")
            if (latest.accessToken.isNotBlank() && !isTokenNearExpiry(latest)) {
                return@withLock latest.accessToken
            }
            refreshAndReturnTokenLocked(cfg, latest)
        }
    }

    /**
     * Forces a single Mutex-protected refresh after an authenticated API call returns HTTP 401.
     * If another coroutine already refreshed the token, returns the newer token immediately.
     */
    suspend fun refreshAfterUnauthorized(failedAccessToken: String): String {
        val cfg = validConfig ?: throw SupabaseAuthExpiredException("Supabase is not configured.")
        return refreshMutex.withLock {
            val latest = currentSession ?: throw SupabaseAuthExpiredException("Not signed in.")
            if (latest.accessToken.isNotBlank() && latest.accessToken != failedAccessToken) {
                return@withLock latest.accessToken
            }
            refreshAndReturnTokenLocked(cfg, latest)
        }
    }

    /**
     * Performs a live server-side check confirming the current session belongs to the
     * designated owner bound in `private.app_owner`. Immediately revokes local admin UI
     * state if ownership has been removed, without logging users out on transient failures.
     */
    suspend fun verifyOwnerLive(): Boolean {
        val cfg = validConfig ?: return false
        val token = try {
            getValidAccessToken()
        } catch (_: SupabaseTransientAuthException) {
            return currentSession?.isOwner == true
        } catch (_: SupabaseAuthExpiredException) {
            return false
        }
        return when (authClient.checkOwnerStatus(cfg.baseUrl, cfg.publishableKey, token)) {
            OwnerCheckResult.Owner -> {
                updateOwnerStatus(true)
                true
            }
            OwnerCheckResult.NotOwner -> {
                updateOwnerStatus(false)
                false
            }
            OwnerCheckResult.TransientFailure -> {
                // Do not log out or clear privileges during transient network/server errors.
                currentSession?.isOwner == true
            }
            OwnerCheckResult.Unauthorized -> {
                val refreshedToken = try {
                    refreshAfterUnauthorized(token)
                } catch (_: SupabaseTransientAuthException) {
                    return currentSession?.isOwner == true
                } catch (_: SupabaseAuthExpiredException) {
                    return false
                }
                when (authClient.checkOwnerStatus(cfg.baseUrl, cfg.publishableKey, refreshedToken)) {
                    OwnerCheckResult.Owner -> {
                        updateOwnerStatus(true)
                        true
                    }
                    OwnerCheckResult.NotOwner -> {
                        updateOwnerStatus(false)
                        false
                    }
                    OwnerCheckResult.Unauthorized -> {
                        clearSessionLocally()
                        false
                    }
                    OwnerCheckResult.TransientFailure -> currentSession?.isOwner == true
                }
            }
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
        needsLiveVerification = false
        hasNotifiedSignedIn = false
        sessionStore?.clear()
        _authState.value = AuthState.SignedOut
        onSignedOut?.invoke()
    }

    private suspend fun refreshAndReturnTokenLocked(
        cfg: SupabaseConfig.ValidationResult.Valid,
        latest: SupabaseSession
    ): String {
        return when (val result = authClient.refreshSession(cfg.baseUrl, cfg.publishableKey, latest.refreshToken)) {
            is AuthResult.Authenticated -> {
                applyAuthenticatedSession(cfg, result.session, forceNotifySignedIn = false)
                needsLiveVerification = !result.ownerVerified
                result.session.accessToken
            }
            is AuthResult.Error -> {
                if (result.isTransient) {
                    needsLiveVerification = true
                    throw SupabaseTransientAuthException(result.message, isOffline = result.isOffline)
                }
                clearSessionLocally()
                throw SupabaseAuthExpiredException(result.message)
            }
            is AuthResult.ConfirmationRequired -> {
                clearSessionLocally()
                throw SupabaseAuthExpiredException()
            }
        }
    }

    private suspend fun refreshLocked(
        cfg: SupabaseConfig.ValidationResult.Valid,
        latest: SupabaseSession
    ): RefreshOutcome {
        return when (val result = authClient.refreshSession(cfg.baseUrl, cfg.publishableKey, latest.refreshToken)) {
            is AuthResult.Authenticated -> {
                applyAuthenticatedSession(cfg, result.session, forceNotifySignedIn = false)
                needsLiveVerification = !result.ownerVerified
                RefreshOutcome.Refreshed
            }
            is AuthResult.Error -> {
                if (result.isTransient) {
                    RefreshOutcome.TransientFailure
                } else {
                    clearSessionLocally()
                    RefreshOutcome.Rejected
                }
            }
            is AuthResult.ConfirmationRequired -> {
                clearSessionLocally()
                RefreshOutcome.Rejected
            }
        }
    }

    private fun applyAuthenticatedSession(
        cfg: SupabaseConfig.ValidationResult.Valid,
        session: SupabaseSession,
        forceNotifySignedIn: Boolean
    ) {
        currentSession = session
        sessionStore?.save(
            StoredSupabaseSession(
                refreshToken = session.refreshToken,
                accessToken = session.accessToken,
                userId = session.userId,
                email = session.email,
                expiresAtEpochSec = session.expiresAtEpochSec,
                backendOrigin = StoredSessionCodecOrigin.from(cfg.baseUrl)
            )
        )
        _authState.value = session.toSignedInState()
        if (forceNotifySignedIn) {
            hasNotifiedSignedIn = true
            onSignedIn?.invoke(session)
        }
    }

    private fun notifySignedInIfNeeded() {
        val session = currentSession ?: return
        if (!hasNotifiedSignedIn) {
            hasNotifiedSignedIn = true
            onSignedIn?.invoke(session)
        }
    }

    private fun updateOwnerStatus(serverSaysOwner: Boolean) {
        val latest = currentSession ?: return
        if (latest.isOwner != serverSaysOwner) {
            val updated = latest.copy(isOwner = serverSaysOwner)
            currentSession = updated
            _authState.value = updated.toSignedInState()
        }
    }

    private fun updateOwnerStatusLocked(serverSaysOwner: Boolean) = updateOwnerStatus(serverSaysOwner)

    private fun isTokenNearExpiry(session: SupabaseSession): Boolean =
        clockSec() + REFRESH_SKEW_SECONDS >= session.expiresAtEpochSec

    private fun SupabaseSession.toSignedInState(): AuthState.SignedIn = AuthState.SignedIn(
        userId = userId,
        email = email,
        isOwner = isOwner,
        expiresAtEpochSec = expiresAtEpochSec
    )

    private fun unconfiguredResult(): AuthResult.Error = when (val c = configValidation) {
        is SupabaseConfig.ValidationResult.NotConfigured ->
            AuthResult.Error(message = c.reason, isNotConfigured = true)
        is SupabaseConfig.ValidationResult.Invalid ->
            AuthResult.Error(message = c.reason, isNotConfigured = true)
        is SupabaseConfig.ValidationResult.Valid ->
            AuthResult.Error(message = "Configuration error.", isNotConfigured = true)
    }

    private enum class RefreshOutcome {
        Refreshed,
        TransientFailure,
        Rejected
    }

    private object StoredSessionCodecOrigin {
        fun from(url: HttpUrl): String = StoredSupabaseSession.normalizeOrigin(url)
    }

    companion object {
        private const val REFRESH_SKEW_SECONDS = 60L
    }
}
