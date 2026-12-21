package lt.oranges.orangtask.notifications

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import lt.oranges.orangtask.core.network.TokenStore
import lt.oranges.orangtask.tasks.TaskRepository

@HiltWorker
class ReminderSyncWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted parameters: WorkerParameters,
    private val tokenStore: TokenStore,
    private val tasks: TaskRepository,
    private val reminders: ReminderScheduler,
) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        if (!tokenStore.hasSession) return Result.success()
        return try {
            tasks.refreshAllTasks()
            reminders.resync()
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            Result.retry()
        }
    }
}
