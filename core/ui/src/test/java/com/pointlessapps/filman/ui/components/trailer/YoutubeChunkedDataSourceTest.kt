package com.pointlessapps.filman.ui.components.trailer

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import com.pointlessapps.filman.data.api.extractors.youtubeFileSize
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class YoutubeChunkedDataSourceTest {
    private val file = ByteArray(25) { it.toByte() }
    private val requests = mutableListOf<Pair<Long, Long>>()

    /** Serves [file] like a server that answers ranges. */
    private val upstream = mockk<DataSource>(relaxed = true) {
        var position = 0
        var end = 0
        every { open(any()) } answers {
            val spec = firstArg<DataSpec>()
            requests += spec.position to spec.length
            position = spec.position.toInt()
            end = if (spec.length == C.LENGTH_UNSET.toLong()) file.size else position + spec.length.toInt()
            (end - position).toLong()
        }
        every { read(any(), any(), any()) } answers {
            val count = minOf(thirdArg<Int>(), end - position)
            if (count == 0) return@answers C.RESULT_END_OF_INPUT
            file.copyInto(firstArg(), secondArg(), position, position + count)
            position += count
            count
        }
    }

    private fun spec(url: String, position: Long = 0L): DataSpec {
        val uri = mockk<Uri> { every { this@mockk.toString() } returns url }
        return DataSpec(uri, position, C.LENGTH_UNSET.toLong())
    }

    private fun readAll(source: DataSource): ByteArray {
        val buffer = ByteArray(7)
        var result = ByteArray(0)
        while (true) {
            val read = source.read(buffer, 0, buffer.size)
            if (read == C.RESULT_END_OF_INPUT) return result
            result += buffer.copyOf(read)
        }
    }

    @Test
    fun `reads a whole file in chunks`() {
        val source = YoutubeChunkedDataSource(upstream, chunkSize = 10)

        assertEquals(25L, source.open(spec(LINK)))
        assertArrayEquals(file, readAll(source))
        assertEquals(listOf(0L to 10L, 10L to 10L, 20L to 5L), requests)
    }

    @Test
    fun `starts at the requested position`() {
        val source = YoutubeChunkedDataSource(upstream, chunkSize = 10)

        assertEquals(13L, source.open(spec(LINK, position = 12)))
        assertArrayEquals(file.copyOfRange(12, 25), readAll(source))
        assertEquals(listOf(12L to 10L, 22L to 3L), requests)
    }

    @Test
    fun `other links are read in one request`() {
        val source = YoutubeChunkedDataSource(upstream, chunkSize = 10)

        source.open(spec("https://example.com/trailer.mp4"))
        assertArrayEquals(file, readAll(source))
        assertEquals(listOf(0L to C.LENGTH_UNSET.toLong()), requests)
    }

    @Test
    fun `reads the size from a YouTube link only`() {
        assertEquals(25L, youtubeFileSize(LINK))
        assertNull(youtubeFileSize("https://rr1.googlevideo.com/videoplayback?itag=18"))
        assertNull(youtubeFileSize("https://example.com/video?clen=25"))
    }

    private companion object {
        const val LINK = "https://rr1---sn-x.googlevideo.com/videoplayback?itag=137&clen=25&dur=5"
    }
}
