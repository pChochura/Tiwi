package com.pointlessapps.filman.ui.player

import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaybackTelemetryTest {
    @Test
    fun `error data has code, cause and redacted host only`() {
        val error = PlaybackException(
            "boom",
            java.io.IOException("socket"),
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        )

        val data = PlaybackTelemetry.errorData(error, "http://cdn.test/v/1.mp4?wsSecret=abc")

        assertEquals("ERROR_CODE_IO_NETWORK_CONNECTION_FAILED", data["code"])
        assertEquals("IOException", data["cause"])
        assertNull(data["http_status"])
        assertEquals("http://cdn.test/….mp4", data["host"])
    }

    @Test
    fun `protocol is derived from the path and ignores the query`() {
        assertEquals("hls", PlaybackTelemetry.protocol("https://a/b/index.m3u8?sig=1"))
        assertEquals("dash", PlaybackTelemetry.protocol("https://a/b.mpd"))
        assertEquals("progressive", PlaybackTelemetry.protocol("http://a/b.mp4?x=.m3u8"))
        assertEquals("unknown", PlaybackTelemetry.protocol(null))
    }

    @Test
    fun `only buffering ready and ended produce a breadcrumb`() {
        assertEquals("buffering", PlaybackTelemetry.stateName(Player.STATE_BUFFERING))
        assertEquals("ready", PlaybackTelemetry.stateName(Player.STATE_READY))
        assertEquals("ended", PlaybackTelemetry.stateName(Player.STATE_ENDED))
        assertNull(PlaybackTelemetry.stateName(Player.STATE_IDLE))
    }

    @Test
    fun `frame drops count only above one percent of a long enough session`() {
        assertEquals(false, PlaybackTelemetry.isDroppingFrames(rendered = 100, dropped = 50))
        assertEquals(false, PlaybackTelemetry.isDroppingFrames(rendered = 9_900, dropped = 100))
        assertEquals(true, PlaybackTelemetry.isDroppingFrames(rendered = 9_800, dropped = 200))
    }
}
