package com.jayesh.voltdex.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStore

val Context.voltdexUserPreferencesDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "voltdex_user_preferences"
)
