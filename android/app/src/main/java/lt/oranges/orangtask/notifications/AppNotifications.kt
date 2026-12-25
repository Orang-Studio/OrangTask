package lt.oranges.orangtask.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import lt.oranges.orangtask.MainActivity
import lt.oranges.orangtask.R
import lt.oranges.orangtask.core.i18n.AppStrings

object AppNotifications {
    const val CHANNEL_ID = "orangtask_reminders"

    // separate since a channel can not gain vibration later
    private const val REMINDER_CHANNEL_ID = "orangtask_exact_reminders"

    // sound can not change later either so alarm volume is a channel too
    private const val LOUD_CHANNEL_ID = "orangtask_alarm_reminders"
    private const val PREFS = "orangtask_alarms"
    private const val ALARM_VOLUME = "alarm_volume"
    private const val TOLD_SILENT = "told_silent"

    const val ACTION_DONE = "lt.oranges.orangtask.action.MARK_DONE"
    const val ACTION_SNOOZE = "lt.oranges.orangtask.action.SNOOZE"
    const val EXTRA_TASK_ID = "task_id"
    const val EXTRA_NOTIF_ID = "notif_id"
    const val EXTRA_TITLE = "title"
    const val EXTRA_TYPE = "type"

    private val TASK_TYPES = setOf("task_due_soon", "task_assigned", "task_completed_by", "task_reminder")

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val mgr = context.getSystemService(NotificationManager::class.java) ?: return
        // an existing channel only takes the new name, so it follows the app language
        mgr.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                AppStrings.get(context, R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = AppStrings.get(context, R.string.notification_channel_description)
            }
        )
    }

    fun alarmVolume(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(ALARM_VOLUME, false)

    fun setAlarmVolume(context: Context, on: Boolean) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(ALARM_VOLUME, on).apply()

    /** True once, when a new reminder could not be shown. */
    fun shouldTellSilent(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (NotificationManagerCompat.from(context).areNotificationsEnabled() || prefs.getBoolean(TOLD_SILENT, false)) return false
        prefs.edit().putBoolean(TOLD_SILENT, true).apply()
        return true
    }

    fun openNotificationSettings(context: Context) {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        runCatching { context.startActivity(intent) }
    }

    fun openReminderSettings(context: Context) {
        val intent = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            .putExtra(Settings.EXTRA_CHANNEL_ID, ensureReminderChannel(context))
        runCatching { context.startActivity(intent) }
    }

    /** The channel exact reminders use now. */
    private fun ensureReminderChannel(context: Context): String {
        val loud = alarmVolume(context)
        val id = if (loud) LOUD_CHANNEL_ID else REMINDER_CHANNEL_ID
        val mgr = context.getSystemService(NotificationManager::class.java) ?: return id
        mgr.createNotificationChannel(
            NotificationChannel(
                id,
                AppStrings.get(context, if (loud) R.string.alarm_reminder_channel else R.string.exact_reminder_channel),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = AppStrings.get(context, R.string.task_reminder_description)
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 400, 200, 400, 200, 400)
                setSound(
                    RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
                    AudioAttributes.Builder()
                        .setUsage(if (loud) AudioAttributes.USAGE_ALARM else AudioAttributes.USAGE_NOTIFICATION_EVENT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
            }
        )
        return id
    }

    fun show(context: Context, type: String, taskId: String?, title: String, body: String) =
        post(context, type, taskId, title, body, choosing = false)

    // android shows three buttons at most so the choices replace the first ones
    fun showSnoozeChoices(context: Context, type: String, taskId: String, title: String) =
        post(context, type, taskId, title, AppStrings.get(context, R.string.notification_action_snooze), choosing = true)

    private fun post(
        context: Context, type: String, taskId: String?, title: String, body: String, choosing: Boolean,
    ) {
        val reminder = type == "task_reminder"
        val channel = if (reminder) ensureReminderChannel(context) else CHANNEL_ID.also { ensureChannel(context) }
        val text = body.ifBlank { if (reminder) AppStrings.get(context, R.string.reminder) else "" }
        val notifId = (taskId ?: title).hashCode()

        val builder = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setSilent(choosing)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(openIntent(context, taskId))

        if (reminder) {
            // new android versions play at alarm volume only in the alarm category
            builder.setCategory(
                if (channel == LOUD_CHANNEL_ID) NotificationCompat.CATEGORY_ALARM else NotificationCompat.CATEGORY_REMINDER,
            )
        }

        if (taskId != null && type in TASK_TYPES) {
            val actions =
                if (choosing) SnoozeChoice.entries.map { it.label to it.action }
                else listOf(
                    R.string.notification_action_mark_done to ACTION_DONE,
                    R.string.notification_action_snooze to ACTION_SNOOZE,
                )
            for ((label, action) in actions) {
                builder.addAction(
                    0, AppStrings.get(context, label), actionIntent(context, action, taskId, notifId, title, type),
                )
            }
        }

        if (canPost(context)) {
            NotificationManagerCompat.from(context).notify(notifId, builder.build())
        }
    }

    private fun canPost(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    private fun openIntent(context: Context, taskId: String?): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (taskId != null) putExtra(EXTRA_TASK_ID, taskId)
        }
        return PendingIntent.getActivity(
            context, taskId.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun actionIntent(
        context: Context, action: String, taskId: String, notifId: Int, title: String, type: String,
    ): PendingIntent {
        val intent = Intent(context, NotificationActionReceiver::class.java).apply {
            this.action = action
            putExtra(EXTRA_TASK_ID, taskId)
            putExtra(EXTRA_NOTIF_ID, notifId)
            putExtra(EXTRA_TITLE, title)
            putExtra(EXTRA_TYPE, type)
        }

        return PendingIntent.getBroadcast(
            context, (action + taskId).hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
