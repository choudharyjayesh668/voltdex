package com.jayesh.voltdex.data.sync

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

object FcmTopics {
    const val PRODUCTION = "voltdex-catalogue-v1"
    const val DEVELOPMENT = "voltdex-catalogue-dev-v1"

    fun resolve(isDebugBuild: Boolean): String =
        if (isDebugBuild) DEVELOPMENT else PRODUCTION
}

interface FirebaseMessagingClient {
    fun isAvailable(): Boolean
    suspend fun subscribeToTopic(topic: String): Boolean
    suspend fun unsubscribeFromTopic(topic: String): Boolean
}

data class SubscriptionState(
    val subscribedTopic: String? = null,
    val tokenGeneration: Long = 0L,
    val subscribedTokenGeneration: Long = -1L,
    val pendingUnsubscribeTopic: String? = null
)

interface SubscriptionStateStore {
    fun read(): SubscriptionState
    fun write(state: SubscriptionState)
}

class SharedPrefsSubscriptionStateStore(context: Context) : SubscriptionStateStore {
    private val prefs: SharedPreferences = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun read(): SubscriptionState = SubscriptionState(
        subscribedTopic = prefs.getString(KEY_SUBSCRIBED_TOPIC, null),
        tokenGeneration = prefs.getLong(KEY_TOKEN_GENERATION, 0L),
        subscribedTokenGeneration = prefs.getLong(KEY_SUBSCRIBED_TOKEN_GENERATION, -1L),
        pendingUnsubscribeTopic = prefs.getString(KEY_PENDING_UNSUBSCRIBE_TOPIC, null)
    )

    @SuppressLint("ApplySharedPref")
    override fun write(state: SubscriptionState) {
        // commit = true ensures pending topic cleanup and subscription state survive process exit.
        prefs.edit(commit = true) {
            putString(KEY_SUBSCRIBED_TOPIC, state.subscribedTopic)
            putLong(KEY_TOKEN_GENERATION, state.tokenGeneration)
            putLong(KEY_SUBSCRIBED_TOKEN_GENERATION, state.subscribedTokenGeneration)
            putString(KEY_PENDING_UNSUBSCRIBE_TOPIC, state.pendingUnsubscribeTopic)
        }
    }

    companion object {
        private const val PREFS_NAME = "voltdex_fcm_subscription"
        private const val KEY_SUBSCRIBED_TOPIC = "subscribed_topic"
        private const val KEY_TOKEN_GENERATION = "token_generation"
        private const val KEY_SUBSCRIBED_TOKEN_GENERATION = "subscribed_token_generation"
        private const val KEY_PENDING_UNSUBSCRIBE_TOPIC = "pending_unsubscribe_topic"
    }
}

enum class FcmSubscriptionResult {
    SUBSCRIBED,
    ALREADY_SUBSCRIBED,
    UNAVAILABLE,
    FAILED
}

/**
 * Manages anonymous, idempotent FCM topic subscription without logging, storing,
 * or transmitting registration tokens or installation identifiers.
 */
class FcmTopicSubscriptionManager(
    private val targetTopic: String,
    private val messagingClient: FirebaseMessagingClient,
    private val stateStore: SubscriptionStateStore,
    private val maxAttempts: Int = DEFAULT_MAX_ATTEMPTS,
    private val retryDelayMs: (attempt: Int) -> Long = { attempt -> 1_000L * (1L shl attempt) }
) {
    private val mutex = Mutex()

    suspend fun ensureSubscribed(): FcmSubscriptionResult = mutex.withLock {
        if (!messagingClient.isAvailable()) {
            return FcmSubscriptionResult.UNAVAILABLE
        }

        var current = stateStore.read()

        // If cleanup for the target topic was previously interrupted, server-side membership
        // is uncertain; invalidate local state so we re-subscribe and confirm membership.
        if (current.pendingUnsubscribeTopic == targetTopic) {
            current = current.copy(
                pendingUnsubscribeTopic = null,
                subscribedTopic = current.subscribedTopic?.takeUnless { it == targetTopic },
                subscribedTokenGeneration = if (current.subscribedTopic == targetTopic) -1L else current.subscribedTokenGeneration
            )
            stateStore.write(current)
        }

        // Preserve and retry any pending cross-environment unsubscribe before subscribing
        // to the target topic so a device is never left subscribed to both dev and prod.
        val staleTopic = current.pendingUnsubscribeTopic
            ?.takeIf { it != targetTopic }
            ?: current.subscribedTopic?.takeIf { it != targetTopic }

        if (staleTopic != null) {
            if (current.pendingUnsubscribeTopic != staleTopic) {
                current = current.copy(pendingUnsubscribeTopic = staleTopic)
                stateStore.write(current)
            }
            val unsubscribed = executeWithRetry { messagingClient.unsubscribeFromTopic(staleTopic) }
            if (!unsubscribed) {
                return FcmSubscriptionResult.FAILED
            }
            current = current.copy(
                subscribedTopic = current.subscribedTopic?.takeUnless { it == staleTopic },
                subscribedTokenGeneration = if (current.subscribedTopic == staleTopic) -1L else current.subscribedTokenGeneration,
                pendingUnsubscribeTopic = null
            )
            stateStore.write(current)
        }

        if (current.subscribedTopic == targetTopic &&
            current.subscribedTokenGeneration == current.tokenGeneration
        ) {
            return FcmSubscriptionResult.ALREADY_SUBSCRIBED
        }

        val subscribed = executeWithRetry { messagingClient.subscribeToTopic(targetTopic) }
        if (!subscribed) {
            return FcmSubscriptionResult.FAILED
        }

        stateStore.write(
            current.copy(
                subscribedTopic = targetTopic,
                subscribedTokenGeneration = current.tokenGeneration,
                pendingUnsubscribeTopic = null
            )
        )
        return FcmSubscriptionResult.SUBSCRIBED
    }

    /**
     * Marks the previous topic subscription stale after registration/token refresh without
     * retaining or exposing the identifier itself, then re-subscribes.
     */
    suspend fun onTokenRefreshed(): FcmSubscriptionResult {
        mutex.withLock {
            val current = stateStore.read()
            stateStore.write(
                current.copy(tokenGeneration = current.tokenGeneration + 1L)
            )
        }
        return ensureSubscribed()
    }

    private suspend fun executeWithRetry(operation: suspend () -> Boolean): Boolean {
        val attempts = maxAttempts.coerceAtLeast(1)
        repeat(attempts) { attempt ->
            val ok = try {
                operation()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            if (ok) return true
            if (attempt < attempts - 1) {
                val waitMs = retryDelayMs(attempt).coerceAtLeast(0L)
                if (waitMs > 0L) delay(waitMs)
            }
        }
        return false
    }

    companion object {
        const val DEFAULT_MAX_ATTEMPTS = 3
    }
}
