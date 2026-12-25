package lt.oranges.orangtask.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class BackupFoldersTest {
    private val first = BackupState(BackupEvery.WEEKLY, "one", "One", lastAt = 5, files = listOf("a"))

    @Test fun aSecondAccountKeepsTheFirstSetup() {
        val states = mapOf("rasa" to first).withFolder("jonas", "two", "Two", BackupEvery.DAILY, granted = true)
        assertEquals(first, states["rasa"])
        assertEquals(BackupState(BackupEvery.DAILY, "two", "Two"), states["jonas"])
    }

    @Test fun onlyTheSameFolderKeepsItsFiles() {
        val states = mapOf("rasa" to first)
        assertEquals(first.copy(every = BackupEvery.DAILY), states.withFolder("rasa", "one", "One", BackupEvery.DAILY, true)["rasa"])
        assertEquals(
            BackupState(BackupEvery.DAILY, "two", "Two", problem = BackupProblem.FOLDER),
            states.withFolder("rasa", "two", "Two", BackupEvery.DAILY, granted = false)["rasa"],
        )
    }

    @Test fun aMissedBackupIsNoticed() {
        val day = 86_400_000L
        val daily = BackupState(BackupEvery.DAILY, "one", lastAt = 100)
        assertEquals(listOf(false, true), listOf(99 + day, 100 + day).map(daily::missed))
        assertEquals(listOf(false, true), listOf(2 * day, 8 * day).map(first::missed))
        assertEquals(false, daily.copy(every = BackupEvery.OFF).missed(9 * day))
    }
}
