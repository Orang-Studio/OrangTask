package lt.oranges.orangtask.tasks

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import lt.oranges.orangtask.R
import lt.oranges.orangtask.core.i18n.AppStrings
import lt.oranges.orangtask.auth.AuthRepository
import lt.oranges.orangtask.core.db.ListEntity
import lt.oranges.orangtask.core.db.TagEntity
import lt.oranges.orangtask.core.db.TaskEntity
import lt.oranges.orangtask.core.network.MemberDto
import lt.oranges.orangtask.core.network.ApiErrorBody
import lt.oranges.orangtask.core.ws.RealtimeClient
import lt.oranges.orangtask.core.ws.RealtimeSignal
import lt.oranges.orangtask.lists.ListRepository
import lt.oranges.orangtask.notifications.ReminderScheduler
import lt.oranges.orangtask.ui.format.DAY_MILLIS
import lt.oranges.orangtask.ui.format.dayStartMillis
import retrofit2.HttpException
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import javax.inject.Inject

private val taskErrorJson = Json { ignoreUnknownKeys = true }

private fun Throwable.localizedErrorMessage(context: Context): String = when (this) {
    is HttpException -> runCatching {
        response()?.errorBody()?.string()
            ?.let { taskErrorJson.decodeFromString(ApiErrorBody.serializer(), it).error }
            ?.takeIf { it.isNotBlank() }
    }.getOrNull() ?: AppStrings.get(context, R.string.request_failed, code())
    is IOException -> AppStrings.get(context, R.string.network_error)
    else -> AppStrings.get(context, R.string.something_went_wrong)
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class TaskListViewModel @Inject constructor(
    private val savedState: SavedStateHandle,
    @ApplicationContext private val context: Context,
    private val taskRepository: TaskRepository,
    private val listRepository: ListRepository,
    private val undoableTaskDelete: UndoableTaskDeleteCoordinator,
    private val reminders: ReminderScheduler,
    realtime: RealtimeClient,
    authRepository: AuthRepository,
) : ViewModel() {

    val listId: String? = savedState["listId"]
    val kind: String = savedState["kind"] ?: if (listId != null) "list" else "today"

    private val initialTaskId: String? = savedState["task"]

    val myUserId: String = authRepository.cachedUser()?.id ?: ""

    var initialLoading by mutableStateOf(true)
        private set

    val errors = MutableSharedFlow<String>(extraBufferCapacity = 4)

    val calendarMonth = MutableStateFlow(YearMonth.now())
    val selectedDay = MutableStateFlow(LocalDate.now())

    private val prefs = context.getSharedPreferences("orangtask_preferences", Context.MODE_PRIVATE)
    val upcomingList = MutableStateFlow(prefs.getBoolean("upcoming_list", false))

    // edits of repeating tasks that wait for the answer, one per task and field
    private val waitingEdits = linkedMapOf<String, suspend (String?) -> Unit>()
    var askScope by mutableStateOf(false)
        private set
    var cancelledEdits by mutableIntStateOf(0)
        private set

    val tasks: StateFlow<List<TaskEntity>> = combine(taskFlow(), undoableTaskDelete.pending) { tasks, pending ->
        tasks.withPending(pending, showsDone = listId != null || kind == "all")
    }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val list: StateFlow<ListEntity?> = (listId?.let { listRepository.observeList(it) } ?: flowOf(null))
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val lists: StateFlow<List<ListEntity>> = listRepository.lists
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val tags: StateFlow<List<TagEntity>> = listRepository.tags
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // in the saved state so an open task and its typed text survive when android ends the app
    private val selectedId = savedState.getStateFlow<String?>("open", null)

    val selectedTask: StateFlow<TaskEntity?> = combine(
        selectedId.flatMapLatest { id -> if (id == null) flowOf(null) else taskRepository.observeById(id) },
        undoableTaskDelete.pending,
    ) { task, pending -> listOfNotNull(task).withPending(pending, showsDone = true).firstOrNull() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val subtasks: StateFlow<List<TaskEntity>> = combine(
        selectedId.flatMapLatest { id -> if (id == null) flowOf(emptyList()) else taskRepository.observeSubtasks(id) },
        undoableTaskDelete.pending,
    ) { tasks, pending -> tasks.withPending(pending, showsDone = true) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    var members by mutableStateOf<List<MemberDto>>(emptyList())
        private set

    init {
        viewModelScope.launch {
            mutate {
                if (listId != null) taskRepository.refreshListTasks(listId)
                else taskRepository.refreshAllTasks()
            }
            initialLoading = false
        }
        viewModelScope.launch {
            // the full refresh skips subtasks, so the open task catches up here
            realtime.signals.filterIsInstance<RealtimeSignal.Connected>().collect {
                selectedTask.value?.let { task -> runCatching { taskRepository.refreshSubtasks(task.listId, task.id) } }
            }
        }
        if (initialTaskId != null && listId != null) {
            select(initialTaskId)
            viewModelScope.launch {
                runCatching { taskRepository.refreshSubtasks(listId, initialTaskId) }
                runCatching { members = listRepository.members(listId) }
            }
        } else selectedId.value?.let { id ->
            viewModelScope.launch { taskRepository.observeById(id).first()?.let { loadDetails(it) } }
        }
    }

    private fun select(id: String?) {
        savedState["open"] = id
    }

    private fun taskFlow(): Flow<List<TaskEntity>> {
        if (listId != null) return taskRepository.observeForList(listId)
        val dayStart = dayStartMillis()
        return when (kind) {
            "today" -> taskRepository.observeToday(dayStart, dayStart + DAY_MILLIS - 1)
            "upcoming" -> combine(upcomingList, calendarMonth, snapshotFlow { WeekStart.current }) { all, month, _ ->
                month.takeUnless { all }
            }.flatMapLatest { month ->
                if (month == null) return@flatMapLatest taskRepository.observeWeek(Long.MIN_VALUE, Long.MAX_VALUE)
                val zone = ZoneId.systemDefault()
                val start = calendarGridStart(month)
                val end = start.plusDays(calendarWeeks(month) * 7L)
                taskRepository.observeWeek(
                    start.atStartOfDay(zone).toInstant().toEpochMilli(),
                    end.atStartOfDay(zone).toInstant().toEpochMilli() - 1,
                )
            }
            "overdue" -> taskRepository.observeOverdue(dayStart)
            "assigned" -> taskRepository.observeAssigned(myUserId)
            else -> taskRepository.observeAll().map { it }
        }
    }

    fun canEditList(id: String): Boolean = lists.value.any {
        it.id == id && (it.ownerId == myUserId || it.myRole == "owner" || it.myRole == "editor")
    }

    fun openTask(task: TaskEntity) {
        select(task.id)
        members = emptyList()
        viewModelScope.launch { loadDetails(task) }
    }

    private suspend fun loadDetails(task: TaskEntity) {
        runCatching { taskRepository.refreshSubtasks(task.listId, task.id) }
        runCatching { members = listRepository.members(task.listId) }
    }

    fun toggleUpcomingList() {
        upcomingList.value = !upcomingList.value
        prefs.edit().putBoolean("upcoming_list", upcomingList.value).apply()
    }

    fun closeTask() {
        select(null)
    }

    fun quickAdd(title: String) {
        if (title.isBlank()) return

        val day = if (kind == "upcoming" && !upcomingList.value) selectedDay.value else LocalDate.now()
        val parsed = parseQuickAdd(title.trim(), from = day)
        if (parsed.title.isBlank()) return

        // same end of day default as the web
        val due = parsed.dueAt ?: day.takeIf { kind == "today" || kind == "upcoming" }
            ?.atTime(23, 59)?.atZone(ZoneId.systemDefault())?.toInstant()
        viewModelScope.launch {
            mutate {
                taskRepository.createTask(
                    // smart views have no list so the task goes to the inbox
                    listId = listId,
                    title = parsed.title,
                    dueDate = due,
                    priority = parsed.priority.takeIf { it != "none" },
                    recurrenceRule = parsed.recurrenceRule,
                )
            }
        }
    }

    fun toggleComplete(task: TaskEntity) = launchMutation {
        if (!undoableTaskDelete.undoComplete(task.id)) taskRepository.setCompleted(task.id, !task.done)
    }

    fun completeWithUndo(task: TaskEntity) = undoableTaskDelete.stage(task, complete = true)

    fun deleteTask(task: TaskEntity) {
        if (selectedId.value == task.id) select(null)
        undoableTaskDelete.stage(task, complete = false)
    }

    fun reorder(ids: List<String>) = launchMutation { taskRepository.reorder(ids) }

    private fun edit(id: String, field: String, save: suspend (scope: String?) -> Unit) = launchMutation {
        if (taskRepository.repeats(id)) {
            waitingEdits["$id $field"] = save
            askScope = true
        } else save(null)
    }

    fun answerScope(scope: String?) {
        val edits = waitingEdits.values.toList()
        waitingEdits.clear()
        askScope = false
        if (scope == null) cancelledEdits++
        else viewModelScope.launch { edits.forEach { save -> mutate { save(scope) } } }
    }

    fun setTitle(id: String, title: String) {
        if (title.isNotBlank()) edit(id, "title") { taskRepository.setTitle(id, title.trim(), it) }
    }

    fun setNotes(id: String, notes: String) = edit(id, "notes") { taskRepository.setNotes(id, notes, it) }

    fun setPriority(id: String, priority: String) =
        edit(id, "priority") { taskRepository.setPriority(id, priority, it) }

    fun setColor(id: String, color: String?) = edit(id, "color") { taskRepository.setColor(id, color, it) }

    fun setDueDate(id: String, due: Instant?) = edit(id, "due") { taskRepository.setDueDate(id, due, it) }

    fun setReminder(id: String, at: Instant?) = edit(id, "reminder") { taskRepository.setReminder(id, at, it) }

    fun canRingExactly(): Boolean = reminders.canRingExactly()

    fun setRecurrence(id: String, rule: String) = launchMutation {
        taskRepository.setRecurrence(id, rule.trim().ifEmpty { null })
    }

    fun setAssignees(id: String, members: List<MemberDto>) =
        edit(id, "assignees") { taskRepository.setAssignees(id, members, it) }

    fun addSubtask(parent: TaskEntity, title: String) = launchMutation {
        if (title.isNotBlank()) {
            taskRepository.createTask(listId = parent.listId, title = title.trim(), parentId = parent.id)
        }
    }

    fun addTag(taskId: String, tag: TagEntity) = launchMutation { taskRepository.addTag(taskId, tag) }

    fun removeTag(taskId: String, tagId: String, tagName: String) =
        launchMutation { taskRepository.removeTag(taskId, tagId, tagName) }

    fun createAndAddTag(taskId: String, name: String) = launchMutation {
        if (selectedTask.value?.let { canEditList(it.listId) } == true && name.isNotBlank()) taskRepository.addTag(taskId, listRepository.createTag(name.trim()))
    }

    fun loadMembers() {
        val id = listId ?: return
        viewModelScope.launch {
            runCatching { members = listRepository.members(id) }
        }
    }

    fun inviteMember(email: String, role: String) = launchMutation {
        listId?.let { members = listRepository.inviteMember(it, email, role) }
    }

    fun setMemberRole(userId: String, role: String) = launchMutation {
        listId?.let { members = listRepository.updateMemberRole(it, userId, role) }
    }

    fun removeMember(userId: String) = launchMutation {
        listId?.let { members = listRepository.removeMember(it, userId) }
    }

    fun leaveList(onLeft: () -> Unit) {
        val id = listId ?: return
        viewModelScope.launch {
            mutate {
                listRepository.leaveList(id, myUserId)
                onLeft()
            }
        }
    }

    fun renameList(name: String) = launchMutation {
        listId?.let { if (name.isNotBlank()) listRepository.renameList(it, name.trim()) }
    }

    fun setListColor(color: String) = launchMutation { listId?.let { listRepository.setListColor(it, color) } }

    fun setListIcon(icon: String) = launchMutation { listId?.let { listRepository.setListIcon(it, icon) } }

    fun deleteList(onDeleted: () -> Unit) {
        val id = listId ?: return
        viewModelScope.launch {
            mutate {
                listRepository.deleteList(id)
                onDeleted()
            }
        }
    }

    private fun launchMutation(block: suspend () -> Unit) {
        viewModelScope.launch { mutate(block) }
    }

    private suspend fun mutate(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            errors.tryEmit(e.localizedErrorMessage(context))
        }
    }
}
