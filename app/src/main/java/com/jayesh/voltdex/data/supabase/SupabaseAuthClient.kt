package com.jayesh.voltdex.data.supabase

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.jayesh.voltdex.data.supabase.SupabaseHttpFactory.toJsonBody
import com.jayesh.voltdex.data.supabase.SupabaseHttpFactory.withSupabaseHeaders
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * Pure OkHttp client for Supabase GoTrue Auth + server-side owner verification RPC.
 * Never persists credentials or tokens directly, never logs passwords or tokens,
 * and never trusts client-supplied roles or email strings.
 */
class SupabaseAuthClient(
    private val httpClient: OkHttpClient = SupabaseHttpFactory.createOkHttpClient(),
    private val gson: Gson = SupabaseHttpFactory.createGson(),
    private val clockSec: () -> Long = { System.currentTimeMillis() / 1000L }
) {

    suspend fun signIn(
        baseUrl: HttpUrl,
        publishableKey: String,
        email: String,
        password: String
    ): AuthResult = withContext(Dispatchers.IO) {
        val payload = JsonObject().apply {
            addProperty("email", email.trim())
            addProperty("password", password)
        }
        val url = SupabaseHttpFactory.resolveEndpoint(baseUrl, "auth/v1/token")
            .newBuilder()
            .addQueryParameter("grant_type", "password")
            .build()
        val request = Request.Builder()
            .url(url)
            .withSupabaseHeaders(publishableKey)
            .post(payload.toString().toJsonBody())
            .build()
        executeAuthTokenRequest(request, baseUrl, publishableKey, isSignUp = false, isRefresh = false)
    }

    suspend fun signUp(
        baseUrl: HttpUrl,
        publishableKey: String,
        email: String,
        password: String
    ): AuthResult = withContext(Dispatchers.IO) {
        val payload = JsonObject().apply {
            addProperty("email", email.trim())
            addProperty("password", password)
        }
        val url = SupabaseHttpFactory.resolveEndpoint(baseUrl, "auth/v1/signup")
        val request = Request.Builder()
            .url(url)
            .withSupabaseHeaders(publishableKey)
            .post(payload.toString().toJsonBody())
            .build()
        executeAuthTokenRequest(request, baseUrl, publishableKey, isSignUp = true, isRefresh = false)
    }

    suspend fun refreshSession(
        baseUrl: HttpUrl,
        publishableKey: String,
        refreshToken: String
    ): AuthResult = withContext(Dispatchers.IO) {
        val payload = JsonObject().apply {
            addProperty("refresh_token", refreshToken)
        }
        val url = SupabaseHttpFactory.resolveEndpoint(baseUrl, "auth/v1/token")
            .newBuilder()
            .addQueryParameter("grant_type", "refresh_token")
            .build()
        val request = Request.Builder()
            .url(url)
            .withSupabaseHeaders(publishableKey)
            .post(payload.toString().toJsonBody())
            .build()
        executeAuthTokenRequest(request, baseUrl, publishableKey, isSignUp = false, isRefresh = true)
    }

    suspend fun signOut(
        baseUrl: HttpUrl,
        publishableKey: String,
        accessToken: String
    ) = withContext(Dispatchers.IO) {
        val url = SupabaseHttpFactory.resolveEndpoint(baseUrl, "auth/v1/logout")
        val request = Request.Builder()
            .url(url)
            .withSupabaseHeaders(publishableKey, accessToken)
            .post("{}".toJsonBody())
            .build()
        try {
            httpClient.newCall(request).execute().use { /* best-effort server sign-out */ }
        } catch (_: IOException) {
            // Local session and persisted tokens are always cleared regardless of network failure.
        }
    }

    /**
     * Authoritative server-side check against `private.app_owner` bound to `auth.uid()`.
     * Distinguishes definitive denial from 401 and transient network/server errors.
     */
    suspend fun checkOwnerStatus(
        baseUrl: HttpUrl,
        publishableKey: String,
        accessToken: String
    ): OwnerCheckResult = withContext(Dispatchers.IO) {
        checkOwnerStatusBlocking(baseUrl, publishableKey, accessToken)
    }

    /**
     * Authoritative server-side check against `private.app_owner` bound to `auth.uid()`.
     * Fails closed: returns `false` on any error, null, or non-true response.
     */
    suspend fun checkIsOwner(
        baseUrl: HttpUrl,
        publishableKey: String,
        accessToken: String
    ): Boolean = when (checkOwnerStatus(baseUrl, publishableKey, accessToken)) {
        OwnerCheckResult.Owner -> true
        OwnerCheckResult.Unauthorized -> throw SupabaseAuthExpiredException()
        OwnerCheckResult.NotOwner,
        OwnerCheckResult.TransientFailure -> false
    }

    private fun executeAuthTokenRequest(
        request: Request,
        baseUrl: HttpUrl,
        publishableKey: String,
        isSignUp: Boolean,
        isRefresh: Boolean
    ): AuthResult {
        return try {
            httpClient.newCall(request).execute().use { response ->
                val rawBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return mapAuthError(response.code, rawBody, isSignUp, isRefresh)
                }

                val dto = try {
                    gson.fromJson(rawBody, SupabaseTokenResponseDto::class.java)
                } catch (_: Exception) {
                    return AuthResult.Error(
                        message = "Received an invalid response from authentication server.",
                        isOffline = false,
                        isTransient = isRefresh
                    )
                }

                val accessToken = dto?.accessToken?.takeIf { it.isNotBlank() }
                val refreshToken = dto?.refreshToken?.takeIf { it.isNotBlank() }
                val userId = dto?.user?.id?.takeIf { it.isNotBlank() }
                val email = dto?.user?.email?.trim().orEmpty()

                if (accessToken == null || refreshToken == null || userId == null) {
                    return if (isSignUp) {
                        AuthResult.ConfirmationRequired(
                            "Account created, but email confirmation is required before signing in. Return to sign-in after confirming."
                        )
                    } else {
                        AuthResult.Error(
                            message = "Sign-in did not return an active session. Please try again.",
                            isOffline = false,
                            isTransient = isRefresh
                        )
                    }
                }

                val nowSec = clockSec()
                val expiresAt = dto.expiresAt ?: (nowSec + (dto.expiresIn ?: 3600L))
                val ownerCheck = checkOwnerStatusBlocking(baseUrl, publishableKey, accessToken)
                val isOwner: Boolean
                val ownerVerified: Boolean
                when (ownerCheck) {
                    OwnerCheckResult.Owner -> {
                        isOwner = true
                        ownerVerified = true
                    }
                    OwnerCheckResult.NotOwner -> {
                        isOwner = false
                        ownerVerified = true
                    }
                    OwnerCheckResult.Unauthorized -> {
                        if (!isRefresh) {
                            return AuthResult.Error("Session expired immediately. Please sign in again.")
                        }
                        // Preserve rotated refresh token; caller will re-verify owner status live.
                        isOwner = false
                        ownerVerified = false
                    }
                    OwnerCheckResult.TransientFailure -> {
                        isOwner = false
                        ownerVerified = false
                    }
                }

                AuthResult.Authenticated(
                    session = SupabaseSession(
                        accessToken = accessToken,
                        refreshToken = refreshToken,
                        userId = userId,
                        email = email,
                        expiresAtEpochSec = expiresAt,
                        isOwner = isOwner
                    ),
                    ownerVerified = ownerVerified
                )
            }
        } catch (e: IOException) {
            val isConnectivity = e is UnknownHostException ||
                e is ConnectException ||
                e is NoRouteToHostException ||
                e is SocketTimeoutException
            AuthResult.Error(
                message = if (isConnectivity) {
                    "No internet connection. Connect and try again."
                } else {
                    "Unable to reach the authentication service. Please try again."
                },
                isOffline = true,
                isTransient = true
            )
        } catch (_: Exception) {
            AuthResult.Error(
                message = "Unable to reach the authentication service. Please try again.",
                isOffline = false,
                isTransient = isRefresh
            )
        }
    }

    private fun checkOwnerStatusBlocking(
        baseUrl: HttpUrl,
        publishableKey: String,
        accessToken: String
    ): OwnerCheckResult {
        val url = SupabaseHttpFactory.resolveEndpoint(baseUrl, "rest/v1/rpc/is_current_user_owner")
        val request = Request.Builder()
            .url(url)
            .withSupabaseHeaders(publishableKey, accessToken)
            .post("{}".toJsonBody())
            .build()
        return try {
            httpClient.newCall(request).execute().use { response ->
                when {
                    response.code == 401 -> OwnerCheckResult.Unauthorized
                    response.code == 403 -> OwnerCheckResult.NotOwner
                    response.code == 408 || response.code == 429 || response.code >= 500 ->
                        OwnerCheckResult.TransientFailure
                    !response.isSuccessful -> OwnerCheckResult.NotOwner
                    response.body?.string()?.trim().equals("true", ignoreCase = true) ->
                        OwnerCheckResult.Owner
                    else -> OwnerCheckResult.NotOwner
                }
            }
        } catch (_: IOException) {
            OwnerCheckResult.TransientFailure
        } catch (_: Exception) {
            OwnerCheckResult.TransientFailure
        }
    }

    private fun mapAuthError(
        statusCode: Int,
        rawBody: String,
        isSignUp: Boolean,
        isRefresh: Boolean
    ): AuthResult.Error {
        val parsed = runCatching { gson.fromJson(rawBody, SupabaseErrorDto::class.java) }.getOrNull()
        val code = parsed?.errorCode?.lowercase().orEmpty()
        val desc = (parsed?.errorDescription ?: parsed?.msg ?: parsed?.message).orEmpty().lowercase()
        val isDefinitiveRejection = statusCode == 400 || statusCode == 401 || statusCode == 403
        val isRateLimited = statusCode == 429 || code.contains("rate_limit")
        val isTransient = isRateLimited ||
            statusCode == 408 ||
            statusCode >= 500 ||
            (isRefresh && !isDefinitiveRejection)

        val message = when {
            isRateLimited ->
                "Too many attempts. Please wait a moment and try again."
            statusCode == 408 ->
                "Authentication request timed out. Please try again."
            isRefresh && isDefinitiveRejection ->
                "Your session expired or was revoked. Please sign in again."
            isSignUp && (code.contains("user_already_exists") || desc.contains("already registered")) ->
                "Unable to create account with these details. If you already have an account, sign in instead."
            isSignUp && (code.contains("weak_password") || desc.contains("password")) ->
                "Password does not meet the minimum requirements (8+ characters with upper, lower, and digit)."
            isSignUp && desc.contains("signups not allowed") ->
                "New account sign-ups are currently disabled."
            code.contains("email_not_confirmed") || desc.contains("not confirmed") ->
                "Email confirmation is required before signing in."
            statusCode == 400 || statusCode == 401 ->
                if (isSignUp) {
                    "Could not create account. Check your email format and password."
                } else {
                    "Invalid email or password."
                }
            statusCode >= 500 ->
                "Authentication service is temporarily unavailable. Please try again."
            else ->
                if (isSignUp) "Could not create account. Please try again." else "Sign-in failed. Please try again."
        }
        return AuthResult.Error(message = message, isOffline = false, isTransient = isTransient)
    }
}
