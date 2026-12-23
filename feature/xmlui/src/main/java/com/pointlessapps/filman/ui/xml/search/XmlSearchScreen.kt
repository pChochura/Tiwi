package com.pointlessapps.filman.ui.xml.search

import android.os.Bundle
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pointlessapps.filman.Route
import com.pointlessapps.filman.core.ui.R as UiR
import com.pointlessapps.filman.data.model.ActorInfo
import com.pointlessapps.filman.data.model.FilterOption
import com.pointlessapps.filman.ui.base.BaseEvent
import com.pointlessapps.filman.ui.components.TiwiOverlayMenu
import com.pointlessapps.filman.ui.core.CollectEffect
import com.pointlessapps.filman.ui.core.Event
import com.pointlessapps.filman.ui.core.Event.ScrollToTopEvent
import com.pointlessapps.filman.ui.core.LocalEventDispatcher
import com.pointlessapps.filman.ui.search.SearchEffect
import com.pointlessapps.filman.ui.search.SearchEvent
import com.pointlessapps.filman.ui.search.SearchViewModel
import com.pointlessapps.filman.ui.xml.R
import com.pointlessapps.filman.ui.xml.common.CardUi
import com.pointlessapps.filman.ui.xml.common.FocusReturnEffects
import com.pointlessapps.filman.ui.xml.common.ScreenCallbacks
import com.pointlessapps.filman.ui.xml.common.ScreenHandle
import com.pointlessapps.filman.ui.xml.common.ScreenItem
import com.pointlessapps.filman.ui.xml.common.SearchCallbacks
import com.pointlessapps.filman.ui.xml.common.SearchFocusKeys
import com.pointlessapps.filman.ui.xml.common.XmlScreenContent
import com.pointlessapps.filman.ui.xml.common.contextMenuEvent
import com.pointlessapps.filman.ui.xml.common.dp
import com.pointlessapps.filman.ui.xml.common.openDetailsEvent
import com.pointlessapps.filman.ui.xml.common.push
import com.pointlessapps.filman.ui.xml.common.rememberFocusStack
import com.pointlessapps.filman.ui.xml.common.rememberScreenConfig
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import kotlin.time.Duration.Companion.milliseconds

/**
 * The search screen (also used for theme
 * pages), on the same view model. The typed text lives in the native field; it is mirrored into
 * [searchText] and searched after one second without typing, like the Compose text field state.
 */
@Composable
fun XmlSearchScreen(
    onNavigateTo: (Route) -> Unit,
    contentFocusRequester: FocusRequester,
    paddingValues: PaddingValues,
    initialThemeKeywordId: Int? = null,
    initialThemeLabel: String? = null,
    initialThemeExcludeUrl: String? = null,
    initialThemeIsTvShow: Boolean = false,
    viewModel: SearchViewModel = koinViewModel(),
) {
    var initiallyLoaded by rememberSaveable { mutableStateOf(false) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val handle = remember { ScreenHandle() }
    val focusStack = rememberFocusStack()
    val scrollMemory = rememberSaveable { Bundle() }
    val config = rememberScreenConfig(paddingValues)
    val coroutineScope = rememberCoroutineScope()
    val currentState by rememberUpdatedState(state)

    var searchText by rememberSaveable { mutableStateOf(state.query) }
    // Bumped whenever the text is set from outside the field (history, reset, a new screen state).
    var textVersion by rememberSaveable { mutableIntStateOf(0) }
    fun setSearchText(value: String) {
        searchText = value
        textVersion++
    }

    LaunchedEffect(Unit) {
        if (!initiallyLoaded) {
            initiallyLoaded = true
            if (initialThemeKeywordId != null && initialThemeLabel != null) {
                viewModel.onEvent(
                    SearchEvent.LoadTheme(
                        keywordId = initialThemeKeywordId,
                        label = initialThemeLabel,
                        excludeUrl = initialThemeExcludeUrl,
                        isTvShow = initialThemeIsTvShow,
                    ),
                )
            } else {
                viewModel.onEvent(SearchEvent.LoadHomeData)
            }
        }
    }

    // Compose recreates its text field state from `state.query` when the content appears.
    LaunchedEffect(state.isLoading) {
        if (!state.isLoading && searchText != state.query) setSearchText(state.query)
    }

    LaunchedEffect(Unit) {
        snapshotFlow { searchText }.collectLatest { query ->
            delay(1000.milliseconds)
            val current = currentState
            if (query.isNotBlank()) {
                if (query != current.query) viewModel.onEvent(SearchEvent.LoadSearchData(query))
            } else if (query.isEmpty() && current.query.isNotEmpty()) {
                viewModel.onEvent(if (current.filterState.isActive) SearchEvent.ClearQuery else SearchEvent.ClearSearch)
            }
        }
    }

    val eventDispatcher = LocalEventDispatcher.current
    LaunchedEffect(eventDispatcher) {
        eventDispatcher.events.collect { event ->
            when (event) {
                is ScrollToTopEvent -> handle.view?.scrollToTop()
                is Event.ReloadData -> viewModel.onEvent(
                    if (currentState.query.isNotBlank() || currentState.filterState.isActive) {
                        SearchEvent.RetrySearch
                    } else {
                        SearchEvent.LoadHomeData
                    },
                )

                else -> Unit
            }
        }
    }

    FocusReturnEffects(
        isLoading = state.isLoading,
        isMenuOpen = state.overlayMenuData != null,
        focusStack = focusStack,
        handle = handle,
    )

    CollectEffect(viewModel.effect) { effect ->
        when (effect) {
            is SearchEffect.ScrollToTop -> handle.view?.scrollToPosition(0)
            is SearchEffect.NavigateToAuth -> onNavigateTo(Route.Login(replaceCurrentRoute = false))
            is SearchEffect.NavigateToDetails -> onNavigateTo(Route.Details(effect.request))
            is SearchEffect.FocusHistoryItem -> coroutineScope.launch {
                delay(100.milliseconds)
                handle.view?.restoreFocus(effect.query?.let(SearchFocusKeys::history) ?: SearchFocusKeys.FIELD)
            }

            is SearchEffect.FocusSearchResults -> coroutineScope.launch {
                delay(100.milliseconds)
                handle.view?.hideKeyboard()
                handle.view?.focusFirstGridCard()
            }
        }
    }

    val context = LocalContext.current
    val texts = remember(context) {
        SearchTexts(
            recentlySearched = context.getString(UiR.string.common_recently_searched),
            clearAllHistory = context.getString(UiR.string.common_clear_all_history),
            tvShowsBadge = context.getString(UiR.string.common_results_tv_shows),
            emptyResults = context.getString(UiR.string.filter_empty_results),
            resetFilters = context.getString(UiR.string.filter_reset_all),
            people = context.getString(UiR.string.search_results_people),
            roleActor = context.getString(UiR.string.common_actor),
            roleDirector = context.getString(UiR.string.details_role_director),
            roleWriter = context.getString(UiR.string.details_role_writer),
        )
    }
    val items = remember(state, searchText, textVersion, texts) {
        buildSearchItems(
            SearchInput(
                searchText = searchText,
                textVersion = textVersion,
                activeFilterCount = state.filterState.activeCount,
                isFilterActive = state.filterState.isActive,
                query = state.query,
                searchHistory = state.searchHistory,
                categories = state.categories,
                hasError = state.errorMessage != null,
                isSearching = state.isSearching,
                isLoadingNextPage = state.isLoadingNextPage,
                moviesSections = state.moviesSections,
                people = state.people,
                peopleFirst = state.peopleFirst,
                followedPersonIds = state.shared.followedPersonIds,
                sectionTitles = state.moviesSections.map { context.getString(it.title) },
                progressMap = state.shared.progressMap,
                gapPx = context.dp(32),
            ),
            texts,
        )
    }

    val currentOnSearchRequested by rememberUpdatedState<(String) -> Unit> { query ->
        focusStack.push(SearchFocusKeys.FIELD)
        viewModel.onEvent(SearchEvent.LoadSearchData(query, force = true))
    }
    val currentOnCardClick by rememberUpdatedState<(CardUi) -> Unit> { card ->
        when (val payload = card.payload) {
            is FilterOption -> viewModel.onEvent(SearchEvent.LoadSearchDataByCategory(payload))
            is ActorInfo -> {
                focusStack.push(card.focusKey)
                onNavigateTo(Route.Actor(payload.url))
            }

            else -> {
                focusStack.push(card.focusKey)
                card.openDetailsEvent()?.let(viewModel::onEvent)
            }
        }
    }
    val currentOnCardLongClick by rememberUpdatedState<(CardUi) -> Unit> { card ->
        val payload = card.payload
        if (payload is FilterOption) return@rememberUpdatedState
        focusStack.push(card.focusKey)
        val event = if (payload is ActorInfo) BaseEvent.OpenPersonMenu(payload) else card.contextMenuEvent()
        event?.let(viewModel::onEvent)
    }
    val currentOnShowMore by rememberUpdatedState<(ScreenItem.ShowMore) -> Unit> { item ->
        item.lastCardFocusKey?.let { handle.view?.restoreFocus(it) }
        item.sectionTitleRes?.let { viewModel.onEvent(SearchEvent.LoadMoreForSection(it)) }
    }
    val currentOnEmptyAction by rememberUpdatedState {
        if (currentState.filterState.isActive) {
            viewModel.onEvent(SearchEvent.ResetFilters)
        } else {
            setSearchText("")
            viewModel.onEvent(SearchEvent.ClearSearch)
        }
    }
    val callbacks = remember {
        ScreenCallbacks(
            onCardClick = { currentOnCardClick(it) },
            onCardLongClick = { currentOnCardLongClick(it) },
            onShowMore = { currentOnShowMore(it) },
            onRetry = { viewModel.onEvent(SearchEvent.RetrySearch) },
            onEmptyAction = { currentOnEmptyAction() },
            search = SearchCallbacks(
                onTextChanged = { searchText = it },
                onSubmit = { currentOnSearchRequested(it) },
                onClear = { viewModel.onEvent(SearchEvent.ClearSearch) },
                onOpenFilters = {
                    focusStack.push(SearchFocusKeys.FILTER)
                    viewModel.onEvent(SearchEvent.OpenFilterMenu)
                },
                onHistoryClick = { query ->
                    setSearchText(query)
                    handle.view?.restoreFocus(SearchFocusKeys.FIELD)
                    currentOnSearchRequested(query)
                },
                onHistoryLongClick = { viewModel.onEvent(SearchEvent.OpenSearchHistoryContextMenu(it)) },
                onClearAllHistory = { viewModel.onEvent(SearchEvent.ClearAllSearchHistory) },
            ),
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
        loadingLayout = R.layout.view_fullscreen_loader,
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
