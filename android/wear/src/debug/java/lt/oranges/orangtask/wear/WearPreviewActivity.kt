package lt.oranges.orangtask.wear

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Notes
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.wear.compose.foundation.lazy.items
import lt.oranges.orangtask.core.db.TaskEntity
import java.time.LocalDate
import java.time.ZoneId

/** Debug-only visual fixture: no repositories, account tokens or server mutations. */
class WearPreviewActivity : ComponentActivity() {
    private var screen by mutableStateOf("tasks")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        screen = selectedScreen(intent)
        setContent { WearTheme { WearPreviewScreen(screen) { screen = it } } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        screen = selectedScreen(intent)
    }

    private fun selectedScreen(intent: Intent): String =
        intent.getStringExtra("screen")?.takeIf { it in setOf("tasks", "details", "menu") } ?: "tasks"
}

@Composable
private fun WearPreviewScreen(screen: String, navigate: (String) -> Unit) {
    var tasks by remember { mutableStateOf(previewTasks()) }
    var selectedId by remember { mutableStateOf(tasks.first().id) }
    var message by remember { mutableStateOf<String?>(null) }
    fun toggle(id: String) {
        tasks = tasks.map { task ->
            if (task.id == id) task.copy(status = if (task.done) "open" else "done") else task
        }
    }
    when (screen) {
        "menu" -> WearPage("OrangTask", onBack = { navigate("tasks") }) {
            listOf("Today", "Upcoming", "Overdue", "Assigned to me", "All tasks").forEach { label ->
                item { WearAction(label, icon = Icons.Default.Checklist) { navigate("tasks") } }
            }
            item { WearAction("Lists", "Work, Personal and shared lists", Icons.Default.Folder) { navigate("tasks") } }
            item { WearAction("Search", icon = Icons.Default.Search) { message = "Search preview" } }
            item { WearAction("Scratchpads", icon = Icons.Default.Notes) { message = "Scratchpad preview" } }
            item { WearAction("Notifications", "2 unread", Icons.Default.Notifications) { message = "Notification preview" } }
            item { WearAction("Settings", icon = Icons.Default.Settings) { message = "Settings preview" } }
            message?.let { item { WearMessage(it) } }
        }
        "details" -> {
            val task = tasks.first { it.id == selectedId }
            WearPage(task.title, onBack = { navigate("tasks") }) {
                item { WearAction(if (task.done) "Reopen task" else "Complete task", icon = Icons.Default.Check) { toggle(task.id) } }
                item { WearAction("Title", task.title) { message = "Title preview" } }
                item { WearAction("Notes", task.notes) { message = "Notes preview" } }
                item { WearAction("Priority", "High") { message = "Priority preview" } }
                item { WearAction("Due date", "Today at 17:00") { message = "Date preview" } }
                item { WearAction("Repeat", "Every week on Wednesday") { message = "Recurrence preview" } }
                item { WearAction("Assignee", "Alex — shared Work list") { message = "Assignee preview" } }
                item { WearAction("Tags", "Android, release, accessibility") { message = "Tag preview" } }
                item { WearAction("Subtasks", "2 items", Icons.Default.Checklist) { message = "Subtask preview" } }
                item { WearAction("Check long translated labels and the last item", "Round-screen edge verification") { message = "Last item selected" } }
                message?.let { item { WearMessage(it) } }
            }
        }
        else -> WearPage("Today") {
            item { WearAction("Menu", icon = Icons.Default.Menu) { navigate("menu") } }
            item { WearAction("Add task", "Type or dictate", Icons.Default.Add) {
                tasks = tasks + previewTask("added-${tasks.size}", "A task added only in this preview", "normal", tasks.size)
            } }
            items(tasks, key = { it.id }) { task ->
                WearTaskRow(task, enabled = task.id != "read-only", onToggle = { toggle(task.id) }, onOpen = {
                    selectedId = task.id
                    navigate("details")
                })
            }
            item { WearAction("Last item: refresh", "All preview data stays in memory") { message = "Preview refreshed" } }
            message?.let { item { WearMessage(it) } }
        }
    }
}

private fun previewTasks(): List<TaskEntity> = listOf(
    previewTask("long", "Review the Android watch release and check every rounded screen edge", "high", 0),
    previewTask("short", "Buy groceries", "normal", 1),
    previewTask("done", "Send the completed project notes", "low", 2).copy(status = "done"),
    previewTask("read-only", "Shared list: a long task title with read-only permissions", "normal", 3),
)

private fun previewTask(id: String, title: String, priority: String, position: Int): TaskEntity {
    val due = LocalDate.now().plusDays(position.toLong()).atTime(17, 0).atZone(ZoneId.systemDefault()).toInstant()
    return TaskEntity(
        id = id, listId = "preview-work", listName = "Work and shared projects", parentId = null,
        createdBy = null, assignedTo = "preview-alex", assigneeName = "Alex", assigneeAvatar = null,
        title = title, notes = "Check small and large round watches, longer text, scrolling, and touch targets.",
        priority = priority, status = "open", dueDate = due.toString(), dueAtMillis = due.toEpochMilli(),
        startDate = null, startAtMillis = null, completedAt = null, position = position,
        recurrenceRule = "FREQ=WEEKLY;BYDAY=WE", tagIds = listOf("android", "release"),
        tagNames = listOf("Android", "Release"), subtaskCount = 2, createdAt = null, updatedAt = null,
    )
}
