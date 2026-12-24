package lt.oranges.orangtask.tasks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RecurrenceTest {
    @Test fun lastDayOfMonthSurvivesThePicker() {
        val rule = "FREQ=MONTHLY;BYMONTHDAY=-1"
        assertEquals(rule, parseRecurrence(rule)?.toRrule())
        assertNull(parseRecurrence("FREQ=MONTHLY;BYMONTHDAY=-2"))
        assertNull(parseRecurrence("FREQ=MONTHLY;BYMONTHDAY=0"))
    }
}
