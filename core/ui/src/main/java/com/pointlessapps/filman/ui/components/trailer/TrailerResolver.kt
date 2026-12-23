package com.pointlessapps.filman.ui.components.trailer

import android.util.Log
import com.pointlessapps.filman.data.api.YoutubeSearchService
import com.pointlessapps.filman.data.api.createPlaybackOkHttpClient
import com.pointlessapps.filman.data.api.extractors.ExtractedVideo
import com.pointlessapps.filman.data.api.extractors.YoutubeExtractor
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.telemetry.Diag
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request

/**
 * A trailer stream that can play muted behind a backdrop, and its length when known.
 * [audioUrl] is set when the video stream has no sound of its own (YouTube serves those
 * separately).
 */
data class ResolvedTrailer(
    val streamUrl: String,
    val durationMs: Long?,
    val audioUrl: String? = null,
)

fun interface TrailerResolver {
    /**
     * Finds a playable trailer of [movie]. [pageUrl] is the YouTube link TMDB lists for it, which
     * is missing for some titles. Returns null when nothing playable was found.
     */
    suspend fun resolve(movie: MovieItem, pageUrl: String?): ResolvedTrailer?
}

/**
 * Resolves trailers like the "Watch trailer" player does: the TMDB link first, a YouTube search
 * when it is missing or cannot be played.
 *
 * @param language two-letter code of the app language, used to search for a local trailer
 * @param preferredHeight the best picture height to pick. Behind text a mid resolution is enough
 * and easy on the decoder of a TV box.
 * @param checkLinks look for a working link before returning it. About one in five extractions
 * gives links that YouTube stops serving partway; a new extraction normally works. It costs a
 * request, so it is meant for trailers looked up ahead.
 */
class YoutubeTrailerResolver(
    private val language: () -> String,
    private val searchService: YoutubeSearchService = YoutubeSearchService(),
    private val preferredHeight: Int = PREFERRED_HEIGHT,
    private val checkLinks: Boolean = false,
) : TrailerResolver {

    private val linkClient by lazy { createPlaybackOkHttpClient { emptyMap() } }

    override suspend fun resolve(movie: MovieItem, pageUrl: String?): ResolvedTrailer? {
        if (pageUrl != null) extract(pageUrl)?.let { return it }

        val found = runCatching {
            searchService.searchTrailer(
                titleEn = movie.titleEn ?: movie.titlePl,
                titlePl = movie.titlePl,
                year = movie.year,
                language = language(),
            )
        }.onFailure { Diag.w(TAG, "Trailer search failed for ${movie.url}", it) }.getOrNull()
        if (found == null || found == pageUrl) {
            Log.d(TAG, "No trailer found for ${movie.url} (${movie.titlePl})")
            return null
        }
        return extract(found)
    }

    private suspend fun extract(url: String): ResolvedTrailer? {
        var trailer = extractOnce(url)
        var attempts = 1
        while (checkLinks && trailer != null && attempts < MAX_EXTRACTIONS && !servesLastByte(trailer.streamUrl)) {
            Log.d(TAG, "Broken link for $url, extracting again")
            trailer = extractOnce(url)
            attempts++
        }
        return trailer
    }

    /** A broken link refuses its end. All links of one extraction break together. */
    private suspend fun servesLastByte(streamUrl: String): Boolean {
        val lastByte = (youtubeFileSize(streamUrl) ?: return true) - 1
        val request = Request.Builder().url(streamUrl).header("Range", "bytes=$lastByte-$lastByte").build()
        return withContext(Dispatchers.IO) {
            // Without an answer the player finds out by itself.
            runCatching { linkClient.newCall(request).execute().use { it.isSuccessful } }.getOrDefault(true)
        }
    }

    private suspend fun extractOnce(url: String): ResolvedTrailer? {
        val result = runCatching { YoutubeExtractor.extractYoutubeVideo(url) }
            .onFailure { Diag.w(TAG, "Extraction failed for $url", it) }
            .getOrNull()
        val video = result?.videos?.let { pickStream(it, preferredHeight) }
        if (video == null) {
            Diag.w(TAG, "No playable stream for $url")
            return null
        }
        Log.d(TAG, "Trailer $url -> ${video.quality}, separate audio: ${video.audioUrl != null}")
        return ResolvedTrailer(video.url, result.durationMs, video.audioUrl)
    }

    companion object {
        private const val TAG = "Trailer"
        private const val PREFERRED_HEIGHT = 720
        private const val MIN_HEIGHT = 360
        private const val MAX_EXTRACTIONS = 4

        /**
         * The best stream up to [preferredHeight]. A stream with its own audio is preferred over
         * a video-only one of the same height.
         */
        internal fun pickStream(videos: List<ExtractedVideo>, preferredHeight: Int = PREFERRED_HEIGHT): ExtractedVideo? {
            val sized = videos.mapNotNull { video ->
                heightOf(video.quality)?.let { it to video }
            }
            val fitting = sized.filter { it.first in MIN_HEIGHT..preferredHeight }
            val chosen = if (fitting.isNotEmpty()) {
                fitting.sortedWith(
                    compareByDescending<Pair<Int, ExtractedVideo>> { it.first }
                        .thenByDescending { it.second.audioUrl == null },
                ).first()
            } else {
                sized.filter { it.first > preferredHeight }.minByOrNull { it.first }
                    ?: sized.maxByOrNull { it.first }
            }
            return chosen?.second ?: videos.firstOrNull()
        }

        private fun heightOf(quality: String): Int? =
            Regex("(\\d{3,4})p").find(quality)?.groupValues?.get(1)?.toIntOrNull()
    }
}
