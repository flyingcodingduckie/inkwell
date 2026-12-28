package com.example.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.ai.WritingLanguage
import com.example.data.ai.WritingTone
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "inkwell_prefs")

data class UserPreferences(
    val defaultTone: WritingTone = WritingTone.STANDARD,
    val defaultLanguage: WritingLanguage = WritingLanguage.AUTO,
    val autoCheckStudio: Boolean = true,
    val autoCheckKeyboard: Boolean = true,
    val keyboardHaptics: Boolean = true,
    val keyboardShowNumberRow: Boolean = false,
    val keyboardPredictionsEnabled: Boolean = true
)

class PreferencesRepository(private val context: Context) {
    private object Keys {
        val DEFAULT_TONE = stringPreferencesKey("default_tone")
        val DEFAULT_LANGUAGE = stringPreferencesKey("default_language")
        val AUTO_CHECK_STUDIO = booleanPreferencesKey("auto_check_studio")
        val AUTO_CHECK_KEYBOARD = booleanPreferencesKey("auto_check_keyboard")
        val KEYBOARD_HAPTICS = booleanPreferencesKey("keyboard_haptics")
        val KEYBOARD_NUMBER_ROW = booleanPreferencesKey("keyboard_number_row")
        val KEYBOARD_PREDICTIONS = booleanPreferencesKey("keyboard_predictions")
    }

    val preferences: Flow<UserPreferences> = context.dataStore.data.map { prefs ->
        val toneName = prefs[Keys.DEFAULT_TONE] ?: WritingTone.STANDARD.name
        val tone = WritingTone.entries.firstOrNull { it.name == toneName } ?: WritingTone.STANDARD
        val language = WritingLanguage.fromCode(prefs[Keys.DEFAULT_LANGUAGE])
        UserPreferences(
            defaultTone = tone,
            defaultLanguage = language,
            autoCheckStudio = prefs[Keys.AUTO_CHECK_STUDIO] ?: true,
            autoCheckKeyboard = prefs[Keys.AUTO_CHECK_KEYBOARD] ?: true,
            keyboardHaptics = prefs[Keys.KEYBOARD_HAPTICS] ?: true,
            keyboardShowNumberRow = prefs[Keys.KEYBOARD_NUMBER_ROW] ?: false,
            keyboardPredictionsEnabled = prefs[Keys.KEYBOARD_PREDICTIONS] ?: true
        )
    }

    suspend fun setDefaultTone(tone: WritingTone) {
        context.dataStore.edit { it[Keys.DEFAULT_TONE] = tone.name }
    }

    suspend fun setDefaultLanguage(language: WritingLanguage) {
        context.dataStore.edit { it[Keys.DEFAULT_LANGUAGE] = language.code }
    }

    suspend fun setAutoCheckStudio(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_CHECK_STUDIO] = enabled }
    }

    suspend fun setAutoCheckKeyboard(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_CHECK_KEYBOARD] = enabled }
    }

    suspend fun setKeyboardHaptics(enabled: Boolean) {
        context.dataStore.edit { it[Keys.KEYBOARD_HAPTICS] = enabled }
    }

    suspend fun setKeyboardShowNumberRow(enabled: Boolean) {
        context.dataStore.edit { it[Keys.KEYBOARD_NUMBER_ROW] = enabled }
    }

    suspend fun setKeyboardPredictionsEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.KEYBOARD_PREDICTIONS] = enabled }
    }
}
