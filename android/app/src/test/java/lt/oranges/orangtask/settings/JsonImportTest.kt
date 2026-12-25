package lt.oranges.orangtask.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class JsonImportTest {
    @Test fun acceptsAnExport() {
        assertTrue(isOrangTaskExport("""{"format":"orangtask","version":3,"lists":[],"tasks":[{"title":"Buy milk"}]}"""))
        assertTrue(isOrangTaskExport("""{"scratchpads":[{"title":"Ideas"}]}"""))
    }

    @Test fun refusesOtherFiles() {
        listOf("", "hello", "[]", "{}", """{"tasks":[]}""", """{"tasks":"no"}""", """{"tasks":["a"]}""", """{"tasks":[""")
            .forEach { assertFalse(it, isOrangTaskExport(it)) }
    }

    @Test fun readsAFileUpToTheLimit() {
        assertEquals("ąb", readExport("\uFEFFąb".byteInputStream(), max = 6))
        assertThrows(ImportTooBig::class.java) { readExport("1234567".byteInputStream(), max = 6) }
    }
}
