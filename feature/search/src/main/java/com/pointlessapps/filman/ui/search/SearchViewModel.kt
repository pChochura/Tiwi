package com.pointlessapps.filman.ui.search

import com.pointlessapps.filman.data.telemetry.Analytics
import com.pointlessapps.filman.data.telemetry.AnalyticsEvent
import com.pointlessapps.filman.core.ui.R
import com.pointlessapps.filman.data.api.TiwiRepository
import com.pointlessapps.filman.data.follow.FollowedPeopleManager
import com.pointlessapps.filman.data.local.FavoritesManager
import com.pointlessapps.filman.data.local.ProgressManager
import com.pointlessapps.filman.data.local.SearchHistoryManager
import com.pointlessapps.filman.data.local.WatchlistManager
import com.pointlessapps.filman.data.model.DecadeOption
import com.pointlessapps.filman.data.model.DetailsRequest
import com.pointlessapps.filman.data.model.FilterOption
import com.pointlessapps.filman.data.model.MediaFilterState
import com.pointlessapps.filman.data.model.MediaType
import com.pointlessapps.filman.data.model.TmdbFeed
import com.pointlessapps.filman.ui.base.BaseEvent
import com.pointlessapps.filman.ui.base.BaseViewModel
import com.pointlessapps.filman.ui.base.loadMoreMoviesForSection
import com.pointlessapps.filman.ui.core.TextValue
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.onCompletion
import kotlin.time.Duration.Companion.seconds

class SearchViewModel(
    private val repository: TiwiRepository,
    favoritesManager: FavoritesManager,
    watchlistManager: WatchlistManager,
    progressManager: ProgressManager,
    private val searchHistoryManager: SearchHistoryManager,
    followedPeopleManager: FollowedPeopleManager? = null,
) : BaseViewModel<SearchState, SearchEvent, SearchEffect>(
    initialState = SearchState(),
    favoritesManager = favoritesManager,
    watchlistManager = watchlistManager,
    progressManager = progressManager,
    followedPeopleManager = followedPeopleManager,
) {
    private var currentLoadJob: Job? = null
    private var historySaveJob: Job? = null

    private val filterDelegate = SearchFilterDelegate(
        repository = repository,
        stateProvider = { currentState },
        updateState = ::updateState,
        sendEffect = ::sendEffect,
        onEvent = ::onEvent,
        launchLoadWork = { onError, block ->
            currentLoadJob?.cancel()
            currentLoadJob = launchHandled(
                onError = { t ->
                    onError(t)
                    handleError(t)
                },
                block = block,
            )
        },
        cancelLoadWork = { currentLoadJob?.cancel() },
        reloadQuery = { query -> loadSearchData(query, force = true) },
    )

    init {
        launchHandled {
            searchHistoryManager.historyFlow.collect { history ->
                updateState { it.copy(searchHistory = history) }
            }
        }
    }

    override fun getAuthErrorEffect(): SearchEffect = SearchEffect.NavigateToAuth

    override fun getNavigateToDetailsEffect(
        url: String,
        autoplay: Boolean,
        episodeUrl: String?,
        request: DetailsRequest?,
    ): SearchEffect = SearchEffect.NavigateToDetails(
        request ?: DetailsRequest.Url(url, isTvShow = url.startsWith("show_")),
    )

    override fun handleBaseEvent(event: BaseEvent) {
        if (event is BaseEvent.CloseContextMenu) {
            filterDelegate.isFilterMenuOpen = false
        }
        super.handleBaseEvent(event)
    }

    override fun handleEvent(event: SearchEvent) {
        when (event) {
            is SearchEvent.RetrySearch -> retrySearch()
            is SearchEvent.LoadHomeData -> loadData()
            is SearchEvent.LoadSearchData -> loadSearchData(event.query, force = event.force)
            is SearchEvent.LoadSearchDataByCategory -> loadSearchDataByCategory(
                event.category,
                force = event.force,
            )
            is SearchEvent.LoadTheme -> loadTheme(
                keywordId = event.keywordId,
                label = event.label,
                excludeUrl = event.excludeUrl,
                isTvShow = event.isTvShow,
            )

            is SearchEvent.ClearSearch -> clearSearch()
            is SearchEvent.ClearQuery -> clearQuery()
            is SearchEvent.OpenFilterMenu -> filterDelegate.openFilterMenu()
            is SearchEvent.UpdateFilter -> filterDelegate.updateFilter(event.filterState)
            is SearchEvent.ToggleGenre ->
                filterDelegate.updateFilter(currentState.filterState.toggleGenre(event.genreId))

            is SearchEvent.SelectSort ->
                filterDelegate.updateFilter(currentState.filterState.copy(sortBy = event.sortOption))

            is SearchEvent.SelectMediaType ->
                filterDelegate.updateFilter(currentState.filterState.copy(mediaTypeFilter = event.mediaTypeFilter))

            is SearchEvent.ClearDecade ->
                filterDelegate.updateFilter(currentState.filterState.copy(decade = DecadeOption.ALL))

            is SearchEvent.ClearRating ->
                filterDelegate.updateFilter(currentState.filterState.copy(minRating = null))

            is SearchEvent.ResetFilters -> filterDelegate.resetFilters()
            is SearchEvent.LoadMoreForSection -> loadMoreForSection(event.sectionTitle)
            is SearchEvent.OpenSearchHistoryContextMenu -> {
                filterDelegate.isFilterMenuOpen = false
                val menuData = buildSearchHistoryContextMenu(event.query) {
                    onEvent(SearchEvent.RemoveSearchHistory(event.query))
                }
                updateSharedState { it.copy(overlayMenuData = menuData) }
            }

            is SearchEvent.RemoveSearchHistory -> {
                val nextFocus =
                    currentState.searchHistory.nextFocusedQueryAfterRemoving(event.query)
                searchHistoryManager.removeSearchQuery(event.query)
                onEvent(BaseEvent.CloseContextMenu)
                sendEffect(SearchEffect.FocusHistoryItem(nextFocus))
            }

            is SearchEvent.ClearAllSearchHistory -> {
                searchHistoryManager.clearAll()
                onEvent(BaseEvent.CloseContextMenu)
                sendEffect(SearchEffect.FocusHistoryItem(null))
            }

            is SearchEvent.RequestAuth -> sendEffect(SearchEffect.NavigateToAuth)
        }
    }

    private fun retrySearch() {
        when {
            currentState.query.isNotBlank() -> loadSearchData(currentState.query, force = true)
            currentState.filterState.isActive -> filterDelegate.loadDiscoverByFilter(currentState.filterState)
            else -> loadData()
        }
    }

    private fun loadData() {
        if (currentState.moviesSections.isNotEmpty() || currentState.filterState.isActive) return

        updateState {
            it.copy(
                selectedCategory = null,
                filterState = MediaFilterState(),
                shared = it.shared.copy(
                    moviesSections = emptyList(),
                    errorMessage = null,
                    isLoading = false,
                ),
            )
        }
        refreshCategories()
    }

    private fun refreshCategories() {
        launchHandled {
            val categories = repository.getCategories()
            updateState { it.copy(categories = categories) }
        }
    }

    private fun loadSearchData(query: String, force: Boolean = false) {
        if (!force && query == currentState.query && currentState.shared.moviesSections.isNotEmpty()) {
            return
        }

        if (query.isEmpty()) {
            if (currentState.filterState.isActive) {
                clearQuery()
                return
            }
            filterDelegate.clearRawCache()
            updateState {
                it.copy(
                    query = query,
                    selectedCategory = null,
                    shared = it.shared.copy(
                        moviesSections = emptyList(),
                        errorMessage = null,
                        showAuthError = false,
                        isLoading = false,
                    ),
                )
            }
            refreshCategories()
            return
        }

        historySaveJob?.cancel()
        historySaveJob = launchHandled {
            delay(10.seconds)
            searchHistoryManager.addSearchQuery(query)
        }

        filterDelegate.clearRawCache()
        updateState {
            it.copy(
                query = query,
                isSearching = true,
                shared = it.shared.copy(
                    moviesSections = emptyList(),
                    errorMessage = null,
                    showAuthError = false,
                    isLoadingNextPage = true,
                ),
            )
        }

        currentLoadJob?.cancel()
        currentLoadJob = launchHandled(
            onError = { t ->
                updateState { it.copy(isSearching = false) }
                updateSharedState { it.copy(isLoadingNextPage = false) }
                handleError(t)
            },
        ) {
            var movies = 0
            var tvShows = 0
            var people = 0
            var described = 0
            repository.searchMovies(query)
                .onCompletion { error ->
                    updateState { it.copy(isSearching = false) }
                    updateSharedState { it.copy(isLoadingNextPage = false) }
                    if (error != null) throw error
                    // Length only: the query text itself never leaves the device.
                    Analytics.instance.track(
                        AnalyticsEvent.SEARCH_PERFORMED,
                        mapOf(
                            "query_length" to query.length,
                            "movies" to movies,
                            "tv_shows" to tvShows,
                            "people" to people,
                            "described" to described,
                            "empty" to (movies + tvShows + people + described == 0),
                        ),
                    )
                }.collect { results ->
                    movies = results.movies.size
                    tvShows = results.tvShows.size
                    people = results.people.size
                    described = results.described.sumOf { it.movies.size }
                    if (results.errorMessage != null) {
                        updateSharedState {
                            it.copy(errorMessage = results.errorMessage?.let(TextValue::DynamicString))
                        }
                    } else {
                        filterDelegate.rawResults = results.takeUnless {
                            it.movies.isEmpty() && it.tvShows.isEmpty() && it.described.isEmpty()
                        }
                        val sections = buildFilteredSearchSections(results, currentState.filterState)
                        updateState { it.copy(people = results.people, peopleFirst = results.peopleFirst) }
                        updateSharedState {
                            it.copy(
                                errorMessage = null,
                                moviesSections = sections,
                            )
                        }
                    }
                }
        }
    }

    private fun loadSearchDataByCategory(category: FilterOption, force: Boolean = false) {
        val genreId = category.id.toIntOrNull()
        if (genreId == null) {
            updateSharedState {
                it.copy(
                    isLoading = false,
                    isLoadingNextPage = false,
                    errorMessage = TextValue.StringResource(R.string.error_unknown),
                )
            }
            return
        }

        val nextFilter = MediaFilterState(selectedGenreIds = listOf(genreId))
        if (!force &&
            nextFilter == currentState.filterState &&
            currentState.query.isBlank() &&
            currentState.shared.moviesSections.isNotEmpty()
        ) {
            return
        }

        filterDelegate.clearRawCache()
        filterDelegate.loadDiscoverByFilter(nextFilter, explicitCategory = category)
    }

    private fun loadTheme(keywordId: Int, label: String, excludeUrl: String?, isTvShow: Boolean) {
        currentLoadJob?.cancel()
        updateState {
            it.copy(
                query = "",
                selectedCategory = null,
                filterState = MediaFilterState(),
                isSearching = true,
                shared = it.shared.copy(
                    moviesSections = emptyList(),
                    isLoading = false,
                    isLoadingNextPage = true,
                    errorMessage = null,
                ),
            )
        }

        currentLoadJob = launchHandled(
            onError = { t ->
                updateState { it.copy(isSearching = false) }
                updateSharedState {
                    it.copy(
                        isLoading = false,
                        isLoadingNextPage = false,
                        errorMessage = t.message?.let(TextValue::DynamicString)
                            ?: TextValue.StringResource(R.string.error_unknown),
                    )
                }
            },
        ) {
            val feed =
                if (isTvShow) {
                    TmdbFeed.DiscoverByKeyword(MediaType.TV, keywordId)
                } else {
                    TmdbFeed.DiscoverByKeyword(MediaType.MOVIE, keywordId)
                }
            val result = repository.getFeedPage(feed)
            val items =
                result.movies
                    .filter { it.url != excludeUrl }
                    .map { if (isTvShow) it.copy(isTvShow = true) else it }
            val sections =
                if (items.isEmpty()) {
                    emptyList()
                } else {
                    listOf(
                        com.pointlessapps.filman.ui.components.sections.MoviesSection(
                            title =
                                if (isTvShow) R.string.common_results_tv_shows
                                else R.string.search_results_movies,
                            movies = items.toSearchGridItems(),
                            feed = feed,
                            page = result.page,
                            hasMore = result.hasMore,
                        ),
                    )
                }

            updateState {
                it.copy(
                    isSearching = false,
                    shared = it.shared.copy(
                        moviesSections = sections,
                        isLoadingNextPage = false,
                    ),
                )
            }
            if (sections.isNotEmpty()) sendEffect(SearchEffect.FocusSearchResults)
        }
    }

    private fun clearQuery() {
        historySaveJob?.cancel()
        filterDelegate.clearRawCache()
        if (currentState.filterState.isActive) {
            filterDelegate.loadDiscoverByFilter(currentState.filterState)
        } else {
            clearSearch()
        }
    }

    private fun loadMoreForSection(sectionTitle: Int) {
        if (currentState.isLoadingNextPage) return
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
                transform = { newMovies, oldItems ->
                    val mappedNewMovies = if (sectionTitle == R.string.common_results_tv_shows) {
                        newMovies.map { it.copy(isTvShow = true) }
                    } else {
                        newMovies
                    }
                    val oldMovies = oldItems.map { it.movieItem }
                    (oldMovies + mappedNewMovies).toSearchGridItems()
                },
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

    private fun clearSearch() {
        currentLoadJob?.cancel()
        historySaveJob?.cancel()
        filterDelegate.isFilterMenuOpen = false
        filterDelegate.clearRawCache()
        updateState {
            it.copy(
                query = "",
                selectedCategory = null,
                filterState = MediaFilterState(),
                isSearching = false,
                shared = it.shared.copy(
                    moviesSections = emptyList(),
                    isLoadingNextPage = false,
                    errorMessage = null,
                    overlayMenuData = null,
                ),
            )
        }
        sendEffect(SearchEffect.FocusHistoryItem(null))
    }
}
