package com.jayesh.voltdex.data.supabase

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl
import java.util.concurrent.atomic.AtomicLong

/**
 * Coordinates authenticated Supabase sessions with optional encrypted persistence.
 *
 * Guarantees:
 * - When a [SupabaseSessionStore] is attached, valid sessions restore immediately across
 *   process death, reboot, and APK upgrades without storing user passwords.
 * - Restored sessions ALWAYS start with `isOwner = false` until confirmed server-side
 *   by the `is_current_user_owner` RPC.
 * - Every session mutation is fenced by a monotonic [sessionGeneration] counter so
 *   delayed refresh, sign-in, or owner-check responses can never resurrect a signed-out
 *   session, overwrite a different account, or escalate another account's privileges.
 * - Temporary offline/timeout/408/429/5xx failures NEVER log users out or erase saved
 *   tokens, while `verifyOwnerLive()` fails closed and blocks privileged operations.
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
    private val stateLock = Any()
    private val sessionGeneration = AtomicLong(0L)

    @Volatile
    private var currentSession: SupabaseSession? = null

    @Volatile
    private var needsLiveVerification: Boolean = false

    @Volatile
    private var hasNotifiedSignedIn: Boolean = false

    @Volatile
    private var _isSessionPersisted: Boolean = false

    val isSessionPersisted: Boolean
        get() = _isSessionPersisted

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

    internal fun currentSessionGeneration(): Long = sessionGeneration.get()

    init {
        restorePersistedSessionSync()
    }

    private fun restorePersistedSessionSync() {
        val cfg = validConfig ?: return
        val store = sessionStore ?: return
        val stored = store.load() ?: return
        val expectedOrigin = StoredSupabaseSession.normalizeOrigin(cfg.baseUrl)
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
        synchronized(stateLock) {
            sessionGeneration.incrementAndGet()
            currentSession = restored
            needsLiveVerification = true
            hasNotifiedSignedIn = false
            _isSessionPersisted = true
            _authState.value = restored.toSignedInState()
        }
    }

    suspend fun signIn(email: String, password: String): AuthResult {
        val cfg = validConfig ?: return unconfiguredResult()
        val requestGen = synchronized(stateLock) {
            val next = sessionGeneration.incrementAndGet()
            _authState.value = AuthState.Loading
            next
        }
        val result = authClient.signIn(cfg.baseUrl, cfg.publishableKey, email, password)
        return handleAuthResult(cfg, requestGen, result)
    }

    suspend fun signUp(email: String, password: String): AuthResult {
        val cfg = validConfig ?: return unconfiguredResult()
        val requestGen = synchronized(stateLock) {
            val next = sessionGeneration.incrementAndGet()
            _authState.value = AuthState.Loading
            next
        }
        val result = authClient.signUp(cfg.baseUrl, cfg.publishableKey, email, password)
        return handleAuthResult(cfg, requestGen, result)
    }

    private fun handleAuthResult(
        cfg: SupabaseConfig.ValidationResult.Valid,
        expectedGen: Long,
        result: AuthResult
    ): AuthResult {
        var shouldNotifySignedIn = false
        synchronized(stateLock) {
            if (sessionGeneration.get() != expectedGen) {
                // Another sign-in or explicit sign-out superseded this request.
                return result
            }
            when (result) {
                is AuthResult.Authenticated -> {
                    sessionGeneration.incrementAndGet()
                    applyAuthenticatedSessionLocked(cfg, result.session)
                    needsLiveVerification = !result.ownerVerified
                    hasNotifiedSignedIn = true
                    shouldNotifySignedIn = true
                }
                is AuthResult.ConfirmationRequired,
                is AuthResult.Error -> {
                    clearStateAndStoreLocked()
                }
            }
        }
        if (shouldNotifySignedIn && result is AuthResult.Authenticated) {
            onSignedIn?.invoke(result.session)
        }
        return result
    }

    /**
     * Restores and refreshes a persisted session on cold start or reconnect, and verifies
     * owner status through the server-side RPC. Temporary network/408/429/5xx failures
     * keep the user signed in with saved encrypted credentials intact.
     */
    suspend fun restoreSessionIfNeeded(): Boolean {
        val cfg = validConfig ?: return false
        val snapshot = synchronized(stateLock) { currentSession } ?: return false
        if (!needsLiveVerification && hasNotifiedSignedIn && !isTokenNearExpiry(snapshot)) {
            return true
        }

        return refreshMutex.withLock {
            val (latest, expectedGen) = synchronized(stateLock) {
                val s = currentSession ?: return@withLock false
                if (!needsLiveVerification && hasNotifiedSignedIn && !isTokenNearExpiry(s)) {
                    return@withLock true
                }
                s to sessionGeneration.get()
            }

            if (latest.accessToken.isBlank() || isTokenNearExpiry(latest)) {
                return@withLock when (refreshLocked(cfg, latest, expectedGen)) {
                    RefreshOutcome.Refreshed -> {
                        notifySignedInIfNeeded(expectedGen)
                        true
                    }
                    RefreshOutcome.TransientFailure -> {
                        markNeedsLiveVerificationIfCurrent(expectedGen, latest.userId)
                        notifySignedInIfNeeded(expectedGen)
                        true
                    }
                    RefreshOutcome.Rejected,
                    RefreshOutcome.Stale -> false
                }
            }

            when (authClient.checkOwnerStatus(cfg.baseUrl, cfg.publishableKey, latest.accessToken)) {
                OwnerCheckResult.Owner -> {
                    if (!updateOwnerStatusIfCurrent(expectedGen, latest.userId, true, markVerified = true)) {
                        return@withLock false
                    }
                    notifySignedInIfNeeded(expectedGen)
                    true
                }
                OwnerCheckResult.NotOwner -> {
                    if (!updateOwnerStatusIfCurrent(expectedGen, latest.userId, false, markVerified = true)) {
                        return@withLock false
                    }
                    notifySignedInIfNeeded(expectedGen)
                    true
                }
                OwnerCheckResult.Unauthorized -> {
                    when (refreshLocked(cfg, latest, expectedGen)) {
                        RefreshOutcome.Refreshed -> {
                            notifySignedInIfNeeded(expectedGen)
                            true
                        }
                        RefreshOutcome.TransientFailure -> {
                            markNeedsLiveVerificationIfCurrent(expectedGen, latest.userId)
                            notifySignedInIfNeeded(expectedGen)
                            true
                        }
                        RefreshOutcome.Rejected,
                        RefreshOutcome.Stale -> false
                    }
                }
                OwnerCheckResult.TransientFailure -> {
                    markNeedsLiveVerificationIfCurrent(expectedGen, latest.userId)
                    notifySignedInIfNeeded(expectedGen)
                    true
                }
            }
        }
    }

    /**
     * Returns a fresh valid access token for the current session, refreshing safely
     * under a Mutex if near expiry.
     * - Throws [SupabaseTransientAuthException] on temporary offline/408/429/5xx failures
     *   (never logs the user out or clears saved tokens).
     * - Throws [SupabaseAuthExpiredException] when signed out, superseded by another
     *   session transition, or when refresh is rejected as invalid/revoked.
     */
    suspend fun getValidAccessToken(): String = getValidAccessTokenWithGeneration().first

    internal suspend fun getValidAccessTokenWithGeneration(): Pair<String, Long> {
        val cfg = validConfig ?: throw SupabaseAuthExpiredException("Supabase is not configured.")
        synchronized(stateLock) {
            val s = currentSession ?: throw SupabaseAuthExpiredException("Not signed in.")
            if (s.accessToken.isNotBlank() && !isTokenNearExpiry(s)) {
                return s.accessToken to sessionGeneration.get()
            }
        }

        return refreshMutex.withLock {
            val (latest, expectedGen) = synchronized(stateLock) {
                val s = currentSession ?: throw SupabaseAuthExpiredException("Not signed in.")
                if (s.accessToken.isNotBlank() && !isTokenNearExpiry(s)) {
                    return@withLock s.accessToken to sessionGeneration.get()
                }
                s to sessionGeneration.get()
            }
            val token = refreshAndReturnTokenLocked(cfg, latest, expectedGen)
            synchronized(stateLock) {
                if (!isSameActiveSessionAfterRefreshLocked(expectedGen, latest.userId)) {
                    throw SupabaseAuthExpiredException("Session changed while refreshing.")
                }
                token to sessionGeneration.get()
            }
        }
    }

    /**
     * Forces a single Mutex-protected refresh after an authenticated API call returns HTTP 401.
     * If another coroutine already refreshed the token for the same session, returns the newer
     * token immediately. Never refreshes or clears a different account's session.
     */
    suspend fun refreshAfterUnauthorized(
        failedAccessToken: String,
        expectedGeneration: Long? = null
    ): String {
        val cfg = validConfig ?: throw SupabaseAuthExpiredException("Supabase is not configured.")
        return refreshMutex.withLock {
            val (latest, currentGen) = synchronized(stateLock) {
                val gen = sessionGeneration.get()
                if (expectedGeneration != null && gen != expectedGeneration) {
                    throw SupabaseAuthExpiredException("Session changed.")
                }
                val s = currentSession ?: throw SupabaseAuthExpiredException("Not signed in.")
                if (s.accessToken.isNotBlank() && s.accessToken != failedAccessToken) {
                    return@withLock s.accessToken
                }
                s to gen
            }
            refreshAndReturnTokenLocked(cfg, latest, currentGen)
        }
    }

    /**
     * Performs a live server-side check confirming the current session belongs to the
     * designated owner bound in `private.app_owner`.
     *
     * Security guarantees:
     * - Returns `true` ONLY when the server positively confirms ownership for the active
     *   session generation.
     * - On temporary outages (offline, 408, 429, 5xx), preserves the authenticated session
     *   but returns `false` so privileged operations are blocked until live authorization succeeds.
     * - Delayed responses after logout or account switch are strictly ignored.
     */
    suspend fun verifyOwnerLive(): Boolean {
        val cfg = validConfig ?: return false
        val (token, expectedGen) = try {
            getValidAccessTokenWithGeneration()
        } catch (_: SupabaseTransientAuthException) {
            return false
        } catch (_: SupabaseAuthExpiredException) {
            return false
        }
        val expectedUserId = synchronized(stateLock) {
            val s = currentSession ?: return false
            if (sessionGeneration.get() != expectedGen) return false
            s.userId
        }
        return when (authClient.checkOwnerStatus(cfg.baseUrl, cfg.publishableKey, token)) {
            OwnerCheckResult.Owner -> {
                updateOwnerStatusIfCurrent(expectedGen, expectedUserId, true, markVerified = true)
            }
            OwnerCheckResult.NotOwner -> {
                updateOwnerStatusIfCurrent(expectedGen, expectedUserId, false, markVerified = true)
                false
            }
            OwnerCheckResult.TransientFailure -> {
                markNeedsLiveVerificationIfCurrent(expectedGen, expectedUserId)
                false
            }
            OwnerCheckResult.Unauthorized -> {
                val refreshedToken = try {
                    refreshAfterUnauthorized(token, expectedGen)
                } catch (_: SupabaseTransientAuthException) {
                    return false
                } catch (_: SupabaseAuthExpiredException) {
                    return false
                }
                val (retryGen, retryUserId) = synchronized(stateLock) {
                    val s = currentSession ?: return false
                    if (s.userId != expectedUserId) return false
                    sessionGeneration.get() to s.userId
                }
                when (authClient.checkOwnerStatus(cfg.baseUrl, cfg.publishableKey, refreshedToken)) {
                    OwnerCheckResult.Owner -> {
                        updateOwnerStatusIfCurrent(retryGen, retryUserId, true, markVerified = true)
                    }
                    OwnerCheckResult.NotOwner -> {
                        updateOwnerStatusIfCurrent(retryGen, retryUserId, false, markVerified = true)
                        false
                    }
                    OwnerCheckResult.Unauthorized -> {
                        clearSessionIfGenerationMatches(retryGen)
                        false
                    }
                    OwnerCheckResult.TransientFailure -> {
                        markNeedsLiveVerificationIfCurrent(retryGen, retryUserId)
                        false
                    }
                }
            }
        }
    }

    suspend fun signOut() {
        val cfg = validConfig
        val tokenToRevoke = synchronized(stateLock) { currentSession?.accessToken }
        clearSessionLocally()
        if (cfg != null && !tokenToRevoke.isNullOrBlank()) {
            authClient.signOut(cfg.baseUrl, cfg.publishableKey, tokenToRevoke)
        }
    }

    fun clearSessionLocally() {
        synchronized(stateLock) {
            clearStateAndStoreLocked()
        }
        onSignedOut?.invoke()
    }

    internal fun clearSessionIfGenerationMatches(expectedGeneration: Long): Boolean {
        val cleared = synchronized(stateLock) {
            if (sessionGeneration.get() != expectedGeneration || currentSession == null) {
                false
            } else {
                clearStateAndStoreLocked()
                true
            }
        }
        if (cleared) {
            onSignedOut?.invoke()
        }
        return cleared
    }

    private suspend fun refreshAndReturnTokenLocked(
        cfg: SupabaseConfig.ValidationResult.Valid,
        latest: SupabaseSession,
        expectedGen: Long
    ): String {
        val result = authClient.refreshSession(cfg.baseUrl, cfg.publishableKey, latest.refreshToken)
        var shouldClearCallback = false
        val outcomeToken = synchronized(stateLock) {
            if (!isSameActiveSessionLocked(expectedGen, latest)) {
                throw SupabaseAuthExpiredException("Session changed while refreshing.")
            }
            when (result) {
                is AuthResult.Authenticated -> {
                    if (result.session.userId != latest.userId) {
                        clearStateAndStoreLocked()
                        shouldClearCallback = true
                        null
                    } else {
                        applyAuthenticatedSessionLocked(cfg, result.session)
                        needsLiveVerification = !result.ownerVerified
                        result.session.accessToken
                    }
                }
                is AuthResult.Error -> {
                    if (result.isTransient) {
                        needsLiveVerification = true
                        throw SupabaseTransientAuthException(result.message, isOffline = result.isOffline)
                    }
                    clearStateAndStoreLocked()
                    shouldClearCallback = true
                    null
                }
                is AuthResult.ConfirmationRequired -> {
                    clearStateAndStoreLocked()
                    shouldClearCallback = true
                    null
                }
            }
        }
        if (shouldClearCallback) {
            onSignedOut?.invoke()
        }
        if (outcomeToken != null) {
            return outcomeToken
        }
        val msg = (result as? AuthResult.Error)?.message ?: "Session expired. Please sign in again."
        throw SupabaseAuthExpiredException(msg)
    }

    private suspend fun refreshLocked(
        cfg: SupabaseConfig.ValidationResult.Valid,
        latest: SupabaseSession,
        expectedGen: Long
    ): RefreshOutcome {
        val result = authClient.refreshSession(cfg.baseUrl, cfg.publishableKey, latest.refreshToken)
        var shouldClearCallback = false
        val outcome = synchronized(stateLock) {
            if (!isSameActiveSessionLocked(expectedGen, latest)) {
                return@synchronized RefreshOutcome.Stale
            }
            when (result) {
                is AuthResult.Authenticated -> {
                    if (result.session.userId != latest.userId) {
                        clearStateAndStoreLocked()
                        shouldClearCallback = true
                        RefreshOutcome.Rejected
                    } else {
                        applyAuthenticatedSessionLocked(cfg, result.session)
                        needsLiveVerification = !result.ownerVerified
                        RefreshOutcome.Refreshed
                    }
                }
                is AuthResult.Error -> {
                    if (result.isTransient) {
                        needsLiveVerification = true
                        RefreshOutcome.TransientFailure
                    } else {
                        clearStateAndStoreLocked()
                        shouldClearCallback = true
                        RefreshOutcome.Rejected
                    }
                }
                is AuthResult.ConfirmationRequired -> {
                    clearStateAndStoreLocked()
                    shouldClearCallback = true
                    RefreshOutcome.Rejected
                }
            }
        }
        if (shouldClearCallback) {
            onSignedOut?.invoke()
        }
        return outcome
    }

    private fun isSameActiveSessionAfterRefreshLocked(expectedGen: Long, expectedUserId: String): Boolean {
        val current = currentSession ?: return false
        return sessionGeneration.get() == expectedGen && current.userId == expectedUserId
    }

    private fun isSameActiveSessionLocked(expectedGen: Long, expected: SupabaseSession): Boolean {
        val current = currentSession ?: return false
        return sessionGeneration.get() == expectedGen &&
            current.userId == expected.userId &&
            current.refreshToken == expected.refreshToken
    }

    private fun applyAuthenticatedSessionLocked(
        cfg: SupabaseConfig.ValidationResult.Valid,
        session: SupabaseSession
    ) {
        currentSession = session
        _isSessionPersisted = sessionStore?.save(
            StoredSupabaseSession(
                refreshToken = session.refreshToken,
                accessToken = session.accessToken,
                userId = session.userId,
                email = session.email,
                expiresAtEpochSec = session.expiresAtEpochSec,
                backendOrigin = StoredSupabaseSession.normalizeOrigin(cfg.baseUrl)
            )
        ) ?: false
        _authState.value = session.toSignedInState()
    }

    private fun clearStateAndStoreLocked() {
        sessionGeneration.incrementAndGet()
        currentSession = null
        needsLiveVerification = false
        hasNotifiedSignedIn = false
        _isSessionPersisted = false
        sessionStore?.clear()
        _authState.value = AuthState.SignedOut
    }

    private fun notifySignedInIfNeeded(expectedGen: Long) {
        val session = synchronized(stateLock) {
            if (sessionGeneration.get() != expectedGen) return
            val s = currentSession ?: return
            if (hasNotifiedSignedIn) return
            hasNotifiedSignedIn = true
            s
        }
        onSignedIn?.invoke(session)
    }

    private fun updateOwnerStatusIfCurrent(
        expectedGen: Long,
        expectedUserId: String,
        serverSaysOwner: Boolean,
        markVerified: Boolean
    ): Boolean = synchronized(stateLock) {
        val latest = currentSession ?: return false
        if (sessionGeneration.get() != expectedGen || latest.userId != expectedUserId) {
            return false
        }
        if (markVerified) {
            needsLiveVerification = false
        }
        if (latest.isOwner != serverSaysOwner) {
            val updated = latest.copy(isOwner = serverSaysOwner)
            currentSession = updated
            _authState.value = updated.toSignedInState()
        }
        true
    }

    private fun markNeedsLiveVerificationIfCurrent(
        expectedGen: Long,
        expectedUserId: String
    ) {
        synchronized(stateLock) {
            val latest = currentSession ?: return
            if (sessionGeneration.get() == expectedGen && latest.userId == expectedUserId) {
                needsLiveVerification = true
            }
        }
    }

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
        Rejected,
        Stale
    }

    companion object {
        private const val REFRESH_SKEW_SECONDS = 60L
    }
}
