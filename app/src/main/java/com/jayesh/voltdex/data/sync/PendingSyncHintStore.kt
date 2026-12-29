package com.jayesh.voltdex.data.sync

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit

/**
 * Persisted snapshot of pending remote catalogue update hints so rapid pushes coalesce
 * and survive process death, offline periods, and active sync runs.
 */
data class PendingSyncHint(
    val versionHint: Long? = null,
    val forceSync: Boolean = false,
    val forceGeneration: Long = 0L,
    val futureHintAttempts: Int = 0
) {
    val hasPendingWork: Boolean
        get() = versionHint != null || forceSync
}

interface PendingSyncHintStore {
    fun read(): PendingSyncHint
    fun write(hint: PendingSyncHint)
}

class SharedPrefsPendingSyncHintStore(context: Context) : PendingSyncHintStore {
    private val prefs: SharedPreferences = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun read(): PendingSyncHint {
        val hasVersion = prefs.getBoolean(KEY_HAS_VERSION_HINT, false)
        val version = if (hasVersion) prefs.getLong(KEY_VERSION_HINT, -1L).takeIf { it >= 0L } else null
        return PendingSyncHint(
            versionHint = version,
            forceSync = prefs.getBoolean(KEY_FORCE_SYNC, false),
            forceGeneration = prefs.getLong(KEY_FORCE_GENERATION, 0L),
            futureHintAttempts = prefs.getInt(KEY_FUTURE_HINT_ATTEMPTS, 0)
        )
    }

    @SuppressLint("ApplySharedPref")
    override fun write(hint: PendingSyncHint) {
        // Use commit = true so hints persisted inside short-lived FCM callbacks survive process exit.
        prefs.edit(commit = true) {
            if (hint.versionHint != null && hint.versionHint >= 0L) {
                putBoolean(KEY_HAS_VERSION_HINT, true)
                putLong(KEY_VERSION_HINT, hint.versionHint)
            } else {
                putBoolean(KEY_HAS_VERSION_HINT, false)
                remove(KEY_VERSION_HINT)
            }
            putBoolean(KEY_FORCE_SYNC, hint.forceSync)
            putLong(KEY_FORCE_GENERATION, hint.forceGeneration)
            putInt(KEY_FUTURE_HINT_ATTEMPTS, hint.futureHintAttempts)
        }
    }

    companion object {
        private const val PREFS_NAME = "voltdex_pending_sync_hints"
        private const val KEY_HAS_VERSION_HINT = "has_version_hint"
        private const val KEY_VERSION_HINT = "version_hint"
        private const val KEY_FORCE_SYNC = "force_sync"
        private const val KEY_FORCE_GENERATION = "force_generation"
        private const val KEY_FUTURE_HINT_ATTEMPTS = "future_hint_attempts"
    }
}

enum class CoalescedWorkerOutcome {
    SUCCESS,
    RETRY,
    FAILURE
}

/**
 * Coordinates durable coalescing of remote version hints and deleted-message events on top of
 * the single existing [CatalogueSyncEngine]. Ensures:
 * - Multiple rapid hints converge to the highest version.
 * - Updates arriving mid-sync are never silently dropped by WorkManager's KEEP policy.
 * - Invalid future version hints stop retrying after [maxFutureHintAttempts].
 * - Pending hints persist across process death and offline periods.
 */
class SyncHintCoordinator(
    private val store: PendingSyncHintStore,
    private val knownLocalVersion: () -> Long?,
    private val enqueueOneTimeSync: () -> Unit,
    private val scheduleFollowUpSync: () -> Unit,
    private val maxCoalescedPasses: Int = DEFAULT_MAX_COALESCED_PASSES,
    private val maxFutureHintAttempts: Int = DEFAULT_MAX_FUTURE_HINT_ATTEMPTS,
    private val maxWorkerRetries: Int = CatalogueSyncWorker.MAX_WORKER_RETRIES,
    private val clockMs: () -> Long = System::currentTimeMillis
) {
    private val lock = Any()
    private var workerActive = false
    private var followUpQueued = false
    private var lastWorkerExitMs = 0L

    fun hasPendingWork(): Boolean = synchronized(lock) {
        store.read().hasPendingWork
    }

    fun onVersionHint(versionHint: Long): Boolean {
        if (versionHint < 0L) return false
        val localVersion = knownLocalVersion()
        if (localVersion != null && versionHint <= localVersion) {
            return false
        }

        val action = synchronized(lock) {
            val current = store.read()
            if (current.versionHint == null || versionHint > current.versionHint) {
                store.write(
                    current.copy(
                        versionHint = versionHint,
                        futureHintAttempts = 0
                    )
                )
            }
            chooseEnqueueActionLocked()
        }
        dispatchEnqueueAction(action)
        return true
    }

    fun onMessagesDeleted() {
        val action = synchronized(lock) {
            val current = store.read()
            store.write(
                current.copy(
                    forceSync = true,
                    forceGeneration = current.forceGeneration + 1L
                )
            )
            chooseEnqueueActionLocked()
        }
        dispatchEnqueueAction(action)
    }

    private fun chooseEnqueueActionLocked(): EnqueueAction = when {
        // Defer to the active worker's exit check so WorkManager's KEEP policy cannot drop it.
        workerActive -> EnqueueAction.NONE
        // A single follow-up worker is already appended to drain coalesced hints.
        followUpQueued -> EnqueueAction.NONE
        // Guard the brief gap after workerActive flips false while WorkManager finishes doWork().
        lastWorkerExitMs > 0L && (clockMs() - lastWorkerExitMs) in 0L until EXIT_GUARD_WINDOW_MS -> {
            followUpQueued = true
            EnqueueAction.FOLLOW_UP
        }
        else -> EnqueueAction.KEEP
    }

    private fun dispatchEnqueueAction(action: EnqueueAction) {
        when (action) {
            EnqueueAction.KEEP -> enqueueOneTimeSync()
            EnqueueAction.FOLLOW_UP -> scheduleFollowUpSync()
            EnqueueAction.NONE -> Unit
        }
    }

    fun captureSnapshot(): PendingSyncHint = synchronized(lock) {
        store.read()
    }

    /**
     * Reconciles pending hints when launch/foreground/manual sync completes outside WorkManager.
     * Clears satisfied hints (preventing duplicate downloads) and triggers a follow-up worker if
     * a newer hint or deleted-message event arrived while the external sync was running.
     */
    fun onExternalSyncResult(snapshot: PendingSyncHint, result: SyncResult) {
        val action = synchronized(lock) {
            val syncedVersion = result.authoritativeVersionOrNull() ?: return@synchronized EnqueueAction.NONE
            val current = store.read()
            var updated = current

            if (snapshot.forceSync && current.forceGeneration == snapshot.forceGeneration) {
                updated = updated.copy(forceSync = false)
            }
            if (current.versionHint != null && syncedVersion >= current.versionHint) {
                updated = updated.copy(versionHint = null, futureHintAttempts = 0)
            }
            if (updated != current) {
                store.write(updated)
            }

            val newHigherHint = updated.versionHint != null &&
                (snapshot.versionHint == null || updated.versionHint > snapshot.versionHint) &&
                updated.versionHint > syncedVersion
            val newForceSync = updated.forceSync &&
                (!snapshot.forceSync || updated.forceGeneration > snapshot.forceGeneration)
            if (newHigherHint || newForceSync) chooseEnqueueActionLocked() else EnqueueAction.NONE
        }

        dispatchEnqueueAction(action)
    }

    suspend fun runCoalescedSync(
        runAttemptCount: Int,
        syncBlock: suspend () -> SyncResult
    ): CoalescedWorkerOutcome {
        synchronized(lock) {
            workerActive = true
            followUpQueued = false
        }
        var shouldScheduleFollowUp = false
        var exitedWithSuccess = false
        try {
            var passes = 0
            while (true) {
                val snapshot = captureSnapshot()
                val result = syncBlock()
                passes++

                when (result) {
                    is SyncResult.InitialSyncComplete,
                    is SyncResult.IncrementalSyncComplete,
                    is SyncResult.UpToDate -> {
                        val syncedVersion = result.authoritativeVersionOrNull() ?: run {
                            exitedWithSuccess = true
                            return CoalescedWorkerOutcome.SUCCESS
                        }
                        val decision = synchronized(lock) {
                            reconcileAfterSuccessLocked(snapshot, syncedVersion, passes)
                        }
                        when (decision) {
                            PostSuccessDecision.DONE -> {
                                exitedWithSuccess = true
                                return CoalescedWorkerOutcome.SUCCESS
                            }
                            PostSuccessDecision.LOOP_AGAIN -> continue
                            PostSuccessDecision.RETRY -> return CoalescedWorkerOutcome.RETRY
                            PostSuccessDecision.FOLLOW_UP -> {
                                shouldScheduleFollowUp = true
                                exitedWithSuccess = true
                                return CoalescedWorkerOutcome.SUCCESS
                            }
                        }
                    }
                    is SyncResult.AlreadyRunning -> {
                        return if (runAttemptCount < maxWorkerRetries) {
                            CoalescedWorkerOutcome.RETRY
                        } else {
                            CoalescedWorkerOutcome.FAILURE
                        }
                    }
                    is SyncResult.Offline,
                    is SyncResult.ConflictRetryLater -> {
                        // Keep pending hints durable so network recovery or retry picks them up.
                        return if (runAttemptCount < maxWorkerRetries) {
                            CoalescedWorkerOutcome.RETRY
                        } else {
                            CoalescedWorkerOutcome.FAILURE
                        }
                    }
                    is SyncResult.NotAuthenticated -> {
                        // Keep pending hints durable until the user signs in again.
                        return CoalescedWorkerOutcome.SUCCESS
                    }
                    is SyncResult.NotConfigured -> {
                        synchronized(lock) {
                            val current = store.read()
                            if (current.hasPendingWork) {
                                store.write(
                                    current.copy(
                                        versionHint = null,
                                        forceSync = false,
                                        futureHintAttempts = 0
                                    )
                                )
                            }
                        }
                        return CoalescedWorkerOutcome.SUCCESS
                    }
                    is SyncResult.Failed -> {
                        if (result.retryable) {
                            return if (runAttemptCount < maxWorkerRetries) {
                                CoalescedWorkerOutcome.RETRY
                            } else {
                                CoalescedWorkerOutcome.FAILURE
                            }
                        }
                        synchronized(lock) {
                            val current = store.read()
                            if (current.hasPendingWork) {
                                store.write(
                                    current.copy(
                                        versionHint = null,
                                        forceSync = false,
                                        futureHintAttempts = 0
                                    )
                                )
                            }
                        }
                        return CoalescedWorkerOutcome.FAILURE
                    }
                }
            }
        } finally {
            val enqueueFollowUpNow = synchronized(lock) {
                workerActive = false
                lastWorkerExitMs = clockMs()
                // Catch any hint that arrived after reconciliation but before the worker exited.
                val needsFollowUp = exitedWithSuccess &&
                    !followUpQueued &&
                    (shouldScheduleFollowUp || store.read().hasPendingWork)
                if (needsFollowUp) {
                    followUpQueued = true
                }
                needsFollowUp
            }
            if (enqueueFollowUpNow) {
                scheduleFollowUpSync()
            }
        }
    }

    private fun reconcileAfterSuccessLocked(
        snapshot: PendingSyncHint,
        syncedVersion: Long,
        passes: Int
    ): PostSuccessDecision {
        val current = store.read()
        var updated = current

        if (snapshot.forceSync && current.forceGeneration == snapshot.forceGeneration) {
            updated = updated.copy(forceSync = false)
        }
        if (updated.versionHint != null && syncedVersion >= updated.versionHint) {
            updated = updated.copy(versionHint = null, futureHintAttempts = 0)
        }

        val newHigherHintArrived = updated.versionHint != null &&
            (snapshot.versionHint == null || updated.versionHint > snapshot.versionHint) &&
            updated.versionHint > syncedVersion
        val newForceSyncArrived = updated.forceSync &&
            (!snapshot.forceSync || updated.forceGeneration > snapshot.forceGeneration)

        if (newHigherHintArrived || newForceSyncArrived) {
            if (updated != current) {
                store.write(updated)
            }
            return if (passes < maxCoalescedPasses) {
                PostSuccessDecision.LOOP_AGAIN
            } else {
                PostSuccessDecision.FOLLOW_UP
            }
        }

        if (updated.versionHint != null && syncedVersion < updated.versionHint) {
            val nextAttempts = updated.futureHintAttempts + 1
            if (nextAttempts >= maxFutureHintAttempts) {
                store.write(updated.copy(versionHint = null, futureHintAttempts = 0))
                return PostSuccessDecision.DONE
            } else {
                store.write(updated.copy(futureHintAttempts = nextAttempts))
                return PostSuccessDecision.RETRY
            }
        }

        if (updated != current) {
            store.write(updated)
        }
        return PostSuccessDecision.DONE
    }

    private fun SyncResult.authoritativeVersionOrNull(): Long? = when (this) {
        is SyncResult.InitialSyncComplete -> version
        is SyncResult.IncrementalSyncComplete -> toVersion
        is SyncResult.UpToDate -> version
        else -> null
    }

    private enum class EnqueueAction {
        NONE,
        KEEP,
        FOLLOW_UP
    }

    private enum class PostSuccessDecision {
        DONE,
        LOOP_AGAIN,
        RETRY,
        FOLLOW_UP
    }

    companion object {
        const val DEFAULT_MAX_COALESCED_PASSES = 3
        const val DEFAULT_MAX_FUTURE_HINT_ATTEMPTS = 2
        const val EXIT_GUARD_WINDOW_MS = 2_000L
    }
}
