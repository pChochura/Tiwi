package com.pointlessapps.filman.ui.xml.home

import android.os.Bundle
import androidx.activity.compose.ReportDrawnWhen
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pointlessapps.filman.Route
import com.pointlessapps.filman.core.ui.R as UiR
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.model.ProgressItem
import com.pointlessapps.filman.ui.base.CollectionPick
import kotlinx.coroutines.flow.MutableStateFlow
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
import com.pointlessapps.filman.ui.xml.common.CardSource
import com.pointlessapps.filman.ui.xml.common.CardUi
import com.pointlessapps.filman.ui.xml.common.FocusReturnEffects
import com.pointlessapps.filman.ui.xml.common.ScreenCallbacks
import com.pointlessapps.filman.ui.xml.common.ScreenHandle
import com.pointlessapps.filman.ui.xml.common.XmlScreenContent
import com.pointlessapps.filman.ui.xml.common.rememberFocusStack
import com.pointlessapps.filman.ui.xml.common.rememberPromptBackdrops
import com.pointlessapps.filman.ui.xml.common.collectionBanner
import com.pointlessapps.filman.ui.xml.common.rememberScreenConfig
import com.pointlessapps.filman.ui.xml.common.ScreenItem
import com.pointlessapps.filman.ui.xml.common.releaseBadge
import com.pointlessapps.filman.ui.xml.common.releaseCredits
import kotlinx.coroutines.delay
import org.koin.androidx.compose.koinViewModel
import kotlin.time.Duration.Companion.milliseconds

/**
 * The home screen. It reuses [HomeViewModel],
 * its state, events and effects unchanged. Only the content is a View hierarchy; the overlay
 * context menu is Compose.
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
    val focusStack = rememberFocusStack()
    var lastFocusedItemIds by focusStack
    var focusOnContentWhenLoaded by rememberSaveable { mutableStateOf(false) }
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

    FocusReturnEffects(
        isLoading = state.isLoading,
        isMenuOpen = state.overlayMenuData != null,
        focusStack = focusStack,
        handle = handle,
        onNothingToRestore = {
            if (focusOnContentWhenLoaded) {
                delay(100.milliseconds)
                handle.view?.focusFirst()
            }
        },
    )

    CollectEffect(viewModel.effect) { effect ->
        when (effect) {
            is HomeEffect.ScrollToTop -> handle.view?.scrollToPosition(0)
            is HomeEffect.NavigateToAuth -> onNavigateTo(Route.Login())
            is HomeEffect.NavigateToDiscover -> onNavigateTo(Route.Discover)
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

    val config = rememberScreenConfig(paddingValues)
    val context = LocalContext.current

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
            followedReleases = resources.getString(UiR.string.home_followed_releases),
            releaseBadge = { resources.releaseBadge(it.status, it.date) },
            releaseCredits = { resources.releaseCredits(it.people) },
            generatedTitles = state.generatedRows.map { it.displayTitle(resources) },
        )
    }

    val surpriseBackdrops = rememberPromptBackdrops(state.featuredItems, state.moviesSections)

    val collectionPick by (viewModel.collectionBanner?.pick ?: remember { MutableStateFlow<CollectionPick?>(null) }).collectAsStateWithLifecycle()
    val collection = remember(collectionPick, resources) {
        collectionPick?.let {
            collectionBanner(
                it,
                resources.getString(UiR.string.common_collection_title, it.movie.titlePl),
                resources.getQuantityString(UiR.plurals.common_titles_count, it.count, it.count),
            )
        }
    }

    val items = remember(state, texts, config, surpriseBackdrops, collection) {
        buildHomeItems(
            HomeInput(
                hasError = state.errorMessage != null,
                isShowingStaleData = state.showStaleBanner,
                featuredItems = state.featuredItems,
                progressItems = state.progressItems,
                newEpisodes = state.newEpisodes,
                followedReleases = state.followedReleases,
                watchlist = state.watchlist,
                jumpBackInItems = state.jumpBackInItems,
                moviesSections = state.moviesSections,
                generatedRows = state.generatedRows,
                isGeneratingRow = state.isGeneratingRow,
                generatorDone = state.generatorDone,
                progressMap = state.shared.progressMap,
                topPaddingPx = config.topPaddingPx,
                pinnedPrompts = state.prompts.pinned.map { it.toScreenItem(resources, state.isSurpriseBusy, surpriseBackdrops) },
                inlinePrompts = state.prompts.inline.map { it.afterRow to it.toScreenItem(resources, state.isSurpriseBusy, surpriseBackdrops) },
                collection = collection,
            ),
            texts,
        )
    }

    val currentOnCardClick by rememberUpdatedState<(CardUi) -> Unit> { card ->
        lastFocusedItemIds = lastFocusedItemIds + card.focusKey
        if (card.source == CardSource.COLLECTION) {
            onNavigateTo(Route.Collection(url = (card.payload as MovieItem).url, title = card.title))
            return@rememberUpdatedState
        }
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
    val currentPromptById by rememberUpdatedState<(String) -> com.pointlessapps.filman.data.home.HomePrompt?> { id ->
        (state.prompts.pinned + state.prompts.inline).firstOrNull { it.id == id }
    }
    val callbacks = remember {
        ScreenCallbacks(
            onCardClick = { currentOnCardClick(it) },
            onCardLongClick = { currentOnCardLongClick(it) },
            onShowMore = { currentOnShowMore(it) },
            onRetry = { viewModel.onEvent(HomeEvent.LoadHomeData) },
            onNeedNextRow = { viewModel.onEvent(BaseEvent.RequestNextGeneratedRow) },
            onPromptPrimary = { item ->
                currentPromptById(item.id)?.let { viewModel.onEvent(HomeEvent.PromptPrimary(it)) }
            },
            onPromptSecondary = { item ->
                currentPromptById(item.id)?.let { viewModel.onEvent(HomeEvent.PromptSecondary(it)) }
            },
            onPromptTertiary = { item ->
                currentPromptById(item.id)?.let { viewModel.onEvent(HomeEvent.PromptTertiary(it)) }
            },
            onPromptDismiss = { item ->
                currentPromptById(item.id)?.let { viewModel.onEvent(HomeEvent.DismissPrompt(it)) }
            },
        )
    }

    XmlScreenContent(
        isLoading = state.isLoading,
        items = items,
        callbacks = callbacks,
        config = config,
        handle = handle,
        contentFocusRequester = contentFocusRequester,
        scrollMemory = scrollMemory,
    )

    state.overlayMenuData?.let { data ->
        TiwiOverlayMenu(
            title = data.title,
            items = data.items,
            quickActions = data.quickActions,
            onDismissRequest = { viewModel.onEvent(BaseEvent.CloseContextMenu) },
        )
    }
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

        // Nothing to play yet: the quick actions start with "Add to watchlist".
        CardSource.FOLLOWED_UPCOMING -> onEvent(
            BaseEvent.OpenContextMenu(
                movie = card.payload as MovieItem,
                options = setOf(ContextMenuOption.WATCHLIST, ContextMenuOption.OPEN_DETAILS),
            ),
        )

        CardSource.FOLLOWED_RELEASE,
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
