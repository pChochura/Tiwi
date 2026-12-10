package com.pointlessapps.filman.ui.details

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import com.pointlessapps.filman.Route
import com.pointlessapps.filman.data.model.DetailsRequest
import com.pointlessapps.filman.ui.base.BaseEvent
import com.pointlessapps.filman.ui.components.DetailsSkeleton
import com.pointlessapps.filman.ui.components.TiwiOverlayMenu
import com.pointlessapps.filman.ui.components.TiwiToast
import com.pointlessapps.filman.ui.components.sections.THEME_CARD_FOCUS_PREFIX
import com.pointlessapps.filman.ui.core.CollectEffect
import com.pointlessapps.filman.ui.core.Event
import com.pointlessapps.filman.ui.core.FocusRestorationState
import com.pointlessapps.filman.ui.core.LocalEventDispatcher
import com.pointlessapps.filman.ui.theme.spacing
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import kotlin.time.Duration.Companion.milliseconds

@Composable
fun MovieDetailsScreen(
    request: DetailsRequest,
    autoPlay: Boolean = false,
    episodeUrl: String? = null,
    onNavigateTo: (Route?) -> Unit,
    contentFocusRequester: FocusRequester,
    paddingValues: PaddingValues,
    viewModel: MovieDetailsViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val returnFocusRequester = remember { FocusRequester() }
    var lastFocusedItemIds by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val coroutineScope = rememberCoroutineScope()
    val context = LocalContext.current
    val listState = rememberLazyGridState()

    LaunchedEffect(request) {
        viewModel.onEvent(MovieDetailsEvent.LoadDetails(request))
    }

    val currentState by rememberUpdatedState(state)
    val eventDispatcher = LocalEventDispatcher.current
    LaunchedEffect(eventDispatcher, request) {
        eventDispatcher.events.collect { event ->
            if (event is Event.ReloadData && currentState.shared.errorMessage != null) {
                viewModel.onEvent(MovieDetailsEvent.LoadDetails(request))
            }
        }
    }

    var toastMessage by remember { mutableStateOf<String?>(null) }
    CollectEffect(viewModel.effect) { effect ->
        when (effect) {
            is MovieDetailsEffect.NavigateToAuth -> onNavigateTo(Route.Login())
            is MovieDetailsEffect.NavigateBack -> onNavigateTo(null)
            is MovieDetailsEffect.NavigateToPlayer -> onNavigateTo(
                Route.Player(
                    url = effect.url,
                    title = effect.title,
                    description = effect.description,
                    isTrailer = effect.isTrailer,
                    year = effect.year,
                    titleEn = effect.titleEn,
                ),
            )

            is MovieDetailsEffect.NavigateToDetails -> onNavigateTo(Route.Details(effect.request))
            is MovieDetailsEffect.NavigateToActor -> onNavigateTo(Route.Actor(effect.url))
            is MovieDetailsEffect.ShowToast -> toastMessage = effect.message.asString(context)
        }
    }

    var hasAutoPlayed by rememberSaveable(request, episodeUrl) { mutableStateOf(false) }

    LaunchedEffect(state.isLoading, state.mediaDetails, state.watchButtonState) {
        if (autoPlay && !hasAutoPlayed && !state.isLoading && state.mediaDetails != null) {
            val url = episodeUrl ?: state.watchButtonState.url
            if (url.isNotEmpty()) {
                hasAutoPlayed = true
                viewModel.onEvent(MovieDetailsEvent.PlayItem(url))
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
                } else {
                    runCatching { contentFocusRequester.requestFocus() }
                }
            }
        }

        onPauseOrDispose { }
    }

    val isPosterSectionVisible by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex == 0 &&
                    listState.firstVisibleItemScrollOffset < 50
        }
    }
    BackHandler(shouldInterceptBack(state.isLoading, isPosterSectionVisible)) {
        coroutineScope.launch {
            if (listState.firstVisibleItemIndex > 0) {
                listState.scrollToItem(1)
            }
            listState.animateScrollToItem(0)
            runCatching { contentFocusRequester.requestFocus() }
        }
    }



    Box(modifier = Modifier.fillMaxSize()) {
        Crossfade(
            targetState = state.isLoading,
        ) { isLoading ->
            if (isLoading) {
                DetailsSkeleton()
            } else {
                MovieDetailsContent(
                    state = state,
                    listState = listState,
                    contentFocusRequester = contentFocusRequester,
                    paddingValues = paddingValues,
                    onMovieClicked = { sectionPrefix, movieItem ->
                        lastFocusedItemIds = lastFocusedItemIds + "$sectionPrefix${movieItem.url}"
                        viewModel.onEvent(
                            BaseEvent.OpenMovieDetails(
                                url = movieItem.url,
                                request = movieItem.detailsRequest,
                            ),
                        )
                    },
                    onPlayItem = { sectionPrefix, url ->
                        lastFocusedItemIds = lastFocusedItemIds + "$sectionPrefix$url"
                        viewModel.onEvent(MovieDetailsEvent.PlayItem(url))
                    },
                    onActorClicked = { sectionPrefix, url ->
                        lastFocusedItemIds = lastFocusedItemIds + "$sectionPrefix$url"
                        viewModel.onEvent(MovieDetailsEvent.OpenActorDetails(url))
                    },
                    onThemeClicked = { theme ->
                        val genreId = theme.id.toIntOrNull()
                        if (genreId != null) {
                            lastFocusedItemIds = lastFocusedItemIds + "$THEME_CARD_FOCUS_PREFIX${theme.id}"
                            onNavigateTo(
                                Route.Theme(
                                    keywordId = genreId,
                                    label = theme.label,
                                    excludeUrl = state.mediaDetails?.baseItem?.url.orEmpty(),
                                    isTvShow = state.mediaDetails?.baseItem?.isTvShow == true,
                                ),
                            )
                        }
                    },
                    onOpenContextMenu = { movie, options, useQuickActions ->
                        viewModel.onEvent(BaseEvent.OpenContextMenu(movie, options, useQuickActions))
                    },
                    onWatchClicked = { sectionPrefix, url ->
                        lastFocusedItemIds = lastFocusedItemIds + "${sectionPrefix}watch_button"
                        viewModel.onEvent(MovieDetailsEvent.PlayItem(url))
                    },
                    onWatchTrailerClicked = { url ->
                        viewModel.onEvent(MovieDetailsEvent.WatchTrailer(url))
                    },
                    focusRestorationState =
                        FocusRestorationState(
                            focusRequester = returnFocusRequester,
                            lastFocusedItemKeys = lastFocusedItemIds,
                        ),
                    onRefresh = { viewModel.onEvent(MovieDetailsEvent.LoadDetails(request)) },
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

        toastMessage?.let { message ->
            TiwiToast(
                message = message,
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = MaterialTheme.spacing.large),
                onDismiss = { toastMessage = null },
            )
        }
    }
}

