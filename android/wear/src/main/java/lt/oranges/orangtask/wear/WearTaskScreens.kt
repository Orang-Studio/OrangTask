package lt.oranges.orangtask.wear

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.material.*
import lt.oranges.orangtask.R
import lt.oranges.orangtask.core.db.ListEntity
import lt.oranges.orangtask.core.db.TaskEntity
import lt.oranges.orangtask.core.i18n.tr
import lt.oranges.orangtask.ui.components.PRIORITIES
import lt.oranges.orangtask.ui.components.priorityLabel
import lt.oranges.orangtask.ui.format.formatDueDate
import java.time.*

internal fun parseWearDueInput(text: String, zone: ZoneId = ZoneId.systemDefault()): Instant {
    val value = text.trim().replace(' ', 'T')
    val time = if ('T' in value) LocalDateTime.parse(value) else LocalDate.parse(value).atTime(23, 59)
    return time.atZone(zone).toInstant()
}

@Composable
fun WearListsScreen(onBack: () -> Unit, onList: (String) -> Unit, vm: WearTasksViewModel = hiltViewModel()) {
    val allLists by vm.lists.collectAsStateWithLifecycle()
    val lists = allLists.filterNot { it.isInbox }
    val error by vm.error.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val input = rememberWearTextInput()
    LifecycleStartEffect(vm) { vm.refresh(); onStopOrDispose {} }
    key(error) { WearPage(tr(R.string.lists), onBack) {
        item { val label = tr(R.string.wear_new_list)
            WearAction(label, icon = Icons.Default.Add, enabled = !busy) {
                input(label, "") { vm.createList(it, onList) }
            }
        }
        error?.chunked(160)?.forEach { block -> item { WearMessage(block) } }
        if (lists.isEmpty()) item { WearMessage(tr(R.string.create_list_first)) }
        items(lists.size) { index ->
            val list = lists[index]
            WearAction(list.name, if (vm.editable(list)) "${list.taskCount}" else tr(R.string.wear_read_only),
                Icons.Default.Folder) { onList(list.id) }
        }
        item { WearAction(tr(R.string.wear_refresh), icon = Icons.Default.Refresh) { vm.refresh() } }
    } }
}

@Composable
fun WearTaskListScreen(vm: WearTasksViewModel, onMenu: () -> Unit, onBack: () -> Unit,
    onTask: (String, String) -> Unit) {
    val tasks by vm.tasks.collectAsStateWithLifecycle()
    val lists by vm.lists.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val refreshing by vm.refreshing.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    var panel by rememberSaveable { mutableStateOf("tasks") }
    var draft by rememberSaveable { mutableStateOf("") }
    var added by rememberSaveable { mutableStateOf(false) }
    val input = rememberWearTextInput()
    val list = lists.find { it.id == vm.listId }
    val title = list?.name ?: tr(when (vm.kind) {
        "today" -> R.string.today; "upcoming" -> R.string.upcoming
        "overdue" -> R.string.overdue; "assigned" -> R.string.assigned_to_me
        else -> R.string.all_tasks
    })
    LifecycleStartEffect(vm) { vm.refresh(); onStopOrDispose {} }
    BackHandler(panel != "tasks") { panel = "tasks" }
    if (panel == "options" && list != null && !list.isInbox) {
        WearListOptions(vm, list, onBack = { panel = "tasks" }, onDeleted = onBack)
        return
    }
    key(error) { WearPage(title, if (vm.listId != null || vm.kind != "today") onBack else null) {
        item { WearAction(tr(R.string.wear_menu), icon = Icons.Default.Menu, onClick = onMenu) }
        if (vm.listId == null || vm.editable(list)) item {
            val label = tr(R.string.add_task)
            WearAction(label, icon = Icons.Default.Add, enabled = !busy) {
                input(label, draft) { text ->
                    if (text.isNotBlank()) {
                        draft = text
                        // smart views add to the inbox
                        vm.quickAdd(text, list?.id) { added = true; draft = "" }
                    }
                }
            }
        }
        if (added) item { WearAction(tr(R.string.wear_task_added), icon = Icons.Default.Check) { added = false } }
        error?.let { message ->
            message.chunked(160).forEach { block -> item { WearMessage(block) } }
            item { WearAction(tr(R.string.wear_refresh)) { vm.refresh() } }
        }
        if (list != null && !vm.editable(list)) item { WearMessage(tr(R.string.wear_read_only)) }
        if (refreshing && tasks.isEmpty()) item { WearMessage(tr(R.string.loading)) }
        else if (tasks.isEmpty()) item { WearMessage(tr(R.string.no_tasks_yet)) }
        items(tasks.size) { index ->
            val task = tasks[index]
            WearTaskRow(task, enabled = !busy && vm.editable(lists.find { it.id == task.listId }),
                onToggle = { vm.toggle(task) }, onOpen = { onTask(task.listId, task.id) })
        }
        if (list != null && !list.isInbox) item {
            WearAction(tr(R.string.list_options), icon = Icons.Default.Tune) { panel = "options" }
        }
        item { WearAction(tr(R.string.wear_refresh), icon = Icons.Default.Refresh, enabled = !refreshing) { vm.refresh() } }
    } }
}

@Composable
internal fun WearTaskRow(task: TaskEntity, enabled: Boolean, onToggle: () -> Unit, onOpen: () -> Unit) {
    val due = formatDueDate(task.dueAtMillis)
    val subtitle = listOfNotNull(task.priority.takeIf { it != "none" }?.let { priorityLabel(it) },
        task.listName, due.takeIf { it.isNotBlank() }).joinToString(" · ")
    if (!enabled) {
        WearAction(task.title, subtitle.takeIf { it.isNotBlank() }, icon = if (task.done) Icons.Default.Check else null,
            onClick = onOpen)
    } else {
        SplitToggleChip(
            checked = task.done, onCheckedChange = { onToggle() }, onClick = onOpen,
            label = { Text(task.title, maxLines = 3, overflow = TextOverflow.Ellipsis) },
            secondaryLabel = { Text(subtitle, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            toggleControl = { Checkbox(checked = task.done) },
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
        )
    }
}

@Composable
fun WearTaskDetailScreen(vm: WearTasksViewModel, onBack: () -> Unit, onTask: (String, String) -> Unit) {
    val task by vm.task.collectAsStateWithLifecycle()
    val lists by vm.lists.collectAsStateWithLifecycle()
    val subtasks by vm.subtasks.collectAsStateWithLifecycle()
    val tags by vm.tags.collectAsStateWithLifecycle()
    val members by vm.members.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val refreshing by vm.refreshing.collectAsStateWithLifecycle()
    var panel by rememberSaveable { mutableStateOf("detail") }
    val input = rememberWearTextInput()
    LifecycleStartEffect(vm) { vm.refresh(); onStopOrDispose {} }
    BackHandler(panel != "detail") { panel = "detail" }
    val current = task
    if (current == null) {
        WearPage(tr(R.string.wear_task), onBack) {
            item { WearMessage(error ?: tr(if (refreshing) R.string.loading else R.string.wear_task_missing)) }
            item { WearAction(tr(R.string.wear_refresh)) { vm.refresh() } }
        }
        return
    }
    val editable = vm.editable(lists.find { it.id == current.listId })
    val back = { if (panel == "detail") onBack() else panel = "detail" }
    val pageTitle = when (panel) {
        "priority" -> priorityLabel(current.priority)
        "due" -> tr(R.string.wear_due_date)
        "repeat" -> tr(R.string.repeat_title)
        "tags" -> tr(R.string.wear_tags)
        "assign" -> tr(R.string.wear_assignee)
        "delete" -> tr(R.string.delete_task)
        else -> current.title
    }
    key(panel, error) { WearPage(pageTitle, back) {
        error?.let { message ->
            message.chunked(160).forEach { block -> item { WearMessage(block) } }
            item { WearAction(tr(R.string.wear_dismiss)) { vm.error.value = null } }
        }
        if (busy) item { WearMessage(tr(R.string.wear_saving)) }
        when (panel) {
            "priority" -> PRIORITIES.forEach { priority -> item {
                WearAction(priorityLabel(priority), enabled = !busy && editable) { vm.priority(current, priority) }
            } }
            "due" -> {
                listOf(0L to R.string.date_today, 1L to R.string.date_tomorrow, 7L to R.string.wear_next_week).forEach { (days, label) ->
                    item { WearAction(tr(label), enabled = !busy && editable) {
                        vm.due(current, LocalDate.now().plusDays(days).atTime(23, 59).atZone(ZoneId.systemDefault()).toInstant())
                    } }
                }
                item { val label = tr(R.string.wear_custom_date)
                    WearAction(label, tr(R.string.wear_date_hint), enabled = !busy && editable) {
                        input(label, current.dueAtMillis?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDateTime().toString() }.orEmpty()) {
                            runCatching { parseWearDueInput(it) }.onSuccess { vm.due(current, it) }
                                .onFailure { vm.invalidDate() }
                        }
                    }
                }
                item { WearAction(tr(R.string.wear_clear_date), enabled = !busy && editable) { vm.due(current, null) } }
            }
            "repeat" -> {
                if (!current.recurrenceRule.isNullOrBlank()) item { WearMessage(current.recurrenceRule!!) }
                listOf("FREQ=DAILY" to R.string.repeat_daily, "FREQ=WEEKLY" to R.string.repeat_weekly,
                    "FREQ=MONTHLY;BYMONTHDAY=${LocalDate.now().dayOfMonth}" to R.string.repeat_monthly,
                    "FREQ=YEARLY" to R.string.repeat_yearly).forEach { (rule, label) ->
                    item { WearAction(tr(label), enabled = !busy && editable) { vm.recurrence(current, rule) } }
                }
                item { val label = tr(R.string.repeat_custom_rule)
                    WearAction(label, enabled = !busy && editable) { input(label, current.recurrenceRule.orEmpty()) {
                        vm.recurrence(current, it.trim().removePrefix("RRULE:").takeIf(String::isNotBlank))
                    } }
                }
                item { WearAction(tr(R.string.repeat_remove), enabled = !busy && editable) { vm.recurrence(current, null) } }
            }
            "assign" -> {
                item { WearAction(tr(R.string.wear_unassigned), enabled = !busy && editable) { vm.assign(current, null) } }
                items(members.size) { index -> val member = members[index]
                    WearAction(member.name, member.email, enabled = !busy && editable) { vm.assign(current, member) }
                }
            }
            "tags" -> {
                item { val label = tr(R.string.wear_new_tag)
                    WearAction(label, icon = Icons.Default.Add, enabled = !busy && editable) {
                        input(label, "") { vm.createTag(current, it) }
                    }
                }
                items(tags.size) { index -> val tag = tags[index]
                    WearAction(tag.name, icon = if (tag.id in current.tagIds) Icons.Default.Check else Icons.Default.Add,
                        enabled = !busy && editable) { vm.tag(current, tag) }
                }
            }
            "delete" -> {
                item { WearMessage(tr(R.string.wear_delete_task_confirm, current.title)) }
                item { WearAction(tr(R.string.delete), icon = Icons.Default.Delete, enabled = !busy && editable) { vm.delete(current, onBack) } }
                item { WearAction(tr(R.string.cancel)) { panel = "detail" } }
            }
            else -> {
                if (current.title.length > 60) current.title.chunked(80).forEach { block -> item { WearMessage(block) } }
                item { WearAction(tr(if (current.done) R.string.wear_reopen else R.string.complete),
                    icon = Icons.Default.Check, enabled = !busy && editable) { vm.toggle(current) } }
                item { val label = tr(R.string.rename)
                    WearAction(label, enabled = !busy && editable) { input(label, current.title) { vm.title(current, it) } }
                }
                item { val label = tr(R.string.notes)
                    WearAction(label, current.notes?.takeIf(String::isNotBlank), enabled = !busy && editable) {
                        input(label, current.notes.orEmpty()) { vm.notes(current, it) }
                    }
                }
                current.notes?.takeIf(String::isNotBlank)?.chunked(160)?.forEach { block -> item { WearMessage(block) } }
                item { WearAction(tr(R.string.wear_priority), priorityLabel(current.priority), enabled = editable) { panel = "priority" } }
                item { WearAction(tr(R.string.wear_due_date), formatDueDate(current.dueAtMillis), enabled = editable) { panel = "due" } }
                item { val label = tr(R.string.reminder)
                    WearAction(label, current.remindAtMillis?.let { formatDueDate(it) } ?: tr(R.string.wear_date_hint), enabled = editable && !busy) {
                        input(label, current.remindAtMillis?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDateTime().toString() }.orEmpty()) {
                            if (it.isBlank()) vm.remind(current, null)
                            else runCatching { parseWearDueInput(it) }.onSuccess { at -> vm.remind(current, at) }.onFailure { vm.invalidDate() }
                        }
                    }
                }
                item { WearAction(tr(R.string.repeat_title), current.recurrenceRule ?: tr(R.string.repeat_never), enabled = editable) { panel = "repeat" } }
                item { WearAction(tr(R.string.wear_tags), current.tagNames.joinToString(", "), enabled = editable) { panel = "tags" } }
                item { WearAction(tr(R.string.wear_assignee), current.assigneeName ?: tr(R.string.wear_unassigned), enabled = editable && !busy) {
                    vm.loadMembers(current.listId); panel = "assign"
                } }
                item { WearMessage(tr(R.string.subtasks)) }
                items(subtasks.size) { index -> val subtask = subtasks[index]
                    WearTaskRow(subtask, editable && !busy, onToggle = { vm.toggle(subtask) }, onOpen = { onTask(subtask.listId, subtask.id) })
                }
                item { val label = tr(R.string.subtask_title)
                    WearAction(label, icon = Icons.Default.Add, enabled = editable && !busy) {
                        input(label, "") { vm.addSubtask(current, it) }
                    }
                }
                if (!editable) item { WearMessage(tr(R.string.wear_read_only)) }
                item { WearAction(tr(R.string.delete_task), icon = Icons.Default.Delete, enabled = editable && !busy) { panel = "delete" } }
                item { WearAction(tr(R.string.wear_refresh), enabled = !refreshing) { vm.refresh() } }
            }
        }
    } }
}

@Composable
private fun WearListOptions(vm: WearTasksViewModel, list: ListEntity, onBack: () -> Unit, onDeleted: () -> Unit) {
    val members by vm.members.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var panel by rememberSaveable { mutableStateOf("options") }
    val input = rememberWearTextInput()
    val owner = list.ownerId == vm.userId || list.myRole == "owner"
    LaunchedEffect(list.id) { vm.loadMembers(list.id) }
    key(panel, confirmDelete, error) { WearPage(tr(R.string.list_options), onBack) {
        if (error != null) item { WearMessage(error!!) }
        if (panel == "color") {
            items(lt.oranges.orangtask.ui.components.LIST_COLORS.size) { index ->
                val color = lt.oranges.orangtask.ui.components.LIST_COLORS[index]
                val label = listOf(R.string.wear_color_orange, R.string.wear_color_red,
                    R.string.wear_color_yellow, R.string.wear_color_green, R.string.wear_color_blue,
                    R.string.wear_color_purple, R.string.wear_color_pink, R.string.wear_color_gray)[index]
                Chip(label = { Text(tr(label)) },
                    icon = { Icon(Icons.Default.Circle, contentDescription = null,
                        tint = Color(android.graphics.Color.parseColor(color))) },
                    enabled = !busy && owner,
                    onClick = { vm.color(list, color); panel = "options" },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp))
            }
            item { WearAction(tr(R.string.cancel)) { panel = "options" } }
        } else if (confirmDelete) {
            item { WearMessage(tr(if (owner) R.string.delete_list_confirmation else R.string.leave_list_confirmation, list.name)) }
            item { WearAction(tr(if (owner) R.string.delete_list else R.string.leave_shared_list), enabled = !busy) { vm.deleteList(list, onDeleted) } }
            item { WearAction(tr(R.string.cancel)) { confirmDelete = false } }
        } else {
            item { val label = tr(R.string.rename_list)
                WearAction(label, list.name, enabled = !busy && owner) { input(label, list.name) { vm.renameList(list, it) } }
            }
            item { WearAction(tr(R.string.wear_move_up), icon = Icons.Default.ArrowUpward, enabled = !busy) { vm.move(list, -1) } }
            item { WearAction(tr(R.string.wear_move_down), icon = Icons.Default.ArrowDownward, enabled = !busy) { vm.move(list, 1) } }
            item { WearAction(tr(R.string.wear_list_color), enabled = owner) { panel = "color" } }
            item { WearMessage(tr(R.string.share)) }
            item { val label = tr(R.string.invite_by_email)
                WearAction(label, enabled = !busy && owner) { input(label, "") { vm.invite(list, it, "editor") } }
            }
            members.forEach { member ->
                item { WearMessage("${member.name} · ${member.role}") }
                if (owner && member.id != vm.userId && member.role != "owner") {
                    item { WearAction(tr(if (member.role == "editor") R.string.wear_make_viewer else R.string.wear_make_editor), enabled = !busy) {
                        vm.memberRole(list, member, if (member.role == "editor") "viewer" else "editor")
                    } }
                    item { WearAction(tr(R.string.remove_member_description, member.name), enabled = !busy) { vm.removeMember(list, member) } }
                }
            }
            item { WearAction(tr(if (owner) R.string.delete_list else R.string.leave_shared_list), enabled = !busy) { confirmDelete = true } }
        }
    } }
}
