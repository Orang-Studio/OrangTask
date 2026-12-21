package lt.oranges.orangtask.wear

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.core.content.ContextCompat
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.foundation.lazy.ScalingLazyListScope
import androidx.wear.compose.foundation.lazy.items
import kotlinx.serialization.json.JsonPrimitive
import lt.oranges.orangtask.R
import lt.oranges.orangtask.core.db.isoToMillis
import lt.oranges.orangtask.core.i18n.AppLanguage
import lt.oranges.orangtask.core.i18n.AppStrings
import lt.oranges.orangtask.core.i18n.LocalePreferences
import lt.oranges.orangtask.core.i18n.RemoteI18n
import lt.oranges.orangtask.core.i18n.labelRes
import lt.oranges.orangtask.core.i18n.tr
import lt.oranges.orangtask.core.network.NotificationDto
import lt.oranges.orangtask.core.network.UserDto
import lt.oranges.orangtask.scratchpads.RichText
import lt.oranges.orangtask.ui.format.formatDueDate
import lt.oranges.orangtask.ui.theme.OrangTaskTheme
import lt.oranges.orangtask.ui.theme.ThemeMode

@Composable
fun WearScratchpadsScreen(onBack: () -> Unit) {
    val viewModel: WearExtrasViewModel = hiltViewModel()
    val pads by viewModel.scratchpads.collectAsStateWithLifecycle()
    val loading by viewModel.loading.collectAsStateWithLifecycle()
    val saving by viewModel.saving.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    val saved by viewModel.saved.collectAsStateWithLifecycle()
    val input = rememberWearTextInput()
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var deleteConfirmation by rememberSaveable { mutableStateOf(false) }
    val selected = pads.firstOrNull { it.id == selectedId }
    val context = LocalContext.current
    val editTitle = tr(R.string.scratchpad_title_placeholder)
    val editContent = tr(R.string.wear_edit_note_source)

    fun back() {
        when {
            deleteConfirmation -> deleteConfirmation = false
            selectedId != null -> {
                selectedId = null
                viewModel.clearFeedback()
            }
            else -> onBack()
        }
    }

    BackHandler(enabled = selectedId != null || deleteConfirmation) { back() }
    LaunchedEffect(Unit) { viewModel.refreshScratchpads() }

    key(selectedId, deleteConfirmation, error) { WearPage(
        title = when {
            deleteConfirmation -> tr(R.string.delete_note)
            selected != null -> selected.title.ifBlank { tr(R.string.scratchpads_untitled) }
            else -> tr(R.string.scratchpads)
        },
        onBack = { back() },
    ) {
        feedback(loading, saving, saved, error, viewModel::clearFeedback)
        when {
            deleteConfirmation && selected != null -> {
                item { WearMessage(tr(R.string.delete_note_confirmation, selected.title.ifBlank {
                    AppStrings.get(context, R.string.scratchpads_untitled)
                })) }
                item { WearAction(tr(R.string.delete), icon = Icons.Outlined.Delete, enabled = !saving && !loading) {
                    viewModel.deleteScratchpad(selected.id) {
                        selectedId = null
                        deleteConfirmation = false
                    }
                } }
                item { WearAction(tr(R.string.cancel)) { deleteConfirmation = false } }
            }
            selected != null -> {
                item { WearAction(tr(R.string.wear_note_title), secondary = selected.title,
                    icon = Icons.Outlined.Edit, enabled = !saving && !loading) {
                    input(editTitle, selected.title) { viewModel.renameScratchpad(selected.id, it) }
                } }
                item { WearAction(tr(R.string.edit), secondary = tr(R.string.wear_note_source_hint),
                    icon = Icons.Outlined.Edit, enabled = !saving && !loading) {
                    input(editContent, selected.content) { viewModel.saveScratchpadContent(selected.id, it) }
                } }
                if (selected.content.isBlank()) {
                    item { WearMessage(tr(R.string.scratchpad_empty_note)) }
                } else {
                    // Small blocks can scroll through the widest part of a circular screen.
                    items(wearNoteBlocks(selected.content)) { block ->
                        OrangTaskTheme(mode = ThemeMode.DARK) {
                            RichText(block, Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp))
                        }
                    }
                }
                item { WearAction(tr(R.string.delete_note), icon = Icons.Outlined.Delete, enabled = !saving && !loading) {
                    deleteConfirmation = true
                } }
            }
            else -> {
                item { WearAction(tr(R.string.new_note), icon = Icons.Outlined.Add, enabled = !saving && !loading) {
                    input(editTitle, "") { title ->
                        viewModel.createScratchpad(title) { selectedId = it }
                    }
                } }
                if (!loading && pads.isEmpty() && error == null) {
                    item { WearMessage(tr(R.string.no_scratchpads_yet)) }
                }
                items(pads, key = { it.id }) { pad ->
                    WearAction(pad.title.ifBlank { tr(R.string.scratchpads_untitled) },
                        secondary = pad.content.lineSequence().firstOrNull { it.isNotBlank() }) {
                        viewModel.clearFeedback()
                        selectedId = pad.id
                    }
                }
                item { WearAction(tr(R.string.wear_refresh), icon = Icons.Outlined.Refresh, enabled = !loading && !saving) {
                    viewModel.refreshScratchpads()
                } }
            }
        }
    } }
}

@Composable
fun WearNotificationsScreen(onBack: () -> Unit, onTask: (listId: String, taskId: String) -> Unit) {
    val viewModel: WearExtrasViewModel = hiltViewModel()
    val notifications by viewModel.notifications.collectAsStateWithLifecycle()
    val loading by viewModel.loading.collectAsStateWithLifecycle()
    val saving by viewModel.saving.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    val saved by viewModel.saved.collectAsStateWithLifecycle()
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    val selected = notifications.firstOrNull { it.id == selectedId }

    BackHandler(enabled = selectedId != null) { selectedId = null }
    LaunchedEffect(Unit) { viewModel.refreshNotifications() }

    key(selectedId, error) { WearPage(title = selected?.title ?: tr(R.string.notifications), onBack = {
        if (selectedId != null) selectedId = null else onBack()
    }) {
        feedback(loading, saving, saved, error, viewModel::clearFeedback)
        if (selected != null) {
            selected.body?.takeIf { it.isNotBlank() }?.chunked(160)?.forEach { body -> item { WearMessage(body) } }
            isoToMillis(selected.createdAt)?.let { created -> item { WearMessage(formatDueDate(created)) } }
            if (!selected.read) item {
                WearAction(tr(R.string.wear_mark_read), icon = Icons.Outlined.Check, enabled = !saving && !loading) {
                    viewModel.markRead(selected.id)
                }
            }
            selected.stringMetadata("list_id")?.let { listId ->
                val taskId = selected.stringMetadata("task_id").orEmpty()
                item { WearAction(tr(if (taskId.isEmpty()) R.string.wear_open_list else R.string.wear_open_task)) {
                    onTask(listId, taskId)
                } }
            }
        } else {
            if (notifications.any { !it.read }) item {
                WearAction(tr(R.string.mark_all_read), icon = Icons.Outlined.DoneAll, enabled = !saving && !loading,
                    onClick = viewModel::markAllRead)
            }
            if (!loading && notifications.isEmpty() && error == null) {
                item { WearMessage(tr(R.string.no_notifications)) }
                item { WearMessage(tr(R.string.notifications_caught_up)) }
            }
            items(notifications, key = { it.id }) { notification ->
                WearAction(notification.title,
                    secondary = if (notification.read) notification.body else tr(R.string.wear_unread),
                    icon = if (notification.read) Icons.Outlined.Check else null) {
                    viewModel.clearFeedback()
                    selectedId = notification.id
                    if (!notification.read && !saving && !loading) viewModel.markRead(notification.id)
                }
            }
            item { WearAction(tr(R.string.wear_refresh), icon = Icons.Outlined.Refresh, enabled = !saving && !loading,
                onClick = viewModel::refreshNotifications) }
        }
    } }
}

@Composable
fun WearSettingsScreen(user: UserDto?, onBack: () -> Unit, onOpenPhone: () -> Unit,
    phoneLoginOpening: Boolean = false, phoneLoginOpened: Boolean = false, phoneLoginError: String? = null) {
    val viewModel: WearExtrasViewModel = hiltViewModel()
    val profile by viewModel.profile.collectAsStateWithLifecycle()
    val prefs by viewModel.prefs.collectAsStateWithLifecycle()
    val openingPhone by viewModel.openingPhone.collectAsStateWithLifecycle()
    val phoneOpened by viewModel.phoneOpened.collectAsStateWithLifecycle()
    val loading by viewModel.loading.collectAsStateWithLifecycle()
    val saving by viewModel.saving.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    val saved by viewModel.saved.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val currentUser = profile ?: user
    val input = rememberWearTextInput()
    var section by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable(currentUser?.id) { mutableStateOf(currentUser?.name.orEmpty()) }
    var avatar by rememberSaveable(currentUser?.id) { mutableStateOf(currentUser?.avatarUrl.orEmpty()) }
    var haptics by remember { mutableStateOf(WearHapticPreferences.enabled(context)) }
    var notificationsAllowed by remember { mutableStateOf(watchNotificationsAllowed(context)) }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        notificationsAllowed = it
    }
    val nameLabel = tr(R.string.name)
    val avatarLabel = tr(R.string.avatar_url)
    val languageUpdate by RemoteI18n.updates.collectAsStateWithLifecycle()
    val languages = remember(context, languageUpdate) {
        val builtIn = AppLanguage.entries.filter { it != AppLanguage.SYSTEM }.map { language ->
            language.storageValue to AppStrings.get(context, language.labelRes())
        }
        (builtIn + RemoteI18n.languages().map { it.code to it.endonym }).distinctBy { it.first }
    }
    val title = when (section) {
        "profile" -> tr(R.string.settings_profile)
        "language" -> tr(R.string.language_title)
        "notifications" -> tr(R.string.settings_notifications)
        "appearance" -> tr(R.string.settings_appearance)
        "login" -> tr(R.string.wear_manage_login_on_phone)
        "phone" -> tr(R.string.wear_phone_settings)
        else -> tr(R.string.settings)
    }

    fun openSection(next: String) {
        viewModel.clearFeedback()
        section = next
    }

    BackHandler(enabled = section.isNotEmpty()) {
        section = ""
    }
    LaunchedEffect(section) {
        when (section) {
            "notifications" -> viewModel.loadPreferences()
        }
    }
    LifecycleStartEffect(context) {
        notificationsAllowed = watchNotificationsAllowed(context)
        onStopOrDispose {}
    }
    key(section, error) { WearPage(title, onBack = {
        if (section.isEmpty()) onBack()
        else openSection("")
    }) {
        feedback(loading, saving, saved, error, viewModel::clearFeedback)
        when (section) {
            "profile" -> {
                currentUser?.email?.let { item { WearMessage(it) } }
                item { WearAction(nameLabel, secondary = name, enabled = !saving) {
                    input(nameLabel, name) { name = it; viewModel.clearFeedback() }
                } }
                item { WearAction(avatarLabel, secondary = avatar.ifBlank { tr(R.string.avatar_url_placeholder) }, enabled = !saving) {
                    input(avatarLabel, avatar) { avatar = it; viewModel.clearFeedback() }
                } }
                item { WearAction(tr(R.string.save_profile), enabled = name.isNotBlank() && !saving && !loading) {
                    viewModel.saveProfile(name, avatar)
                } }
                item { WearAction(tr(R.string.wear_manage_login_on_phone)) { openSection("login") } }
            }
            "language" -> {
                item { WearMessage(tr(R.string.language_subtitle)) }
                item { WearAction(tr(R.string.language_system),
                    icon = if (LocalePreferences.getTag(context) == null) Icons.Outlined.Check else null) {
                    LocalePreferences.setSystem(context)
                    RemoteI18n.refreshNow()
                    context.activity()?.recreate()
                } }
                items(languages) { (tag, label) ->
                    WearAction(label, icon = if (LocalePreferences.getTag(context) == tag) Icons.Outlined.Check else null) {
                        LocalePreferences.set(context, tag)
                        RemoteI18n.refreshNow()
                        context.activity()?.recreate()
                    }
                }
            }
            "notifications" -> {
                if (!notificationsAllowed) {
                    item { WearMessage(tr(R.string.wear_watch_notifications_blocked)) }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) item {
                        WearAction(tr(R.string.wear_allow_watch_notifications)) {
                            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    }
                }
                item { val failure = tr(R.string.wear_notification_settings_unavailable)
                    WearAction(tr(R.string.wear_watch_notification_settings)) {
                        try {
                            context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                        } catch (_: ActivityNotFoundException) {
                            viewModel.showError(failure)
                        }
                    }
                }
                notificationTypes.forEach { (type, labelRes) ->
                    val current = prefs?.get(type)
                    if (prefs != null) {
                        item { WearMessage(tr(labelRes)) }
                        item { WearAction(tr(R.string.push),
                            secondary = tr(if (current?.push == true) R.string.enabled else R.string.disabled),
                            icon = if (current?.push == true) Icons.Outlined.Check else null, enabled = !saving && !loading) {
                            viewModel.setChannel(type, push = true, enabled = current?.push != true)
                        } }
                        item { WearAction(tr(R.string.email),
                            secondary = tr(if (current?.email == true) R.string.enabled else R.string.disabled),
                            icon = if (current?.email == true) Icons.Outlined.Check else null, enabled = !saving && !loading) {
                            viewModel.setChannel(type, push = false, enabled = current?.email != true)
                        } }
                    }
                }
                item { WearAction(tr(R.string.wear_refresh), icon = Icons.Outlined.Refresh, enabled = !saving && !loading,
                    onClick = viewModel::loadPreferences) }
            }
            "appearance" -> {
                item { WearMessage(tr(R.string.wear_watch_theme)) }
                item { WearAction(tr(R.string.wear_touch_vibration), secondary = tr(if (haptics) R.string.enabled else R.string.disabled),
                    icon = if (haptics) Icons.Outlined.Check else null) {
                    haptics = !haptics
                    WearHapticPreferences.setEnabled(context, haptics)
                } }
            }
            "login" -> {
                item { WearMessage(tr(R.string.wear_manage_login_hint)) }
                phoneLoginError?.let { item { WearMessage(it) } }
                when {
                    phoneLoginOpening -> item { WearMessage(tr(R.string.wear_pairing_opening_phone)) }
                    phoneLoginOpened -> item { WearMessage(tr(R.string.wear_pairing_phone_opened)) }
                }
                item { WearAction(tr(R.string.wear_pairing_open_phone), enabled = !phoneLoginOpening,
                    onClick = onOpenPhone) }
            }
            "phone" -> {
                item { WearMessage(tr(R.string.wear_phone_settings_hint)) }
                if (openingPhone) item { WearMessage(tr(R.string.wear_opening_phone)) }
                if (phoneOpened) item { WearMessage(tr(R.string.wear_phone_opened)) }
                item { WearAction(tr(R.string.wear_settings_on_phone), enabled = !openingPhone && !saving && !loading,
                    onClick = viewModel::openPhoneSettings) }
            }
            else -> {
                item { WearMessage(currentUser?.name.orEmpty().ifBlank { currentUser?.email.orEmpty() }) }
                item { WearAction(tr(R.string.settings_profile)) { openSection("profile") } }
                item { WearAction(tr(R.string.language_title), secondary = LocalePreferences.label(context, LocalePreferences.getTag(context))) {
                    openSection("language")
                } }
                item { WearAction(tr(R.string.settings_notifications)) { openSection("notifications") } }
                item { WearAction(tr(R.string.settings_appearance)) { openSection("appearance") } }
                item { WearAction(tr(R.string.wear_phone_settings)) { openSection("phone") } }
                item { WearAction(tr(R.string.wear_manage_login_on_phone)) { openSection("login") } }
            }
        }
    } }
}

private fun ScalingLazyListScope.feedback(
    loading: Boolean,
    saving: Boolean,
    saved: Boolean,
    error: String?,
    clear: () -> Unit,
) {
    when {
        saving -> item { WearMessage(tr(R.string.saving)) }
        loading -> item { WearMessage(tr(R.string.loading)) }
        error != null -> {
            error.chunked(160).forEach { block -> item { WearMessage(block) } }
            item { WearAction(tr(R.string.wear_dismiss), onClick = clear) }
        }
        saved -> item { WearMessage(tr(R.string.saved)) }
    }
}

private val notificationTypes = listOf(
    "task_due_soon" to R.string.task_due_soon_label,
    "task_assigned" to R.string.task_assigned_label,
    "list_shared" to R.string.list_shared_label,
    "task_completed_by" to R.string.task_completed_label,
)

private fun NotificationDto.stringMetadata(key: String): String? =
    (metadata?.get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }

private fun Context.activity(): Activity? {
    var current = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return current as? Activity
}

private fun watchNotificationsAllowed(context: Context): Boolean {
    val permission = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    return permission && NotificationManagerCompat.from(context).areNotificationsEnabled()
}

/** Rendering chunks only; editing always receives the exact stored Markdown. */
internal fun wearNoteBlocks(content: String): List<String> {
    val result = mutableListOf<String>()
    val lines = mutableListOf<String>()
    var fence: String? = null
    val ordered = Regex("""^\s*\d+[.)]\s+.*$""")

    fun flush() {
        if (lines.isEmpty()) return
        val body = lines.joinToString("\n")
        result += if (fence == null) body else "$fence\n$body\n```"
        lines.clear()
    }

    content.lineSequence().forEach { line ->
        if (line.trimStart().startsWith("```")) {
            flush()
            fence = if (fence == null) line else null
        } else if (line.isBlank() && fence == null) {
            flush()
        } else {
            // RichText numbers each ordered group from its start, so keep it intact.
            if (fence == null && lines.isNotEmpty() &&
                ordered.matches(lines.first()) != ordered.matches(line)) flush()
            lines += line
            if (lines.size >= 4 && (fence != null || !ordered.matches(lines.first()))) flush()
        }
    }
    flush()
    return result
}
