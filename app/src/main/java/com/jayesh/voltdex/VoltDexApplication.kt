package com.jayesh.voltdex

import android.app.Application
import com.jayesh.voltdex.data.local.VoltDexAppContainer

class VoltDexApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // Initialize Firebase only when valid local google-services.json config is present
        // so cold FCM wakeups work without running FirebaseInitProvider in unconfigured builds.
        VoltDexAppContainer.getInstance(this)
            .firebaseSyncManager
            .initializeIfConfigured()
    }
}
