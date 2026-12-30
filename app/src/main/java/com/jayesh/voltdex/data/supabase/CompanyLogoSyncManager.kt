package com.jayesh.voltdex.data.supabase

import android.util.Log
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.annotations.SerializedName
import com.google.gson.reflect.TypeToken
import com.jayesh.voltdex.data.admin.ProductImageProcessor
import com.jayesh.voltdex.data.local.CompanyLogoStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.util.UUID

data class RemoteCompanyLogo(
    @SerializedName("company_id") val companyId: String = "",
    @SerializedName("logo_storage_key") val storageKey: String = "",
    @SerializedName("logo_version") val version: Int = 0,
    @SerializedName("logo_sha256") val sha256: String = "",
    @SerializedName("logo_updated_at") val updatedAt: String? = null,
    @SerializedName("previous_storage_key") val previousStorageKey: String? = null
)

sealed interface CompanyLogoSyncResult {
    data object NotAuthenticated : CompanyLogoSyncResult
    data object AlreadyRunning : CompanyLogoSyncResult
    data object BackendNotReady : CompanyLogoSyncResult
    data class Success(
        val downloaded: Int,
        val removed: Int,
        val skipped: Int,
        val migrated: Int,
        val failed: Int
    ) : CompanyLogoSyncResult
    data class Failed(val message: String, val isOffline: Boolean) : CompanyLogoSyncResult
}

/**
 * Coordinates private Supabase Storage + RPC backed company logo management and sync.
 * Uses [CompanyLogoStore] strictly as a verified, versioned offline cache.
 *
 * All uploads, removals, and sync passes share [operationMutex] so concurrent calls
 * cannot overwrite or delete a newer logo.
 */
class CompanyLogoSyncManager(
    private val rpcClient: SupabaseRpcClient,
    private val logoStore: CompanyLogoStore,
    private val isAuthenticatedProvider: () -> Boolean,
    private val isOwnerProvider: () -> Boolean,
    private val verifyOwnerLive: suspend () -> Boolean,
    private val gson: Gson = SupabaseHttpFactory.createGson(),
    private val clockMs: () -> Long = System::currentTimeMillis
) {
    // Shared across sync, upload, and remove to prevent races on cache and remote state.
    private val operationMutex = Mutex()

    @Volatile
    var needsReconnectSync: Boolean = false
        private set

    @Volatile
    private var lastSyncSuccessMs: Long = 0L

    fun shouldRunLightweightForegroundCheck(minIntervalMs: Long = 15_000L): Boolean {
        return needsReconnectSync || (clockMs() - lastSyncSuccessMs) >= minIntervalMs
    }

    suspend fun syncLogos(includeAdminInactive: Boolean = false): CompanyLogoSyncResult =
        withContext(Dispatchers.IO) {
            if (!isAuthenticatedProvider()) return@withContext CompanyLogoSyncResult.NotAuthenticated
            if (!operationMutex.tryLock()) return@withContext CompanyLogoSyncResult.AlreadyRunning

            try {
                // Live-check ownership only when needed (admin view or pending v1.2 local logos)
                // so regular users without pending migrations never make an extra RPC call.
                val hasPendingLocal = logoStore.pendingLocalMigrations().isNotEmpty()
                val liveOwner: Boolean? = if (includeAdminInactive || hasPendingLocal) {
                    checkOwnerLiveTriState()
                } else {
                    if (isOwnerProvider()) true else false
                }
                val isConfirmedOwner = liveOwner == true

                val rpcName = if (includeAdminInactive && isConfirmedOwner) {
                    "admin_list_company_logos"
                } else {
                    "list_active_company_logos"
                }
                val listType = object : TypeToken<List<RemoteCompanyLogo>>() {}.type
                val remoteList: List<RemoteCompanyLogo> = try {
                    rpcClient.callRpc(rpcName, JsonObject(), listType)
                } catch (e: SupabaseApiException) {
                    if (isMissingLogoRpc(e)) {
                        needsReconnectSync = false
                        safeLogWarn("Company logo RPC '$rpcName' not deployed yet; keeping local cache.")
                        return@withContext CompanyLogoSyncResult.BackendNotReady
                    }
                    throw e
                }

                val remoteByKey = LinkedHashMap<String, RemoteCompanyLogo>()
                for (item in remoteList) {
                    val key = CompanyLogoStore.normalizeKey(item.companyId) ?: continue
                    if (item.storageKey.isNotBlank() && item.sha256.isNotBlank() && item.version >= 1) {
                        remoteByKey[key] = item
                    }
                }

                var migrated = 0
                var failed = 0

                // One-time safe owner migration of existing v1.2 local logos.
                // Only runs after live owner confirmation, and never overwrites a remote logo.
                if (hasPendingLocal && isConfirmedOwner) {
                    // Check all companies (including inactive) so we never overwrite an inactive company's remote logo.
                    val allRemoteByKey = runCatching {
                        val all: List<RemoteCompanyLogo> = rpcClient.callRpc("admin_list_company_logos", JsonObject(), listType)
                        all.mapNotNull { r ->
                            CompanyLogoStore.normalizeKey(r.companyId)?.let { k -> k to r }
                        }.toMap()
                    }.getOrNull()

                    if (allRemoteByKey == null) {
                        // Cannot conclusively verify remote state -> preserve pending local logos and retry later.
                        failed++
                    } else {
                        val pending = logoStore.pendingLocalMigrations()
                        for ((key, localEntry) in pending) {
                            if (allRemoteByKey.containsKey(key) || remoteByKey.containsKey(key)) {
                                // Remote logo takes precedence; download loop below updates active entries.
                                allRemoteByKey[key]?.let { existingRemote ->
                                    if (!remoteByKey.containsKey(key) && includeAdminInactive) {
                                        remoteByKey[key] = existingRemote
                                    }
                                }
                                continue
                            }
                            val ok = migrateSinglePendingLogo(key, localEntry.file.readBytes(), remoteByKey)
                            if (ok) migrated++ else failed++
                        }
                    }
                } else if (hasPendingLocal && liveOwner == null) {
                    // Owner check hit a transient/ambiguous error -> preserve pending local logos and retry later.
                    failed++
                }

                var downloaded = 0
                var skipped = 0
                for ((key, remote) in remoteByKey) {
                    val cached = logoStore.getEntry(key)
                    val upToDate = cached != null &&
                        !cached.isPendingLocalMigration &&
                        cached.version == remote.version &&
                        cached.sha256.equals(remote.sha256, ignoreCase = true) &&
                        cached.storageKey == remote.storageKey &&
                        cached.file.isFile
                    if (upToDate) {
                        skipped++
                        continue
                    }
                    if (cached != null && !cached.isPendingLocalMigration && cached.version > remote.version) {
                        skipped++
                        continue
                    }

                    val didDownload = runCatching {
                        val bytes = rpcClient.downloadStorageObject(COMPANY_LOGOS_BUCKET, remote.storageKey)
                        val actualSha = CompanyLogoStore.sha256Hex(bytes)
                        if (!actualSha.equals(remote.sha256, ignoreCase = true)) {
                            throw IllegalStateException("Logo checksum mismatch for '$key'.")
                        }
                        logoStore.writeRemoteLogoBytes(
                            rawKey = key,
                            storageKey = remote.storageKey,
                            version = remote.version,
                            sha256 = remote.sha256,
                            bytes = bytes
                        )
                    }.onFailure { err ->
                        failed++
                        safeLogWarn("Failed to download company logo for '$key': ${err.message}")
                    }.getOrDefault(false)
                    if (didDownload) downloaded++
                }

                // Remove cached remote logos that no longer exist on the server.
                // NEVER delete pending v1.2 local logos here: they are only replaced when a
                // published remote logo exists or removed explicitly by the owner after migration.
                var removed = 0
                val cachedSnapshot = logoStore.logos.value.toMap()
                for ((key, entry) in cachedSnapshot) {
                    if (key in remoteByKey) continue
                    if (entry.isPendingLocalMigration) continue
                    if (isConfirmedOwner && !includeAdminInactive) {
                        // Owner's inactive company logos are absent from list_active_company_logos();
                        // don't evict them during a regular active-only sync pass.
                        continue
                    }
                    val latest = logoStore.getEntry(key)
                    if (latest != null && !latest.isPendingLocalMigration && latest.version > entry.version) continue
                    if (logoStore.removeIfNotNewer(key, maxAllowedVersion = entry.version)) removed++
                }

                needsReconnectSync = failed > 0
                if (failed == 0) lastSyncSuccessMs = clockMs()
                CompanyLogoSyncResult.Success(
                    downloaded = downloaded,
                    removed = removed,
                    skipped = skipped,
                    migrated = migrated,
                    failed = failed
                )
            } catch (e: SupabaseAuthExpiredException) {
                CompanyLogoSyncResult.NotAuthenticated
            } catch (e: Exception) {
                val isOffline = e is java.io.IOException
                needsReconnectSync = true
                safeLogWarn("Company logo sync failed (offline=$isOffline): ${e.message}")
                CompanyLogoSyncResult.Failed(e.message ?: "Logo sync failed.", isOffline = isOffline)
            } finally {
                operationMutex.unlock()
            }
        }

    suspend fun uploadCompanyLogo(
        companyId: String,
        inputStream: InputStream
    ): RemoteCompanyLogo = withContext(Dispatchers.IO) {
        val processed = ProductImageProcessor.process(inputStream)
        val bytes = processed.detailBytes
        val sha256 = CompanyLogoStore.sha256Hex(bytes)

        operationMutex.withLock {
            if (!verifyOwnerLive()) {
                throw SupabaseAccessDeniedException("Owner permission could not be verified.")
            }
            val key = CompanyLogoStore.normalizeKey(companyId)
                ?: throw IllegalArgumentException("Invalid company identifier.")

            val currentRemote = fetchOwnerLogoForCompany(key)
            val expectedVersion = currentRemote?.version ?: 0
            val storageKey = "$key/v${expectedVersion + 1}-${UUID.randomUUID()}.webp"

            rpcClient.uploadStorageObject(COMPANY_LOGOS_BUCKET, storageKey, bytes, "image/webp")
            val published = try {
                callSetCompanyLogoRpc(
                    companyId = key,
                    storageKey = storageKey,
                    sha256 = sha256,
                    expectedVersion = if (currentRemote != null) expectedVersion else null
                )
            } catch (e: Exception) {
                val reconciled = reconcileOrCleanupUpload(key, storageKey)
                reconciled ?: throw e
            }

            // Update offline cache ONLY after backend confirmed the publish.
            logoStore.writeRemoteLogoBytes(
                rawKey = key,
                storageKey = published.storageKey,
                version = published.version,
                sha256 = published.sha256,
                bytes = bytes
            )

            val previousKey = published.previousStorageKey ?: currentRemote?.storageKey
            if (!previousKey.isNullOrBlank() && previousKey != published.storageKey) {
                runCatching { rpcClient.deleteStorageObject(COMPANY_LOGOS_BUCKET, previousKey) }
            }
            published
        }
    }

    suspend fun removeCompanyLogo(companyId: String) = withContext(Dispatchers.IO) {
        operationMutex.withLock {
            if (!verifyOwnerLive()) {
                throw SupabaseAccessDeniedException("Owner permission could not be verified.")
            }
            val key = CompanyLogoStore.normalizeKey(companyId)
                ?: throw IllegalArgumentException("Invalid company identifier.")
            val currentRemote = fetchOwnerLogoForCompany(key)
            val params = JsonObject().apply {
                addProperty("p_company_id", key)
                if (currentRemote != null) {
                    addProperty("p_expected_logo_version", currentRemote.version)
                }
            }
            val raw = rpcClient.callRpcJson("admin_remove_company_logo", params)
            val json = gson.fromJson(raw, JsonObject::class.java)
            val removedKey = json.get("removed_storage_key")?.takeIf { !it.isJsonNull }?.asString
            val newVersion = json.get("logo_version")?.takeIf { !it.isJsonNull }?.asInt

            // Remove local cached logo ONLY after backend confirmation, guarding against newer versions.
            logoStore.removeIfNotNewer(key, maxAllowedVersion = newVersion)
            if (!removedKey.isNullOrBlank()) {
                runCatching { rpcClient.deleteStorageObject(COMPANY_LOGOS_BUCKET, removedKey) }
            }
        }
    }

    private suspend fun migrateSinglePendingLogo(
        key: String,
        bytes: ByteArray,
        remoteByKey: MutableMap<String, RemoteCompanyLogo>
    ): Boolean {
        if (bytes.isEmpty()) return false
        return runCatching {
            val sha = CompanyLogoStore.sha256Hex(bytes)
            val storageKey = "$key/v1-${UUID.randomUUID()}.webp"
            rpcClient.uploadStorageObject(COMPANY_LOGOS_BUCKET, storageKey, bytes, "image/webp")
            val published = try {
                callSetCompanyLogoRpc(
                    companyId = key,
                    storageKey = storageKey,
                    sha256 = sha,
                    expectedVersion = 0
                )
            } catch (e: Exception) {
                reconcileOrCleanupUpload(key, storageKey) ?: throw e
            }
            logoStore.markRemoteSynced(key, published.storageKey, published.version, published.sha256)
            remoteByKey[key] = published
            true
        }.onFailure { err ->
            safeLogWarn("Deferred local logo migration for '$key': ${err.message}")
        }.getOrDefault(false)
    }

    /**
     * After an ambiguous RPC error during publish, checks live server state before touching
     * the newly uploaded storage object:
     * - If the server actually published [uploadedKey], returns the confirmed record (never deletes!).
     * - If the server conclusively shows [uploadedKey] is NOT published, deletes the orphan best-effort.
     * - If live confirmation itself fails (offline/timeout/5xx), leaves the object untouched and returns null.
     */
    private suspend fun reconcileOrCleanupUpload(
        companyKey: String,
        uploadedKey: String
    ): RemoteCompanyLogo? {
        val listType = object : TypeToken<List<RemoteCompanyLogo>>() {}.type
        val all: List<RemoteCompanyLogo> = runCatching {
            rpcClient.callRpc<List<RemoteCompanyLogo>>("admin_list_company_logos", JsonObject(), listType)
        }.getOrNull() ?: return null // Server state unknown -> NEVER delete the uploaded object.
        val found = all.firstOrNull { CompanyLogoStore.normalizeKey(it.companyId) == companyKey }
        if (found?.storageKey == uploadedKey) {
            return found // Actually published before the response dropped.
        }
        runCatching { rpcClient.deleteStorageObject(COMPANY_LOGOS_BUCKET, uploadedKey) }
        return null
    }

    /**
     * Returns true if server confirms owner, false if server explicitly denies owner,
     * or null on transient/ambiguous errors so pending local logos are never discarded.
     */
    private suspend fun checkOwnerLiveTriState(): Boolean? = try {
        val raw = rpcClient.callRpcJson("is_current_user_owner", JsonObject()).trim()
        when (raw.lowercase()) {
            "true" -> true
            "false" -> false
            else -> null
        }
    } catch (_: SupabaseAuthExpiredException) {
        null
    } catch (_: Exception) {
        null
    }

    private suspend fun fetchOwnerLogoForCompany(companyKey: String): RemoteCompanyLogo? {
        val listType = object : TypeToken<List<RemoteCompanyLogo>>() {}.type
        val all: List<RemoteCompanyLogo> = rpcClient.callRpc("admin_list_company_logos", JsonObject(), listType)
        return all.firstOrNull { CompanyLogoStore.normalizeKey(it.companyId) == companyKey }
    }

    private suspend fun callSetCompanyLogoRpc(
        companyId: String,
        storageKey: String,
        sha256: String,
        expectedVersion: Int?
    ): RemoteCompanyLogo {
        val params = JsonObject().apply {
            addProperty("p_company_id", companyId)
            addProperty("p_storage_key", storageKey)
            addProperty("p_sha256", sha256)
            if (expectedVersion != null) {
                addProperty("p_expected_logo_version", expectedVersion)
            }
        }
        val raw = rpcClient.callRpcJson("admin_set_company_logo", params)
        return gson.fromJson(raw, RemoteCompanyLogo::class.java)
    }

    private fun isMissingLogoRpc(e: SupabaseApiException): Boolean =
        e.statusCode == 404 || e.errorCode == "PGRST202" || e.errorCode == "42883"

    private fun safeLogWarn(message: String) {
        runCatching { Log.w(TAG, message) }
    }

    companion object {
        const val COMPANY_LOGOS_BUCKET = "company-logos"
        private const val TAG = "CompanyLogoSync"
    }
}
