package com.pointlessapps.filman.data.api

import android.util.Log
import com.pointlessapps.filman.data.model.DetailedMedia
import com.pointlessapps.filman.data.api.extractors.ExtractedVideo
import com.pointlessapps.filman.data.api.extractors.NewPipeInitializer
import com.pointlessapps.filman.data.api.extractors.YoutubeExtractor
import com.pointlessapps.filman.data.api.extractors.youtubeServesLastByte
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.text.Normalizer
import java.util.Collections
import kotlin.math.abs
import com.pointlessapps.filman.data.telemetry.Diag

class YoutubeSearchService {

    companion object {
        private const val TAG = "YoutubeSearchService"
        private const val MAX_DURATION_DEVIATION_RATIO = 0.08
        private const val MAX_MOVIE_CANDIDATES = 3
        private const val MAX_EXTRACTIONS = 3
        /** Videos about a film, and dubs in languages the viewer did not ask for. */
        private val EXCLUDED_MOVIE_KEYWORDS = listOf(
            "trailer", "teaser", "zwiastun", "review", "recenzja", "reaction", "reakcja", "video essay",
            "behind the scenes", "making of", "breakdown", "analysis", "analiza", "explained", "recap",
            "summary", "streszczenie", "commentary", "soundtrack", "audiobook", "gameplay",
            "espanol", "latino", "castellano", "dublado", "doblado", "hindi", "deutsch",
        )
        /** A film title followed by one of these is another part, e.g. "Shrek 2". */
        private val SEQUEL_WORDS = setOf(
            "2", "3", "4", "5", "6", "7", "8", "9", "ii", "iii", "iv", "v", "vi", "vii", "viii", "ix",
            "part", "chapter", "czesc",
        )
        private val YEAR_WORD = Regex("(19|20)\\d\\d")

        private const val MIN_TRAILER_DURATION_SEC = 20L
        private const val MAX_TRAILER_DURATION_SEC = 6 * 60L
        private val TRAILER_TITLE_KEYWORDS = listOf("trailer", "teaser", "zwiastun")
        private val EXCLUDED_TRAILER_TITLE_KEYWORDS = listOf(
            "review", "reaction", "react", "video essay", "behind the scenes", "full movie",
            "explained", "breakdown", "recap", "parody", "fan made", "fan-made", "recenzja",
            "reakcja", "cały film", "caly film", "pełny film", "lektor pl cały",
        )

        internal data class TrailerCandidate(
            val title: String,
            val url: String,
            val durationSec: Long,
            val isShort: Boolean,
        )

        /** Only a film whose length is known, as the length is what tells it from other videos. */
        fun canSearchFullMovie(media: DetailedMedia): Boolean {
            val item = media.baseItem
            val isFilm = !item.isTvShow && !item.isTrailer && item.seasonNumber == null && item.episodeNumber == null
            val info = media.metaInfo ?: return false
            return isFilm && !info.isEstimatedDuration && (info.duration?.inWholeSeconds ?: 0L) > 0L &&
                    media.titles().isNotEmpty()
        }

        private fun DetailedMedia.titles(): List<String> =
            listOfNotNull(baseItem.titleEn, baseItem.titlePl).filter { it.isNotBlank() }.distinct()

        internal fun buildFullMovieQueries(titleEn: String?, titlePl: String?, year: Int?): List<String> {
            val en = titleEn?.trim()?.ifBlank { null }
            val pl = titlePl?.trim()?.ifBlank { null }
            val yearSuffix = if (year != null) " $year" else ""
            return buildList {
                if (en != null) add("$en$yearSuffix full movie")
                if (pl != null && pl != en) add("$pl$yearSuffix cały film")
                if (en != null) add("$en$yearSuffix")
            }
        }

        /** Whether a video is the whole film: its title, year and length all have to agree. */
        internal fun isFullMovieMatch(
            videoTitle: String,
            videoSec: Long,
            titles: List<String>,
            year: Int?,
            expectedSec: Long,
        ): Boolean {
            if (abs(videoSec - expectedSec) > expectedSec * MAX_DURATION_DEVIATION_RATIO) return false
            val videoWords = words(videoTitle)
            val videoText = videoWords.joinToString(" ")
            return titles.any { title ->
                val titleWords = words(title)
                val titleText = titleWords.joinToString(" ")
                val at = Collections.indexOfSubList(videoWords, titleWords)
                val years = videoWords.filter { YEAR_WORD.matches(it) && it !in titleWords }.map { it.toInt() }
                titleWords.isNotEmpty() && at >= 0 &&
                        videoWords.getOrNull(at + titleWords.size) !in SEQUEL_WORDS &&
                        (year == null || years.isEmpty() || years.any { abs(it - year) <= 1 }) &&
                        // "Breakdown" is a film too.
                        EXCLUDED_MOVIE_KEYWORDS.none { it in videoText && it !in titleText }
            }
        }

        /** Lower case words without accents, as uploaders often leave them out. */
        private fun words(text: String): List<String> =
            Normalizer.normalize(text.lowercase().replace('ł', 'l'), Normalizer.Form.NFD)
                .replace(Regex("\\p{M}+"), "")
                .split(Regex("[^\\p{L}\\p{N}]+"))
                .filter { it.isNotEmpty() }

        internal fun buildTrailerQueries(
            titleEn: String?,
            titlePl: String?,
            year: Int?,
            language: String,
        ): List<String> {
            val en = titleEn?.trim()?.ifBlank { null }
            val pl = titlePl?.trim()?.ifBlank { null }
            val yearSuffix = if (year != null) " $year" else ""
            val isPolish = language.startsWith("pl", ignoreCase = true)
            return buildList {
                if (isPolish) {
                    if (pl != null) add("$pl$yearSuffix zwiastun PL")
                    if (en != null) add("$en$yearSuffix official trailer")
                } else {
                    if (en != null) add("$en$yearSuffix official trailer")
                    if (pl != null && pl != en) add("$pl$yearSuffix trailer")
                }
                if (en != null) add("$en trailer")
            }.distinct()
        }

        internal fun selectTrailer(
            candidates: List<TrailerCandidate>,
            titleEn: String?,
            titlePl: String?,
            year: Int?,
        ): String? = candidates.firstOrNull { candidate ->
            if (candidate.isShort) return@firstOrNull false
            if (candidate.durationSec !in MIN_TRAILER_DURATION_SEC..MAX_TRAILER_DURATION_SEC) {
                return@firstOrNull false
            }
            if (TRAILER_TITLE_KEYWORDS.none { candidate.title.contains(it, ignoreCase = true) }) {
                return@firstOrNull false
            }
            isCandidateMatch(candidate.title, titleEn, year, EXCLUDED_TRAILER_TITLE_KEYWORDS) ||
                    isCandidateMatch(candidate.title, titlePl, year, EXCLUDED_TRAILER_TITLE_KEYWORDS)
        }?.url

        internal fun isCandidateMatch(
            candidateTitle: String,
            expectedTitle: String?,
            expectedYear: Int?,
            excludedKeywords: List<String>,
        ): Boolean {
            if (expectedTitle.isNullOrBlank()) return false

            if (excludedKeywords.any { candidateTitle.contains(it, ignoreCase = true) }) {
                return false
            }

            // If both years are present, verify they don't diverge by more than 1 year
            val candYear = VideoSignatureExtractor.extractYear(candidateTitle)
            if (expectedYear != null && candYear != null && abs(expectedYear - candYear) > 1) {
                return false
            }

            val candTokens = VideoSignatureExtractor.tokenize(candidateTitle)
            val targetTokens = VideoSignatureExtractor.tokenize(expectedTitle)
            if (targetTokens.isNotEmpty() && targetTokens.all { it in candTokens }) {
                return true
            }

            val confidence =
                VideoSignatureExtractor.computeConfidence(candidateTitle, expectedTitle, expectedYear)
            if (confidence >= 10) {
                return true
            }

            val similarity = VideoSignatureExtractor.jaccardSimilarity(candTokens, targetTokens)
            return similarity >= 0.30
        }
    }

    /**
     * Streams of the whole film on YouTube, or nothing when no video is surely that film. Meant for
     * playing without asking the viewer, so it would rather find nothing than the wrong video.
     */
    suspend fun findFullMovie(media: DetailedMedia): List<ExtractedVideo> = withContext(Dispatchers.IO) {
        if (!canSearchFullMovie(media)) return@withContext emptyList()
        val titles = media.titles()
        val year = media.metaInfo?.year ?: media.baseItem.year
        val expectedSec = media.metaInfo?.duration?.inWholeSeconds ?: return@withContext emptyList()

        NewPipeInitializer.await()
        val tried = mutableSetOf<String>()
        for (query in buildFullMovieQueries(media.baseItem.titleEn, media.baseItem.titlePl, year)) {
            val items = try {
                searchStreamItems(query)
            } catch (e: Exception) {
                Diag.w(TAG, "Failed to search YouTube for query: '$query'", e)
                continue
            }
            for (item in items) {
                if (item.isShortFormContent || item.url in tried) continue
                if (!isFullMovieMatch(item.name, item.duration, titles, year, expectedSec)) continue
                if (tried.size == MAX_MOVIE_CANDIDATES) return@withContext emptyList()
                tried += item.url
                val streams = extractWorkingStreams(item.url)
                if (streams.isNotEmpty()) {
                    Log.d(TAG, "Found the film on YouTube: ${item.url} for query '$query'")
                    // The name tells what the sound is, e.g. "lektor PL".
                    return@withContext streams.map { it.copy(filename = item.name) }
                }
            }
        }
        emptyList()
    }

    private suspend fun extractWorkingStreams(url: String): List<ExtractedVideo> {
        repeat(MAX_EXTRACTIONS) {
            val streams = YoutubeExtractor.extractYoutubeVideo(url).videos
            val first = streams.firstOrNull() ?: return emptyList()
            if (youtubeServesLastByte(first.url)) return streams
        }
        return emptyList()
    }

    /**
     * Searches YouTube for an official trailer of the given title.
     * Returns the URL of the best matching video or null when nothing suitable is found.
     */
    suspend fun searchTrailer(
        titleEn: String?,
        titlePl: String?,
        year: Int?,
        language: String,
    ): String? = withContext(Dispatchers.IO) {
        NewPipeInitializer.await()
        val queries = buildTrailerQueries(titleEn, titlePl, year, language)
        for (query in queries) {
            try {
                Log.d(TAG, "Searching YouTube trailer with query: '$query'")
                val candidates = searchStreamItems(query).map {
                    TrailerCandidate(
                        title = it.name,
                        url = it.url,
                        durationSec = it.duration,
                        isShort = it.isShortFormContent,
                    )
                }
                val match = selectTrailer(candidates, titleEn, titlePl, year)
                if (match != null) return@withContext match
            } catch (e: Exception) {
                Diag.w(TAG, "Failed to search YouTube trailer for query: '$query'", e)
            }
        }
        null
    }

    private fun searchStreamItems(query: String): List<StreamInfoItem> {
        val service = ServiceList.YouTube
        val handler = service.searchQHFactory.fromQuery(
            query,
            listOf(YoutubeSearchQueryHandlerFactory.VIDEOS),
            "",
        )
        val searchInfo = SearchInfo.getInfo(service, handler)
        return searchInfo.relatedItems.filterIsInstance<StreamInfoItem>()
    }
}
