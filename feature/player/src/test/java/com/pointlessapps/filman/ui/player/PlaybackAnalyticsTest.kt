package com.pointlessapps.filman.ui.player

import com.pointlessapps.filman.data.api.extractors.ExtractedVideo
import com.pointlessapps.filman.data.model.DetailedMedia
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.telemetry.Analytics
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackAnalyticsTest {

    private val events = mutableListOf<Pair<String, Map<String, Any?>>>()
    private val recorder = object : Analytics {
        override fun screen(route: String) = Unit
        override fun track(name: String, data: Map<String, Any?>) {
            events += name to data
        }
    }
    private val tracker = PlaybackAnalytics { recorder }

    private fun state(url: String = "movie_603", positionMs: Long = 0, trailer: Boolean = false) = PlayerState(
        videoUrl = "https://cdn.test/v.m3u8?token=secret",
        detailedMedia = DetailedMedia(baseItem = MovieItem(url = url, titlePl = "T", posterUrl = "", isTrailer = trailer)),
        isPlaying = true,
        duration = 100_000,
        currentPositionMs = positionMs,
        alternativeSources = listOf(
            ExtractedVideo(url = "https://cdn.test/v.m3u8?token=secret", serverName = "vidA", quality = "1080p"),
        ),
    )

    private fun names() = events.map { it.first }

    @Test
    fun `play_started once per title, then each milestone once and completed at 95 percent`() {
        tracker.onPlaying(state())
        tracker.onPlaying(state(positionMs = 1_000))
        listOf(10L, 30L, 30L, 60L, 80L, 96L, 99L).forEach { tracker.onPosition(state(positionMs = it * 1_000)) }

        assertEquals(
            listOf("play_started", "play_progress", "play_progress", "play_progress", "play_progress", "play_completed"),
            names(),
        )
        assertEquals(listOf(25, 50, 75, 90), events.filter { it.first == "play_progress" }.map { it.second["percent"] })
        val started = events.first().second
        assertEquals("movie", started["content_type"])
        assertEquals("movie_603", started["content_id"])
        assertEquals("vidA", started["provider"])
        assertEquals(false, started["resumed"])
        assertEquals("stream urls never reach analytics", false, started.values.any { "cdn.test" in it.toString() })
    }

    @Test
    fun `a new title resets the counters`() {
        tracker.onPlaying(state(url = "movie_1"))
        tracker.onPosition(state(url = "movie_1", positionMs = 30_000))
        tracker.onPlaying(state(url = "movie_2", positionMs = 40_000))
        tracker.onPosition(state(url = "movie_2", positionMs = 40_000))
        assertEquals(listOf("play_started", "play_progress", "play_started", "play_progress"), names())
        assertEquals(true, events[2].second["resumed"])
    }

    @Test
    fun `trailers are not tracked and progress needs a start`() {
        tracker.onPlaying(state(trailer = true))
        tracker.onPosition(state(trailer = true, positionMs = 50_000))
        tracker.onPosition(state(positionMs = 50_000))
        assertEquals(emptyList<String>(), names())
    }

    @Test
    fun `next episode completes the current one first`() {
        tracker.onPlaying(state(url = "show_1_1_1"))
        tracker.onNextEpisode(state(url = "show_1_1_1", positionMs = 80_000))
        assertEquals(listOf("play_started", "play_completed", "next_episode_played"), names())
        assertEquals("episode", events[0].second["content_type"])
        assertEquals("show_1", events[0].second["content_id"])
    }
}
