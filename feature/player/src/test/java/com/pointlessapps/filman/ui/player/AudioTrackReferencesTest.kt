package com.pointlessapps.filman.ui.player

import android.text.TextUtils
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import com.pointlessapps.filman.data.api.VideoUrlResolver
import com.pointlessapps.filman.data.api.extractors.ExtractedVideo
import com.pointlessapps.filman.data.local.SettingsManager
import com.pointlessapps.filman.ui.components.TiwiOverlayMenuItem
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioTrackReferencesTest {
    @After
    fun tearDown() {
        unmockkStatic(TextUtils::class)
    }

    @Test
    fun `duplicate format identifiers produce distinct selectable audio tracks`() {
        mockkStatic(TextUtils::class)
        every { TextUtils.isEmpty(any()) } answers { firstArg<CharSequence?>().isNullOrEmpty() }
        val format = Format.Builder().setId("0:").setSampleMimeType(MimeTypes.AUDIO_AAC).build()
        val first = Tracks.Group(
            TrackGroup("same", format, format),
            false,
            intArrayOf(C.FORMAT_HANDLED, C.FORMAT_HANDLED),
            booleanArrayOf(false, false),
        )
        val second = Tracks.Group(
            TrackGroup("same", format),
            false,
            intArrayOf(C.FORMAT_HANDLED),
            booleanArrayOf(false),
        )
        val videoFormat = Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H264).build()
        val video = Tracks.Group(
            TrackGroup(videoFormat),
            false,
            intArrayOf(C.FORMAT_HANDLED),
            booleanArrayOf(false),
        )
        val tracks = Tracks(listOf(video, first, second))
        val references = audioTrackReferences(tracks)

        assertEquals(listOf("0:0", "0:1", "1:0"), references.map { it.id })
        assertSame(first, references[1].group)
        assertEquals(1, references[1].trackIndex)
        assertSame(second, references[2].group)
        assertEquals(0, references[2].trackIndex)

        val settings = mockk<SettingsManager>(relaxed = true)
        val resolver = mockk<VideoUrlResolver> {
            every { settingsManager } returns settings
        }
        val events = mutableListOf<com.pointlessapps.filman.ui.base.TiwiEvent>()
        val state = PlayerState(audioTracks = references.map { PlayerAudioTrack(it.id, "Audio") })
        val menu = PlayerMenuBuilder.buildOverlayMenuData(state, resolver, null) { events.add(it) }
        val audioMenu = menu.items.filterIsInstance<TiwiOverlayMenuItem.NestedMenu>()
            .first { it.id == "menu_audio" }
        val options = audioMenu.items.filterIsInstance<TiwiOverlayMenuItem.Option>()

        assertEquals(3, options.map { it.id }.distinct().size)
        options[2].onClick()
        assertEquals("1:0", (events.last() as PlayerEvent.SelectAudioTrack).trackId)
        assertSame(
            second,
            references.single { it.id == (events.last() as PlayerEvent.SelectAudioTrack).trackId }.group,
        )
    }

    @Test
    fun `resolvePlaybackHeaders injects default user agent only when absent`() {
        val defaultUa = "Tiwi/2.53 (Linux;Android 12) AndroidXMedia3/1.11.1"
        assertEquals(
            mapOf("User-Agent" to defaultUa),
            resolvePlaybackHeaders(emptyMap(), defaultUa),
        )
        assertEquals(
            mapOf("Referer" to "https://player.vidzee.wtf/", "User-Agent" to defaultUa),
            resolvePlaybackHeaders(mapOf("Referer" to "https://player.vidzee.wtf/"), defaultUa),
        )
        assertEquals(
            mapOf(
                "Referer" to "https://bysesukior.com/",
                "Origin" to "https://bysesukior.com",
                "User-Agent" to defaultUa,
            ),
            resolvePlaybackHeaders(
                mapOf(
                    "Referer" to "https://bysesukior.com/",
                    "Origin" to "https://bysesukior.com",
                ),
                defaultUa,
            ),
        )
        val customHeaders =
            mapOf("user-agent" to "CustomUA/1.0", "Referer" to "https://example.test/")
        assertEquals(
            customHeaders,
            resolvePlaybackHeaders(customHeaders, defaultUa),
        )
    }

    @Test
    fun `sprintcdn and hls2 URLs are treated as HLS`() {
        assertTrue(looksLikeHlsUrl("https://edge2-waw-sprintcdn.r66nv9ed.com/hls2/abc123/index"))
        assertTrue(looksLikeHlsUrl("https://cdn.example.test/hls/master.m3u8"))
        assertFalse(looksLikeHlsUrl("https://cdn.example.test/video.mp4"))
    }

    @Test
    fun `prefetch candidates exclude active duplicate and warmed sources`() {
        val alternatives = listOf(
            ExtractedVideo(url = "https://cdn.example/current.mp4"),
            ExtractedVideo(url = "https://cdn.example/next.m3u8"),
            ExtractedVideo(url = "https://cdn.example/next.m3u8"),
            ExtractedVideo(url = "https://cdn.example/warmed.mp4"),
        )

        val candidates = selectPrefetchCandidates(
            alternatives = alternatives,
            currentUrl = "https://cdn.example/current.mp4",
            alreadyWarmed = setOf("https://cdn.example/warmed.mp4"),
        )

        assertEquals(listOf("https://cdn.example/next.m3u8"), candidates.map { it.url })
    }

    @Test
    fun `re-prepare depends on the video and headers only`() {
        val url = "https://cdn.example/video.mp4"
        assertFalse(needsReprepare(currentUri = url, videoUrl = url, headersChanged = false))
        assertTrue(needsReprepare(currentUri = url, videoUrl = "https://cdn.example/other.mp4", headersChanged = false))
        assertTrue(needsReprepare(currentUri = url, videoUrl = url, headersChanged = true))
        assertTrue(needsReprepare(currentUri = null, videoUrl = url, headersChanged = false))
    }
}
