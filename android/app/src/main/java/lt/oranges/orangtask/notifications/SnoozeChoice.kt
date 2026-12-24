package lt.oranges.orangtask.notifications

import lt.oranges.orangtask.R
import java.time.ZonedDateTime

enum class SnoozeChoice(val label: Int) {
    TEN_MINUTES(R.string.notification_snooze_ten_minutes),
    ONE_HOUR(R.string.notification_snooze_one_hour),
    TOMORROW(R.string.notification_snooze_tomorrow);

    val action = "lt.oranges.orangtask.action.SNOOZE_$name"

    fun until(now: ZonedDateTime): ZonedDateTime = when (this) {
        TEN_MINUTES -> now.plusMinutes(10)
        ONE_HOUR -> now.plusHours(1)
        TOMORROW -> now.toLocalDate().plusDays(1).atTime(9, 0).atZone(now.zone)
    }
}
