package com.wearfile.mcl.i18n

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.LocaleList
import java.util.Locale

object AppLanguage {
    private const val PREFS = "wearfile_prefs"
    private const val KEY = "app_language"

    fun current(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, "system").takeIf { it == "zh" || it == "en" } ?: "system"

    fun set(context: Context, value: String) {
        require(value in setOf("system", "zh", "en"))
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, value).apply()
    }

    fun apply(context: Context): Context {
        val config = Configuration(context.resources.configuration)
        config.setLocales(when (current(context)) {
            "zh" -> LocaleList(Locale.SIMPLIFIED_CHINESE)
            "en" -> LocaleList(Locale.ENGLISH)
            else -> Resources.getSystem().configuration.locales
        })
        config.setLayoutDirection(config.locales[0])
        return context.createConfigurationContext(config)
    }
}
