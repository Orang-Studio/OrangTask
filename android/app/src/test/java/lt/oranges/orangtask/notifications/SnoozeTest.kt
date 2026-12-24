package lt.oranges.orangtask.notifications

import lt.oranges.orangtask.core.db.TaskEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class SnoozeTest {
    private val nine = millis("2027-03-14T09:00:00Z")
    private val nineTomorrow = millis("2027-03-15T09:00:00Z")
    private val daily = task(remindAt = nine)
    private val snooze = StoredSnooze(at = millis("2027-03-14T10:00:00Z"), title = "pills", ringsAt = daily.ringsAt)

    @Test fun snoozeEndsOnceTheRepeatMovesOn() {
        assertTrue(snooze.stillFor(daily))
        val rolled = daily.copy(remindAtMillis = nineTomorrow)
        assertFalse(snooze.stillFor(rolled))
        assertEquals(nineTomorrow, rolled.ringsAt)
    }

    @Test fun doneOrDeletedEndsIt() {
        assertFalse(snooze.stillFor(daily.copy(status = "done")))
        assertFalse(snooze.stillFor(null))
    }

    @Test fun taskThePhoneNeverSyncedStillRings() {
        assertTrue(snooze.copy(ringsAt = null).stillFor(null))
    }

    @Test fun dueDateCountsWithoutAReminder() {
        assertEquals(nine, task(due = nine).ringsAt)
        assertEquals(nine, task(due = nineTomorrow, remindAt = nine).ringsAt)
    }

    private fun millis(iso: String) = Instant.parse(iso).toEpochMilli()

    private fun task(due: Long? = null, remindAt: Long? = null) = TaskEntity(
        id = "1", listId = "l", listName = null, parentId = null, createdBy = null, assignedTo = null,
        assigneeName = null, assigneeAvatar = null, title = "pills", notes = null, priority = "none",
        status = "todo", dueDate = null, dueAtMillis = due, startDate = null, startAtMillis = null,
        completedAt = null, position = 0, recurrenceRule = "FREQ=DAILY", remindAtMillis = remindAt,
        tagIds = emptyList(), tagNames = emptyList(), subtaskCount = 0, createdAt = null, updatedAt = null,
    )
}
