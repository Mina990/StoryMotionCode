package com.storymotion.app.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.storymotion.app.model.UserPreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

enum class AppLanguage(val tag: String) {
    SYSTEM("system"),
    ENGLISH("en"),
    ARABIC("ar");

    companion object {
        fun fromTag(tag: String?): AppLanguage =
            entries.firstOrNull { it.tag.equals(tag, ignoreCase = true) } ?: SYSTEM
    }
}

private val Context.storyMotionPrefs: DataStore<Preferences> by preferencesDataStore(
    name = "storymotion_client_prefs"
)

class UserPreferencesDataStore(private val context: Context) {
    private object Keys {
        val AUTO_TURN = booleanPreferencesKey("auto_turn")
        val NARRATION_VOLUME = doublePreferencesKey("narration_volume")
        val SFX_ENABLED = booleanPreferencesKey("sfx_enabled")
        val TEXT_SCALE = doublePreferencesKey("text_scale")
        val APP_LANGUAGE = stringPreferencesKey("app_language")
    }

    val preferencesFlow: Flow<UserPreferences> = context.storyMotionPrefs.data.map { prefs ->
        UserPreferences(
            autoTurn = prefs[Keys.AUTO_TURN] ?: true,
            narrationVolume = prefs[Keys.NARRATION_VOLUME] ?: 1.0,
            sfxEnabled = prefs[Keys.SFX_ENABLED] ?: true,
            textScale = prefs[Keys.TEXT_SCALE] ?: 1.0
        )
    }

    val languageFlow: Flow<AppLanguage> = context.storyMotionPrefs.data.map { prefs ->
        AppLanguage.fromTag(prefs[Keys.APP_LANGUAGE])
    }

    suspend fun getLanguageOnce(): AppLanguage = languageFlow.first()

    suspend fun saveLanguage(language: AppLanguage) {
        context.storyMotionPrefs.edit { store ->
            store[Keys.APP_LANGUAGE] = language.tag
        }
    }

    suspend fun savePreferences(prefs: UserPreferences) {
        context.storyMotionPrefs.edit { store ->
            store[Keys.AUTO_TURN] = prefs.autoTurn
            store[Keys.NARRATION_VOLUME] = prefs.narrationVolume.coerceIn(0.0, 1.0)
            store[Keys.SFX_ENABLED] = prefs.sfxEnabled
            store[Keys.TEXT_SCALE] = prefs.textScale.coerceIn(0.8, 2.0)
        }
    }

    suspend fun clear() {
        context.storyMotionPrefs.edit { it.clear() }
    }
}
