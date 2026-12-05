package com.pointlessapps.filman.data.api

import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaybackOkHttpClientTest {
    @Test
    fun `applyPlaybackHeadersToRequest replaces referer and origin`() {
        val request = Request.Builder()
            .url("https://cdn.example.test/hls2/master.m3u8")
            .header("Referer", "https://cdn.example.test/hls2/master.m3u8")
            .build()
        val applied = applyPlaybackHeadersToRequest(
            request,
            mapOf(
                "Referer" to "https://bysesukior.com/",
                "Origin" to "https://bysesukior.com",
                "User-Agent" to "Mozilla/5.0",
            ),
        )
        assertEquals("https://bysesukior.com/", applied.header("Referer"))
        assertEquals("https://bysesukior.com", applied.header("Origin"))
        assertEquals("Mozilla/5.0", applied.header("User-Agent"))
    }

    @Test
    fun `applyPlaybackHeadersToRequest ignores blank values`() {
        val request = Request.Builder().url("https://cdn.example.test/a").build()
        val applied = applyPlaybackHeadersToRequest(
            request,
            mapOf("Referer" to "", "Origin" to "https://bysesukior.com"),
        )
        assertNull(applied.header("Referer"))
        assertEquals("https://bysesukior.com", applied.header("Origin"))
    }

    @Test
    fun `playback client sends headers on redirects`() {
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setResponseCode(302)
                .setHeader("Location", "/hls2/seg.ts"),
        )
        server.enqueue(MockResponse().setBody("ok"))
        server.start()
        try {
            val client = createPlaybackOkHttpClient {
                mapOf(
                    "Referer" to "https://bysesukior.com/",
                    "Origin" to "https://bysesukior.com",
                    "User-Agent" to "Mozilla/5.0",
                )
            }
            client.newCall(Request.Builder().url(server.url("/master.m3u8")).build()).execute()
                .use { response ->
                    assertEquals(200, response.code)
                }
            val first = server.takeRequest()
            val second = server.takeRequest()
            assertEquals("https://bysesukior.com/", first.getHeader("Referer"))
            assertEquals("https://bysesukior.com", first.getHeader("Origin"))
            assertEquals("https://bysesukior.com/", second.getHeader("Referer"))
            assertEquals("https://bysesukior.com", second.getHeader("Origin"))
            assertEquals("Mozilla/5.0", second.getHeader("User-Agent"))
        } finally {
            server.shutdown()
        }
    }
}
