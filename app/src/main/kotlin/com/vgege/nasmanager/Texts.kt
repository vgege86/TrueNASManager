package com.vgege.nasmanager

import android.app.Activity
import android.app.Application
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import android.view.ContextThemeWrapper
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.core.content.edit
import java.util.Locale

/** Those the app is translated to, besides following that of the phone. Also in `xml/languages.xml`. */
val LANGUAGES = listOf("en", "es")

/** A text in the language of the app, for anywhere in it: many are written away from any screen. */
fun tr(@StringRes id: Int, vararg values: Any?): String =
    if (values.isEmpty()) Texts.resources.getString(id) else Texts.resources.getString(id, *values)

/** @param count what decides between singular and plural, which has to be among the values to be shown. */
fun trn(@PluralsRes id: Int, count: Int, vararg values: Any?): String = Texts.resources.getQuantityString(id, count, *values)

/** The language of the app. Android 13 takes care of it, also from its own settings; before that, it is done here. */
object Texts {
    private lateinit var app: Application

    /** Only for a language chosen here. */
    private var own: Resources? = null
    val resources: Resources get() = own ?: app.resources

    /**
     * For dates and numbers. They have to be given it: Android sets the default one back to that of the phone once the app
     * has started.
     */
    val locale: Locale get() = resources.configuration.locales[0]

    private fun preferences(context: Context) = context.getSharedPreferences("language", Context.MODE_PRIVATE)

    private fun saved(context: Context) =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) null else preferences(context).getString("language", null)

    /** Has to be called before any text is needed, and when the phone changes its language, which undoes it. */
    fun start(application: Application) {
        app = application
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return
        val language = saved(application)
        own = language?.let { application.createConfigurationContext(only(it)).resources }
        // For what Android itself writes.
        LocaleList.setDefault(if (language == null) Resources.getSystem().configuration.locales else LocaleList(Locale.forLanguageTag(language)))
    }

    /** To be called before the screen uses its resources. */
    fun apply(screen: ContextThemeWrapper, base: Context) {
        saved(base)?.let { screen.applyOverrideConfiguration(only(it)) }
    }

    private fun only(language: String) = Configuration().apply {
        // What is not set is left as it is, but this one comes set.
        fontScale = 0f
        setLocale(Locale.forLanguageTag(language))
    }

    /** The one chosen, or null for that of the phone. */
    fun chosen(context: Context): String? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.getSystemService(LocaleManager::class.java).applicationLocales.takeIf { !it.isEmpty }?.get(0)?.language
        } else {
            saved(context)
        }

    /** Draws the screen again. */
    fun choose(activity: Activity, language: String?) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            activity.getSystemService(LocaleManager::class.java).applicationLocales =
                if (language == null) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(language)
        } else {
            preferences(activity).edit { putString("language", language) }
            start(activity.application)
            (activity.application as? App)?.languageChanged()
            activity.recreate()
        }
    }
}

/** As it is called in itself. */
fun languageName(language: String): String {
    val locale = Locale.forLanguageTag(language)
    return locale.getDisplayLanguage(locale).replaceFirstChar { it.titlecase(locale) }
}
