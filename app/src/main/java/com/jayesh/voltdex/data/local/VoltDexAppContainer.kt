package com.jayesh.voltdex.data.local

import android.content.Context
import com.jayesh.voltdex.BuildConfig
import com.jayesh.voltdex.data.remote.BackendUrlConfig
import com.jayesh.voltdex.data.remote.VoltDexCatalogueApi
import com.jayesh.voltdex.data.remote.VoltDexNetworkFactory
import com.jayesh.voltdex.data.repository.ProductRepository
import com.jayesh.voltdex.data.repository.UserPreferencesRepository
import com.jayesh.voltdex.data.sync.CatalogueSyncEngine
import com.jayesh.voltdex.data.sync.CatalogueSyncScheduler
import okhttp3.OkHttpClient

class VoltDexAppContainer private constructor(context: Context) {
    private val appContext = context.applicationContext

    val database: VoltDexDatabase by lazy {
        VoltDexDatabase.getInstance(appContext)
    }

    val productRepository: ProductRepository by lazy {
        ProductRepository(database)
    }

    val userPreferencesRepository: UserPreferencesRepository by lazy {
        UserPreferencesRepository(appContext.voltdexUserPreferencesDataStore)
    }

    val okHttpClient: OkHttpClient by lazy {
        VoltDexNetworkFactory.createOkHttpClient()
    }

    private val catalogueApi: VoltDexCatalogueApi? by lazy {
        when (
            val validation = BackendUrlConfig.validate(
                rawUrl = BuildConfig.BACKEND_BASE_URL,
                allowLocalHttp = BuildConfig.ALLOW_LOCAL_HTTP
            )
        ) {
            is BackendUrlConfig.ValidationResult.Valid ->
                VoltDexNetworkFactory.createApi(validation.baseUrl, okHttpClient)
            else -> null
        }
    }

    val catalogueSyncEngine: CatalogueSyncEngine by lazy {
        CatalogueSyncEngine(
            database = database,
            apiProvider = { catalogueApi },
            configuredBackendUrl = BuildConfig.BACKEND_BASE_URL,
            allowLocalHttp = BuildConfig.ALLOW_LOCAL_HTTP,
            onCatalogueChanged = { productRepository.notifyCatalogueChanged() }
        )
    }

    val catalogueSyncScheduler: CatalogueSyncScheduler by lazy {
        CatalogueSyncScheduler(appContext, catalogueSyncEngine)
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
