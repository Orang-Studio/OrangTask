package lt.oranges.orangtask.core.i18n

import android.content.Context
import lt.oranges.orangtask.R
import lt.oranges.orangtask.tasks.LAST_WEEK_ORDINAL
import lt.oranges.orangtask.tasks.ordinalLabel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class LanguagesTest {
    private val saved = Locale.getDefault()
    private lateinit var app: Context

    @Before fun setUp() {
        app = RuntimeEnvironment.getApplication()
        RemoteI18n.init(app)
    }

    @After fun restore() = Locale.setDefault(saved)

    private fun inLanguage(tag: String): Context {
        LocalePreferences.set(app, tag)
        return LocalePreferences.localizedContext(app)
    }

    @Test fun everyLanguageHasItsOwnName() {
        assertEquals(
            listOf("English", "Español", "Italiano", "Latviešu", "Lietuvių", "Polski", "Русский", "Українська", "简体中文"),
            LocalePreferences.languages(app).map { it.second },
        )
    }

    @Test fun theOrderWordFitsTheWeekday() {
        fun label(tag: String, ordinal: Int, day: DayOfWeek): String {
            val locale = Locale.forLanguageTag(tag)
            return inLanguage(tag).getString(R.string.repeat_monthly_nth, ordinalLabel(inLanguage(tag), ordinal, day, locale), day.getDisplayName(TextStyle.FULL, locale))
        }
        assertEquals("First Monday", label("en", 1, DayOfWeek.MONDAY))
        assertEquals("Prima domenica", label("it", 1, DayOfWeek.SUNDAY))
        assertEquals("Druga środa", label("pl", 2, DayOfWeek.WEDNESDAY))
        assertEquals("Последнее воскресенье", label("ru", LAST_WEEK_ORDINAL, DayOfWeek.SUNDAY))
        assertEquals("Третя субота", label("uk", 3, DayOfWeek.SATURDAY))
        assertEquals("第一个星期一", label("zh", 1, DayOfWeek.MONDAY))
    }

    @Test @Config(qualifiers = "zh-rTW") fun traditionalChinesePhonesGetOurChinese() {
        LocalePreferences.setSystem(app)
        assertEquals("今天", LocalePreferences.localizedContext(app).getString(R.string.date_today))
    }
}
