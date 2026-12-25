package lt.oranges.orangtask.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import lt.oranges.orangtask.tasks.TaskRepository
import java.time.ZonedDateTime
import javax.inject.Inject

@AndroidEntryPoint
class NotificationActionReceiver : BroadcastReceiver() {

    @Inject lateinit var taskRepo: TaskRepository
    @Inject lateinit var reminders: ReminderScheduler

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onReceive(context: Context, intent: Intent) {
        val taskId = intent.getStringExtra(AppNotifications.EXTRA_TASK_ID) ?: return
        val notifId = intent.getIntExtra(AppNotifications.EXTRA_NOTIF_ID, 0)
        val title = intent.getStringExtra(AppNotifications.EXTRA_TITLE).orEmpty()
        val action = intent.action
        if (action == AppNotifications.ACTION_SNOOZE) {
            AppNotifications.showSnoozeChoices(
                context, intent.getStringExtra(AppNotifications.EXTRA_TYPE).orEmpty(), taskId, title,
            )
            return
        }
        val pending = goAsync()
        scope.launch {
            try {
                if (action == AppNotifications.ACTION_DONE) {
                    taskRepo.ensureCached(taskId)
                    taskRepo.setCompleted(taskId, true)
                } else SnoozeChoice.entries.find { it.action == action }?.let {
                    reminders.snooze(taskId, title, it.until(ZonedDateTime.now()).toInstant().toEpochMilli())
                }
            } catch (_: Exception) {

            } finally {
                NotificationManagerCompat.from(context).cancel(notifId)
                pending.finish()
            }
        }
    }
}
