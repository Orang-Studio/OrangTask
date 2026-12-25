package lt.oranges.orangtask.core.sync

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RefreshLoopTest {
    @Test fun aLongSeriesOfEventsStillRefreshes() = runBlocking {
        val requests = Channel<Long>(Channel.CONFLATED)
        var server = 0
        var shown = 0
        var refreshes = 0
        val loop = launch {
            refreshLoop(requests, waitMs = 50) {
                val answer = server
                delay(60)
                shown = answer
                refreshes++
            }
        }
        repeat(40) {
            server++
            requests.trySend(1)
            delay(20)
            if (it == 30) assertTrue("nothing refreshed during the series", refreshes > 0)
        }
        delay(400)
        assertEquals(40, shown)
        assertTrue("one refresh per event", refreshes < 20)
        loop.cancel()
    }

    @Test fun aFailedRefreshDoesNotStopTheNextOne() = runBlocking {
        val requests = Channel<Long>(Channel.CONFLATED)
        var calls = 0
        val loop = launch { refreshLoop(requests, waitMs = 1) { calls++; error("offline") } }
        repeat(2) { requests.trySend(1); delay(100) }
        assertEquals(2, calls)
        loop.cancel()
    }
}
