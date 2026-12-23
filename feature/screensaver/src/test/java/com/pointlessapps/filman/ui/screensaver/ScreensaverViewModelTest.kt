package com.pointlessapps.filman.ui.screensaver

import com.pointlessapps.filman.data.api.TiwiRepository
import com.pointlessapps.filman.data.api.tmdb.CastMember
import com.pointlessapps.filman.data.api.tmdb.HeroEnrichment
import com.pointlessapps.filman.data.local.DislikedManager
import com.pointlessapps.filman.data.local.DislikedState
import com.pointlessapps.filman.data.local.FavoritesManager
import com.pointlessapps.filman.data.local.ProgressManager
import com.pointlessapps.filman.data.local.WatchlistManager
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.model.PageResult
import com.pointlessapps.filman.data.model.ProgressItem
import com.pointlessapps.filman.ui.components.trailer.ResolvedTrailer
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import kotlin.random.Random

@OptIn(ExperimentalCoroutinesApi::class)
class ScreensaverViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val repository = mockk<TiwiRepository>()
    private val watchlist = MutableStateFlow<List<MovieItem>>(emptyList())
    private val manager = mockk<WatchlistManager>()
    private val movie = MovieItem(url = "movie_1", titlePl = "Same title", posterUrl = "poster")
    private val otherMovie = MovieItem(url = "movie_2", titlePl = "Same title", posterUrl = "other")

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        coEvery { repository.getFeedPage(any(), any()) } returns PageResult(
            featuredItems = emptyList(),
            movies = listOf(movie, otherMovie),
        )
        coEvery { repository.getHeroEnrichment(any()) } returns null
        every { manager.watchlistFlow } returns watchlist
        every { manager.isInWatchlist(any()) } answers {
            watchlist.value.any { it.url == firstArg<String>() }
        }
        every { manager.addToWatchlist(any()) } answers {
            watchlist.value = watchlist.value + firstArg<MovieItem>()
        }
        every { manager.removeFromWatchlist(any()) } answers {
            watchlist.value = watchlist.value.filterNot { it.url == firstArg<String>() }
        }
    }

    @After
    fun tearDown() {
        ScreensaverTrailerSession.reset()
        Dispatchers.resetMain()
    }

    @Test
    fun `slides retain their original identities and metadata`() = runTest(dispatcher) {
        val viewModel = ScreensaverViewModel(repository, manager)
        advanceUntilIdle()

        assertEquals(setOf(movie, otherMovie), viewModel.movies.value.toSet())
        assertEquals(2, viewModel.movies.value.size)
        assertSame(watchlist, viewModel.watchlist)
    }

    @Test
    fun `watchlisted watched and disliked titles are not shown`() = runTest(dispatcher) {
        val watchlisted = MovieItem(url = "movie_3", titlePl = "Later", posterUrl = "p3")
        val watched = MovieItem(url = "movie_4", titlePl = "Seen", posterUrl = "p4")
        val disliked = MovieItem(url = "movie_5", titlePl = "Hidden", posterUrl = "p5")
        coEvery { repository.getFeedPage(any(), any()) } returns PageResult(
            featuredItems = emptyList(),
            movies = listOf(movie, otherMovie, watchlisted, watched, disliked),
        )
        watchlist.value = listOf(watchlisted)
        val progress = mockk<ProgressManager> {
            every { progressItemsFlow } returns MutableStateFlow(
                listOf(ProgressItem.Watched(url = "movie_4", parentUrl = "movie_4")),
            )
        }
        val dislikedManager = mockk<DislikedManager> {
            every { state } returns MutableStateFlow(DislikedState(items = listOf(disliked)))
        }

        val viewModel = ScreensaverViewModel(
            repository, manager, null, progress, dislikedManager, Random(1),
        )
        advanceUntilIdle()

        assertEquals(setOf(movie, otherMovie), viewModel.movies.value.toSet())
    }

    @Test
    fun `favorites are shown unless excluded and the watchlist is not mixed in`() =
        runTest(dispatcher) {
            val favorite = MovieItem(url = "movie_6", titlePl = "Fav", posterUrl = "p6")
            val inWatchlist = MovieItem(url = "movie_7", titlePl = "Later", posterUrl = "p7")
            watchlist.value = listOf(inWatchlist)
            val favorites = mockk<FavoritesManager> {
                every { favoritesFlow } returns MutableStateFlow(listOf(favorite))
            }

            val viewModel = ScreensaverViewModel(repository, manager, favorites)
            advanceUntilIdle()

            assertEquals(setOf(movie, otherMovie, favorite), viewModel.movies.value.toSet())
        }

    @Test
    fun `only planned slides look up a trailer, every slide gets cast and logo`() = runTest(dispatcher) {
        val hot = MovieItem(url = "movie_10", titlePl = "Hit", posterUrl = "p", popularity = 900.0)
        val quiet = MovieItem(url = "movie_11", titlePl = "Quiet", posterUrl = "p", popularity = 5.0)
        coEvery { repository.getFeedPage(any(), any()) } returns PageResult(
            featuredItems = emptyList(),
            movies = listOf(hot, quiet),
        )
        val cast = listOf(
            CastMember("A", "a", "https://x/a.jpg", 80.0),
            CastMember("B", "b", "https://x/b.jpg", 1.0),
        )
        coEvery { repository.getHeroEnrichment(quiet) } returns HeroEnrichment(
            logoUrl = "logo",
            certification = "PG",
            trailerUrl = null,
            cast = cast,
        )
        coEvery { repository.getHeroEnrichment(hot) } returns HeroEnrichment(
            logoUrl = "logo",
            certification = "PG",
            trailerUrl = "https://www.youtube.com/watch?v=abc",
            cast = cast,
        )
        val requested = mutableListOf<Pair<String, String?>>()
        val viewModel = ScreensaverViewModel(
            repository, manager, randomOverride = Random(1),
            trailerResolverOverride = { item, page ->
                requested += item.url to page
                ResolvedTrailer("stream", 30_000L)
            },
        )
        advanceUntilIdle()
        assertEquals(setOf("movie_10"), viewModel.hotUrls.value)

        // The first slides are loaded before they are shown; asking again loads nothing new.
        viewModel.loadExtras(quiet)
        viewModel.loadExtras(hot)
        advanceUntilIdle()

        // Two slides in a row never both play a trailer, and the popular one is preferred.
        assertEquals(setOf("movie_10"), viewModel.trailers.value.keys)
        assertEquals(listOf("movie_10" to "https://www.youtube.com/watch?v=abc"), requested)
        assertEquals("logo", viewModel.extras.value.getValue("movie_11").logoUrl)
        assertEquals(setOf("movie_10", "movie_11"), viewModel.cast.value.keys)
        assertEquals(80.0, viewModel.cast.value.getValue("movie_10").leadPopularity, 0.0)
    }

    @Test
    fun `no trailer is looked up when trailers are turned off`() = runTest(dispatcher) {
        val hot = MovieItem(url = "movie_10", titlePl = "Hit", posterUrl = "p", popularity = 900.0)
        coEvery { repository.getFeedPage(any(), any()) } returns PageResult(
            featuredItems = emptyList(),
            movies = listOf(hot),
        )
        coEvery { repository.getHeroEnrichment(any()) } returns HeroEnrichment(
            logoUrl = "logo",
            certification = null,
            trailerUrl = "https://www.youtube.com/watch?v=abc",
        )
        var lookups = 0
        val viewModel = ScreensaverViewModel(
            repository, manager,
            trailerResolverOverride = { _, _ ->
                lookups++
                ResolvedTrailer("stream", 30_000L)
            },
            trailersEnabled = { false },
        )
        advanceUntilIdle()

        assertEquals(0, lookups)
        assertTrue(viewModel.trailers.value.isEmpty())
        assertEquals("logo", viewModel.extras.value.getValue("movie_10").logoUrl)
    }

    @Test
    fun `no trailer is looked up after the trailers were stopped`() = runTest(dispatcher) {
        val hot = MovieItem(url = "movie_10", titlePl = "Hit", posterUrl = "p", popularity = 900.0)
        coEvery { repository.getFeedPage(any(), any()) } returns PageResult(
            featuredItems = emptyList(),
            movies = listOf(hot),
        )
        coEvery { repository.getHeroEnrichment(any()) } returns HeroEnrichment(
            logoUrl = "logo",
            certification = null,
            trailerUrl = "https://www.youtube.com/watch?v=abc",
        )
        var lookups = 0
        ScreensaverTrailerSession.disable()
        val viewModel = ScreensaverViewModel(
            repository, manager,
            trailerResolverOverride = { _, _ ->
                lookups++
                ResolvedTrailer("stream", 30_000L)
            },
        )
        advanceUntilIdle()

        assertEquals(0, lookups)
        assertTrue(viewModel.trailersStopped.value)
        assertTrue(viewModel.trailers.value.isEmpty())
    }

    @Test
    fun `resuming the trailers looks up the ones skipped while stopped`() = runTest(dispatcher) {
        val hot = MovieItem(url = "movie_10", titlePl = "Hit", posterUrl = "p", popularity = 900.0)
        coEvery { repository.getFeedPage(any(), any()) } returns PageResult(
            featuredItems = emptyList(),
            movies = listOf(hot),
        )
        coEvery { repository.getHeroEnrichment(any()) } returns HeroEnrichment(
            logoUrl = "logo",
            certification = null,
            trailerUrl = "https://www.youtube.com/watch?v=abc",
        )
        ScreensaverTrailerSession.disable()
        val viewModel = ScreensaverViewModel(
            repository, manager,
            trailerResolverOverride = { _, _ -> ResolvedTrailer("stream", 30_000L) },
        )
        advanceUntilIdle()
        assertTrue(viewModel.trailers.value.isEmpty())

        viewModel.toggleTrailers()
        advanceUntilIdle()

        assertEquals(setOf("movie_10"), viewModel.trailers.value.keys)
        assertTrue(!viewModel.trailersStopped.value)
    }

    @Test
    fun `a failing trailer lookup leaves the slide without a trailer`() = runTest(dispatcher) {
        val hot = MovieItem(url = "movie_10", titlePl = "Hit", posterUrl = "p", popularity = 900.0)
        coEvery { repository.getFeedPage(any(), any()) } returns PageResult(
            featuredItems = emptyList(),
            movies = listOf(hot),
        )
        coEvery { repository.getHeroEnrichment(any()) } returns HeroEnrichment(
            logoUrl = null,
            certification = null,
            trailerUrl = "https://www.youtube.com/watch?v=abc",
        )
        val viewModel = ScreensaverViewModel(
            repository, manager,
            trailerResolverOverride = { _, _ -> error("offline") },
        )
        advanceUntilIdle()

        assertTrue(viewModel.trailers.value.isEmpty())
        assertTrue(viewModel.extras.value.containsKey("movie_10"))
    }

    @Test
    fun `a trailer that failed is looked up again when its slide returns`() = runTest(dispatcher) {
        val hot = MovieItem(url = "movie_10", titlePl = "Hit", posterUrl = "p", popularity = 900.0)
        coEvery { repository.getFeedPage(any(), any()) } returns PageResult(
            featuredItems = emptyList(),
            movies = listOf(hot),
        )
        coEvery { repository.getHeroEnrichment(any()) } returns HeroEnrichment(
            logoUrl = null,
            certification = null,
            trailerUrl = "https://www.youtube.com/watch?v=abc",
        )
        val links = listOf("expired", "fresh")
        var lookups = 0
        val viewModel = ScreensaverViewModel(
            repository, manager,
            trailerResolverOverride = { _, _ -> ResolvedTrailer(links[lookups++], 30_000L) },
        )
        advanceUntilIdle()
        assertEquals("expired", viewModel.trailers.value.getValue("movie_10").streamUrl)

        viewModel.onTrailerFailed(hot)
        advanceUntilIdle()
        assertTrue(viewModel.trailers.value.isEmpty())
        assertEquals(1, lookups)

        viewModel.loadExtras(hot)
        viewModel.loadExtras(hot)
        advanceUntilIdle()
        assertEquals("fresh", viewModel.trailers.value.getValue("movie_10").streamUrl)
        assertEquals(2, lookups)
    }

    @Test
    fun `order is random per open`() = runTest(dispatcher) {
        val items = (1..30).map { MovieItem(url = "movie_$it", titlePl = "T$it", posterUrl = "p") }
        coEvery { repository.getFeedPage(any(), any()) } returns PageResult(
            featuredItems = emptyList(),
            movies = items,
        )
        val first = ScreensaverViewModel(repository, manager, randomOverride = Random(1))
        val second = ScreensaverViewModel(repository, manager, randomOverride = Random(2))
        advanceUntilIdle()

        assertEquals(items.toSet(), first.movies.value.toSet())
        assertTrue(first.movies.value != items)
        assertTrue(first.movies.value != second.movies.value)
    }

    @Test
    fun `toggle adds and removes the selected item by url`() = runTest(dispatcher) {
        watchlist.value = listOf(otherMovie)
        val viewModel = ScreensaverViewModel(repository, manager)
        advanceUntilIdle()

        assertTrue(viewModel.toggleWatchlist(movie))
        assertEquals(listOf(otherMovie, movie), viewModel.watchlist.value)
        assertFalse(viewModel.toggleWatchlist(movie))
        assertEquals(listOf(otherMovie), viewModel.watchlist.value)
        verify(exactly = 1) { manager.addToWatchlist(movie) }
        verify(exactly = 1) { manager.removeFromWatchlist(movie.url) }
    }

    @Test
    fun `toggle respects watchlist changes made elsewhere`() = runTest(dispatcher) {
        val viewModel = ScreensaverViewModel(repository, manager)
        advanceUntilIdle()
        watchlist.value = listOf(movie)

        assertFalse(viewModel.toggleWatchlist(movie))
        assertTrue(viewModel.watchlist.value.isEmpty())
    }
}
