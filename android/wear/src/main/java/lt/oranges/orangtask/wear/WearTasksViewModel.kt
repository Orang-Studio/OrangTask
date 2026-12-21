package lt.oranges.orangtask.wear

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import lt.oranges.orangtask.R
import lt.oranges.orangtask.auth.AuthRepository
import lt.oranges.orangtask.core.db.*
import lt.oranges.orangtask.core.i18n.AppStrings
import lt.oranges.orangtask.core.network.MemberDto
import lt.oranges.orangtask.core.network.userMessage
import lt.oranges.orangtask.core.sync.SyncCoordinator
import lt.oranges.orangtask.lists.ListRepository
import lt.oranges.orangtask.tasks.TaskRepository
import lt.oranges.orangtask.tasks.parseQuickAdd
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject

/** Calendar boundaries use local midnights so smart views also work across DST changes. */
internal fun wearDayWindow(date: LocalDate, days: Long = 1, zone: ZoneId = ZoneId.systemDefault()): LongRange =
    date.atStartOfDay(zone).toInstant().toEpochMilli() until
        date.plusDays(days).atStartOfDay(zone).toInstant().toEpochMilli()

internal fun canEditWearList(list: ListEntity?, userId: String): Boolean = list != null &&
    (list.ownerId == userId || list.myRole == "owner" || list.myRole == "editor")

@HiltViewModel
class WearTasksViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val tasksRepository: TaskRepository,
    private val listsRepository: ListRepository,
    private val sync: SyncCoordinator,
    auth: AuthRepository,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    val listId: String? = savedState["listId"]
    val taskId: String? = savedState["task"]
    val kind: String = savedState["kind"] ?: "all"
    val userId = auth.cachedUser()?.id.orEmpty()
    val lists = listsRepository.lists.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val tags = listsRepository.tags.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    private val date = MutableStateFlow(LocalDate.now())
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val tasks = date.flatMapLatest { today ->
        val day = wearDayWindow(today)
        val week = wearDayWindow(today, 8)
        when {
            listId != null -> tasksRepository.observeForList(listId)
            kind == "today" -> tasksRepository.observeToday(day.first, day.last)
            kind == "upcoming" -> tasksRepository.observeWeek(week.first, week.last)
            kind == "overdue" -> tasksRepository.observeOverdue(day.first)
            kind == "assigned" -> tasksRepository.observeAssigned(userId)
            else -> tasksRepository.observeAll()
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val task = (taskId?.let(tasksRepository::observeById) ?: flowOf(null))
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val subtasks = (taskId?.let(tasksRepository::observeSubtasks) ?: flowOf(emptyList()))
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val members = MutableStateFlow<List<MemberDto>>(emptyList())
    val error = MutableStateFlow<String?>(null)
    val refreshing = MutableStateFlow(false)
    val busy = MutableStateFlow(false)

    fun editable(list: ListEntity?) = canEditWearList(list, userId)

    fun refresh() {
        if (refreshing.value) return
        date.value = LocalDate.now()
        refreshing.value = true
        error.value = null
        viewModelScope.launch {
            try {
                // Replay offline writes before replacing cached rows with server data.
                sync.fullRefresh()
                if (listId != null && taskId != null) tasksRepository.refreshSubtasks(listId, taskId)
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { error.value = e.userMessage(context)
            } finally { refreshing.value = false }
        }
    }

    private fun mutate(onSuccess: () -> Unit = {}, block: suspend () -> Unit) {
        if (busy.value) return
        busy.value = true
        error.value = null
        viewModelScope.launch {
            try { block(); onSuccess()
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { error.value = e.userMessage(context)
            } finally { busy.value = false }
        }
    }

    fun quickAdd(text: String, targetList: String?, onAdded: () -> Unit) {
        val parsed = parseQuickAdd(text.trim())
        if (parsed.title.isBlank()) return
        val due = parsed.dueAt ?: if (kind == "today")
            LocalDate.now().atTime(23, 59).atZone(ZoneId.systemDefault()).toInstant() else null
        mutate(onAdded) { tasksRepository.createTask(targetList, parsed.title, due,
            parsed.priority.takeIf { it != "none" }, recurrenceRule = parsed.recurrenceRule) }
    }
    fun toggle(task: TaskEntity) = mutate { tasksRepository.setCompleted(task.id, !task.done) }
    fun title(task: TaskEntity, text: String) = mutate {
        if (text.isNotBlank()) tasksRepository.setTitle(task.id, text.trim())
    }
    fun notes(task: TaskEntity, text: String) = mutate { tasksRepository.setNotes(task.id, text) }
    fun priority(task: TaskEntity, priority: String) = mutate { tasksRepository.setPriority(task.id, priority) }
    fun due(task: TaskEntity, due: Instant?) = mutate { tasksRepository.setDueDate(task.id, due) }
    fun remind(task: TaskEntity, at: Instant?) = mutate { tasksRepository.setReminder(task.id, at) }
    fun recurrence(task: TaskEntity, rule: String?) = mutate { tasksRepository.setRecurrence(task.id, rule) }
    fun assign(task: TaskEntity, member: MemberDto?) = mutate {
        tasksRepository.setAssignees(task.id, listOfNotNull(member))
    }
    fun tag(task: TaskEntity, tag: TagEntity) = mutate {
        if (tag.id in task.tagIds) tasksRepository.removeTag(task.id, tag.id, tag.name)
        else tasksRepository.addTag(task.id, tag)
    }
    fun createTag(task: TaskEntity, name: String) = mutate {
        if (name.isNotBlank()) tasksRepository.addTag(task.id, listsRepository.createTag(name.trim()))
    }
    fun invalidDate() { error.value = AppStrings.get(context, R.string.wear_invalid_date) }
    fun addSubtask(task: TaskEntity, title: String) = mutate {
        if (title.isNotBlank()) tasksRepository.createTask(task.listId, title.trim(), parentId = task.id)
    }
    fun delete(task: TaskEntity, onDeleted: () -> Unit) = mutate(onDeleted) { tasksRepository.deleteTask(task.id) }
    fun createList(name: String, onCreated: (String) -> Unit) = mutate {
        if (name.isNotBlank()) onCreated(listsRepository.createList(name.trim()).id)
    }
    fun renameList(list: ListEntity, name: String) = mutate {
        if (name.isNotBlank()) listsRepository.renameList(list.id, name.trim())
    }
    // same order as the phone, positions follow the visible lists
    fun move(list: ListEntity, step: Int) = mutate {
        val ids = lists.value.filterNot { it.isInbox }.map { it.id }.toMutableList()
        val from = ids.indexOf(list.id)
        val to = from + step
        if (from >= 0 && to in ids.indices) {
            ids.add(to, ids.removeAt(from))
            listsRepository.reorder(ids)
        }
    }
    fun color(list: ListEntity, color: String) = mutate { listsRepository.setListColor(list.id, color) }
    fun loadMembers(id: String) = mutate { members.value = listsRepository.members(id) }
    fun invite(list: ListEntity, email: String, role: String) = mutate {
        members.value = listsRepository.inviteMember(list.id, email, role)
    }
    fun memberRole(list: ListEntity, member: MemberDto, role: String) = mutate {
        members.value = listsRepository.updateMemberRole(list.id, member.id, role)
    }
    fun removeMember(list: ListEntity, member: MemberDto) = mutate {
        members.value = listsRepository.removeMember(list.id, member.id)
    }
    fun deleteList(list: ListEntity, onDeleted: () -> Unit) = mutate(onDeleted) {
        if (list.ownerId == userId || list.myRole == "owner") listsRepository.deleteList(list.id)
        else listsRepository.leaveList(list.id, userId)
    }
}
