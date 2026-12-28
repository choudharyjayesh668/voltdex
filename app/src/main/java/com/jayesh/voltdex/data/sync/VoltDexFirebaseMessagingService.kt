package com.jayesh.voltdex.data.sync

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.jayesh.voltdex.data.local.VoltDexAppContainer

/**
 * Receives silent, data-only FCM catalogue update hints and forwards validated version hints
 * to the existing WorkManager-backed [CatalogueSyncScheduler].
 *
 * - Never trusts payload data as authoritative product data.
 * - Never performs network downloads directly inside Firebase callbacks.
 * - Never displays notifications, sounds, or vibrations.
 * - Never logs, stores, or transmits FCM registration tokens or raw payloads.
 */
class VoltDexFirebaseMessagingService : FirebaseMessagingService() {

    override fun onMessageReceived(message: RemoteMessage) {
        val parsed = CatalogueUpdateMessageParser.parse(message.data)
        if (parsed is CatalogueUpdateMessageParser.Result.Valid) {
            VoltDexAppContainer.getInstance(applicationContext)
                .catalogueSyncScheduler
                .onRemoteVersionHint(parsed.catalogueVersion)
        }
    }

    override fun onDeletedMessages() {
        VoltDexAppContainer.getInstance(applicationContext)
            .catalogueSyncScheduler
            .onRemoteMessagesDeleted()
    }

    override fun onRegistered(installationId: String) {
        // Intentionally never log, persist, or transmit the Firebase Installation ID.
        VoltDexAppContainer.getInstance(applicationContext)
            .firebaseSyncManager
            .onTokenRefreshedAsync()
    }

    @Deprecated("Retained for legacy FCM registration token rotation compatibility.")
    override fun onNewToken(token: String) {
        // Intentionally never log, persist, or transmit the registration token.
        VoltDexAppContainer.getInstance(applicationContext)
            .firebaseSyncManager
            .onTokenRefreshedAsync()
    }
}
