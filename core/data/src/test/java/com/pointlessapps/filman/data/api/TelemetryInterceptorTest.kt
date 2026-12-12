package com.pointlessapps.filman.data.api

import com.pointlessapps.filman.data.telemetry.Telemetry
import com.pointlessapps.filman.data.telemetry.TelemetryLevel
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

class TelemetryInterceptorTest {
    private val crumbs = mutableListOf<String>()
    private val events = mutableListOf<Pair<String, Map<String, String?>>>()
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer().also { it.start() }
        Telemetry.instance = object : Telemetry {
            override fun breadcrumb(category: String, message: String, data: Map<String, String?>) {
                crumbs += "$category:$message"
            }

            override fun event(
                name: String,
                level: TelemetryLevel,
                tags: Map<String, String?>,
                extras: Map<String, String?>,
            ) {
                events += name to tags
            }

            override fun error(throwable: Throwable, tags: Map<String, String?>, extras: Map<String, String?>) = Unit
        }
    }

    @After
    fun tearDown() {
        server.shutdown()
        Telemetry.instance = Telemetry.NoOp
    }

    private fun call(monitored: Boolean): Result<Int> {
        val client = OkHttpClient.Builder()
            .addInterceptor(TelemetryInterceptor(if (monitored) setOf(server.hostName) else emptySet()))
            .build()
        return runCatching {
            client.newCall(Request.Builder().url(server.url("/secret/path?token=1")).build())
                .execute().use { it.code }
        }
    }

    @Test
    fun `success logs nothing`() {
        server.enqueue(MockResponse().setBody("ok"))
        assertEquals(200, call(monitored = true).getOrThrow())
        assertTrue(crumbs.isEmpty() && events.isEmpty())
    }

    @Test
    fun `server error on monitored host is an event without path or query`() {
        server.enqueue(MockResponse().setResponseCode(503))
        call(monitored = true)
        assertEquals(listOf("network:http_5xx"), crumbs)
        val (name, tags) = events.single()
        assertEquals("http_server_error", name)
        assertEquals("503", tags["status"])
        assertTrue(tags.values.none { it?.contains("secret") == true || it?.contains("token") == true })
    }

    @Test
    fun `server error on third party host is only a breadcrumb`() {
        server.enqueue(MockResponse().setResponseCode(500))
        call(monitored = false)
        assertEquals(listOf("network:http_5xx"), crumbs)
        assertTrue(events.isEmpty())
    }

    @Test
    fun `io failure on monitored host is an event and is rethrown`() {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
        val result = call(monitored = true)
        assertTrue(result.exceptionOrNull() is IOException)
        assertEquals("network_failure", events.single().first)
    }
}
