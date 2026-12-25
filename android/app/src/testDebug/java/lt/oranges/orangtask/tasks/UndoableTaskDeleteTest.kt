package lt.oranges.orangtask.tasks

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import lt.oranges.orangtask.core.db.ListEntity
import lt.oranges.orangtask.core.db.OrangDb
import lt.oranges.orangtask.core.db.TaskEntity
import lt.oranges.orangtask.core.i18n.RemoteI18n
import lt.oranges.orangtask.core.network.OrangApi
import lt.oranges.orangtask.core.network.SessionCacheGuard
import lt.oranges.orangtask.core.network.SessionTokenAccess
import lt.oranges.orangtask.core.network.SessionTokens
import lt.oranges.orangtask.core.sync.OfflineQueue
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class UndoableTaskDeleteTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val server = MockWebServer()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var db: OrangDb
    private lateinit var actions: UndoableTaskDeleteCoordinator
    private lateinit var repository: TaskRepository

    private val parent = task("a")
    private val child = task("a1", parentId = "a")

    @Before fun setUp() = runBlocking {
        runCatching { WorkManager.initialize(context, Configuration.Builder().build()) }
        RemoteI18n.init(context)
        server.start()
        db = Room.inMemoryDatabaseBuilder(context, OrangDb::class.java).allowMainThreadQueries().build()
        db.listDao().upsert(ListEntity("l", "me", "List", null, null, 0, 1, false, "owner", null))
        db.taskDao().upsertAll(listOf(parent, child))
        val json = Json { ignoreUnknownKeys = true }
        val api = Retrofit.Builder().baseUrl(server.url("/"))
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build().create(OrangApi::class.java)
        val session = SessionCacheGuard(object : SessionTokenAccess {
            override val accessToken = "a"
            override val refreshToken = "r"
            override fun snapshot() = SessionTokens("a", "r", 1)
            override fun replaceAccessToken(expectedRevision: Long, access: String) = true
            override fun expireSession(expectedRevision: Long) = true
        })
        val queue = OfflineQueue(db.pendingOpDao(), db.taskDao(), api, json, session, context)
        repository = TaskRepository(api, db.taskDao(), db.listDao(), queue, json, session)
        actions = UndoableTaskDeleteCoordinator(repository, context, scope)
    }

    @After fun tearDown() {
        runCatching { server.shutdown() }
        db.close()
    }

    private fun task(id: String, parentId: String? = null) = TaskEntity(
        id = id, listId = "l", listName = null, parentId = parentId, createdBy = null, assignedTo = null,
        assigneeName = null, assigneeAvatar = null, title = id, notes = null, priority = "none",
        status = "todo", dueDate = null, dueAtMillis = null, startDate = null, startAtMillis = null,
        completedAt = null, position = 0, recurrenceRule = null, tagIds = emptyList(),
        tagNames = emptyList(), subtaskCount = 0, createdAt = null, updatedAt = null,
    )

    private fun finished() = runBlocking { withTimeout(20_000) { actions.pending.first { it.isEmpty() } } }
    private fun waiting() = runBlocking { actions.next.first()!! }
    private fun stored(id: String) = runBlocking { db.taskDao().getById(id) }
    private fun queued() = runBlocking { db.pendingOpDao().oldest() }

    @Test fun nothingHappensBeforeTheUndoTimeIsOver() {
        actions.stage(parent, complete = false)
        actions.undo(waiting())
        actions.commitAll()
        finished()
        assertEquals(0, server.requestCount)
        assertNotNull(stored("a"))
        assertNotNull(stored("a1"))
    }

    @Test fun deleteIsSentOnceWithItsSubtasks() {
        server.enqueue(MockResponse().setBody("""{"ok":true}"""))
        actions.stage(parent, complete = false)
        actions.stage(parent, complete = false)
        val action = waiting()
        actions.commit(action)
        actions.commit(action)
        finished()
        assertEquals("DELETE /api/tasks/a", server.takeRequest().run { "$method $path" })
        assertEquals(1, server.requestCount)
        assertNull(stored("a"))
        assertNull(stored("a1"))
    }

    @Test fun offlineDeleteWaitsInTheQueue() {
        server.shutdown()
        actions.stage(parent, complete = false)
        actions.commit(waiting())
        finished()
        assertEquals("DELETE api/tasks/a", queued()!!.run { "$method $path" })
        assertNull(stored("a"))
    }

    @Test fun leavingTheAppStoresEverythingWithoutWaitingForTheNetwork() {
        db.taskDao().run { runBlocking { upsert(task("b")) } }
        actions.stage(task("b"), complete = true)
        actions.stage(parent, complete = false)
        actions.commitAll()
        finished()
        assertEquals(0, server.requestCount)
        assertEquals(2, runBlocking { db.pendingOpDao().count() })
        assertEquals("POST api/tasks/b/complete", queued()!!.run { "$method $path" })
        assertTrue(stored("b")!!.done)
        assertNull(stored("a"))
        assertEquals(0 to 1, runBlocking { db.listDao().getById("l")!!.run { taskCount to doneCount } })
    }

    @Test fun refusedDeleteBringsTheSubtasksBackToo() {
        server.enqueue(MockResponse().setResponseCode(403).setBody("{}"))
        actions.stage(parent, complete = false)
        actions.commit(waiting())
        finished()
        assertNotNull(stored("a"))
        assertNotNull(stored("a1"))
        assertNotNull(runBlocking { withTimeout(5_000) { actions.errors.first() } })
    }

    @Test fun checkboxTakesBackASwipedCompletion() {
        actions.stage(parent, complete = true)
        assertTrue(actions.undoComplete("a"))
        assertTrue(!actions.undoComplete("a"))
        assertEquals(0, server.requestCount)
    }

    @Test fun aSplitRepeatCountsItsCopyOnceWhenTheLiveEventWins() {
        val copy = """{"id":"copy","list_id":"l","title":"a","color":"#ef4444"}"""
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                runBlocking { db.taskDao().upsert(task("copy")) }
                return MockResponse().setBody("""{"task":{"id":"a","list_id":"l","title":"b"},"series":$copy}""")
            }
        }
        val before = runBlocking { db.listDao().getById("l") }!!.taskCount
        runBlocking { repository.setTitle("a", "b", "this") }
        assertEquals(before, runBlocking { db.listDao().getById("l") }!!.taskCount)
        assertEquals("#ef4444", stored("copy")!!.color)
    }

    @Test fun aLostAnswerDoublesNothing() = runBlocking {
        val key = Regex("\"client_key\":\"[^\"]+\"")
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
        repository.createTask("l", "new")
        val sent = key.find(server.takeRequest().body.readUtf8())!!.value
        assertEquals(sent, key.find(queued()!!.body!!)!!.value)

        db.pendingOpDao().delete(queued()!!.id)
        db.taskDao().upsert(task("r").copy(recurrenceRule = "FREQ=DAILY", dueDate = "2026-12-25T08:00:00.000Z"))
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
        repository.setCompleted("r", true)
        val path = "/api/tasks/r/complete?due=2026-12-25T08%3A00%3A00.000Z"
        assertEquals(path.replace("%3A", ":"), server.takeRequest().path!!.replace("%3A", ":"))
        assertEquals(path, "/" + queued()!!.path)
    }

    @Test fun waitingActionsShowInLists() {
        val tasks = listOf(parent, child, task("b"))
        val delete = listOf(PendingTaskAction(parent, complete = false))
        assertEquals(listOf("b"), tasks.withPending(delete, showsDone = true).map { it.id })
        val complete = listOf(PendingTaskAction(task("b"), complete = true))
        assertEquals(listOf(false, false, true), tasks.withPending(complete, showsDone = true).map { it.done })
        assertEquals(listOf("a", "a1"), tasks.withPending(complete, showsDone = false).map { it.id })
    }
}
