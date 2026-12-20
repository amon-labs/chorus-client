package love.amon.chorus.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Non-sensitive device-level UI/runtime preferences backed by Jetpack DataStore.
 * Credentials and account-private domain data must never be stored here.
 */
class DevicePreferences(private val dataStore: DataStore<Preferences>) {
    val selectedSection: Flow<String> =
        dataStore.data.map { prefs -> prefs[KEY_SELECTED_SECTION] ?: DEFAULT_SECTION }

    val useDynamicColor: Flow<Boolean> =
        dataStore.data.map { prefs -> prefs[KEY_USE_DYNAMIC_COLOR] ?: DEFAULT_USE_DYNAMIC_COLOR }

    suspend fun setSelectedSection(section: String) {
        dataStore.edit { prefs ->
            prefs[KEY_SELECTED_SECTION] = section
        }
    }

    suspend fun setUseDynamicColor(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_USE_DYNAMIC_COLOR] = enabled
        }
    }

    companion object {
        const val DEFAULT_SECTION = "home"
        const val DEFAULT_USE_DYNAMIC_COLOR = false
        private val KEY_SELECTED_SECTION = stringPreferencesKey("selected_section")
        private val KEY_USE_DYNAMIC_COLOR = booleanPreferencesKey("use_dynamic_color")

        fun create(file: File, scope: CoroutineScope): DevicePreferences {
            val parent = file.parentFile
            if (parent != null && !parent.exists()) {
                parent.mkdirs()
            }
            val store = PreferenceDataStoreFactory.create(
                scope = scope,
                produceFile = { file }
            )
            return DevicePreferences(store)
        }
    }
}
