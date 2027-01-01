package com.pointlessapps.filman.data.api.extractors

import com.pointlessapps.filman.data.api.createPlaybackOkHttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request

private val YOUTUBE_FILE_SIZE = Regex("^https://[^/]+\\.googlevideo\\.com/.*[?&]clen=(\\d+)")

private val linkClient by lazy { createPlaybackOkHttpClient { emptyMap() } }

/** Size in bytes of a YouTube stream, which its link carries. */
fun youtubeFileSize(streamUrl: String): Long? =
    YOUTUBE_FILE_SIZE.find(streamUrl)?.groupValues?.get(1)?.toLongOrNull()?.takeIf { it > 0 }

/**
 * False for a link that YouTube stops serving partway: it refuses its end. About one in five
 * extractions gives such links, all of them broken together; a new extraction normally works.
 */
suspend fun youtubeServesLastByte(streamUrl: String): Boolean {
    val lastByte = (youtubeFileSize(streamUrl) ?: return true) - 1
    val request = Request.Builder().url(streamUrl).header("Range", "bytes=$lastByte-$lastByte").build()
    return withContext(Dispatchers.IO) {
        // Without an answer the player finds out by itself.
        runCatching { linkClient.newCall(request).execute().use { it.isSuccessful } }.getOrDefault(true)
    }
}
