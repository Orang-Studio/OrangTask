package lt.oranges.orangtask.core.network

import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AuthInterceptor internal constructor(private val tokenStore: SessionTokenAccess) : Interceptor {
    @Inject constructor(tokenStore: TokenStore) : this(tokenStore as SessionTokenAccess)

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val session = tokenStore.snapshot()
        val expected = request.tag(SessionRequest::class.java)?.revision
        if (expected != null && (expected != session.revision || session.refreshToken == null)) {
            throw IOException("The login changed before the request was sent")
        }
        val builder = chain.request().newBuilder()
            .header("X-Platform", "android")

        if (chain.request().header("Authorization") == null) {
            session.accessToken?.let { builder.header("Authorization", "Bearer $it") }
        }
        return chain.proceed(builder.build())
    }
}
