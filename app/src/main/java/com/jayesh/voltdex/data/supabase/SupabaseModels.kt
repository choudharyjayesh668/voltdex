package com.jayesh.voltdex.data.supabase

import com.google.gson.annotations.SerializedName

/**
 * In-memory authenticated session. NEVER persisted to disk, DataStore, SharedPreferences,
 * SavedStateHandle, Room, or backups.
 */
data class SupabaseSession(
    val accessToken: String,
    val refreshToken: String,
    val userId: String,
    val email: String,
    val expiresAtEpochSec: Long,
    val isOwner: Boolean
)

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
    data class Authenticated(val session: SupabaseSession) : AuthResult
    data class ConfirmationRequired(val message: String) : AuthResult
    data class Error(
        val message: String,
        val isOffline: Boolean = false,
        val isNotConfigured: Boolean = false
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

class SupabaseAccessDeniedException(message: String = "Owner access required.") :
    RuntimeException(message)

class SupabaseApiException(
    val statusCode: Int,
    override val message: String,
    val errorCode: String? = null
) : RuntimeException(message)
