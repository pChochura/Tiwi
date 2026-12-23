package com.pointlessapps.filman.ui.details

import com.pointlessapps.filman.data.api.TiwiRepository
import com.pointlessapps.filman.data.api.VideoUrlResolver
import com.pointlessapps.filman.data.api.YoutubeSearchService
import com.pointlessapps.filman.data.local.FavoritesManager
import com.pointlessapps.filman.data.local.ProgressManager
import com.pointlessapps.filman.data.local.WatchlistManager
import com.pointlessapps.filman.data.model.DetailedMedia
import com.pointlessapps.filman.data.model.DetailsRequest
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.model.ProgressItem
import com.pointlessapps.filman.ui.components.trailer.ResolvedTrailer
import com.pointlessapps.filman.ui.components.trailer.TrailerResolver
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import com.pointlessapps.filman.data.home.Mood
import com.pointlessapps.filman.data.home.PromptScope
import com.pointlessapps.filman.data.home.SurpriseSource
import com.pointlessapps.filman.data.model.MediaType
import com.pointlessapps.filman.data.model.PageResult
import com.pointlessapps.filman.data.model.TmdbFeed
import io.mockk.coVerify
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MovieDetailsHeroTrailerTest {
    private val dispatcher = StandardTestDispatcher()
    private val repository = mockk<TiwiRepository>(relaxed = true)
    private val progressManager = mockk<ProgressManager>(relaxed = true) {
        every { progressItemsFlow } returns MutableStateFlow(emptyList<ProgressItem>())
    }
    private val show = MovieItem(url = "show_1", titlePl = "Show", posterUrl = "p", isTvShow = true)
    private val trailerPage = "https://www.youtube.com/watch?v=abc"

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        coEvery { repository.getMediaDetails("show_1", any()) } returns
            DetailedMedia(baseItem = show, trailerUrl = trailerPage)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel(resolver: TrailerResolver?, enabled: Boolean) = MovieDetailsViewModel(
        repository = repository,
        videoUrlResolver = mockk<VideoUrlResolver>(relaxed = true),
        youtubeSearchService = mockk<YoutubeSearchService>(relaxed = true),
        favoritesManager = mockk<FavoritesManager>(relaxed = true),
        watchlistManager = mockk<WatchlistManager>(relaxed = true),
        progressManager = progressManager,
        heroTrailerResolver = resolver,
        heroTrailerEnabled = { enabled },
    )

    @Test
    fun `the hero trailer is resolved from the TMDB link once details load`() = runTest(dispatcher) {
        val requested = mutableListOf<Pair<String, String?>>()
        val vm = viewModel(
            resolver = { item, page ->
                requested += item.url to page
                ResolvedTrailer("stream", 60_000L)
            },
            enabled = true,
        )

        vm.onEvent(MovieDetailsEvent.LoadDetails(DetailsRequest.Url("show_1")))
        advanceUntilIdle()

        assertEquals(listOf("show_1" to trailerPage), requested)
        assertEquals("stream", vm.state.value.heroTrailer?.streamUrl)
    }

    @Test
    fun `next random draws from the same category and replaces the page`() = runTest(dispatcher) {
        val crime = (2..4).map { MovieItem(url = "show_$it", titlePl = "S$it", posterUrl = "p", isTvShow = true) }
        coEvery { repository.getFeedPage(any(), any()) } returns PageResult(emptyList(), crime + show)
        val vm = viewModel(resolver = null, enabled = false)
        val source = SurpriseSource(PromptScope.TV_SHOWS, Mood.PUZZLE, shown = listOf("show_1", "show_2", "show_3"))
        vm.onEvent(MovieDetailsEvent.LoadDetails(DetailsRequest.Url("show_1", surprise = source)))
        advanceUntilIdle()

        vm.onEvent(MovieDetailsEvent.PickNextRandom)
        advanceUntilIdle()

        val effect = vm.effect.first() as MovieDetailsEffect.NavigateToDetails
        assertEquals(true, effect.replaceCurrent)
        assertEquals(DetailsRequest.Url("show_4", true, source.copy(shown = source.shown + "show_4")), effect.request)
        coVerify(atLeast = 1) { repository.getFeedPage(TmdbFeed.DiscoverByGenre(MediaType.TV, 80), any()) }
    }

    @Test
    fun `no lookup when the setting is off`() = runTest(dispatcher) {
        var lookups = 0
        val vm = viewModel(
            resolver = { _, _ ->
                lookups++
                ResolvedTrailer("stream", null)
            },
            enabled = false,
        )

        vm.onEvent(MovieDetailsEvent.LoadDetails(DetailsRequest.Url("show_1")))
        advanceUntilIdle()

        assertEquals(0, lookups)
        assertNull(vm.state.value.heroTrailer)
    }

    @Test
    fun `a failing lookup leaves the hero without a trailer`() = runTest(dispatcher) {
        val vm = viewModel(resolver = { _, _ -> error("offline") }, enabled = true)

        vm.onEvent(MovieDetailsEvent.LoadDetails(DetailsRequest.Url("show_1")))
        advanceUntilIdle()

        assertNull(vm.state.value.heroTrailer)
        assertEquals(show, vm.state.value.mediaDetails?.baseItem)
    }
}
