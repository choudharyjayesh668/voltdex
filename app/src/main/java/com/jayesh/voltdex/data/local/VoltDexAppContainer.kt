package com.jayesh.voltdex.data.local

import android.content.Context
import com.jayesh.voltdex.data.repository.ProductRepository
import com.jayesh.voltdex.data.repository.UserPreferencesRepository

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
