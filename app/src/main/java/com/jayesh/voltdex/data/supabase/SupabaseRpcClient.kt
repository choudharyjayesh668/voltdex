package com.jayesh.voltdex.data.supabase

import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.jayesh.voltdex.data.supabase.SupabaseHttpFactory.toJsonBody
import com.jayesh.voltdex.data.supabase.SupabaseHttpFactory.withSupabaseHeaders
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.lang.reflect.Type

/**
 * Authenticated PostgREST RPC and private Storage client.
 * Uses tokens from [SupabaseSessionManager], disables redirects so auth headers cannot leak,
 * refreshes once on HTTP 401 before signing out, and fails closed on 403/42501.
 */
class SupabaseRpcClient(
    private val sessionManager: SupabaseSessionManager,
    private val httpClient: OkHttpClient = SupabaseHttpFactory.createOkHttpClient(),
    private val gson: Gson = SupabaseHttpFactory.createGson()
) {
    suspend fun callRpcJson(
        functionName: String,
        params: JsonObject = JsonObject()
    ): String = withContext(Dispatchers.IO) {
        val cfg = sessionManager.validConfig
            ?: throw SupabaseApiException(0, "Supabase is not configured.")
        val url = SupabaseHttpFactory.resolveEndpoint(cfg.baseUrl, "rest/v1/rpc/$functionName")
        val bodyJson = params.toString()
        executeWithSingleAuthRetry(cfg) { token ->
            val request = Request.Builder()
                .url(url)
                .withSupabaseHeaders(cfg.publishableKey, token)
                .post(bodyJson.toJsonBody())
                .build()
            httpClient.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw mapHttpError(response.code, body)
                }
                body
            }
        }
    }

    suspend fun <T> callRpc(
        functionName: String,
        params: JsonObject = JsonObject(),
        typeOfT: Type
    ): T {
        val raw = callRpcJson(functionName, params)
        return gson.fromJson(raw, typeOfT)
    }

    suspend fun uploadStorageObject(
        bucket: String,
        storageKey: String,
        bytes: ByteArray,
        contentType: String = "image/webp",
        upsert: Boolean = false
    ) = withContext(Dispatchers.IO) {
        val cfg = sessionManager.validConfig
            ?: throw SupabaseApiException(0, "Supabase is not configured.")
        val cleanKey = sanitizeStorageKey(storageKey)
        val url = SupabaseHttpFactory.resolveEndpoint(
            cfg.baseUrl,
            "storage/v1/object/$bucket/$cleanKey"
        )
        executeWithSingleAuthRetry(cfg) { token ->
            val request = Request.Builder()
                .url(url)
                .withSupabaseHeaders(cfg.publishableKey, token)
                .header("x-upsert", upsert.toString())
                .post(bytes.toRequestBody(contentType.toMediaType()))
                .build()
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    val body = response.body?.string().orEmpty()
                    throw mapHttpError(response.code, body)
                }
            }
        }
    }

    suspend fun downloadStorageObject(
        bucket: String,
        storageKey: String,
        maxBytes: Int = 5 * 1024 * 1024
    ): ByteArray = withContext(Dispatchers.IO) {
        val cfg = sessionManager.validConfig
            ?: throw SupabaseApiException(0, "Supabase is not configured.")
        val cleanKey = sanitizeStorageKey(storageKey)
        val url = SupabaseHttpFactory.resolveEndpoint(
            cfg.baseUrl,
            "storage/v1/object/authenticated/$bucket/$cleanKey"
        )
        executeWithSingleAuthRetry(cfg) { token ->
            val request = Request.Builder()
                .url(url)
                .withSupabaseHeaders(cfg.publishableKey, token)
                .get()
                .build()
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    val body = response.body?.string().orEmpty()
                    throw mapHttpError(response.code, body)
                }
                val stream = response.body?.byteStream()
                    ?: throw SupabaseApiException(response.code, "Empty storage response body.")
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val read = stream.read(buf)
                    if (read == -1) break
                    total += read
                    if (total > maxBytes) {
                        throw SupabaseApiException(0, "Downloaded image exceeds maximum allowed size.")
                    }
                    out.write(buf, 0, read)
                }
                out.toByteArray()
            }
        }
    }

    suspend fun deleteStorageObject(
        bucket: String,
        storageKey: String
    ) = withContext(Dispatchers.IO) {
        val cfg = sessionManager.validConfig
            ?: throw SupabaseApiException(0, "Supabase is not configured.")
        val cleanKey = sanitizeStorageKey(storageKey)
        val url = SupabaseHttpFactory.resolveEndpoint(
            cfg.baseUrl,
            "storage/v1/object/$bucket/$cleanKey"
        )
        executeWithSingleAuthRetry(cfg) { token ->
            val request = Request.Builder()
                .url(url)
                .withSupabaseHeaders(cfg.publishableKey, token)
                .delete()
                .build()
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful && response.code != 404) {
                    val body = response.body?.string().orEmpty()
                    throw mapHttpError(response.code, body)
                }
            }
        }
    }

    suspend fun listStorageKeysRecursive(
        bucket: String,
        prefix: String = ""
    ): List<String> = withContext(Dispatchers.IO) {
        val cfg = sessionManager.validConfig
            ?: throw SupabaseApiException(0, "Supabase is not configured.")
        val result = ArrayList<String>()
        val queue = ArrayDeque<String>()
        queue.add(prefix.trim('/'))

        while (queue.isNotEmpty()) {
            val currentPrefix = queue.removeFirst()
            var offset = 0
            val limit = 100
            while (true) {
                val url = SupabaseHttpFactory.resolveEndpoint(
                    cfg.baseUrl,
                    "storage/v1/object/list/$bucket"
                )
                val bodyJson = JsonObject().apply {
                    addProperty("prefix", currentPrefix)
                    addProperty("limit", limit)
                    addProperty("offset", offset)
                }.toString()

                val items = executeWithSingleAuthRetry(cfg) { token ->
                    val request = Request.Builder()
                        .url(url)
                        .withSupabaseHeaders(cfg.publishableKey, token)
                        .post(bodyJson.toJsonBody())
                        .build()
                    httpClient.newCall(request).execute().use { response ->
                        val raw = response.body?.string().orEmpty()
                        if (!response.isSuccessful) throw mapHttpError(response.code, raw)
                        gson.fromJson(raw, com.google.gson.JsonArray::class.java)
                    }
                }
                if (items == null || items.size() == 0) break

                for (elem: JsonElement in items) {
                    val obj = elem.asJsonObject
                    val name = obj.get("name")?.takeIf { !it.isJsonNull }?.asString ?: continue
                    val fullPath = if (currentPrefix.isEmpty()) name else "$currentPrefix/$name"
                    val isFolder = obj.get("id") == null || obj.get("id").isJsonNull
                    if (isFolder) {
                        queue.add(fullPath)
                    } else {
                        result.add(fullPath)
                    }
                }
                if (items.size() < limit) break
                offset += items.size()
            }
        }
        result
    }

    private suspend fun <T> executeWithSingleAuthRetry(
        @Suppress("UNUSED_PARAMETER") cfg: SupabaseConfig.ValidationResult.Valid,
        block: (token: String) -> T
    ): T {
        val (initialToken, requestGen) = sessionManager.getValidAccessTokenWithGeneration()
        return try {
            block(initialToken)
        } catch (_: HttpUnauthorizedSignal) {
            val refreshedToken = sessionManager.refreshAfterUnauthorized(initialToken, requestGen)
            try {
                block(refreshedToken)
            } catch (_: HttpUnauthorizedSignal) {
                sessionManager.clearSessionIfGenerationMatches(requestGen)
                throw SupabaseAuthExpiredException()
            }
        }
    }

    private fun sanitizeStorageKey(raw: String): String {
        val cleaned = raw.trim().trimStart('/')
        require(cleaned.isNotEmpty() && !cleaned.contains("..") && !cleaned.contains("\\")) {
            "Invalid storage object path"
        }
        return cleaned
    }

    private fun mapHttpError(statusCode: Int, rawBody: String): RuntimeException {
        if (statusCode == 401) {
            return HttpUnauthorizedSignal()
        }
        val parsed = runCatching { gson.fromJson(rawBody, JsonObject::class.java) }.getOrNull()
        val code = parsed?.get("code")?.takeIf { !it.isJsonNull }?.asString
        val msg = parsed?.get("message")?.takeIf { !it.isJsonNull }?.asString
            ?: parsed?.get("error")?.takeIf { !it.isJsonNull }?.asString
            ?: "Server returned HTTP $statusCode"

        if (statusCode == 403 || code == "42501") {
            return SupabaseAccessDeniedException(msg)
        }
        if (code == "28000") {
            return HttpUnauthorizedSignal()
        }
        return SupabaseApiException(statusCode = statusCode, message = msg, errorCode = code)
    }

    private class HttpUnauthorizedSignal : RuntimeException()
}
