package com.jayesh.voltdex.data.supabase

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.Base64

/**
 * Validates Supabase URL and publishable client key strictly.
 * Rejects cleartext HTTP in release builds and rejects server/secret keys accidentally
 * supplied in a client build.
 */
object SupabaseConfig {
    private val ALLOWED_DEBUG_HTTP_HOSTS = setOf("10.0.2.2", "127.0.0.1", "localhost")

    sealed interface ValidationResult {
        data class Valid(
            val baseUrl: HttpUrl,
            val publishableKey: String
        ) : ValidationResult

        data class NotConfigured(val reason: String) : ValidationResult
        data class Invalid(val reason: String) : ValidationResult
    }

    fun validate(
        rawUrl: String?,
        rawPublishableKey: String?,
        allowLocalHttp: Boolean
    ): ValidationResult {
        val trimmedUrl = rawUrl?.trim().orEmpty()
        val trimmedKey = rawPublishableKey?.trim().orEmpty()

        if (trimmedUrl.isEmpty() || trimmedKey.isEmpty()) {
            return ValidationResult.NotConfigured(
                "Supabase connection is not configured. Set VOLTDEX_SUPABASE_URL and VOLTDEX_SUPABASE_PUBLISHABLE_KEY in local.properties."
            )
        }

        if (trimmedKey.startsWith("sb_secret_", ignoreCase = true) || isServiceRoleJwt(trimmedKey)) {
            return ValidationResult.Invalid(
                "Unsafe secret key rejected. Only the publishable client key may be used in the Android app."
            )
        }

        val withTrailingSlash = if (trimmedUrl.endsWith('/')) trimmedUrl else "$trimmedUrl/"
        val parsed = withTrailingSlash.toHttpUrlOrNull()
            ?: return ValidationResult.Invalid("Invalid Supabase URL format.")

        if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) {
            return ValidationResult.Invalid("Supabase URL must not include credentials.")
        }
        if (parsed.query != null || parsed.fragment != null) {
            return ValidationResult.Invalid("Supabase URL must not include query or fragment parameters.")
        }

        val scheme = parsed.scheme.lowercase()
        val host = parsed.host.lowercase()
        if (scheme == "http") {
            if (!allowLocalHttp || host !in ALLOWED_DEBUG_HTTP_HOSTS) {
                return ValidationResult.Invalid("HTTPS is required for Supabase connections.")
            }
        } else if (scheme != "https") {
            return ValidationResult.Invalid("Unsupported Supabase URL scheme.")
        }

        return ValidationResult.Valid(baseUrl = parsed, publishableKey = trimmedKey)
    }

    internal fun isServiceRoleJwt(token: String): Boolean {
        val parts = token.split('.')
        if (parts.size != 3) return false
        return try {
            val payloadBytes = Base64.getUrlDecoder().decode(parts[1])
            val payload = String(payloadBytes, Charsets.UTF_8)
            Regex("\"role\"\\s*:\\s*\"service_role\"").containsMatchIn(payload)
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    fun isSameOrigin(a: HttpUrl, b: HttpUrl): Boolean =
        a.scheme.equals(b.scheme, ignoreCase = true) &&
            a.host.equals(b.host, ignoreCase = true) &&
            a.port == b.port
}
