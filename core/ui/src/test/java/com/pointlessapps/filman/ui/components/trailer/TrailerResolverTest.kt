package com.pointlessapps.filman.ui.components.trailer

import com.pointlessapps.filman.data.api.extractors.ExtractedVideo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TrailerResolverTest {
    private fun video(quality: String, audio: String? = null) =
        ExtractedVideo(url = "u_$quality${audio.orEmpty()}", audioUrl = audio, quality = quality)

    @Test
    fun `prefers the highest quality up to 720p`() {
        val picked = YoutubeTrailerResolver.pickStream(
            listOf(video("1080p"), video("720p"), video("480p"), video("144p")),
        )

        assertEquals("720p", picked?.quality)
    }

    @Test
    fun `a fullscreen trailer may use a higher quality`() {
        val picked = YoutubeTrailerResolver.pickStream(listOf(video("2160p"), video("1080p"), video("720p")), 1080)

        assertEquals("1080p", picked?.quality)
    }

    @Test
    fun `prefers a stream with its own audio at the same height`() {
        val picked = YoutubeTrailerResolver.pickStream(
            listOf(video("720p", audio = "a"), video("720p")),
        )

        assertNull(picked?.audioUrl)
    }

    @Test
    fun `falls back to the smallest larger stream`() {
        val picked = YoutubeTrailerResolver.pickStream(listOf(video("2160p"), video("1080p")))

        assertEquals("1080p", picked?.quality)
    }

    @Test
    fun `falls back to the best small stream`() {
        val picked = YoutubeTrailerResolver.pickStream(listOf(video("144p"), video("240p")))

        assertEquals("240p", picked?.quality)
    }

    @Test
    fun `no streams give nothing`() {
        assertNull(YoutubeTrailerResolver.pickStream(emptyList()))
    }

    @Test
    fun `unknown quality still gives a stream`() {
        assertEquals("unknown", YoutubeTrailerResolver.pickStream(listOf(video("unknown")))?.quality)
    }
}
