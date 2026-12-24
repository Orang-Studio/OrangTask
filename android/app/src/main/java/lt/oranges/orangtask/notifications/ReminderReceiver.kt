package lt.oranges.orangtask.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Rings due reminders and restores alarms the system drops on reboot or update. */
@AndroidEntryPoint
class ReminderReceiver : BroadcastReceiver() {

    @Inject lateinit var reminders: ReminderScheduler

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        val taskId = intent.getStringExtra(AppNotifications.EXTRA_TASK_ID)
        val at = intent.getLongExtra(EXTRA_AT, 0)
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                when {
                    taskId == null -> reminders.resync()
                    action == ACTION_SNOOZE_END -> reminders.onSnoozeEnd(taskId, at)
                    else -> reminders.onAlarm(taskId, at)
                }
            } catch (e: Exception) {
                Log.w("ReminderReceiver", "Reminder handling failed", e)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION_RING = "lt.oranges.orangtask.action.RING"
        const val ACTION_SNOOZE_END = "lt.oranges.orangtask.action.SNOOZE_END"
        const val EXTRA_AT = "at"
    }
}
