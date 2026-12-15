package com.pointlessapps.filman.ui.tvshows

import com.pointlessapps.filman.core.ui.R
import com.pointlessapps.filman.data.api.TiwiRepository
import com.pointlessapps.filman.data.local.DislikedManager
import com.pointlessapps.filman.data.local.FavoritesManager
import com.pointlessapps.filman.data.local.ProgressManager
import com.pointlessapps.filman.data.home.PromptScope
import com.pointlessapps.filman.data.local.PromptStateManager
import com.pointlessapps.filman.data.local.NewEpisodesManager
import kotlinx.coroutines.flow.flowOf
import com.pointlessapps.filman.data.local.WatchlistManager
import com.pointlessapps.filman.data.local.canonicalUrl
import com.pointlessapps.filman.data.local.distinctBySeries
import com.pointlessapps.filman.data.local.extractFullyWatchedUrls
import com.pointlessapps.filman.data.model.DecadeOption
import com.pointlessapps.filman.data.model.DetailsRequest
import com.pointlessapps.filman.data.model.FilterOption
import com.pointlessapps.filman.data.model.MediaFilterState
import com.pointlessapps.filman.data.model.MediaType
import com.pointlessapps.filman.data.model.TmdbFeed
import com.pointlessapps.filman.ui.base.BaseEvent
import com.pointlessapps.filman.ui.base.BaseViewModel
import com.pointlessapps.filman.ui.base.FeedSectionSpec
import com.pointlessapps.filman.data.rows.RowScope
import com.pointlessapps.filman.data.rows.SessionSeed
import com.pointlessapps.filman.data.rows.createRng
import com.pointlessapps.filman.ui.base.CatalogRandomization
import com.pointlessapps.filman.ui.base.HeroScreen
import com.pointlessapps.filman.ui.base.loadFeedCatalog
import com.pointlessapps.filman.ui.base.loadMoreMoviesForSection
import com.pointlessapps.filman.ui.components.FilterMenuBuilder
import com.pointlessapps.filman.ui.components.OverlayMenuData
import com.pointlessapps.filman.ui.components.sections.MoviesGridItem
import com.pointlessapps.filman.ui.components.sections.MoviesSection
import com.pointlessapps.filman.ui.core.TextValue
import kotlinx.coroutines.Job
import kotlinx.coroutines.async

class TvShowsViewModel(
    private val repository: TiwiRepository,
    favoritesManager: FavoritesManager,
    watchlistManager: WatchlistManager,
    dislikedManager: DislikedManager,
    progressManager: ProgressManager,
    private val promptStateManager: PromptStateManager? = null,
    newEpisodesManager: NewEpisodesManager? = null,
) : BaseViewModel<TvShowsState, TvShowsEvent, TvShowsEffect>(
    initialState = TvShowsState(),
    favoritesManager = favoritesManager,
    watchlistManager = watchlistManager,
    dislikedManager = dislikedManager,
    progressManager = progressManager,
) {
    init {
        createPrompts(repository, promptStateManager, PromptScope.TV_SHOWS, newEpisodesManager?.newEpisodesFlow ?: flowOf(emptyList()))
    }

    private var currentLoadJob: Job? = null
    private val infinite = createInfiniteRows(repository, RowScope.TV)
    private var currentFilterJob: Job? = null
    private var isFilterMenuOpen: Boolean = false

    init {
        launchHandled {
            progressManager.progressItemsFlow.collect { items ->
                val fullyWatchedUrls = items.distinctBySeries().extractFullyWatchedUrls()
                if (fullyWatchedUrls.isEmpty()) return@collect
                updateSharedState { state ->
                    state.copy(
                        moviesSections = filterNewEpisodesSection(
                            state.moviesSections,
                            fullyWatchedUrls,
                        ),
                    )
                }
            }
        }
    }

    private fun currentFullyWatchedUrls(): Set<String> =
        progressManager?.progressItemsFlow?.value
            ?.distinctBySeries()
            ?.extractFullyWatchedUrls()
            .orEmpty()

    private fun filterNewEpisodesSection(
        sections: List<MoviesSection>,
        fullyWatchedUrls: Set<String>,
    ): List<MoviesSection> {
        if (fullyWatchedUrls.isEmpty()) return sections
        return sections.map { section ->
            if (section.title == R.string.tvshows_new_episodes) {
                section.copy(
                    movies = section.movies.filterNot {
                        it.movieItem.url.canonicalUrl() in fullyWatchedUrls
                    },
                )
            } else {
                section
            }
        }
    }

    override fun getAuthErrorEffect(): TvShowsEffect = TvShowsEffect.NavigateToAuth

    override fun getNavigateToDetailsEffect(
        url: String,
        autoplay: Boolean,
        episodeUrl: String?,
        request: DetailsRequest?,
    ): TvShowsEffect =
        TvShowsEffect.NavigateToDetails(request ?: DetailsRequest.Url(url, isTvShow = true))

    override fun handleBaseEvent(event: BaseEvent) {
        if (event is BaseEvent.CloseContextMenu) {
            isFilterMenuOpen = false
        }
        super.handleBaseEvent(event)
    }

    override fun handleEvent(event: TvShowsEvent) {
        when (event) {
            is TvShowsEvent.LoadHomeData -> loadData()
            is TvShowsEvent.LoadMoreForSection -> loadMoreForSection(event.sectionTitle)
            is TvShowsEvent.OpenFilterMenu -> openFilterMenu()
            is TvShowsEvent.UpdateFilter -> updateFilter(event.filterState)
            is TvShowsEvent.ToggleGenre -> updateFilter(currentState.filterState.toggleGenre(event.genreId))
            is TvShowsEvent.SelectSort -> updateFilter(currentState.filterState.copy(sortBy = event.sortOption))
            is TvShowsEvent.ClearDecade -> updateFilter(currentState.filterState.copy(decade = DecadeOption.ALL))
            is TvShowsEvent.ClearRating -> updateFilter(currentState.filterState.copy(minRating = null))
            is TvShowsEvent.ResetFilters -> resetFilters()
        }
    }

    private fun loadData() {
        if (currentState.moviesSections.isNotEmpty()) return

        updateSharedState { it.copy(isLoading = true, errorMessage = null) }

        currentLoadJob?.cancel()
        currentLoadJob = launchHandled(
            onError = { t ->
                updateSharedState {
                    it.copy(
                        isLoading = false,
                        errorMessage = t.message?.let(TextValue::DynamicString)
                            ?: TextValue.StringResource(R.string.error_unknown),
                    )
                }
                handleError(t)
            },
        ) {
            val catalogDeferred = async { repository.loadFeedCatalog(FEED_SPECS, randomization = catalogRandomization(), heroScreen = HeroScreen.TV_SHOWS) }
            val genresDeferred = async { repository.getTvCategories() }

            val catalog = catalogDeferred.await()
            val genres = genresDeferred.await()

            if (catalog.hasError) {
                updateState { state ->
                    state.copy(
                        availableGenres = genres,
                        shared = state.shared.copy(
                            isLoading = false,
                            isLoadingNextPage = false,
                            errorMessage = catalog.errorMessage?.let(TextValue::DynamicString)
                                ?: TextValue.StringResource(R.string.error_unknown),
                        ),
                    )
                }
                return@launchHandled
            }

            updateState { state ->
                state.copy(
                    availableGenres = genres,
                    shared = state.shared.copy(
                        featuredItems = catalog.featuredItems,
                        moviesSections = filterNewEpisodesSection(
                            catalog.sections,
                            currentFullyWatchedUrls(),
                        ),
                        isLoading = false,
                    ),
                )
            }
            sendEffect(TvShowsEffect.ScrollToTop)
            infinite.start(catalog.shownItems)
            enrichHero(repository, catalog.featuredItems)
        }
    }

    private fun catalogRandomization() = CatalogRandomization(
        rng = createRng(SessionSeed.value, RowScope.TV, "fixed-rows"),
        seen = currentSeenSet(),
    )

    private fun openFilterMenu() {
        isFilterMenuOpen = true
        val menuData =
            buildFilterOverlayMenu(currentState.filterState, currentState.availableGenres)
        updateSharedState { it.copy(overlayMenuData = menuData) }
    }

    private fun buildFilterOverlayMenu(
        filterState: MediaFilterState,
        availableGenres: List<FilterOption>,
    ): OverlayMenuData = FilterMenuBuilder.build(
        filterState = filterState,
        availableGenres = availableGenres,
        showMediaTypeFilter = false,
        onUpdateFilter = { onEvent(TvShowsEvent.UpdateFilter(it)) },
        onResetFilters = { onEvent(TvShowsEvent.ResetFilters) },
    )

    private fun updateFilter(newFilter: MediaFilterState) {
        val updatedMenu = if (isFilterMenuOpen && currentState.overlayMenuData != null) {
            buildFilterOverlayMenu(newFilter, currentState.availableGenres)
        } else {
            currentState.overlayMenuData
        }

        if (!newFilter.isActive) {
            currentFilterJob?.cancel()
            updateState {
                it.copy(
                    filterState = newFilter,
                    isFiltering = false,
                    filteredSection = null,
                    filterErrorMessage = null,
                    shared = it.shared.copy(
                        overlayMenuData = updatedMenu,
                        isLoadingNextPage = false,
                    ),
                )
            }
            return
        }

        loadFiltered(newFilter, updatedMenu)
    }

    private fun loadFiltered(
        newFilter: MediaFilterState,
        updatedMenu: OverlayMenuData?,
    ) {
        currentFilterJob?.cancel()
        updateState {
            it.copy(
                filterState = newFilter,
                isFiltering = true,
                filteredSection = null,
                filterErrorMessage = null,
                shared = it.shared.copy(
                    overlayMenuData = updatedMenu,
                    isLoadingNextPage = false,
                ),
            )
        }

        currentFilterJob = launchHandled(
            onError = { t ->
                updateState {
                    it.copy(
                        isFiltering = false,
                        filterErrorMessage = t.message?.let(TextValue::DynamicString)
                            ?: TextValue.StringResource(R.string.error_unknown),
                    )
                }
                handleError(t)
            },
        ) {
            val feed = TmdbFeed.DiscoverFiltered(MediaType.TV, newFilter)
            val result = repository.getFeedPage(feed, page = 1)
            val errorMsg = result.errorMessage
            if (result.movies.isEmpty() && errorMsg != null) {
                updateState {
                    it.copy(
                        isFiltering = false,
                        filterErrorMessage = TextValue.DynamicString(errorMsg),
                    )
                }
                return@launchHandled
            }

            val items = result.movies
                .filter { it.posterUrl.isNotBlank() }
                .distinctBy { it.url }
                .map { MoviesGridItem.Single(it.copy(isTvShow = true)) }

            updateState {
                it.copy(
                    isFiltering = false,
                    filteredSection = MoviesSection(
                        title = R.string.filter_results_title,
                        movies = items,
                        feed = feed,
                        page = result.page,
                        hasMore = result.hasMore,
                    ),
                )
            }
        }
    }

    private fun resetFilters() {
        isFilterMenuOpen = false
        currentFilterJob?.cancel()
        updateState {
            it.copy(
                filterState = MediaFilterState(),
                isFiltering = false,
                filteredSection = null,
                filterErrorMessage = null,
                shared = it.shared.copy(
                    overlayMenuData = null,
                    isLoadingNextPage = false,
                ),
            )
        }
    }

    private fun loadMoreForSection(sectionTitle: Int) {
        if (currentState.isLoadingNextPage) return

        if (currentState.filterState.isActive && sectionTitle == R.string.filter_results_title) {
            loadMoreFiltered(sectionTitle)
            return
        }

        updateSharedState { it.copy(isLoadingNextPage = true) }

        launchHandled(
            onError = { t ->
                updateSharedState { it.copy(isLoadingNextPage = false) }
                handleError(t)
            },
        ) {
            val updatedSections = repository.loadMoreMoviesForSection(
                moviesSections = currentState.moviesSections,
                sectionTitle = sectionTitle,
            )
            updateSharedState { state ->
                if (updatedSections != null) {
                    state.copy(
                        moviesSections = filterNewEpisodesSection(
                            updatedSections,
                            currentFullyWatchedUrls(),
                        ),
                        isLoadingNextPage = false,
                    )
                } else {
                    state.copy(isLoadingNextPage = false)
                }
            }
        }
    }

    private fun loadMoreFiltered(sectionTitle: Int) {
        val section = currentState.filteredSection ?: return
        if (!section.hasMore) return

        updateSharedState { it.copy(isLoadingNextPage = true) }

        launchHandled(
            onError = { t ->
                updateSharedState { it.copy(isLoadingNextPage = false) }
                handleError(t)
            },
        ) {
            val updatedSection = repository.loadMoreMoviesForSection(
                moviesSections = listOf(section),
                sectionTitle = sectionTitle,
                transform = { newMovies, oldItems ->
                    val filteredNew = newMovies
                        .filter { it.posterUrl.isNotBlank() }
                        .map { MoviesGridItem.Single(it.copy(isTvShow = true)) }
                    (oldItems + filteredNew).distinctBy { it.movieItem.url }
                },
            )?.firstOrNull()

            updateState { state ->
                state.copy(
                    filteredSection = updatedSection ?: state.filteredSection,
                    shared = state.shared.copy(isLoadingNextPage = false),
                )
            }
        }
    }

    private companion object {
        val FEED_SPECS = listOf(
            FeedSectionSpec(
                R.string.tvshows_new_episodes,
                TmdbFeed.TvOnTheAir,
                includeInFeatured = true,
            ),
            FeedSectionSpec(
                R.string.common_most_viewed,
                TmdbFeed.TvPopular,
                includeInFeatured = true,
                randomPageMax = 10,
            ),
            FeedSectionSpec(
                R.string.common_highest_rating,
                TmdbFeed.TvTopRated,
                includeInFeatured = true,
                randomPageMax = 15,
            ),
            FeedSectionSpec(R.string.common_recently_added, TmdbFeed.TvNewReleases),
        )
    }
}
