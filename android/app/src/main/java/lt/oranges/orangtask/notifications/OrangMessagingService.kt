package lt.oranges.orangtask.notifications

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.runBlocking
import lt.oranges.orangtask.BuildConfig
import lt.oranges.orangtask.R
import lt.oranges.orangtask.core.i18n.AppStrings
import javax.inject.Inject

@AndroidEntryPoint
class OrangMessagingService : FirebaseMessagingService() {

    @Inject lateinit var pushRegistrar: PushRegistrar
    @Inject lateinit var reminders: ReminderScheduler

    override fun onNewToken(token: String) {
        pushRegistrar.onNewToken(token)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val data = message.data
        val taskId = data["task_id"]
        val remindAt = data["remind_at"]?.toLongOrNull()
        // the system keeps the process awake only until this returns
        if (data["type"] == "reminder_sync") {
            if (!BuildConfig.IS_WEAR_APP && taskId != null) {
                runBlocking { reminders.onPushedEdit(taskId, data["title"].orEmpty(), remindAt) }
            }
            return
        }
        if (data["type"] == "task_reminder" && !BuildConfig.IS_WEAR_APP && taskId != null && remindAt != null) {
            runBlocking { reminders.ring(taskId, remindAt, data["title"].orEmpty()) }
            return
        }
        AppNotifications.show(
            context = this,
            type = data["type"].orEmpty(),
            taskId = taskId,
            title = data["title"] ?: message.notification?.title ?: AppStrings.get(this, R.string.app_name),
            body = data["body"] ?: message.notification?.body.orEmpty(),
        )
    }
}
