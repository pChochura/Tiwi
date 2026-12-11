package com.pointlessapps.filman.ui.home

import app.cash.turbine.test
import com.pointlessapps.filman.data.api.TiwiRepository
import com.pointlessapps.filman.data.local.DislikedManager
import com.pointlessapps.filman.data.local.DislikedState
import com.pointlessapps.filman.data.local.FavoritesManager
import com.pointlessapps.filman.data.local.NewEpisodesManager
import com.pointlessapps.filman.data.local.ProgressManager
import com.pointlessapps.filman.data.local.WatchlistManager
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.model.PageResult
import com.pointlessapps.filman.data.model.ProgressItem
import com.pointlessapps.filman.data.recommendation.RecommendationManager
import com.pointlessapps.filman.utils.MainDispatcherRule
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertTrue
import com.pointlessapps.filman.core.ui.R
import com.pointlessapps.filman.data.model.TmdbFeed
import com.pointlessapps.filman.data.model.TrendingWindow
import com.pointlessapps.filman.ui.components.sections.MoviesGridItem
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val repository: TiwiRepository = mockk()
    private val recommendationManager: RecommendationManager = mockk()
    private val newEpisodesManager: NewEpisodesManager = mockk()
    private val favoritesManager: FavoritesManager = mockk()
    private val progressManager: ProgressManager = mockk()
    private val watchlistManager: WatchlistManager = mockk()
    private val dislikedManager: DislikedManager = mockk(relaxed = true) {
        every { state } returns MutableStateFlow(DislikedState())
    }

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var snapshotStore: HomeSnapshotStore

    private lateinit var favoritesFlow: MutableStateFlow<List<MovieItem>>
    private lateinit var progressFlow: MutableStateFlow<List<ProgressItem>>
    private lateinit var watchlistFlow: MutableStateFlow<List<MovieItem>>
    private lateinit var newEpisodesFlow: MutableStateFlow<List<MovieItem>>

    @Before
    fun setUp() {
        favoritesFlow = MutableStateFlow(emptyList())
        progressFlow = MutableStateFlow(emptyList())
        watchlistFlow = MutableStateFlow(emptyList())
        newEpisodesFlow = MutableStateFlow(emptyList())
        snapshotStore = HomeSnapshotStore(
            file = File(tempFolder.root, "home_snapshot.json"),
            ioDispatcher = Dispatchers.Unconfined,
        )
    }

    private fun createViewModel(): HomeViewModel {
        every { favoritesManager.favoritesFlow } returns favoritesFlow
        every { progressManager.progressItemsFlow } returns progressFlow
        every { watchlistManager.watchlistFlow } returns watchlistFlow
        every { newEpisodesManager.newEpisodesFlow } returns newEpisodesFlow
        every { favoritesManager.getFavorites() } answers { favoritesFlow.value }
        every { watchlistManager.getWatchlist() } answers { watchlistFlow.value }
        every { repository.currentLanguageTag() } returns "pl"
        coEvery { repository.getMovieCategories() } returns emptyList()
        coEvery { repository.getTvCategories() } returns emptyList()
        coEvery { repository.enrichHeroItems(any()) } answers { firstArg() }

        return HomeViewModel(
            repository = repository,
            recommendationManager = recommendationManager,
            newEpisodesManager = newEpisodesManager,
            snapshotStore = snapshotStore,
            favoritesManager = favoritesManager,
            progressManager = progressManager,
            watchlistManager = watchlistManager,
            dislikedManager = dislikedManager,
        )
    }

    @Test
    fun `LoadData fetches home movies and recommendations successfully`() = runTest {
        // Arrange
        val featuredItem = MovieItem(url = "movie_1", titlePl = "Test1", posterUrl = "poster1")
        val movieItem = MovieItem(url = "movie_2", titlePl = "Test2", posterUrl = "poster2")
        val pageResult =
            PageResult(featuredItems = listOf(featuredItem), movies = listOf(movieItem))

        coEvery { repository.getFeedPage(any(), any()) } returns pageResult
        coEvery { recommendationManager.getPersonalizedRecommendations() } returns Pair(
            emptyList(),
            false,
        )

        val viewModel = createViewModel()

        // Act & Assert
        viewModel.state.test {
            // consume initial state
            awaitItem()

            viewModel.onEvent(HomeEvent.LoadHomeData)

            var currentState = awaitItem()
            if (currentState.shared.isLoading) {
                currentState = awaitItem()
            }

            assertFalse(currentState.shared.isLoading)

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `Watchlist filters out watched movies and finished series`() = runTest {
        val watchedMovie = ProgressItem.Watched(url = "movie_10", parentUrl = null)
        val finishedShow = ProgressItem.Watched(
            url = "show_20_1_10",
            parentUrl = "show_20",
            hasNextEpisode = false,
        )
        progressFlow.value = listOf(watchedMovie, finishedShow)

        val item1 = MovieItem(url = "movie_10", titlePl = "Watched Movie", posterUrl = "poster")
        val item2 = MovieItem(url = "movie_11", titlePl = "Unwatched Movie", posterUrl = "poster")
        val item3 = MovieItem(
            url = "show_20",
            titlePl = "Finished Show",
            posterUrl = "poster",
            isTvShow = true,
        )
        val item4 = MovieItem(
            url = "show_21",
            titlePl = "Ongoing Show",
            posterUrl = "poster",
            isTvShow = true,
        )
        watchlistFlow.value = listOf(item1, item2, item3, item4)

        val viewModel = createViewModel()

        viewModel.state.test {
            val state = awaitItem()
            assertEquals(2, state.watchlist.size)
            assertEquals("movie_11", state.watchlist[0].url)
            assertEquals("show_21", state.watchlist[1].url)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `Continue watching shows only active items and jump back in shows dropped items`() =
        runTest {
            val now = System.currentTimeMillis()
            val activeItem = ProgressItem.InProgress(
                url = "movie_active",
                parentUrl = null,
                progressPercentage = 0.4f,
                progressMs = 1_000_000L,
                timestamp = now - 2L * 24 * 60 * 60 * 1000L, // 2 days ago
            )
            val droppedItem = ProgressItem.InProgress(
                url = "movie_dropped",
                parentUrl = null,
                progressPercentage = 0.5f,
                progressMs = 1_500_000L,
                timestamp = now - 45L * 24 * 60 * 60 * 1000L, // 45 days ago
            )
            val sampledItem = ProgressItem.InProgress(
                url = "movie_sampled",
                parentUrl = null,
                progressPercentage = 0.01f,
                progressMs = 30_000L,
                timestamp = now - 1L * 24 * 60 * 60 * 1000L, // 1 day ago
            )
            progressFlow.value = listOf(activeItem, droppedItem, sampledItem)

            val viewModel = createViewModel()

            viewModel.state.test {
                val state = awaitItem()
                assertEquals(1, state.progressItems.size)
                assertEquals("movie_active", state.progressItems.first().url)

                assertEquals(1, state.jumpBackInItems.size)
                assertEquals("movie_dropped", state.jumpBackInItems.first().url)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `Favorites change updates For You section automatically`() = runTest {
        val featuredItem = MovieItem(url = "movie_1", titlePl = "Test1", posterUrl = "poster1")
        val movieItem = MovieItem(url = "movie_2", titlePl = "Test2", posterUrl = "poster2")
        val pageResult =
            PageResult(featuredItems = listOf(featuredItem), movies = listOf(movieItem))

        val recMovie1 = MovieItem(url = "movie_rec_1", titlePl = "Rec 1", posterUrl = "poster1")
        val recMovie2 = MovieItem(url = "movie_rec_2", titlePl = "Rec 2", posterUrl = "poster2")

        coEvery { repository.getFeedPage(any(), any()) } returns pageResult
        coEvery { recommendationManager.getPersonalizedRecommendations() } returns (listOf(recMovie1) to false) andThen (listOf(
            recMovie1,
            recMovie2,
        ) to false)

        val viewModel = createViewModel()
        viewModel.onEvent(HomeEvent.LoadHomeData)

        testScheduler.advanceUntilIdle()

        // Add a favorite and advance past debounce window
        favoritesFlow.value =
            listOf(MovieItem(url = "movie_fav", titlePl = "Fav", posterUrl = "poster_fav"))
        testScheduler.advanceTimeBy(1000)
        testScheduler.advanceUntilIdle()

        val forYouSection =
            viewModel.state.value.moviesSections.find { it.title == com.pointlessapps.filman.core.ui.R.string.home_for_you }
        assertEquals(2, forYouSection?.movies?.size)
    }

    private fun item(url: String, isTv: Boolean = false) =
        MovieItem(url = url, titlePl = url, posterUrl = "p_$url", isTvShow = isTv)

    private fun page(feed: TmdbFeed, vararg urls: String, featured: List<MovieItem> = emptyList()) =
        PageResult(
            feed = feed,
            featuredItems = featured,
            movies = urls.map { item(it) },
        )

    private val trendingFeed = TmdbFeed.TrendingAll(TrendingWindow.DAY)
    private val seriesFeed = TmdbFeed.TrendingTv(TrendingWindow.WEEK)

    private fun List<com.pointlessapps.filman.ui.components.sections.MoviesSection>.titles() =
        map { it.title }

    @Test
    fun `Rows are published progressively and end in fixed order`() = runTest {
        val heroItem = item("hero").copy(backgroundUrl = "backdrop_hero")
        val slowSeries = CompletableDeferred<PageResult>()
        val slowToday = CompletableDeferred<PageResult>()
        // The first trending request is the hero; the row's page is random (can also be 1), so
        // every later trending request is the slow row.
        var trendingCalls = 0
        coEvery { repository.getFeedPage(any(), any()) } coAnswers {
            val feed = firstArg<TmdbFeed>()
            when {
                feed == trendingFeed && trendingCalls++ == 0 ->
                    page(trendingFeed, "x", featured = listOf(heroItem)).let { it.copy(movies = listOf(heroItem) + it.movies) }
                feed == trendingFeed -> slowToday.await()
                feed == TmdbFeed.MoviesPopular -> page(TmdbFeed.MoviesPopular, "pop1", "pop2")
                else -> slowSeries.await()
            }
        }
        coEvery { recommendationManager.getPersonalizedRecommendations() } returns
            (listOf(item("rec1")) to false)

        val viewModel = createViewModel()
        viewModel.onEvent(HomeEvent.LoadHomeData)

        // Hero and "For You" are visible while the slow feeds are still pending.
        var state = viewModel.state.value
        assertFalse(state.isLoading)
        assertEquals(listOf("hero"), state.featuredItems.map { it.url })
        assertEquals(listOf(R.string.home_for_you), state.moviesSections.titles())

        slowSeries.complete(page(seriesFeed, "s1", "s2"))
        assertEquals(listOf(R.string.home_for_you), viewModel.state.value.moviesSections.titles())

        slowToday.complete(page(trendingFeed, "t1", "t2"))
        testScheduler.advanceUntilIdle()

        state = viewModel.state.value
        assertEquals(
            listOf(
                R.string.home_for_you,
                R.string.home_trending_today,
                R.string.home_recommended,
                R.string.home_trending_series,
            ),
            state.moviesSections.titles(),
        )
        assertFalse(state.isShowingStaleData)
    }

    @Test
    fun `Fixed rows do not repeat titles across rows`() = runTest {
        coEvery { repository.getFeedPage(any(), any()) } coAnswers {
            when (firstArg<TmdbFeed>()) {
                trendingFeed -> page(trendingFeed, "a", "b", "c", "d", "e", "f", "g")
                TmdbFeed.MoviesPopular -> page(TmdbFeed.MoviesPopular, "a", "b", "h", "i", "j", "k", "l")
                else -> page(seriesFeed, "c", "m", "n", "o", "p", "q", "r")
            }
        }
        coEvery { recommendationManager.getPersonalizedRecommendations() } returns (emptyList<MovieItem>() to false)

        val viewModel = createViewModel()
        viewModel.onEvent(HomeEvent.LoadHomeData)
        testScheduler.advanceUntilIdle()

        val urls = viewModel.state.value.moviesSections.flatMap { s -> s.movies.map { it.movieItem.url } }
        assertEquals(urls.size, urls.toSet().size)
    }

    @Test
    fun `All feeds failing shows the error`() = runTest {
        coEvery { repository.getFeedPage(any(), any()) } returns PageResult(featuredItems = emptyList(), movies = emptyList(), errorMessage = "boom")
        coEvery { recommendationManager.getPersonalizedRecommendations() } returns (emptyList<MovieItem>() to false)

        val viewModel = createViewModel()
        viewModel.onEvent(HomeEvent.LoadHomeData)
        testScheduler.advanceUntilIdle()

        assertFalse(viewModel.state.value.isLoading)
        assertTrue(viewModel.state.value.errorMessage != null)
        assertTrue(viewModel.state.value.moviesSections.isEmpty())
    }

    private suspend fun seedSnapshot() {
        snapshotStore.save(
            language = "pl",
            hero = listOf(item("hero_old")),
            sections = listOf(
                HomeSnapshotSection(
                    slot = HomeSlot.TRENDING_TODAY,
                    movies = listOf(item("old1"), item("old_disliked"), item("old_watched")),
                    feed = trendingFeed,
                ),
                HomeSnapshotSection(
                    slot = HomeSlot.TRENDING_SERIES,
                    movies = listOf(item("old_watched")),
                    feed = seriesFeed,
                ),
            ),
        )
    }

    @Test
    fun `Snapshot is shown first as stale, filtered, then replaced by fresh data`() = runTest {
        seedSnapshot()
        progressFlow.value = listOf(ProgressItem.Watched(url = "old_watched", parentUrl = null))
        every { dislikedManager.state } returns MutableStateFlow(
            DislikedState(items = listOf(item("old_disliked"))),
        )
        val gate = CompletableDeferred<Unit>()
        coEvery { repository.getFeedPage(any(), any()) } coAnswers {
            gate.await()
            page(firstArg(), "n1", "n2", "n3", "n4", "n5", "n6", "n7", featured = listOf(item("hero_new")))
        }
        coEvery { recommendationManager.getPersonalizedRecommendations() } returns (emptyList<MovieItem>() to false)

        val viewModel = createViewModel()
        viewModel.onEvent(HomeEvent.LoadHomeData)

        var state = viewModel.state.value
        assertTrue(state.isShowingStaleData)
        assertFalse(state.isLoading)
        assertEquals(listOf("hero_old"), state.featuredItems.map { it.url })
        assertEquals(listOf(R.string.home_trending_today), state.moviesSections.titles())
        assertEquals(listOf("old1"), state.moviesSections.single().movies.map { it.movieItem.url })

        gate.complete(Unit)
        testScheduler.advanceUntilIdle()

        state = viewModel.state.value
        assertFalse(state.isShowingStaleData)
        assertEquals(listOf("hero_new"), state.featuredItems.map { it.url })
        assertTrue(state.moviesSections.flatMap { it.movies }.none { it.movieItem.url.startsWith("old") })
        // A successful load refreshes the persisted snapshot.
        assertEquals("hero_new", snapshotStore.load("pl")?.hero?.single()?.url)
    }

    @Test
    fun `Stale snapshot is kept when every feed fails`() = runTest {
        seedSnapshot()
        coEvery { repository.getFeedPage(any(), any()) } returns PageResult(featuredItems = emptyList(), movies = emptyList(), errorMessage = "offline")
        coEvery { recommendationManager.getPersonalizedRecommendations() } returns (emptyList<MovieItem>() to false)

        val viewModel = createViewModel()
        viewModel.onEvent(HomeEvent.LoadHomeData)
        testScheduler.advanceUntilIdle()

        val state = viewModel.state.value
        assertTrue(state.isShowingStaleData)
        assertFalse(state.isLoading)
        assertEquals(null, state.errorMessage)
        assertTrue(state.moviesSections.isNotEmpty())
    }
}
