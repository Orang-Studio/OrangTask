package lt.oranges.orangtask.companion

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import lt.oranges.orangtask.core.network.AuthInterceptor
import lt.oranges.orangtask.core.network.SessionRequest
import lt.oranges.orangtask.core.network.SessionTokenAccess
import lt.oranges.orangtask.core.network.SessionTokens
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.logging.HttpLoggingInterceptor
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.io.IOException
import java.util.Collections
import java.util.concurrent.TimeUnit

class CompanionApiTest {
    private lateinit var server: MockWebServer
    private lateinit var tokens: PhoneTokens
    private lateinit var client: OkHttpClient
    private lateinit var retrofit: Retrofit
    private val json = Json { ignoreUnknownKeys = true }
    private val logs = Collections.synchronizedList(mutableListOf<String>())
    private var observedRevision: Long? = null

    @Before fun setUp() {
        server = MockWebServer().apply { start() }
        tokens = PhoneTokens()
        val appLogger = HttpLoggingInterceptor { logs += it }.apply {
            level = HttpLoggingInterceptor.Level.BODY
        }
        val networkLogger = HttpLoggingInterceptor { logs += it }.apply {
            level = HttpLoggingInterceptor.Level.BODY
        }
        client = OkHttpClient.Builder()
            .callTimeout(2, TimeUnit.SECONDS)
            .addInterceptor(AuthInterceptor(tokens))
            .addInterceptor { chain ->
                observedRevision = chain.request().tag(SessionRequest::class.java)?.revision
                chain.proceed(chain.request())
            }
            .addInterceptor(appLogger)
            .addNetworkInterceptor(networkLogger)
            .build()
        // Retrofit callers may supply a wrapper instead of an OkHttpClient as their factory.
        val wrappedFactory = Call.Factory { request -> client.newCall(request) }
        retrofit = Retrofit.Builder().baseUrl(server.url("/"))
            .callFactory(wrappedFactory)
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
        assertFalse(retrofit.callFactory() is OkHttpClient)
    }

    @After fun tearDown() { server.shutdown() }

    @Test fun wrappedRetrofitFactoryUsesTypedClientWithoutLosingAuthTagsOrSerialization() = runBlocking {
        server.enqueue(MockResponse().setBody("""
            {"user":{"id":"person-1","email":"person@example.invalid","pin_enabled":true},
             "access_token":"independent-watch-access","refresh_token":"independent-watch-refresh"}
        """.trimIndent()))
        val api = createCompanionApi(retrofit, client)
        val grant = api.provision(
            CompanionSessionRequest("phone-refresh-secret", "watch-install-1"), SessionRequest(42),
        )
        assertEquals("independent-watch-access", grant.accessToken)
        assertEquals("independent-watch-refresh", grant.refreshToken)
        assertNotEquals(tokens.refreshToken, grant.refreshToken)
        assertEquals("person-1", grant.user?.id)
        assertEquals(true, grant.user?.pinEnabled)
        val request = server.takeRequest(1, TimeUnit.SECONDS)!!
        assertEquals("POST", request.method)
        assertEquals("/api/auth/companion-session", request.path)
        assertEquals("Bearer phone-access-secret", request.getHeader("Authorization"))
        assertEquals("android", request.getHeader("X-Platform"))
        assertEquals(42L, observedRevision)
        val body = json.parseToJsonElement(request.body.readUtf8()).jsonObject
        assertEquals("phone-refresh-secret", body["refresh_token"]?.jsonPrimitive?.content)
        assertEquals("watch-install-1", body["device_id"]?.jsonPrimitive?.content)
        assertTrue("Companion tokens must not reach application or network body loggers", logs.isEmpty())
    }

    @Test fun provisioningCannotSendAnOldPhoneRequestWithANewAccountLogin() {
        val api = createCompanionApi(retrofit, client)
        tokens.changeLogin()
        assertThrows(IOException::class.java) {
            runBlocking { api.provision(CompanionSessionRequest("phone-refresh-secret", "watch-install-1"), SessionRequest(42)) }
        }
        assertEquals(0, server.requestCount)
        assertTrue(logs.isEmpty())
    }

    private class PhoneTokens : SessionTokenAccess {
        @Volatile private var state = SessionTokens("phone-access-secret", "phone-refresh-secret", 42)
        override val accessToken get() = state.accessToken
        override val refreshToken get() = state.refreshToken
        override fun snapshot() = state
        override fun replaceAccessToken(expectedRevision: Long, access: String) = false
        override fun expireSession(expectedRevision: Long) = false
        fun changeLogin() { state = SessionTokens("different-account-access", "different-account-refresh", 43) }
    }
}
