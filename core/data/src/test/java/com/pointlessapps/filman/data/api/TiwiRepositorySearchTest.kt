package com.pointlessapps.filman.data.api

import com.pointlessapps.filman.data.api.dto.Actor
import com.pointlessapps.filman.data.api.dto.MediaSummary
import com.pointlessapps.filman.data.api.dto.Movie
import com.pointlessapps.filman.data.api.dto.PaginatedResponse
import com.pointlessapps.filman.data.api.tmdb.TmdbApiClient
import com.pointlessapps.filman.data.model.MediaType
import com.pointlessapps.filman.data.model.TmdbFeed
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class TiwiRepositorySearchTest {
    @Test
    fun `search excludes null empty and blank poster paths`() = runTest {
        val tmdb: TmdbApiClient = mockk()
        val repository = TiwiRepository(tmdb, mockk<StreamApiLinkSource>())
        val results = listOf(
            MediaSummary(1, "Movie", "", posterPath = "/movie.jpg", mediaType = "MOVIE"),
            MediaSummary(2, "Show", "", posterPath = "/show.jpg", mediaType = "TV_SHOW"),
            MediaSummary(3, "Missing", "", mediaType = "MOVIE"),
            MediaSummary(4, "Empty", "", posterPath = "", mediaType = "TV_SHOW"),
            MediaSummary(5, "Blank", "", posterPath = "  ", mediaType = "MOVIE"),
        )
        coEvery { tmdb.search(query = "query", page = 1) } returns
                PaginatedResponse(1, results, 1, results.size)

        val search = repository.searchMovies("query").toList().single()

        assertEquals(listOf("movie_1"), search.movies.map { it.url })
        assertEquals(listOf("show_2"), search.tvShows.map { it.url })
        assertEquals("https://image.tmdb.org/t/p/w500/movie.jpg", search.movies.single().posterUrl)
        assertEquals("https://image.tmdb.org/t/p/w500/show.jpg", search.tvShows.single().posterUrl)
    }

    @Test
    fun `a description adds fitting titles before the ones found by name`() = runTest {
        val tmdb: TmdbApiClient = mockk()
        val repository = TiwiRepository(tmdb, mockk<StreamApiLinkSource>())
        val byName = MediaSummary(1, "Świąteczna komedia romantyczna", "", posterPath = "/1.jpg", mediaType = "MOVIE")
        val fitting = MediaSummary(771, "Kevin sam w domu", "", posterPath = "/2.jpg", mediaType = "MOVIE")
        coEvery { tmdb.search(any(), any(), any()) } returns PaginatedResponse(1, listOf(byName), 1, 1)
        coEvery { tmdb.searchPeople(any()) } throws java.io.IOException("offline")
        coEvery { tmdb.fetchFeed(match { it is TmdbFeed.Discover && it.mediaType == MediaType.MOVIE }, 1) } returns
            PaginatedResponse(1, listOf(fitting), 3, 60)
        coEvery { tmdb.fetchFeed(match { it is TmdbFeed.Discover && it.mediaType == MediaType.TV }, 1) } returns
            PaginatedResponse(1, emptyList(), 1, 0)

        val search = repository.searchMovies("świąteczna komedia").toList().single()

        assertEquals(listOf("movie_1"), search.movies.map { it.url })
        assertEquals(listOf("movie_771"), search.described.single().movies.map { it.url })
        assertEquals(true, search.describedFirst)
        assertEquals(null, search.errorMessage)
    }

    @Test
    fun `a full name puts people first and unknown words may be a TMDB keyword`() = runTest {
        val tmdb: TmdbApiClient = mockk()
        val repository = TiwiRepository(tmdb, mockk<StreamApiLinkSource>())
        coEvery { tmdb.search(any(), any(), any()) } returns PaginatedResponse(1, emptyList(), 1, 0)
        coEvery { tmdb.searchPeople(any()) } returns listOf(Actor(31, "Tom Hanks", "/t.jpg"))
        coEvery { tmdb.findKeywordId("tom hanks") } returns null

        val search = repository.searchMovies("tom hanks").toList().single()

        assertEquals("31", search.people.single().url)
        assertEquals(true, search.peopleFirst)
        assertEquals(emptyList<Any>(), search.described)

        coEvery { tmdb.findKeywordId("tennis") } returns 1488
        coEvery { tmdb.fetchFeed(any(), any()) } returns
            PaginatedResponse(1, listOf(MediaSummary(9, "Challengers", "", posterPath = "/c.jpg", mediaType = "MOVIE")), 1, 1)
        val described = repository.searchMovies("tennis").toList().single()
        assertEquals("1488", (described.described.first().feed as TmdbFeed.Discover).params.withKeywords)
        assertEquals(false, described.describedFirst)
    }

    @Test
    fun `movie details preserve TMDB ID`() = runTest {
        val tmdb: TmdbApiClient = mockk()
        val extractor: StreamApiLinkSource = mockk(relaxed = true)
        val repository = TiwiRepository(tmdb, extractor)
        coEvery { tmdb.getMovieDetails(123) } returns Movie(123, "Movie", "")

        assertEquals(123, repository.getMediaDetails("movie_123")?.tmdbId)
    }
}
