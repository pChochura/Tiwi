package com.pointlessapps.filman.data.home

import com.pointlessapps.filman.data.api.TiwiRepository
import com.pointlessapps.filman.data.api.tmdb.HeroEnrichment
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.model.PageResult
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class DiscoverFeedTest {
    private val repository = mockk<TiwiRepository>()

    private fun movie(id: Int, backdrop: String? = "bg") =
        MovieItem(url = "movie_$id", titlePl = "T$id", posterUrl = "p", backgroundUrl = backdrop, voteCount = 1000)

    private fun pool(vararg movies: MovieItem) {
        coEvery { repository.getFeedPage(any(), any()) } returns PageResult(featuredItems = emptyList(), movies = movies.toList())
    }

    private suspend fun load(
        shown: MutableSet<String> = HashSet(),
        recommended: List<MovieItem> = emptyList(),
        favorites: List<MovieItem> = emptyList(),
        disliked: Set<String> = emptySet(),
    ) = DiscoverFeed.loadBatch(repository, recommended, favorites, emptyList(), emptyList(), disliked, shown, Random(1))

    @Test
    fun `keeps titles with a trailer and a backdrop and adds their details`() = runTest {
        pool(movie(1), movie(2), movie(3, backdrop = null))
        coEvery { repository.getHeroEnrichment(any()) } returns HeroEnrichment("logo", "16", "yt", genres = listOf("Drama"))
        coEvery { repository.getHeroEnrichment(match { it.url == "movie_2" }) } returns HeroEnrichment(null, null)

        val batch = load()

        assertEquals(listOf("movie_1"), batch.map { it.movie.url })
        assertEquals("logo", batch.single().movie.logoUrl)
        assertEquals("yt", batch.single().trailerPageUrl)
        assertEquals(listOf("Drama"), batch.single().genres)
    }

    @Test
    fun `never repeats a title, but a failed lookup does not use it up`() = runTest {
        pool(movie(1), movie(2))
        coEvery { repository.getHeroEnrichment(any()) } returns HeroEnrichment(null, null, "yt")
        coEvery { repository.getHeroEnrichment(match { it.url == "movie_2" }) } returns null
        val shown = HashSet<String>()

        assertEquals(listOf("movie_1"), load(shown).map { it.movie.url })
        assertFalse("movie_2" in shown)

        coEvery { repository.getHeroEnrichment(match { it.url == "movie_2" }) } returns HeroEnrichment(null, null, "yt")
        assertEquals(listOf("movie_2"), load(shown).map { it.movie.url })
        assertTrue(load(shown).isEmpty())
    }

    @Test
    fun `draws from the recommendations and skips library and disliked titles`() = runTest {
        pool(movie(1), movie(2))
        coEvery { repository.getHeroEnrichment(any()) } returns HeroEnrichment(null, null, "yt")

        val batch = load(recommended = listOf(movie(9)), favorites = listOf(movie(1)), disliked = setOf("movie_2"))

        assertEquals(listOf("movie_9"), batch.map { it.movie.url })
    }
}
