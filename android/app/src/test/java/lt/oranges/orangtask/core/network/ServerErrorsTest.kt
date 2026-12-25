package lt.oranges.orangtask.core.network

import lt.oranges.orangtask.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class ServerErrorsTest {
    @Test fun knownErrorsGetAnAppText() {
        assertEquals(R.string.import_too_big, serverErrorText("The export is too large"))
        assertEquals(R.string.error_webhook_url, serverErrorText("Webhook URL must be http or https"))
        assertEquals(R.string.error_too_long, serverErrorText("title must be at most 500 characters"))
        assertNull(serverErrorText("Something new"))
    }

    @Test fun theServerStillSendsTheseTexts() {
        val source = File("../../backend/src").walk().filter { it.extension == "ts" }.joinToString("") { it.readText() }
        assertEquals(emptyList<String>(), SERVER_ERRORS.keys.filterNot { "'$it'" in source })
    }
}
