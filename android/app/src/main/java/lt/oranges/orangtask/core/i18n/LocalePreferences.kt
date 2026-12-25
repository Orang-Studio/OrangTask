package lt.oranges.orangtask.core.i18n

import android.content.Context
import android.content.res.Configuration
import android.os.LocaleList
import java.util.Locale
import lt.oranges.orangtask.BuildConfig
import lt.oranges.orangtask.R

object LocalePreferences {
    private const val FILE = "orangtask_preferences"
    private const val LANGUAGE = "language"
    private const val SYSTEM = "system"

    fun getTag(context: Context): String? =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .getString(LANGUAGE, null)
            ?.takeIf { it != SYSTEM }

    fun set(context: Context, tag: String) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .edit()
            .putString(LANGUAGE, tag)
            .apply()
    }

    fun setSystem(context: Context) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .edit()
            .putString(LANGUAGE, SYSTEM)
            .apply()
    }

    fun localizedContext(base: Context): Context {
        val tag = getTag(base)
        val system = base.resources.configuration.locales[0]
        // our chinese is simplified, android would show english on a phone set to traditional
        val traditional = system.language == "zh" && (system.script == "Hant" || system.country in setOf("TW", "HK", "MO"))
        if (tag == null && !traditional) {
            Locale.setDefault(system)
            return base
        }
        val locale = if (tag != null) Locale.forLanguageTag(tag)
        else Locale.Builder().setLanguage("zh").setScript("Hans").setRegion(system.country).build()
        Locale.setDefault(locale)
        val configuration = Configuration(base.resources.configuration)
        configuration.setLocale(locale)
        configuration.setLocales(LocaleList(locale))
        return base.createConfigurationContext(configuration)
    }

    fun label(context: Context, tag: String?): String {
        if (tag == null) return AppStrings.get(context, R.string.language_system)
        return languages(context).firstOrNull { it.first == tag }?.second ?: tag
    }

    // code and own name, built in ones first so they win over the server
    fun languages(context: Context): List<Pair<String, String>> {
        val builtIn = BuildConfig.LANGUAGES.split(",").map { code ->
            val configuration = Configuration(context.resources.configuration)
            configuration.setLocales(LocaleList(Locale.forLanguageTag(code)))
            code to context.createConfigurationContext(configuration).getString(R.string.language_name)
        }
        return (builtIn + RemoteI18n.languages().map { it.code to it.endonym })
            .distinctBy { it.first }
            .sortedBy { it.second }
    }
}
