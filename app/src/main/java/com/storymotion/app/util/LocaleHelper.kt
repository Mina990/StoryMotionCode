package com.storymotion.app.util

import android.content.Context
import android.content.res.Configuration
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.content.edit
import com.storymotion.app.data.local.AppLanguage
import java.util.Locale

object LocaleHelper {
    private const val PREF_SYNC_FILE = "storymotion_locale_sync"
    private const val PREF_SYNC_KEY = "app_language"

    fun readSelectedLanguageSync(context: Context): AppLanguage {
        val prefs = context.applicationContext.getSharedPreferences(PREF_SYNC_FILE, Context.MODE_PRIVATE)
        return AppLanguage.fromTag(prefs.getString(PREF_SYNC_KEY, AppLanguage.SYSTEM.tag))
    }

    fun writeSelectedLanguageSync(context: Context, language: AppLanguage) {
        context.applicationContext
            .getSharedPreferences(PREF_SYNC_FILE, Context.MODE_PRIVATE)
            .edit {
                putString(PREF_SYNC_KEY, language.tag)
            }
    }

    fun applyLocaleToContext(base: Context, language: AppLanguage): Context {
        if (language == AppLanguage.SYSTEM) return base
        val locale = Locale.forLanguageTag(language.tag)
        Locale.setDefault(locale)
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        config.setLayoutDirection(locale)
        return base.createConfigurationContext(config)
    }

    fun resolvedLayoutDirection(language: AppLanguage, systemLocale: Locale = Locale.getDefault()): LayoutDirection {
        val activeLang = when (language) {
            AppLanguage.ARABIC -> "ar"
            AppLanguage.ENGLISH -> "en"
            AppLanguage.SYSTEM -> systemLocale.language
        }
        return if (activeLang.equals("ar", ignoreCase = true)) {
            LayoutDirection.Rtl
        } else {
            LayoutDirection.Ltr
        }
    }
}
