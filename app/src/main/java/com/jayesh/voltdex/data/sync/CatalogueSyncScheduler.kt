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
 * - Connectivity recovery after an offline failure
 * - Unique periodic WorkManager job (minimum 15-minute interval; best-effort delivery)
 * - Clean [CatalogueSyncTrigger] extension point for future FCM version hints
 */
class CatalogueSyncScheduler(
    context: Context,
    private val syncEngine: CatalogueSyncEngine
) : CatalogueSyncTrigger {

    private val appContext = context.applicationContext
    private val workManager = WorkManager.getInstance(appContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val registered = AtomicBoolean(false)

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

        scope.launch {
            syncEngine.hydrateStateFromDb()
            lastForegroundTriggerMs = System.currentTimeMillis()
            syncEngine.sync(isManualTrigger = false)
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

    fun enqueueOneTimeSync() {
        val request = OneTimeWorkRequestBuilder<CatalogueSyncWorker>()
            .setConstraints(connectedConstraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30L, TimeUnit.SECONDS)
            .build()

        workManager.enqueueUniqueWork(
            ONE_TIME_WORK_NAME,
            ExistingWorkPolicy.KEEP,
            request
        )
    }

    fun triggerManualCheck() {
        scope.launch {
            lastForegroundTriggerMs = System.currentTimeMillis()
            syncEngine.sync(isManualTrigger = true)
        }
    }

    /**
     * Future Firebase Cloud Messaging integration point.
     * A `FirebaseMessagingService` can invoke this when receiving a silent catalogue-version push.
     */
    override fun onRemoteVersionHint(versionHint: Long) {
        val currentVersion = syncEngine.syncState.value.catalogueVersion ?: -1L
        if (versionHint > currentVersion) {
            enqueueOneTimeSync()
        }
    }

    private fun registerLifecycleObserver() {
        try {
            ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) {
                    val now = System.currentTimeMillis()
                    if (syncEngine.needsReconnectSync || now - lastForegroundTriggerMs >= FOREGROUND_THROTTLE_MS) {
                        lastForegroundTriggerMs = now
                        scope.launch {
                            syncEngine.sync(isManualTrigger = false)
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
                    if (syncEngine.needsReconnectSync) {
                        enqueueOneTimeSync()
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
