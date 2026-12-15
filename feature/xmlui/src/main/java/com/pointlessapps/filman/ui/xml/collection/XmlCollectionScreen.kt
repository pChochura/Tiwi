package com.pointlessapps.filman.ui.xml.collection

import android.os.Bundle
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.pointlessapps.filman.ui.components.sections.MoviesGridItem
import com.pointlessapps.filman.ui.core.CollectEffect
import com.pointlessapps.filman.ui.details.CollectionEffect
import com.pointlessapps.filman.ui.details.CollectionEvent
import com.pointlessapps.filman.ui.details.CollectionViewModel
import com.pointlessapps.filman.ui.xml.common.CardUi
import com.pointlessapps.filman.ui.xml.common.FocusReturnEffects
import com.pointlessapps.filman.ui.xml.common.GridSectionSpec
import com.pointlessapps.filman.ui.xml.common.ScreenCallbacks
import com.pointlessapps.filman.ui.xml.common.ScreenHandle
import com.pointlessapps.filman.ui.xml.common.ScreenItem
import com.pointlessapps.filman.ui.xml.common.XmlScreenContent
import com.pointlessapps.filman.ui.xml.common.addGridSection
import com.pointlessapps.filman.ui.xml.common.contextMenuEvent
import com.pointlessapps.filman.ui.xml.common.dp
import com.pointlessapps.filman.ui.xml.common.openDetailsEvent
import com.pointlessapps.filman.ui.xml.common.push
import com.pointlessapps.filman.ui.xml.common.rememberFocusStack
import com.pointlessapps.filman.ui.xml.common.rememberScreenConfig
import org.koin.androidx.compose.koinViewModel

/** All titles of one movie collection in a grid, like the screen a theme opens. */
@Composable
fun XmlCollectionScreen(
    url: String,
    title: String,
    onNavigateTo: (Route) -> Unit,
    contentFocusRequester: FocusRequester,
    paddingValues: PaddingValues,
    viewModel: CollectionViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val handle = remember { ScreenHandle() }
    val focusStack = rememberFocusStack()
    val scrollMemory = rememberSaveable { Bundle() }
    val config = rememberScreenConfig(paddingValues)
    val context = LocalContext.current

    LaunchedEffect(url) { viewModel.onEvent(CollectionEvent.Load(url)) }

    FocusReturnEffects(
        isLoading = state.isLoading,
        isMenuOpen = state.shared.overlayMenuData != null,
        focusStack = focusStack,
        handle = handle,
        onNothingToRestore = { handle.view?.focusFirst() },
    )

    CollectEffect(viewModel.effect) { effect ->
        when (effect) {
            is CollectionEffect.NavigateToAuth -> onNavigateTo(Route.Login())
            is CollectionEffect.NavigateToDetails -> onNavigateTo(Route.Details(effect.request))
        }
    }

    val items = remember(state, title, config) {
        buildList<ScreenItem> {
            add(ScreenItem.TopSpacer(config.topPaddingPx + context.dp(32)))
            when {
                state.shared.errorMessage != null -> add(ScreenItem.Error)
                state.movies.isEmpty() && !state.isLoading ->
                    add(ScreenItem.Empty(key = "empty_collection", message = context.getString(UiR.string.collection_empty)))

                else -> addGridSection(
                    GridSectionSpec(title = title, movies = state.movies.map { MoviesGridItem.Single(it) }),
                    state.shared.progressMap,
                    context.getString(UiR.string.common_results_tv_shows),
                )
            }
        }
    }

    val currentOnCardClick by rememberUpdatedState<(CardUi) -> Unit> { card ->
        focusStack.push(card.focusKey)
        card.openDetailsEvent()?.let(viewModel::onEvent)
    }
    val callbacks = remember {
        ScreenCallbacks(
            onCardClick = { currentOnCardClick(it) },
            onCardLongClick = { card ->
                focusStack.push(card.focusKey)
                card.contextMenuEvent()?.let(viewModel::onEvent)
            },
            onRetry = { viewModel.onEvent(CollectionEvent.Load(url)) },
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

    state.shared.overlayMenuData?.let { data ->
        TiwiOverlayMenu(
            title = data.title,
            items = data.items,
            quickActions = data.quickActions,
            onDismissRequest = { viewModel.onEvent(BaseEvent.CloseContextMenu) },
        )
    }
}
