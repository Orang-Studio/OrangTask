package lt.oranges.orangtask.scratchpads

import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import lt.oranges.orangtask.core.db.ScratchpadDao
import lt.oranges.orangtask.core.db.ScratchpadEntity
import lt.oranges.orangtask.core.db.toEntity
import lt.oranges.orangtask.core.network.CreateScratchpadRequest
import lt.oranges.orangtask.core.network.OrangApi
import lt.oranges.orangtask.core.network.ScratchpadDto
import lt.oranges.orangtask.core.network.SessionCacheGuard
import lt.oranges.orangtask.core.network.SessionRequest
import lt.oranges.orangtask.core.network.fetchAllPages
import lt.oranges.orangtask.core.sync.OfflineQueue
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ScratchpadRepository @Inject constructor(
    private val api: OrangApi,
    private val scratchpadDao: ScratchpadDao,
    private val offlineQueue: OfflineQueue,
    private val session: SessionCacheGuard,
) {
    val scratchpads: Flow<List<ScratchpadEntity>> = scratchpadDao.observeAll()

    fun observeById(id: String): Flow<ScratchpadEntity?> = scratchpadDao.observeById(id)

    suspend fun refreshScratchpads() {
        val revision = session.capture()
        val pads = fetchAllPages { offset ->
            session.ensureCurrent(revision)
            api.getScratchpads(offset = offset, session = SessionRequest(revision)).let { it.scratchpads to it.nextOffset }
        }
        session.write(revision) {
            scratchpadDao.upsertAll(pads.map { it.toEntity(scratchpadDao.getById(it.id)) })
            scratchpadDao.deleteNotIn(pads.map { it.id })
        }
    }

    suspend fun upsertFromServer(dto: ScratchpadDto, revision: Long = session.capture()) {
        session.write(revision) { scratchpadDao.upsert(dto.toEntity(scratchpadDao.getById(dto.id))) }
    }

    suspend fun deleteLocal(id: String, revision: Long = session.capture()) {
        session.write(revision) { scratchpadDao.deleteById(id) }
    }

    suspend fun createScratchpad(title: String = "", content: String = ""): ScratchpadEntity {
        val revision = session.capture()
        val dto = api.createScratchpad(CreateScratchpadRequest(title = title, content = content), SessionRequest(revision)).scratchpad
        val entity = dto.toEntity()
        session.write(revision) { scratchpadDao.upsert(entity) }
        return entity
    }

    suspend fun deleteScratchpad(id: String) {
        val revision = session.capture()
        val before = scratchpadDao.getById(id) ?: return
        session.write(revision) { scratchpadDao.deleteById(id) }
        try {
            api.deleteScratchpad(id, SessionRequest(revision))
        } catch (e: IOException) {
            offlineQueue.enqueue("DELETE", "api/scratchpads/$id", expectedRevision = revision)
        } catch (e: Exception) {
            session.write(revision) { scratchpadDao.upsert(before) }
            throw e
        }
    }

    suspend fun patchScratchpad(
        id: String,
        fields: JsonObject,
        optimistic: (ScratchpadEntity) -> ScratchpadEntity,
    ) {
        val revision = session.capture()
        val before = scratchpadDao.getById(id) ?: return
        session.write(revision) { scratchpadDao.upsert(optimistic(before)) }
        try {
            val dto = api.updateScratchpad(id, fields, SessionRequest(revision)).scratchpad
            session.write(revision) { scratchpadDao.upsert(dto.toEntity(scratchpadDao.getById(id))) }
        } catch (e: IOException) {
            offlineQueue.enqueue("PATCH", "api/scratchpads/$id", fields, expectedRevision = revision)
        } catch (e: Exception) {
            session.write(revision) { scratchpadDao.upsert(before) }
            throw e
        }
    }

    suspend fun setTitle(id: String, title: String) =
        patchScratchpad(id, fieldsOf("title" to JsonPrimitive(title))) { it.copy(title = title) }

    suspend fun setContent(id: String, content: String) =
        patchScratchpad(id, fieldsOf("content" to JsonPrimitive(content))) { it.copy(content = content) }

    suspend fun setDraft(id: String, title: String, content: String) =
        patchScratchpad(
            id,
            fieldsOf("title" to JsonPrimitive(title), "content" to JsonPrimitive(content)),
        ) { it.copy(title = title, content = content) }

    suspend fun setPosition(id: String, position: Int) =
        patchScratchpad(id, fieldsOf("position" to JsonPrimitive(position))) { it.copy(position = position) }

    private fun fieldsOf(vararg pairs: Pair<String, JsonElement>) = JsonObject(mapOf(*pairs))
}
