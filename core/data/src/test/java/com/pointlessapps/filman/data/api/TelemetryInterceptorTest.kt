package com.pointlessapps.filman.data.api

import com.pointlessapps.filman.data.telemetry.FailureAggregator
import com.pointlessapps.filman.data.telemetry.IoFailures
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
    private val recorded = mutableListOf<String>()
    private val previousAggregator = IoFailures.aggregator
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer().also { it.start() }
        // A zero window sends every failure straight to the sink.
        IoFailures.aggregator = FailureAggregator(windowMs = 0L) { recorded += it.keys }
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
        IoFailures.aggregator = previousAggregator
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
    fun `server error on monitored host is a breadcrumb and an aggregated failure, never an event`() {
        server.enqueue(MockResponse().setResponseCode(503))
        call(monitored = true)
        assertEquals(listOf("network:http_5xx"), crumbs)
        assertTrue(events.isEmpty())
        assertEquals(listOf("http|${server.hostName}|HTTP 503"), recorded)
    }

    @Test
    fun `server error on third party host is only a breadcrumb`() {
        server.enqueue(MockResponse().setResponseCode(500))
        call(monitored = false)
        assertEquals(listOf("network:http_5xx"), crumbs)
        assertTrue(events.isEmpty() && recorded.isEmpty())
    }

    @Test
    fun `io failure is aggregated and rethrown without an event`() {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
        val result = call(monitored = true)
        assertTrue(result.exceptionOrNull() is IOException)
        assertTrue(events.isEmpty())
        assertEquals(1, recorded.size)
        assertTrue(recorded.single().startsWith("http|${server.hostName}|"))
    }
}
