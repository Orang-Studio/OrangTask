package lt.oranges.orangtask.lists

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import lt.oranges.orangtask.core.db.ListDao
import lt.oranges.orangtask.core.db.ListEntity
import lt.oranges.orangtask.core.db.TagDao
import lt.oranges.orangtask.core.db.TagEntity
import lt.oranges.orangtask.core.db.TaskDao
import lt.oranges.orangtask.core.db.toEntity
import lt.oranges.orangtask.core.network.CreateListRequest
import lt.oranges.orangtask.core.network.SuggestIconRequest
import lt.oranges.orangtask.core.network.CreateTagRequest
import lt.oranges.orangtask.core.network.InviteMemberRequest
import lt.oranges.orangtask.core.network.MemberDto
import lt.oranges.orangtask.core.network.MemberRoleRequest
import lt.oranges.orangtask.core.network.OrangApi
import lt.oranges.orangtask.core.network.SessionCacheGuard
import lt.oranges.orangtask.core.network.SessionRequest
import lt.oranges.orangtask.core.network.fetchAllPages
import lt.oranges.orangtask.core.sync.OfflineQueue
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ListRepository @Inject constructor(
    private val api: OrangApi,
    private val listDao: ListDao,
    private val tagDao: TagDao,
    private val taskDao: TaskDao,
    private val offlineQueue: OfflineQueue,
    private val session: SessionCacheGuard,
) {
    val lists: Flow<List<ListEntity>> = listDao.observeAll()
    // the inbox holds tasks added without a list and is never shown as one
    val visibleLists: Flow<List<ListEntity>> = lists.map { all -> all.filterNot { it.isInbox } }
    val tags: Flow<List<TagEntity>> = tagDao.observeAll()

    fun observeList(id: String): Flow<ListEntity?> = listDao.observeById(id)

    suspend fun refreshLists() = refreshLists(session.capture())

    private suspend fun refreshLists(revision: Long) {
        val lists = fetchAllPages { offset ->
            session.ensureCurrent(revision)
            api.getLists(offset = offset, session = SessionRequest(revision)).let { it.lists to it.nextOffset }
        }
        session.write(revision) {
            listDao.upsertAll(lists.map { it.toEntity(listDao.getById(it.id)) })
            val ids = lists.map { it.id }
            listDao.deleteNotIn(ids)
            taskDao.deleteWhereListNotIn(ids)
        }
    }

    suspend fun refreshTags() {
        val revision = session.capture()
        val tags = fetchAllPages { offset ->
            session.ensureCurrent(revision)
            api.getTags(offset = offset, session = SessionRequest(revision)).let { it.tags to it.nextOffset }
        }
        session.write(revision) {
            tagDao.upsertAll(tags.map { it.toEntity() })
            tagDao.deleteNotIn(tags.map { it.id })
        }
    }

    // no icon by default the server has Jev pick one from the name and pushes it as list updated
    suspend fun createList(name: String, color: String? = "#f97316", icon: String? = null): ListEntity {
        val revision = session.capture()
        val dto = api.createList(CreateListRequest(name = name, color = color, icon = icon), SessionRequest(revision)).list
        val entity = dto.toEntity()
        session.write(revision) { listDao.upsert(entity) }
        return entity
    }

    // jevs icon for a list name for the new list dialogs preview null when unsure
    suspend fun suggestIcon(name: String): String? =
        api.suggestListIcon(SuggestIconRequest(name), SessionRequest(session.capture())).icon

    suspend fun updateList(id: String, fields: JsonObject, optimistic: (ListEntity) -> ListEntity) {
        val revision = session.capture()
        val before = listDao.getById(id) ?: return
        session.write(revision) { listDao.upsert(optimistic(before)) }
        try {
            val dto = api.updateList(id, fields, SessionRequest(revision)).list
            session.write(revision) { listDao.upsert(dto.toEntity(listDao.getById(id))) }
        } catch (e: Exception) {
            session.write(revision) { listDao.upsert(before) }
            throw e
        }
    }

    suspend fun renameList(id: String, name: String) =
        updateList(id, JsonObject(mapOf("name" to JsonPrimitive(name)))) { it.copy(name = name) }

    suspend fun setListColor(id: String, color: String) =
        updateList(id, JsonObject(mapOf("color" to JsonPrimitive(color)))) { it.copy(color = color) }

    suspend fun setListIcon(id: String, icon: String) =
        updateList(id, JsonObject(mapOf("icon" to JsonPrimitive(icon)))) { it.copy(icon = icon) }

    // the callers own sidebar order the server keeps shared lists per member
    suspend fun reorder(ids: List<String>) {
        val revision = session.capture()
        val before = ids.mapNotNull { listDao.getById(it) }
        val index = ids.withIndex().associate { it.value to it.index }
        session.write(revision) { listDao.upsertAll(before.map { it.copy(position = index.getValue(it.id)) }) }
        val items = ids.withIndex().map { (i, id) ->
            JsonObject(mapOf("id" to JsonPrimitive(id), "position" to JsonPrimitive(i)))
        }
        val body = JsonObject(mapOf("items" to JsonArray(items)))
        try {
            api.reorderLists(body, SessionRequest(revision))
        } catch (e: IOException) {
            offlineQueue.enqueue("PATCH", "api/lists/reorder", body, expectedRevision = revision)
        } catch (e: Exception) {
            session.write(revision) { listDao.upsertAll(before) }
            throw e
        }
    }

    suspend fun deleteList(id: String) {
        val revision = session.capture()
        session.write(revision) {
            listDao.deleteById(id)
            taskDao.deleteForList(id)
        }
        api.deleteList(id, SessionRequest(revision))
    }

    suspend fun createTag(name: String): TagEntity {
        val revision = session.capture()
        val entity = api.createTag(CreateTagRequest(name), SessionRequest(revision)).tag.toEntity()
        session.write(revision) { tagDao.upsert(entity) }
        return entity
    }

    suspend fun members(listId: String): List<MemberDto> = allMembers(listId, session.capture())

    private suspend fun allMembers(listId: String, revision: Long): List<MemberDto> {
        val members = fetchAllPages { offset ->
            session.ensureCurrent(revision)
            api.getMembers(listId, offset = offset, session = SessionRequest(revision)).let { it.members to it.nextOffset }
        }
        session.ensureCurrent(revision)
        return members
    }

    suspend fun inviteMember(listId: String, email: String, role: String): List<MemberDto> {
        val revision = session.capture()
        api.inviteMember(listId, InviteMemberRequest(email = email.trim(), role = role), SessionRequest(revision))
        return refreshMembersAndListFlags(listId, revision)
    }

    suspend fun updateMemberRole(listId: String, userId: String, role: String): List<MemberDto> {
        val revision = session.capture()
        api.updateMemberRole(listId, userId, MemberRoleRequest(role), SessionRequest(revision))
        return allMembers(listId, revision)
    }

    suspend fun removeMember(listId: String, userId: String): List<MemberDto> {
        val revision = session.capture()
        api.removeMember(listId, userId, SessionRequest(revision))
        return refreshMembersAndListFlags(listId, revision)
    }

    suspend fun leaveList(listId: String, myUserId: String) {
        val revision = session.capture()
        api.removeMember(listId, myUserId, SessionRequest(revision))
        session.write(revision) {
            listDao.deleteById(listId)
            taskDao.deleteForList(listId)
        }
    }

    private suspend fun refreshMembersAndListFlags(listId: String, revision: Long): List<MemberDto> {

        runCatching { refreshLists(revision) }
        return allMembers(listId, revision)
    }
}
