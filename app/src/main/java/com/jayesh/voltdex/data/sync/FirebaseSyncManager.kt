package com.jayesh.voltdex.data.sync

import android.content.Context
import android.util.Log
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailabilityLight
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import com.jayesh.voltdex.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume

enum class FirebaseSyncStatus {
    DISABLED,
    UNAVAILABLE_PLAY_SERVICES,
    INIT_FAILED,
    READY_PENDING_SUBSCRIPTION,
    SUBSCRIBED
}

/**
 * Coordinates optional Firebase Cloud Messaging initialization and topic subscription.
 * Safely no-ops when `google-services.json` is absent, invalid, or Google Play services
 * are unavailable, so the app remains fully functional offline and in CI/public clones.
 * Temporary Play Services unavailability does not permanently disable FCM for the process.
 */
class FirebaseSyncManager(
    context: Context,
    private val isConfigured: Boolean = BuildConfig.FCM_CONFIGURED,
    private val targetTopic: String = BuildConfig.FCM_TOPIC,
    private val stateStore: SubscriptionStateStore = SharedPrefsSubscriptionStateStore(context),
    private val initializer: () -> FirebaseInitOutcome = { defaultInitializeFirebase(context.applicationContext) },
    private val messagingClientFactory: () -> FirebaseMessagingClient = {
        AndroidFirebaseMessagingClient(context.applicationContext)
    }
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val terminalFailureOrDisabled = AtomicBoolean(false)
    private val statusRef = AtomicReference(
        if (isConfigured) FirebaseSyncStatus.READY_PENDING_SUBSCRIPTION else FirebaseSyncStatus.DISABLED
    )

    @Volatile
    private var subscriptionManager: FcmTopicSubscriptionManager? = null

    val status: FirebaseSyncStatus
        get() = statusRef.get()

    val configuredTopic: String
        get() = targetTopic

    /**
     * Safe initialization called from `Application.onCreate()` and before subscription.
     * Permanent failures/missing config short-circuit future calls, while temporary
     * Google Play Services unavailability remains retryable later in the same process.
     */
    fun initializeIfConfigured(): Boolean {
        if (!isConfigured) {
            statusRef.set(FirebaseSyncStatus.DISABLED)
            return false
        }
        if (subscriptionManager != null) {
            return true
        }
        if (terminalFailureOrDisabled.get()) {
            return false
        }
        synchronized(this) {
            if (subscriptionManager != null) {
                return true
            }
            if (terminalFailureOrDisabled.get()) {
                return false
            }

            val outcome = try {
                initializer()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                FirebaseInitOutcome.FAILED
            }

            when (outcome) {
                FirebaseInitOutcome.READY -> {
                    val client = try {
                        messagingClientFactory()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        terminalFailureOrDisabled.set(true)
                        safeLogWarn("Firebase messaging client creation failed; continuing with fallback sync.")
                        statusRef.set(FirebaseSyncStatus.INIT_FAILED)
                        return false
                    }
                    if (!client.isAvailable()) {
                        safeLogWarn("Google Play services temporarily unavailable; FCM init deferred.")
                        statusRef.set(FirebaseSyncStatus.UNAVAILABLE_PLAY_SERVICES)
                        return false
                    }
                    subscriptionManager = FcmTopicSubscriptionManager(
                        targetTopic = targetTopic,
                        messagingClient = client,
                        stateStore = stateStore
                    )
                    statusRef.set(FirebaseSyncStatus.READY_PENDING_SUBSCRIPTION)
                    safeLogInfo("Firebase initialized; Play services available; targetTopic=$targetTopic")
                    return true
                }
                FirebaseInitOutcome.DISABLED -> {
                    terminalFailureOrDisabled.set(true)
                    statusRef.set(FirebaseSyncStatus.DISABLED)
                    safeLogInfo("Firebase disabled (no valid configuration).")
                    return false
                }
                FirebaseInitOutcome.PLAY_SERVICES_UNAVAILABLE -> {
                    safeLogWarn("Google Play services unavailable; FCM deferred for retry.")
                    statusRef.set(FirebaseSyncStatus.UNAVAILABLE_PLAY_SERVICES)
                    return false
                }
                FirebaseInitOutcome.FAILED -> {
                    terminalFailureOrDisabled.set(true)
                    safeLogWarn("Firebase initialization failed; continuing with fallback sync.")
                    statusRef.set(FirebaseSyncStatus.INIT_FAILED)
                    return false
                }
            }
        }
    }

    fun ensureSubscribedAsync() {
        if (!isConfigured || terminalFailureOrDisabled.get()) return
        scope.launch {
            ensureSubscribed()
        }
    }

    fun onTokenRefreshedAsync() {
        if (!isConfigured || terminalFailureOrDisabled.get()) return
        scope.launch {
            if (!initializeIfConfigured()) return@launch
            val result = subscriptionManager?.onTokenRefreshed() ?: return@launch
            updateStatusFromResult(result)
            safeLogInfo("FCM topic refresh status=${result.name} targetTopic=$targetTopic")
        }
    }

    internal suspend fun ensureSubscribed(): FcmSubscriptionResult {
        if (!initializeIfConfigured()) {
            return FcmSubscriptionResult.UNAVAILABLE
        }
        val result = subscriptionManager?.ensureSubscribed() ?: FcmSubscriptionResult.UNAVAILABLE
        updateStatusFromResult(result)
        safeLogInfo("FCM topic subscription status=${result.name} targetTopic=$targetTopic")
        return result
    }

    private fun updateStatusFromResult(result: FcmSubscriptionResult) {
        when (result) {
            FcmSubscriptionResult.SUBSCRIBED,
            FcmSubscriptionResult.ALREADY_SUBSCRIBED -> statusRef.set(FirebaseSyncStatus.SUBSCRIBED)
            FcmSubscriptionResult.FAILED -> statusRef.set(FirebaseSyncStatus.READY_PENDING_SUBSCRIPTION)
            FcmSubscriptionResult.UNAVAILABLE -> {
                if (statusRef.get() != FirebaseSyncStatus.DISABLED &&
                    statusRef.get() != FirebaseSyncStatus.INIT_FAILED
                ) {
                    statusRef.set(FirebaseSyncStatus.UNAVAILABLE_PLAY_SERVICES)
                }
            }
        }
    }

    enum class FirebaseInitOutcome {
        READY,
        DISABLED,
        PLAY_SERVICES_UNAVAILABLE,
        FAILED
    }

    private class AndroidFirebaseMessagingClient(
        private val appContext: Context
    ) : FirebaseMessagingClient {
        override fun isAvailable(): Boolean = try {
            FirebaseApp.getApps(appContext).isNotEmpty() &&
                GoogleApiAvailabilityLight.getInstance()
                    .isGooglePlayServicesAvailable(appContext) == ConnectionResult.SUCCESS
        } catch (_: Exception) {
            false
        }

        override suspend fun subscribeToTopic(topic: String): Boolean = awaitBoolTask {
            FirebaseMessaging.getInstance().subscribeToTopic(topic)
        }

        override suspend fun unsubscribeFromTopic(topic: String): Boolean = awaitBoolTask {
            FirebaseMessaging.getInstance().unsubscribeFromTopic(topic)
        }

        private suspend fun awaitBoolTask(
            taskProvider: () -> com.google.android.gms.tasks.Task<Void>
        ): Boolean = try {
            suspendCancellableCoroutine { continuation ->
                taskProvider().addOnCompleteListener { task ->
                    if (continuation.isActive) {
                        continuation.resume(task.isSuccessful)
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    companion object {
        private const val TAG = "VoltDexFcm"

        private fun defaultInitializeFirebase(appContext: Context): FirebaseInitOutcome {
            return try {
                val options = FirebaseOptions.fromResource(appContext)
                    ?: return FirebaseInitOutcome.DISABLED
                if (FirebaseApp.getApps(appContext).isEmpty()) {
                    val app = FirebaseApp.initializeApp(appContext, options)
                        ?: return FirebaseInitOutcome.FAILED
                    if (app.name.isEmpty()) return FirebaseInitOutcome.FAILED
                }
                val playServicesStatus = GoogleApiAvailabilityLight.getInstance()
                    .isGooglePlayServicesAvailable(appContext)
                if (playServicesStatus != ConnectionResult.SUCCESS) {
                    return FirebaseInitOutcome.PLAY_SERVICES_UNAVAILABLE
                }
                FirebaseInitOutcome.READY
            } catch (_: Exception) {
                FirebaseInitOutcome.FAILED
            }
        }

        private fun safeLogInfo(message: String) {
            try {
                Log.i(TAG, message)
            } catch (_: RuntimeException) {
                // Ignored in JVM unit tests
            }
        }

        private fun safeLogWarn(message: String) {
            try {
                Log.w(TAG, message)
            } catch (_: RuntimeException) {
                // Ignored in JVM unit tests
            }
        }
    }
}
