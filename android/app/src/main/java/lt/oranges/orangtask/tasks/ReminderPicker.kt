package lt.oranges.orangtask.tasks

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import lt.oranges.orangtask.R
import lt.oranges.orangtask.notifications.AppNotifications
import lt.oranges.orangtask.core.i18n.tr
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

private const val DAY = 86_400_000L

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReminderPicker(initial: Long?, onDismiss: () -> Unit, onPicked: (Instant) -> Unit) {
    val zone = ZoneId.systemDefault()
    val start = remember {
        initial?.takeIf { it > System.currentTimeMillis() }?.let { Instant.ofEpochMilli(it).atZone(zone) }
            ?: ZonedDateTime.now(zone).plusHours(1).withMinute(0)
    }
    // utc days as the material picker expects
    val dateState = rememberDatePickerState(initialSelectedDateMillis = start.toLocalDate().toEpochDay() * DAY)
    val timeState = rememberTimePickerState(initialHour = start.hour, initialMinute = start.minute)
    var day by remember { mutableStateOf<LocalDate?>(null) }

    val picked = day
    if (picked == null) {
        DatePickerDialog(
            onDismissRequest = onDismiss,
            confirmButton = {
                TextButton(onClick = { day = dateState.selectedDateMillis?.let { LocalDate.ofEpochDay(it / DAY) } }) {
                    Text(tr(R.string.next))
                }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text(tr(R.string.cancel)) } },
        ) {
            WeekStartDatePicker(dateState)
        }
    } else {
        AlertDialog(
            onDismissRequest = onDismiss,
            confirmButton = {
                TextButton(onClick = {
                    onPicked(picked.atTime(timeState.hour, timeState.minute).atZone(zone).toInstant())
                }) { Text(tr(R.string.set)) }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text(tr(R.string.cancel)) } },
            text = { TimePicker(state = timeState) },
        )
    }
}

fun openExactAlarmSettings(context: Context) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
    val app = Uri.parse("package:${context.packageName}")
    runCatching { context.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, app)) }
        .onFailure { runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app)) } }
}

@Composable
internal fun ExactAlarmDialog(onDismiss: () -> Unit) =
    PermissionDialog(R.string.exact_alarm_title, R.string.exact_alarm_message, onDismiss, ::openExactAlarmSettings)

@Composable
internal fun SilentReminderDialog(onDismiss: () -> Unit) =
    PermissionDialog(R.string.notifications_off_title, R.string.notifications_off_message, onDismiss, AppNotifications::openNotificationSettings)

@Composable
private fun PermissionDialog(title: Int, message: Int, onDismiss: () -> Unit, open: (Context) -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr(title)) },
        text = { Text(tr(message)) },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                open(context)
            }) { Text(tr(R.string.open_settings)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr(R.string.not_now)) } },
    )
}
