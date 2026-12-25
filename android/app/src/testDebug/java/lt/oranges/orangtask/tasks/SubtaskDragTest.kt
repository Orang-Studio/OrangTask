package lt.oranges.orangtask.tasks

import android.app.Application
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.TextToolbarStatus
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextRange
import lt.oranges.orangtask.core.db.TaskEntity
import lt.oranges.orangtask.core.i18n.RemoteI18n
import lt.oranges.orangtask.ui.theme.OrangTaskTheme
import lt.oranges.orangtask.ui.theme.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w400dp-h800dp-mdpi")
class SubtaskDragTest {
    @get:Rule val rule = createComposeRule()

    private val acted = mutableListOf<String>()
    private var tasks by mutableStateOf(emptyList<TaskEntity>())
    private val scroll = ScrollState(0)
    private var toolbars = 0
    private var canEdit by mutableStateOf(true)
    private val toolbar = object : TextToolbar {
        override val status = TextToolbarStatus.Hidden
        override fun hide() {}
        override fun showMenu(
            rect: Rect,
            onCopyRequested: (() -> Unit)?,
            onPasteRequested: (() -> Unit)?,
            onCutRequested: (() -> Unit)?,
            onSelectAllRequested: (() -> Unit)?,
        ) { toolbars++ }
    }

    @Before fun show() {
        RemoteI18n.init(RuntimeEnvironment.getApplication())
        tasks = List(100) { task("$it") }
        rule.setContent { Sheet() }
    }

    @Composable private fun Sheet() {
        OrangTaskTheme(mode = ThemeMode.LIGHT) {
            CompositionLocalProvider(LocalTextToolbar provides toolbar) {
                val focus = LocalFocusManager.current
                val reorder = rememberColumnReorderState(
                    onMove = { from, to ->
                        acted += "move"
                        tasks = tasks.toMutableList().apply {
                            val at = indexOfFirst { it.id == to }
                            add(at, removeAt(indexOfFirst { it.id == from }))
                        }
                    },
                    onDrop = { acted += "drop" },
                )
                Column(
                    Modifier.fillMaxSize().testTag("sheet")
                        .scrollWhileReordering(reorder, scroll).verticalScroll(scroll),
                ) {
                    Column(Modifier.reorderRows(reorder)) {
                        reorder.keys = tasks.map { it.id }
                        tasks.forEach { task ->
                            key(task.id) {
                                Box(
                                    Modifier.testTag("row ${task.id}")
                                        .graphicsLayer {
                                            translationY = if (reorder.draggingKey == task.id) reorder.draggingOffset else 0f
                                        }
                                        .reorderOnHold(reorder, task.id, onStart = {
                                            acted += "start"
                                            focus.clearFocus()
                                        }),
                                ) {
                                    SubtaskRow(
                                        subtask = task,
                                        canEdit = canEdit,
                                        onToggle = { acted += "toggle" },
                                        onRename = { acted += "rename ${task.id} $it" },
                                        onDelete = { acted += "delete" },
                                        onDraftChanged = {},
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun task(id: String) = TaskEntity(
        id = id, listId = "l", listName = null, parentId = "p", createdBy = null, assignedTo = null,
        assigneeName = null, assigneeAvatar = null, title = "Subtask $id", notes = null, priority = "none",
        status = "todo", dueDate = null, dueAtMillis = null, startDate = null, startAtMillis = null,
        completedAt = null, position = id.toInt(), recurrenceRule = null, tagIds = emptyList(),
        tagNames = emptyList(), subtaskCount = 0, createdAt = null, updatedAt = null,
    )

    private fun title(id: String) = rule.onNode(hasSetTextAction() and hasText("Subtask $id"))
    private fun middle(id: String) = title(id).getBoundsInRoot().let { Offset(60f, (it.top.value + it.bottom.value) / 2) }
    private fun focused() = rule.onAllNodes(isFocused() and hasSetTextAction()).fetchSemanticsNodes().size
    private fun selection(id: String) =
        title(id).fetchSemanticsNode().config.getOrNull(SemanticsProperties.TextSelectionRange)

    private fun touch(block: TouchInjectionScope.() -> Unit) {
        rule.onNodeWithTag("sheet").performTouchInput(block)
        rule.waitForIdle()
    }

    // the finger rests well past the long press time of the text field
    private fun hold(at: Offset) {
        touch { down(at) }
        rule.mainClock.advanceTimeBy(900)
        rule.waitForIdle()
    }

    private fun onlyDragged() {
        assertEquals(0, focused())
        assertEquals(0, toolbars)
        assertEquals(1, acted.count { it == "start" })
        assertEquals("drop", acted.last())
    }

    @Test fun holdAndMoveOnlyDrags() {
        hold(middle("2"))
        assertEquals(0, focused())
        touch { repeat(10) { moveBy(Offset(0f, 10f)) }; up() }
        onlyDragged()
        assertTrue("$acted", tasks.indexOfFirst { it.id == "2" } > 2)
        assertEquals(TextRange.Zero, selection("2")?.let { TextRange(it.length) })
    }

    @Test fun holdAndReleaseDoesNothing() {
        hold(middle("2"))
        touch { up() }
        onlyDragged()
        assertEquals(listOf("start", "drop"), acted)
    }

    @Test fun tapEditsTheTitle() {
        val at = middle("2")
        touch { down(at); up() }
        assertEquals(1, focused())
        assertEquals(emptyList<String>(), acted)
    }

    @Test fun viewerCannotTouchARow() {
        val at = middle("2")
        canEdit = false
        rule.waitForIdle()
        for (x in listOf(10f, 60f, 388f)) touch { down(Offset(x, at.y)); up() }
        assertEquals(0, focused())
        assertEquals(emptyList<String>(), acted)
        canEdit = true
        rule.waitForIdle()
        for (x in listOf(10f, 388f)) touch { down(Offset(x, at.y)); up() }
        assertEquals(listOf("toggle", "delete"), acted)
    }

    @Test fun holdWhileEditingSavesAndDrags() {
        val edited = middle("2")
        for (held in listOf(edited, middle("4"))) {
            acted.clear()
            touch { down(edited); up() }
            rule.onNode(isFocused() and hasSetTextAction()).performTextInput("x")
            assertEquals(1, focused())
            hold(held)
            touch { up() }
            onlyDragged()
            assertEquals("$acted", 1, acted.count { it.startsWith("rename 2") })
            rule.mainClock.advanceTimeBy(1000)
        }
    }

    @Test fun scrollsAtTheEdgesAndStaysUnderTheFinger() {
        rule.mainClock.autoAdvance = false
        val from = middle("3")
        rule.onNodeWithTag("sheet").performTouchInput { down(from) }
        rule.mainClock.advanceTimeBy(500)
        rule.onNodeWithTag("sheet").performTouchInput { moveTo(Offset(60f, 770f)) }
        rule.mainClock.advanceTimeBy(3000)
        assertTrue("${scroll.value}", scroll.value > 500)
        assertTrue("${tasks.indexOfFirst { it.id == "3" }}", tasks.indexOfFirst { it.id == "3" } > 20)
        assertEquals(770f, middle("3").y, 40f)
        rule.mainClock.advanceTimeBy(8000)
        assertEquals(scroll.maxValue, scroll.value)
        assertEquals(99, tasks.indexOfFirst { it.id == "3" })
        rule.onNodeWithTag("sheet").performTouchInput { moveTo(Offset(60f, 30f)) }
        rule.mainClock.advanceTimeBy(12000)
        assertEquals(0, scroll.value)
        rule.onNodeWithTag("sheet").performTouchInput { up() }
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        onlyDragged()
        assertTrue(tasks.indexOfFirst { it.id == "3" } < 2)
    }
}
