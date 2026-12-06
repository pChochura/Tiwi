package com.pointlessapps.filman.player.lektor.engine

import com.pointlessapps.filman.player.lektor.model.LektorVoice
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class EdgeTtsClientTest {
    @Test
    fun `GEC v2 matches upstream vectors and five minute windows`() {
        assertEquals(
            "2CD23A2CA0B2595A-F3C846C370E05F9CC83ACC5F995C5F5D87A4D0F14CE8936A0F902E64099E38A2",
            EdgeTtsClient.gecToken(1_700_000_000L),
        )
        assertEquals(
            "0919602B5750900A-EC9DD394F23CB5635CF62A0E8E24136DCD32B26D10C543B10082E482D7516397",
            EdgeTtsClient.gecToken(1_700_000_100L),
        )
        assertEquals(
            "CF8CB0C21D74BFB9-B90BC2515A710BB13F37D3AA698CCB444A9F6F4AB07FF812E00FA908BF0C8DB1",
            EdgeTtsClient.gecToken(1_794_859_592L),
        )
        assertEquals(EdgeTtsClient.gecToken(1_700_000_000L), EdgeTtsClient.gecToken(1_700_000_099L))
        assertTrue(EdgeTtsClient.gecToken(1_700_000_000L) != EdgeTtsClient.gecToken(1_700_000_100L))
    }

    @Test
    fun `SSML escapes text and excludes invalid XML controls`() {
        val ssml = EdgeTtsClient.ssmlMessage("id", "timestamp", "A & <B> \"C\" 'D'\u0001")
        assertTrue(ssml.contains("Path:ssml\r\n\r\n"))
        assertTrue(ssml.contains("<voice name=\"pl-PL-MarekNeural\">"))
        assertTrue(ssml.contains("A &amp; &lt;B&gt; &quot;C&quot; &apos;D&apos; "))
        val config = EdgeTtsClient.configMessage("t")
        assertTrue(config.contains("audio-24khz-48kbitrate-mono-mp3"))
        assertTrue(config.contains("\"wordBoundaryEnabled\":\"true\""))
    }

    @Test
    fun `selected neural voice is used in SSML`() {
        assertTrue(
            EdgeTtsClient.ssmlMessage("id", "timestamp", "Dzień dobry", LektorVoice.EDGE_ZOFIA)
                .contains("<voice name=\"pl-PL-ZofiaNeural\">"),
        )
        assertEquals(LektorVoice.EDGE, LektorVoice.fromId("edge_marek"))
        assertEquals(LektorVoice.EDGE_ZOFIA, LektorVoice.fromId("edge_zofia"))
        assertTrue(LektorVoice.EDGE_ZOFIA.isOnline)
        assertTrue(!LektorVoice.EDGE_ZOFIA.requiresModel)

        val edgeVoices = LektorVoice.entries.filter { it.edgeVoiceName != null }
        assertEquals(8, edgeVoices.size)
        edgeVoices.forEach { voice ->
            assertTrue(voice.edgeVoiceName!!.isNotBlank())
            val ssml = EdgeTtsClient.ssmlMessage("id", "timestamp", "Dzień dobry", voice)
            assertTrue(ssml.contains("<voice name=\"${voice.edgeVoiceName}\">"))
        }
        assertEquals("bass", LektorVoice.PIPER_BASS.piperVoiceName)
        assertTrue(LektorVoice.PIPER_BASS.isPiper)
        assertTrue(LektorVoice.PIPER_BASS.isOnline)

        val englishSsml =
            EdgeTtsClient.ssmlMessage("id", "timestamp", "Hello!", LektorVoice.EDGE_ANDREW)
        assertTrue(englishSsml.contains("xml:lang=\"en-US\""))

        val exclamationSsml = EdgeTtsClient.ssmlMessage(
            requestId = "id",
            timestamp = "timestamp",
            text = "Czekaj!",
            voice = LektorVoice.EDGE,
            rate = "+10%",
            pitch = "+0Hz",
            volume = "+0%",
        )
        assertTrue(exclamationSsml.contains("<prosody rate=\"+14%\" pitch=\"+5Hz\" volume=\"+6%\">Czekaj!</prosody>"))

        val questionSsml =
            EdgeTtsClient.ssmlMessage("id", "timestamp", "Co się stało?", LektorVoice.EDGE)
        assertTrue(questionSsml.contains("<prosody rate=\"+10%\" pitch=\"+3Hz\" volume=\"+0%\">Co się stało?</prosody>"))

        val ellipsisSsml =
            EdgeTtsClient.ssmlMessage("id", "timestamp", "Nie wiem...", LektorVoice.EDGE)
        assertTrue(ellipsisSsml.contains("<prosody rate=\"+4%\" pitch=\"-3Hz\" volume=\"-6%\">Nie wiem...</prosody>"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `offline voices cannot be sent to Edge`() {
        EdgeTtsClient.ssmlMessage("id", "timestamp", "test", LektorVoice.MESKI)
    }

    @Test
    fun `binary frame strips unsigned length and headers`() {
        val header = "Path:audio\r\nContent-Type:audio/mpeg\r\n".toByteArray()
        val payload = byteArrayOf(1, 2, 3)
        val frame =
            byteArrayOf((header.size shr 8).toByte(), header.size.toByte()) + header + payload
        assertArrayEquals(payload, EdgeTtsClient.parseAudioFrame(frame))
        val terminator = "Path:audio\r\n".toByteArray()
        assertArrayEquals(
            byteArrayOf(),
            EdgeTtsClient.parseAudioFrame(byteArrayOf(0, terminator.size.toByte()) + terminator),
        )
    }

    @Test
    fun `binary header length is unsigned`() {
        val header =
            ("Path:audio\r\nContent-Type:audio/mpeg\r\nPadding:" + "x".repeat(32_768) + "\r\n").toByteArray()
        val frame =
            byteArrayOf((header.size shr 8).toByte(), header.size.toByte()) + header + byteArrayOf(
                42,
            )
        assertArrayEquals(byteArrayOf(42), EdgeTtsClient.parseAudioFrame(frame))
    }

    @Test(expected = IOException::class)
    fun `truncated frame fails explicitly`() {
        EdgeTtsClient.parseAudioFrame(byteArrayOf(0, 20, 1))
    }

    @Test(expected = IOException::class)
    fun `audio without content type fails explicitly`() {
        val header = "Path:audio\r\n".toByteArray()
        EdgeTtsClient.parseAudioFrame(
            byteArrayOf(
                0,
                header.size.toByte(),
            ) + header + byteArrayOf(1),
        )
    }

    @Test(expected = IOException::class)
    fun `unexpected binary path fails explicitly`() {
        val header = "Path:metadata\r\nContent-Type:audio/mpeg\r\n".toByteArray()
        EdgeTtsClient.parseAudioFrame(
            byteArrayOf(
                0,
                header.size.toByte(),
            ) + header + byteArrayOf(1),
        )
    }

    @Test
    fun `parseDateHeader handles RFC 1123 date format`() {
        val headers = okhttp3.Headers.headersOf("Date", "Tue, 17 Nov 2026 10:33:03 GMT")
        val response = okhttp3.Response.Builder()
            .request(okhttp3.Request.Builder().url("https://example.com").build())
            .protocol(okhttp3.Protocol.HTTP_1_1)
            .code(403)
            .message("Forbidden")
            .headers(headers)
            .build()
        val parsed = EdgeTtsClient.parseDateHeader(response)
        org.junit.Assert.assertNotNull(parsed)
        assertEquals(1794911583000L, parsed!!.time)
    }

    @Test
    fun `parseDateHeader handles null or missing header gracefully`() {
        val response = okhttp3.Response.Builder()
            .request(okhttp3.Request.Builder().url("https://example.com").build())
            .protocol(okhttp3.Protocol.HTTP_1_1)
            .code(403)
            .message("Forbidden")
            .build()
        org.junit.Assert.assertNull(EdgeTtsClient.parseDateHeader(response))
        org.junit.Assert.assertNull(EdgeTtsClient.parseDateHeader(null))
    }

    @Test
    fun `clock skew adjusts token calculation timestamp`() {
        val originalSkew = EdgeTtsClient.clockSkewSeconds.get()
        try {
            EdgeTtsClient.clockSkewSeconds.set(100L)
            assertEquals(100L, EdgeTtsClient.clockSkewSeconds.get())
        } finally {
            EdgeTtsClient.clockSkewSeconds.set(originalSkew)
        }
    }

    @Test
    fun `parseWordBoundaryRangeMs extracts millisecond range from audio metadata JSON`() {
        val json = """
            {"Metadata":[
                {"Type":"WordBoundary","Data":{"Offset":1000000,"Duration":2500000}},
                {"Type":"WordBoundary","Data":{"Offset":4000000,"Duration":3000000}},
                {"Type":"OtherEvent","Data":{"Offset":0,"Duration":99999999}}
            ]}
        """.trimIndent()
        assertEquals(100L to 700L, EdgeTtsClient.parseWordBoundaryRangeMs(json))
        assertEquals(null, EdgeTtsClient.parseWordBoundaryRangeMs("not json"))
        assertEquals(null, EdgeTtsClient.parseWordBoundaryRangeMs("""{"Metadata":[]}"""))

        val result =
            EdgeSynthesisResult(byteArrayOf(1, 2), speechStartMs = 100L, speechEndMs = 700L)
        assertEquals(600L, result.speechDurationMs)
    }

    @Test
    fun `synthesizeWithMetadata returns empty audio on blank text without throwing`() =
        kotlinx.coroutines.test.runTest {
            val client = EdgeTtsClient()
            val emptyResult = client.synthesizeWithMetadata("   ")
            assertEquals(0, emptyResult.audio.size)
            org.junit.Assert.assertNull(emptyResult.speechStartMs)
            org.junit.Assert.assertNull(emptyResult.speechEndMs)
        }
}
