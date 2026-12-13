package com.pointlessapps.filman.data.telemetry

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class UmamiAnalyticsTest {

    private val server = MockWebServer().apply { start() }
    private val client = OkHttpClient()
    private var enabled = true

    private val info = UmamiClientInfo(
        device = "tv",
        os = "Android 14",
        browser = "Tiwi 2.110",
        screen = "1920x1080",
        language = "pl-PL",
    )

    private fun analytics(throttle: EventThrottle = EventThrottle(maxPerWindow = 60)) = UmamiAnalytics(
        baseUrl = server.url("/").toString(),
        websiteId = "site-1",
        hostname = "android",
        installId = { "install-1" },
        clientInfo = info,
        isEnabled = { enabled },
        client = { client },
        throttle = throttle,
    )

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun takePayload(): Pair<JsonObject, String?> {
        val request = server.takeRequest(5, TimeUnit.SECONDS) ?: error("no request")
        assertEquals("/api/send", request.path)
        val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
        assertEquals("event", body["type"]!!.jsonPrimitive.content)
        return body["payload"]!!.jsonObject to request.getHeader("User-Agent")
    }

    @Test
    fun `track sends the install id, client info and data, attributed to the last screen`() {
        server.enqueue(MockResponse().setBody("""{"cache":"tok"}"""))
        server.enqueue(MockResponse().setBody("{}"))
        val analytics = analytics()

        analytics.screen("WatchHistory")
        val (view, ua) = takePayload()
        assertEquals("/watch-history", view["url"]!!.jsonPrimitive.content)
        assertEquals("WatchHistory", view["title"]!!.jsonPrimitive.content)
        assertNull(view["name"])
        assertFalse("okhttp agents are dropped by Umami as bots", ua!!.contains("okhttp"))

        analytics.track("row_generated", mapOf("scope" to "home", "index" to 3, "mixed" to true, "skip" to null))
        val (event, _) = takePayload()
        assertEquals("row_generated", event["name"]!!.jsonPrimitive.content)
        assertEquals("/watch-history", event["url"]!!.jsonPrimitive.content)
        assertEquals("install-1", event["id"]!!.jsonPrimitive.content)
        assertEquals("site-1", event["website"]!!.jsonPrimitive.content)
        assertEquals("tv", event["device"]!!.jsonPrimitive.content)
        assertEquals("Android 14", event["os"]!!.jsonPrimitive.content)
        val data = event["data"]!!.jsonObject
        assertEquals("home", data["scope"]!!.jsonPrimitive.content)
        assertEquals(3, data["index"]!!.jsonPrimitive.int)
        assertEquals(true, data["mixed"]!!.jsonPrimitive.content.toBoolean())
        assertFalse(data.containsKey("skip"))
    }

    @Test
    fun `the session cache token from a response is sent with the next event`() {
        server.enqueue(MockResponse().setBody("""{"cache":"tok-1"}"""))
        server.enqueue(MockResponse().setBody("{}"))
        val analytics = analytics()

        analytics.track("app_open")
        server.takeRequest(5, TimeUnit.SECONDS)
        // The token is read on OkHttp's callback thread; wait for it before the next send.
        repeat(100) { if (analytics.cacheToken == null) Thread.sleep(20) }
        assertEquals("tok-1", analytics.cacheToken)
        analytics.track("app_foreground")
        val second = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("tok-1", second.getHeader("x-umami-cache"))
    }

    @Test
    fun `nothing is sent while disabled`() {
        enabled = false
        val analytics = analytics()
        analytics.screen("Home")
        analytics.track("app_open")
        assertNull(server.takeRequest(300, TimeUnit.MILLISECONDS))
    }

    @Test
    fun `urls in values are scrubbed and long names are cut to the Umami limit`() {
        server.enqueue(MockResponse().setBody("{}"))
        analytics().track("x".repeat(80), mapOf("host" to "https://cdn.test/a.m3u8?token=secret"))
        val (event, _) = takePayload()
        assertEquals(50, event["name"]!!.jsonPrimitive.content.length)
        assertEquals("https://cdn.test/a.m3u8", event["data"]!!.jsonObject["host"]!!.jsonPrimitive.content)
    }

    @Test
    fun `the throttle caps a runaway event loop`() {
        repeat(3) { server.enqueue(MockResponse().setBody("{}")) }
        val analytics = analytics(EventThrottle(maxPerWindow = 2, clock = { 0L }))
        repeat(5) { analytics.track("loop") }
        assertTrue(server.takeRequest(5, TimeUnit.SECONDS) != null)
        assertTrue(server.takeRequest(5, TimeUnit.SECONDS) != null)
        assertNull(server.takeRequest(300, TimeUnit.MILLISECONDS))
    }

    @Test
    fun `routeToUrl uses the route name only`() {
        assertEquals("/home", UmamiAnalytics.routeToUrl("Home"))
        assertEquals("/tv-shows", UmamiAnalytics.routeToUrl("TvShows"))
        assertEquals("/details", UmamiAnalytics.routeToUrl("Details(url=https://x/y, title=Secret)"))
        assertEquals("/unknown", UmamiAnalytics.routeToUrl(""))
    }

    @Test
    fun `nextPlayMilestone reports each milestone once, jumping to the highest reached`() {
        assertNull(nextPlayMilestone(percent = 10, lastReported = 0))
        assertEquals(25, nextPlayMilestone(percent = 30, lastReported = 0))
        assertNull(nextPlayMilestone(percent = 40, lastReported = 25))
        assertEquals(75, nextPlayMilestone(percent = 80, lastReported = 25))
        assertEquals(90, nextPlayMilestone(percent = 100, lastReported = 75))
        assertNull(nextPlayMilestone(percent = 100, lastReported = 90))
    }
}
