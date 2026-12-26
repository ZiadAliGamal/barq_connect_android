// SPDX-License-Identifier: GPL-3.0-or-later
package org.barqos.connect

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.icu.util.ULocale
import android.os.Build
import android.os.LocaleList
import androidx.annotation.RequiresApi
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import java.util.Locale
import org.xmlpull.v1.XmlPullParser

/**
 * The language of the app: English until somebody picks another, in its settings or when a computer speaks one.
 * Since Android 13 the system keeps the choice and has it in its own settings too; before that the app does.
 */
object Languages {
    /** Whatever the phone speaks. */
    const val PHONE = ""
    private const val FIRST = "en"
    private const val CHOSEN = "chosen"
    private const val KEPT = "kept"
    private const val ANDROID = "http://schemas.android.com/apk/res/android"

    private fun preferences(context: Context) = context.getSharedPreferences("language", Context.MODE_PRIVATE)
    private val isKeptBySystem get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun system(context: Context) = context.getSystemService(LocaleManager::class.java)

    /** Before the first window opens. */
    fun start(context: Context) {
        val preferences = preferences(context)
        val isNew = !preferences.contains(CHOSEN)
        if (isNew) preferences.edit().putString(CHOSEN, FIRST).apply()
        if (isNew || !isKeptBySystem) apply(context, preferences.getString(CHOSEN, FIRST).orEmpty())
    }

    fun set(context: Context, tag: String) {
        preferences(context).edit().putString(CHOSEN, tag).apply()
        apply(context, tag)
    }

    private fun apply(context: Context, tag: String) {
        if (isKeptBySystem) system(context).applicationLocales = LocaleList.forLanguageTags(tag)
        else AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(tag))
    }

    /** What was picked: one of [all], or [PHONE]. */
    fun chosen(context: Context): String {
        val tag = if (isKeptBySystem) system(context).applicationLocales.toLanguageTags().substringBefore(',') else preferences(context).getString(CHOSEN, FIRST).orEmpty()
        return if (tag == PHONE) PHONE else match(all(context), tag) ?: PHONE
    }

    /** What the app speaks now. */
    fun locale(context: Context): Locale =
        chosen(context).takeIf { it != PHONE }?.let(Locale::forLanguageTag) ?: Resources.getSystem().configuration.locales[0]

    /** [context] with the texts of [tag]. */
    fun speaking(context: Context, tag: String = locale(context).toLanguageTag()): Context =
        context.createConfigurationContext(Configuration().apply {
            fontScale = 0f // nothing but the language: size and theme keep following the phone
            setLocales(LocaleList(Locale.forLanguageTag(tag)))
        })

    /** Every language the app has, from the list that the system reads as well. */
    fun all(context: Context): List<String> = buildList {
        context.resources.getXml(R.xml.locales_config).use { xml ->
            while (xml.next() != XmlPullParser.END_DOCUMENT) {
                if (xml.eventType == XmlPullParser.START_TAG && xml.name == "locale") xml.getAttributeValue(ANDROID, "name")?.let(::add)
            }
        }
    }

    /** By its own name: العربية, Deutsch. */
    fun nameOf(tag: String): String = Locale.forLanguageTag(tag).let { its ->
        its.getDisplayName(its).replaceFirstChar { if (it.isLowerCase()) it.titlecase(its) else it.toString() }
    }

    /** The language to offer because a computer speaks it; null when the app does already, does not have it, or was told to stay. */
    fun offer(context: Context, computer: String?): String? {
        val theirs = match(all(context), computer ?: return null) ?: return null
        val isKept = theirs in preferences(context).getStringSet(KEPT, null).orEmpty()
        return theirs.takeUnless { isKept || isSame(it, locale(context).toLanguageTag()) }
    }

    /** Stays as it is, also for the next computer that speaks [theirs]. */
    fun keep(context: Context, theirs: String) =
        preferences(context).edit().putStringSet(KEPT, preferences(context).getStringSet(KEPT, null).orEmpty() + theirs).apply()

    /** The one of [tags] for a person who reads [wanted]: zh-HK for zh-Hant-HK, ar for ar-EG. */
    fun match(tags: List<String>, wanted: String): String? {
        val fitting = tags.filter { isSame(it, wanted) }
        val country = Locale.forLanguageTag(wanted).country
        return fitting.firstOrNull { Locale.forLanguageTag(it).country == country } ?: fitting.firstOrNull()
    }

    /** The same language in the same letters: a region makes no difference, simplified and traditional Chinese do. */
    private fun isSame(one: String, other: String): Boolean {
        fun full(tag: String) = ULocale.addLikelySubtags(ULocale.forLocale(Locale.forLanguageTag(Locale.forLanguageTag(tag).toLanguageTag())))
        val (a, b) = full(one) to full(other)
        return a.language == b.language && a.script == b.script
    }
}
