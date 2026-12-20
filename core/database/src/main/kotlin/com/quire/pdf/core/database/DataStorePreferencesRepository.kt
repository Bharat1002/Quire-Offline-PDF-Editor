package com.quire.pdf.core.database

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import com.quire.pdf.core.model.ReadingMode
import com.quire.pdf.core.model.ThemeMode
import com.quire.pdf.core.model.UserPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.File
import java.io.IOException

/**
 * Preferences DataStore repository storing non-sensitive UI/reading preferences only.
 * Never stores PDF passwords or document secrets.
 */
class DataStorePreferencesRepository(
    private val dataStore: DataStore<Preferences>,
) : PreferencesRepository {

    override val preferences: Flow<UserPreferences> = dataStore.data
        .catch { cause ->
            if (cause is IOException) {
                emit(emptyPreferences())
            } else {
                throw cause
            }
        }
        .map { prefs -> prefs.toUserPreferences() }

    override suspend fun updateThemeMode(mode: ThemeMode) {
        dataStore.edit { prefs ->
            prefs[Keys.THEME_MODE] = mode.name
        }
    }

    override suspend fun updateDynamicColor(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[Keys.USE_DYNAMIC_COLOR] = enabled
        }
    }

    override suspend fun updateDefaultReadingMode(mode: ReadingMode) {
        dataStore.edit { prefs ->
            prefs[Keys.DEFAULT_READING_MODE] = mode.name
        }
    }

    override suspend fun updateKeepScreenOn(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[Keys.KEEP_SCREEN_ON_WHILE_READING] = enabled
        }
    }

    override suspend fun updateHideFromRecents(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[Keys.HIDE_FROM_RECENTS_SCREENSHOT] = enabled
        }
    }

    override suspend fun updateAppLockEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[Keys.APP_LOCK_ENABLED] = enabled
        }
    }

    private fun Preferences.toUserPreferences(): UserPreferences {
        val defaults = UserPreferences()
        val themeMode = this[Keys.THEME_MODE]
            ?.let { raw -> runCatching { ThemeMode.valueOf(raw) }.getOrNull() }
            ?: defaults.themeMode
        val readingMode = this[Keys.DEFAULT_READING_MODE]
            ?.let { raw -> runCatching { ReadingMode.valueOf(raw) }.getOrNull() }
            ?: defaults.defaultReadingMode

        return UserPreferences(
            themeMode = themeMode,
            useDynamicColor = this[Keys.USE_DYNAMIC_COLOR] ?: defaults.useDynamicColor,
            defaultReadingMode = readingMode,
            keepScreenOnWhileReading = this[Keys.KEEP_SCREEN_ON_WHILE_READING]
                ?: defaults.keepScreenOnWhileReading,
            hideFromRecentsScreenshot = this[Keys.HIDE_FROM_RECENTS_SCREENSHOT]
                ?: defaults.hideFromRecentsScreenshot,
            appLockEnabled = this[Keys.APP_LOCK_ENABLED] ?: defaults.appLockEnabled,
        )
    }

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val USE_DYNAMIC_COLOR = booleanPreferencesKey("use_dynamic_color")
        val DEFAULT_READING_MODE = stringPreferencesKey("default_reading_mode")
        val KEEP_SCREEN_ON_WHILE_READING = booleanPreferencesKey("keep_screen_on_while_reading")
        val HIDE_FROM_RECENTS_SCREENSHOT = booleanPreferencesKey("hide_from_recents_screenshot")
        val APP_LOCK_ENABLED = booleanPreferencesKey("app_lock_enabled")
    }

    companion object {
        const val DATASTORE_NAME: String = "quire_user_preferences"

        fun createDataStore(
            context: Context,
            scope: CoroutineScope,
        ): DataStore<Preferences> = createDataStore(
            produceFile = { context.applicationContext.preferencesDataStoreFile(DATASTORE_NAME) },
            scope = scope,
        )

        internal fun createDataStore(
            produceFile: () -> File,
            scope: CoroutineScope,
        ): DataStore<Preferences> = PreferenceDataStoreFactory.create(
            corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
            scope = scope,
            produceFile = produceFile,
        )
    }
}
