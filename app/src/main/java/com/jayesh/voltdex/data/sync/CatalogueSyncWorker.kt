package com.jayesh.voltdex.data.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.jayesh.voltdex.data.local.VoltDexAppContainer

/**
 * Best-effort WorkManager worker that runs read-only catalogue synchronization in the background.
 * Retries are strictly bounded for all transient/offline/conflict outcomes so a failing run
 * terminates cleanly without affecting future scheduled periodic runs.
 */
class CatalogueSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val container = VoltDexAppContainer.getInstance(applicationContext)
        val engine = container.catalogueSyncEngine
        val outcome = container.catalogueSyncScheduler.hintCoordinator.runCoalescedSync(
            runAttemptCount = runAttemptCount,
            syncBlock = { engine.sync(isManualTrigger = false) }
        )
        return when (outcome) {
            CoalescedWorkerOutcome.SUCCESS -> Result.success()
            CoalescedWorkerOutcome.RETRY -> Result.retry()
            CoalescedWorkerOutcome.FAILURE -> Result.failure()
        }
    }

    companion object {
        const val MAX_WORKER_RETRIES = 3

        internal fun mapOutcomeToWorkerResult(
            outcome: SyncResult,
            runAttemptCount: Int
        ): Result = when (outcome) {
            is SyncResult.InitialSyncComplete,
            is SyncResult.IncrementalSyncComplete,
            is SyncResult.UpToDate,
            is SyncResult.NotConfigured,
            is SyncResult.NotAuthenticated,
            is SyncResult.AlreadyRunning -> Result.success()
            is SyncResult.Offline,
            is SyncResult.ConflictRetryLater -> if (runAttemptCount < MAX_WORKER_RETRIES) {
                Result.retry()
            } else {
                Result.failure()
            }
            is SyncResult.Failed -> if (outcome.retryable && runAttemptCount < MAX_WORKER_RETRIES) {
                Result.retry()
            } else {
                Result.failure()
            }
        }
    }
}
