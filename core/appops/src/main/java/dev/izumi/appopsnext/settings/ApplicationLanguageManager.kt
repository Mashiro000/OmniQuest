package dev.izumi.appopsnext.settings

import android.app.LocaleManager
import android.content.Context
import android.os.Build
import android.os.LocaleList

class ApplicationLanguageManager(
    private val context: Context,
) {
    fun currentLanguage(): AppLanguage {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return AppLanguage.SYSTEM
        val localeManager = context.getSystemService(LocaleManager::class.java) ?: return AppLanguage.SYSTEM
        return AppLanguage.fromLanguageTags(
            localeManager.applicationLocales.toLanguageTags(),
        )
    }

    fun setLanguage(language: AppLanguage) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val localeManager = context.getSystemService(LocaleManager::class.java) ?: return
        localeManager.applicationLocales =
            LocaleList.forLanguageTags(language.languageTags)
    }
}
