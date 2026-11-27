package io.nekohasekai.sagernet.utils

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import io.nekohasekai.sagernet.database.DataStore
import java.util.Locale

object AppLocale {

    private val russian = Locale.forLanguageTag("ru")

    fun russianContext(context: Context): Context =
        context.createConfigurationContext(Configuration().apply { setLocale(russian) })

    fun useRussian(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val manager = context.getSystemService(LocaleManager::class.java)
            val desired = LocaleList(russian)
            if (manager != null && manager.applicationLocales != desired) manager.applicationLocales = desired
        } else {
            AppCompatDelegate.setApplicationLocales(LocaleListCompat.create(russian))
        }
    }

    // Empty tag means "follow system".
    fun localeList(tag: String?): LocaleListCompat {
        return if (tag.isNullOrEmpty()) {
            LocaleListCompat.getEmptyLocaleList()
        } else {
            LocaleListCompat.forLanguageTags(tag)
        }
    }

    // Applies the in-app language. AppCompat handles persistence (API 33+ via the
    // framework, below via SharedPreferences) and recreates active activities.
    fun apply(tag: String? = DataStore.appLanguage) {
        AppCompatDelegate.setApplicationLocales(localeList(tag))
    }

}
