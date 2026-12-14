package com.pointlessapps.filman.ui.home

import com.pointlessapps.filman.ui.base.HeroScreen
import com.pointlessapps.filman.ui.base.planHeroes
import com.pointlessapps.filman.core.ui.R
import com.pointlessapps.filman.data.api.TiwiRepository
import com.pointlessapps.filman.data.home.HomePrompt
import com.pointlessapps.filman.data.home.HomePromptPlan
import com.pointlessapps.filman.data.home.HomeSectionPlanner
import com.pointlessapps.filman.data.home.PromptSessionDismissals
import com.pointlessapps.filman.data.home.PromptType
import com.pointlessapps.filman.data.home.PromptVisit
import com.pointlessapps.filman.data.home.chooseSurpriseTitle
import com.pointlessapps.filman.data.home.withoutDismissed
import com.pointlessapps.filman.data.local.PromptState
import com.pointlessapps.filman.data.local.PromptStateManager
import com.pointlessapps.filman.data.local.DislikedManager
import com.pointlessapps.filman.data.local.FavoritesManager
import com.pointlessapps.filman.data.local.NewEpisodesManager
import com.pointlessapps.filman.data.local.ProgressManager
import com.pointlessapps.filman.data.local.WatchlistManager
import com.pointlessapps.filman.data.local.distinctBySeries
import com.pointlessapps.filman.data.local.extractFullyWatchedUrls
import com.pointlessapps.filman.data.local.extractWatchedUrls
import com.pointlessapps.filman.data.local.filterUnwatched
import com.pointlessapps.filman.data.local.filterUnwatchedEpisodes
import com.pointlessapps.filman.data.local.toActiveContinueWatchingItems
import com.pointlessapps.filman.data.local.toJumpBackInItems
import com.pointlessapps.filman.data.model.DetailsRequest
import com.pointlessapps.filman.data.local.canonicalUrl
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.model.PageResult
import com.pointlessapps.filman.data.model.ProgressItem
import com.pointlessapps.filman.data.model.TmdbFeed
import com.pointlessapps.filman.data.model.TrendingWindow
import com.pointlessapps.filman.data.recommendation.RecommendationManager
import com.pointlessapps.filman.data.rows.RowScope
import com.pointlessapps.filman.data.rows.SessionSeed
import com.pointlessapps.filman.data.rows.createRng
import com.pointlessapps.filman.data.rows.excludeSeen
import com.pointlessapps.filman.data.rows.getFeedPageWithFallback
import com.pointlessapps.filman.data.rows.prepareRowItems
import com.pointlessapps.filman.data.rows.randomPage
import com.pointlessapps.filman.ui.base.BaseEvent
import com.pointlessapps.filman.ui.base.BaseEvent.RemoveFromContinueWatching
import com.pointlessapps.filman.ui.base.BaseViewModel
import com.pointlessapps.filman.ui.base.loadMoreMoviesForSection
import com.pointlessapps.filman.ui.components.sections.MoviesGridItem
import com.pointlessapps.filman.ui.components.sections.MoviesSection
import com.pointlessapps.filman.ui.core.AppToaster
import com.pointlessapps.filman.ui.core.TextValue
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlin.random.Random

class HomeViewModel(
    private val repository: TiwiRepository,
    private val recommendationManager: RecommendationManager,
    private val newEpisodesManager: NewEpisodesManager,
    private val snapshotStore: HomeSnapshotStore,
    favoritesManager: FavoritesManager,
    progressManager: ProgressManager,
    watchlistManager: WatchlistManager,
    dislikedManager: DislikedManager,
    private val promptStateManager: PromptStateManager? = null,
) : BaseViewModel<HomeState, HomeEvent, HomeEffect>(
    initialState = HomeState(),
    favoritesManager = favoritesManager,
    progressManager = progressManager,
    watchlistManager = watchlistManager,
    dislikedManager = dislikedManager,
) {
    private var currentLoadJob: Job? = null
    private val infinite = createInfiniteRows(repository, RowScope.HOME)

    init {
        launchHandled {
            combine(
                watchlistManager.watchlistFlow,
                progressManager.progressItemsFlow,
                newEpisodesManager.newEpisodesFlow,
            ) { watchlist, progressItems, newEpisodes ->
                val distinctSeries = progressItems.distinctBySeries()
                val fullyWatchedUrls = distinctSeries.extractFullyWatchedUrls()
                val watchedUrls = progressItems.extractWatchedUrls()
                val filteredWatchlist = watchlist.filterUnwatched(fullyWatchedUrls)
                val filteredNewEpisodes = newEpisodes.filterUnwatchedEpisodes(watchedUrls)
                val activeContinueWatching =
                    distinctSeries.toActiveContinueWatchingItems(allProgressItems = progressItems)
                val jumpBackInItems =
                    distinctSeries.toJumpBackInItems(allProgressItems = progressItems)
                LibrarySnapshot(
                    filteredWatchlist,
                    activeContinueWatching,
                    jumpBackInItems,
                    filteredNewEpisodes,
                )
            }.collect { combined ->
                updateState {
                    it.copy(
                        watchlist = combined.watchlist,
                        progressItems = combined.progressItems,
                        jumpBackInItems = combined.jumpBackInItems,
                        newEpisodes = combined.newEpisodes,
                    )
                }
            }
        }
        observeFavoritesChanges()
    }

    private data class PromptInputs(
        val library: PromptLibrary,
        val candidates: List<MovieItem>,
        val dismissedSpots: Set<String>,
        val seed: Long,
    )

    private data class PromptLibrary(
        val progress: List<ProgressItem>,
        val favorites: List<MovieItem>,
        val watchlist: List<MovieItem>,
        val dislikedKeys: Set<String>,
        val promptState: PromptState,
    )

    /** The last plan before dismissed spots are removed; the next plan keeps its cards in place. */
    private var plannedPrompts: HomePromptPlan? = null
    private var plannedSeed: Long? = null

    /** Titles shown on the previous visit; the next visit draws them less often. */
    private var shownBefore: Set<String> = emptySet()

    // After the fields above: the collector can run right away (immediate dispatcher) and reads them.
    init {
        observePrompts()
    }

    /**
     * Plans the prompt cards again whenever the library, the answered prompts, the loaded rows or
     * the visit change. Only the fixed rows feed the candidates, so scrolling never reshuffles the
     * cards; a new visit ([PromptVisit]) draws new ones.
     */
    private fun observePrompts() {
        val library = combine(
            progressManager?.progressItemsFlow ?: flowOf(emptyList()),
            favoritesManager?.favoritesFlow ?: flowOf(emptyList()),
            watchlistManager?.watchlistFlow ?: flowOf(emptyList()),
            dislikedManager?.state?.map { it.keys } ?: flowOf(emptySet()),
            promptStateManager?.state ?: flowOf(PromptState()),
        ) { progress, favorites, watchlist, dislikedKeys, promptState ->
            PromptLibrary(progress, favorites, watchlist, dislikedKeys, promptState)
        }
        val candidates = state
            .map { s -> s.moviesSections.flatMap { section -> section.movies.map { it.movieItem } } }
            .distinctUntilChanged()
        launchHandled {
            combine(library, candidates, PromptSessionDismissals.spots, PromptVisit.seed) { lib, movies, dismissed, seed ->
                PromptInputs(lib, movies, dismissed, seed)
            }
                .collect { (lib, movies, dismissed, seed) ->
                    if (seed != plannedSeed) {
                        // A new visit: forget the cards on screen and draw new ones.
                        if (plannedSeed != null) shownBefore = HomeSectionPlanner.titlesOf(plannedPrompts)
                        plannedPrompts = null
                        plannedSeed = seed
                    }
                    val plan = HomeSectionPlanner.planHomePrompts(
                        now = System.currentTimeMillis(),
                        progress = lib.progress,
                        favorites = lib.favorites,
                        watchlist = lib.watchlist,
                        dislikedKeys = lib.dislikedKeys,
                        promptState = lib.promptState,
                        candidates = movies,
                        rng = createRng(seed, "home", "prompts"),
                        previous = plannedPrompts,
                        shownBefore = shownBefore,
                    )
                    plannedPrompts = plan
                    updateState { it.copy(prompts = plan.withoutDismissed(dismissed)) }
                }
        }
    }

    private fun onPromptPrimary(prompt: HomePrompt) {
        val movie = prompt.movie
        when (prompt.type) {
            PromptType.DID_YOU_LIKE -> {
                if (movie == null) return
                if (favoritesManager?.isFavorite(movie.url) != true) {
                    onEvent(BaseEvent.AddToFavorites(movie))
                }
                promptStateManager?.snooze(prompt.type.key, movie.url)
            }

            PromptType.FINISH_STARTED -> {
                val item = prompt.resumeItem ?: return
                val parentUrl = item.parentUrl
                if (parentUrl != null && parentUrl != item.url) {
                    onEvent(BaseEvent.OpenMovieDetails(parentUrl, true, item.url, null))
                } else {
                    onEvent(BaseEvent.OpenMovieDetails(item.url, true, null, null))
                }
            }

            PromptType.WHAT_THINK -> {
                if (movie == null) return
                if (watchlistManager?.isInWatchlist(movie.url) != true) {
                    onEvent(BaseEvent.AddToWatchlist(movie))
                }
            }

            PromptType.SURPRISE -> surpriseMe()
        }
    }

    /**
     * The card's close button. A card about a title hides that title from every prompt card for a
     * while (it stays in the rows; this is not "Don't recommend"); Surprise me keeps its spot
     * empty for the visit.
     */
    private fun dismissPrompt(prompt: HomePrompt) {
        val movie = prompt.movie
        if (movie == null) {
            PromptSessionDismissals.dismiss(prompt)
        } else {
            promptStateManager?.snooze(HomeSectionPlanner.DISMISSED_KEY, movie.url.canonicalUrl())
        }
    }

    private fun onPromptSecondary(prompt: HomePrompt) {
        val movie = prompt.movie ?: return
        onEvent(BaseEvent.DontRecommend(movie))
        if (prompt.type != PromptType.WHAT_THINK) {
            promptStateManager?.snooze(prompt.type.key, movie.url)
        }
    }

    private fun openPrompt(prompt: HomePrompt) {
        val movie = prompt.movie ?: return
        onEvent(BaseEvent.OpenMovieDetails(movie.url, false, null, movie.detailsRequest))
    }

    /** Opens a random title that fits the user's taste. */
    private fun surpriseMe() {
        if (currentState.isSurpriseBusy) return
        updateState { it.copy(isSurpriseBusy = true) }
        launchHandled(
            onError = { t ->
                updateState { it.copy(isSurpriseBusy = false) }
                handleError(t)
            },
        ) {
            val pick = chooseSurpriseTitle(
                repository = repository,
                favorites = favoritesManager?.getFavorites().orEmpty(),
                watchlist = watchlistManager?.getWatchlist().orEmpty(),
                progress = progressManager?.progressItemsFlow?.value.orEmpty(),
                dislikedKeys = dislikedManager?.state?.value?.keys.orEmpty(),
                rng = createRng(Random.nextLong(), "surprise"),
                extra = currentState.moviesSections.flatMap { s -> s.movies.map { it.movieItem } },
            )
            updateState { it.copy(isSurpriseBusy = false) }
            if (pick == null) {
                AppToaster.show(R.string.home_prompt_surprise_failed)
            } else {
                onEvent(BaseEvent.OpenMovieDetails(pick.url, false, null, pick.detailsRequest))
            }
        }
    }

    @OptIn(FlowPreview::class)
    private fun observeFavoritesChanges() {
        launchHandled {
            favoritesManager?.favoritesFlow
                ?.drop(1)
                ?.map { it.map { movie -> movie.url } }
                ?.distinctUntilChanged()
                ?.debounce(500)
                ?.collect {
                    refreshForYouSection()
                }
        }
    }

    private fun refreshForYouSection() {
        if (currentState.moviesSections.isEmpty()) return
        launchHandled {
            val (personalized, hasMorePersonalized) = recommendationManager.getPersonalizedRecommendations()
            updateSharedState { state ->
                val currentSections = state.moviesSections
                val existingIndex =
                    currentSections.indexOfFirst { it.title == R.string.home_for_you }

                val updatedSections = when {
                    existingIndex >= 0 && personalized.isNotEmpty() -> {
                        currentSections.mapIndexed { index, section ->
                            if (index == existingIndex) {
                                section.copy(
                                    movies = personalized.map(MoviesGridItem::Single),
                                    page = 1,
                                    hasMore = hasMorePersonalized,
                                )
                            } else {
                                section
                            }
                        }
                    }

                    existingIndex >= 0 && personalized.isEmpty() -> {
                        currentSections.filterIndexed { index, _ -> index != existingIndex }
                    }

                    existingIndex < 0 && personalized.isNotEmpty() -> {
                        listOf(
                            MoviesSection(
                                title = R.string.home_for_you,
                                movies = personalized.map(MoviesGridItem::Single),
                                feed = TmdbFeed.PersonalizedForYou,
                                page = 1,
                                hasMore = hasMorePersonalized,
                            ),
                        ) + currentSections
                    }

                    else -> currentSections
                }

                state.copy(moviesSections = updatedSections)
            }
        }
    }

    private data class LibrarySnapshot(
        val watchlist: List<MovieItem>,
        val progressItems: List<ProgressItem>,
        val jumpBackInItems: List<ProgressItem>,
        val newEpisodes: List<MovieItem>,
    )

    override fun getAuthErrorEffect(): HomeEffect = HomeEffect.NavigateToAuth

    override fun describeOpenSource(url: String): Map<String, Any?>? {
        val state = currentState
        fun List<ProgressItem>.has() = any { it.url == url || it.parentUrl == url }
        val source = when {
            state.progressItems.has() -> "continue_watching"
            state.jumpBackInItems.has() -> "jump_back_in"
            state.newEpisodes.any { it.url == url } -> "new_episodes"
            state.watchlist.any { it.url == url } -> "watchlist"
            else -> return null
        }
        return mapOf("source" to source)
    }

    override fun getNavigateToDetailsEffect(
        url: String,
        autoplay: Boolean,
        episodeUrl: String?,
        request: DetailsRequest?,
    ): HomeEffect = HomeEffect.NavigateToDetails(
        request = request ?: DetailsRequest.Url(url),
        autoplay = autoplay,
        episodeUrl = episodeUrl,
    )

    override fun handleEvent(event: HomeEvent) {
        when (event) {
            is HomeEvent.LoadHomeData -> loadData()
            is HomeEvent.LoadMoreForSection -> loadMoreForSection(event.sectionTitle)
            is HomeEvent.ClearNewEpisode -> newEpisodesManager.removeNewEpisode(event.url)
            is HomeEvent.PromptPrimary -> onPromptPrimary(event.prompt)
            is HomeEvent.PromptSecondary -> onPromptSecondary(event.prompt)
            is HomeEvent.OpenPrompt -> openPrompt(event.prompt)
            is HomeEvent.DismissPrompt -> dismissPrompt(event.prompt)
        }
    }

    override fun handleBaseEvent(event: BaseEvent) {
        when (event) {
            is RemoveFromContinueWatching -> {
                val fallbackId = currentState.focusFallbackAfterRemovingProgress(event.url)
                    ?: currentState.focusFallbackAfterRemovingJumpBackIn(event.url)
                super.handleBaseEvent(event)
                fallbackId?.let { sendEffect(HomeEffect.OverrideFocus(it)) }
            }

            is BaseEvent.RemoveFromWatchlist -> {
                val fallbackId = currentState.focusFallbackAfterRemovingWatchlist(event.url)
                super.handleBaseEvent(event)
                fallbackId?.let { sendEffect(HomeEffect.OverrideFocus(it)) }
            }

            else -> super.handleBaseEvent(event)
        }
    }

    /**
     * Loads the fixed Home rows.
     *
     * 1. A persisted snapshot (if any) is shown at once, flagged as stale and filtered like fresh
     *    data (watched titles by [excludeSeen], disliked ones by the state write path).
     * 2. All feeds are requested in parallel, but consumed in slot order (hero, For You, Trending
     *    today, Recommended, Trending series). The `shown` de-duplication and the shared `rng`
     *    make every row depend on the rows before it, so a row is prepared only after all earlier
     *    slots have resolved. That keeps the final result identical to preparing everything at
     *    once, while the hero and each row become visible as soon as their predecessors are done.
     * 3. Without a snapshot every step is published immediately (skeleton hides on the hero or the
     *    first row). With a snapshot the fresh rows replace it in one update, so the screen does
     *    not shrink and grow while the user is looking at it.
     */
    private fun loadData() {
        if (currentState.moviesSections.isNotEmpty() &&
            !(currentState.isShowingStaleData && currentLoadJob?.isActive != true)
        ) {
            return
        }

        updateSharedState {
            it.copy(
                isLoading = !it.isShowingStaleData,
                isRefreshingStaleData = it.isShowingStaleData,
                errorMessage = null,
            )
        }

        currentLoadJob?.cancel()
        var thisJob: Job? = null
        thisJob = launchHandled(
            onError = { t ->
                if (thisJob?.isCancelled == true) return@launchHandled
                updateSharedState {
                    if (it.isShowingStaleData) {
                        it.copy(isLoading = false, isRefreshingStaleData = false)
                    } else {
                        it.copy(
                            isLoading = false,
                            errorMessage = t.message?.let(TextValue::DynamicString)
                                ?: TextValue.StringResource(R.string.error_unknown),
                        )
                    }
                }
                handleError(t)
            },
        ) {
            // The hero uses page 1 of trending; the rows below start at a random page (stable for the
            // app session) so the same top titles do not greet the user on every launch.
            val rng = createRng(SessionSeed.value, "home", "fixed-rows")
            val trendingPage = rng.randomPage(3)
            val popularPage = rng.randomPage(10)
            val trendingTvPage = rng.randomPage(5)

            val heroDeferred =
                async { repository.getFeedPage(HeroScreen.HOME.sources.single()) }
            val trendingTodayDeferred = async {
                repository.getFeedPageWithFallback(
                    TmdbFeed.TrendingAll(TrendingWindow.DAY),
                    trendingPage,
                )
            }
            val popularMoviesDeferred = async {
                repository.getFeedPageWithFallback(TmdbFeed.MoviesPopular, popularPage)
            }
            val trendingSeriesDeferred = async {
                repository.getFeedPageWithFallback(
                    TmdbFeed.TrendingTv(TrendingWindow.WEEK),
                    trendingTvPage,
                )
            }
            val personalizedDeferred =
                async { recommendationManager.getPersonalizedRecommendations() }

            val language = runCatching { repository.currentLanguageTag() }.getOrDefault("")
            val showingSnapshot = showSnapshot(language)

            // Without a snapshot, publish as results arrive. Rows are appended in slot order.
            val progressive = !showingSnapshot
            val published = mutableListOf<MoviesSection>()
            var publishedHero: List<MovieItem> = emptyList()
            fun publishPartial() {
                if (!progressive) return
                val hero = publishedHero
                val sections = published.toList()
                updateSharedState {
                    it.copy(
                        featuredItems = hero,
                        moviesSections = sections,
                        isLoading = hero.isEmpty() && sections.isEmpty(),
                    )
                }
            }

            val heroFeed = heroDeferred.await()
            // Same pick as loadHero(HOME): Home claims first, so the other screens skip these.
            val heroItems = planHeroes(mapOf(HeroScreen.HOME to listOf(heroFeed.movies))).getValue(HeroScreen.HOME)
            if (heroItems.isNotEmpty()) {
                publishedHero = heroItems
                publishPartial()
            }
            // The hero falls back to the popular feed, and every row's de-duplication depends on
            // the final hero, so wait for it only in that case.
            val popularEarly = if (heroItems.isEmpty()) popularMoviesDeferred.await() else null
            val freshHero = heroItems.ifEmpty { popularEarly?.featuredItems.orEmpty() }
            // The hero of the snapshot on screen stays for this launch, so it does not change under
            // the user when the fresh trending list arrives; the fresh one is saved for the next.
            val hero = if (showingSnapshot) currentState.featuredItems.ifEmpty { freshHero } else freshHero
            if (publishedHero != hero) {
                publishedHero = hero
                publishPartial()
            }

            val (personalized, hasMorePersonalized) = personalizedDeferred.await()
            val seen = currentSeenSet()
            val shown = (hero.map { it.url } + personalized.map { it.url })
                .map { it.canonicalUrl() }
                .toMutableSet()

            val slotSections = mutableListOf<Pair<HomeSlot, MoviesSection>>()
            fun addSection(slot: HomeSlot, section: MoviesSection) {
                slotSections += slot to section
                published += section
                publishPartial()
            }
            if (personalized.isNotEmpty()) {
                addSection(
                    HomeSlot.FOR_YOU,
                    MoviesSection(
                        title = R.string.home_for_you,
                        movies = personalized.map(MoviesGridItem::Single),
                        feed = TmdbFeed.PersonalizedForYou,
                        page = 1,
                        hasMore = hasMorePersonalized,
                    ),
                )
            }

            val trendingToday = trendingTodayDeferred.await()
            fun PageResult.prepared() = copy(movies = movies.prepareRowItems(seen, shown, rng))
            fun addRow(slot: HomeSlot, pageResult: PageResult) {
                if (pageResult.movies.isEmpty()) return
                addSection(
                    slot,
                    MoviesSection(
                        title = slot.titleRes,
                        movies = pageResult.movies.map(MoviesGridItem::Single),
                        feed = pageResult.feed,
                        page = pageResult.page,
                        hasMore = pageResult.hasMore,
                    ),
                )
            }
            addRow(HomeSlot.TRENDING_TODAY, trendingToday.prepared())
            val popularMovies = popularEarly ?: popularMoviesDeferred.await()
            addRow(HomeSlot.RECOMMENDED, popularMovies.prepared())
            val trendingSeries = trendingSeriesDeferred.await()
            addRow(HomeSlot.TRENDING_SERIES, trendingSeries.prepared())

            val allFeeds = listOf(heroFeed, trendingToday, popularMovies, trendingSeries)
            if (allFeeds.all { it.movies.isEmpty() } && allFeeds.any { it.errorMessage != null }) {
                val errorMsg = allFeeds.firstNotNullOfOrNull { it.errorMessage }
                updateSharedState {
                    if (it.isShowingStaleData) {
                        // Keep the cached rows rather than replacing them with an error screen.
                        it.copy(isLoading = false, isRefreshingStaleData = false)
                    } else {
                        it.copy(
                            featuredItems = emptyList(),
                            moviesSections = emptyList(),
                            isLoading = false,
                            errorMessage = errorMsg?.let(TextValue::DynamicString)
                                ?: TextValue.StringResource(R.string.error_unknown),
                        )
                    }
                }
                return@launchHandled
            }

            val sections = published.toList()
            updateSharedState {
                it.copy(
                    featuredItems = hero,
                    moviesSections = sections,
                    isLoading = false,
                    isShowingStaleData = false,
                    isRefreshingStaleData = false,
                )
            }
            if (!showingSnapshot) sendEffect(HomeEffect.ScrollToTop)

            infinite.start(
                hero + personalized + sections.flatMap { section -> section.movies.map { it.movieItem } },
            )
            enrichHero(repository, hero)

            snapshotStore.save(
                language = language,
                hero = freshHero,
                sections = slotSections.map { (slot, section) -> section.toSnapshotSection(slot) },
            )
        }
        currentLoadJob = thisJob
    }

    /** Publishes the persisted snapshot as stale content. Returns whether one was shown. */
    private suspend fun showSnapshot(language: String): Boolean {
        val snapshot = snapshotStore.load(language) ?: return false
        val seen = currentSeenSet()
        val sections = snapshot.sections
            .sortedBy { it.slot.ordinal }
            .map { it.copy(movies = it.movies.excludeSeen(seen)) }
            .filter { it.movies.isNotEmpty() }
            .map { it.toMoviesSection() }
        if (snapshot.hero.isEmpty() && sections.isEmpty()) return false
        updateSharedState {
            it.copy(
                featuredItems = snapshot.hero,
                moviesSections = sections,
                isLoading = false,
                isShowingStaleData = true,
                isRefreshingStaleData = true,
            )
        }
        return true
    }

    private fun loadMoreForSection(sectionTitle: Int) {
        if (currentState.isLoadingNextPage) return
        val section = currentState.moviesSections.find { it.title == sectionTitle } ?: return
        if (!section.hasMore) return

        updateSharedState { it.copy(isLoadingNextPage = true) }

        launchHandled(
            onError = { t ->
                updateSharedState { it.copy(isLoadingNextPage = false) }
                handleError(t)
            },
        ) {
            val nextPage = section.page + 1

            if (sectionTitle == R.string.home_for_you) {
                val (personalized, hasMorePersonalized) = recommendationManager.getPersonalizedRecommendations(
                    nextPage,
                )
                updateSharedState { state ->
                    state.copy(
                        moviesSections = state.moviesSections.map {
                            if (it.title == sectionTitle) {
                                it.copy(
                                    movies = (it.movies + personalized.map(MoviesGridItem::Single))
                                        .distinctBy { item -> item.movieItem.url },
                                    page = nextPage,
                                    hasMore = hasMorePersonalized,
                                )
                            } else {
                                it
                            }
                        },
                        isLoadingNextPage = false,
                    )
                }
            } else {
                val updatedSections = repository.loadMoreMoviesForSection(
                    moviesSections = currentState.moviesSections,
                    sectionTitle = sectionTitle,
                )
                updateSharedState { state ->
                    if (updatedSections != null) {
                        state.copy(moviesSections = updatedSections, isLoadingNextPage = false)
                    } else {
                        state.copy(isLoadingNextPage = false)
                    }
                }
            }
        }
    }
}
