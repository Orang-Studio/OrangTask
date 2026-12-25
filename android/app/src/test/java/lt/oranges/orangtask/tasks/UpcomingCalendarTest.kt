package lt.oranges.orangtask.tasks

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import lt.oranges.orangtask.core.db.ListEntity
import lt.oranges.orangtask.core.db.TaskEntity
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale

class UpcomingCalendarTest {
    private val saved = Locale.getDefault()

    @After fun restore() = Locale.setDefault(saved)

    @Test fun mondayWeekStart() {
        Locale.setDefault(Locale.forLanguageTag("lt-LT"))
        // november 2026 starts on a Sunday six Monday first rows
        assertEquals(LocalDate.of(2026, 10, 26), calendarGridStart(YearMonth.of(2026, 11)))
        assertEquals(6, calendarWeeks(YearMonth.of(2026, 11)))
    }

    @Test fun theAutomaticSettingFollowsTheLocale() {
        assertEquals(WeekStart.AUTO, WeekStart.current)
        assertEquals(DayOfWeek.SUNDAY, WeekStart.firstDay(Locale.US))
        assertEquals(DayOfWeek.MONDAY, WeekStart.firstDay(Locale.forLanguageTag("lt-LT")))
    }

    @Test fun sundayWeekStart() {
        Locale.setDefault(Locale.US)
        assertEquals(LocalDate.of(2026, 11, 1), calendarGridStart(YearMonth.of(2026, 11)))
        assertEquals(5, calendarWeeks(YearMonth.of(2026, 11)))
        // february 2026 starts on a Sunday and has 28 days exactly four rows
        assertEquals(4, calendarWeeks(YearMonth.of(2026, 2)))
    }

    private val vilnius = ZoneId.of("Europe/Vilnius")
    private fun at(local: String) = LocalDateTime.parse(local).atZone(vilnius).toInstant().toEpochMilli()

    private fun task(id: String, due: String?) = TaskEntity(
        id = id, listId = "l", listName = null, parentId = null, createdBy = null, assignedTo = null,
        assigneeName = null, assigneeAvatar = null, title = id, notes = null, priority = "none",
        status = "todo", dueDate = null, dueAtMillis = due?.let(::at), startDate = null, startAtMillis = null,
        completedAt = null, position = 0, recurrenceRule = null,
        tagIds = emptyList(), tagNames = emptyList(), subtaskCount = 0, createdAt = null, updatedAt = null,
    )

    @Test fun groupsOverdueThenDays() {
        val today = LocalDate.of(2026, 12, 25)
        val tasks = listOf(
            task("old", "2026-12-20T10:00"), task("late", "2026-12-24T23:59"), task("midnight", "2026-12-25T00:00"),
            task("evening", "2026-12-25T23:59"), task("next", "2026-12-26T00:30"), task("undated", null),
        )
        val groups = groupByDay(tasks, today, vilnius).map { (day, group) -> day to group.map { it.id } }
        assertEquals(
            listOf(
                null to listOf("old", "late"),
                today to listOf("midnight", "evening"),
                today.plusDays(1) to listOf("next"),
            ),
            groups,
        )
    }

    @Test fun reminderKeepsItsLocalTimeWhenTheDateMoves() {
        // the clocks change on 29 march 2026
        assertEquals(
            at("2026-03-30T18:30"),
            movedReminder(at("2026-03-27T18:30"), at("2026-03-27T19:00"), at("2026-03-30T19:00"), vilnius),
        )
        assertEquals(null, movedReminder(null, at("2026-03-27T19:00"), at("2026-03-30T19:00"), vilnius))
        assertEquals(5L, movedReminder(5L, at("2026-03-27T19:00"), null, vilnius))
    }

    @Test fun rowsGetTheNameOfTheirList() {
        fun task(id: String, name: String?) = TaskEntity(
            id = id, listId = id, listName = name, parentId = null, createdBy = null, assignedTo = null, assigneeName = null,
            assigneeAvatar = null, title = id, notes = null, priority = "none", status = "todo", dueDate = null,
            dueAtMillis = null, startDate = null, startAtMillis = null, completedAt = null, position = 0,
            recurrenceRule = null, tagIds = emptyList(), tagNames = emptyList(), subtaskCount = 0,
            createdAt = null, updatedAt = null,
        )
        val home = ListEntity(
            id = "a", ownerId = "me", name = "Home", color = null, icon = null, position = 0, taskCount = 0,
            isShared = false, myRole = "owner", createdAt = null,
        )
        val names = listOf(task("a", null), task("b", null), task("c", "Work")).withListNames(listOf(home)).map { it.listName }
        assertEquals(listOf("Home", null, "Work"), names)
    }
}
