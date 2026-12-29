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
 * Never persists credentials or tokens to disk, never logs passwords or tokens,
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
        executeAuthTokenRequest(request, baseUrl, publishableKey, isSignUp = false)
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
        executeAuthTokenRequest(request, baseUrl, publishableKey, isSignUp = true)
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
        executeAuthTokenRequest(request, baseUrl, publishableKey, isSignUp = false)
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
            // In-memory state is always cleared regardless of network failure.
        }
    }

    /**
     * Authoritative server-side check against `private.app_owner` bound to `auth.uid()`.
     * Fails closed: returns `false` on any error, null, or non-true response.
     */
    suspend fun checkIsOwner(
        baseUrl: HttpUrl,
        publishableKey: String,
        accessToken: String
    ): Boolean = withContext(Dispatchers.IO) {
        val url = SupabaseHttpFactory.resolveEndpoint(baseUrl, "rest/v1/rpc/is_current_user_owner")
        val request = Request.Builder()
            .url(url)
            .withSupabaseHeaders(publishableKey, accessToken)
            .post("{}".toJsonBody())
            .build()
        try {
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    if (response.code == 401) throw SupabaseAuthExpiredException()
                    return@withContext false
                }
                val body = response.body?.string()?.trim().orEmpty()
                body.equals("true", ignoreCase = true)
            }
        } catch (e: SupabaseAuthExpiredException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    private fun executeAuthTokenRequest(
        request: Request,
        baseUrl: HttpUrl,
        publishableKey: String,
        isSignUp: Boolean
    ): AuthResult {
        return try {
            httpClient.newCall(request).execute().use { response ->
                val rawBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return mapAuthError(response.code, rawBody, isSignUp)
                }

                val dto = try {
                    gson.fromJson(rawBody, SupabaseTokenResponseDto::class.java)
                } catch (_: Exception) {
                    return AuthResult.Error("Received an invalid response from authentication server.")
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
                        AuthResult.Error("Sign-in did not return an active session. Please try again.")
                    }
                }

                val nowSec = clockSec()
                val expiresAt = dto.expiresAt ?: (nowSec + (dto.expiresIn ?: 3600L))
                val isOwner = try {
                    checkIsOwnerBlocking(baseUrl, publishableKey, accessToken)
                } catch (_: SupabaseAuthExpiredException) {
                    return AuthResult.Error("Session expired immediately. Please sign in again.")
                } catch (_: Exception) {
                    // Fail closed to ordinary user; admin actions always re-verify ownership live.
                    false
                }

                AuthResult.Authenticated(
                    SupabaseSession(
                        accessToken = accessToken,
                        refreshToken = refreshToken,
                        userId = userId,
                        email = email,
                        expiresAtEpochSec = expiresAt,
                        isOwner = isOwner
                    )
                )
            }
        } catch (e: Exception) {
            val isOffline = e is UnknownHostException ||
                e is ConnectException ||
                e is NoRouteToHostException ||
                e is SocketTimeoutException
            AuthResult.Error(
                message = if (isOffline) {
                    "No internet connection. Connect and try again."
                } else {
                    "Unable to reach the authentication service. Please try again."
                },
                isOffline = isOffline
            )
        }
    }

    private fun checkIsOwnerBlocking(
        baseUrl: HttpUrl,
        publishableKey: String,
        accessToken: String
    ): Boolean {
        val url = SupabaseHttpFactory.resolveEndpoint(baseUrl, "rest/v1/rpc/is_current_user_owner")
        val request = Request.Builder()
            .url(url)
            .withSupabaseHeaders(publishableKey, accessToken)
            .post("{}".toJsonBody())
            .build()
        return httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                if (response.code == 401) throw SupabaseAuthExpiredException()
                return@use false
            }
            response.body?.string()?.trim().equals("true", ignoreCase = true)
        }
    }

    private fun mapAuthError(statusCode: Int, rawBody: String, isSignUp: Boolean): AuthResult.Error {
        val parsed = runCatching { gson.fromJson(rawBody, SupabaseErrorDto::class.java) }.getOrNull()
        val code = parsed?.errorCode?.lowercase().orEmpty()
        val desc = (parsed?.errorDescription ?: parsed?.msg ?: parsed?.message).orEmpty().lowercase()

        val message = when {
            statusCode == 429 || code.contains("rate_limit") ->
                "Too many attempts. Please wait a moment and try again."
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
        return AuthResult.Error(message = message, isOffline = false)
    }
}
