package com.storymotion.app.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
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

/**
 * Single source of truth for active Phase 4/5 client settings (app language only).
 * Deferred Phase 6 Reader/Audio preferences were removed from client persistence.
 */
class UserPreferencesDataStore(context: Context) {
    private val dataStore: DataStore<Preferences> = context.applicationContext.storyMotionPrefs

    private object Keys {
        val APP_LANGUAGE = stringPreferencesKey("app_language")
    }

    val languageFlow: Flow<AppLanguage> = dataStore.data.map { prefs ->
        AppLanguage.fromTag(prefs[Keys.APP_LANGUAGE])
    }

    suspend fun getLanguageOnce(): AppLanguage = languageFlow.first()

    suspend fun saveLanguage(language: AppLanguage) {
        dataStore.edit { store ->
            store[Keys.APP_LANGUAGE] = language.tag
        }
    }

    suspend fun clear() {
        dataStore.edit { it.clear() }
    }
}
