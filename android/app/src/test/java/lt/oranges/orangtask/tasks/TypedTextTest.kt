package lt.oranges.orangtask.tasks

import org.junit.Assert.assertEquals
import org.junit.Test

class TypedTextTest {
    @Test fun untouchedTextFollowsOtherDevices() {
        val field = TypedText("Milk")
        field.follow("Oat milk")
        assertEquals("Oat milk", field.text)
    }

    @Test fun typedTextStays() {
        val field = TypedText("Milk")
        field.text = "Milk and bread"
        field.follow("Oat milk")
        assertEquals("Milk and bread", field.text)
    }

    @Test fun savedTypingFollowsAgain() {
        val field = TypedText("Milk")
        field.text = "Bread "
        field.follow("Bread")
        assertEquals("Bread ", field.text)
        field.follow("Rye bread")
        assertEquals("Rye bread", field.text)
    }
}
