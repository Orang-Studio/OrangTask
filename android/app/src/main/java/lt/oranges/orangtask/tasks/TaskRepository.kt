package lt.oranges.orangtask.tasks

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import lt.oranges.orangtask.core.db.ListDao
import lt.oranges.orangtask.core.network.MemberDto
import lt.oranges.orangtask.core.db.TagEntity
import lt.oranges.orangtask.core.db.TaskDao
import lt.oranges.orangtask.core.db.TaskEntity
import lt.oranges.orangtask.core.db.isoToMillis
import lt.oranges.orangtask.core.db.toEntity
import lt.oranges.orangtask.core.network.CreateTaskRequest
import lt.oranges.orangtask.core.network.OrangApi
import lt.oranges.orangtask.core.network.TaskDto
import lt.oranges.orangtask.core.network.SessionCacheGuard
import lt.oranges.orangtask.core.network.SessionRequest
import lt.oranges.orangtask.core.network.fetchAllPages
import lt.oranges.orangtask.core.sync.OfflineQueue
import java.io.IOException
import java.net.URLEncoder
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

// same local time apart as before, the server moves it the same way
internal fun movedReminder(remindAt: Long?, from: Long?, to: Long?, zone: ZoneId = ZoneId.systemDefault()): Long? {
    if (remindAt == null || from == null || to == null) return remindAt
    fun local(millis: Long) = Instant.ofEpochMilli(millis).atZone(zone).toLocalDateTime()
    return (local(remindAt) + Duration.between(local(from), local(to))).atZone(zone).toInstant().toEpochMilli()
}

@Singleton
class TaskRepository @Inject constructor(
    private val api: OrangApi,
    private val taskDao: TaskDao,
    private val listDao: ListDao,
    private val offlineQueue: OfflineQueue,
    private val json: Json,
    private val session: SessionCacheGuard,
) {
    fun observeForList(listId: String): Flow<List<TaskEntity>> = taskDao.observeForList(listId)
    fun observeSubtasks(parentId: String): Flow<List<TaskEntity>> = taskDao.observeSubtasks(parentId)
    fun observeById(id: String): Flow<TaskEntity?> = taskDao.observeById(id)
    fun observeToday(dayStart: Long, dayEnd: Long): Flow<List<TaskEntity>> = taskDao.observeToday(dayStart, dayEnd)
    fun observeWeek(dayStart: Long, weekEnd: Long): Flow<List<TaskEntity>> = taskDao.observeWeek(dayStart, weekEnd)
    fun observeOverdue(dayStart: Long): Flow<List<TaskEntity>> = taskDao.observeOverdue(dayStart)
    fun observeAssigned(userId: String): Flow<List<TaskEntity>> = taskDao.observeAssigned(userId)
    fun observeAll(): Flow<List<TaskEntity>> = taskDao.observeAll()

    suspend fun refreshAllTasks() {
        val revision = session.capture()
        val tasks = fetchAllPages { offset ->
            session.ensureCurrent(revision)
            api.getTasks(smart = "all", offset = offset, session = SessionRequest(revision)).let { it.tasks to it.nextOffset }
        }
        session.write(revision) {
            upsertMerged(tasks)
            taskDao.deleteTopLevelNotIn(tasks.map { it.id })
        }
    }

    suspend fun refreshListTasks(listId: String) {
        val revision = session.capture()
        val tasks = fetchAllPages { offset ->
            session.ensureCurrent(revision)
            api.getTasks(listId = listId, offset = offset, session = SessionRequest(revision)).let { it.tasks to it.nextOffset }
        }
        session.write(revision) {
            upsertMerged(tasks)
            taskDao.deleteTopLevelForListNotIn(listId, tasks.map { it.id })
        }
    }

    suspend fun refreshSubtasks(listId: String, parentId: String) {
        val revision = session.capture()
        val tasks = fetchAllPages { offset ->
            session.ensureCurrent(revision)
            api.getTasks(listId = listId, parentId = parentId, offset = offset, session = SessionRequest(revision))
                .let { it.tasks to it.nextOffset }
        }
        session.write(revision) {
            upsertMerged(tasks)
            taskDao.deleteSubtasksNotIn(parentId, tasks.map { it.id })
        }
    }

    suspend fun upsertFromServer(dto: TaskDto, revision: Long = session.capture()) {
        session.write(revision) { taskDao.upsert(dto.toEntity(taskDao.getById(dto.id))) }
    }

    suspend fun deleteLocal(id: String, revision: Long = session.capture()) {
        session.write(revision) {
            taskDao.deleteSubtasksOf(id)
            taskDao.deleteById(id)
        }
    }

    private suspend fun upsertMerged(tasks: List<TaskDto>) {
        taskDao.upsertAll(tasks.map { it.toEntity(taskDao.getById(it.id)) })
    }

    suspend fun createTask(
        listId: String?,
        title: String,
        dueDate: Instant? = null,
        priority: String? = null,
        parentId: String? = null,
        recurrenceRule: String? = null,
    ): TaskEntity {
        val revision = session.capture()
        if (listId != null) requireEditableList(listId)
        val request = CreateTaskRequest(
            listId = listId,
            title = title,
            dueDate = dueDate?.toString(),
            priority = priority,
            parentId = parentId,
            recurrenceRule = recurrenceRule,
            clientKey = UUID.randomUUID().toString(),
        )
        val entity = try {
            api.createTask(request, SessionRequest(revision)).task.toEntity()
        } catch (e: IOException) {
            session.ensureCurrent(revision)
            localDraft(request, revision)
        }
        session.write(revision) {
            // the live event can be faster than this answer, then it is counted already
            val counted = taskDao.getById(entity.id) != null
            if (counted) return@write
            taskDao.upsert(entity)
            if (parentId != null) taskDao.adjustSubtaskCount(parentId, +1)
            listDao.adjustTaskCount(entity.listId, +1, 0)
        }
        return entity
    }

    private suspend fun localDraft(request: CreateTaskRequest, revision: Long): TaskEntity {
        val tempId = "local-" + UUID.randomUUID()
        offlineQueue.enqueue(
            method = "POST",
            path = "api/tasks",
            body = json.encodeToJsonElement(CreateTaskRequest.serializer(), request).jsonObject,
            tempId = tempId,
            expectedRevision = revision,
        )
        val now = Instant.now().toString()
        val list = if (request.listId == null) listDao.inbox() else listDao.getById(request.listId)
        return TaskEntity(
            id = tempId,
            // replaced by the real id once the queue replays
            listId = request.listId ?: list?.id ?: "inbox",
            listName = list?.name,
            parentId = request.parentId,
            createdBy = null,
            assignedTo = request.assignedTo,
            assigneeIds = listOfNotNull(request.assignedTo),
            assigneeName = null,
            assigneeAvatar = null,
            title = request.title,
            notes = request.notes,
            priority = request.priority ?: "none",
            status = "todo",
            dueDate = request.dueDate,
            dueAtMillis = isoToMillis(request.dueDate),
            startDate = request.startDate,
            startAtMillis = isoToMillis(request.startDate),
            completedAt = null,
            position = Int.MAX_VALUE,
            recurrenceRule = request.recurrenceRule,
            tagIds = emptyList(),
            tagNames = emptyList(),
            subtaskCount = 0,
            createdAt = now,
            updatedAt = now,
        )
    }

    suspend fun setCompleted(id: String, complete: Boolean, queued: Boolean = false) {
        val revision = session.capture()
        val before = taskDao.getById(id) ?: return
        requireEditableList(before.listId)
        session.write(revision) {
            taskDao.upsert(
                before.copy(
                    status = if (complete) "done" else "todo",
                    completedAt = if (complete) Instant.now().toString() else null,
                )
            )
            if (before.done != complete) listDao.adjustTaskCount(before.listId, if (complete) -1 else +1, if (complete) +1 else -1)
        }
        // the date keeps a repeat from moving twice when an answer got lost
        val due = before.dueDate.takeIf { complete && before.recurrenceRule != null }
        val path = "api/tasks/$id/" + (if (complete) "complete" else "uncomplete") +
            due?.let { "?due=" + URLEncoder.encode(it, "UTF-8") }.orEmpty()
        if (queued) return offlineQueue.enqueue("POST", path, expectedRevision = revision)
        try {
            val tag = SessionRequest(revision)
            val dto = (if (complete) api.completeTask(id, due, tag) else api.uncompleteTask(id, tag)).task
            session.write(revision) {
                taskDao.upsert(dto.toEntity(taskDao.getById(id)))
                // a repeating task stays open on its next date
                if (complete && !before.done && dto.status != "done") listDao.adjustTaskCount(before.listId, +1, -1)
            }
        } catch (e: IOException) {
            offlineQueue.enqueue("POST", path, expectedRevision = revision)
        } catch (e: Exception) {
            session.write(revision) {
                taskDao.upsert(before)
                if (before.done != complete) listDao.adjustTaskCount(before.listId, if (complete) +1 else -1, if (complete) -1 else +1)
            }
            throw e
        }
    }

    suspend fun deleteTask(id: String, queued: Boolean = false) {
        val revision = session.capture()
        val before = taskDao.getById(id) ?: return
        val subtasks = taskDao.observeSubtasks(id).first()
        requireEditableList(before.listId)
        session.write(revision) {
            taskDao.deleteSubtasksOf(id)
            taskDao.deleteById(id)
            listDao.adjustTaskCount(before.listId, if (before.done) 0 else -1, if (before.done) -1 else 0)
            before.parentId?.let { taskDao.adjustSubtaskCount(it, -1) }
        }
        if (queued) return offlineQueue.enqueue("DELETE", "api/tasks/$id", expectedRevision = revision)
        try {
            api.deleteTask(id, SessionRequest(revision))
        } catch (e: IOException) {
            offlineQueue.enqueue("DELETE", "api/tasks/$id", expectedRevision = revision)
        } catch (e: Exception) {
            session.write(revision) {
                taskDao.upsertAll(subtasks + before)
                listDao.adjustTaskCount(before.listId, if (before.done) 0 else +1, if (before.done) +1 else 0)
                before.parentId?.let { taskDao.adjustSubtaskCount(it, +1) }
            }
            throw e
        }
    }

    suspend fun repeats(id: String): Boolean =
        taskDao.getById(id)?.let { it.recurrenceRule != null && !it.done } == true

    // scope is this or later for a repeating task, null for any other
    suspend fun patchTask(
        id: String, changes: JsonObject, scope: String? = null, optimistic: (TaskEntity) -> TaskEntity,
    ) {
        val fields = if (scope == null) changes else JsonObject(changes + ("scope" to JsonPrimitive(scope)))
        val revision = session.capture()
        val before = taskDao.getById(id) ?: return
        requireEditableList(before.listId)
        session.write(revision) {
            taskDao.upsert(optimistic(before).let { if (scope == "this") it.copy(recurrenceRule = null) else it })
        }
        try {
            val response = api.updateTask(id, fields, SessionRequest(revision))
            session.write(revision) {
                taskDao.upsert(response.task.toEntity(taskDao.getById(id)))
                response.series?.let {
                    // the live event can be faster here too
                    val known = taskDao.getById(it.id)
                    taskDao.upsert(it.toEntity(known))
                    if (known == null) listDao.adjustTaskCount(it.listId, +1, 0)
                }
            }
        } catch (e: IOException) {
            offlineQueue.enqueue("PATCH", "api/tasks/$id", fields, expectedRevision = revision)
        } catch (e: Exception) {
            session.write(revision) { taskDao.upsert(before) }
            throw e
        }
    }

    // positions are per list or per parent task so ids must be the full order of one lists top level tasks or of one tasks subtasks
    suspend fun reorder(ids: List<String>) {
        val revision = session.capture()
        val before = ids.mapNotNull { taskDao.getById(it) }
        before.map { it.listId }.distinct().forEach { requireEditableList(it) }
        val index = ids.withIndex().associate { it.value to it.index }
        session.write(revision) { taskDao.upsertAll(before.map { it.copy(position = index.getValue(it.id)) }) }
        // offline drafts have no server id yet they keep the local position only
        val items = ids.withIndex().filterNot { it.value.startsWith("local-") }.map { (i, id) ->
            JsonObject(mapOf("id" to JsonPrimitive(id), "position" to JsonPrimitive(i)))
        }
        if (items.isEmpty()) return
        val body = fieldsOf("items" to JsonArray(items))
        try {
            api.reorderTasks(body, SessionRequest(revision))
        } catch (e: IOException) {
            offlineQueue.enqueue("PATCH", "api/tasks/reorder", body, expectedRevision = revision)
        } catch (e: Exception) {
            session.write(revision) { taskDao.upsertAll(before) }
            throw e
        }
    }

    suspend fun setTitle(id: String, title: String, scope: String? = null) =
        patchTask(id, fieldsOf("title" to JsonPrimitive(title)), scope) { it.copy(title = title) }

    suspend fun setNotes(id: String, notes: String, scope: String? = null) =
        patchTask(id, fieldsOf("notes" to JsonPrimitive(notes)), scope) { it.copy(notes = notes) }

    suspend fun setPriority(id: String, priority: String, scope: String? = null) =
        patchTask(id, fieldsOf("priority" to JsonPrimitive(priority)), scope) { it.copy(priority = priority) }

    suspend fun setColor(id: String, color: String?, scope: String? = null) =
        patchTask(id, fieldsOf("color" to (color?.let(::JsonPrimitive) ?: JsonNull)), scope) { it.copy(color = color) }

    suspend fun setDueDate(id: String, due: Instant?, scope: String? = null) {
        val iso = due?.toString()
        patchTask(id, fieldsOf("due_date" to (iso?.let(::JsonPrimitive) ?: JsonNull)), scope) {
            val remind = if (scope == null) it.remindAtMillis else movedReminder(it.remindAtMillis, it.dueAtMillis, due?.toEpochMilli())
            it.copy(
                dueDate = iso,
                dueAtMillis = isoToMillis(iso),
                remindAt = remind?.let { at -> Instant.ofEpochMilli(at).toString() },
                remindAtMillis = remind,
            )
        }
    }

    suspend fun setReminder(id: String, at: Instant?, scope: String? = null) {
        val iso = at?.toString()
        patchTask(id, fieldsOf("remind_at" to (iso?.let(::JsonPrimitive) ?: JsonNull)), scope) {
            it.copy(remindAt = iso, remindAtMillis = at?.toEpochMilli())
        }
    }

    // a notification can name a task this phone has not synced yet
    suspend fun ensureCached(id: String) {
        if (taskDao.getById(id) == null) refreshAllTasks()
    }

    suspend fun setRecurrence(id: String, rule: String?) =
        patchTask(id, fieldsOf("recurrence_rule" to (rule?.let(::JsonPrimitive) ?: JsonNull))) {
            it.copy(recurrenceRule = rule)
        }

    suspend fun setAssignees(id: String, members: List<MemberDto>, scope: String? = null) {
        val first = members.firstOrNull()
        patchTask(
            id,
            fieldsOf(
                "assignee_ids" to JsonArray(members.map { JsonPrimitive(it.id) }),
                "assigned_to" to (first?.id?.let(::JsonPrimitive) ?: JsonNull),
            ),
            scope,
        ) {
            it.copy(
                assigneeIds = members.map { m -> m.id },
                assignedTo = first?.id,
                assigneeName = first?.name,
                assigneeAvatar = first?.avatarUrl,
            )
        }
    }

    suspend fun addTag(taskId: String, tag: TagEntity) {
        val revision = session.capture()
        val before = taskDao.getById(taskId) ?: return
        requireEditableList(before.listId)
        if (tag.id in before.tagIds) return
        session.write(revision) { taskDao.upsert(before.copy(tagIds = before.tagIds + tag.id, tagNames = before.tagNames + tag.name)) }
        try {
            api.addTagToTask(taskId, tag.id, SessionRequest(revision))
        } catch (e: IOException) {
            offlineQueue.enqueue("POST", "api/tasks/$taskId/tags/${tag.id}", expectedRevision = revision)
        } catch (e: Exception) {
            session.write(revision) { taskDao.upsert(before) }
            throw e
        }
    }

    suspend fun removeTag(taskId: String, tagId: String, tagName: String) {
        val revision = session.capture()
        val before = taskDao.getById(taskId) ?: return
        requireEditableList(before.listId)
        session.write(revision) {
            taskDao.upsert(before.copy(tagIds = before.tagIds - tagId, tagNames = before.tagNames - tagName))
        }
        try {
            api.removeTagFromTask(taskId, tagId, SessionRequest(revision))
        } catch (e: IOException) {
            offlineQueue.enqueue("DELETE", "api/tasks/$taskId/tags/$tagId", expectedRevision = revision)
        } catch (e: Exception) {
            session.write(revision) { taskDao.upsert(before) }
            throw e
        }
    }

    private suspend fun requireEditableList(listId: String) {
        val list = listDao.getById(listId)
        check(list != null && list.myRole != "viewer") { "This list is read-only" }
    }

    private fun fieldsOf(vararg pairs: Pair<String, JsonElement>) = JsonObject(mapOf(*pairs))
}
