package com.pointlessapps.filman.ui.xml.home

import android.os.Bundle
import android.view.LayoutInflater
import androidx.activity.compose.ReportDrawnWhen
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pointlessapps.filman.Route
import com.pointlessapps.filman.core.ui.R as UiR
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.model.ProgressItem
import com.pointlessapps.filman.ui.base.BaseEvent
import com.pointlessapps.filman.ui.base.ContextMenuOption
import com.pointlessapps.filman.ui.components.TiwiOverlayMenu
import com.pointlessapps.filman.ui.components.sections.MoviesGridItem
import com.pointlessapps.filman.ui.components.sections.displayTitle
import com.pointlessapps.filman.ui.core.CollectEffect
import com.pointlessapps.filman.ui.core.Event
import com.pointlessapps.filman.ui.core.Event.ScrollToTopEvent
import com.pointlessapps.filman.ui.core.LocalEventDispatcher
import com.pointlessapps.filman.ui.home.HomeEffect
import com.pointlessapps.filman.ui.home.HomeEvent
import com.pointlessapps.filman.ui.home.HomeViewModel
import com.pointlessapps.filman.ui.xml.R
import com.pointlessapps.filman.ui.xml.common.CardSource
import com.pointlessapps.filman.ui.xml.common.CardUi
import com.pointlessapps.filman.ui.xml.common.ScreenCallbacks
import com.pointlessapps.filman.ui.xml.common.ScreenConfig
import com.pointlessapps.filman.ui.xml.common.ScreenItem
import com.pointlessapps.filman.ui.xml.common.ScreenRecyclerView
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import kotlin.time.Duration.Companion.milliseconds

/**
 * XML implementation of [com.pointlessapps.filman.ui.home.HomeScreen]. It reuses [HomeViewModel],
 * its state, events and effects unchanged. Only the content is a View hierarchy; the overlay
 * context menu stays Compose in both variants.
 */
@Composable
fun XmlHomeScreen(
    onNavigateTo: (Route) -> Unit,
    contentFocusRequester: FocusRequester,
    paddingValues: PaddingValues,
    viewModel: HomeViewModel = koinViewModel(),
) {
    var initiallyLoaded by rememberSaveable { mutableStateOf(false) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    // Marks the app as fully drawn once real content replaces the skeleton (TTFD in startup metrics).
    ReportDrawnWhen { !state.isLoading }
    var lastFocusedItemIds by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var focusOnContentWhenLoaded by rememberSaveable { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()
    val handle = remember { ScreenHandle() }
    // Vertical and row scroll positions, kept while the screen is in the back stack so returning
    // to it opens at the same place instead of loading at the top and jumping to the focused item.
    val scrollMemory = rememberSaveable { Bundle() }

    LaunchedEffect(Unit) {
        if (!initiallyLoaded) {
            initiallyLoaded = true
            viewModel.onEvent(HomeEvent.LoadHomeData)
        }
    }

    val eventDispatcher = LocalEventDispatcher.current
    LaunchedEffect(eventDispatcher) {
        eventDispatcher.events.collect { event ->
            when (event) {
                is ScrollToTopEvent -> handle.view?.scrollToTop()
                is Event.FocusOnContent -> focusOnContentWhenLoaded = true
                is Event.ReloadData -> viewModel.onEvent(HomeEvent.LoadHomeData)
            }
        }
    }

    LifecycleResumeEffect(state.isLoading) {
        if (!state.isLoading) {
            coroutineScope.launch {
                delay(100.milliseconds)
                if (lastFocusedItemIds.isNotEmpty()) {
                    val restored = handle.view?.restoreFocus(lastFocusedItemIds.last()) == true
                    if (!restored) handle.view?.focusFirst()
                    lastFocusedItemIds = lastFocusedItemIds.dropLast(1)
                } else if (focusOnContentWhenLoaded) {
                    delay(100.milliseconds)
                    handle.view?.focusFirst()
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
                handle.view?.restoreFocus(lastFocusedItemIds.last())
                lastFocusedItemIds = lastFocusedItemIds.dropLast(1)
            }
        }
    }

    CollectEffect(viewModel.effect) { effect ->
        when (effect) {
            is HomeEffect.ScrollToTop -> handle.view?.scrollToPosition(0)
            is HomeEffect.NavigateToAuth -> onNavigateTo(Route.Login())
            is HomeEffect.NavigateToDetails ->
                onNavigateTo(Route.Details(effect.request, effect.autoplay, effect.episodeUrl))

            is HomeEffect.OverrideFocus -> {
                lastFocusedItemIds = if (lastFocusedItemIds.isNotEmpty()) {
                    lastFocusedItemIds.dropLast(1) + effect.itemId
                } else {
                    listOf(effect.itemId)
                }
            }

            is HomeEffect.FocusFirstGridItem -> {
                delay(100.milliseconds)
                lastFocusedItemIds = emptyList()
                handle.view?.focusFirstGridCard()
            }
        }
    }

    val context = LocalContext.current
    val density = LocalDensity.current
    val config = remember(paddingValues, density) {
        with(density) {
            ScreenConfig(
                topPaddingPx = paddingValues.calculateTopPadding().roundToPx(),
                bottomPaddingPx = paddingValues.calculateBottomPadding().roundToPx(),
                screenHeightPx = context.resources.displayMetrics.heightPixels,
            )
        }
    }

    val resources = context.resources
    val texts = remember(state.moviesSections, state.generatedRows, resources) {
        HomeTexts(
            continueWatching = resources.getString(UiR.string.common_continue_watching),
            newEpisodes = resources.getString(UiR.string.common_new_episodes),
            watchlist = resources.getString(UiR.string.common_watchlist),
            jumpBackIn = resources.getString(UiR.string.common_jump_back_in),
            tvShowsBadge = resources.getString(UiR.string.common_results_tv_shows),
            nextEpisode = { resources.getString(UiR.string.common_next_episode_format, it) },
            sectionTitles = state.moviesSections.map { resources.getString(it.title) },
            generatedTitles = state.generatedRows.map { it.displayTitle(resources) },
        )
    }

    val items = remember(state, texts, config) {
        buildHomeItems(
            HomeInput(
                hasError = state.errorMessage != null,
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
                progressMap = state.shared.progressMap,
                topPaddingPx = config.topPaddingPx,
            ),
            texts,
        )
    }

    val currentOnCardClick by rememberUpdatedState<(CardUi) -> Unit> { card ->
        lastFocusedItemIds = lastFocusedItemIds + card.focusKey
        handleCardClick(card, viewModel::onEvent)
    }
    val currentOnCardLongClick by rememberUpdatedState<(CardUi) -> Unit> { card ->
        lastFocusedItemIds = lastFocusedItemIds + card.focusKey
        viewModel.onEvent(longClickEvent(card))
    }
    val currentOnShowMore by rememberUpdatedState<(ScreenItem.ShowMore) -> Unit> { item ->
        item.lastCardFocusKey?.let { handle.view?.restoreFocus(it) }
        val rowId = item.rowId
        val titleRes = item.sectionTitleRes
        when {
            titleRes != null -> viewModel.onEvent(HomeEvent.LoadMoreForSection(titleRes))
            rowId != null -> viewModel.onEvent(BaseEvent.LoadMoreForGeneratedRow(rowId))
        }
    }
    val callbacks = remember {
        ScreenCallbacks(
            onCardClick = { currentOnCardClick(it) },
            onCardLongClick = { currentOnCardLongClick(it) },
            onShowMore = { currentOnShowMore(it) },
            onRetry = { viewModel.onEvent(HomeEvent.LoadHomeData) },
            onNeedNextRow = { viewModel.onEvent(BaseEvent.RequestNextGeneratedRow) },
        )
    }

    Crossfade(targetState = state.isLoading) { isLoading ->
        if (isLoading) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { LayoutInflater.from(it).inflate(R.layout.item_skeleton, null) },
            )
        } else {
            AndroidView(
                modifier = Modifier
                    .fillMaxSize()
                    .focusRequester(contentFocusRequester),
                factory = {
                    ScreenRecyclerView(it, callbacks, config).also { view ->
                        view.restoreState(scrollMemory)
                        handle.view = view
                    }
                },
                update = { it.submit(items) },
                onRelease = {
                    it.saveState(scrollMemory)
                    if (handle.view === it) handle.view = null
                },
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

internal class ScreenHandle {
    var view: ScreenRecyclerView? = null
}

private fun handleCardClick(card: CardUi, onEvent: (com.pointlessapps.filman.ui.base.TiwiEvent) -> Unit) {
    fun open(url: String, autoplay: Boolean, episodeUrl: String?, request: com.pointlessapps.filman.data.model.DetailsRequest?) =
        onEvent(BaseEvent.OpenMovieDetails(url, autoplay, episodeUrl, request))

    when (card.source) {
        CardSource.FEATURED -> (card.payload as MovieItem).let { open(it.url, false, null, it.detailsRequest) }
        CardSource.CONTINUE, CardSource.JUMP_BACK -> {
            val item = card.payload as ProgressItem
            val parentUrl = item.parentUrl
            if (parentUrl != null && parentUrl != item.url) {
                val episodeUrl = if (item is ProgressItem.NextEpisode) null else item.url
                open(parentUrl, true, episodeUrl, null)
            } else {
                open(item.url, true, null, null)
            }
        }

        CardSource.NEW_EPISODES -> (card.payload as MovieItem).let {
            onEvent(HomeEvent.ClearNewEpisode(it.url))
            open(it.url, true, it.url, it.detailsRequest)
        }

        CardSource.WATCHLIST -> (card.payload as MovieItem).let { open(it.url, false, null, it.detailsRequest) }
        CardSource.GRID -> (card.payload as MoviesGridItem).movieItem.let { open(it.url, false, null, it.detailsRequest) }
        else -> Unit
    }
}

private fun longClickEvent(card: CardUi): BaseEvent.OpenContextMenu = when (card.source) {
    CardSource.CONTINUE, CardSource.JUMP_BACK -> {
        val item = card.payload as ProgressItem
        val watchOption = if (item is ProgressItem.Watched) {
            ContextMenuOption.MARK_AS_NOT_WATCHED
        } else {
            ContextMenuOption.MARK_AS_WATCHED
        }
        BaseEvent.OpenContextMenu(
            movie = MovieItem(
                url = item.url,
                titlePl = item.displayTitle,
                posterUrl = item.posterUrl,
                seriesUrl = item.parentUrl,
                seasonNumber = item.season,
                episodeNumber = item.episode,
                nextEpisodeUrl = if (item.hasNextEpisode) "dummy_next_url" else null,
            ),
            options = setOfNotNull(
                ContextMenuOption.OPEN_DETAILS,
                ContextMenuOption.REMOVE_FROM_CONTINUE_WATCHING,
                watchOption,
                ContextMenuOption.FAVORITES.takeIf { item.parentUrl == item.url },
                ContextMenuOption.WATCHLIST.takeIf { item.parentUrl == item.url },
            ),
        )
    }

    CardSource.GRID -> BaseEvent.OpenContextMenu(movie = (card.payload as MoviesGridItem).movieItem)
    else -> BaseEvent.OpenContextMenu(movie = card.payload as MovieItem)
}
