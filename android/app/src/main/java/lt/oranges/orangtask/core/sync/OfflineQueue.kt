package lt.oranges.orangtask.core.sync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import lt.oranges.orangtask.core.db.PendingOpDao
import lt.oranges.orangtask.core.db.PendingOpEntity
import lt.oranges.orangtask.core.db.TaskDao
import lt.oranges.orangtask.core.db.toEntity
import lt.oranges.orangtask.core.network.OrangApi
import lt.oranges.orangtask.core.network.SessionCacheGuard
import lt.oranges.orangtask.core.network.SessionRequest
import lt.oranges.orangtask.core.network.TaskDto
import retrofit2.HttpException
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class OfflineQueue @Inject constructor(
    private val dao: PendingOpDao,
    private val taskDao: TaskDao,
    private val api: OrangApi,
    private val json: Json,
    private val sessions: SessionCacheGuard,
    @ApplicationContext private val context: Context,
) {

    private val replayLock = Mutex()

    suspend fun enqueue(
        method: String, path: String, body: JsonObject? = null, tempId: String? = null,
        expectedRevision: Long? = null,
    ) {
        val revision = expectedRevision ?: sessions.capture()
        replayLock.withLock {
            sessions.write(revision) {
                dao.insert(
                    PendingOpEntity(
                        method = method,
                        path = path,
                        body = body?.toString(),
                        tempId = tempId,
                        createdAt = System.currentTimeMillis(),
                    )
                )
            }
        }
        schedule()
    }

    /** Serializes auth replacement with background workers, which outlive foreground sync. */
    suspend fun <T> withReplayPaused(block: suspend () -> T): T = replayLock.withLock { block() }

    suspend fun hasPending(): Boolean = dao.count() > 0

    fun schedule() {
        val request = OneTimeWorkRequestBuilder<ReplayWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context)
            .enqueueUniqueWork("offline-replay", ExistingWorkPolicy.KEEP, request)
    }

    suspend fun replayAll(): Boolean = replayLock.withLock {
        val revision = sessions.capture()
        sessions.ensureCurrent(revision)
        var drained = true
        while (true) {
            sessions.ensureCurrent(revision)
            val op = dao.oldest() ?: break
            try {
                val response = execute(op, revision)
                sessions.write(revision) {
                    if (op.tempId != null) adoptServerId(op.tempId, response)
                    dao.delete(op.id)
                }
            } catch (e: IOException) {
                drained = false
                break
            } catch (e: HttpException) {
                if (e.code() == 401 || e.code() == 429 || e.code() >= 500) {
                    drained = false
                    break
                }
                sessions.write(revision) { dao.delete(op.id) }
            }
        }
        drained
    }

    private suspend fun execute(op: PendingOpEntity, revision: Long): JsonObject {
        val body = op.body
            ?.let { runCatching { json.parseToJsonElement(it).jsonObject }.getOrNull() }
            ?: JsonObject(emptyMap())
        return when (op.method) {
            "POST" -> api.replayPost(op.path, body, SessionRequest(revision))
            "PATCH" -> api.replayPatch(op.path, body, SessionRequest(revision))
            "DELETE" -> api.replayDelete(op.path, SessionRequest(revision))
            else -> JsonObject(emptyMap())
        }
    }

    private suspend fun adoptServerId(tempId: String, response: JsonObject) {
        val task = response["task"] as? JsonObject ?: return
        val realId = task["id"]?.jsonPrimitive?.contentOrNull ?: return
        dao.replaceId(tempId, realId)
        taskDao.deleteById(tempId)
        taskDao.remapParent(tempId, realId)
        runCatching { json.decodeFromJsonElement(TaskDto.serializer(), task) }.getOrNull()
            ?.let { taskDao.upsert(it.toEntity()) }
    }
}
