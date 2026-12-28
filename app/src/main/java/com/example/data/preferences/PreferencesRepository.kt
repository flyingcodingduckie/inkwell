package com.example.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.ai.WritingTone
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "inkwell_prefs")

data class UserPreferences(
    val defaultTone: WritingTone = WritingTone.STANDARD,
    val keyboardHaptics: Boolean = true
)

class PreferencesRepository(private val context: Context) {
    private object Keys {
        val DEFAULT_TONE = stringPreferencesKey("default_tone")
        val KEYBOARD_HAPTICS = booleanPreferencesKey("keyboard_haptics")
    }

    val preferences: Flow<UserPreferences> = context.dataStore.data.map { prefs ->
        val toneName = prefs[Keys.DEFAULT_TONE] ?: WritingTone.STANDARD.name
        val tone = WritingTone.entries.firstOrNull { it.name == toneName } ?: WritingTone.STANDARD
        val haptics = prefs[Keys.KEYBOARD_HAPTICS] ?: true
        UserPreferences(defaultTone = tone, keyboardHaptics = haptics)
    }

    suspend fun setDefaultTone(tone: WritingTone) {
        context.dataStore.edit { prefs ->
            prefs[Keys.DEFAULT_TONE] = tone.name
        }
    }

    suspend fun setKeyboardHaptics(enabled: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[Keys.KEYBOARD_HAPTICS] = enabled
        }
    }
}
