package lt.oranges.orangtask.core.network

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/** Request-local login identity; access-token renewal does not change it. */
data class SessionRequest(val revision: Long)

class SessionChangedException : CancellationException("The signed-in account changed")

/** Serializes cache writes with account replacement, including suspended Room writes. */
@Singleton
class SessionCacheGuard internal constructor(private val tokens: SessionTokenAccess) {
    @Inject constructor(tokens: TokenStore) : this(tokens as SessionTokenAccess)

    private val mutex = Mutex()

    fun capture(): Long = tokens.snapshot().revision

    fun ensureCurrent(revision: Long) {
        val current = tokens.snapshot()
        if (current.revision != revision || current.refreshToken.isNullOrBlank()) throw SessionChangedException()
    }

    suspend fun <T> write(revision: Long, block: suspend () -> T): T = mutex.withLock {
        currentCoroutineContext().ensureActive()
        ensureCurrent(revision)
        block()
    }

    suspend fun <T> replace(block: suspend () -> T): T = mutex.withLock { block() }
}
