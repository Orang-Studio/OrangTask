package lt.oranges.orangtask.tasks

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import lt.oranges.orangtask.core.db.TaskEntity
import lt.oranges.orangtask.ui.theme.OrangTaskTheme
import lt.oranges.orangtask.ui.theme.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.cos
import kotlin.math.sin

// one px is one dp here and a row is 400 wide
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w400dp-h800dp-mdpi")
class TaskRowSwipeTest {
    @get:Rule val rule = createComposeRule()

    private val acted = mutableListOf<String>()
    private var tasks by mutableStateOf(emptyList<TaskEntity>())
    private var round by mutableIntStateOf(0)
    private lateinit var list: LazyListState

    @Before fun show() {
        tasks = List(40) { task("$it") }
        rule.setContent {
            OrangTaskTheme(mode = ThemeMode.LIGHT) {
                key(round) {
                    val state = remember { LazyListState() }.also { list = it }
                    val reorder = rememberReorderState(
                        listState = state,
                        onMove = { from, to -> acted += "move $from $to" },
                        onDrop = { acted += "drop" },
                    )
                    LazyColumn(state = state, modifier = Modifier.fillMaxSize().testTag("list")) {
                        items(tasks, key = { it.id }) { task ->
                            Box(Modifier.animateItem().reorderOnHold(reorder, task.id)) {
                                TaskRow(
                                    task = task,
                                    showListName = false,
                                    canEdit = true,
                                    onToggleComplete = { acted += "complete ${task.id}" },
                                    onSwipeComplete = { acted += "swiped ${task.id}" },
                                    onDelete = {
                                        acted += "delete ${task.id}"
                                        tasks = tasks - task
                                    },
                                    onOpen = { acted += "open ${task.id}" },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    private fun task(id: String) = TaskEntity(
        id = id, listId = "l", listName = null, parentId = null, createdBy = null, assignedTo = null,
        assigneeName = null, assigneeAvatar = null, title = "Task $id", notes = null, priority = "none",
        status = "todo", dueDate = null, dueAtMillis = null, startDate = null, startAtMillis = null,
        completedAt = null, position = id.toInt(), recurrenceRule = null, tagIds = emptyList(),
        tagNames = emptyList(), subtaskCount = 0, createdAt = null, updatedAt = null,
    )

    private fun row(id: String) = rule.onNodeWithText("Task $id")
    private fun x(id: String) = row(id).getBoundsInRoot().left.value

    private fun touch(block: TouchInjectionScope.() -> Unit) {
        rule.onNodeWithTag("list").performTouchInput(block)
        rule.waitForIdle()
    }

    private fun fresh() {
        acted.clear()
        round++
        rule.waitForIdle()
    }

    private fun TouchInjectionScope.drag(dx: Float, steps: Int = 20) = repeat(steps) { moveBy(Offset(dx / steps, 0f)) }

    @Test fun flicksThatAreNotSidewaysOnlyScroll() {
        val failed = mutableListOf<String>()
        for (angle in listOf(90, 60, 45, 30)) for (side in listOf(-1, 1)) for (up in listOf(-1, 1)) {
            for (millis in listOf(60L, 160L)) {
                fresh()
                rule.runOnIdle { list.dispatchRawDelta(300f) }
                val before = list.firstVisibleItemIndex * 10_000 + list.firstVisibleItemScrollOffset
                val rad = Math.toRadians(angle.toDouble())
                val start = Offset(if (side > 0) 40f else 360f, 400f)
                touch { swipe(start, start + Offset(side * 300f * cos(rad).toFloat(), up * 300f * sin(rad).toFloat()), millis) }
                val after = list.firstVisibleItemIndex * 10_000 + list.firstVisibleItemScrollOffset
                if (acted.isNotEmpty() || before == after) failed += "$angle $side $up $millis: $acted scrolled ${before != after}"
            }
        }
        assertEquals(emptyList<String>(), failed)
    }

    @Test fun shortFastFlickSidewaysDoesNothing() {
        val failed = mutableListOf<String>()
        for (dx in listOf(60f, 120f, 180f, -60f, -120f, -180f)) {
            fresh()
            touch { swipe(Offset(200f - dx / 2, 300f), Offset(200f + dx / 2, 300f), 50) }
            if (acted.isNotEmpty()) failed += "$dx: $acted"
        }
        assertEquals(emptyList<String>(), failed)
        assertEquals(x("0"), x("5"))
    }

    @Test fun slowSwipePastHalfActsOnceOnLift() {
        val rest = x("3")
        touch { down(Offset(40f, 150f)); drag(280f) }
        assertEquals(emptyList<String>(), acted)
        touch { up() }
        assertEquals(1, acted.size)
        assertTrue(acted[0].startsWith("swiped"))
        assertEquals(rest, x(acted[0].substringAfter(' ')))
        acted.clear()
        touch { down(Offset(360f, 150f)); drag(-280f); up() }
        assertEquals(1, acted.size)
        assertTrue(acted[0].startsWith("delete"))
    }

    @Test fun draggingBackCancels() {
        for (side in listOf(-1, 1)) {
            fresh()
            touch { down(Offset(200f - side * 160f, 150f)); drag(side * 290f); drag(side * -180f); up() }
            assertEquals(emptyList<String>(), acted)
        }
    }

    @Test fun twoInARowActOnTwoTasks() {
        touch { down(Offset(360f, 150f)); drag(-280f); up() }
        touch { down(Offset(360f, 150f)); drag(-280f); up() }
        assertEquals(2, acted.toSet().size)
        assertEquals(38, tasks.size)
    }

    @Test fun rowStaysPutOnceTheListScrolls() {
        touch {
            down(Offset(40f, 600f))
            repeat(10) { moveBy(Offset(0f, -10f)) }
            drag(300f)
        }
        val shown = list.layoutInfo.visibleItemsInfo.map { x("${it.key}") }.toSet()
        touch { up() }
        assertEquals(1, shown.size)
        assertEquals(emptyList<String>(), acted)
    }

    @Test fun catchingAMovingListDoesNotSwipe() {
        rule.mainClock.autoAdvance = false
        rule.onNodeWithTag("list").performTouchInput { swipe(Offset(200f, 700f), Offset(200f, 200f), 80) }
        rule.mainClock.advanceTimeBy(100)
        rule.onNodeWithTag("list").performTouchInput { down(Offset(40f, 400f)); drag(300f); up() }
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        assertEquals(emptyList<String>(), acted)
    }

    @Test fun rowComesBackInPlaceAfterUndo() {
        val before = tasks
        touch { down(Offset(360f, 150f)); drag(-280f); up() }
        val id = acted.single().substringAfter(' ')
        tasks = before
        rule.waitForIdle()
        assertEquals(x("0"), x(id))
    }

    @Test fun tapAndHoldStillWork() {
        row("3").performClick()
        rule.waitForIdle()
        assertEquals(listOf("open 3"), acted)
        acted.clear()
        touch { down(Offset(28f, 24f)); up() }
        assertEquals(listOf("complete 0"), acted)
        acted.clear()
        touch {
            down(Offset(200f, 150f))
            advanceEventTime(600)
            repeat(12) { moveBy(Offset(10f, 10f)) }
            up()
        }
        assertTrue("$acted", acted.any { it.startsWith("move") } && acted.last() == "drop")
        assertTrue("$acted", acted.none { it.startsWith("swiped") || it.startsWith("delete") })
    }
}
