package lt.oranges.orangtask.core.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "tasks",
    indices = [Index("listId"), Index("parentId"), Index("dueAtMillis"), Index("assignedTo")],
)
data class TaskEntity(
    @PrimaryKey val id: String,
    val listId: String,
    val listName: String?,
    val parentId: String?,
    val createdBy: String?,
    val assignedTo: String?,
    val assigneeName: String?,
    val assigneeAvatar: String?,
    val assigneeIds: List<String> = emptyList(),
    val title: String,
    val notes: String?,
    val priority: String,
    val status: String,
    val dueDate: String?,
    val dueAtMillis: Long?,
    val startDate: String?,
    val startAtMillis: Long?,
    val completedAt: String?,
    val position: Int,
    val recurrenceRule: String?,
    val remindAt: String? = null,
    val remindAtMillis: Long? = null,
    val color: String? = null,
    val tagIds: List<String>,
    val tagNames: List<String>,
    val subtaskCount: Int,
    val createdAt: String?,
    val updatedAt: String?,
) {
    val done: Boolean get() = status == "done"
}

@Entity(tableName = "lists")
data class ListEntity(
    @PrimaryKey val id: String,
    val ownerId: String,
    val name: String,
    val color: String?,
    val icon: String?,
    val position: Int,
    val taskCount: Int,
    val isShared: Boolean,
    val myRole: String?,
    val createdAt: String?,
    val isInbox: Boolean = false,
    val doneCount: Int = 0,
) {
    // null until something is done, 100 only when everything is
    val percentDone: Int?
        get() = if (doneCount == 0) null else (doneCount * 100L / (doneCount + taskCount)).toInt().coerceAtLeast(1)
}

@Entity(tableName = "scratchpads")
data class ScratchpadEntity(
    @PrimaryKey val id: String,
    val title: String,
    val content: String,
    val position: Int,
    val createdAt: String?,
    val updatedAt: String?,
)

@Entity(tableName = "tags")
data class TagEntity(
    @PrimaryKey val id: String,
    val name: String,
    val color: String?,
)

@Entity(tableName = "pending_ops")
data class PendingOpEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val method: String,
    val path: String,
    val body: String?,
    val tempId: String?,
    val createdAt: Long,
)
