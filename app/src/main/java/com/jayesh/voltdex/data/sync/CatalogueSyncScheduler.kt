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
import com.jayesh.voltdex.data.supabase.CompanyLogoSyncManager
import com.jayesh.voltdex.utils.FailedImageTracker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Coordinates automatic catalogue sync triggers when an authenticated session is active
 * (including sessions restored from Android Keystore backed storage).
 * Never wakes the app into an authenticated session while signed out.
 */
class CatalogueSyncScheduler(
    context: Context,
    private val syncEngine: CatalogueSyncEngine,
    private val firebaseSyncManager: FirebaseSyncManager? = null,
    private val isAuthenticatedProvider: () -> Boolean = { false },
    hintStore: PendingSyncHintStore = SharedPrefsPendingSyncHintStore(context),
    private val onBeforeSync: (suspend () -> Boolean)? = null,
    private val logoSyncManager: CompanyLogoSyncManager? = null
) : CatalogueSyncTrigger {

    private val appContext = context.applicationContext
    private val workManager = WorkManager.getInstance(appContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val registered = AtomicBoolean(false)

    @Volatile
    private var activeSyncJob: Job? = null

    internal val hintCoordinator = SyncHintCoordinator(
        store = hintStore,
        knownLocalVersion = { syncEngine.syncState.value.catalogueVersion },
        enqueueOneTimeSync = {
            if (isAuthenticatedProvider()) enqueueOneTimeSync(ExistingWorkPolicy.KEEP)
        },
        scheduleFollowUpSync = {
            if (isAuthenticatedProvider()) enqueueOneTimeSync(ExistingWorkPolicy.APPEND_OR_REPLACE)
        }
    )

    @Volatile
    private var lastForegroundTriggerMs = 0L

    private val connectedConstraints: Constraints = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .build()

    fun registerAndStart() {
        if (!registered.compareAndSet(false, true)) return
        registerLifecycleObserver()
        registerNetworkCallback()
        firebaseSyncManager?.ensureSubscribedAsync()
        if (isAuthenticatedProvider()) {
            schedulePeriodicSync()
            activeSyncJob?.cancel()
            activeSyncJob = scope.launch {
                syncEngine.hydrateStateFromDb()
                lastForegroundTriggerMs = System.currentTimeMillis()
                runTrackedSync(isManualTrigger = false)
            }
        }
    }

    /**
     * Called strictly after a user signs in with a valid in-memory Supabase session.
     */
    fun onAuthenticatedSessionStarted() {
        schedulePeriodicSync()
        activeSyncJob?.cancel()
        activeSyncJob = scope.launch {
            syncEngine.hydrateStateFromDb()
            lastForegroundTriggerMs = System.currentTimeMillis()
            runTrackedSync(isManualTrigger = false)
        }
    }

    /**
     * Called immediately on sign-out to cancel all account-specific background work.
     */
    fun cancelForSignOut() {
        activeSyncJob?.cancel()
        activeSyncJob = null
        workManager.cancelUniqueWork(PERIODIC_WORK_NAME)
        workManager.cancelUniqueWork(ONE_TIME_WORK_NAME)
        lastForegroundTriggerMs = 0L
    }

    fun schedulePeriodicSync() {
        if (!isAuthenticatedProvider()) return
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
        if (!isAuthenticatedProvider()) return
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
        if (!isAuthenticatedProvider()) return
        firebaseSyncManager?.ensureSubscribedAsync()
        activeSyncJob?.cancel()
        activeSyncJob = scope.launch {
            lastForegroundTriggerMs = System.currentTimeMillis()
            runTrackedSync(isManualTrigger = true)
        }
    }

    override fun onRemoteVersionHint(versionHint: Long) {
        hintCoordinator.onVersionHint(versionHint)
    }

    override fun onRemoteMessagesDeleted() {
        hintCoordinator.onMessagesDeleted()
    }

    private suspend fun runTrackedSync(isManualTrigger: Boolean) {
        if (!isAuthenticatedProvider()) return
        if (onBeforeSync != null && !onBeforeSync.invoke()) return
        if (!isAuthenticatedProvider()) return
        val snapshot = hintCoordinator.captureSnapshot()
        val result = syncEngine.sync(isManualTrigger = isManualTrigger)
        hintCoordinator.onExternalSyncResult(snapshot, result)
    }

    private fun registerLifecycleObserver() {
        try {
            ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) {
                    if (!isAuthenticatedProvider()) return
                    firebaseSyncManager?.ensureSubscribedAsync()
                    val now = System.currentTimeMillis()
                    if (syncEngine.needsReconnectSync ||
                        logoSyncManager?.needsReconnectSync == true ||
                        hintCoordinator.hasPendingWork() ||
                        now - lastForegroundTriggerMs >= FOREGROUND_THROTTLE_MS
                    ) {
                        lastForegroundTriggerMs = now
                        activeSyncJob?.cancel()
                        activeSyncJob = scope.launch {
                            runTrackedSync(isManualTrigger = false)
                        }
                    } else if (logoSyncManager?.shouldRunLightweightForegroundCheck() == true) {
                        scope.launch {
                            if (onBeforeSync != null && !onBeforeSync.invoke()) return@launch
                            if (isAuthenticatedProvider()) {
                                logoSyncManager.syncLogos()
                            }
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
                    if (!isAuthenticatedProvider()) return
                    FailedImageTracker.clear()
                    val needsSync = syncEngine.needsReconnectSync ||
                        logoSyncManager?.needsReconnectSync == true ||
                        hintCoordinator.hasPendingWork()
                    if (onBeforeSync != null) {
                        scope.launch {
                            if (onBeforeSync.invoke() &&
                                (syncEngine.needsReconnectSync ||
                                    logoSyncManager?.needsReconnectSync == true ||
                                    hintCoordinator.hasPendingWork())
                            ) {
                                enqueueOneTimeSync()
                            }
                        }
                    } else if (needsSync) {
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
