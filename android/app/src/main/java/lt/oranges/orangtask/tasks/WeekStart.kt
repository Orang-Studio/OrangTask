package lt.oranges.orangtask.tasks

import android.content.Context
import android.content.res.Configuration
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import java.time.DayOfWeek
import java.time.temporal.WeekFields
import java.util.Locale

enum class WeekStart(val day: DayOfWeek?) {
    AUTO(null),
    MONDAY(DayOfWeek.MONDAY),
    SUNDAY(DayOfWeek.SUNDAY);

    companion object {
        private const val FILE = "orangtask_preferences"
        private const val KEY = "week_start"

        var current by mutableStateOf(AUTO)
            private set

        fun load(context: Context) {
            val saved = context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, null)
            current = entries.find { it.name == saved } ?: AUTO
        }

        fun set(context: Context, value: WeekStart) {
            current = value
            context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY, value.name).apply()
        }

        fun firstDay(locale: Locale = Locale.getDefault()): DayOfWeek =
            current.day ?: WeekFields.of(locale).firstDayOfWeek
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WeekStartDatePicker(state: DatePickerState) {
    val configuration = LocalConfiguration.current
    // material only reads the week start from the region
    val region = when (WeekStart.current) {
        WeekStart.AUTO -> return DatePicker(state = state)
        WeekStart.MONDAY -> "LT"
        WeekStart.SUNDAY -> "US"
    }
    val locale = Locale.Builder().setLanguage(configuration.locales[0].language).setRegion(region).build()
    val shifted = Configuration(configuration).apply { setLocale(locale) }
    CompositionLocalProvider(LocalConfiguration provides shifted) { DatePicker(state = state) }
}
