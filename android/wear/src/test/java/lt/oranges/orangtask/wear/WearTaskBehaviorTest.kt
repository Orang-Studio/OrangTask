package lt.oranges.orangtask.wear

import lt.oranges.orangtask.core.db.ListEntity
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class WearTaskBehaviorTest {
    private val zone = ZoneId.of("Europe/Vilnius")

    @Test fun todayIncludesTheEntireShortDayWhenClocksMoveForward() {
        val window = wearDayWindow(LocalDate.of(2026, 3, 29), zone = zone)
        assertEquals(23 * 60 * 60 * 1000L, window.last - window.first + 1)
        assertTrue(Instant.parse("2026-03-29T20:59:59Z").toEpochMilli() in window)
        assertFalse(Instant.parse("2026-03-29T21:00:00Z").toEpochMilli() in window)
    }

    @Test fun todayIncludesTheEntireLongDayWhenClocksMoveBack() {
        val window = wearDayWindow(LocalDate.of(2026, 10, 25), zone = zone)
        assertEquals(25 * 60 * 60 * 1000L, window.last - window.first + 1)
        assertFalse(wearDayWindow(LocalDate.of(2026, 10, 26), zone = zone).first in window)
    }

    @Test fun typedDatesUseTheWatchTimeZoneAndKeepExplicitTime() {
        assertEquals(Instant.parse("2026-09-30T20:59:00Z"), parseWearDueInput("2026-09-30", zone))
        assertEquals(Instant.parse("2026-09-30T14:30:00Z"), parseWearDueInput("2026-09-30 17:30", zone))
    }

    @Test fun invalidCalendarDateCannotSilentlyBecomeAnotherDate() {
        assertTrue(runCatching { parseWearDueInput("2026-02-30", zone) }.isFailure)
        assertTrue(runCatching { parseWearDueInput("2026-09-30 27:00", zone) }.isFailure)
    }

    @Test fun sharedListPermissionsDoNotAllowViewerOrMissingListEdits() {
        val list = ListEntity("list", "owner", "Shared", null, null, 0, 0, true, "viewer", null)
        assertFalse(canEditWearList(list, "member"))
        assertFalse(canEditWearList(null, "member"))
        assertTrue(canEditWearList(list, "owner"))
        assertTrue(canEditWearList(list.copy(myRole = "editor"), "member"))
    }
}
