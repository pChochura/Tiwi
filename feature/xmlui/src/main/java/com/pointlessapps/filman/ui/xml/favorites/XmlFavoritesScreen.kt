package com.pointlessapps.filman.ui.xml.favorites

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
import com.pointlessapps.filman.data.model.ActorInfo
import com.pointlessapps.filman.ui.base.BaseEvent
import com.pointlessapps.filman.ui.components.TiwiOverlayMenu
import com.pointlessapps.filman.ui.core.CollectEffect
import com.pointlessapps.filman.ui.favorites.FavoritesEffect
import com.pointlessapps.filman.ui.favorites.FavoritesViewModel
import com.pointlessapps.filman.ui.xml.common.CardUi
import com.pointlessapps.filman.ui.xml.common.FocusReturnEffects
import com.pointlessapps.filman.ui.xml.common.ScreenCallbacks
import com.pointlessapps.filman.ui.xml.common.ScreenHandle
import com.pointlessapps.filman.ui.xml.common.XmlScreenContent
import com.pointlessapps.filman.ui.xml.common.contextMenuEvent
import com.pointlessapps.filman.ui.xml.common.dp
import com.pointlessapps.filman.ui.xml.common.openDetailsEvent
import com.pointlessapps.filman.ui.xml.common.push
import com.pointlessapps.filman.ui.xml.common.rememberFocusStack
import com.pointlessapps.filman.ui.xml.common.rememberScreenConfig
import org.koin.androidx.compose.koinViewModel

/** The favorites screen, on the same view model. */
@Composable
fun XmlFavoritesScreen(
    onNavigateTo: (Route) -> Unit,
    contentFocusRequester: FocusRequester,
    paddingValues: PaddingValues,
    viewModel: FavoritesViewModel = koinViewModel(),
) {
    val favorites by viewModel.favorites.collectAsStateWithLifecycle()
    val followedPeople by viewModel.followedPeople.collectAsStateWithLifecycle()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val handle = remember { ScreenHandle() }
    val focusStack = rememberFocusStack()
    val scrollMemory = rememberSaveable { Bundle() }
    val config = rememberScreenConfig(paddingValues)

    // Compose: back to the opened card, else the first card (or the content when empty).
    FocusReturnEffects(
        isLoading = state.isLoading,
        isMenuOpen = false,
        focusStack = focusStack,
        handle = handle,
        onNothingToRestore = { handle.view?.focusFirst() },
    )

    CollectEffect(viewModel.effect) { effect ->
        when (effect) {
            is FavoritesEffect.NavigateToAuth -> onNavigateTo(Route.Login())
            is FavoritesEffect.NavigateToDetails -> onNavigateTo(Route.Details(effect.request))
        }
    }

    val context = LocalContext.current
    val texts = remember(context) {
        FavoritesTexts(
            title = context.getString(UiR.string.favorites_title),
            empty = context.getString(UiR.string.favorites_empty),
            tvShowsBadge = context.getString(UiR.string.common_results_tv_shows),
            following = context.getString(UiR.string.favorites_following),
        )
    }
    val items = remember(favorites, followedPeople, state.shared.progressMap, texts, config) {
        buildFavoritesItems(
            favorites = favorites,
            progressMap = state.shared.progressMap,
            texts = texts,
            topPaddingPx = config.topPaddingPx + context.dp(32),
            followedPeople = followedPeople,
        )
    }

    val currentOnCardClick by rememberUpdatedState<(CardUi) -> Unit> { card ->
        focusStack.push(card.focusKey)
        (card.payload as? ActorInfo)?.let { onNavigateTo(Route.Actor(it.url)) }
        card.openDetailsEvent()?.let(viewModel::onEvent)
    }
    val callbacks = remember {
        ScreenCallbacks(
            onCardClick = { currentOnCardClick(it) },
            onCardLongClick = { card ->
                val person = card.payload as? ActorInfo
                val event = if (person != null) BaseEvent.OpenPersonMenu(person) else card.contextMenuEvent()
                event?.let(viewModel::onEvent)
            },
        )
    }

    // The favorites come from local storage, so there is no loading placeholder (as in Compose).
    XmlScreenContent(
        isLoading = false,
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
