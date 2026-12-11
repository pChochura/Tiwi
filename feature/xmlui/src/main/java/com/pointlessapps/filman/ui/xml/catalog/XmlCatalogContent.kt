package com.pointlessapps.filman.ui.xml.catalog

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import com.pointlessapps.filman.core.ui.R as UiR
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.ui.base.BaseEvent
import com.pointlessapps.filman.ui.components.OverlayMenuData
import com.pointlessapps.filman.ui.base.TiwiEvent
import com.pointlessapps.filman.ui.components.TiwiOverlayMenu
import com.pointlessapps.filman.ui.components.sections.MoviesSection
import com.pointlessapps.filman.ui.components.sections.displayTitle
import com.pointlessapps.filman.ui.core.Event
import com.pointlessapps.filman.ui.core.Event.ScrollToTopEvent
import com.pointlessapps.filman.ui.core.LocalEventDispatcher
import com.pointlessapps.filman.ui.xml.common.CardUi
import com.pointlessapps.filman.ui.xml.common.FocusReturnEffects
import com.pointlessapps.filman.ui.xml.common.HeaderAction
import com.pointlessapps.filman.ui.xml.common.ScreenCallbacks
import com.pointlessapps.filman.ui.xml.common.ScreenHandle
import com.pointlessapps.filman.ui.xml.common.ScreenItem
import com.pointlessapps.filman.ui.xml.common.XmlScreenContent
import com.pointlessapps.filman.ui.xml.common.contextMenuEvent
import com.pointlessapps.filman.ui.xml.common.openDetailsEvent
import com.pointlessapps.filman.ui.xml.common.push
import com.pointlessapps.filman.ui.xml.common.rememberFocusStack
import com.pointlessapps.filman.ui.xml.common.rememberScreenConfig
import androidx.compose.runtime.saveable.rememberSaveable
import android.os.Bundle

/** What the catalog screens (Movies, TV Shows, For Kids) have in common, read from their states. */
internal data class CatalogHostState(
    val isLoading: Boolean,
    val hasError: Boolean,
    val isShowingStaleData: Boolean,
    val featuredItems: List<MovieItem>,
    val moviesSections: List<MoviesSection>,
    val generatedRows: List<MoviesSection>,
    val isGeneratingRow: Boolean,
    val generatorDone: Boolean,
    val isLoadingNextPage: Boolean,
    val progressMap: Map<String, Float>,
    val overlayMenuData: OverlayMenuData?,
    val filter: CatalogFilter?,
)

/** Screen-specific events of a catalog screen. */
internal class CatalogEvents(
    val loadHomeData: TiwiEvent,
    val loadMoreForSection: (Int) -> TiwiEvent,
    val openFilterMenu: TiwiEvent? = null,
    val resetFilters: TiwiEvent? = null,
    /** Re-runs the active filter (retry and global reload while filtering). */
    val retryFilter: TiwiEvent? = null,
)

/**
 * The XML body shared by the catalog screens: the same sections, focus restoration and overlay menu
 * as their Compose `*ScreenContent`. [restoreFocusAfterMenu] mirrors whether the Compose screen
 * returns focus to the long-pressed card when its context menu closes (For Kids does not).
 */
@Composable
internal fun XmlCatalogContent(
    state: CatalogHostState,
    events: CatalogEvents,
    onEvent: (TiwiEvent) -> Unit,
    contentFocusRequester: FocusRequester,
    paddingValues: PaddingValues,
    showMoreTiles: Boolean,
    restoreFocusAfterMenu: Boolean,
    handle: ScreenHandle = remember { ScreenHandle() },
) {
    val focusStack = rememberFocusStack()
    val scrollMemory = rememberSaveable { Bundle() }
    val config = rememberScreenConfig(paddingValues)
    val currentState by rememberUpdatedState(state)

    val eventDispatcher = LocalEventDispatcher.current
    LaunchedEffect(eventDispatcher) {
        eventDispatcher.events.collect { event ->
            when (event) {
                is ScrollToTopEvent -> handle.view?.scrollToTop()
                is Event.ReloadData -> {
                    val retry = events.retryFilter
                    onEvent(if (currentState.filter?.isActive == true && retry != null) retry else events.loadHomeData)
                }

                else -> Unit
            }
        }
    }

    FocusReturnEffects(
        isLoading = state.isLoading,
        isMenuOpen = restoreFocusAfterMenu && state.overlayMenuData != null,
        focusStack = focusStack,
        handle = handle,
    )

    val resources = LocalContext.current.resources
    val texts = remember(state.moviesSections, state.generatedRows, state.filter?.filteredSection, resources) {
        CatalogTexts(
            tvShowsBadge = resources.getString(UiR.string.common_results_tv_shows),
            sectionTitles = state.moviesSections.map { resources.getString(it.title) },
            generatedTitles = state.generatedRows.map { it.displayTitle(resources) },
            filteredTitle = state.filter?.filteredSection?.let { resources.getString(it.title) },
            filterLabel = resources.getString(UiR.string.filter_button_label),
            resetFilters = resources.getString(UiR.string.filter_reset_all),
            emptyFilterResults = resources.getString(UiR.string.filter_empty_results),
        )
    }

    val items = remember(state, texts, config, showMoreTiles) {
        buildCatalogItems(
            CatalogInput(
                hasError = state.hasError,
                isShowingStaleData = state.isShowingStaleData,
                featuredItems = state.featuredItems,
                moviesSections = state.moviesSections,
                generatedRows = state.generatedRows,
                isGeneratingRow = state.isGeneratingRow,
                generatorDone = state.generatorDone,
                isLoadingNextPage = state.isLoadingNextPage,
                progressMap = state.progressMap,
                topPaddingPx = config.topPaddingPx,
                filter = state.filter,
                showMoreTiles = showMoreTiles,
            ),
            texts,
        )
    }

    val currentOnCardClick by rememberUpdatedState<(CardUi) -> Unit> { card ->
        focusStack.push(card.focusKey)
        card.openDetailsEvent()?.let(onEvent)
    }
    val currentOnCardLongClick by rememberUpdatedState<(CardUi) -> Unit> { card ->
        if (restoreFocusAfterMenu) focusStack.push(card.focusKey)
        card.contextMenuEvent()?.let(onEvent)
    }
    val currentOnShowMore by rememberUpdatedState<(ScreenItem.ShowMore) -> Unit> { item ->
        item.lastCardFocusKey?.let { handle.view?.restoreFocus(it) }
        val rowId = item.rowId
        val titleRes = item.sectionTitleRes
        when {
            titleRes != null -> onEvent(events.loadMoreForSection(titleRes))
            rowId != null -> onEvent(BaseEvent.LoadMoreForGeneratedRow(rowId))
        }
    }
    val currentOnHeaderAction by rememberUpdatedState<(HeaderAction) -> Unit> { action ->
        when (action.id) {
            CatalogIds.FILTER_TRIGGER -> events.openFilterMenu?.let {
                focusStack.push(action.id)
                onEvent(it)
            }

            CatalogIds.FILTER_RESET -> events.resetFilters?.let(onEvent)
        }
    }
    val currentOnRetry by rememberUpdatedState {
        val retry = events.retryFilter
        onEvent(if (currentState.filter?.hasError == true && retry != null) retry else events.loadHomeData)
    }
    val callbacks = remember {
        ScreenCallbacks(
            onCardClick = { currentOnCardClick(it) },
            onCardLongClick = { currentOnCardLongClick(it) },
            onShowMore = { currentOnShowMore(it) },
            onRetry = { currentOnRetry() },
            onNeedNextRow = { onEvent(BaseEvent.RequestNextGeneratedRow) },
            onHeaderAction = { currentOnHeaderAction(it) },
            onEmptyAction = { events.resetFilters?.let(onEvent) },
            onLoadNextPage = { onEvent(events.loadMoreForSection(it)) },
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
            onDismissRequest = { onEvent(BaseEvent.CloseContextMenu) },
        )
    }
}
