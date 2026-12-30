package com.jayesh.voltdex.data.local

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.jayesh.voltdex.data.admin.ProductImageProcessor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.security.MessageDigest

data class CompanyLogoEntry(
    val file: File,
    val updatedAtMs: Long,
    val version: Int = 0,
    val sha256: String? = null,
    val storageKey: String? = null,
    val isPendingLocalMigration: Boolean = false
) {
    val cacheKey: String get() = "${file.absolutePath}#v=$version#t=$updatedAtMs"
}

private data class StoredLogoMeta(
    val fileName: String = "",
    val updatedAtMs: Long = 0L,
    val version: Int = 0,
    val sha256: String? = null,
    val storageKey: String? = null,
    val isPendingLocalMigration: Boolean = false
)

/**
 * Persistent offline cache for company logos stored in app-private storage (`filesDir/company_logos/`).
 * Tracks version/SHA-256/storage key in `metadata.json` so sync skips unchanged files, rejects
 * stale downloads, and preserves v1.2 locally uploaded logos for safe one-time owner migration.
 */
class CompanyLogoStore(
    private val storageDir: File
) {
    constructor(context: Context) : this(File(context.filesDir, DIR_NAME))

    private val lock = Any()
    private val gson = Gson()
    private val metadataFile: File get() = File(storageDir, METADATA_FILE_NAME)

    private val _logos = MutableStateFlow<Map<String, CompanyLogoEntry>>(scanDirectory())
    val logos: StateFlow<Map<String, CompanyLogoEntry>> = _logos.asStateFlow()

    suspend fun saveLogo(companyId: String, inputStream: InputStream): CompanyLogoEntry =
        withContext(Dispatchers.IO) {
            val key = normalizeKey(companyId)
                ?: throw IllegalArgumentException("Invalid company identifier.")
            val processed = ProductImageProcessor.process(inputStream)
            writeLogoBytes(key, processed.detailBytes)
        }

    internal fun writeLogoBytes(rawKey: String, bytes: ByteArray): CompanyLogoEntry =
        synchronized(lock) {
            val key = normalizeKey(rawKey)
                ?: throw IllegalArgumentException("Invalid company identifier.")
            val target = writeAtomic(key, bytes)
            val entry = CompanyLogoEntry(
                file = target,
                updatedAtMs = System.currentTimeMillis(),
                version = 0,
                sha256 = sha256Hex(bytes),
                storageKey = null,
                isPendingLocalMigration = true
            )
            updateMapAndPersist(_logos.value + (key to entry))
            entry
        }

    /**
     * Atomically caches a verified remote logo. Returns false (keeping the existing file intact)
     * if a strictly newer logo version is already cached.
     */
    fun writeRemoteLogoBytes(
        rawKey: String,
        storageKey: String,
        version: Int,
        sha256: String,
        bytes: ByteArray
    ): Boolean = synchronized(lock) {
        val key = normalizeKey(rawKey) ?: return false
        if (bytes.isEmpty()) return false
        val existing = _logos.value[key]
        if (existing != null && !existing.isPendingLocalMigration && existing.version > version) {
            return false
        }
        val target = writeAtomic(key, bytes)
        val entry = CompanyLogoEntry(
            file = target,
            updatedAtMs = System.currentTimeMillis(),
            version = version,
            sha256 = sha256.lowercase(),
            storageKey = storageKey,
            isPendingLocalMigration = false
        )
        updateMapAndPersist(_logos.value + (key to entry))
        true
    }

    fun markRemoteSynced(
        rawKey: String,
        storageKey: String,
        version: Int,
        sha256: String
    ): Boolean = synchronized(lock) {
        val key = normalizeKey(rawKey) ?: return false
        val existing = _logos.value[key] ?: return false
        if (!existing.file.exists()) return false
        if (!existing.isPendingLocalMigration && existing.version > version) return false
        val updated = existing.copy(
            updatedAtMs = System.currentTimeMillis(),
            version = version,
            sha256 = sha256.lowercase(),
            storageKey = storageKey,
            isPendingLocalMigration = false
        )
        updateMapAndPersist(_logos.value + (key to updated))
        true
    }

    fun pendingLocalMigrations(): Map<String, CompanyLogoEntry> = synchronized(lock) {
        _logos.value.filterValues { it.isPendingLocalMigration && it.file.isFile }
    }

    fun getEntry(rawKey: String?): CompanyLogoEntry? = synchronized(lock) {
        val key = normalizeKey(rawKey) ?: return null
        _logos.value[key]
    }

    suspend fun removeLogo(companyId: String): Boolean = withContext(Dispatchers.IO) {
        removeLogoSync(companyId)
    }

    internal fun removeLogoSync(rawKey: String): Boolean = synchronized(lock) {
        val key = normalizeKey(rawKey) ?: return false
        val target = File(storageDir, "$key.webp")
        val deleted = if (target.exists()) target.delete() else false
        if (_logos.value.containsKey(key)) {
            updateMapAndPersist(_logos.value - key)
        }
        deleted
    }

    fun removeIfNotNewer(rawKey: String, maxAllowedVersion: Int? = null): Boolean = synchronized(lock) {
        val key = normalizeKey(rawKey) ?: return false
        val existing = _logos.value[key] ?: return false
        if (maxAllowedVersion != null && !existing.isPendingLocalMigration && existing.version > maxAllowedVersion) {
            return false
        }
        removeLogoSync(key)
    }

    fun refresh() = synchronized(lock) {
        _logos.value = scanDirectory()
    }

    private fun writeAtomic(key: String, bytes: ByteArray): File {
        if (!storageDir.exists() && !storageDir.mkdirs()) {
            throw IllegalStateException("Unable to create logo storage directory.")
        }
        val target = File(storageDir, "$key.webp")
        val tmp = File(storageDir, "$key.webp.tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
        return target
    }

    private fun updateMapAndPersist(next: Map<String, CompanyLogoEntry>) {
        _logos.value = next
        if (!storageDir.exists() && !storageDir.mkdirs()) return
        val serialized = next.mapValues { (_, entry) ->
            StoredLogoMeta(
                fileName = entry.file.name,
                updatedAtMs = entry.updatedAtMs,
                version = entry.version,
                sha256 = entry.sha256,
                storageKey = entry.storageKey,
                isPendingLocalMigration = entry.isPendingLocalMigration
            )
        }
        runCatching {
            val tmp = File(storageDir, "$METADATA_FILE_NAME.tmp")
            tmp.writeText(gson.toJson(serialized))
            if (!tmp.renameTo(metadataFile)) {
                tmp.copyTo(metadataFile, overwrite = true)
                tmp.delete()
            }
        }
    }

    private fun readMetadata(): Map<String, StoredLogoMeta> {
        if (!metadataFile.isFile) return emptyMap()
        return runCatching {
            val type = object : TypeToken<Map<String, StoredLogoMeta>>() {}.type
            gson.fromJson<Map<String, StoredLogoMeta>>(metadataFile.readText(), type).orEmpty()
        }.getOrDefault(emptyMap())
    }

    private fun scanDirectory(): Map<String, CompanyLogoEntry> {
        if (!storageDir.isDirectory) return emptyMap()
        val storedMeta = readMetadata()
        return storageDir.listFiles { file ->
            file.isFile && file.extension.equals("webp", ignoreCase = true)
        }.orEmpty()
            .associate { file ->
                val key = file.nameWithoutExtension
                val meta = storedMeta[key]
                val entry = if (meta != null && meta.fileName == file.name) {
                    CompanyLogoEntry(
                        file = file,
                        updatedAtMs = if (meta.updatedAtMs > 0L) meta.updatedAtMs else file.lastModified(),
                        version = meta.version,
                        sha256 = meta.sha256,
                        storageKey = meta.storageKey,
                        isPendingLocalMigration = meta.isPendingLocalMigration
                    )
                } else {
                    // Existing v1.2 locally uploaded logo with no metadata yet: preserve for safe owner migration.
                    CompanyLogoEntry(
                        file = file,
                        updatedAtMs = file.lastModified(),
                        version = 0,
                        sha256 = runCatching { sha256Hex(file.readBytes()) }.getOrNull(),
                        storageKey = null,
                        isPendingLocalMigration = true
                    )
                }
                key to entry
            }
    }

    companion object {
        const val DIR_NAME = "company_logos"
        private const val METADATA_FILE_NAME = "metadata.json"
        private val INVALID_CHARS = Regex("[^a-z0-9_-]+")

        fun normalizeKey(raw: String?): String? {
            val trimmed = raw?.trim()?.lowercase().orEmpty()
            if (trimmed.isEmpty()) return null
            val slug = trimmed
                .replace(INVALID_CHARS, "-")
                .trim('-', '_')
            if (slug.isNotEmpty() && !slug.contains("..")) return slug
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(trimmed.toByteArray(Charsets.UTF_8))
                .take(12)
                .joinToString("") { "%02x".format(it) }
            return "c-$digest"
        }

        fun findLogo(
            logos: Map<String, CompanyLogoEntry>,
            remoteId: String?,
            name: String?
        ): CompanyLogoEntry? {
            val byRemote = normalizeKey(remoteId)?.let { logos[it] }
            if (byRemote != null) return byRemote
            return normalizeKey(name)?.let { logos[it] }
        }

        fun sha256Hex(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256")
                .digest(bytes)
                .joinToString("") { "%02x".format(it) }
    }
}
