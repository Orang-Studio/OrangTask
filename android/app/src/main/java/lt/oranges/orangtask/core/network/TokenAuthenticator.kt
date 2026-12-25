package lt.oranges.orangtask.core.network

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.Authenticator
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.Route
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TokenAuthenticator internal constructor(
    private val tokenStore: SessionTokenAccess,
    private val refreshClient: OkHttpClient,
) : Authenticator {
    @Inject constructor(tokenStore: TokenStore) : this(tokenStore, OkHttpClient())

    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()

    override fun authenticate(route: Route?, response: Response): Request? {
        val path = response.request.url.encodedPath
        if (path.endsWith("/api/auth/refresh") || path.endsWith("/api/auth/login") ||
            path.endsWith("/api/auth/register") ||
            (path.endsWith("/api/auth/pin/verify") && saysWrongPin(response.code, response.peekBody(1000).string()))
        ) return null
        if (responseCount(response) >= 2) return null

        val failedAccess = response.request.header("Authorization")?.removePrefix("Bearer ")
        synchronized(lock) {
            val session = tokenStore.snapshot()
            val expected = response.request.tag(SessionRequest::class.java)?.revision
            if (expected != null && expected != session.revision) return null
            val refresh = session.refreshToken ?: return null
            val current = session.accessToken
            if (current != null && current != failedAccess) return retryWith(response, current)

            val refreshRequest = Request.Builder()
                .url(response.request.url.newBuilder().encodedPath("/api/auth/refresh").query(null).build())
                .header("X-Platform", "android")
                .header("Authorization", "Bearer $refresh")
                .post(ByteArray(0).toRequestBody(null))
                .build()

            return try {
                refreshClient.newCall(refreshRequest).execute().use { res ->
                    if (!res.isSuccessful) {
                        // /me's original 401 can also mean refresh is temporarily unavailable.
                        // Only rejection of the refresh credential ends the stored login.
                        if (res.code == 401) tokenStore.expireSession(session.revision)
                        return null
                    }
                    val newAccess = json
                        .decodeFromString(OkResponse.serializer(), res.body?.string().orEmpty())
                        .accessToken?.takeIf { it.isNotBlank() } ?: return null
                    if (!tokenStore.replaceAccessToken(session.revision, newAccess)) return null
                    retryWith(response, newAccess)
                }
            } catch (_: IOException) {
                null
            } catch (_: SerializationException) {
                null
            }
        }
    }

    private fun retryWith(response: Response, access: String): Request = response.request.newBuilder()
        .header("Authorization", "Bearer $access").build()

    private fun responseCount(response: Response): Int {
        var count = 1
        var prior = response.priorResponse
        while (prior != null) {
            count++
            prior = prior.priorResponse
        }
        return count
    }
}
