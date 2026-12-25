package lt.oranges.orangtask.core.network

import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.io.IOException

class TokenAuthenticatorTest {
    private lateinit var server: MockWebServer
    private lateinit var tokens: MemoryTokens
    private lateinit var authenticator: TokenAuthenticator

    @Before fun setUp() {
        server = MockWebServer().apply { start() }
        tokens = MemoryTokens()
        authenticator = TokenAuthenticator(tokens, OkHttpClient.Builder()
            .retryOnConnectionFailure(false).readTimeout(2, TimeUnit.SECONDS).build())
    }

    @After fun tearDown() { server.shutdown() }

    @Test fun refreshesAccessWithoutReplacingTheLogin() {
        server.enqueue(MockResponse().setBody("{\"ok\":true,\"access_token\":\"renewed\"}"))
        val retry = authenticator.authenticate(null, unauthorized())
        assertEquals("Bearer renewed", retry?.header("Authorization"))
        assertEquals("phone-independent-watch-refresh", tokens.refreshToken)
        assertEquals(0L, tokens.snapshot().revision)
        val request = server.takeRequest(1, TimeUnit.SECONDS)!!
        assertEquals("/api/auth/refresh", request.path)
        assertEquals("Bearer phone-independent-watch-refresh", request.getHeader("Authorization"))
    }

    @Test fun temporaryServerFailuresKeepThePersistedLogin() {
        listOf(408, 429, 500, 502, 503).forEach { status ->
            server.enqueue(MockResponse().setResponseCode(status))
            assertNull(authenticator.authenticate(null, unauthorized()))
            assertEquals("phone-independent-watch-refresh", tokens.refreshToken)
            assertEquals("expired-access", tokens.accessToken)
        }
    }

    @Test fun disconnectKeepsThePersistedLogin() {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
        assertNull(authenticator.authenticate(null, unauthorized()))
        assertEquals("phone-independent-watch-refresh", tokens.refreshToken)
    }

    @Test fun rejectedRefreshCredentialEndsTheLogin() {
        server.enqueue(MockResponse().setResponseCode(401))
        assertNull(authenticator.authenticate(null, unauthorized()))
        assertNull(tokens.refreshToken)
        assertNull(tokens.accessToken)
    }

    @Test fun concurrentUnauthorizedRequestsReuseTheAlreadyRefreshedAccess() {
        server.enqueue(MockResponse().setBody("{\"access_token\":\"renewed\"}"))
        assertNotNull(authenticator.authenticate(null, unauthorized()))
        assertEquals("Bearer renewed", authenticator.authenticate(null, unauthorized())?.header("Authorization"))
        assertEquals(1, server.requestCount)
    }

    @Test fun unreadableRefreshResponseKeepsTheLogin() {
        server.enqueue(MockResponse().setBody("temporarily unavailable"))
        assertNull(authenticator.authenticate(null, unauthorized()))
        assertEquals("phone-independent-watch-refresh", tokens.refreshToken)
    }

    @Test fun successfulResponseWithoutAnAccessTokenKeepsTheLogin() {
        server.enqueue(MockResponse().setBody("{\"ok\":true}"))
        assertNull(authenticator.authenticate(null, unauthorized()))
        assertEquals("phone-independent-watch-refresh", tokens.refreshToken)
    }

    @Test fun aWrongPinIsNotAnExpiredLogin() {
        assertNull(authenticator.authenticate(null, pinAnswer("{\"error\":\"Wrong PIN\"}")))
        assertEquals(0, server.requestCount)
        server.enqueue(MockResponse().setBody("{\"access_token\":\"renewed\"}"))
        val retry = authenticator.authenticate(null, pinAnswer("{\"error\":\"Unauthorized\"}"))
        assertEquals("Bearer renewed", retry?.header("Authorization"))
    }

    private fun pinAnswer(body: String): Response = unauthorized().run {
        newBuilder().request(request.newBuilder().url(server.url("/api/auth/pin/verify")).build())
            .body(body.toResponseBody(null)).build()
    }

    @Test fun oldRejectedRefreshCannotLogOutANewerPhoneHandoff() {
        assertOldRefreshCannotChangeNewLogin(MockResponse().setResponseCode(401))
    }

    @Test fun oldSuccessfulRefreshCannotOverwriteANewerPhoneHandoff() {
        assertOldRefreshCannotChangeNewLogin(MockResponse().setBody("{\"access_token\":\"stale-result\"}"))
    }

    @Test fun oldAccountRequestIsNeverSentWithTheNewAccountCredentials() {
        val request = Request.Builder().url(server.url("/api/tasks"))
            .tag(SessionRequest::class.java, SessionRequest(tokens.snapshot().revision)).build()
        tokens.newLogin("new-access", "new-refresh")
        val client = OkHttpClient.Builder().addInterceptor(AuthInterceptor(tokens)).build()
        assertThrows(IOException::class.java) { client.newCall(request).execute().close() }
        assertEquals(0, server.requestCount)
    }

    @Test fun taggedRequestStillUsesTheCurrentLogin() {
        server.enqueue(MockResponse().setBody("{}"))
        val request = Request.Builder().url(server.url("/api/tasks"))
            .tag(SessionRequest::class.java, SessionRequest(tokens.snapshot().revision)).build()
        OkHttpClient.Builder().addInterceptor(AuthInterceptor(tokens)).build()
            .newCall(request).execute().close()
        assertEquals("Bearer expired-access", server.takeRequest(1, TimeUnit.SECONDS)!!.getHeader("Authorization"))
    }

    @Test fun oldUnauthorizedTaggedRequestCannotRetryWithTheNewLogin() {
        val oldResponse = unauthorized()
        val tagged = oldResponse.newBuilder().request(oldResponse.request.newBuilder()
            .tag(SessionRequest::class.java, SessionRequest(tokens.snapshot().revision)).build()).build()
        tokens.newLogin("new-access", "new-refresh")
        assertNull(authenticator.authenticate(null, tagged))
        assertEquals(0, server.requestCount)
        assertEquals("new-refresh", tokens.refreshToken)
    }

    private fun assertOldRefreshCannotChangeNewLogin(response: MockResponse) {
        val arrived = CountDownLatch(1)
        val release = CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                arrived.countDown()
                check(release.await(3, TimeUnit.SECONDS))
                return response
            }
        }
        val worker = Executors.newSingleThreadExecutor()
        try {
            val future = worker.submit<Request?> { authenticator.authenticate(null, unauthorized()) }
            assertTrue(arrived.await(2, TimeUnit.SECONDS))
            tokens.newLogin("new-access", "new-watch-refresh")
            release.countDown()
            assertNull(future.get(3, TimeUnit.SECONDS))
            assertEquals("new-access", tokens.accessToken)
            assertEquals("new-watch-refresh", tokens.refreshToken)
        } finally {
            release.countDown()
            worker.shutdownNow()
        }
    }

    private fun unauthorized(): Response = Response.Builder()
        .request(Request.Builder().url(server.url("/api/auth/me"))
            .header("Authorization", "Bearer expired-access").build())
        .protocol(Protocol.HTTP_1_1).code(401).message("Unauthorized").build()

    private class MemoryTokens : SessionTokenAccess {
        @Volatile private var state = SessionTokens("expired-access", "phone-independent-watch-refresh", 0)
        override val accessToken get() = state.accessToken
        override val refreshToken get() = state.refreshToken
        override fun snapshot() = state
        @Synchronized override fun replaceAccessToken(expectedRevision: Long, access: String): Boolean {
            if (state.revision != expectedRevision || state.refreshToken == null) return false
            state = state.copy(accessToken = access)
            return true
        }
        @Synchronized override fun expireSession(expectedRevision: Long): Boolean {
            if (state.revision != expectedRevision) return false
            state = SessionTokens(null, null, state.revision + 1)
            return true
        }
        @Synchronized fun newLogin(access: String, refresh: String) {
            state = SessionTokens(access, refresh, state.revision + 1)
        }
    }
}
