package com.jayesh.voltdex.data.remote

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Validates and normalizes the configured backend base URL.
 * Enforces HTTPS in release builds and allows HTTP only for approved local development hosts in debug.
 */
object BackendUrlConfig {
    private val ALLOWED_DEBUG_HTTP_HOSTS = setOf("10.0.2.2", "127.0.0.1", "localhost")

    sealed interface ValidationResult {
        data class Valid(val baseUrl: HttpUrl) : ValidationResult
        data object NotConfigured : ValidationResult
        data class Invalid(val reason: String) : ValidationResult
    }

    fun validate(rawUrl: String?, allowLocalHttp: Boolean): ValidationResult {
        val trimmed = rawUrl?.trim().orEmpty()
        if (trimmed.isEmpty()) return ValidationResult.NotConfigured

        val withTrailingSlash = if (trimmed.endsWith('/')) trimmed else "$trimmed/"
        val parsed = withTrailingSlash.toHttpUrlOrNull()
            ?: return ValidationResult.Invalid("Invalid backend URL format")

        if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) {
            return ValidationResult.Invalid("Backend URL must not include credentials")
        }
        if (parsed.query != null || parsed.fragment != null) {
            return ValidationResult.Invalid("Backend URL must not include query or fragment")
        }

        val scheme = parsed.scheme.lowercase()
        val host = parsed.host.lowercase()
        if (scheme == "http") {
            if (!allowLocalHttp || host !in ALLOWED_DEBUG_HTTP_HOSTS) {
                return ValidationResult.Invalid("HTTPS is required for backend connections")
            }
        } else if (scheme != "https") {
            return ValidationResult.Invalid("Unsupported backend URL scheme")
        }

        return ValidationResult.Valid(parsed)
    }

    fun isSameOrigin(a: HttpUrl, b: HttpUrl): Boolean =
        a.scheme.equals(b.scheme, ignoreCase = true) &&
            a.host.equals(b.host, ignoreCase = true) &&
            a.port == b.port
}
