package com.jayesh.voltdex.data.local

import android.content.Context
import com.jayesh.voltdex.BuildConfig
import com.jayesh.voltdex.data.admin.AdminRepository
import com.jayesh.voltdex.data.repository.ProductRepository
import com.jayesh.voltdex.data.repository.UserPreferencesRepository
import com.jayesh.voltdex.data.supabase.AndroidKeystoreSessionStore
import com.jayesh.voltdex.data.supabase.CompanyLogoSyncManager
import com.jayesh.voltdex.data.supabase.SupabaseAuthClient
import com.jayesh.voltdex.data.supabase.SupabaseCatalogueDataSource
import com.jayesh.voltdex.data.supabase.SupabaseHttpFactory
import com.jayesh.voltdex.data.supabase.SupabaseRpcClient
import com.jayesh.voltdex.data.supabase.SupabaseSessionManager
import com.jayesh.voltdex.data.supabase.SupabaseSessionStore
import com.jayesh.voltdex.data.sync.CatalogueSyncEngine
import com.jayesh.voltdex.data.sync.CatalogueSyncScheduler
import com.jayesh.voltdex.data.sync.FirebaseSyncManager
import com.jayesh.voltdex.utils.FailedImageTracker
import okhttp3.OkHttpClient

class VoltDexAppContainer private constructor(context: Context) {
    private val appContext = context.applicationContext

    val database: VoltDexDatabase by lazy {
        VoltDexDatabase.getInstance(appContext)
    }

    val okHttpClient: OkHttpClient by lazy {
        SupabaseHttpFactory.createOkHttpClient()
    }

    val supabaseAuthClient: SupabaseAuthClient by lazy {
        SupabaseAuthClient(
            httpClient = okHttpClient,
            gson = SupabaseHttpFactory.createGson()
        )
    }

    val sessionStore: SupabaseSessionStore by lazy {
        AndroidKeystoreSessionStore(appContext)
    }

    val sessionManager: SupabaseSessionManager by lazy {
        SupabaseSessionManager(
            rawUrl = BuildConfig.SUPABASE_URL,
            rawPublishableKey = BuildConfig.SUPABASE_PUBLISHABLE_KEY,
            allowLocalHttp = BuildConfig.ALLOW_LOCAL_HTTP,
            authClient = supabaseAuthClient,
            onSignedIn = {
                VoltDexImageLoader.attachSessionManager(sessionManager)
                catalogueSyncScheduler.onAuthenticatedSessionStarted()
            },
            onSignedOut = {
                catalogueSyncScheduler.cancelForSignOut()
                FailedImageTracker.clear()
                VoltDexImageLoader.clearCaches(appContext)
            },
            sessionStore = sessionStore
        ).also {
            VoltDexImageLoader.attachSessionManager(it)
        }
    }

    val supabaseRpcClient: SupabaseRpcClient by lazy {
        SupabaseRpcClient(
            sessionManager = sessionManager,
            httpClient = okHttpClient,
            gson = SupabaseHttpFactory.createGson()
        )
    }

    val supabaseCatalogueDataSource: SupabaseCatalogueDataSource by lazy {
        SupabaseCatalogueDataSource(supabaseRpcClient)
    }

    val adminRepository: AdminRepository by lazy {
        AdminRepository(
            appContext = appContext,
            rpcClient = supabaseRpcClient,
            sessionManager = sessionManager,
            onCatalogueMutated = {
                productRepository.notifyCatalogueChanged()
                catalogueSyncScheduler.triggerManualCheck()
            }
        )
    }

    val productRepository: ProductRepository by lazy {
        // Never auto-seed synthetic demo data over real records or in Supabase-backed builds.
        ProductRepository(
            database = database,
            allowDemoSeeding = false
        )
    }

    val companyLogoStore: CompanyLogoStore by lazy {
        CompanyLogoStore(appContext)
    }

    val companyLogoSyncManager: CompanyLogoSyncManager by lazy {
        CompanyLogoSyncManager(
            rpcClient = supabaseRpcClient,
            logoStore = companyLogoStore,
            isAuthenticatedProvider = { sessionManager.isSignedIn },
            isOwnerProvider = { sessionManager.isOwner },
            verifyOwnerLive = { sessionManager.verifyOwnerLive() }
        )
    }

    val accountPreferencesManager: AccountPreferencesManager by lazy {
        AccountPreferencesManager(appContext)
    }

    /**
     * Device-level theme preference repository (non-sensitive).
     */
    val deviceThemeRepository: UserPreferencesRepository
        get() = accountPreferencesManager.deviceThemeRepository

    /**
     * Returns account-isolated preferences (favourites & recent searches) for the
     * currently signed-in user UUID. Never shares data between accounts.
     */
    val userPreferencesRepository: UserPreferencesRepository
        get() {
            val uid = sessionManager.currentUserId
            return if (uid != null) {
                accountPreferencesManager.repositoryForAccount(uid)
            } else {
                // Signed-out fallback never reads or exposes any account's stored bookmarks.
                accountPreferencesManager.repositoryForAccount("signed_out_ephemeral")
            }
        }

    val catalogueSyncEngine: CatalogueSyncEngine by lazy {
        CatalogueSyncEngine(
            database = database,
            apiProvider = { null },
            configuredBackendUrl = BuildConfig.SUPABASE_URL,
            allowLocalHttp = BuildConfig.ALLOW_LOCAL_HTTP,
            onCatalogueChanged = { productRepository.notifyCatalogueChanged() },
            supabaseDataSourceProvider = {
                if (sessionManager.validConfig != null) supabaseCatalogueDataSource else null
            },
            isAuthenticatedProvider = { sessionManager.isSignedIn },
            onLogoSync = { companyLogoSyncManager.syncLogos() }
        )
    }

    val firebaseSyncManager: FirebaseSyncManager by lazy {
        FirebaseSyncManager(appContext)
    }

    val catalogueSyncScheduler: CatalogueSyncScheduler by lazy {
        CatalogueSyncScheduler(
            context = appContext,
            syncEngine = catalogueSyncEngine,
            firebaseSyncManager = firebaseSyncManager,
            isAuthenticatedProvider = { sessionManager.isSignedIn },
            onBeforeSync = { sessionManager.restoreSessionIfNeeded() },
            logoSyncManager = companyLogoSyncManager
        )
    }

    companion object {
        @Volatile
        private var INSTANCE: VoltDexAppContainer? = null

        fun getInstance(context: Context): VoltDexAppContainer {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: VoltDexAppContainer(context.applicationContext).also {
                    INSTANCE = it
                }
            }
        }
    }
}
