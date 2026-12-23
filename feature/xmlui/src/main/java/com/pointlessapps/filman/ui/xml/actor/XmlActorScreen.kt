package com.pointlessapps.filman.ui.xml.actor

import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pointlessapps.filman.Route
import com.pointlessapps.filman.core.ui.R as UiR
import com.pointlessapps.filman.ui.actor.ActorEffect
import com.pointlessapps.filman.ui.actor.ActorEvent
import com.pointlessapps.filman.ui.actor.ActorViewModel
import com.pointlessapps.filman.ui.base.BaseEvent
import com.pointlessapps.filman.ui.components.TiwiOverlayMenu
import com.pointlessapps.filman.ui.core.CollectEffect
import com.pointlessapps.filman.ui.core.Event
import com.pointlessapps.filman.ui.core.LocalEventDispatcher
import com.pointlessapps.filman.ui.xml.R
import com.pointlessapps.filman.ui.xml.common.CardUi
import com.pointlessapps.filman.ui.xml.common.FocusReturnEffects
import com.pointlessapps.filman.ui.xml.common.ScreenCallbacks
import com.pointlessapps.filman.ui.xml.common.ScreenHandle
import com.pointlessapps.filman.ui.xml.common.XmlScreenContent
import com.pointlessapps.filman.ui.xml.common.contextMenuEvent
import com.pointlessapps.filman.ui.xml.common.openDetailsEvent
import com.pointlessapps.filman.ui.xml.common.push
import com.pointlessapps.filman.ui.xml.common.rememberFocusStack
import com.pointlessapps.filman.ui.xml.common.rememberScreenConfig
import org.koin.androidx.compose.koinViewModel

/** The actor screen, on the same view model. */
@Composable
fun XmlActorScreen(
    actorUrl: String,
    onNavigateTo: (Route) -> Unit,
    contentFocusRequester: FocusRequester,
    paddingValues: PaddingValues,
    viewModel: ActorViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val handle = remember { ScreenHandle() }
    val focusStack = rememberFocusStack()
    val scrollMemory = rememberSaveable(actorUrl) { Bundle() }
    val config = rememberScreenConfig(paddingValues)
    // Keyed by the URL, not the loaded name: the remembered callbacks below write to this state, and
    // a key that changes once the details load would leave them writing to a discarded one.
    var descriptionExpanded by rememberSaveable(actorUrl) { mutableStateOf(false) }
    var isAtTop by remember { mutableStateOf(true) }

    LaunchedEffect(actorUrl) {
        viewModel.onEvent(ActorEvent.LoadDetails(actorUrl))
    }

    val currentState by rememberUpdatedState(state)
    val eventDispatcher = LocalEventDispatcher.current
    LaunchedEffect(eventDispatcher, actorUrl) {
        eventDispatcher.events.collect { event ->
            if (event is Event.ReloadData && currentState.shared.errorMessage != null) {
                viewModel.onEvent(ActorEvent.LoadDetails(actorUrl))
            }
        }
    }

    CollectEffect(viewModel.effect) { effect ->
        when (effect) {
            is ActorEffect.NavigateToAuth -> onNavigateTo(Route.Login())
            is ActorEffect.NavigateToDetails -> onNavigateTo(Route.Details(effect.request))
        }
    }

    FocusReturnEffects(
        isLoading = state.isLoading,
        isMenuOpen = false,
        focusStack = focusStack,
        handle = handle,
        onNothingToRestore = { handle.view?.focusFirst() },
    )

    // Back while scrolled down returns to the actor header first, like the Compose screen.
    BackHandler(enabled = !isAtTop) {
        handle.view?.let { view ->
            view.scrollToTop()
            view.focusFirstItem()
        }
    }

    val context = LocalContext.current
    val items = remember(state, descriptionExpanded, config, context) {
        buildActorItems(
            ActorInput(
                hasError = state.errorMessage != null,
                actorDetails = state.actorDetails,
                descriptionExpanded = descriptionExpanded,
                moviesSections = state.moviesSections,
                sectionTitles = state.moviesSections.map { context.getString(it.title) },
                isLoadingNextPage = state.isLoadingNextPage,
                progressMap = state.shared.progressMap,
                topPaddingPx = config.topPaddingPx,
                tvShowsBadge = context.getString(UiR.string.common_results_tv_shows),
                isFollowed = state.isFollowed,
            ),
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
            onRetry = { viewModel.onEvent(ActorEvent.LoadDetails(actorUrl)) },
            onFollowToggle = { viewModel.onEvent(ActorEvent.ToggleFollow) },
            onDescriptionToggle = { descriptionExpanded = it },
            onLoadNextPage = { viewModel.onEvent(ActorEvent.LoadNextPage) },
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
        onAtTopChanged = { isAtTop = it },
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
