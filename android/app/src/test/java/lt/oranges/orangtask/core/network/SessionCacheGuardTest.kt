package lt.oranges.orangtask.core.network

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

class SessionCacheGuardTest {
    @Test fun delayedOldAccountResultsCannotRepopulateTheNewAccountCache() = runBlocking {
        val tokens = MemoryTokens()
        val guard = SessionCacheGuard(tokens)
        val revision = guard.capture()
        var stored: String? = "old-account"
        guard.replace {
            stored = null
            tokens.newLogin()
        }
        try {
            guard.write(revision) { stored = "delayed-old-account-response" }
            fail("An old account response must be discarded")
        } catch (_: SessionChangedException) {
            assertNull(stored)
        }
    }

    @Test fun accountReplacementWaitsForSuspendedCacheWritesBeforeClearingThem() = runBlocking {
        val tokens = MemoryTokens()
        val guard = SessionCacheGuard(tokens)
        val enteredWrite = CompletableDeferred<Unit>()
        val finishWrite = CompletableDeferred<Unit>()
        val events = mutableListOf<String>()
        val write = launch {
            guard.write(guard.capture()) {
                enteredWrite.complete(Unit)
                finishWrite.await()
                events.add("old-account write")
            }
        }
        enteredWrite.await()
        val replacement = async {
            guard.replace {
                tokens.newLogin()
                events.add("clear and install new account")
            }
        }
        yield()
        assertFalse(replacement.isCompleted)
        finishWrite.complete(Unit)
        write.join()
        replacement.await()
        assertEquals(listOf("old-account write", "clear and install new account"), events)
    }

    @Test fun accessTokenRenewalKeepsPendingCacheWritesForTheSameLogin() = runBlocking {
        val tokens = MemoryTokens()
        val guard = SessionCacheGuard(tokens)
        val revision = guard.capture()
        assertTrue(tokens.replaceAccessToken(revision, "renewed-access"))
        assertEquals("saved", guard.write(revision) { "saved" })
    }

    @Test fun rejectedLoginCannotWriteEvenWhenItsCachedUserIsKeptForRecovery() = runBlocking {
        val tokens = MemoryTokens()
        val guard = SessionCacheGuard(tokens)
        val revision = guard.capture()
        tokens.expireSession(revision)
        try {
            guard.write(revision) { fail("Expired credentials cannot mutate the cache") }
            fail("Expected session change")
        } catch (_: SessionChangedException) {
            assertNull(tokens.refreshToken)
        }
    }

    private class MemoryTokens : SessionTokenAccess {
        private var state = SessionTokens("old-access", "old-refresh", 0)
        override val accessToken get() = state.accessToken
        override val refreshToken get() = state.refreshToken
        override fun snapshot() = state
        fun newLogin() { state = SessionTokens("new-access", "new-refresh", state.revision + 1) }
        override fun replaceAccessToken(expectedRevision: Long, access: String): Boolean {
            if (state.revision != expectedRevision) return false
            state = state.copy(accessToken = access)
            return true
        }
        override fun expireSession(expectedRevision: Long): Boolean {
            if (state.revision != expectedRevision) return false
            state = SessionTokens(null, null, state.revision + 1)
            return true
        }
    }
}
