package dev.garminhealthsync.data.local

import android.content.Context
import android.content.res.Configuration
import java.util.Locale

enum class AppLanguage(val tag: String, val nativeLabel: String?) {
    SYSTEM("", null),
    ENGLISH("en", "English"),
    CHINESE("zh", "简体中文"),
    JAPANESE("ja", "日本語"),
    ;

    companion object {
        fun fromTag(tag: String?): AppLanguage =
            entries.firstOrNull { it.tag.equals(tag?.trim(), ignoreCase = true) } ?: SYSTEM
    }
}

object AppLanguageStore {
    private const val PREFS_NAME = "settings"
    private const val KEY_LANGUAGE = "app_language"

    fun read(context: Context): AppLanguage {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_LANGUAGE, null)
        return AppLanguage.fromTag(raw)
    }

    fun save(context: Context, language: AppLanguage) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LANGUAGE, language.tag)
            .commit()
    }

    fun wrapContext(base: Context): Context {
        val language = read(base)
        if (language == AppLanguage.SYSTEM) return base
        val locale = Locale.forLanguageTag(language.tag)
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        return base.createConfigurationContext(config)
    }
}
