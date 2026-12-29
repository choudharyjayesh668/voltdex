package com.jayesh.voltdex.data.supabase

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import okhttp3.HttpUrl
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypted-at-rest session metadata persisted strictly in app-private storage.
 *
 * Security invariants:
 * - Never stores user passwords.
 * - Never stores `isOwner` / admin privilege flags (always verified server-side).
 * - Bound to normalized [backendOrigin] so tokens are never replayed to another host.
 */
data class StoredSupabaseSession(
    val refreshToken: String,
    val accessToken: String,
    val userId: String,
    val email: String,
    val expiresAtEpochSec: Long,
    val backendOrigin: String
) {
    fun isStructurallyValid(): Boolean =
        refreshToken.isNotBlank() && userId.isNotBlank() && backendOrigin.isNotBlank()

    companion object {
        fun normalizeOrigin(url: HttpUrl): String =
            "${url.scheme.lowercase()}://${url.host.lowercase()}:${url.port}"
    }
}

interface SupabaseSessionStore {
    fun load(): StoredSupabaseSession?
    fun save(session: StoredSupabaseSession): Boolean
    fun clear(): Boolean
}

interface SessionCipher {
    fun encrypt(plaintext: ByteArray): ByteArray
    fun decrypt(ciphertext: ByteArray): ByteArray
    fun resetKey()
}

interface SessionPreferences {
    fun getString(key: String): String?
    fun putStringCommit(key: String, value: String): Boolean
    fun removeCommit(key: String): Boolean
}

/**
 * Reflection-free JSON codec for [StoredSupabaseSession] (safe under R8 and JVM unit tests).
 */
internal object StoredSessionCodec {
    private const val KEY_REFRESH_TOKEN = "refresh_token"
    private const val KEY_ACCESS_TOKEN = "access_token"
    private const val KEY_USER_ID = "user_id"
    private const val KEY_EMAIL = "email"
    private const val KEY_EXPIRES_AT = "expires_at_epoch_sec"
    private const val KEY_BACKEND_ORIGIN = "backend_origin"

    fun encode(session: StoredSupabaseSession): ByteArray {
        val obj = JsonObject().apply {
            addProperty(KEY_REFRESH_TOKEN, session.refreshToken)
            addProperty(KEY_ACCESS_TOKEN, session.accessToken)
            addProperty(KEY_USER_ID, session.userId)
            addProperty(KEY_EMAIL, session.email)
            addProperty(KEY_EXPIRES_AT, session.expiresAtEpochSec)
            addProperty(KEY_BACKEND_ORIGIN, session.backendOrigin)
        }
        return obj.toString().toByteArray(Charsets.UTF_8)
    }

    fun decode(bytes: ByteArray): StoredSupabaseSession? {
        return try {
            val obj = JsonParser.parseString(String(bytes, Charsets.UTF_8)).asJsonObject
            val refreshToken = obj.stringOrNull(KEY_REFRESH_TOKEN)?.trim().orEmpty()
            val accessToken = obj.stringOrNull(KEY_ACCESS_TOKEN)?.trim().orEmpty()
            val userId = obj.stringOrNull(KEY_USER_ID)?.trim().orEmpty()
            val email = obj.stringOrNull(KEY_EMAIL)?.trim().orEmpty()
            val expiresAt = obj.get(KEY_EXPIRES_AT)?.takeIf { it.isJsonPrimitive }?.asLong ?: 0L
            val backendOrigin = obj.stringOrNull(KEY_BACKEND_ORIGIN)?.trim().orEmpty()
            val session = StoredSupabaseSession(
                refreshToken = refreshToken,
                accessToken = accessToken,
                userId = userId,
                email = email,
                expiresAtEpochSec = expiresAt,
                backendOrigin = backendOrigin
            )
            session.takeIf { it.isStructurallyValid() }
        } catch (_: Exception) {
            null
        }
    }

    private fun JsonObject.stringOrNull(key: String): String? {
        val elem = get(key) ?: return null
        return if (elem.isJsonPrimitive) elem.asString else null
    }
}

/**
 * Android Keystore backed AES-256-GCM cipher.
 * Wire format: `[1-byte version][1-byte ivLength][iv][ciphertext + 128-bit GCM tag]`.
 */
class AndroidKeystoreSessionCipher(
    private val keyAlias: String = DEFAULT_KEY_ALIAS
) : SessionCipher {

    @Synchronized
    override fun encrypt(plaintext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        require(iv.size in 1..MAX_IV_LENGTH) { "Unexpected GCM IV length." }
        val encrypted = cipher.doFinal(plaintext)
        return ByteArray(2 + iv.size + encrypted.size).also { out ->
            out[0] = FORMAT_VERSION
            out[1] = iv.size.toByte()
            System.arraycopy(iv, 0, out, 2, iv.size)
            System.arraycopy(encrypted, 0, out, 2 + iv.size, encrypted.size)
        }
    }

    @Synchronized
    override fun decrypt(ciphertext: ByteArray): ByteArray {
        require(ciphertext.size > 2) { "Ciphertext is truncated." }
        require(ciphertext[0] == FORMAT_VERSION) { "Unsupported ciphertext version." }
        val ivLen = ciphertext[1].toInt() and 0xFF
        require(ivLen in 1..MAX_IV_LENGTH && ciphertext.size > 2 + ivLen) { "Invalid IV length." }
        val iv = ciphertext.copyOfRange(2, 2 + ivLen)
        val payload = ciphertext.copyOfRange(2 + ivLen, ciphertext.size)
        val key = getExistingKey() ?: error("Session encryption key not found.")
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        return cipher.doFinal(payload)
    }

    @Synchronized
    override fun resetKey() {
        runCatching {
            val ks = loadKeyStore()
            if (ks.containsAlias(keyAlias)) {
                ks.deleteEntry(keyAlias)
            }
        }
    }

    private fun getExistingKey(): SecretKey? {
        val ks = loadKeyStore()
        return if (ks.containsAlias(keyAlias)) {
            ks.getKey(keyAlias, null) as? SecretKey
        } else {
            null
        }
    }

    private fun getOrCreateKey(): SecretKey {
        getExistingKey()?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(KEY_SIZE_BITS)
            .setRandomizedEncryptionRequired(true)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private fun loadKeyStore(): KeyStore =
        KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    companion object {
        const val DEFAULT_KEY_ALIAS = "voltdex_supabase_session_key_v1"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val FORMAT_VERSION: Byte = 1
        private const val KEY_SIZE_BITS = 256
        private const val GCM_TAG_BITS = 128
        private const val MAX_IV_LENGTH = 32
    }
}

private class SharedPrefsSessionPreferences(
    context: Context,
    prefsName: String
) : SessionPreferences {
    private val prefs = context.applicationContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE)

    override fun getString(key: String): String? = prefs.getString(key, null)

    override fun putStringCommit(key: String, value: String): Boolean =
        prefs.edit().putString(key, value).commit()

    override fun removeCommit(key: String): Boolean =
        prefs.edit().remove(key).commit()
}

/**
 * Persists AES-256-GCM encrypted session blobs inside app-private [SharedPreferences].
 * Backups and device transfers are already disabled via manifest + backup XML rules.
 *
 * Durability and erasure guarantees:
 * - Uses synchronous `commit()` and checks every write/delete return value.
 * - On failed writes, retries once; if still failing, wipes any stale persisted entry.
 * - On failed deletes, retries once; if still failing, resets the Keystore key so any
 *   leftover ciphertext becomes cryptographically unrecoverable.
 */
class AndroidKeystoreSessionStore internal constructor(
    private val preferences: SessionPreferences,
    private val cipher: SessionCipher
) : SupabaseSessionStore {

    constructor(
        context: Context,
        cipher: SessionCipher = AndroidKeystoreSessionCipher(),
        prefsName: String = PREFS_NAME
    ) : this(
        preferences = SharedPrefsSessionPreferences(context, prefsName),
        cipher = cipher
    )

    private val lock = Any()

    override fun load(): StoredSupabaseSession? = synchronized(lock) {
        val encoded = preferences.getString(KEY_SESSION_BLOB) ?: return null
        if (encoded.isBlank()) {
            clearUnlocked()
            return null
        }
        return try {
            val rawCiphertext = Base64.getDecoder().decode(encoded)
            val plaintext = cipher.decrypt(rawCiphertext)
            val session = StoredSessionCodec.decode(plaintext)
            if (session == null) {
                clearUnlocked()
            }
            session
        } catch (_: Exception) {
            // Corrupted ciphertext, invalidated key, or unreadable payload: fail closed to SignedOut.
            cipher.resetKey()
            clearUnlocked()
            null
        }
    }

    override fun save(session: StoredSupabaseSession): Boolean = synchronized(lock) {
        if (!session.isStructurallyValid()) {
            clearUnlocked()
            return false
        }
        val plaintext = StoredSessionCodec.encode(session)
        val encrypted = try {
            cipher.encrypt(plaintext)
        } catch (_: Exception) {
            // Retry once with a fresh Keystore key if the previous key was invalidated.
            try {
                cipher.resetKey()
                cipher.encrypt(plaintext)
            } catch (_: Exception) {
                clearUnlocked()
                return false
            }
        }
        val encoded = Base64.getEncoder().encodeToString(encrypted)
        if (preferences.putStringCommit(KEY_SESSION_BLOB, encoded)) {
            return true
        }
        // Retry synchronous commit once before wiping any stale session entry.
        if (preferences.putStringCommit(KEY_SESSION_BLOB, encoded)) {
            return true
        }
        clearUnlocked()
        return false
    }

    override fun clear(): Boolean = synchronized(lock) {
        clearUnlocked()
    }

    private fun clearUnlocked(): Boolean {
        if (preferences.removeCommit(KEY_SESSION_BLOB)) {
            return true
        }
        if (preferences.removeCommit(KEY_SESSION_BLOB)) {
            return true
        }
        // Cryptographic erasure: destroy the encryption key so any leftover blob cannot be decrypted.
        cipher.resetKey()
        return false
    }

    companion object {
        const val PREFS_NAME = "voltdex_secure_session"
        internal const val KEY_SESSION_BLOB = "encrypted_session_v1"
    }
}
