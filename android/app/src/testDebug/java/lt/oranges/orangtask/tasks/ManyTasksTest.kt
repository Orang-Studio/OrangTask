package lt.oranges.orangtask.tasks

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import lt.oranges.orangtask.core.db.OrangDb
import lt.oranges.orangtask.core.db.TaskEntity
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

// the legacy mode has the limit of 999 values that android 11 and older have
@RunWith(RobolectricTestRunner::class)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
@Config(sdk = [30], application = Application::class)
class ManyTasksTest {
    @Test fun tasksDeletedElsewhereGoAwayInABigAccount() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Application>(), OrangDb::class.java)
            .allowMainThreadQueries().build()
        val ids = (1..2500).map { "t$it" }
        db.taskDao().upsertAll((ids + "local-1").map(::task))
        db.taskDao().deleteTopLevelNotIn(ids.take(1200))
        assertEquals(1201, db.taskDao().observeAll().first().size)
        db.close()
    }

    private fun task(id: String) = TaskEntity(
        id = id, listId = "l", listName = null, parentId = null, createdBy = null, assignedTo = null,
        assigneeName = null, assigneeAvatar = null, title = id, notes = null, priority = "none",
        status = "todo", dueDate = null, dueAtMillis = null, startDate = null, startAtMillis = null,
        completedAt = null, position = 0, recurrenceRule = null, tagIds = emptyList(),
        tagNames = emptyList(), subtaskCount = 0, createdAt = null, updatedAt = null,
    )
}
