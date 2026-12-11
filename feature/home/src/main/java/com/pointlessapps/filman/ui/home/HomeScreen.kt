package com.pointlessapps.filman.ui.home

import androidx.activity.compose.ReportDrawnWhen
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.plus
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import com.pointlessapps.filman.Route
import com.pointlessapps.filman.core.ui.R
import com.pointlessapps.filman.data.model.DetailsRequest
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.model.ProgressItem
import com.pointlessapps.filman.ui.base.BaseEvent
import com.pointlessapps.filman.ui.base.ContextMenuOption
import com.pointlessapps.filman.ui.base.TiwiEvent
import com.pointlessapps.filman.ui.components.CatalogSkeleton
import com.pointlessapps.filman.ui.components.TiwiOverlayMenu
import com.pointlessapps.filman.ui.components.sections.MoviesSection
import com.pointlessapps.filman.ui.components.sections.continueWatchingSection
import com.pointlessapps.filman.ui.components.sections.errorSection
import com.pointlessapps.filman.ui.components.sections.featuredSection
import com.pointlessapps.filman.ui.components.sections.generatedRowsSection
import com.pointlessapps.filman.ui.components.sections.moviesGridSection
import com.pointlessapps.filman.ui.components.sections.moviesRowSection
import com.pointlessapps.filman.ui.components.sections.staleBannerSection
import com.pointlessapps.filman.ui.core.CollectEffect
import com.pointlessapps.filman.ui.core.Event
import com.pointlessapps.filman.ui.core.Event.ScrollToTopEvent
import com.pointlessapps.filman.ui.core.FocusRestorationState
import com.pointlessapps.filman.ui.core.LocalEventDispatcher
import com.pointlessapps.filman.ui.core.LocalFocusRestorationState
import com.pointlessapps.filman.ui.core.TextValue
import com.pointlessapps.filman.ui.core.SectionFocusRestorationId.CONTINUE_WATCHING
import com.pointlessapps.filman.ui.core.SectionFocusRestorationId.Companion.moviesRowPrefix
import com.pointlessapps.filman.ui.core.SectionFocusRestorationId.FEATURED
import com.pointlessapps.filman.ui.core.SectionFocusRestorationId.JUMP_BACK_IN
import com.pointlessapps.filman.ui.core.SectionFocusRestorationId.RECOMMENDED
import com.pointlessapps.filman.ui.theme.spacing
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import kotlin.time.Duration.Companion.milliseconds

@Composable
fun HomeScreen(
    onNavigateTo: (Route) -> Unit,
    contentFocusRequester: FocusRequester,
    paddingValues: PaddingValues,
    viewModel: HomeViewModel = koinViewModel(),
) {
    var initiallyLoaded by rememberSaveable { mutableStateOf(false) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    // Marks the app as fully drawn once real content replaces the skeleton (TTFD in startup metrics).
    ReportDrawnWhen { !state.isLoading }
    val searchResultsFocusRequester = remember { FocusRequester() }
    val returnFocusRequester = remember { FocusRequester() }
    val featuredFirstItemFocusRequester = remember { FocusRequester() }
    val continueWatchingFirstItemFocusRequester = remember { FocusRequester() }
    val jumpBackInFirstItemFocusRequester = remember { FocusRequester() }
    val watchlistFirstItemFocusRequester = remember { FocusRequester() }

    var lastFocusedItemIds by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val coroutineScope = rememberCoroutineScope()
    val listState = rememberLazyGridState()
    var focusOnContentWhenLoaded by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (!initiallyLoaded) {
            initiallyLoaded = true
            viewModel.onEvent(HomeEvent.LoadHomeData)
        }
    }

    val eventDispatcher = LocalEventDispatcher.current
    LaunchedEffect(eventDispatcher) {
        eventDispatcher.events.collect { event ->
            if (event is ScrollToTopEvent) {
                if (listState.firstVisibleItemIndex > 0) {
                    listState.scrollToItem(1)
                }
                listState.animateScrollToItem(0)
            } else if (event is Event.FocusOnContent) {
                focusOnContentWhenLoaded = true
            } else if (event is Event.ReloadData) {
                viewModel.onEvent(HomeEvent.LoadHomeData)
            }
        }
    }

    LifecycleResumeEffect(state.isLoading) {
        if (!state.isLoading) {
            coroutineScope.launch {
                delay(100.milliseconds)
                if (lastFocusedItemIds.isNotEmpty()) {
                    runCatching { returnFocusRequester.requestFocus() }
                    lastFocusedItemIds = lastFocusedItemIds.dropLast(1)
                } else if (focusOnContentWhenLoaded) {
                    delay(100.milliseconds)
                    runCatching { contentFocusRequester.requestFocus() }
                }
            }
        }

        onPauseOrDispose { }
    }

    var wasMenuOpen by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(state.overlayMenuData) {
        if (state.overlayMenuData != null) {
            wasMenuOpen = true
        } else if (wasMenuOpen) {
            wasMenuOpen = false
            delay(100.milliseconds)
            if (lastFocusedItemIds.isNotEmpty()) {
                returnFocusRequester.requestFocus()
                lastFocusedItemIds = lastFocusedItemIds.dropLast(1)
            }
        }
    }

    CollectEffect(viewModel.effect) { effect ->
        when (effect) {
            is HomeEffect.ScrollToTop -> {
                listState.scrollToItem(0)
            }

            is HomeEffect.NavigateToAuth -> {
                onNavigateTo(Route.Login())
            }

            is HomeEffect.NavigateToDetails -> {
                onNavigateTo(Route.Details(effect.request, effect.autoplay, effect.episodeUrl))
            }

            is HomeEffect.OverrideFocus -> {
                lastFocusedItemIds =
                    if (lastFocusedItemIds.isNotEmpty()) {
                        lastFocusedItemIds.dropLast(1) + effect.itemId
                    } else {
                        listOf(effect.itemId)
                    }
            }

            is HomeEffect.FocusFirstGridItem -> {
                delay(100.milliseconds)
                lastFocusedItemIds = emptyList()
                searchResultsFocusRequester.requestFocus()
            }
        }
    }

    // Progress changes often; exposing it as a State keeps it out of HomeScreenContent's
    // parameters so a progress tick does not recompose the whole grid.
    val progressMapState = remember { derivedStateOf { state.shared.progressMap } }
    val onEvent: (TiwiEvent) -> Unit = remember(viewModel) { viewModel::onEvent }

    Crossfade(
        targetState = state.isLoading,
    ) { isLoading ->
        if (isLoading) {
            CatalogSkeleton()
        } else {
            HomeScreenContent(
                errorMessage = state.errorMessage,
                isShowingStaleData = state.isShowingStaleData,
                featuredItems = state.featuredItems,
                progressItems = state.progressItems,
                newEpisodes = state.newEpisodes,
                watchlist = state.watchlist,
                jumpBackInItems = state.jumpBackInItems,
                moviesSections = state.moviesSections,
                generatedRows = state.generatedRows,
                isGeneratingRow = state.isGeneratingRow,
                generatorDone = state.generatorDone,
                progressMapState = progressMapState,
                listState = listState,
                onEvent = onEvent,
                contentFocusRequester = contentFocusRequester,
                paddingValues = paddingValues,
                onItemClicked = { sectionPrefix, url, autoplay, episodeUrl, request ->
                    lastFocusedItemIds = lastFocusedItemIds + "$sectionPrefix${episodeUrl ?: url}"
                    viewModel.onEvent(
                        BaseEvent.OpenMovieDetails(
                            url,
                            autoplay,
                            episodeUrl,
                            request,
                        ),
                    )
                },
                onSetLastFocusedItemId = { id ->
                    lastFocusedItemIds = lastFocusedItemIds + id
                },
                focusRestorationState =
                    FocusRestorationState(
                        focusRequester = returnFocusRequester,
                        lastFocusedItemKeys = lastFocusedItemIds,
                    ),
                firstItemFocusRequester = searchResultsFocusRequester,
                featuredFirstItemFocusRequester = featuredFirstItemFocusRequester,
                continueWatchingFirstItemFocusRequester = continueWatchingFirstItemFocusRequester,
                jumpBackInFirstItemFocusRequester = jumpBackInFirstItemFocusRequester,
                watchlistFirstItemFocusRequester = watchlistFirstItemFocusRequester,
            )
        }
    }

    state.overlayMenuData?.let { data ->
        TiwiOverlayMenu(
            title = data.title,
            items = data.items,
            quickActions = data.quickActions,
            onDismissRequest = { viewModel.onEvent(BaseEvent.CloseContextMenu) },
        )
    }
}

@Composable
private fun HomeScreenContent(
    errorMessage: TextValue?,
    isShowingStaleData: Boolean,
    featuredItems: List<MovieItem>,
    progressItems: List<ProgressItem>,
    newEpisodes: List<MovieItem>,
    watchlist: List<MovieItem>,
    jumpBackInItems: List<ProgressItem>,
    moviesSections: List<MoviesSection>,
    generatedRows: List<MoviesSection>,
    isGeneratingRow: Boolean,
    generatorDone: Boolean,
    progressMapState: State<Map<String, Float>>,
    listState: LazyGridState,
    onEvent: (TiwiEvent) -> Unit,
    contentFocusRequester: FocusRequester,
    paddingValues: PaddingValues,
    onItemClicked: (sectionPrefix: String, url: String, autoplay: Boolean, episodeUrl: String?, request: DetailsRequest?) -> Unit,
    onSetLastFocusedItemId: (String) -> Unit,
    focusRestorationState: FocusRestorationState,
    firstItemFocusRequester: FocusRequester,
    featuredFirstItemFocusRequester: FocusRequester,
    continueWatchingFirstItemFocusRequester: FocusRequester,
    jumpBackInFirstItemFocusRequester: FocusRequester,
    watchlistFirstItemFocusRequester: FocusRequester,
) {
    val resources = LocalResources.current
    val newEpisodesTitle = stringResource(R.string.common_new_episodes)
    val watchlistTitle = stringResource(R.string.common_watchlist)
    val jumpBackInTitle = stringResource(R.string.common_jump_back_in)
    val newEpisodesPrefix = remember(newEpisodesTitle) { moviesRowPrefix(newEpisodesTitle) }
    val watchlistPrefix = remember(watchlistTitle) { moviesRowPrefix(watchlistTitle) }
    val sectionTitles =
        remember(moviesSections, resources) { moviesSections.map { resources.getString(it.title) } }

    val leftItemFocusRequesters =
        remember(moviesSections) {
            moviesSections.associate { it.title to FocusRequester() }
        }
    val generatedFocusRequesters = remember { mutableMapOf<String, FocusRequester>() }

    CompositionLocalProvider(LocalFocusRestorationState provides focusRestorationState) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(5),
            state = listState,
            contentPadding =
                PaddingValues(horizontal = MaterialTheme.spacing.extraLarge)
                    .plus(PaddingValues(bottom = MaterialTheme.spacing.extraLarge)),
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.large),
            modifier =
                Modifier
                    .fillMaxSize()
                    .focusRequester(contentFocusRequester),
        ) {
            errorSection(
                errorMessage = errorMessage,
                paddingValues = paddingValues,
                onRefresh = { onEvent(HomeEvent.LoadHomeData) },
            )

            if (errorMessage != null) return@LazyVerticalGrid

            featuredSection(
                items = featuredItems,
                paddingValues = paddingValues,
                onItemClicked = {
                    onItemClicked(
                        FEATURED.prefix,
                        it.url,
                        false,
                        null,
                        it.detailsRequest,
                    )
                },
                onItemLongClicked = { item ->
                    onSetLastFocusedItemId("${FEATURED.prefix}${item.url}")
                    onEvent(BaseEvent.OpenContextMenu(movie = item))
                },
                firstItemFocusRequester = featuredFirstItemFocusRequester,
                progressProvider = { progressMapState.value },
            )

            if (featuredItems.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Spacer(
                        Modifier.padding(top = paddingValues.calculateTopPadding()),
                    )
                }
            }

            staleBannerSection(isShowingStaleData = isShowingStaleData)

            continueWatchingSection(
                items = progressItems,
                onItemClicked = { item ->
                    val parentUrl = item.parentUrl
                    if (parentUrl != null && parentUrl != item.url) {
                        val episodeUrl = if (item is ProgressItem.NextEpisode) null else item.url
                        onItemClicked(CONTINUE_WATCHING.prefix, parentUrl, true, episodeUrl, null)
                    } else {
                        onItemClicked(CONTINUE_WATCHING.prefix, item.url, true, null, null)
                    }
                },
                onItemLongClicked = { item ->
                    onSetLastFocusedItemId("${CONTINUE_WATCHING.prefix}${item.url}")
                    val watchOption =
                        if (item is ProgressItem.Watched) {
                            ContextMenuOption.MARK_AS_NOT_WATCHED
                        } else {
                            ContextMenuOption.MARK_AS_WATCHED
                        }
                    onEvent(
                        BaseEvent.OpenContextMenu(
                            movie =
                                MovieItem(
                                    url = item.url,
                                    titlePl = item.displayTitle,
                                    posterUrl = item.posterUrl,
                                    seriesUrl = item.parentUrl,
                                    seasonNumber = item.season,
                                    episodeNumber = item.episode,
                                    nextEpisodeUrl = if (item.hasNextEpisode) "dummy_next_url" else null,
                                ),
                            options =
                                setOfNotNull(
                                    ContextMenuOption.OPEN_DETAILS,
                                    ContextMenuOption.REMOVE_FROM_CONTINUE_WATCHING,
                                    watchOption,
                                    ContextMenuOption.FAVORITES.takeIf {
                                        item.parentUrl == item.url
                                    },
                                    ContextMenuOption.WATCHLIST.takeIf {
                                        item.parentUrl == item.url
                                    },
                                ),
                        ),
                    )
                },
                firstItemFocusRequester = continueWatchingFirstItemFocusRequester,
            )

            moviesRowSection(
                title = newEpisodesTitle,
                items = newEpisodes,
                onItemClicked = {
                    onEvent(HomeEvent.ClearNewEpisode(it.url))
                    onItemClicked(
                        newEpisodesPrefix,
                        it.url,
                        true,
                        it.url,
                        it.detailsRequest,
                    )
                },
                onItemLongClicked = { item ->
                    onSetLastFocusedItemId(
                        "${newEpisodesPrefix}${item.url}",
                    )
                    onEvent(BaseEvent.OpenContextMenu(movie = item))
                },
                firstItemFocusRequester = null,
                progressProvider = { progressMapState.value },
            )

            moviesRowSection(
                title = watchlistTitle,
                items = watchlist,
                onItemClicked = {
                    onItemClicked(
                        watchlistPrefix,
                        it.url,
                        false,
                        null,
                        it.detailsRequest,
                    )
                },
                onItemLongClicked = { item ->
                    onSetLastFocusedItemId(
                        "${watchlistPrefix}${item.url}",
                    )
                    onEvent(BaseEvent.OpenContextMenu(movie = item))
                },
                firstItemFocusRequester = watchlistFirstItemFocusRequester,
                progressProvider = { progressMapState.value },
            )

            continueWatchingSection(
                items = jumpBackInItems,
                title = jumpBackInTitle,
                sectionPrefix = JUMP_BACK_IN.prefix,
                keyPrefix = "jump_back_in",
                onItemClicked = { item ->
                    val parentUrl = item.parentUrl
                    if (parentUrl != null && parentUrl != item.url) {
                        val episodeUrl = if (item is ProgressItem.NextEpisode) null else item.url
                        onItemClicked(JUMP_BACK_IN.prefix, parentUrl, true, episodeUrl, null)
                    } else {
                        onItemClicked(JUMP_BACK_IN.prefix, item.url, true, null, null)
                    }
                },
                onItemLongClicked = { item ->
                    onSetLastFocusedItemId("${JUMP_BACK_IN.prefix}${item.url}")
                    val watchOption =
                        if (item is ProgressItem.Watched) {
                            ContextMenuOption.MARK_AS_NOT_WATCHED
                        } else {
                            ContextMenuOption.MARK_AS_WATCHED
                        }
                    onEvent(
                        BaseEvent.OpenContextMenu(
                            movie =
                                MovieItem(
                                    url = item.url,
                                    titlePl = item.displayTitle,
                                    posterUrl = item.posterUrl,
                                    seriesUrl = item.parentUrl,
                                    seasonNumber = item.season,
                                    episodeNumber = item.episode,
                                    nextEpisodeUrl = if (item.hasNextEpisode) "dummy_next_url" else null,
                                ),
                            options =
                                setOfNotNull(
                                    ContextMenuOption.OPEN_DETAILS,
                                    ContextMenuOption.REMOVE_FROM_CONTINUE_WATCHING,
                                    watchOption,
                                    ContextMenuOption.FAVORITES.takeIf {
                                        item.parentUrl == item.url
                                    },
                                    ContextMenuOption.WATCHLIST.takeIf {
                                        item.parentUrl == item.url
                                    },
                                ),
                        ),
                    )
                },
                firstItemFocusRequester = jumpBackInFirstItemFocusRequester,
            )

            moviesSections.forEachIndexed { index, section ->
                val leftItemFocusRequester = leftItemFocusRequesters[section.title]
                moviesGridSection(
                    title = sectionTitles[index],
                    items = section.movies,
                    isLoadingNextPage = false,
                    onItemClicked = { item ->
                        onItemClicked(
                            RECOMMENDED.prefix,
                            item.movieItem.url,
                            false,
                            null,
                            item.movieItem.detailsRequest,
                        )
                    },
                    onItemLongClicked = { item ->
                        onSetLastFocusedItemId("${RECOMMENDED.prefix}${item.movieItem.url}")
                        onEvent(BaseEvent.OpenContextMenu(movie = item.movieItem))
                    },
                    onLoadNextPageRequest = { },
                    showLoadMoreButton = section.hasMore,
                    onShowMoreClicked = {
                        leftItemFocusRequester?.requestFocus()
                        onEvent(HomeEvent.LoadMoreForSection(section.title))
                    },
                    firstItemFocusRequester = if (index == 0) firstItemFocusRequester else null,
                    leftItemFocusRequester = leftItemFocusRequester,
                    progressProvider = { progressMapState.value },
                )
            }

            generatedRowsSection(
                rows = generatedRows,
                isGenerating = isGeneratingRow,
                isDone = generatorDone,
                resources = resources,
                leftItemFocusRequesters = generatedFocusRequesters,
                onItemClicked = { item ->
                    onItemClicked(
                        RECOMMENDED.prefix,
                        item.movieItem.url,
                        false,
                        null,
                        item.movieItem.detailsRequest,
                    )
                },
                onItemLongClicked = { item ->
                    onSetLastFocusedItemId("${RECOMMENDED.prefix}${item.movieItem.url}")
                    onEvent(BaseEvent.OpenContextMenu(movie = item.movieItem))
                },
                onEvent = onEvent,
                progressProvider = { progressMapState.value },
            )
        }
    }
}
