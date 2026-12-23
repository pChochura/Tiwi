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

    private val clayface = listOf(
        video("4KHDHub - 10Gbps Server - 2160p", "https://video-downloads.googleusercontent.com/1", "2160p", "Clayface 2160p HDR DV x265.mkv\n19.16 GB"),
        video("4KHDHub - HubCloud - 2160p", "https://a.r2.cloudflarestorage.com/hub/2", "2160p", "Clayface 2160p x265.mkv\n12.13 GB"),
        video("4KHDHub - Pixeldrain - 1080p", "https://pixeldrain.dev/api/file/3", "1080p", "Clayface 1080p x265 10bit.mkv\n6.91 GB"),
        video("4KHDHub - 10Gbps Server - 1080p", "https://video-downloads.googleusercontent.com/4", "1080p", "Clayface 1080p x265.mkv\n2.45 GB"),
        video("4KHDHub - Pixeldrain - 1080p", "https://pixeldrain.dev/api/file/5", "1080p", "Clayface 1080p x265.mkv\n2.45 GB"),
    )

    @Test
    fun `auto ordering ranks huge 2160p files below 1080p`() {
        val sorted = clayface.sortedBy { SourceGrouping.autoRank(it, "auto") }
        assertEquals(listOf("1080p", "1080p", "1080p"), sorted.take(3).map { it.quality })
        assertEquals("2160p", sorted[3].quality)
    }

    @Test
    fun `explicit 2160p preference still picks 2160p first`() {
        val sorted = clayface.sortedBy { SourceGrouping.autoRank(it, "2160p") }
        assertEquals("2160p", sorted.first().quality)
    }

    @Test
    fun `moderately sized 2160p stays first in auto mode`() {
        val small4k = video("4KHDHub - HubCloud - 2160p", "z", "2160p", "x.mkv\n9.5 GB")
        val sorted = listOf(clayface[2], small4k).sortedBy { SourceGrouping.autoRank(it, "auto") }
        assertEquals(small4k, sorted.first())
    }

    @Test
    fun `failover avoids failed hosts and prefers smaller files`() {
        val current = clayface[3]
        val next = SourceGrouping.pickFallback(clayface, current, setOf(current.url))
        assertEquals("https://pixeldrain.dev/api/file/5", next?.url)
        val afterPixel = SourceGrouping.pickFallback(clayface, current, setOf(current.url, next!!.url))
        assertEquals("https://pixeldrain.dev/api/file/3", afterPixel?.url)
    }

    @Test
    fun `auto mode ranks 2160p last when the device cannot decode it`() {
        val small4k = video("4KHDHub - HubCloud - 2160p", "z", "2160p", "x.mkv\n9.5 GB")
        val sorted = listOf(small4k, pixel720, pixel)
            .sortedBy { SourceGrouping.autoRank(it, "auto", canDecode = { height -> height <= 1080 }) }
        assertEquals(listOf(pixel, pixel720, small4k), sorted)
    }

    @Test
    fun `explicit 2160p wins even when the device cannot decode it`() {
        val sorted = clayface.sortedBy { SourceGrouping.autoRank(it, "2160p", canDecode = { false }) }
        assertEquals("2160p", sorted.first().quality)
    }
}
