package lt.oranges.orangtask.notifications

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import lt.oranges.orangtask.BuildConfig
import lt.oranges.orangtask.MainActivity
import lt.oranges.orangtask.core.db.TaskDao
import lt.oranges.orangtask.core.db.TaskEntity
import lt.oranges.orangtask.core.network.TokenStore
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
internal data class StoredAlarm(val at: Long, val title: String, val pushed: Boolean = false)

// kept on the phone, moving the task itself would shift every later repeat
@Serializable
internal data class StoredSnooze(val at: Long, val title: String, val ringsAt: Long?) {
    // done, deleted or moved to another time ends the snooze
    fun stillFor(task: TaskEntity?): Boolean =
        if (task == null) ringsAt == null else !task.done && task.ringsAt == ringsAt
}

internal val TaskEntity.ringsAt: Long? get() = remindAtMillis ?: dueAtMillis

/** Keeps one system alarm per upcoming reminder, so it rings on time without a network. */
@Singleton
class ReminderScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val taskDao: TaskDao,
    private val tokenStore: TokenStore,
) {
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val prefs = context.getSharedPreferences("orangtask_alarms", Context.MODE_PRIVATE)
    private val lock = Mutex()

    fun canRingExactly(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()

    suspend fun watch() = taskDao.observeReminders().collect { sync(it) }

    suspend fun resync() = sync(taskDao.reminders())

    suspend fun setEnabled(enabled: Boolean) {
        if (prefs.getBoolean(ENABLED, true) == enabled) return
        prefs.edit().putBoolean(ENABLED, enabled).apply()
        resync()
    }

    /** A remote edit announced by push, the task may not be in the local cache yet. */
    suspend fun onPushedEdit(taskId: String, title: String, at: Long?) {
        taskDao.setReminder(taskId, at?.let { java.time.Instant.ofEpochMilli(it).toString() }, at)
        lock.withLock {
            if (at == null) cancel(taskId)
            else if (active() && at > System.currentTimeMillis()) schedule(taskId, StoredAlarm(at, title, pushed = true))
        }
    }

    /** The server push and the local alarm both end here, only the first one rings. */
    suspend fun ring(taskId: String, at: Long, title: String) = lock.withLock {
        if (active()) ringOnce(taskId, at, title)
    }

    suspend fun onAlarm(taskId: String, at: Long) = lock.withLock {
        val stored = stored(taskId)
        if (!active() || stored?.at != at) return@withLock
        val task = taskDao.getById(taskId)
        if (task != null && (task.done || task.remindAtMillis != at)) cancel(taskId)
        else ringOnce(taskId, at, task?.title ?: stored.title)
    }

    suspend fun snooze(taskId: String, title: String, until: Long) = lock.withLock {
        val task = taskDao.getById(taskId)
        scheduleSnooze(taskId, StoredSnooze(until, task?.title ?: title, task?.ringsAt))
    }

    suspend fun onSnoozeEnd(taskId: String, at: Long) = lock.withLock {
        val snooze = snoozed(taskId)
        if (snooze?.at == at) checkSnooze(taskId, snooze)
    }

    private suspend fun checkSnooze(taskId: String, snooze: StoredSnooze) {
        val task = taskDao.getById(taskId)
        val now = System.currentTimeMillis()
        val valid = tokenStore.hasSession && snooze.stillFor(task) && now - snooze.at < MISSED_WINDOW
        if (valid && snooze.at > now) return scheduleSnooze(taskId, snooze)
        alarms.cancel(snoozeIntent(taskId, 0))
        prefs.edit().remove(SNOOZE + taskId).commit()
        if (valid) AppNotifications.show(context, "task_reminder", taskId, task?.title ?: snooze.title, "")
    }

    private suspend fun sync(tasks: List<TaskEntity>) = lock.withLock {
        storedIds(SNOOZE).forEach { id -> snoozed(id)?.let { checkSnooze(id, it) } }
        val current = storedIds(ALARM)
        if (!active()) {
            current.forEach(::cancel)
            return@withLock
        }
        val now = System.currentTimeMillis()
        val wanted = tasks.associateBy { it.id }
        current.filter { it !in wanted }.forEach { id ->
            val stored = stored(id)
            val waitsForCache = stored != null && stored.pushed && stored.at > now && taskDao.getById(id) == null
            if (!waitsForCache) cancel(id)
        }
        tasks.sortedBy { it.remindAtMillis }.fold(0) { count, task ->
            val at = task.remindAtMillis ?: return@fold count
            when {
                at > now && count < MAX_ALARMS -> {
                    schedule(task.id, StoredAlarm(at, task.title))
                    count + 1
                }
                // promised earlier but the phone was off
                at <= now && stored(task.id)?.at == at && now - at < MISSED_WINDOW -> {
                    ringOnce(task.id, at, task.title)
                    count
                }
                else -> {
                    cancel(task.id)
                    count
                }
            }
        }
    }

    private fun active() = !BuildConfig.IS_WEAR_APP && tokenStore.hasSession && prefs.getBoolean(ENABLED, true)

    private fun ringOnce(taskId: String, at: Long, title: String) {
        cancel(taskId)
        if (prefs.getLong(RUNG + taskId, 0) == at) return
        prefs.edit().putLong(RUNG + taskId, at).commit()
        AppNotifications.show(context, "task_reminder", taskId, title, "")
    }

    private fun schedule(taskId: String, alarm: StoredAlarm) {
        setAlarm(alarm.at, pendingIntent(taskId, alarm.at))
        prefs.edit().putString(ALARM + taskId, Json.encodeToString(StoredAlarm.serializer(), alarm)).commit()
    }

    private fun scheduleSnooze(taskId: String, snooze: StoredSnooze) {
        setAlarm(snooze.at, snoozeIntent(taskId, snooze.at))
        prefs.edit().putString(SNOOZE + taskId, Json.encodeToString(StoredSnooze.serializer(), snooze)).commit()
    }

    private fun setAlarm(at: Long, intent: PendingIntent) {
        // alarm clocks also ring in doze and are never batched
        if (canRingExactly()) alarms.setAlarmClock(AlarmManager.AlarmClockInfo(at, openApp()), intent)
        else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
    }

    private fun cancel(taskId: String) {
        if (!prefs.contains(ALARM + taskId)) return
        alarms.cancel(pendingIntent(taskId, 0))
        prefs.edit().remove(ALARM + taskId).commit()
    }

    private fun storedIds(prefix: String) =
        prefs.all.keys.filter { it.startsWith(prefix) }.map { it.removePrefix(prefix) }

    private fun stored(taskId: String): StoredAlarm? = prefs.getString(ALARM + taskId, null)?.let {
        runCatching { Json.decodeFromString(StoredAlarm.serializer(), it) }.getOrNull()
    }

    private fun snoozed(taskId: String): StoredSnooze? = prefs.getString(SNOOZE + taskId, null)?.let {
        runCatching { Json.decodeFromString(StoredSnooze.serializer(), it) }.getOrNull()
    }

    private fun snoozeIntent(taskId: String, at: Long) = pendingIntent(taskId, at, ReminderReceiver.ACTION_SNOOZE_END)

    private fun pendingIntent(
        taskId: String,
        at: Long,
        action: String = ReminderReceiver.ACTION_RING,
    ): PendingIntent = PendingIntent.getBroadcast(
        context, ("alarm$taskId").hashCode(),
        Intent(context, ReminderReceiver::class.java)
            .setAction(action)
            .putExtra(AppNotifications.EXTRA_TASK_ID, taskId)
            .putExtra(ReminderReceiver.EXTRA_AT, at),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
    )

    private companion object {
        const val ALARM = "alarm:"
        const val SNOOZE = "snooze:"
        const val RUNG = "rung:"
        const val ENABLED = "enabled"
        // android allows 500 per app
        const val MAX_ALARMS = 200
        const val MISSED_WINDOW = 12 * 60 * 60 * 1000L
    }
}
