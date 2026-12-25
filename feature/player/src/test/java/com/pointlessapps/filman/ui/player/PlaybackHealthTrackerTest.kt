package com.pointlessapps.filman.ui.player

import androidx.media3.common.Player
import com.pointlessapps.filman.data.api.extractors.ExtractedVideo
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackHealthTrackerTest {
    @Test
    fun `times out when never ready`() {
        val t = PlaybackHealthTracker(startedAt = 0)
        assertEquals(PlaybackHealthVerdict.OK, t.evaluate(LOAD_TIMEOUT_MS))
        assertEquals(PlaybackHealthVerdict.LOAD_TIMEOUT, t.evaluate(LOAD_TIMEOUT_MS + 1))
    }

    @Test
    fun `slow hosts get a longer load window`() {
        assertEquals(SLOW_HOST_LOAD_TIMEOUT_MS, loadTimeoutFor("https://video-downloads.googleusercontent.com/abc"))
        assertEquals(SLOW_HOST_LOAD_TIMEOUT_MS, loadTimeoutFor("https://pixeldrain.dev/api/file/x"))
        assertEquals(SLOW_HOST_LOAD_TIMEOUT_MS, loadTimeoutFor("https://x.r2.cloudflarestorage.com/hub/a?sig=1"))
        assertEquals(SLOW_HOST_LOAD_TIMEOUT_MS, loadTimeoutFor("https://cf.example/movies/Clayface.mkv"))
        assertEquals(LOAD_TIMEOUT_MS, loadTimeoutFor("https://img1.example/hls/720/index.m3u8?Expires=1"))
        val t = PlaybackHealthTracker(0, SLOW_HOST_LOAD_TIMEOUT_MS)
        assertEquals(PlaybackHealthVerdict.OK, t.evaluate(LOAD_TIMEOUT_MS + 1))
        assertEquals(PlaybackHealthVerdict.LOAD_TIMEOUT, t.evaluate(SLOW_HOST_LOAD_TIMEOUT_MS + 1))
    }

    @Test
    fun `embed pages get the longest load window`() {
        assertEquals(EMBED_LOAD_TIMEOUT_MS, loadTimeoutFor("https://ekino.ws/watch/f/player/abc"))
    }

    @Test
    fun `embed pages are not prefetched`() {
        val embed = ExtractedVideo(url = "https://ekino.ws/watch/f/player/abc", serverName = "Ekino")
        val file = ExtractedVideo(url = "https://cdn.example/film.mp4", serverName = "Other")
        assertEquals(listOf(file), selectPrefetchCandidates(listOf(embed, file), "", emptySet()))
    }

    @Test
    fun `load clock restarts when buffering begins`() {
        val t = PlaybackHealthTracker(0)
        t.onState(Player.STATE_BUFFERING, true, 8_000)
        assertEquals(PlaybackHealthVerdict.OK, t.evaluate(8_000 + LOAD_TIMEOUT_MS))
        assertEquals(PlaybackHealthVerdict.LOAD_TIMEOUT, t.evaluate(8_000 + LOAD_TIMEOUT_MS + 1))
    }

    @Test
    fun `three rebuffers in a minute are unhealthy`() {
        val t = PlaybackHealthTracker(0)
        t.onState(Player.STATE_READY, true, 1_000)
        listOf(10_000L, 20_000L, 30_000L).forEach {
            t.onState(Player.STATE_BUFFERING, true, it)
            t.onState(Player.STATE_READY, true, it + 500)
        }
        assertEquals(PlaybackHealthVerdict.UNHEALTHY, t.evaluate(31_000))
    }

    @Test
    fun `buffering after a seek is ignored`() {
        val t = PlaybackHealthTracker(0)
        t.onState(Player.STATE_READY, true, 1_000)
        repeat(5) { i ->
            val now = 10_000L + i * 1_000
            t.onSeek(now)
            t.onState(Player.STATE_BUFFERING, true, now + 10)
            t.onState(Player.STATE_READY, true, now + 300)
        }
        assertEquals(PlaybackHealthVerdict.OK, t.evaluate(20_000))
    }

    @Test
    fun `long stall is unhealthy`() {
        val t = PlaybackHealthTracker(0)
        t.onState(Player.STATE_READY, true, 1_000)
        t.onState(Player.STATE_BUFFERING, true, 5_000)
        assertEquals(PlaybackHealthVerdict.UNHEALTHY, t.evaluate(5_000 + STALL_TIMEOUT_MS + 1))
    }
}
