package lt.oranges.orangtask.core.sync

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import lt.oranges.orangtask.auth.AuthRepository
import lt.oranges.orangtask.core.network.ScratchpadDto
import lt.oranges.orangtask.core.network.TaskDto
import lt.oranges.orangtask.core.network.TokenStore
import lt.oranges.orangtask.core.ws.RealtimeClient
import lt.oranges.orangtask.core.ws.RealtimeSignal
import lt.oranges.orangtask.lists.ListRepository
import lt.oranges.orangtask.scratchpads.ScratchpadRepository
import lt.oranges.orangtask.tasks.TaskRepository
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SyncCoordinator @Inject constructor(
    private val taskRepository: TaskRepository,
    private val listRepository: ListRepository,
    private val scratchpadRepository: ScratchpadRepository,
    private val realtime: RealtimeClient,
    private val authRepository: AuthRepository,
    private val offlineQueue: OfflineQueue,
    private val json: Json,
    private val tokens: TokenStore,
) {
    private var scope: CoroutineScope? = null
    private val refreshes = Channel<Long>(Channel.CONFLATED)

    @Synchronized
    fun start() {
        if (scope != null) return
        val s = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope = s

        s.launch {
            realtime.signals.collect { signal ->
                when (signal) {
                    is RealtimeSignal.Connected -> scheduleRefresh(tokens.sessionRevision)
                    is RealtimeSignal.Event -> {
                        if (signal.sessionRevision == tokens.sessionRevision) handleEvent(signal.message, signal.sessionRevision)
                    }
                    is RealtimeSignal.Unauthorized -> {

                        runCatching { authRepository.me() }
                        realtime.reconnectNow()
                    }
                }
            }
        }

        s.launch { runCatching { fullRefresh() } }
        s.launch {
            refreshLoop(refreshes) { revision -> if (tokens.sessionRevision == revision) fullRefresh() }
        }
        realtime.start(s)
    }

    @Synchronized
    fun stop() {
        realtime.stop()
        scope?.cancel()
        scope = null
    }

    /** Finish cancelled old-account work before replacing the local account cache. */
    suspend fun stopAndAwait() {
        val job = synchronized(this) {
            val running = scope?.coroutineContext?.get(Job)
            stop()
            running
        }
        job?.join()
    }

    suspend fun fullRefresh() {

        if (offlineQueue.hasPending() && !offlineQueue.replayAll()) {

            return
        }
        coroutineScope {
            launch { listRepository.refreshLists() }
            launch { listRepository.refreshTags() }
            launch { taskRepository.refreshAllTasks() }
            launch { scratchpadRepository.refreshScratchpads() }
        }
    }

    private suspend fun handleEvent(message: JsonObject, revision: Long) {
        val type = message["type"]?.jsonPrimitive?.contentOrNull ?: return
        val data = message["data"] as? JsonObject

        when (type) {
            "task.deleted" -> {
                data?.get("id")?.jsonPrimitive?.contentOrNull
                    ?.let { runCatching { taskRepository.deleteLocal(it, revision) } }
                scheduleRefresh(revision)
            }
            "task.created", "task.updated" -> {

                val dto = data?.let {
                    runCatching { json.decodeFromJsonElement(TaskDto.serializer(), it) }.getOrNull()
                }
                if (dto != null) runCatching { taskRepository.upsertFromServer(dto, revision) }
                scheduleRefresh(revision)
            }
            "list.updated", "list.deleted" -> scheduleRefresh(revision)
            "scratchpad.created", "scratchpad.updated" -> {
                val dto = data?.let {
                    runCatching { json.decodeFromJsonElement(ScratchpadDto.serializer(), it) }.getOrNull()
                }
                if (dto != null) runCatching { scratchpadRepository.upsertFromServer(dto, revision) }
            }
            "scratchpad.deleted" -> {
                data?.get("id")?.jsonPrimitive?.contentOrNull
                    ?.let { runCatching { scratchpadRepository.deleteLocal(it, revision) } }
            }

        }
    }

    private fun scheduleRefresh(revision: Long) {
        refreshes.trySend(revision)
    }
}

// never cancels a running refresh, a long series of events would starve it
internal suspend fun refreshLoop(requests: ReceiveChannel<Long>, waitMs: Long = 1000, refresh: suspend (Long) -> Unit) {
    for (revision in requests) {
        runCatching { refresh(revision) }
        delay(waitMs)
    }
}
