package lt.oranges.orangtask.tasks

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Close
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.LocalOffer
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import lt.oranges.orangtask.core.i18n.tr
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import lt.oranges.orangtask.R
import lt.oranges.orangtask.core.db.TagEntity
import lt.oranges.orangtask.core.db.TaskEntity
import lt.oranges.orangtask.core.network.MemberDto
import lt.oranges.orangtask.ui.components.Avatar
import lt.oranges.orangtask.ui.components.FieldLabel
import lt.oranges.orangtask.ui.components.LIST_COLORS
import lt.oranges.orangtask.ui.components.OrangTextField
import lt.oranges.orangtask.settings.findActivity
import lt.oranges.orangtask.notifications.AppNotifications
import lt.oranges.orangtask.ui.components.PRIORITIES
import lt.oranges.orangtask.ui.components.colorName
import lt.oranges.orangtask.ui.components.isDarkTheme
import lt.oranges.orangtask.ui.components.parseHexColor
import lt.oranges.orangtask.ui.components.priorityColor
import lt.oranges.orangtask.ui.components.priorityLabel
import lt.oranges.orangtask.ui.components.rememberHaptics
import lt.oranges.orangtask.ui.format.formatDueDate
import lt.oranges.orangtask.ui.theme.Ink600
import lt.oranges.orangtask.ui.theme.Ink700
import lt.oranges.orangtask.ui.theme.Ink850
import lt.oranges.orangtask.ui.theme.Orange500
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TaskDetailSheet(
    task: TaskEntity,
    canEdit: Boolean,
    subtasks: List<TaskEntity>,
    tags: List<TagEntity>,
    members: List<MemberDto>,
    viewModel: TaskListViewModel,
) {
    val haptics = rememberHaptics()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scroll = rememberScrollState()
    val dark = isDarkTheme()
    val muted = MaterialTheme.colorScheme.onSurfaceVariant

    // a cancelled question puts the saved text back
    val typedTitle = rememberTypedText(task.title, task.id, viewModel.cancelledEdits)
    val typedNotes = rememberTypedText(task.notes ?: "", task.id, viewModel.cancelledEdits)
    var title by typedTitle::text
    var notes by typedNotes::text
    var newSubtask by rememberSaveable(task.id) { mutableStateOf("") }
    var newTagName by rememberSaveable(task.id) { mutableStateOf("") }
    var showTagPicker by rememberSaveable(task.id) { mutableStateOf(false) }
    var showAssignPicker by remember { mutableStateOf(false) }
    val subtaskDrafts = remember(task.id) { mutableMapOf<String, String>() }
    var pickReminder by remember { mutableStateOf(false) }
    var askExactAlarms by remember { mutableStateOf(false) }
    var tellSilent by remember { mutableStateOf(false) }
    val context = LocalContext.current
    var showDatePicker by remember { mutableStateOf(false) }
    var showTimePicker by remember { mutableStateOf(false) }
    var pendingDayMillis by remember { mutableStateOf<Long?>(null) }

    // subtask order shown while a drag runs and until Room emits the saved order
    var localSubtasks by remember(task.id) { mutableStateOf<List<TaskEntity>?>(null) }
    val shownSubtasks = localSubtasks ?: subtasks
    val subtaskReorder = rememberColumnReorderState(
        onMove = { from, to ->
            val current = (localSubtasks ?: subtasks).toMutableList()
            val fromIndex = current.indexOfFirst { it.id == from }
            val toIndex = current.indexOfFirst { it.id == to }
            if (fromIndex >= 0 && toIndex >= 0) {
                current.add(toIndex, current.removeAt(fromIndex))
                localSubtasks = current
                haptics.tap()
            }
        },
        onDrop = {
            val order = localSubtasks
            if (order == null || order.map { it.id } == subtasks.map { it.id }) {
                localSubtasks = null
            } else {
                viewModel.reorder(order.map { it.id })
            }
        },
    )
    LaunchedEffect(subtasks) {
        if (subtaskReorder.draggingKey == null) localSubtasks = null
    }

    fun commitText() {
        if (!canEdit) return
        if (title.trim() != task.title && title.isNotBlank()) viewModel.setTitle(task.id, title)
        if (notes != (task.notes ?: "")) viewModel.setNotes(task.id, notes)
    }
    // one question covers the typed text too
    LaunchedEffect(viewModel.askScope) { if (viewModel.askScope) commitText() }

    fun commitDrafts() {
        if (!canEdit) return
        commitText()
        subtasks.forEach { subtask ->
            val draft = subtaskDrafts[subtask.id] ?: return@forEach
            if (draft.trim() != subtask.title && draft.isNotBlank()) viewModel.setTitle(subtask.id, draft)
        }
        // a typed subtask is kept even when the sheet closes before Done
        if (newSubtask.isNotBlank()) {
            viewModel.addSubtask(task, newSubtask)
            newSubtask = ""
        }
    }

    // also covers the sheet leaving composition without going through dismiss
    val latestCommit by rememberUpdatedState { commitDrafts() }
    val activity = LocalContext.current.findActivity()
    DisposableEffect(task.id) {
        // a turned phone brings the sheet back with the typed text
        onDispose { if (activity?.isChangingConfigurations != true) latestCommit() }
    }

    fun dismiss() {
        latestCommit()
        viewModel.closeTask()
    }

    ModalBottomSheet(
        onDismissRequest = { dismiss() },
        sheetState = sheetState,
        containerColor = if (dark) Ink850 else Color.White,
    ) {
        // the sheet is its own window with its own focus
        val focusManager = LocalFocusManager.current
        val keyboard = LocalSoftwareKeyboardController.current
        Column(
            modifier = Modifier
                .scrollWhileReordering(subtaskReorder, scroll)
                .verticalScroll(scroll)
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .imePadding(),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {

            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .background(if (task.done) Orange500 else Color.Transparent)
                        .border(1.dp, if (task.done) Orange500 else (if (dark) Ink600 else Color(0xFFD1D5DB)))
                        .alpha(if (canEdit) 1f else 0.4f)
                        .clickable(enabled = canEdit) {
                            haptics.tap()
                            viewModel.toggleComplete(task)
                        }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Icon(
                        Icons.Filled.Check,
                        contentDescription = null,
                        tint = if (task.done) Color.White else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(15.dp),
                    )
                    Text(
                        text = tr(if (task.done) R.string.completed else R.string.complete),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp,
                        color = if (task.done) Color.White else MaterialTheme.colorScheme.onSurface,
                    )
                }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { dismiss() }) {
                    Icon(Icons.Outlined.Close, contentDescription = tr(R.string.close), tint = muted)
                }
            }

            BasicTextField(
                enabled = canEdit,
                value = title,
                onValueChange = { title = it },
                textStyle = MaterialTheme.typography.titleLarge.copy(
                    color = MaterialTheme.colorScheme.onSurface,
                    textDecoration = if (task.done) TextDecoration.LineThrough else null,
                ),
                cursorBrush = SolidColor(Orange500),
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusLost {
                        if (canEdit && title.trim() != task.title && title.isNotBlank()) {
                            viewModel.setTitle(task.id, title)
                        }
                    },
            )

            DetailRow(icon = Icons.Outlined.CalendarMonth) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = task.dueAtMillis?.let { formatDueDate(it) }
                            ?: tr(R.string.add_due_date),
                        fontSize = 14.sp,
                        color = if (task.dueAtMillis != null) MaterialTheme.colorScheme.onSurface else muted,
                        modifier = Modifier
                            .border(1.dp, if (dark) Ink600 else Color(0xFFD1D5DB))
                            .alpha(if (canEdit) 1f else 0.4f)
                            .clickable(enabled = canEdit) { showDatePicker = true }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                    if (task.dueAtMillis != null) {
                        Icon(
                            Icons.Outlined.Schedule,
                            contentDescription = tr(R.string.edit_time),
                            tint = muted,
                            modifier = Modifier
                                .size(18.dp)
                                .clickable {
                                    pendingDayMillis = Instant.ofEpochMilli(task.dueAtMillis)
                                        .atZone(ZoneId.systemDefault())
                                        .toLocalDate()
                                        .toEpochDay() * 86_400_000L
                                    showTimePicker = true
                                },
                        )
                        Icon(
                            Icons.Outlined.Close,
                            contentDescription = tr(R.string.clear_due_date),
                            tint = muted,
                            modifier = Modifier
                                .size(18.dp)
                                .alpha(if (canEdit) 1f else 0.4f)
                                .clickable(enabled = canEdit) { viewModel.setDueDate(task.id, null) },
                        )
                    }
                }
            }

            DetailRow(icon = Icons.Outlined.Notifications) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = task.remindAtMillis?.let { formatDueDate(it) } ?: tr(R.string.add_reminder),
                        fontSize = 14.sp,
                        color = if (task.remindAtMillis != null) MaterialTheme.colorScheme.onSurface else muted,
                        modifier = Modifier
                            .border(1.dp, if (dark) Ink600 else Color(0xFFD1D5DB))
                            .alpha(if (canEdit) 1f else 0.4f)
                            .clickable(enabled = canEdit) { pickReminder = true }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                    if (task.remindAtMillis != null) {
                        Icon(
                            Icons.Outlined.Close,
                            contentDescription = tr(R.string.clear_reminder),
                            tint = muted,
                            modifier = Modifier
                                .size(18.dp)
                                .alpha(if (canEdit) 1f else 0.4f)
                                .clickable(enabled = canEdit) { viewModel.setReminder(task.id, null) },
                        )
                    }
                }
            }

            DetailRow(icon = Icons.Outlined.Flag) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.selectableGroup(),
                ) {
                    PRIORITIES.forEach { p ->
                        val selected = task.priority == p
                        Text(
                            text = priorityLabel(p),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = when {
                                selected && p != "none" -> priorityColor(p)
                                else -> MaterialTheme.colorScheme.onSurface
                            },
                            modifier = Modifier
                                .background(
                                    if (selected) (if (dark) Ink700 else Color(0xFFFFF7ED))
                                    else Color.Transparent
                                )
                                .border(1.dp, if (selected) Orange500 else (if (dark) Ink600 else Color(0xFFD1D5DB)))
                                .alpha(if (canEdit) 1f else 0.4f)
                                .selectable(selected = selected, enabled = canEdit, role = Role.RadioButton) {
                                    haptics.tap()
                                    if (!selected) viewModel.setPriority(task.id, p)
                                }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                        )
                    }
                }
            }

            DetailRow(icon = Icons.Outlined.Palette, alignTop = true) {
                // an assistant can set a colour that is not in the row
                val colors = listOf(null) + LIST_COLORS + listOfNotNull(task.color?.takeUnless { it in LIST_COLORS })
                FlowRow(maxItemsInEachRow = 5, modifier = Modifier.offset(x = (-9).dp).selectableGroup()) {
                    colors.forEach { hex ->
                        val selected = task.color == hex
                        val label = if (hex == null) tr(R.string.no_color) else colorName(hex)
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(48.dp)
                                .alpha(if (canEdit) 1f else 0.4f)
                                .selectable(selected = selected, enabled = canEdit, role = Role.RadioButton) {
                                    haptics.tap()
                                    if (!selected) viewModel.setColor(task.id, hex)
                                }
                                .semantics { contentDescription = label },
                        ) {
                            if (selected) Box(Modifier.size(38.dp).border(2.dp, muted, CircleShape))
                            if (hex == null) Icon(Icons.Outlined.Block, contentDescription = null, tint = muted, modifier = Modifier.size(28.dp))
                            else Box(Modifier.size(28.dp).background(parseHexColor(hex, Orange500), CircleShape))
                        }
                    }
                }
            }

            if (members.size > 1) {
                val ids = task.assigneeIds
                val assignees = members.filter { it.id in ids }
                val everyone = assignees.size == members.size
                // keep the member order so the first one assigned_to is stable
                fun assign(next: Set<String>) = viewModel.setAssignees(task.id, members.filter { it.id in next })
                DetailRow(icon = Icons.Outlined.Person) {
                    Box {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier
                                .border(1.dp, if (dark) Ink600 else Color(0xFFD1D5DB))
                                .alpha(if (canEdit) 1f else 0.4f)
                                .clickable(enabled = canEdit) { showAssignPicker = true }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                        ) {
                            if (assignees.isNotEmpty()) {
                                assignees.take(3).forEach { Avatar(name = it.name, url = it.avatarUrl, size = 20.dp) }
                                Text(
                                    if (everyone) tr(R.string.everyone) else assignees.joinToString { it.name },
                                    fontSize = 14.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            } else {
                                Text(tr(R.string.assign_to), fontSize = 14.sp, color = muted)
                            }
                        }
                        DropdownMenu(
                            expanded = canEdit && showAssignPicker,
                            onDismissRequest = { showAssignPicker = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text(tr(R.string.unassigned)) },
                                onClick = {
                                    assign(emptySet())
                                    showAssignPicker = false
                                },
                            )
                            DropdownMenuItem(
                                leadingIcon = { Icon(Icons.Outlined.Group, contentDescription = null, modifier = Modifier.size(20.dp)) },
                                text = { Text(tr(R.string.everyone)) },
                                trailingIcon = {
                                    if (everyone) Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(14.dp))
                                },
                                onClick = {
                                    haptics.tap()
                                    assign(members.map { it.id }.toSet())
                                    showAssignPicker = false
                                },
                            )
                            // toggling a person keeps the menu open so several can be picked
                            members.forEach { member ->
                                val on = member.id in ids
                                DropdownMenuItem(
                                    leadingIcon = { Avatar(name = member.name, url = member.avatarUrl, size = 20.dp) },
                                    text = { Text(member.name) },
                                    trailingIcon = {
                                        if (on) Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(14.dp))
                                    },
                                    onClick = {
                                        haptics.tap()
                                        assign(if (on) ids.toSet() - member.id else ids.toSet() + member.id)
                                    },
                                )
                            }
                        }
                    }
                }
            }

            DetailRow(icon = Icons.Outlined.LocalOffer, alignTop = true) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        task.tagIds.forEachIndexed { index, tagId ->
                            val tagName = task.tagNames.getOrNull(index)
                                ?: tags.find { it.id == tagId }?.name
                                ?: return@forEachIndexed
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier
                                    .background(if (dark) Color(0xFF431407) else Color(0xFFFFEDD5))
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                            ) {
                                Text(
                                    tagName,
                                    fontSize = 13.sp,
                                    color = if (dark) Color(0xFFFB923C) else Color(0xFFC2410C),
                                )
                                Icon(
                                    Icons.Outlined.Close,
                                    contentDescription = tr(R.string.remove_tag),
                                    tint = muted,
                                    modifier = Modifier
                                        .size(12.dp)
                                        .alpha(if (canEdit) 1f else 0.4f)
                                        .clickable(enabled = canEdit) {
                                            haptics.tap()
                                            viewModel.removeTag(task.id, tagId, tagName)
                                        },
                                )
                            }
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier
                                .border(1.dp, if (dark) Ink600 else Color(0xFFD1D5DB))
                                .alpha(if (canEdit) 1f else 0.4f)
                                .clickable(enabled = canEdit) { showTagPicker = !showTagPicker }
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Icon(Icons.Outlined.Add, contentDescription = null, tint = muted, modifier = Modifier.size(12.dp))
                            Text(tr(R.string.tag), fontSize = 13.sp, color = muted)
                        }
                    }
                    if (canEdit && showTagPicker) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            tags.filter { it.id !in task.tagIds }.take(6).forEach { tag ->
                                Text(
                                    tag.name,
                                    fontSize = 13.sp,
                                    modifier = Modifier
                                        .background(if (dark) Ink700 else Color(0xFFF3F4F6))
                                        .alpha(if (canEdit) 1f else 0.4f)
                                        .clickable(enabled = canEdit) {
                                            viewModel.addTag(task.id, tag)
                                            showTagPicker = false
                                        }
                                        .padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                            }
                        }
                        OrangTextField(
                            enabled = canEdit,
                            value = newTagName,
                            onValueChange = { newTagName = it },
                            placeholder = tr(R.string.new_tag_placeholder),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = {
                                if (newTagName.isNotBlank()) {
                                    viewModel.createAndAddTag(task.id, newTagName)
                                    newTagName = ""
                                    showTagPicker = false
                                }
                            }),
                        )
                    }
                }
            }

            Column {
                FieldLabel(tr(R.string.notes))
                Spacer(Modifier.height(6.dp))
                OrangTextField(
                    enabled = canEdit,
                    value = notes,
                    onValueChange = { notes = it },
                    placeholder = tr(R.string.add_notes_placeholder),
                    singleLine = false,
                    minHeight = 96.dp,
                    modifier = Modifier.onFocusLost {
                        if (canEdit && notes != (task.notes ?: "")) {
                            viewModel.setNotes(task.id, notes)
                        }
                    },
                )
            }

            DetailRow(icon = Icons.Outlined.Repeat) {
                RecurrenceField(
                    enabled = canEdit,
                    rule = task.recurrenceRule,
                    anchor = task.dueAtMillis
                        ?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate() }
                        ?: LocalDate.now(),
                    onChange = { viewModel.setRecurrence(task.id, it.orEmpty()) },
                )
            }

            Column(Modifier.reorderRows(subtaskReorder)) {
                FieldLabel(tr(R.string.subtasks))
                Spacer(Modifier.height(8.dp))
                subtaskReorder.keys = shownSubtasks.map { it.id }
                shownSubtasks.forEach { subtask ->
                    // keyed so a row keeps its gesture and draft while it moves
                    key(subtask.id) {
                        val dragging = subtaskReorder.draggingKey == subtask.id
                        // one modifier chain whether lifted or not so the rows gesture keeps running when the drag starts
                        Box(
                            modifier = Modifier
                                .zIndex(if (dragging) 1f else 0f)
                                .graphicsLayer {
                                    translationY = if (dragging) subtaskReorder.draggingOffset else 0f
                                }
                                .shadow(if (dragging) 6.dp else 0.dp)
                                .background(if (dragging) (if (dark) Ink850 else Color.White) else Color.Transparent)
                                .then(if (!canEdit) Modifier else Modifier.reorderOnHold(subtaskReorder, subtask.id, onStart = {
                                    haptics.longPress()
                                    // drop the keyboard so the list isnt squeezed while dragging
                                    keyboard?.hide()
                                    focusManager.clearFocus()
                                })),
                        ) {
                            SubtaskRow(
                                subtask = subtask,
                                canEdit = canEdit,
                                onToggle = { viewModel.toggleComplete(subtask) },
                                onRename = { viewModel.setTitle(subtask.id, it) },
                                onDelete = { viewModel.deleteTask(subtask) },
                                onDraftChanged = { subtaskDrafts[subtask.id] = it },
                            )
                        }
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(top = 4.dp),
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = null, tint = muted, modifier = Modifier.size(16.dp))
                    BasicTextField(
                        enabled = canEdit,
                        value = newSubtask,
                        onValueChange = { newSubtask = it },
                        singleLine = false,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                        cursorBrush = SolidColor(Orange500),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = {
                            if (newSubtask.isNotBlank()) {
                                viewModel.addSubtask(task, newSubtask)
                                newSubtask = ""
                            }
                        }),
                        decorationBox = { inner ->
                            Box {
                                if (newSubtask.isEmpty()) {
                                    Text(
                                        tr(R.string.add_subtask_placeholder),
                                        fontSize = 14.sp,
                                        color = muted.copy(alpha = 0.6f),
                                    )
                                }
                                inner()
                            }
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .alpha(if (canEdit) 1f else 0.4f)
                    .clickable(enabled = canEdit) {
                        haptics.error()
                        viewModel.deleteTask(task)
                    }
                    .padding(vertical = 8.dp),
            ) {
                Icon(Icons.Outlined.Delete, contentDescription = null, tint = Color(0xFFEF4444), modifier = Modifier.size(16.dp))
                Text(
                    tr(R.string.delete_task),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = Color(0xFFEF4444),
                )
            }

            Spacer(Modifier.height(8.dp))
        }
    }

    if (canEdit && pickReminder) {
        ReminderPicker(
            initial = task.remindAtMillis ?: task.dueAtMillis,
            onDismiss = { pickReminder = false },
            onPicked = {
                viewModel.setReminder(task.id, it)
                pickReminder = false
                tellSilent = AppNotifications.shouldTellSilent(context)
                askExactAlarms = !tellSilent && !viewModel.canRingExactly()
            },
        )
    }
    if (askExactAlarms) ExactAlarmDialog(onDismiss = { askExactAlarms = false })
    if (tellSilent) SilentReminderDialog(onDismiss = { tellSilent = false })

    if (canEdit && showDatePicker) {
        val dateState = rememberDatePickerState(
            initialSelectedDateMillis = (
                task.dueAtMillis?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate() }
                    ?: LocalDate.now()
                ).toEpochDay() * 86_400_000L,
        )
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    pendingDayMillis = dateState.selectedDateMillis
                    showDatePicker = false
                    if (pendingDayMillis != null) showTimePicker = true
                }) { Text(tr(R.string.next)) }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) { Text(tr(R.string.cancel)) }
            },
        ) {
            WeekStartDatePicker(dateState)
        }
    }

    if (canEdit && showTimePicker) {
        val existing = task.dueAtMillis?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()) }
        val timeState = rememberTimePickerState(
            initialHour = existing?.hour ?: 9,
            initialMinute = existing?.minute ?: 0,
        )
        AlertDialog(
            onDismissRequest = { showTimePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    val dayMillis = pendingDayMillis
                    if (dayMillis != null) {

                        val date = LocalDate.ofEpochDay(dayMillis / 86_400_000L)
                        val due = date.atTime(timeState.hour, timeState.minute)
                            .atZone(ZoneId.systemDefault())
                            .toInstant()
                        viewModel.setDueDate(task.id, due)
                    }
                    showTimePicker = false
                }) { Text(tr(R.string.set)) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        pendingDayMillis?.let { day ->
                            val due = LocalDate.ofEpochDay(day / 86_400_000L)
                                .atStartOfDay(ZoneId.systemDefault())
                                .toInstant()
                            viewModel.setDueDate(task.id, due)
                        }
                        showTimePicker = false
                    }) { Text(tr(R.string.no_time)) }
                    TextButton(onClick = { showTimePicker = false }) { Text(tr(R.string.cancel)) }
                }
            },
            text = { TimePicker(state = timeState) },
        )
    }
}

// a field also reports no focus when it first shows
@Composable
private fun Modifier.onFocusLost(action: () -> Unit): Modifier {
    var focused by remember { mutableStateOf(false) }
    return onFocusChanged { state ->
        if (focused && !state.isFocused) action()
        focused = state.isFocused
    }
}

@Composable
private fun DetailRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    alignTop: Boolean = false,
    content: @Composable () -> Unit,
) {
    Row(
        verticalAlignment = if (alignTop) Alignment.Top else Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .then(if (alignTop) Modifier.padding(top = 8.dp) else Modifier)
                .size(18.dp),
        )
        Box(modifier = Modifier.weight(1f)) { content() }
    }
}

@Composable
internal fun SubtaskRow(
    subtask: TaskEntity,
    canEdit: Boolean,
    onToggle: () -> Unit,
    onRename: (String) -> Unit,
    onDelete: () -> Unit,
    onDraftChanged: (String) -> Unit,
) {
    val haptics = rememberHaptics()
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    var draft by rememberTypedText(subtask.title, subtask.id)::text
    SideEffect { onDraftChanged(draft) }

    fun commit() {
        if (draft.trim() != subtask.title && draft.isNotBlank()) onRename(draft)
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
    ) {
        TaskCheckbox(
            done = subtask.done,
            onClick = {
                haptics.tap()
                onToggle()
            },
            size = 20.dp,
            enabled = canEdit,
        )
        Box(Modifier.weight(1f)) {
            WithoutLongPress {
                BasicTextField(
                    enabled = canEdit,
                    value = draft,
                    onValueChange = { draft = it },
                    singleLine = false,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 14.sp,
                        textDecoration = if (subtask.done) TextDecoration.LineThrough else null,
                        color = if (subtask.done) muted else MaterialTheme.colorScheme.onSurface,
                    ),
                    cursorBrush = SolidColor(Orange500),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { commit() }),
                    decorationBox = { inner ->
                        Box {
                            if (draft.isEmpty()) {
                                Text(
                                    tr(R.string.subtask_title),
                                    fontSize = 14.sp,
                                    color = muted.copy(alpha = 0.6f),
                                )
                            }
                            inner()
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusLost { commit() },
                )
            }
        }
        Icon(
            Icons.Outlined.Delete,
            contentDescription = tr(R.string.delete_subtask),
            tint = muted,
            modifier = Modifier
                .size(16.dp)
                .alpha(if (canEdit) 1f else 0.4f)
                .clickable(enabled = canEdit) {
                    haptics.error()
                    onDelete()
                },
        )
    }
}
