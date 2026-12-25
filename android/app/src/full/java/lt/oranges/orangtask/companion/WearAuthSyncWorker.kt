package lt.oranges.orangtask.companion

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException

@HiltWorker
class WearAuthSyncWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted parameters: WorkerParameters,
    private val companion: WearAuthCompanion,
) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = try {
        companion.reconcile()
        Result.success()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        // Unavailable phone/server/Play services are recoverable; keep the local
        // account and retry with WorkManager's durable exponential backoff.
        companion.connectionUnavailable()
        Result.retry()
    }
}
