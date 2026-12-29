package com.jayesh.voltdex.data.supabase

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.TypeAdapter
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.google.gson.stream.JsonWriter
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.math.BigDecimal
import java.util.concurrent.TimeUnit

/**
 * Shared OkHttp & Gson builders for Supabase HTTP communication.
 *
 * Security guarantees:
 * - `followRedirects(false)` and `followSslRedirects(false)` so Authorization and apikey
 *   headers are NEVER forwarded to redirects or untrusted hosts.
 * - Exact `BigDecimal` parsing without floating-point intermediaries.
 */
object SupabaseHttpFactory {
    val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

    fun createOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    fun createGson(): Gson = GsonBuilder()
        .registerTypeAdapter(BigDecimal::class.java, ExactBigDecimalAdapter)
        .create()

    fun resolveEndpoint(baseUrl: HttpUrl, relativePath: String): HttpUrl =
        baseUrl.newBuilder()
            .encodedPath("/" + relativePath.trimStart('/'))
            .query(null)
            .fragment(null)
            .build()

    fun Request.Builder.withSupabaseHeaders(
        publishableKey: String,
        accessToken: String? = null
    ): Request.Builder {
        header("apikey", publishableKey)
        header("Accept", "application/json")
        if (!accessToken.isNullOrBlank()) {
            header("Authorization", "Bearer $accessToken")
        }
        return this
    }

    fun String.toJsonBody() = toRequestBody(JSON_MEDIA_TYPE)

    private object ExactBigDecimalAdapter : TypeAdapter<BigDecimal?>() {
        override fun write(out: JsonWriter, value: BigDecimal?) {
            if (value == null) out.nullValue() else out.value(value)
        }

        override fun read(reader: JsonReader): BigDecimal? {
            return when (reader.peek()) {
                JsonToken.NULL -> {
                    reader.nextNull()
                    null
                }
                JsonToken.NUMBER, JsonToken.STRING -> {
                    val raw = reader.nextString().trim()
                    if (raw.isEmpty()) null else BigDecimal(raw)
                }
                else -> throw IllegalStateException("Expected numeric or string BigDecimal")
            }
        }
    }
}
