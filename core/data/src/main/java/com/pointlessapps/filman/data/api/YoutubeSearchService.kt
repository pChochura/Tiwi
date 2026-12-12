package com.pointlessapps.filman.data.api

import android.util.Log
import com.pointlessapps.filman.data.model.DetailedMedia
import com.pointlessapps.filman.data.api.extractors.NewPipeInitializer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import kotlin.math.abs
import com.pointlessapps.filman.data.telemetry.Diag

class YoutubeSearchService {

    companion object {
        private const val TAG = "YoutubeSearchService"
        private const val MIN_MOVIE_DURATION_SEC = 15 * 60L // 15 minutes
        private const val MAX_DURATION_DEVIATION_RATIO = 0.30 // 30% deviation from expected runtime
        private val EXCLUDED_TITLE_KEYWORDS = listOf(
            "trailer", "teaser", "review", "reaction", "video essay", "behind the scenes",
        )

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
            excludedKeywords: List<String> = EXCLUDED_TITLE_KEYWORDS,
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

    suspend fun searchFullMovie(detailedMedia: DetailedMedia): String? =
        withContext(Dispatchers.IO) {
            NewPipeInitializer.await()
            val baseItem = detailedMedia.baseItem
            val titleEn = baseItem.titleEn?.trim()?.ifBlank { null }
            val titlePl = baseItem.titlePl.trim().ifBlank { null }
            val primaryTitle = titleEn ?: titlePl ?: return@withContext null

            val year = detailedMedia.metaInfo?.year ?: baseItem.year
            val expectedDurationSec = detailedMedia.metaInfo?.duration?.inWholeSeconds

            val queries = buildList {
                val yearSuffix = if (year != null) " $year" else ""
                if (titleEn != null) {
                    add("$titleEn$yearSuffix full movie")
                }
                if (titlePl != null && titlePl != titleEn) {
                    add("$titlePl$yearSuffix cały film")
                }
                if (titleEn != null) {
                    add("$titleEn$yearSuffix")
                }
            }.distinct()

            for (query in queries) {
                try {
                    Log.d(TAG, "Searching YouTube with query: '$query'")
                    val matchedUrl = executeSearch(
                        query = query,
                        titleEn = titleEn,
                        titlePl = titlePl,
                        year = year,
                        expectedDurationSec = expectedDurationSec,
                    )
                    if (matchedUrl != null) {
                        Log.d(TAG, "Found matching YouTube movie: $matchedUrl for query '$query'")
                        return@withContext matchedUrl
                    }
                } catch (e: Exception) {
                    Diag.w(TAG, "Failed to search YouTube for query: '$query'", e)
                }
            }

            null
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

    private fun executeSearch(
        query: String,
        titleEn: String?,
        titlePl: String?,
        year: Int?,
        expectedDurationSec: Long?,
    ): String? {
        val streamItems = searchStreamItems(query)

        for (item in streamItems) {
            if (item.isShortFormContent) continue
            val durationSec = item.duration
            if (durationSec <= 0) continue

            // Duration check: if expected duration is known and > 30 minutes, reject trailers/clips
            if (expectedDurationSec != null && expectedDurationSec > 30 * 60) {
                if (durationSec < MIN_MOVIE_DURATION_SEC) continue
                val diff = abs(durationSec - expectedDurationSec)
                if (diff.toDouble() / expectedDurationSec > MAX_DURATION_DEVIATION_RATIO) continue
            } else if (durationSec < MIN_MOVIE_DURATION_SEC) {
                // If expected duration is unknown, at least reject anything under 15 minutes for full movie
                continue
            }

            val isMatch = isCandidateMatch(item.name, titleEn, year) ||
                    isCandidateMatch(item.name, titlePl, year)

            if (isMatch) {
                return item.url
            }
        }

        return null
    }
}
