package com.pointlessapps.filman.data.api

import com.pointlessapps.filman.data.api.dto.MediaSummary
import com.pointlessapps.filman.data.api.dto.PaginatedResponse
import com.pointlessapps.filman.data.api.tmdb.TmdbApiClient
import com.pointlessapps.filman.data.model.TmdbFeed
import com.pointlessapps.filman.data.model.TrendingWindow
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

class RepositoryCachingTest {
    private fun summaries() = listOf(
        MediaSummary(1, "Movie", "", posterPath = "/p.jpg", mediaType = "MOVIE"),
    )

    private fun api(): TmdbApiClient = mockk<TmdbApiClient>().also {
        every { it.currentLanguageTag() } returns "en-US"
    }

    @Test
    fun `concurrent identical feed requests hit TMDB once and later ones are cached`() =
        runBlocking {
            val tmdb = api()
            val gate = CompletableDeferred<Unit>()
            coEvery { tmdb.fetchFeed(any(), any()) } coAnswers {
                gate.await()
                PaginatedResponse(1, summaries(), 3, 1)
            }
            val repo = TiwiRepository(tmdb, mockk(relaxed = true))
            val feed = TmdbFeed.TrendingAll(TrendingWindow.DAY)

            val a = async { repo.getFeedPage(feed) }
            val b = async { repo.getFeedPage(feed, 1) }
            kotlinx.coroutines.yield()
            gate.complete(Unit)
            withTimeout(5_000) { a.await(); b.await() }
            repo.getFeedPage(feed)

            coVerify(exactly = 1) { tmdb.fetchFeed(feed, 1) }
        }

    @Test
    fun `error and empty feed results are not cached`() = runBlocking {
        val tmdb = api()
        coEvery { tmdb.fetchFeed(any(), any()) } throws IllegalStateException("down")
        val repo = TiwiRepository(tmdb, mockk(relaxed = true))
        val feed = TmdbFeed.MoviesPopular

        assertTrue(repo.getFeedPage(feed).errorMessage != null)
        coEvery { tmdb.fetchFeed(any(), any()) } returns PaginatedResponse(1, emptyList(), 1, 0)
        assertTrue(repo.getFeedPage(feed).movies.isEmpty())
        coEvery { tmdb.fetchFeed(any(), any()) } returns PaginatedResponse(1, summaries(), 1, 1)
        assertEquals(1, repo.getFeedPage(feed).movies.size)
        repo.getFeedPage(feed)

        coVerify(exactly = 3) { tmdb.fetchFeed(feed, 1) }
    }

    @Test
    fun `feed cache is keyed by language`() = runBlocking {
        val tmdb = mockk<TmdbApiClient>()
        var lang = "en-US"
        every { tmdb.currentLanguageTag() } answers { lang }
        coEvery { tmdb.fetchFeed(any(), any()) } returns PaginatedResponse(1, summaries(), 1, 1)
        val repo = TiwiRepository(tmdb, mockk(relaxed = true))

        repo.getFeedPage(TmdbFeed.MoviesPopular)
        lang = "pl-PL"
        repo.getFeedPage(TmdbFeed.MoviesPopular)

        coVerify(exactly = 2) { tmdb.fetchFeed(TmdbFeed.MoviesPopular, 1) }
    }

    @Test
    fun `priority season is requested before other seasons`() = runBlocking {
        val paths = CopyOnWriteArrayList<String>()
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path!!
                return if (path.contains("/season/")) {
                    paths.add(path.substringAfter("/season/").substringBefore('?'))
                    MockResponse().setBody("""{"name":"S","episodes":[]}""")
                } else {
                    MockResponse().setBody(
                        """{"id":1,"name":"Show","original_name":"Show","first_air_date":"2020-01-01","seasons":[{"season_number":1},{"season_number":2},{"season_number":3},{"season_number":4},{"season_number":5},{"season_number":6}]}""",
                    )
                }
            }
        }
        server.start()
        try {
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                val o = chain.request()
                val url = server.url(o.url.encodedPath).newBuilder()
                    .encodedQuery(o.url.encodedQuery).build()
                chain.proceed(o.newBuilder().url(url).build())
            }.build()
            val show = TmdbApiClient(client).getTvShowDetails(1, prioritySeason = 5)

            // The priority season holds a permit before any other season, so it is always among the
            // first SEASON_PARALLELISM requests. The wire order inside that window is a thread race.
            assertTrue(
                "priority season must not wait behind other seasons: $paths",
                "5" in paths.take(TmdbApiClient.SEASON_PARALLELISM),
            )
            assertEquals(listOf(1, 2, 3, 4, 5, 6), show.seasons.map { it.seasonNumber })
        } finally {
            server.shutdown()
        }
    }
}
