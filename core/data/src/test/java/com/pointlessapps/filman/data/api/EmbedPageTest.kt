package com.pointlessapps.filman.data.api

import com.pointlessapps.filman.data.api.extractors.ExtractedVideo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EmbedPageTest {
    private fun video(url: String) =
        ExtractedVideo(url = url, serverName = "Ekino - 1080p", quality = "1080p", sourceWebsite = "stream_api")

    @Test
    fun `player pages are embeds`() {
        assertTrue(isEmbedPage("https://ekino.ws/watch/f/player/abc"))
        assertTrue(isEmbedPage("https://www.ekino-tv.link/watch/f/voe/abc"))
        assertTrue(isEmbedPage("https://ebd.cda.pl/620x368/123abc"))
        assertTrue(isEmbedPage("https://vider.info/embed/video/abc"))
    }

    @Test
    fun `media files are not embeds`() {
        assertFalse(isEmbedPage("https://cdn.example/film.mp4"))
        assertFalse(isEmbedPage("https://vwaw1.cda.pl/x/film.mp4"))
        assertFalse(isEmbedPage("https://cdn.example/film.mp4?ref=https://ekino.ws/watch/f/player/abc"))
        assertFalse(isEmbedPage(""))
    }

    @Test
    fun `an embed ranks below a direct file`() {
        val embed = video("https://ekino.ws/watch/f/player/abc")
        val direct = video("https://cdn.example/film.mp4")
        assertTrue(SourceGrouping.mirrorPenalty(embed) > SourceGrouping.mirrorPenalty(direct))
    }

    @Test
    fun `embeds are never started automatically`() {
        val embed = video("https://ekino.ws/watch/f/player/abc")
        val direct = video("https://cdn.example/film.mp4")
        assertEquals(listOf(direct), listOf(embed, direct).autoPlayable())
    }
}
