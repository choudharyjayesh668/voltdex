package com.jayesh.voltdex.data.remote

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.TypeAdapter
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.google.gson.stream.JsonWriter
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.math.BigDecimal
import java.util.concurrent.TimeUnit

/**
 * Reads JSON numeric or string decimals directly into [BigDecimal] so INR prices
 * never pass through binary floating-point (Double/Float).
 */
class ExactBigDecimalTypeAdapter : TypeAdapter<BigDecimal?>() {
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
                if (raw.isEmpty()) throw IllegalArgumentException("Empty decimal value")
                BigDecimal(raw)
            }
            else -> throw IllegalArgumentException("Expected decimal number or string, got ${reader.peek()}")
        }
    }
}

object VoltDexNetworkFactory {
    const val CONNECT_TIMEOUT_SECONDS = 10L
    const val READ_TIMEOUT_SECONDS = 25L
    const val CALL_TIMEOUT_SECONDS = 45L

    fun createGson(): Gson = GsonBuilder()
        .registerTypeAdapter(BigDecimal::class.java, ExactBigDecimalTypeAdapter())
        .create()

    fun createOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .writeTimeout(10L, TimeUnit.SECONDS)
        .callTimeout(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    fun createApi(
        baseUrl: HttpUrl,
        okHttpClient: OkHttpClient = createOkHttpClient(),
        gson: Gson = createGson()
    ): VoltDexCatalogueApi {
        return Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(okHttpClient)
            .addConverterFactory(GsonConverterFactory.create(gson))
            .build()
            .create(VoltDexCatalogueApi::class.java)
    }
}
