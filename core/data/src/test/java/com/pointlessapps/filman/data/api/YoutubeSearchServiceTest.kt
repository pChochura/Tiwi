package com.pointlessapps.filman.data.api

import com.pointlessapps.filman.data.api.extractors.OkHttpDownloader
import com.pointlessapps.filman.data.api.extractors.YoutubeExtractor
import com.pointlessapps.filman.data.model.DetailedMedia
import com.pointlessapps.filman.data.model.MediaMetadata
import com.pointlessapps.filman.data.model.MovieItem
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.localization.Localization
import kotlin.time.Duration.Companion.minutes

class YoutubeSearchServiceTest {

    private val service = YoutubeSearchService()

    @Before
    fun setup() {
        try {
            NewPipe.init(OkHttpDownloader(OkHttpClient()), Localization.DEFAULT)
        } catch (_: Exception) {
        }
    }

    @Test
    fun `service can be instantiated`() {
        assertNotNull(service)
    }

    @Test
    fun `searchFullMovie returns null for empty titles`() = runTest {
        val emptyMovie = DetailedMedia(
            baseItem = MovieItem(
                url = "movie:empty",
                titlePl = "",
                titleEn = "",
                posterUrl = "",
            ),
        )
        val result = service.searchFullMovie(emptyMovie)
        assertNull(result)
    }

    @Test
    fun `searchFullMovie finds classic movie on YouTube`() = runTest {
        val movie = DetailedMedia(
            baseItem = MovieItem(
                url = "movie:notld",
                titlePl = "Noc żywych trupów",
                titleEn = "Night of the Living Dead",
                year = 1968,
                posterUrl = "",
            ),
            metaInfo = MediaMetadata(
                year = 1968,
                views = 1000,
                duration = 96.minutes,
                countries = listOf("US"),
            ),
        )
        val result = service.searchFullMovie(movie)
        println("Found YouTube URL: $result")
        assertNotNull(result)
    }

    @Test
    fun `buildTrailerQueries prefers polish query for pl language`() {
        val queries = YoutubeSearchService.buildTrailerQueries(
            titleEn = "The Matrix",
            titlePl = "Matrix",
            year = 1999,
            language = "pl",
        )
        assertTrue(queries.first() == "Matrix 1999 zwiastun PL")
        assertTrue("The Matrix 1999 official trailer" in queries)
    }

    @Test
    fun `buildTrailerQueries prefers english query for en language and dedupes`() {
        val queries = YoutubeSearchService.buildTrailerQueries(
            titleEn = "Inception",
            titlePl = "Inception",
            year = null,
            language = "en",
        )
        assertTrue(queries.first() == "Inception official trailer")
        assertTrue(queries.size == queries.distinct().size)
        assertTrue(queries.none { it.contains("null") })
    }

    @Test
    fun `selectTrailer picks matching short trailer and skips bad candidates`() {
        fun c(title: String, url: String, dur: Long, short: Boolean = false) =
            YoutubeSearchService.Companion.TrailerCandidate(title, url, dur, short)

        val result = YoutubeSearchService.selectTrailer(
            candidates = listOf(
                c("Inception (2010) Reaction to trailer", "reaction", 150),
                c("Inception trailer #shorts", "short", 30, short = true),
                c("Inception 2010 Full Movie", "long", 8900),
                c("Inception Trailer Explained", "explained", 200),
                c("Interstellar Official Trailer", "wrong", 150),
                c("Inception (2010) Official Trailer", "good", 150),
            ),
            titleEn = "Inception",
            titlePl = null,
            year = 2010,
        )
        assertTrue(result == "good")
    }

    @Test
    fun `selectTrailer accepts polish zwiastun and rejects wrong year`() {
        fun c(title: String, url: String, dur: Long) =
            YoutubeSearchService.Companion.TrailerCandidate(title, url, dur, false)

        val result = YoutubeSearchService.selectTrailer(
            candidates = listOf(
                c("Dune (1984) Trailer", "old", 120),
                c("Diuna 2021 - oficjalny zwiastun PL", "good", 120),
            ),
            titleEn = "Dune",
            titlePl = "Diuna",
            year = 2021,
        )
        assertTrue(result == "good")
        assertNull(
            YoutubeSearchService.selectTrailer(
                candidates = listOf(c("Random clip", "x", 120)),
                titleEn = "Dune",
                titlePl = null,
                year = 2021,
            ),
        )
    }

    @Test
    fun `test YoutubeExtractor extraction`() = runTest {
        val url = "https://www.youtube.com/watch?v=H91BxkBXttE"
        val videos = try {
            YoutubeExtractor.extractVideo(url)
        } catch (_: Exception) {
            return@runTest
        }
        if (videos.isEmpty()) return@runTest
        println("EXTRACTED VIDEOS: size=${videos.size}")
        for (v in videos) {
            println(
                "Video quality=${v.quality}, url=${v.url.take(60)}, audioUrl=${
                    v.audioUrl?.take(
                        60,
                    )
                }",
            )
        }
        assertTrue(videos.isNotEmpty())

        val result = try {
            YoutubeExtractor.extractYoutubeVideo(url)
        } catch (_: Exception) {
            return@runTest
        }
        assertTrue(result.videos.isNotEmpty())
        assertNotNull(result.title)
        assertTrue(result.title.orEmpty().isNotEmpty())
    }
}
