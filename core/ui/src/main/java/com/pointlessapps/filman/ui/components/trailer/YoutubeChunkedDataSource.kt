package com.pointlessapps.filman.ui.components.trailer

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec

/**
 * Reads a YouTube file in ranges of [chunkSize]. YouTube sends the answer to a request for the
 * whole file at about playback speed, which stalls a 1080p trailer, but short ranges at full
 * speed. Anything whose size is not in its link is read as usual.
 */
@OptIn(UnstableApi::class)
internal class YoutubeChunkedDataSource(
    private val upstream: DataSource,
    private val chunkSize: Long = CHUNK_BYTES,
) : DataSource by upstream {
    private var spec: DataSpec? = null
    private var position = 0L
    private var chunkEnd = 0L
    private var end = 0L

    override fun open(dataSpec: DataSpec): Long {
        spec = null
        val size = youtubeFileSize(dataSpec.uri.toString())
        if (size == null || dataSpec.position >= size) return upstream.open(dataSpec)

        spec = dataSpec
        position = dataSpec.position
        end = if (dataSpec.length == C.LENGTH_UNSET.toLong()) size else minOf(size, position + dataSpec.length)
        openChunk(dataSpec)
        return end - dataSpec.position
    }

    private fun openChunk(whole: DataSpec) {
        chunkEnd = minOf(end, position + chunkSize)
        upstream.open(whole.subrange(position - whole.position, chunkEnd - position))
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val whole = spec ?: return upstream.read(buffer, offset, length)
        if (length == 0) return 0
        if (position == end) return C.RESULT_END_OF_INPUT
        if (position == chunkEnd) {
            upstream.close()
            openChunk(whole)
        }
        val read = upstream.read(buffer, offset, length)
        if (read != C.RESULT_END_OF_INPUT) position += read
        return read
    }

    private companion object {
        const val CHUNK_BYTES = 2L * 1024 * 1024
    }
}

private val YOUTUBE_FILE_SIZE = Regex("^https://[^/]+\\.googlevideo\\.com/.*[?&]clen=(\\d+)")

/** Size in bytes of a YouTube stream, which its link carries. */
internal fun youtubeFileSize(streamUrl: String): Long? =
    YOUTUBE_FILE_SIZE.find(streamUrl)?.groupValues?.get(1)?.toLongOrNull()?.takeIf { it > 0 }
