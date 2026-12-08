package com.pointlessapps.filman.data.api

import com.pointlessapps.filman.data.api.extractors.ExtractedVideo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceGroupingTest {
    private fun video(name: String, url: String, quality: String = "1080p", filename: String = "") =
        ExtractedVideo(
            url = url,
            serverName = name,
            quality = quality,
            sourceWebsite = "stream_api",
            filename = filename,
        )

    private val tenGbps = video("4KHDHub - 10Gbps Server - 1080p", "a")
    private val pixel = video("4KHDHub - Pixeldrain - 1080p", "b")
    private val pixel720 = video("4KHDHub - Pixeldrain - 720p", "c", quality = "720p")
    private val castle = video("CastleTV [English] | 1080p", "d")

    @Test
    fun `4khdhub mirrors share one group`() {
        assertEquals(SourceGrouping.groupKey(tenGbps), SourceGrouping.groupKey(pixel))
        assertEquals("4KHDHub", SourceGrouping.displayProvider(pixel))
    }

    @Test
    fun `different providers are separate groups`() {
        assertTrue(SourceGrouping.groupKey(tenGbps) != SourceGrouping.groupKey(castle))
        assertEquals("castletv", SourceGrouping.providerKey(castle))
    }

    @Test
    fun `fallback prefers same provider and resolution`() {
        val all = listOf(castle, pixel720, pixel, tenGbps)
        assertEquals(pixel, SourceGrouping.pickFallback(all, tenGbps, emptySet()))
        assertEquals(pixel720, SourceGrouping.pickFallback(all, tenGbps, setOf("b")))
        assertEquals(castle, SourceGrouping.pickFallback(all, tenGbps, setOf("b", "c")))
        assertNull(SourceGrouping.pickFallback(all, tenGbps, setOf("b", "c", "d")))
    }

    @Test
    fun `large files rank behind smaller mirrors`() {
        val big = video("4KHDHub - Pixeldrain - 1080p", "x", filename = "16.86 GB")
        val small = video("4KHDHub - Pixeldrain - 1080p", "y", filename = "3.61 GB")
        assertTrue(SourceGrouping.mirrorPenalty(big) > SourceGrouping.mirrorPenalty(small))
    }
}
