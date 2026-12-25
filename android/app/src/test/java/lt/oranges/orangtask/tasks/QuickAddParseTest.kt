package lt.oranges.orangtask.tasks

import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import org.junit.Assert.assertEquals
import org.junit.Test

class QuickAddParseTest {
    // a wednesday, the website reads the same examples
    private val now = ZonedDateTime.of(2026, 9, 23, 10, 0, 0, 0, ZoneId.of("America/Argentina/Buenos_Aires"))
    private val format = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

    private fun parse(input: String, from: LocalDate = now.toLocalDate()) = parseQuickAdd(input, now, from).let {
        listOf(it.title, it.dueAt?.atZone(now.zone)?.format(format) ?: "-", it.priority, it.recurrenceRule ?: "-")
    }

    @Test fun examples() {
        val lines = File("../../frontend/src/lib/quickAddExamples.txt").readLines().map { it.split(" | ") }
        val wrong = lines.filter { parse(it[0]) != it.drop(1) }.map { "${it[0]}: ${parse(it[0])}" }
        assertEquals("", wrong.joinToString("\n"))
        assert(lines.size > 100)
    }

    @Test fun repeatStartsOnThePickedDay() {
        assertEquals("2026-10-12 23:59", parse("gym every monday", LocalDate.of(2026, 10, 6))[1])
        assertEquals("2026-10-06 23:59", parse("water plants daily", LocalDate.of(2026, 10, 6))[1])
        assertEquals("2026-09-23 23:59", parse("water plants daily", LocalDate.of(2026, 9, 1))[1])
    }

    @Test fun hugeNumbersStayText() {
        assertEquals(listOf("pay in 99999999999 days", "-", "none", "-"), parse("pay in 99999999999 days"))
    }
}
