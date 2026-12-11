package com.pointlessapps.filman.ui.xml.watchhistory

import android.os.Bundle
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pointlessapps.filman.Route
import com.pointlessapps.filman.core.ui.R as UiR
import com.pointlessapps.filman.ui.base.BaseEvent
import com.pointlessapps.filman.ui.components.TiwiOverlayMenu
import com.pointlessapps.filman.ui.components.TiwiOverlayMenuItem
import com.pointlessapps.filman.ui.core.CollectEffect
import com.pointlessapps.filman.ui.core.TextValue
import com.pointlessapps.filman.ui.watchhistory.WatchHistoryEffect
import com.pointlessapps.filman.ui.watchhistory.WatchHistoryEvent
import com.pointlessapps.filman.ui.watchhistory.WatchHistoryViewModel
import com.pointlessapps.filman.ui.xml.common.CardUi
import com.pointlessapps.filman.ui.xml.common.FocusReturnEffects
import com.pointlessapps.filman.ui.xml.common.ScreenCallbacks
import com.pointlessapps.filman.ui.xml.common.ScreenHandle
import com.pointlessapps.filman.ui.xml.common.ScreenItem
import com.pointlessapps.filman.ui.xml.common.XmlScreenContent
import com.pointlessapps.filman.ui.xml.common.contextMenuEvent
import com.pointlessapps.filman.ui.xml.common.dp
import com.pointlessapps.filman.ui.xml.common.openDetailsEvent
import com.pointlessapps.filman.ui.xml.common.push
import com.pointlessapps.filman.ui.xml.common.rememberFocusStack
import com.pointlessapps.filman.ui.xml.common.rememberScreenConfig
import org.koin.androidx.compose.koinViewModel

/** XML implementation of [com.pointlessapps.filman.ui.watchhistory.WatchHistoryScreen], on the same view model. */
@Composable
fun XmlWatchHistoryScreen(
    onNavigateTo: (Route) -> Unit,
    contentFocusRequester: FocusRequester,
    paddingValues: PaddingValues,
    viewModel: WatchHistoryViewModel = koinViewModel(),
) {
    val groupedItems by viewModel.groupedItems.collectAsStateWithLifecycle()
    val summary by viewModel.summary.collectAsStateWithLifecycle()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val handle = remember { ScreenHandle() }
    val focusStack = rememberFocusStack()
    val scrollMemory = rememberSaveable { Bundle() }
    val config = rememberScreenConfig(paddingValues)

    // Compose: back to the opened card, else the first card of the first day (or the content).
    FocusReturnEffects(
        isLoading = state.isLoading,
        isMenuOpen = false,
        focusStack = focusStack,
        handle = handle,
        onNothingToRestore = { if (handle.view?.focusFirstGridCard() != true) handle.view?.focusFirst() },
    )

    CollectEffect(viewModel.effect) { effect ->
        when (effect) {
            is WatchHistoryEffect.NavigateToAuth -> onNavigateTo(Route.Login())
            is WatchHistoryEffect.NavigateToDetails -> onNavigateTo(Route.Details(effect.request))
        }
    }

    val context = LocalContext.current
    val texts = remember(context) {
        WatchHistoryTexts(
            empty = context.getString(UiR.string.watch_history_empty),
            tvShowsBadge = context.getString(UiR.string.common_results_tv_shows),
        )
    }
    val items = remember(groupedItems, summary, state.shared.progressMap, texts, config) {
        buildWatchHistoryItems(
            summary = summary?.let {
                ScreenItem.WatchSummary(it.totalWatchTime.asString(context), it.moviesCount, it.episodesCount)
            },
            days = groupedItems.map { HistoryDay(it.title, it.items) },
            progressMap = state.shared.progressMap,
            texts = texts,
            topPaddingPx = config.topPaddingPx + context.dp(32),
        )
    }

    val currentOnCardClick by rememberUpdatedState<(CardUi) -> Unit> { card ->
        focusStack.push(card.focusKey)
        card.openDetailsEvent()?.let(viewModel::onEvent)
    }
    val callbacks = remember {
        ScreenCallbacks(
            onCardClick = { currentOnCardClick(it) },
            onCardLongClick = { card -> card.contextMenuEvent()?.let(viewModel::onEvent) },
            onClearHistory = { viewModel.onEvent(WatchHistoryEvent.RequestClearHistory) },
        )
    }

    XmlScreenContent(
        isLoading = false,
        items = items,
        callbacks = callbacks,
        config = config,
        handle = handle,
        contentFocusRequester = contentFocusRequester,
        scrollMemory = scrollMemory,
    )

    if (state.showClearConfirmation) {
        TiwiOverlayMenu(
            title = TextValue.StringResource(UiR.string.overlay_menu_clear_watch_history),
            items = listOf(
                TiwiOverlayMenuItem.Header(
                    id = "clear_history_header",
                    label = TextValue.StringResource(UiR.string.overlay_menu_are_you_sure),
                ),
                TiwiOverlayMenuItem.Button(
                    id = "clear_history_yes",
                    label = TextValue.StringResource(UiR.string.overlay_menu_yes),
                    onClick = { viewModel.onEvent(WatchHistoryEvent.ConfirmClearHistory) },
                ),
                TiwiOverlayMenuItem.Button(
                    id = "clear_history_no",
                    label = TextValue.StringResource(UiR.string.overlay_menu_no),
                    onClick = { viewModel.onEvent(WatchHistoryEvent.DismissClearHistory) },
                ),
            ),
            onDismissRequest = { viewModel.onEvent(WatchHistoryEvent.DismissClearHistory) },
        )
    }

    state.shared.overlayMenuData?.let { data ->
        TiwiOverlayMenu(
            title = data.title,
            items = data.items,
            quickActions = data.quickActions,
            onDismissRequest = { viewModel.onEvent(BaseEvent.CloseContextMenu) },
        )
    }
}
