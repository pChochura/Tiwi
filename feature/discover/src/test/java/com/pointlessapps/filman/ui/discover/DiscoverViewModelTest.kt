package com.pointlessapps.filman.ui.discover

import com.pointlessapps.filman.data.api.TiwiRepository
import com.pointlessapps.filman.data.api.tmdb.HeroEnrichment
import com.pointlessapps.filman.data.local.DislikedManager
import com.pointlessapps.filman.data.local.DislikedState
import com.pointlessapps.filman.data.local.FavoritesManager
import com.pointlessapps.filman.data.local.ProgressManager
import com.pointlessapps.filman.data.local.WatchlistManager
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.model.PageResult
import com.pointlessapps.filman.data.recommendation.RecommendationManager
import com.pointlessapps.filman.ui.base.BaseEvent
import com.pointlessapps.filman.ui.components.trailer.ResolvedTrailer
import com.pointlessapps.filman.ui.components.trailer.TrailerResolver
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import kotlin.random.Random

@OptIn(ExperimentalCoroutinesApi::class)
class DiscoverViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val repository = mockk<TiwiRepository>()
    private val recommendations = mockk<RecommendationManager>()
    private val favorites = mockk<FavoritesManager>(relaxed = true) {
        every { favoritesFlow } returns MutableStateFlow(emptyList())
        every { getFavorites() } returns emptyList()
    }
    private val watchlist = mockk<WatchlistManager>(relaxed = true) {
        every { watchlistFlow } returns MutableStateFlow(emptyList())
        every { getWatchlist() } returns emptyList()
    }
    private val progress = mockk<ProgressManager>(relaxed = true) {
        every { progressItemsFlow } returns MutableStateFlow(emptyList())
    }
    private val disliked = mockk<DislikedManager>(relaxed = true) {
        every { state } returns MutableStateFlow(DislikedState())
    }

    /** Titles whose trailer cannot be played, and how often each title was looked up. */
    private val broken = HashSet<String>()
    private val lookups = HashMap<String, Int>()
    private val resolver = TrailerResolver { movie, _ ->
        val count = lookups.merge(movie.url, 1, Int::plus)
        if (movie.url in broken) null else ResolvedTrailer("${movie.url}#$count", 60_000L)
    }

    private fun movie(id: Int) =
        MovieItem(url = "movie_$id", titlePl = "T$id", posterUrl = "p", backgroundUrl = "bg", voteCount = 1000)

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        coEvery { recommendations.getPersonalizedRecommendations(any()) } returns (emptyList<MovieItem>() to false)
        coEvery { repository.getHeroEnrichment(any()) } returns HeroEnrichment(null, null, "yt")
        pool(20)
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun pool(count: Int) {
        coEvery { repository.getFeedPage(any(), any()) } returns
            PageResult(featuredItems = emptyList(), movies = (1..count).map(::movie))
    }

    private fun TestScope.create() = DiscoverViewModel(
        repository, recommendations, favorites, watchlist, progress, disliked, resolver, Random(3),
    ).also { advanceUntilIdle() }

    private fun TestScope.send(viewModel: DiscoverViewModel, event: DiscoverEvent) {
        viewModel.onEvent(event)
        advanceUntilIdle()
    }

    private val DiscoverViewModel.url get() = state.value.current!!.movie.url
    private val DiscoverViewModel.trailer get() = state.value.trailers[url]

    @Test
    fun `the shown title and the next two are looked up`() = runTest(dispatcher) {
        val viewModel = create()

        assertEquals(10, viewModel.state.value.items.size)
        assertEquals(viewModel.state.value.items.take(3).map { it.movie.url }.toSet(), lookups.keys)
        assertTrue(viewModel.trailer is TrailerState.Ready)
    }

    @Test
    fun `up and down move through the feed, which grows near its end`() = runTest(dispatcher) {
        val viewModel = create()
        val first = viewModel.url
        send(viewModel, DiscoverEvent.Previous)
        assertEquals(first, viewModel.url)

        repeat(7) { send(viewModel, DiscoverEvent.Next) }
        assertEquals(7, viewModel.state.value.index)
        val urls = viewModel.state.value.items.map { it.movie.url }
        assertEquals(20, urls.size)
        assertEquals(urls.size, urls.toSet().size)

        repeat(7) { send(viewModel, DiscoverEvent.Previous) }
        assertEquals(first, viewModel.url)
    }

    @Test
    fun `a coming title without a playable trailer is left out`() = runTest(dispatcher) {
        val order = create().state.value.items.map { it.movie.url }
        lookups.clear()
        broken += order[1]

        val viewModel = create()

        assertEquals(order[0], viewModel.url)
        send(viewModel, DiscoverEvent.Next)
        assertEquals(order[2], viewModel.url)
    }

    @Test
    fun `a stream that breaks is replaced and continues, then given up`() = runTest(dispatcher) {
        val viewModel = create()
        val url = viewModel.url

        send(viewModel, DiscoverEvent.TrailerFailed(url, 12_000L))
        val fresh = viewModel.trailer as TrailerState.Ready
        assertEquals("$url#2", fresh.trailer.streamUrl)
        assertEquals(12_000L, fresh.startPositionMs)

        send(viewModel, DiscoverEvent.TrailerFailed(url, 12_000L))
        send(viewModel, DiscoverEvent.TrailerFailed(url, 12_000L))
        assertEquals(TrailerState.Unavailable, viewModel.trailer)

        // Coming back to the title tries it again.
        send(viewModel, DiscoverEvent.Next)
        send(viewModel, DiscoverEvent.Previous)
        assertTrue(viewModel.trailer is TrailerState.Ready)
    }

    @Test
    fun `don't recommend replaces the title with the next one`() = runTest(dispatcher) {
        val viewModel = create()
        val (first, second) = viewModel.state.value.items.map { it.movie }

        viewModel.onEvent(BaseEvent.DontRecommend(first))
        advanceUntilIdle()

        verify { disliked.addDisliked(first) }
        assertEquals(second.url, viewModel.url)
        assertEquals(0, viewModel.state.value.index)
    }

    @Test
    fun `nothing to load is reported and can be retried`() = runTest(dispatcher) {
        pool(0)
        val viewModel = create()
        assertTrue(viewModel.state.value.loadFailed)
        assertFalse(viewModel.state.value.isLoading)

        pool(5)
        send(viewModel, DiscoverEvent.Retry)
        assertEquals(5, viewModel.state.value.items.size)
    }

    @Test
    fun `watch now opens the details with autoplay`() = runTest(dispatcher) {
        val viewModel = create()
        viewModel.onEvent(BaseEvent.OpenMovieDetails(viewModel.url, autoplay = true))

        val effect = viewModel.effect.first() as DiscoverEffect.NavigateToDetails
        assertTrue(effect.autoplay)
    }
}
