package com.pointlessapps.filman.ui.xml.details

import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.ViewTreeObserver
import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.recyclerview.widget.RecyclerView
import androidx.tv.material3.MaterialTheme
import com.pointlessapps.filman.Route
import com.pointlessapps.filman.core.ui.R as UiR
import com.pointlessapps.filman.data.local.ProgressManager.Companion.MARK_AS_WATCHED_PROGRESS_THRESHOLD
import com.pointlessapps.filman.data.model.ActorInfo
import com.pointlessapps.filman.data.model.DetailsRequest
import com.pointlessapps.filman.data.model.EpisodeItem
import com.pointlessapps.filman.data.model.FilterOption
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.ui.base.BaseEvent
import com.pointlessapps.filman.ui.base.ContextMenuOption
import com.pointlessapps.filman.ui.components.TiwiOverlayMenu
import com.pointlessapps.filman.ui.components.TiwiToast
import com.pointlessapps.filman.ui.components.trailer.HIDDEN_TRAILER_ALPHA
import com.pointlessapps.filman.ui.components.trailer.HeroTrailer
import com.pointlessapps.filman.ui.components.trailer.HeroTrailerEvent
import com.pointlessapps.filman.ui.components.trailer.HeroTrailerState
import com.pointlessapps.filman.ui.components.trailer.TrailerLayer
import com.pointlessapps.filman.ui.components.trailer.fadeToBlackAtBottom
import com.pointlessapps.filman.ui.core.CollectEffect
import com.pointlessapps.filman.ui.core.Event
import com.pointlessapps.filman.ui.core.LocalEventDispatcher
import com.pointlessapps.filman.ui.core.SectionFocusRestorationId.FEATURED
import com.pointlessapps.filman.ui.details.MovieDetailsEffect
import com.pointlessapps.filman.ui.details.MovieDetailsEvent
import com.pointlessapps.filman.ui.details.MovieDetailsViewModel
import com.pointlessapps.filman.ui.details.shouldInterceptBack
import com.pointlessapps.filman.ui.details.watchButtonState
import com.pointlessapps.filman.ui.theme.spacing
import com.pointlessapps.filman.ui.xml.R
import com.pointlessapps.filman.ui.xml.common.CardSource
import com.pointlessapps.filman.ui.xml.common.CardUi
import com.pointlessapps.filman.ui.xml.common.ScreenCallbacks
import com.pointlessapps.filman.ui.xml.common.ScreenConfig
import com.pointlessapps.filman.ui.xml.common.ScreenRecyclerView
import com.pointlessapps.filman.ui.xml.common.ScreenHandle
import com.pointlessapps.filman.ui.xml.common.releaseBadge
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import kotlin.time.Duration.Companion.milliseconds

/**
 * The movie details screen. It reuses
 * [MovieDetailsViewModel], its state, events and effects unchanged. Only the content is a View
 * hierarchy; the overlay context menu and the toast are Compose.
 */
@Composable
fun XmlMovieDetailsScreen(
    request: DetailsRequest,
    autoPlay: Boolean = false,
    episodeUrl: String? = null,
    /** This page replaced another random title (the "next random" button). */
    openedByNextRandom: Boolean = false,
    onNavigateTo: (Route?) -> Unit,
    contentFocusRequester: FocusRequester,
    navigationFocusRequester: FocusRequester,
    paddingValues: PaddingValues,
    viewModel: MovieDetailsViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var lastFocusedItemIds by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val coroutineScope = rememberCoroutineScope()
    val context = LocalContext.current
    val density = LocalDensity.current
    val handle = remember { ScreenHandle() }
    // Vertical and row scroll positions, kept while the screen is in the back stack so returning
    // to it opens at the same place instead of loading at the top and jumping to the focused item.
    val scrollMemory = rememberSaveable(request) { Bundle() }
    var isPosterSectionVisible by remember { mutableStateOf(true) }
    var descriptionExpanded by rememberSaveable(request) { mutableStateOf(false) }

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
    // This screen stays composed while it fades out, and even a paused trailer holds a hardware
    // decoder, which a low-end TV needs for the film itself.
    var trailerReleased by remember { mutableStateOf(false) }
    CollectEffect(viewModel.effect) { effect ->
        if (effect is MovieDetailsEffect.NavigateToPlayer) trailerReleased = true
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

            is MovieDetailsEffect.NavigateToDetails -> onNavigateTo(
                Route.Details(effect.request, replaceCurrentRoute = effect.replaceCurrent),
            )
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
                    val restored = handle.view?.restoreFocus(lastFocusedItemIds.last()) == true
                    if (!restored) handle.view?.focusFirst()
                    lastFocusedItemIds = lastFocusedItemIds.dropLast(1)
                } else {
                    handle.view?.focusFirst()
                }
            }
        }
        onPauseOrDispose { }
    }

    BackHandler(shouldInterceptBack(state.isLoading, isPosterSectionVisible)) {
        handle.view?.scrollToHero()
    }

    val resources = context.resources
    val texts = remember(resources) {
        DetailsTexts(
            watchNow = resources.getString(UiR.string.details_watch_now),
            unavailable = resources.getString(UiR.string.details_unavailable),
            loading = resources.getString(UiR.string.common_loading),
            watchAgain = resources.getString(UiR.string.details_watch_again),
            continueWatching = resources.getString(UiR.string.details_continue),
            watchNextEpisode = { s, e -> resources.getString(UiR.string.details_watch_next_episode, s, e) },
            continueEpisode = { s, e -> resources.getString(UiR.string.details_continue_episode, s, e) },
            season = { resources.getString(UiR.string.details_season_number, it) },
            collection = resources.getString(UiR.string.details_collection),
            recommended = resources.getString(UiR.string.details_recommended),
            similar = resources.getString(UiR.string.details_similar),
            themes = resources.getString(UiR.string.details_themes),
            castAndCrew = { resources.getString(UiR.string.details_cast_and_crew, it) },
            roleDirector = resources.getString(UiR.string.details_role_director),
            roleWriter = resources.getString(UiR.string.details_role_writer),
            roleCast = resources.getString(UiR.string.common_cast),
            becauseWatched = resources.getString(UiR.string.details_because_watched),
            knownFor = { resources.getString(UiR.string.details_known_for, it) },
            sameDirector = { resources.getString(UiR.string.details_same_director, it) },
            collectionTitle = { resources.getString(UiR.string.common_collection_title, it) },
            titlesCount = { resources.getQuantityString(UiR.plurals.common_titles_count, it, it) },
            didYouLikeTitle = resources.getString(UiR.string.home_prompt_did_you_like_title),
            likeIt = resources.getString(UiR.string.home_prompt_like_it),
            dontRecommend = resources.getString(UiR.string.common_dont_recommend),
            surpriseTitle = resources.getString(UiR.string.details_surprise_title),
            surpriseDescription = resources.getString(UiR.string.details_surprise_desc),
            surpriseButton = resources.getString(UiR.string.home_prompt_surprise_button),
            nextRandom = resources.getString(UiR.string.details_next_random),
            releaseBadge = { info -> info.status().let { resources.releaseBadge(it, info.dateOf(it)) } },
        )
    }
    val config = remember(paddingValues, density) {
        with(density) {
            ScreenConfig(
                topPaddingPx = paddingValues.calculateTopPadding().roundToPx(),
                bottomPaddingPx = paddingValues.calculateBottomPadding().roundToPx(),
                screenHeightPx = resources.displayMetrics.heightPixels,
            )
        }
    }
    val items = remember(state, texts, descriptionExpanded) {
        buildDetailsItems(state, texts, descriptionExpanded, focusNextRandom = openedByNextRandom)
    }

    // Muted trailer drawn behind the list, lined up with the hero. It starts after a few seconds
    // without a key press while the hero has the focus; see HeroTrailer for the rules.
    val heroTrailer = state.heroTrailer
    val trailerKey = state.mediaDetails?.baseItem?.url to heroTrailer?.streamUrl
    var trailer by remember(trailerKey) { mutableStateOf(HeroTrailerState()) }
    var trailerRendered by remember(trailerKey) { mutableStateOf(false) }
    var lastKeyAt by remember(trailerKey) { mutableLongStateOf(0L) }
    var heroFocused by remember { mutableStateOf(false) }
    var heroBounds by remember { mutableStateOf<IntRect?>(null) }
    LaunchedEffect(heroTrailer, heroFocused, descriptionExpanded, lastKeyAt) {
        if (heroTrailer == null || !heroFocused || descriptionExpanded) return@LaunchedEffect
        delay(HeroTrailer.IDLE_MS)
        trailer = HeroTrailer.reduce(trailer, HeroTrailerEvent.Idle)
    }
    val showTrailer = !trailerReleased && heroTrailer != null && trailer.isActive && heroBounds != null
    val videoShown = showTrailer && trailerRendered
    LaunchedEffect(videoShown, trailer.chromeHidden) {
        handle.view?.heroHolder()?.setTrailerMode(videoShown, trailer.chromeHidden)
    }
    val onHeroFocus by rememberUpdatedState<(Boolean) -> Unit> { focused ->
        if (focused != heroFocused) {
            if (!focused) trailer = HeroTrailer.reduce(trailer, HeroTrailerEvent.FocusLost)
            heroFocused = focused
        }
    }
    val onListKey by rememberUpdatedState<(KeyEvent) -> Boolean> { event ->
        val hidden = videoShown && trailer.chromeHidden
        lastKeyAt = SystemClock.elapsedRealtime()
        trailer = HeroTrailer.reduce(trailer, HeroTrailerEvent.KeyPressed)
        // The buttons are invisible, so a confirm press only brings them back.
        hidden && event.keyCode in CONFIRM_KEY_CODES
    }
    val onHeroLayout by rememberUpdatedState<(ScreenRecyclerView) -> Unit> { view ->
        val holder = view.heroHolder()
        heroBounds = holder?.itemView?.let { IntRect(it.left, it.top, it.right, it.bottom) }
        // A recreated holder starts with the backdrop shown.
        holder?.setTrailerMode(videoShown, trailer.chromeHidden)
    }

    val watchPrefix = "${FEATURED.prefix}watch_button"
    val currentOnCardClick by rememberUpdatedState<(CardUi) -> Unit> { card ->
        lastFocusedItemIds = lastFocusedItemIds + card.focusKey
        when (card.source) {
            CardSource.EPISODE -> viewModel.onEvent(MovieDetailsEvent.PlayItem((card.payload as EpisodeItem).url))
            CardSource.DETAILS_MOVIE_ROW -> (card.payload as MovieItem).let {
                viewModel.onEvent(BaseEvent.OpenMovieDetails(url = it.url, request = it.detailsRequest))
            }

            CardSource.COLLECTION -> (card.payload as MovieItem).let {
                onNavigateTo(Route.Collection(url = it.url, title = card.title))
            }

            CardSource.ACTOR -> viewModel.onEvent(MovieDetailsEvent.OpenActorDetails((card.payload as ActorInfo).url))
            CardSource.THEME -> (card.payload as FilterOption).let { theme ->
                theme.id.toIntOrNull()?.let { keywordId ->
                    onNavigateTo(
                        Route.Theme(
                            keywordId = keywordId,
                            label = theme.label,
                            excludeUrl = state.mediaDetails?.baseItem?.url.orEmpty(),
                            isTvShow = state.mediaDetails?.baseItem?.isTvShow == true,
                        ),
                    )
                }
            }

            else -> Unit
        }
    }
    val currentOnCardLongClick by rememberUpdatedState<(CardUi) -> Unit> { card ->
        val progressMap = state.shared.progressMap
        when (card.source) {
            CardSource.EPISODE -> {
                val item = card.payload as EpisodeItem
                val isWatched = (progressMap[item.url] ?: 0f) >= MARK_AS_WATCHED_PROGRESS_THRESHOLD
                val watchOptions = if (isWatched) {
                    setOf(ContextMenuOption.MARK_AS_NOT_WATCHED)
                } else {
                    setOf(ContextMenuOption.MARK_AS_WATCHED, ContextMenuOption.MARK_PREVIOUS_AS_WATCHED)
                }
                viewModel.onEvent(
                    BaseEvent.OpenContextMenu(
                        MovieItem(
                            url = item.url,
                            titlePl = item.titlePl,
                            posterUrl = state.mediaDetails?.baseItem?.posterUrl.orEmpty(),
                            seriesUrl = state.mediaDetails?.baseItem?.url.orEmpty(),
                            seasonNumber = item.season,
                            episodeNumber = item.episode,
                            nextEpisodeUrl = item.nextEpisodeUrl,
                        ),
                        watchOptions,
                        true,
                    ),
                )
            }

            CardSource.DETAILS_MOVIE_ROW -> (card.payload as MovieItem).let { movie ->
                val isWatched = (progressMap[movie.url] ?: 0f) >= MARK_AS_WATCHED_PROGRESS_THRESHOLD
                val watchOption = if (isWatched) {
                    ContextMenuOption.MARK_AS_NOT_WATCHED
                } else {
                    ContextMenuOption.MARK_AS_WATCHED
                }
                viewModel.onEvent(
                    BaseEvent.OpenContextMenu(
                        movie,
                        setOf(
                            watchOption,
                            ContextMenuOption.FAVORITES,
                            ContextMenuOption.WATCHLIST,
                            ContextMenuOption.DONT_RECOMMEND,
                        ),
                        true,
                    ),
                )
            }

            CardSource.ACTOR -> viewModel.onEvent(BaseEvent.OpenPersonMenu(card.payload as ActorInfo))
            else -> Unit
        }
    }
    val currentOnWatch by rememberUpdatedState {
        lastFocusedItemIds = lastFocusedItemIds + watchPrefix
        viewModel.onEvent(MovieDetailsEvent.PlayItem(currentState.watchButtonState.url))
    }
    val currentOnMore by rememberUpdatedState {
        currentState.mediaDetails?.baseItem?.let { item ->
            val isWatched = (currentState.shared.progressMap[item.url] ?: 0f) >= MARK_AS_WATCHED_PROGRESS_THRESHOLD
            val watchOption = if (isWatched) {
                ContextMenuOption.MARK_AS_NOT_WATCHED
            } else {
                ContextMenuOption.MARK_AS_WATCHED
            }
            val isTvShow = item.isTvShow || item.seasons != null
            val options = buildSet {
                add(watchOption)
                add(ContextMenuOption.FAVORITES)
                add(ContextMenuOption.WATCHLIST)
                add(ContextMenuOption.DONT_RECOMMEND)
                if (!isTvShow) add(ContextMenuOption.WATCH_ON_YOUTUBE)
            }
            viewModel.onEvent(BaseEvent.OpenContextMenu(item, options, false))
        }
    }
    val callbacks = remember {
        ScreenCallbacks(
            onCardClick = { currentOnCardClick(it) },
            onCardLongClick = { currentOnCardLongClick(it) },
            onRetry = { viewModel.onEvent(MovieDetailsEvent.LoadDetails(request)) },
            onWatchClick = { currentOnWatch() },
            onTrailerClick = {
                viewModel.onEvent(MovieDetailsEvent.WatchTrailer(currentState.trailerUrl.orEmpty()))
            },
            onMoreOptionsClick = { currentOnMore() },
            onNextRandomClick = { viewModel.onEvent(MovieDetailsEvent.PickNextRandom) },
            onDescriptionToggle = { descriptionExpanded = it },
            onPromptPrimary = { item ->
                when (item.id) {
                    DETAILS_RATE_PROMPT_ID -> viewModel.onEvent(MovieDetailsEvent.RatePrimary)
                    DETAILS_SURPRISE_PROMPT_ID -> viewModel.onEvent(MovieDetailsEvent.PickSimilar)
                }
            },
            onPromptSecondary = { item ->
                if (item.id == DETAILS_RATE_PROMPT_ID) viewModel.onEvent(MovieDetailsEvent.RateSecondary)
            },
            onPromptDismiss = { item ->
                when (item.id) {
                    DETAILS_RATE_PROMPT_ID -> viewModel.onEvent(MovieDetailsEvent.RateDismiss)
                    DETAILS_SURPRISE_PROMPT_ID -> viewModel.onEvent(MovieDetailsEvent.DismissSurprise)
                }
            },
        )
    }

    Box(modifier = Modifier.fillMaxSize()) {
        val bounds = heroBounds
        if (showTrailer && heroTrailer != null && bounds != null && !state.isLoading) {
            key(heroTrailer.streamUrl) {
                val trailerAlpha by animateFloatAsState(
                    targetValue = when {
                        !trailerRendered -> HIDDEN_TRAILER_ALPHA
                        trailer.chromeHidden -> 1f
                        else -> 0.6f
                    },
                    animationSpec = tween(800),
                    label = "Hero trailer alpha",
                )
                TrailerLayer(
                    streamUrl = heroTrailer.streamUrl,
                    playing = trailer.phase == HeroTrailerState.Phase.Playing,
                    onFirstFrame = { trailerRendered = true },
                    onEnded = { trailer = HeroTrailer.reduce(trailer, HeroTrailerEvent.Ended) },
                    modifier = Modifier
                        .offset { IntOffset(bounds.left, bounds.top) }
                        .size(
                            width = with(density) { bounds.width.toDp() },
                            height = with(density) { bounds.height.toDp() },
                        )
                        .alpha(trailerAlpha)
                        .fadeToBlackAtBottom(),
                )
            }
        }

        Crossfade(targetState = state.isLoading) { isLoading ->
            if (isLoading) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { LayoutInflater.from(it).inflate(R.layout.item_skeleton_details, null) },
                )
            } else {
                AndroidView(
                    modifier = Modifier
                        .fillMaxSize()
                        .focusRequester(contentFocusRequester),
                    factory = { ctx ->
                        ScreenRecyclerView(ctx, callbacks, config).also { view ->
                            view.preferHeroFocus = true
                            view.restoreState(scrollMemory)
                            view.addOnScrollListener(
                                object : RecyclerView.OnScrollListener() {
                                    override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                                        isPosterSectionVisible = view.isAtTop()
                                        onHeroLayout(view)
                                    }
                                },
                            )
                            view.onKeyDown = { onListKey(it) }
                            view.focusNavigationBar = { navigationFocusRequester.requestFocus() }
                            val focusListener = ViewTreeObserver.OnGlobalFocusChangeListener { _, _ ->
                                onHeroFocus(view.isHeroFocused())
                            }
                            val layoutListener = ViewTreeObserver.OnGlobalLayoutListener {
                                // A restored scroll position never calls onScrolled.
                                isPosterSectionVisible = view.isAtTop()
                                onHeroLayout(view)
                            }
                            view.viewTreeObserver.addOnGlobalFocusChangeListener(focusListener)
                            view.viewTreeObserver.addOnGlobalLayoutListener(layoutListener)
                            view.tag = focusListener to layoutListener
                            handle.view = view
                        }
                    },
                    update = { it.submit(items) },
                    onRelease = {
                        it.saveState(scrollMemory)
                        @Suppress("UNCHECKED_CAST")
                        (it.tag as? Pair<ViewTreeObserver.OnGlobalFocusChangeListener, ViewTreeObserver.OnGlobalLayoutListener>)
                            ?.let { (focus, layout) ->
                                it.viewTreeObserver.removeOnGlobalFocusChangeListener(focus)
                                it.viewTreeObserver.removeOnGlobalLayoutListener(layout)
                            }
                        it.onKeyDown = null
                        it.focusNavigationBar = null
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

        toastMessage?.let { message ->
            TiwiToast(
                message = message,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = MaterialTheme.spacing.large),
                onDismiss = { toastMessage = null },
            )
        }
    }
}


private val CONFIRM_KEY_CODES = setOf(
    KeyEvent.KEYCODE_DPAD_CENTER,
    KeyEvent.KEYCODE_ENTER,
    KeyEvent.KEYCODE_NUMPAD_ENTER,
)
