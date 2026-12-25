package lt.oranges.orangtask.core.db

import kotlinx.serialization.json.Json
import lt.oranges.orangtask.core.network.ListDto
import lt.oranges.orangtask.core.network.TaskDto
import org.junit.Assert.assertEquals
import org.junit.Test

class TaskMappingTest {
    private val json = Json { ignoreUnknownKeys = true }
    private fun row(extra: String, before: TaskEntity? = null) =
        json.decodeFromString<TaskDto>("""{"id":"p","list_id":"l","title":"Home"$extra}""").toEntity(before)

    private val cached = row(""","subtask_count":"2","tag_ids":["a"],"tag_names":["red"]""")

    @Test fun theServerCountReplacesTheOldOne() {
        assertEquals(2, cached.subtaskCount)
        assertEquals(60, row(""","subtask_count":"60"""", cached).subtaskCount)
        assertEquals(0, row(""","subtask_count":0""", cached).subtaskCount)
    }

    @Test fun eventsOfOlderServersKeepWhatWasKnown() {
        assertEquals(cached, row("", cached))
        assertEquals(listOf("red"), row(""","tag_ids":null,"tag_names":null""", cached).tagNames)
    }

    @Test fun anEmptyTagListRemovesTheLastTag() {
        assertEquals(emptyList<String>(), row(""","tag_ids":[],"tag_names":[]""", cached).tagNames)
    }

    private fun percent(counts: String) =
        json.decodeFromString<ListDto>("""{"id":"l","owner_id":"me","name":"Home"$counts}""").toEntity().percentDone

    @Test fun thePercentageNeverClaimsTooMuch() {
        assertEquals(null, percent(""","task_count":"9""""))
        assertEquals(66, percent(""","task_count":"1","done_count":"2""""))
        assertEquals(1, percent(""","task_count":"500","done_count":"1""""))
        assertEquals(99, percent(""","task_count":"1","done_count":"999""""))
        assertEquals(100, percent(""","task_count":"0","done_count":"4""""))
    }
}
