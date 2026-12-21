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

    const val ACTION_DONE = "lt.oranges.orangtask.action.MARK_DONE"
    const val ACTION_SNOOZE = "lt.oranges.orangtask.action.SNOOZE"
    const val ACTION_SNOOZE_REMINDER = "lt.oranges.orangtask.action.SNOOZE_REMINDER"
    const val EXTRA_TASK_ID = "task_id"
    const val EXTRA_NOTIF_ID = "notif_id"

    private val TASK_TYPES = setOf("task_due_soon", "task_assigned", "task_completed_by", "task_reminder")

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val mgr = context.getSystemService(NotificationManager::class.java) ?: return
        if (mgr.getNotificationChannel(CHANNEL_ID) != null) return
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

    private fun ensureReminderChannel(context: Context) {
        val mgr = context.getSystemService(NotificationManager::class.java) ?: return
        if (mgr.getNotificationChannel(REMINDER_CHANNEL_ID) != null) return
        mgr.createNotificationChannel(
            NotificationChannel(
                REMINDER_CHANNEL_ID,
                AppStrings.get(context, R.string.exact_reminder_channel),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = AppStrings.get(context, R.string.task_reminder_description)
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 400, 200, 400, 200, 400)
                setSound(
                    RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
            }
        )
    }

    fun show(context: Context, type: String, taskId: String?, title: String, body: String) {
        val reminder = type == "task_reminder"
        if (reminder) ensureReminderChannel(context) else ensureChannel(context)
        val text = body.ifBlank { if (reminder) AppStrings.get(context, R.string.reminder) else "" }
        val notifId = (taskId ?: title).hashCode()

        val builder = NotificationCompat.Builder(context, if (reminder) REMINDER_CHANNEL_ID else CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(openIntent(context, taskId))

        if (reminder) builder.setCategory(NotificationCompat.CATEGORY_REMINDER)

        if (taskId != null && type in TASK_TYPES) {
            builder.addAction(
                0,
                AppStrings.get(context, R.string.notification_action_mark_done),
                actionIntent(context, ACTION_DONE, taskId, notifId),
            )
            builder.addAction(
                0,
                AppStrings.get(context, R.string.notification_action_snooze_one_hour),
                actionIntent(context, if (reminder) ACTION_SNOOZE_REMINDER else ACTION_SNOOZE, taskId, notifId),
            )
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

    private fun actionIntent(context: Context, action: String, taskId: String, notifId: Int): PendingIntent {
        val intent = Intent(context, NotificationActionReceiver::class.java).apply {
            this.action = action
            putExtra(EXTRA_TASK_ID, taskId)
            putExtra(EXTRA_NOTIF_ID, notifId)
        }

        return PendingIntent.getBroadcast(
            context, (action + taskId).hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
