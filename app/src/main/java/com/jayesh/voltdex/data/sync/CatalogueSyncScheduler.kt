package com.jayesh.voltdex.data.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequest
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.jayesh.voltdex.utils.FailedImageTracker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Coordinates automatic catalogue sync triggers without polling or duplicate workers:
 * - App launch (periodic work has an initial delay so it does not duplicate the launch check)
 * - Foreground return (throttled to 5 minutes, bypassed when recovering from offline failure)
 * - Connectivity recovery after an offline failure or pending remote hint
 * - Unique periodic WorkManager job (minimum 15-minute interval; best-effort delivery)
 * - Silent FCM version hints and deleted-message callbacks via [CatalogueSyncTrigger]
 */
class CatalogueSyncScheduler(
    context: Context,
    private val syncEngine: CatalogueSyncEngine,
    private val firebaseSyncManager: FirebaseSyncManager? = null,
    hintStore: PendingSyncHintStore = SharedPrefsPendingSyncHintStore(context)
) : CatalogueSyncTrigger {

    private val appContext = context.applicationContext
    private val workManager = WorkManager.getInstance(appContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val registered = AtomicBoolean(false)

    internal val hintCoordinator = SyncHintCoordinator(
        store = hintStore,
        knownLocalVersion = { syncEngine.syncState.value.catalogueVersion },
        enqueueOneTimeSync = { enqueueOneTimeSync(ExistingWorkPolicy.KEEP) },
        scheduleFollowUpSync = { enqueueOneTimeSync(ExistingWorkPolicy.APPEND_OR_REPLACE) }
    )

    @Volatile
    private var lastForegroundTriggerMs = 0L

    private val connectedConstraints: Constraints = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .build()

    fun registerAndStart() {
        if (!registered.compareAndSet(false, true)) return

        schedulePeriodicSync()
        registerLifecycleObserver()
        registerNetworkCallback()
        firebaseSyncManager?.ensureSubscribedAsync()

        scope.launch {
            syncEngine.hydrateStateFromDb()
            lastForegroundTriggerMs = System.currentTimeMillis()
            runTrackedSync(isManualTrigger = false)
        }
    }

    fun schedulePeriodicSync() {
        val request = PeriodicWorkRequestBuilder<CatalogueSyncWorker>(
            PeriodicWorkRequest.MIN_PERIODIC_INTERVAL_MILLIS,
            TimeUnit.MILLISECONDS
        )
            .setInitialDelay(PeriodicWorkRequest.MIN_PERIODIC_INTERVAL_MILLIS, TimeUnit.MILLISECONDS)
            .setConstraints(connectedConstraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30L, TimeUnit.SECONDS)
            .build()

        workManager.enqueueUniquePeriodicWork(
            PERIODIC_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }

    fun enqueueOneTimeSync(policy: ExistingWorkPolicy = ExistingWorkPolicy.KEEP) {
        val request = OneTimeWorkRequestBuilder<CatalogueSyncWorker>()
            .setConstraints(connectedConstraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30L, TimeUnit.SECONDS)
            .build()

        workManager.enqueueUniqueWork(
            ONE_TIME_WORK_NAME,
            policy,
            request
        )
    }

    fun triggerManualCheck() {
        firebaseSyncManager?.ensureSubscribedAsync()
        scope.launch {
            lastForegroundTriggerMs = System.currentTimeMillis()
            runTrackedSync(isManualTrigger = true)
        }
    }

    /**
     * Handles a validated silent FCM catalogue-version hint by persisting it durably and
     * requesting a regular network-constrained WorkManager sync.
     */
    override fun onRemoteVersionHint(versionHint: Long) {
        hintCoordinator.onVersionHint(versionHint)
    }

    /**
     * Handles FCM deleted-message notifications by persisting a force-sync marker and
     * scheduling a regular WorkManager sync to reconcile with the backend.
     */
    override fun onRemoteMessagesDeleted() {
        hintCoordinator.onMessagesDeleted()
    }

    private suspend fun runTrackedSync(isManualTrigger: Boolean) {
        val snapshot = hintCoordinator.captureSnapshot()
        val result = syncEngine.sync(isManualTrigger = isManualTrigger)
        hintCoordinator.onExternalSyncResult(snapshot, result)
    }

    private fun registerLifecycleObserver() {
        try {
            ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) {
                    firebaseSyncManager?.ensureSubscribedAsync()
                    val now = System.currentTimeMillis()
                    if (syncEngine.needsReconnectSync ||
                        hintCoordinator.hasPendingWork() ||
                        now - lastForegroundTriggerMs >= FOREGROUND_THROTTLE_MS
                    ) {
                        lastForegroundTriggerMs = now
                        scope.launch {
                            runTrackedSync(isManualTrigger = false)
                        }
                    }
                }
            })
        } catch (_: Exception) {
            // Safe if ProcessLifecycleOwner is unavailable in isolated test hosts.
        }
    }

    private fun registerNetworkCallback() {
        val connectivityManager = appContext.getSystemService(Context.CONNECTIVITY_SERVICE)
            as? ConnectivityManager ?: return
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            .build()
        try {
            connectivityManager.registerNetworkCallback(request, object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    FailedImageTracker.clear()
                    if (syncEngine.needsReconnectSync || hintCoordinator.hasPendingWork()) {
                        enqueueOneTimeSync()
                    }
                    if (firebaseSyncManager?.status == FirebaseSyncStatus.READY_PENDING_SUBSCRIPTION ||
                        firebaseSyncManager?.status == FirebaseSyncStatus.UNAVAILABLE_PLAY_SERVICES
                    ) {
                        firebaseSyncManager.ensureSubscribedAsync()
                    }
                }
            })
        } catch (_: Exception) {
            // Ignore registration failures on restricted devices.
        }
    }

    companion object {
        const val PERIODIC_WORK_NAME = "voltdex_catalogue_periodic_sync"
        const val ONE_TIME_WORK_NAME = "voltdex_catalogue_onetime_sync"
        const val FOREGROUND_THROTTLE_MS = 5L * 60L * 1000L // 5 minutes
    }
}
