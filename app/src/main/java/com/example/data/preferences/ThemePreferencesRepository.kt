package com.example.data.preferences

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "truebit_preferences")

data class UserPreferencesState(
    val isObsidianDarkTheme: Boolean = true,
    val isDeepSpectralScan: Boolean = true,
    val autoCrashLoggingEnabled: Boolean = true,
    val savedFolderUris: Set<String> = emptySet(),
    val dspAnalyzerVersion: Int = 1
)

class ThemePreferencesRepository(private val context: Context) {

    companion object {
        const val CURRENT_DSP_ANALYZER_VERSION = 3
    }

    private object Keys {
        val OBSIDIAN_DARK_THEME = booleanPreferencesKey("obsidian_dark_theme")
        val DEEP_SPECTRAL_SCAN = booleanPreferencesKey("deep_spectral_scan")
        val AUTO_CRASH_LOGGING = booleanPreferencesKey("auto_crash_logging")
        val SAVED_FOLDER_URIS = stringSetPreferencesKey("saved_folder_uris")
        val DSP_ANALYZER_VERSION = intPreferencesKey("dsp_analyzer_version")
    }

    val userPreferencesFlow: Flow<UserPreferencesState> = context.dataStore.data.map { prefs ->
        UserPreferencesState(
            isObsidianDarkTheme = prefs[Keys.OBSIDIAN_DARK_THEME] ?: true,
            isDeepSpectralScan = prefs[Keys.DEEP_SPECTRAL_SCAN] ?: true,
            autoCrashLoggingEnabled = prefs[Keys.AUTO_CRASH_LOGGING] ?: true,
            savedFolderUris = prefs[Keys.SAVED_FOLDER_URIS] ?: emptySet(),
            dspAnalyzerVersion = prefs[Keys.DSP_ANALYZER_VERSION] ?: 1
        )
    }

    suspend fun setObsidianDarkTheme(isDark: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[Keys.OBSIDIAN_DARK_THEME] = isDark
        }
    }

    suspend fun setDeepSpectralScan(isDeep: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[Keys.DEEP_SPECTRAL_SCAN] = isDeep
        }
    }

    suspend fun setAutoCrashLoggingEnabled(enabled: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[Keys.AUTO_CRASH_LOGGING] = enabled
        }
    }

    suspend fun setDspAnalyzerVersion(version: Int) {
        context.dataStore.edit { prefs ->
            prefs[Keys.DSP_ANALYZER_VERSION] = version
        }
    }

    suspend fun addSavedFolderUri(uriString: String) {
        context.dataStore.edit { prefs ->
            val current = prefs[Keys.SAVED_FOLDER_URIS] ?: emptySet()
            prefs[Keys.SAVED_FOLDER_URIS] = current + uriString
        }
    }
}
