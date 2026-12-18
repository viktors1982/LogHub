package com.loghub.suite.util

import android.app.Activity
import android.app.LocaleManager
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import androidx.core.content.edit
import java.util.Locale

enum class AppLanguage(val tag: String) {
    SYSTEM(""),
    ENGLISH("en"),
    LATVIAN("lv");

    companion object {
        fun fromLanguageTag(tag: String?): AppLanguage {
            val normalized = tag?.trim()?.lowercase(Locale.ROOT).orEmpty()
            return when {
                normalized.isEmpty() -> SYSTEM
                normalized == "lv" || normalized.startsWith("lv-") || normalized.startsWith("lv_") -> LATVIAN
                normalized == "en" || normalized.startsWith("en-") || normalized.startsWith("en_") -> ENGLISH
                else -> SYSTEM
            }
        }
    }
}

object AppLocaleManager {

    private const val PREFS_NAME = "loghub_locale_prefs"
    private const val KEY_LANGUAGE_TAG = "language_tag"

    private fun resolveSystemLocale(): Locale {
        val locales = Resources.getSystem().configuration.locales
        return if (!locales.isEmpty) locales[0] else Locale.ENGLISH
    }

    fun getCurrentLanguage(context: Context): AppLanguage {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val localeManager = context.getSystemService(LocaleManager::class.java)
            val locales = localeManager?.applicationLocales
            val primaryTag = if (locales != null && !locales.isEmpty) {
                locales[0]?.toLanguageTag()
            } else {
                null
            }
            return AppLanguage.fromLanguageTag(primaryTag)
        }
        val savedTag = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_LANGUAGE_TAG, "")
        return AppLanguage.fromLanguageTag(savedTag)
    }

    fun setLanguage(context: Context, language: AppLanguage) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val localeManager = context.getSystemService(LocaleManager::class.java) ?: return
            val targetLocales = if (language == AppLanguage.SYSTEM) {
                LocaleList.getEmptyLocaleList()
            } else {
                LocaleList.forLanguageTags(language.tag)
            }
            localeManager.applicationLocales = targetLocales
            return
        }

        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
            putString(KEY_LANGUAGE_TAG, language.tag)
        }

        if (language == AppLanguage.SYSTEM) {
            Locale.setDefault(resolveSystemLocale())
        } else {
            Locale.setDefault(Locale.forLanguageTag(language.tag))
        }

        findActivity(context)?.recreate()
    }

    fun wrapContext(base: Context): Context {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return base
        }
        val savedTag = base.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_LANGUAGE_TAG, "")
        val language = AppLanguage.fromLanguageTag(savedTag)
        if (language == AppLanguage.SYSTEM) {
            val sysLocale = resolveSystemLocale()
            Locale.setDefault(sysLocale)
            val currentLocales = base.resources.configuration.locales
            if (!currentLocales.isEmpty && currentLocales[0] == sysLocale) {
                return base
            }
            val config = Configuration(base.resources.configuration)
            config.setLocale(sysLocale)
            config.setLocales(LocaleList(sysLocale))
            return base.createConfigurationContext(config)
        }
        val locale = Locale.forLanguageTag(language.tag)
        Locale.setDefault(locale)
        val currentLocales = base.resources.configuration.locales
        if (!currentLocales.isEmpty && currentLocales[0].language == locale.language) {
            return base
        }
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        config.setLocales(LocaleList(locale))
        return base.createConfigurationContext(config)
    }

    private fun findActivity(context: Context): Activity? {
        var current: Context? = context
        while (current is ContextWrapper) {
            if (current is Activity) return current
            current = current.baseContext
        }
        return null
    }
}
