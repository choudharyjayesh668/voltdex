package com.jayesh.voltdex.data.supabase

import com.google.gson.annotations.SerializedName
import java.io.IOException

/**
 * Authenticated session held in memory while the app is running.
 * Only non-password session material (refresh token, access token, user metadata,
 * expiry, and normalized backend origin) is persisted via Android Keystore encryption.
 * Admin privilege (`isOwner`) is NEVER trusted from disk and is always verified server-side.
 */
data class SupabaseSession(
    val accessToken: String,
    val refreshToken: String,
    val userId: String,
    val email: String,
    val expiresAtEpochSec: Long,
    val isOwner: Boolean
)

sealed interface OwnerCheckResult {
    data object Owner : OwnerCheckResult
    data object NotOwner : OwnerCheckResult
    data object Unauthorized : OwnerCheckResult
    data object TransientFailure : OwnerCheckResult
}

sealed interface AuthState {
    data object SignedOut : AuthState
    data object Loading : AuthState
    data class SignedIn(
        val userId: String,
        val email: String,
        val isOwner: Boolean,
        val expiresAtEpochSec: Long
    ) : AuthState
}

sealed interface AuthResult {
    data class Authenticated(
        val session: SupabaseSession,
        val ownerVerified: Boolean = true
    ) : AuthResult
    data class ConfirmationRequired(val message: String) : AuthResult
    data class Error(
        val message: String,
        val isOffline: Boolean = false,
        val isNotConfigured: Boolean = false,
        val isTransient: Boolean = isOffline
    ) : AuthResult
}

data class SupabaseUserDto(
    @SerializedName("id")
    val id: String?,
    @SerializedName("email")
    val email: String?
)

data class SupabaseTokenResponseDto(
    @SerializedName("access_token")
    val accessToken: String?,
    @SerializedName("refresh_token")
    val refreshToken: String?,
    @SerializedName("expires_in")
    val expiresIn: Long?,
    @SerializedName("expires_at")
    val expiresAt: Long?,
    @SerializedName("user")
    val user: SupabaseUserDto?
)

data class SupabaseErrorDto(
    @SerializedName("error")
    val error: String?,
    @SerializedName("error_description")
    val errorDescription: String?,
    @SerializedName("error_code")
    val errorCode: String?,
    @SerializedName("msg")
    val msg: String?,
    @SerializedName("message")
    val message: String?
)

class SupabaseAuthExpiredException(message: String = "Session expired. Please sign in again.") :
    RuntimeException(message)

/**
 * Raised when refreshing an authenticated session fails due to temporary network loss,
 * timeouts, rate limits, or server 5xx outages. Callers must NOT log the user out.
 */
class SupabaseTransientAuthException(
    message: String = "Unable to refresh session right now. Staying signed in offline.",
    val isOffline: Boolean = true
) : IOException(message)

class SupabaseAccessDeniedException(message: String = "Owner access required.") :
    RuntimeException(message)

class SupabaseApiException(
    val statusCode: Int,
    override val message: String,
    val errorCode: String? = null
) : RuntimeException(message)
