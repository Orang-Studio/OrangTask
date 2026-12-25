package lt.oranges.orangtask.tasks

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class SwipeActionTest {
    @Test fun actsOnlyPastHalfOfTheRow() {
        assertEquals(null, swipeAction(199f, 400, done = false))
        assertEquals(SwipeAction.COMPLETE, swipeAction(200f, 400, done = false))
        assertEquals(null, swipeAction(-199f, 400, done = false))
        assertEquals(SwipeAction.DELETE, swipeAction(-200f, 400, done = false))
        assertEquals(null, swipeAction(-200f, 0, done = false))
    }

    @Test fun aDoneTaskCanOnlyBeDeleted() {
        assertEquals(null, swipeAction(400f, 400, done = true))
        assertEquals(SwipeAction.DELETE, swipeAction(-400f, 400, done = true))
    }

    @Test fun startsOnlyOnAClearlySidewaysMove() {
        fun at(degrees: Int) = Math.toRadians(degrees.toDouble()).let {
            startsSwipe(Offset(100 * cos(it).toFloat(), 100 * sin(it).toFloat()))
        }
        assertEquals(emptyList<Int>(), listOf(0, 15, 25, 165, 180, -15).filterNot(::at))
        assertEquals(emptyList<Int>(), listOf(30, 45, 60, 90, 120, 150, -30, -90).filter(::at))
    }
}
