package com.pointlessapps.filman.ui.components.trailer

import android.util.Log
import com.pointlessapps.filman.data.api.YoutubeSearchService
import com.pointlessapps.filman.data.api.extractors.ExtractedVideo
import com.pointlessapps.filman.data.api.extractors.YoutubeExtractor
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.telemetry.Diag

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
 */
class YoutubeTrailerResolver(
    private val language: () -> String,
    private val searchService: YoutubeSearchService = YoutubeSearchService(),
) : TrailerResolver {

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
        val result = runCatching { YoutubeExtractor.extractYoutubeVideo(url) }
            .onFailure { Diag.w(TAG, "Extraction failed for $url", it) }
            .getOrNull()
        val video = result?.videos?.let(::pickStream)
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

        /**
         * The trailer plays muted behind the text, so a mid resolution is enough and easy on the
         * decoder of a TV box. A stream with its own audio is preferred over a video-only one.
         */
        internal fun pickStream(videos: List<ExtractedVideo>): ExtractedVideo? {
            val sized = videos.mapNotNull { video ->
                heightOf(video.quality)?.let { it to video }
            }
            val fitting = sized.filter { it.first in MIN_HEIGHT..PREFERRED_HEIGHT }
            val chosen = if (fitting.isNotEmpty()) {
                fitting.sortedWith(
                    compareByDescending<Pair<Int, ExtractedVideo>> { it.first }
                        .thenByDescending { it.second.audioUrl == null },
                ).first()
            } else {
                sized.filter { it.first > PREFERRED_HEIGHT }.minByOrNull { it.first }
                    ?: sized.maxByOrNull { it.first }
            }
            return chosen?.second ?: videos.firstOrNull()
        }

        private fun heightOf(quality: String): Int? =
            Regex("(\\d{3,4})p").find(quality)?.groupValues?.get(1)?.toIntOrNull()
    }
}
