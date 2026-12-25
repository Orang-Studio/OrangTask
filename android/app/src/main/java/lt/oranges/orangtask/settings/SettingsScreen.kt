package lt.oranges.orangtask.settings

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.IntegrationInstructions
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.PrivacyTip
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material.icons.outlined.Webhook
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import lt.oranges.orangtask.ui.components.OrangSnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.Role
import lt.oranges.orangtask.core.i18n.tr
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.hilt.navigation.compose.hiltViewModel
import kotlinx.coroutines.delay
import lt.oranges.orangtask.BuildConfig
import lt.oranges.orangtask.R
import lt.oranges.orangtask.auth.AppLock
import lt.oranges.orangtask.auth.PinScreen
import lt.oranges.orangtask.auth.canUseBiometrics
import lt.oranges.orangtask.notifications.AppNotifications
import lt.oranges.orangtask.notifications.HAS_PUSH
import lt.oranges.orangtask.tasks.openExactAlarmSettings
import lt.oranges.orangtask.core.network.UserDto
import lt.oranges.orangtask.ui.components.Avatar
import lt.oranges.orangtask.ui.components.BrandButton
import lt.oranges.orangtask.ui.components.FieldLabel
import lt.oranges.orangtask.ui.components.OrangTextField
import lt.oranges.orangtask.ui.components.SurfaceCard
import lt.oranges.orangtask.ui.components.isDarkTheme
import lt.oranges.orangtask.ui.components.rememberHaptics
import lt.oranges.orangtask.ui.format.formatDueDate
import lt.oranges.orangtask.ui.theme.Ink600
import lt.oranges.orangtask.ui.theme.Ink700
import lt.oranges.orangtask.ui.theme.Orange500
import lt.oranges.orangtask.ui.theme.ThemeMode
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale
import lt.oranges.orangtask.tasks.WeekStart

private const val SECTION_PROFILE = "profile"
private const val SECTION_APPEARANCE = "appearance"
private const val SECTION_LANGUAGE = "language"
private const val SECTION_NOTIFICATIONS = "notifications"
private const val SECTION_WEBHOOKS = "webhooks"
private const val SECTION_GITHUB = "github"
private const val SECTION_INTEGRATIONS = "integrations"
private const val SECTION_DATA = "data"

private data class SectionInfo(val key: String, val labelRes: Int, val icon: ImageVector)

private val SECTIONS = listOf(
    SectionInfo(SECTION_PROFILE, R.string.settings_profile, Icons.Outlined.Person),
    SectionInfo(SECTION_APPEARANCE, R.string.settings_appearance, Icons.Outlined.Palette),
    SectionInfo(SECTION_LANGUAGE, R.string.language_title, Icons.Outlined.Language),
    SectionInfo(SECTION_NOTIFICATIONS, R.string.settings_notifications, Icons.Outlined.Notifications),
    SectionInfo(SECTION_WEBHOOKS, R.string.settings_webhooks, Icons.Outlined.Webhook),
    SectionInfo(SECTION_GITHUB, R.string.github_title, Icons.Outlined.Code),
    SectionInfo(SECTION_INTEGRATIONS, R.string.settings_integrations, Icons.Outlined.IntegrationInstructions),
    SectionInfo(SECTION_DATA, R.string.settings_data, Icons.Outlined.Storage),
)

// not a section the row opens the policy in the browser
private val PRIVACY = SectionInfo("privacy", R.string.privacy_policy, Icons.Outlined.PrivacyTip)
private const val PRIVACY_URL = "https://task.oranges.lt/legal"

private fun themeLabelRes(mode: ThemeMode): Int = when (mode) {
    ThemeMode.SYSTEM -> R.string.theme_system
    ThemeMode.LIGHT -> R.string.theme_light
    ThemeMode.DARK -> R.string.theme_dark
}

private data class NotifType(val key: String, val labelRes: Int, val descRes: Int)

private val NOTIF_TYPES = listOf(
    NotifType("task_reminder", R.string.task_reminder_label, R.string.task_reminder_description),
    NotifType("task_due_soon", R.string.task_due_soon_label, R.string.task_due_soon_description),
    NotifType("task_assigned", R.string.task_assigned_label, R.string.task_assigned_description),
    NotifType("list_shared", R.string.list_shared_label, R.string.list_shared_description),
    NotifType("task_completed_by", R.string.task_completed_label, R.string.task_completed_description),
)

@Composable
fun SettingsScreen(
    user: UserDto?,
    onLogout: () -> Unit,
    onUserChanged: () -> Unit = {},
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val haptics = rememberHaptics()
    val dark = isDarkTheme()
    var section by rememberSaveable { mutableStateOf("") }
    val snackbar = remember { SnackbarHostState() }

    BackHandler(enabled = section.isNotEmpty()) { section = "" }

    LaunchedEffect(Unit) {
        viewModel.errors.collect { snackbar.showSnackbar(it) }
    }

    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        AnimatedContent(
            targetState = section,
            transitionSpec = {
                if (targetState.isEmpty()) {
                    slideInHorizontally(animationSpec = tween(260), initialOffsetX = { -it }) togetherWith
                        slideOutHorizontally(animationSpec = tween(260), targetOffsetX = { it })
                } else {
                    slideInHorizontally(animationSpec = tween(260), initialOffsetX = { it }) togetherWith
                        slideOutHorizontally(animationSpec = tween(260), targetOffsetX = { -it })
                }
            },
            modifier = Modifier.fillMaxSize(),
            label = "settings-section",
        ) { visibleSection ->
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                        .padding(horizontal = if (visibleSection.isEmpty()) 16.dp else 4.dp),
                ) {
                    if (visibleSection.isEmpty()) {
                        Icon(Icons.Outlined.Settings, contentDescription = null, tint = Orange500, modifier = Modifier.size(20.dp))
                        Text(tr(R.string.settings_heading), fontSize = 17.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                    } else {
                        IconButton(onClick = { section = "" }) {
                            Icon(
                                Icons.AutoMirrored.Outlined.ArrowBack,
                                contentDescription = tr(R.string.content_description_back),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        val sectionLabelRes = SECTIONS.firstOrNull { it.key == visibleSection }?.labelRes
                        Text(
                            (if (sectionLabelRes == null) "" else tr(sectionLabelRes)).uppercase(),
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp,
                        )
                    }
                }
                HorizontalDivider(color = if (dark) Ink700 else Color(0xFFE5E7EB))

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .imePadding()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                ) {
                    when (visibleSection) {
                        "" -> SettingsIndex(
                            user = user,
                            onOpen = { haptics.tap(); section = it },
                            onLogout = {
                                haptics.tap()
                                onLogout()
                            },
                        )
                        SECTION_PROFILE -> ProfileSection(user, viewModel, onUserChanged)
                        SECTION_APPEARANCE -> AppearanceSection(viewModel)
                        SECTION_LANGUAGE -> LanguageSection()
                        SECTION_NOTIFICATIONS -> Column {
                            NotificationPrefsSection(viewModel)
                            Spacer(Modifier.height(24.dp))
                            ReminderSoundBlock()
                        }

                        SECTION_WEBHOOKS -> WebhooksSection(onError = { viewModel.errors.tryEmit(it) })
                        SECTION_GITHUB -> GithubSection(onError = { viewModel.errors.tryEmit(it) })
                        SECTION_INTEGRATIONS -> IntegrationsSection(onError = { viewModel.errors.tryEmit(it) })
                        SECTION_DATA -> DataSection(user, viewModel, onLogout)
                    }
                }
            }
        }

        OrangSnackbarHost(hostState = snackbar, modifier = Modifier.align(Alignment.BottomCenter).imePadding())
    }
}

@Composable
private fun SettingsIndex(user: UserDto?, onOpen: (String) -> Unit, onLogout: () -> Unit) {
    val dark = isDarkTheme()
    val uriHandler = LocalUriHandler.current
    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        SurfaceCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(16.dp),
            ) {
                Avatar(name = user?.name, url = user?.avatarUrl, size = 48.dp)
                Column {
                    Text(user?.name ?: "", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text(
                        user?.email ?: "",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        Column {
            (SECTIONS + PRIVACY).forEach { info ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { if (info === PRIVACY) uriHandler.openUri(PRIVACY_URL) else onOpen(info.key) }
                        .heightIn(min = 52.dp),
                ) {
                    Icon(
                        info.icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(tr(info.labelRes), fontSize = 15.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                    Icon(
                        Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                    )
                }
                HorizontalDivider(color = if (dark) Ink700 else Color(0xFFF3F4F6))
            }
        }

        BrandButton(
            text = tr(R.string.sign_out),
            secondary = true,
            onClick = onLogout,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun ProfileSection(user: UserDto?, viewModel: SettingsViewModel, onUserChanged: () -> Unit) {
    val haptics = rememberHaptics()
    val dark = isDarkTheme()
    var name by rememberSaveable { mutableStateOf(user?.name ?: "") }
    var avatarUrl by rememberSaveable { mutableStateOf(user?.avatarUrl ?: "") }
    var pinInput by rememberSaveable { mutableStateOf("") }
    var showPinForm by rememberSaveable { mutableStateOf(false) }

    val hasPin = viewModel.hasPin ?: user?.pinEnabled
    var afterPin by remember { mutableStateOf<(() -> Unit)?>(null) }

    LaunchedEffect(Unit) { viewModel.loadPinStatus() }
    LaunchedEffect(viewModel.profileSaved) {
        if (viewModel.profileSaved) {
            delay(2000)
            viewModel.clearProfileSaved()
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Avatar(name = name.ifBlank { user?.name }, url = avatarUrl.ifBlank { null }, size = 56.dp)
            Text(
                user?.email ?: "",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Column {
            FieldLabel(tr(R.string.name))
            Spacer(Modifier.height(6.dp))
            OrangTextField(value = name, onValueChange = { name = it })
        }
        Column {
            FieldLabel(tr(R.string.avatar_url))
            Spacer(Modifier.height(6.dp))
            OrangTextField(
                value = avatarUrl,
                onValueChange = { avatarUrl = it },
                placeholder = tr(R.string.avatar_url_placeholder),
            )
        }
        BrandButton(
            text = when {
                viewModel.profileSaving -> tr(R.string.saving)
                viewModel.profileSaved -> tr(R.string.saved)
                else -> tr(R.string.save_profile)
            },
            enabled = !viewModel.profileSaving && name.isNotBlank(),
            onClick = {
                haptics.tap()
                viewModel.saveProfile(name, avatarUrl) { onUserChanged() }
            },
        )

        HorizontalDivider(color = if (dark) Ink700 else Color(0xFFE5E7EB))

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr(R.string.app_pin), fontSize = 14.sp, fontWeight = FontWeight.Medium)
                if (hasPin == true) {
                    Text(
                        tr(R.string.enabled),
                        fontSize = 10.sp,
                        color = Color(0xFF22C55E),
                        modifier = Modifier
                            .background(if (dark) Color(0xFF052E16) else Color(0xFFDCFCE7))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
            Text(
                tr(R.string.pin_description),
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            when (hasPin) {
                null -> Text(tr(R.string.checking), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                true -> {
                    LockSettings(viewModel.lock) { afterPin = it }
                    BrandButton(text = tr(R.string.remove_pin), secondary = true, onClick = {
                        haptics.tap()
                        afterPin = viewModel::removePin
                    })
                }
                false -> if (showPinForm) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OrangTextField(
                            value = pinInput,
                            onValueChange = { pinInput = it.filter(Char::isDigit).take(6) },
                            placeholder = tr(R.string.pin_digits_placeholder),
                            isPassword = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                            modifier = Modifier.weight(1f),
                        )
                        BrandButton(
                            text = tr(R.string.set_pin),
                            enabled = pinInput.length in 4..6,
                            onClick = {
                                haptics.tap()
                                viewModel.setPin(pinInput)
                                pinInput = ""
                                showPinForm = false
                            },
                        )
                    }
                } else {
                    BrandButton(text = tr(R.string.set_up_pin), secondary = true, onClick = {
                        haptics.tap()
                        showPinForm = true
                    })
                }
            }
        }
    }

    afterPin?.let { action ->
        Dialog(
            onDismissRequest = { afterPin = null },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            PinScreen(
                onLeave = { afterPin = null },
                onUnlocked = { afterPin = null; action() },
                confirming = true,
            )
        }
    }
}

private const val MINUTE = 60_000L
private const val HOUR = 60 * MINUTE

@Composable
private fun LockSettings(lock: AppLock, askPin: (() -> Unit) -> Unit) {
    val haptics = rememberHaptics()
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    val saved = lock.lockAfter
    val units = listOf(24 * HOUR to tr(R.string.days), HOUR to tr(R.string.hours), MINUTE to tr(R.string.minutes))
    var unit by rememberSaveable(saved) { mutableStateOf(units.firstOrNull { saved > 0 && saved % it.first == 0L }?.first ?: MINUTE) }
    var amount by rememberSaveable(saved) { mutableStateOf(if (saved == 0L) "" else (saved / unit).toString()) }
    val typed = amount.toLongOrNull()?.times(unit)

    fun change(millis: Long) {
        // whoever holds the open phone for a minute must not weaken the lock
        if (millis > saved) askPin { lock.changeLockAfter(millis) } else lock.changeLockAfter(millis)
    }

    fun apply() {
        haptics.tap()
        keyboard?.hide()
        if (typed != null && typed != saved) change(typed)
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 8.dp)) {
        FieldLabel(tr(R.string.lock_after_leaving))
        ChoiceRow(
            listOf(0L to tr(R.string.right_away), 10 * MINUTE to tr(R.string.ten_minutes), HOUR to tr(R.string.one_hour)),
            saved,
            ::change,
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(top = 4.dp),
        ) {
            OrangTextField(
                value = amount,
                onValueChange = { amount = it.filter(Char::isDigit).take(4) },
                placeholder = "0",
                centered = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { apply() }),
                modifier = Modifier.width(72.dp),
            )
            ChoiceRow(units.reversed(), unit) { unit = it }
        }
        if (typed != null && typed != saved) {
            BrandButton(text = tr(R.string.set), onClick = ::apply)
        }
        if (remember { canUseBiometrics(context) }) Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .toggleable(lock.biometrics, role = Role.Switch) {
                    haptics.tap()
                    if (it) askPin { lock.changeBiometrics(true) } else lock.changeBiometrics(false)
                }
                .height(56.dp),
        ) {
            Text(tr(R.string.fingerprint_or_face), fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            Switch(
                checked = lock.biometrics,
                onCheckedChange = null,
                colors = SwitchDefaults.colors(checkedTrackColor = Orange500),
            )
        }
    }
}

private fun dayLabel(day: DayOfWeek): String {
    val locale = Locale.getDefault()
    return day.getDisplayName(TextStyle.FULL_STANDALONE, locale).replaceFirstChar { it.titlecase(locale) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> ChoiceRow(options: List<Pair<T, String>>, current: T, onSelect: (T) -> Unit) {
    val haptics = rememberHaptics()
    val dark = isDarkTheme()
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        options.forEach { (value, label) ->
            val selected = value == current
            Text(
                text = label,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = if (selected) Orange500 else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .border(1.dp, if (selected) Orange500 else (if (dark) Ink600 else Color(0xFFD1D5DB)))
                    .clickable {
                        haptics.tap()
                        onSelect(value)
                    }
                    .padding(horizontal = 14.dp, vertical = 9.dp),
            )
        }
    }
}

@Composable
private fun AppearanceSection(viewModel: SettingsViewModel) {
    val context = LocalContext.current
    val dark = isDarkTheme()
    Column {
        FieldLabel(tr(R.string.theme))
        Spacer(Modifier.height(8.dp))
        ChoiceRow(
            ThemeMode.entries.map { it to tr(themeLabelRes(it)) },
            viewModel.themePrefs.mode,
            viewModel.themePrefs::setMode,
        )
        Spacer(Modifier.height(24.dp))
        FieldLabel(tr(R.string.week_start))
        Spacer(Modifier.height(8.dp))
        ChoiceRow(
            WeekStart.entries.map { it to (it.day?.let(::dayLabel) ?: tr(R.string.week_start_auto)) },
            WeekStart.current,
        ) { WeekStart.set(context, it) }
        Spacer(Modifier.height(24.dp))
        HorizontalDivider(color = if (dark) Ink700 else Color(0xFFE5E7EB))
        Spacer(Modifier.height(12.dp))
        FieldLabel(tr(R.string.about_title))
        Spacer(Modifier.height(6.dp))
        Text(
            tr(R.string.about_version, BuildConfig.VERSION_NAME),
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NotificationPrefsSection(viewModel: SettingsViewModel) {
    val haptics = rememberHaptics()
    val dark = isDarkTheme()

    LaunchedEffect(Unit) { viewModel.loadPrefs() }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            tr(R.string.notification_delivery_description),
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        val prefs = viewModel.prefs
        if (prefs == null) {
            Text(tr(R.string.loading), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@Column
        }

        FlowRow(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth().padding(bottom = 2.dp)) {
            FieldLabel(tr(R.string.notify_me_about), modifier = Modifier.padding(end = 8.dp))
            Row {
                FieldLabel(tr(R.string.push), modifier = Modifier.padding(end = 26.dp))
                FieldLabel(tr(R.string.email))
            }
        }
        HorizontalDivider(color = if (dark) Ink700 else Color(0xFFE5E7EB))

        if (!viewModel.canRingExactly()) {
            val context = LocalContext.current
            Text(tr(R.string.exact_alarm_message), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick = { openExactAlarmSettings(context) }) { Text(tr(R.string.open_settings)) }
        }

        NOTIF_TYPES.forEach { type ->
            val pref = prefs[type.key]
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(tr(type.labelRes), fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text(tr(type.descRes), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                // without push only the alarm on this phone is left
                if (!HAS_PUSH && type.key != "task_reminder") Spacer(Modifier.width(52.dp)) else Switch(
                    checked = pref?.push == true,
                    onCheckedChange = {
                        haptics.tap()
                        viewModel.setChannel(type.key, "push", it)
                    },
                    colors = SwitchDefaults.colors(checkedTrackColor = Orange500),
                )
                Switch(
                    checked = pref?.email == true,
                    onCheckedChange = {
                        haptics.tap()
                        viewModel.setChannel(type.key, "email", it)
                    },
                    colors = SwitchDefaults.colors(checkedTrackColor = Orange500),
                )
            }
        }
    }
}

@Composable
private fun ReminderSoundBlock() {
    val haptics = rememberHaptics()
    val context = LocalContext.current
    var alarmVolume by remember { mutableStateOf(AppNotifications.alarmVolume(context)) }

    fun setAlarmVolume(on: Boolean) {
        haptics.tap()
        AppNotifications.setAlarmVolume(context, on)
        alarmVolume = on
    }

    Column {
        FieldLabel(tr(R.string.exact_reminder_channel))
        Spacer(Modifier.height(6.dp))
        HorizontalDivider(color = if (isDarkTheme()) Ink700 else Color(0xFFE5E7EB))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .toggleable(alarmVolume, role = Role.Switch, onValueChange = ::setAlarmVolume)
                .heightIn(min = 56.dp),
        ) {
            Text(tr(R.string.alarm_volume), fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            Switch(
                checked = alarmVolume,
                onCheckedChange = null,
                colors = SwitchDefaults.colors(checkedTrackColor = Orange500),
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clickable {
                    haptics.tap()
                    AppNotifications.openReminderSettings(context)
                }
                .heightIn(min = 52.dp),
        ) {
            Text(tr(R.string.sound_and_vibration), fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            Icon(
                Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
            )
        }
    }
}

@Composable
private fun DataSection(user: UserDto?, viewModel: SettingsViewModel, onLogout: () -> Unit) {
    val haptics = rememberHaptics()
    val dark = isDarkTheme()
    val context = LocalContext.current
    val exportChooserTitle = tr(R.string.export_orangtask_data)

    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(tr(R.string.export_your_data), fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(
                tr(R.string.export_data_description),
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            BrandButton(
                text = if (viewModel.exporting) tr(R.string.exporting) else tr(R.string.export_json),
                secondary = true,
                enabled = !viewModel.exporting,
                onClick = {
                    haptics.tap()
                    viewModel.export { file ->
                        val uri = FileProvider.getUriForFile(
                            context, "${context.packageName}.fileprovider", file,
                        )
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "application/json"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(send, exportChooserTitle))
                    }
                },
            )
        }

        HorizontalDivider(color = if (dark) Ink700 else Color(0xFFE5E7EB))

        JsonImportBlock(viewModel)

        HorizontalDivider(color = if (dark) Ink700 else Color(0xFFE5E7EB))

        BackupBlock(viewModel.backup)

        HorizontalDivider(color = if (dark) Ink700 else Color(0xFFE5E7EB))

        KeepImportBlock(viewModel)

        HorizontalDivider(color = if (dark) Ink700 else Color(0xFFE5E7EB))

        DeleteAccountBlock(user, viewModel, onLogout)
    }
}

@Composable
private fun JsonImportBlock(viewModel: SettingsViewModel) {
    val haptics = rememberHaptics()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importJson(uri)
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(tr(R.string.import_data), fontSize = 14.sp, fontWeight = FontWeight.Medium)
        Text(
            tr(R.string.import_data_description),
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        BrandButton(
            text = if (viewModel.jsonImporting) tr(R.string.importing) else tr(R.string.import_json),
            icon = Icons.Outlined.Upload,
            secondary = true,
            enabled = !viewModel.jsonImporting,
            onClick = {
                haptics.tap()
                // some file apps do not know the json type
                picker.launch(arrayOf("application/json", "text/*", "application/octet-stream"))
            },
        )
        viewModel.jsonResult?.let { Text(it, fontSize = 13.sp, color = Color(0xFF22C55E)) }
        viewModel.jsonError?.let { Text(it, fontSize = 13.sp, color = Color(0xFFEF4444)) }
    }
}

@Composable
private fun BackupBlock(backup: AutoBackup) {
    val stored by backup.states.collectAsState()
    val state = remember(stored) { backup.mine(stored) }
    var picking by rememberSaveable { mutableStateOf(BackupEvery.DAILY) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) backup.setFolder(uri, picking)
    }
    fun pick(every: BackupEvery) {
        picking = every
        picker.launch(null)
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(tr(R.string.auto_backup), fontSize = 14.sp, fontWeight = FontWeight.Medium)
        Text(
            tr(R.string.auto_backup_description, KEEP_BACKUPS),
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        ChoiceRow(
            listOf(
                BackupEvery.OFF to tr(R.string.auto_backup_off),
                BackupEvery.DAILY to tr(R.string.repeat_daily),
                BackupEvery.WEEKLY to tr(R.string.repeat_weekly),
            ),
            state.every,
        ) { if (it == BackupEvery.OFF || state.folder != null) backup.setEvery(it) else pick(it) }

        if (state.every != BackupEvery.OFF) {
            if (state.folderName.isNotEmpty()) Text(tr(R.string.backup_folder, state.folderName), fontSize = 13.sp)
            state.lastAt?.let { Text(tr(R.string.last_backup, formatDueDate(it)), fontSize = 13.sp) }
            state.problem?.let {
                val reason = when (it) {
                    BackupProblem.FOLDER -> R.string.backup_folder_error
                    BackupProblem.NETWORK -> R.string.network_error
                    BackupProblem.SERVER -> R.string.something_went_wrong
                }
                Text(tr(R.string.backup_failed, tr(reason)), fontSize = 13.sp, color = Color(0xFFEF4444))
            }
            BrandButton(text = tr(R.string.change_folder), secondary = true, onClick = { pick(state.every) })
        }
    }
}

@Composable
private fun KeepImportBlock(viewModel: SettingsViewModel) {
    val haptics = rememberHaptics()
    val googleKeep = tr(R.string.google_keep)
    var listName by rememberSaveable { mutableStateOf(googleKeep) }
    var includeArchived by rememberSaveable { mutableStateOf(true) }
    var includeTrashed by rememberSaveable { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.parseKeepZip(uri)
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(tr(R.string.import_from_google_keep), fontSize = 14.sp, fontWeight = FontWeight.Medium)
        Text(
            tr(R.string.import_google_keep_description),
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        BrandButton(
            text = if (viewModel.keepParsing) tr(R.string.reading_zip) else tr(R.string.choose_takeout_zip),
            icon = Icons.Outlined.Upload,
            secondary = true,
            enabled = !viewModel.keepParsing && !viewModel.keepImporting,
            onClick = {
                haptics.tap()
                picker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
            },
        )

        if (viewModel.keepNotes.isNotEmpty()) {
            SurfaceCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(12.dp),
                ) {
                    Text(
                        pluralStringResource(
                            R.plurals.keep_notes_ready,
                            viewModel.keepNotes.size,
                            viewModel.keepNotes.size,
                        ),
                        fontSize = 13.sp,
                    )
                    Column {
                        FieldLabel(tr(R.string.import_into_list))
                        Spacer(Modifier.height(4.dp))
                        OrangTextField(
                            value = listName,
                            onValueChange = { listName = it },
                            placeholder = googleKeep,
                        )
                    }
                    CheckboxRow(tr(R.string.include_archived_notes), includeArchived) { includeArchived = it }
                    CheckboxRow(tr(R.string.include_trashed_notes), includeTrashed) { includeTrashed = it }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        BrandButton(
                            text = if (viewModel.keepImporting) {
                                tr(R.string.importing)
                            } else {
                                pluralStringResource(R.plurals.import_notes, viewModel.keepNotes.size, viewModel.keepNotes.size)
                            },
                            enabled = !viewModel.keepImporting,
                            onClick = {
                                haptics.tap()
                                viewModel.runKeepImport(listName, includeArchived, includeTrashed)
                            },
                            modifier = Modifier.weight(1f),
                        )
                        BrandButton(text = tr(R.string.cancel), secondary = true, onClick = { viewModel.clearKeepSelection() })
                    }
                }
            }
        }

        viewModel.keepResult?.let {
            Text(it, fontSize = 13.sp, color = Color(0xFF22C55E))
        }
        viewModel.keepError?.let {
            Text(it, fontSize = 13.sp, color = Color(0xFFEF4444))
        }
    }
}

@Composable
private fun CheckboxRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.clickable { onChange(!checked) },
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = onChange,
            colors = CheckboxDefaults.colors(checkedColor = Orange500),
        )
        Text(label, fontSize = 13.sp)
    }
}

@Composable
private fun DeleteAccountBlock(user: UserDto?, viewModel: SettingsViewModel, onLogout: () -> Unit) {
    val haptics = rememberHaptics()
    var showConfirm by remember { mutableStateOf(false) }
    var confirmEmail by remember { mutableStateOf("") }
    val matches = confirmEmail.trim().equals(user?.email ?: "", ignoreCase = true)

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(tr(R.string.delete_account), fontSize = 14.sp, fontWeight = FontWeight.Medium, color = Color(0xFFEF4444))
        Text(
            tr(R.string.delete_account_description),
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        BrandButton(text = tr(R.string.delete_account), secondary = true, onClick = {
            haptics.error()
            confirmEmail = ""
            showConfirm = true
        })
    }

    if (showConfirm) {
        AlertDialog(
            onDismissRequest = { if (!viewModel.deletingAccount) showConfirm = false },
            title = { Text(tr(R.string.delete_account)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        tr(
                            R.string.type_email_to_confirm,
                            user?.email ?: tr(R.string.your_email),
                        )
                    )
                    OrangTextField(
                        value = confirmEmail,
                        onValueChange = { confirmEmail = it },
                        placeholder = user?.email ?: "",
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = matches && !viewModel.deletingAccount,
                    onClick = {
                        haptics.error()
                        viewModel.deleteAccount(confirmEmail) {
                            showConfirm = false
                            onLogout()
                        }
                    },
                ) {
                    Text(
                        if (viewModel.deletingAccount) tr(R.string.deleting) else tr(R.string.delete_forever),
                        color = if (matches) Color(0xFFEF4444) else Color(0xFFEF4444).copy(alpha = 0.4f),
                    )
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !viewModel.deletingAccount,
                    onClick = { showConfirm = false },
                ) { Text(tr(R.string.cancel)) }
            },
        )
    }
}
