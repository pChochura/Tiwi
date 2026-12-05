package com.pointlessapps.filman.data.api.extractors

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class ByseFrontendExtractorTest {
    @Test
    fun `proof of work matches the public player fixture`() {
        assertEquals("169", ByseCrypto.solveProofOfWork("validation-fixture", 8, 170))
        assertNull(ByseCrypto.solveProofOfWork("validation-fixture", 8, 169))
    }

    @Test
    fun `proof of work rejects invalid inputs`() {
        assertThrows(IllegalArgumentException::class.java) {
            ByseCrypto.solveProofOfWork("", 8)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ByseCrypto.solveProofOfWork("validation-fixture", 25)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ByseCrypto.solveProofOfWork("invalid-non-ascii-żółw", 8)
        }
    }

    @Test
    fun `playback payload decrypts to the fixture media url`() {
        val decoded = ByseCrypto.decodePlayback(Json.parseToJsonElement(FIXTURE).jsonObject)
        val url = decoded["sources"]!!.jsonArray.first().jsonObject["url"]!!.jsonPrimitive.content
        assertEquals("https://example.com/master.m3u8", url)
    }

    @Test
    fun `tampered playback payload is rejected`() {
        val tampered = FIXTURE.replace("dEjV", "AEjV")
        assertThrows(Exception::class.java) {
            ByseCrypto.decodePlayback(Json.parseToJsonElement(tampered).jsonObject)
        }
    }

    @Test
    fun `video id is taken from embed paths`() {
        assertEquals(
            "18zevmdbrhpy",
            ByseCrypto.extractVideoId("https://bysekoze.com/e/18zevmdbrhpy/Heads_of_State_2025_MULT"),
        )
        assertEquals(
            "test_video-123",
            ByseCrypto.extractVideoId("https://streamlyplayero.online/e/test_video-123"),
        )
        assertNull(ByseCrypto.extractVideoId("https://example.com/other/path"))
    }

    @Test
    fun `extractor solves the challenge and returns playback headers`() {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.endsWith("/captcha/verify") -> {
                        val solution = Json.parseToJsonElement(request.body.readUtf8())
                            .jsonObject["solution"]!!
                            .jsonPrimitive
                            .content
                        assertEquals("169", solution)
                        MockResponse().setBody("""{"status":"ok","token":"captcha-token"}""")
                    }

                    path.endsWith("/captcha") -> MockResponse().setBody(
                        """{"pow_nonce":"validation-fixture","pow_difficulty":8,"pow_token":"pow-token"}""",
                    )

                    path.endsWith("/playback") -> {
                        assertEquals("captcha-token", request.getHeader("X-Captcha-Token"))
                        MockResponse().setBody("""{"playback":$FIXTURE}""")
                    }

                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val embedUrl = server.url("/e/mockvid123").toString()
            val extracted = ByseFrontendExtractor(OkHttpClient()).extract(embedUrl)
            assertEquals("https://example.com/master.m3u8", extracted?.url)
            assertEquals(server.url("/").toString(), extracted?.headers?.get("Referer"))
            assertEquals(server.url("/").toString().trimEnd('/'), extracted?.headers?.get("Origin"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `extractor returns null when the embed has no video id`() {
        assertNull(ByseFrontendExtractor(OkHttpClient()).extract("https://example.test/watch/123"))
    }
}

internal const val FIXTURE = """
{
  "algorithm": "AES-256-GCM",
  "key_parts": [
    "AAECAwQFBgcICQoLDA0ODw", "AA", "AA", "AA", "AA", "AA", "AA", "AA", "AA", "AA",
    "AA", "AA", "AA", "AA", "AA", "AA", "AA", "AA", "AA", "AA",
    "AA", "AA", "AA", "AA", "AA", "AA", "AA", "AA", "AA", "EBESExQVFhcYGRobHB0eHw"
  ],
  "version": "1",
  "iv": "BwcHBwcHBwcHBwcH",
  "payload": "dEjVMxp9tJG1vynb-3OB6c1-t1Hgg_VpjYFx1WGmU3ZXKJRQ4i-ZvW-f0omnZfdLiD2La_mDbGLwjb6WFMjm0n-HkUL5pEOiLa9eL4msZrSgFjNQxsIuGoJKAjkdVWups9LywaR69v0AGc3yED947eDDrA"
}
"""
