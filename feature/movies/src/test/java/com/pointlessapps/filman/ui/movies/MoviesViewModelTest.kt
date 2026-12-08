package com.pointlessapps.filman.ui.movies

import com.pointlessapps.filman.core.ui.R
import com.pointlessapps.filman.data.api.TiwiRepository
import com.pointlessapps.filman.data.local.DislikedManager
import com.pointlessapps.filman.data.local.DislikedState
import com.pointlessapps.filman.data.local.FavoritesManager
import com.pointlessapps.filman.data.local.ProgressManager
import com.pointlessapps.filman.data.local.WatchlistManager
import com.pointlessapps.filman.data.model.FilterOption
import com.pointlessapps.filman.data.model.MediaFilterState
import com.pointlessapps.filman.data.model.MediaType
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.model.PageResult
import com.pointlessapps.filman.data.model.SortOption
import com.pointlessapps.filman.data.model.TmdbFeed
import com.pointlessapps.filman.ui.base.BaseEvent
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MoviesViewModelTest {
    private val testDispatcher = StandardTestDispatcher()
    private val repository: TiwiRepository = mockk(relaxed = true)
    private val favoritesManager: FavoritesManager = mockk(relaxed = true)
    private val watchlistManager: WatchlistManager = mockk(relaxed = true)
    private val dislikedManager: DislikedManager = mockk(relaxed = true) {
        every { state } returns MutableStateFlow(DislikedState())
    }
    private val progressManager: ProgressManager = mockk(relaxed = true)

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        every { favoritesManager.favoritesFlow } returns MutableStateFlow(emptyList())
        every { watchlistManager.watchlistFlow } returns MutableStateFlow(emptyList())
        every { progressManager.progressItemsFlow } returns MutableStateFlow(emptyList())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private var nextId = 1

    // Every feed gets its own title: rows never repeat a title that is already on screen.
    private fun uniqueFeedPage(): PageResult {
        val item = MovieItem(url = "movie_${nextId++}", titlePl = "Item", posterUrl = "poster")
        return PageResult(listOf(item), listOf(item))
    }

    private fun createViewModel() = MoviesViewModel(
        repository = repository,
        favoritesManager = favoritesManager,
        watchlistManager = watchlistManager,
        progressManager = progressManager,
        dislikedManager = dislikedManager,
    )

    @Test
    fun `LoadHomeData loads curated feeds and movie genres in parallel`() =
        runTest(testDispatcher) {
            coEvery { repository.getFeedPage(any(), any()) } answers { uniqueFeedPage() }
            coEvery { repository.getMovieCategories() } returns listOf(FilterOption("28", "Action"))

            val viewModel = createViewModel()
            viewModel.onEvent(MoviesEvent.LoadHomeData)
            testDispatcher.scheduler.advanceUntilIdle()

            val state = viewModel.state.value
            assertFalse(state.isLoading)
            assertEquals(listOf(FilterOption("28", "Action")), state.availableGenres)
            assertTrue(state.moviesSections.isNotEmpty())
        }

    @Test
    fun `a title marked as not recommended disappears from every row at once`() =
        runTest(testDispatcher) {
            val dislikedFlow = MutableStateFlow(DislikedState())
            every { dislikedManager.state } returns dislikedFlow
            coEvery { repository.getFeedPage(any(), any()) } answers {
                val items = List(3) {
                    MovieItem(url = "movie_${nextId++}", titlePl = "Item", posterUrl = "poster")
                }
                PageResult(items, items)
            }
            coEvery { repository.getMovieCategories() } returns emptyList()

            val viewModel = createViewModel()
            viewModel.onEvent(MoviesEvent.LoadHomeData)
            testDispatcher.scheduler.advanceUntilIdle()

            val allTitles = viewModel.state.value.moviesSections.flatMap { s -> s.movies.map { it.movieItem } }
            assertTrue(allTitles.size > 1)
            val hidden = allTitles.first()

            dislikedFlow.value = DislikedState(items = listOf(hidden), updatedAt = 1L)
            testDispatcher.scheduler.advanceUntilIdle()

            val remaining = viewModel.state.value.moviesSections.flatMap { s -> s.movies.map { it.movieItem.url } }
            assertFalse(hidden.url in remaining)
            assertEquals(allTitles.map { it.url }.filter { it != hidden.url }, remaining)
        }

    @Test
    fun `DontRecommend event stores the title in the disliked manager`() =
        runTest(testDispatcher) {
            val item = MovieItem(url = "movie_5", titlePl = "Five", posterUrl = "p")

            createViewModel().onEvent(BaseEvent.DontRecommend(item))

            verify { dislikedManager.addDisliked(item) }
        }

    @Test
    fun `toggling genre loads filtered results, paginates, and resetting restores curated rails`() =
        runTest(testDispatcher) {
            val filtered1 = MovieItem(url = "movie_10", titlePl = "Filtered 1", posterUrl = "p10")
            val filtered2 = MovieItem(url = "movie_11", titlePl = "Filtered 2", posterUrl = "p11")
            val expectedFilter = MediaFilterState(selectedGenreIds = listOf(28))
            val expectedFeed = TmdbFeed.DiscoverFiltered(MediaType.MOVIE, expectedFilter)

            coEvery { repository.getFeedPage(any(), any()) } answers { uniqueFeedPage() }
            coEvery { repository.getMovieCategories() } returns listOf(FilterOption("28", "Action"))
            coEvery { repository.getFeedPage(expectedFeed, 1) } returns PageResult(
                featuredItems = emptyList(),
                movies = listOf(filtered1),
                feed = expectedFeed,
                page = 1,
                totalPages = 2,
            )
            coEvery { repository.getFeedPage(expectedFeed, 2) } returns PageResult(
                featuredItems = emptyList(),
                movies = listOf(filtered2),
                feed = expectedFeed,
                page = 2,
                totalPages = 2,
            )

            val viewModel = createViewModel()
            viewModel.onEvent(MoviesEvent.LoadHomeData)
            testDispatcher.scheduler.advanceUntilIdle()

            viewModel.onEvent(MoviesEvent.ToggleGenre(28))
            testDispatcher.scheduler.advanceUntilIdle()

            val filtered = viewModel.state.value.filteredSection
            assertNotNull(filtered)
            assertEquals(listOf("movie_10"), filtered!!.movies.map { it.movieItem.url })
            assertTrue(filtered.hasMore)

            viewModel.onEvent(MoviesEvent.LoadMoreForSection(R.string.filter_results_title))
            testDispatcher.scheduler.advanceUntilIdle()

            val paginated = viewModel.state.value.filteredSection!!
            assertEquals(listOf("movie_10", "movie_11"), paginated.movies.map { it.movieItem.url })
            assertFalse(paginated.hasMore)

            viewModel.onEvent(MoviesEvent.ResetFilters)
            testDispatcher.scheduler.advanceUntilIdle()

            assertNull(viewModel.state.value.filteredSection)
            assertFalse(viewModel.state.value.filterState.isActive)
            assertTrue(viewModel.state.value.moviesSections.isNotEmpty())
        }

    @Test
    fun `OpenFilterMenu live-updates overlayMenuData on filter change`() = runTest(testDispatcher) {
        coEvery { repository.getFeedPage(any(), any()) } returns PageResult(
            emptyList(),
            emptyList(),
        )
        coEvery { repository.getMovieCategories() } returns listOf(FilterOption("28", "Action"))

        val viewModel = createViewModel()
        viewModel.onEvent(MoviesEvent.LoadHomeData)
        testDispatcher.scheduler.advanceUntilIdle()

        viewModel.onEvent(MoviesEvent.OpenFilterMenu)
        assertNotNull(viewModel.state.value.overlayMenuData)
        val initialCount = viewModel.state.value.overlayMenuData!!.items.size

        viewModel.onEvent(MoviesEvent.SelectSort(SortOption.RATING_DESC))
        testDispatcher.scheduler.advanceUntilIdle()

        val updatedMenu = viewModel.state.value.overlayMenuData
        assertNotNull(updatedMenu)
        assertTrue(updatedMenu!!.items.size > initialCount)
        assertTrue(updatedMenu.items.any { it.id == "btn_reset_filters" })
    }
}
