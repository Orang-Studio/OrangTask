package lt.oranges.orangtask.core.network

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Test

class BigTransferTest {
    @Test fun onlyImportsAndExportsWaitLonger() {
        val seen = mutableListOf<Int>()
        val client = OkHttpClient.Builder()
            .addInterceptor(::waitForBigTransfers)
            .addInterceptor { seen += it.readTimeoutMillis(); it.proceed(it.request()) }
            .build()
        MockWebServer().use { server ->
            listOf("/api/user/import/orangtask", "/api/user/import/google-keep", "/api/user/export", "/api/lists").forEach {
                server.enqueue(MockResponse())
                client.newCall(Request.Builder().url(server.url(it)).build()).execute().close()
            }
        }
        assertEquals(listOf(300_000, 300_000, 300_000, 10_000), seen)
    }
}
