package com.khaled.mawja

import android.app.LocaleManager
import android.content.Context
import android.os.Build
import android.os.LocaleList
import java.util.Locale

/** لغة التطبيق وحده. الفارغة: لغة الهاتف. */
enum class Language(val tag: String) {
    System(""), Arabic("ar"), English("en");

    companion object {
        private fun prefs(context: Context) = context.getSharedPreferences("lang", Context.MODE_PRIVATE)

        fun current(context: Context): Language {
            val tag = if (Build.VERSION.SDK_INT >= 33) context.getSystemService(LocaleManager::class.java).applicationLocales.takeIf { !it.isEmpty }?.get(0)?.language.orEmpty()
            else prefs(context).getString("tag", "").orEmpty()
            return entries.firstOrNull { it.tag == tag } ?: System
        }

        /** true: تُعاد الشاشة باليد. من أندرويد 13 يعيدها النظام، ويظهر الاختيار في إعداداته أيضًا. */
        fun set(context: Context, language: Language): Boolean {
            if (Build.VERSION.SDK_INT >= 33) {
                context.getSystemService(LocaleManager::class.java).applicationLocales = LocaleList.forLanguageTags(language.tag)
                return false
            }
            prefs(context).edit().putString("tag", language.tag).apply()
            return true
        }

        fun wrap(base: Context): Context {
            if (Build.VERSION.SDK_INT >= 33) return base
            val tag = prefs(base).getString("tag", "").orEmpty().ifEmpty { return base }
            val config = android.content.res.Configuration(base.resources.configuration)
            config.setLocale(Locale.forLanguageTag(tag))
            return base.createConfigurationContext(config)
        }
    }
}
