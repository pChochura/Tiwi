package com.pointlessapps.filman.ui.discover

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope.SlideDirection
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import com.pointlessapps.filman.Route
import com.pointlessapps.filman.core.ui.R
import com.pointlessapps.filman.data.home.DiscoverItem
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.ui.base.BaseEvent
import com.pointlessapps.filman.ui.base.TiwiEvent
import com.pointlessapps.filman.ui.components.TiwiButton
import com.pointlessapps.filman.ui.components.TiwiIconButton
import com.pointlessapps.filman.ui.components.sections.PosterSectionMetaInfo
import com.pointlessapps.filman.ui.components.trailer.HIDDEN_TRAILER_ALPHA
import com.pointlessapps.filman.ui.components.trailer.TrailerLayer
import com.pointlessapps.filman.ui.core.CollectEffect
import com.pointlessapps.filman.ui.core.LocalInteractionReset
import com.pointlessapps.filman.ui.core.LocalIsPlaying
import com.pointlessapps.filman.ui.theme.spacing
import kotlinx.coroutines.delay
import org.koin.androidx.compose.koinViewModel
import kotlin.time.Duration.Companion.minutes

/**
 * Fullscreen trailers of titles picked for the user. Up and down change the title, left and right
 * move between its buttons. While a trailer plays, everything but the title fades away until the
 * next key press; the next title starts when a trailer ends.
 */
@Composable
fun DiscoverScreen(
    onNavigateTo: (Route?) -> Unit,
    viewModel: DiscoverViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    CollectEffect(viewModel.effect) { effect ->
        when (effect) {
            is DiscoverEffect.NavigateToAuth -> onNavigateTo(Route.Login())
            is DiscoverEffect.NavigateToDetails -> onNavigateTo(Route.Details(effect.request, effect.autoplay))
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        val item = state.current
        when {
            item != null -> DiscoverFeedContent(state, item, viewModel::onEvent)
            state.loadFailed -> LoadFailed(onRetry = { viewModel.onEvent(DiscoverEvent.Retry) })
            else -> CircularProgressIndicator(color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

@Composable
private fun DiscoverFeedContent(
    state: DiscoverState,
    item: DiscoverItem,
    onEvent: (TiwiEvent) -> Unit,
) {
    val url = item.movie.url
    var rendered by remember(url) { mutableStateOf(false) }
    var ended by remember(url) { mutableStateOf(false) }
    val playing = rendered && !ended && state.trailers[url] is TrailerState.Ready

    // Counts key presses, so each one restarts the timer below.
    var interactions by remember { mutableIntStateOf(0) }
    var idle by remember { mutableStateOf(false) }
    LaunchedEffect(url, playing, interactions) {
        idle = false
        delay(CHROME_MS)
        idle = true
    }
    val chromeVisible = !(playing && idle)
    val chromeAlpha by animateFloatAsState(
        targetValue = if (chromeVisible) 1f else 0f,
        animationSpec = tween(FADE_MS),
        label = "Controls alpha",
    )

    // A playing trailer holds the screensaver back.
    val isPlayingLocal = LocalIsPlaying.current
    LaunchedEffect(playing) { isPlayingLocal.value = playing }
    DisposableEffect(Unit) {
        onDispose { isPlayingLocal.value = false }
    }

    // Trailers that followed each other without a key press. The feed stops when nobody watches.
    var unattended by remember { mutableIntStateOf(0) }
    val resetInteraction = LocalInteractionReset.current
    val onEnded = {
        ended = true
        if (unattended < MAX_UNATTENDED) {
            unattended++
            onEvent(DiscoverEvent.Next)
        } else {
            // Starts the countdown to the screensaver.
            resetInteraction()
        }
    }

    // The key whose press only brought the buttons back.
    var revealingKey by remember { mutableStateOf<Key?>(null) }
    val primaryFocusRequester = remember { FocusRequester() }
    // Movies and series have different buttons, so a new title starts at its first one.
    LaunchedEffect(url) { runCatching { primaryFocusRequester.requestFocus() } }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onPreviewKeyEvent { event ->
                val isDown = event.type == KeyEventType.KeyDown
                val wasHidden = !chromeVisible
                if (isDown && event.key != Key.Back) {
                    interactions++
                    unattended = 0
                }
                when (event.key) {
                    Key.DirectionUp, Key.DirectionDown -> {
                        // One title per press: a held key would rush through the feed.
                        if (isDown && event.nativeKeyEvent.repeatCount == 0) {
                            onEvent(if (event.key == Key.DirectionUp) DiscoverEvent.Previous else DiscoverEvent.Next)
                        }
                        true
                    }
                    // While the buttons are invisible a press only brings them back. The whole
                    // press is swallowed, because a button clicks on the key up alone.
                    in ACTION_KEYS -> {
                        if (isDown && event.nativeKeyEvent.repeatCount == 0) revealingKey = event.key.takeIf { wasHidden }
                        event.key == revealingKey
                    }
                    else -> false
                }
            },
    ) {
        AnimatedContent(
            targetState = state.index to item,
            modifier = Modifier.fillMaxSize(),
            contentKey = { it.second.movie.url },
            transitionSpec = {
                val direction = if (targetState.first < initialState.first) SlideDirection.Down else SlideDirection.Up
                slideIntoContainer(direction, tween(SLIDE_MS)) togetherWith slideOutOfContainer(direction, tween(SLIDE_MS))
            },
            label = "Trailer page",
        ) { (_, shown) ->
            val isCurrent = shown.movie.url == url
            TrailerPage(
                movie = shown.movie,
                trailer = state.trailers[shown.movie.url],
                isCurrent = isCurrent,
                onRendered = { if (isCurrent) rendered = true },
                onEnded = { if (isCurrent) onEnded() },
                onFailed = { position ->
                    if (isCurrent) rendered = false
                    onEvent(DiscoverEvent.TrailerFailed(shown.movie.url, position))
                },
            )
        }

        Box(
            Modifier
                .fillMaxSize()
                .drawBehind {
                    drawRect(TITLE_SCRIM)
                    drawRect(DETAILS_SCRIM, alpha = chromeAlpha)
                },
        )

        if (state.index > 0) {
            FeedArrow(R.drawable.ic_arrow_up, Modifier.align(Alignment.TopCenter).alpha(chromeAlpha))
        }
        if (state.index < state.items.lastIndex) {
            FeedArrow(R.drawable.ic_arrow_down, Modifier.align(Alignment.BottomCenter).alpha(chromeAlpha))
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(MaterialTheme.spacing.extraLarge),
        ) {
            AnimatedContent(
                targetState = item,
                contentKey = { it.movie.url },
                transitionSpec = { fadeIn(tween(SLIDE_MS)) togetherWith fadeOut(tween(SLIDE_MS / 2)) },
                label = "Trailer details",
            ) { shown ->
                TitleDetails(
                    item = shown,
                    titleOnly = !chromeVisible,
                    trailerUnavailable = state.trailers[shown.movie.url] == TrailerState.Unavailable,
                    modifier = Modifier.fillMaxWidth(0.55f),
                )
            }
            Actions(
                movie = item.movie,
                isInWatchlist = url in state.watchlistUrls,
                isFavorite = url in state.favoriteUrls,
                visible = chromeVisible,
                primaryFocusRequester = primaryFocusRequester,
                onEvent = onEvent,
                // Still focusable while hidden, so the remote keeps working.
                modifier = Modifier
                    .padding(top = MaterialTheme.spacing.large)
                    .alpha(chromeAlpha),
            )
        }
    }
}

/** The backdrop, replaced by the trailer once that shows frames. */
@Composable
private fun TrailerPage(
    movie: MovieItem,
    trailer: TrailerState?,
    isCurrent: Boolean,
    onRendered: () -> Unit,
    onEnded: () -> Unit,
    onFailed: (positionMs: Long) -> Unit,
) {
    // The player starts after the slide, so two of them never compete for the decoder of a TV box
    // and pages the user only passes start none.
    var settled by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(SLIDE_MS.toLong())
        settled = true
    }
    Box(Modifier.fillMaxSize()) {
        AsyncImage(
            modifier = Modifier.fillMaxSize(),
            model = movie.backgroundUrl,
            contentScale = ContentScale.Crop,
            contentDescription = null,
        )
        if (settled && trailer is TrailerState.Ready) {
            key(trailer) {
                var rendered by remember { mutableStateOf(false) }
                val alpha by animateFloatAsState(
                    targetValue = if (rendered) 1f else HIDDEN_TRAILER_ALPHA,
                    animationSpec = tween(FADE_MS),
                    label = "Trailer alpha",
                )
                TrailerLayer(
                    streamUrl = trailer.trailer.streamUrl,
                    audioUrl = trailer.trailer.audioUrl,
                    withSound = true,
                    startPositionMs = trailer.startPositionMs,
                    playing = isCurrent,
                    onFirstFrame = {
                        rendered = true
                        onRendered()
                    },
                    onEnded = onEnded,
                    onFailed = onFailed,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { this.alpha = alpha },
                )
            }
        } else if (isCurrent && trailer != TrailerState.Unavailable) {
            CircularProgressIndicator(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(MaterialTheme.spacing.extraLarge)
                    .size(28.dp),
                color = MaterialTheme.colorScheme.onSurface,
                strokeWidth = 3.dp,
            )
        }
    }
}

/** Logo or title and the details below it, which fold away with [titleOnly]. */
@Composable
private fun TitleDetails(
    item: DiscoverItem,
    titleOnly: Boolean,
    trailerUnavailable: Boolean,
    modifier: Modifier = Modifier,
) {
    val movie = item.movie
    Column(modifier = modifier) {
        if (!movie.logoUrl.isNullOrBlank()) {
            AsyncImage(
                model = movie.logoUrl,
                contentDescription = movie.titlePl,
                contentScale = ContentScale.Fit,
                alignment = Alignment.BottomStart,
                modifier = Modifier.heightIn(max = 88.dp),
            )
        } else {
            Text(
                text = movie.titlePl,
                style = MaterialTheme.typography.displaySmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        AnimatedVisibility(
            visible = !titleOnly,
            enter = fadeIn(tween(FADE_MS)) + expandVertically(tween(FADE_MS)),
            exit = fadeOut(tween(FADE_MS)) + shrinkVertically(tween(FADE_MS)),
        ) {
            Column(
                modifier = Modifier.padding(top = MaterialTheme.spacing.small),
                verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.small),
            ) {
                if (trailerUnavailable) {
                    Text(
                        text = stringResource(R.string.discover_trailer_unavailable),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                movie.certification?.takeIf { it.isNotBlank() }?.let { certification ->
                    Text(
                        text = certification,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .border(1.dp, MaterialTheme.colorScheme.onSurfaceVariant, RoundedCornerShape(4.dp))
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
                PosterSectionMetaInfo(
                    imdbRating = movie.tiwiRating ?: movie.imdbRating,
                    tiwiRating = null,
                    seasonsNumber = item.seasonsCount,
                    duration = item.runtimeMinutes?.minutes,
                    year = movie.year,
                    countries = emptyList(),
                    categories = item.genres,
                )
                if (movie.description.isNotBlank()) {
                    Text(
                        text = movie.description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun Actions(
    movie: MovieItem,
    isInWatchlist: Boolean,
    isFavorite: Boolean,
    visible: Boolean,
    primaryFocusRequester: FocusRequester,
    onEvent: (TiwiEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.small),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // A series opens its page to pick the episode.
        if (!movie.isTvShow) {
            ActionButton(
                text = R.string.common_watch_now,
                icon = R.drawable.ic_play,
                modifier = Modifier.focusRequester(primaryFocusRequester),
                onClick = { onEvent(BaseEvent.OpenMovieDetails(movie.url, autoplay = true, request = movie.detailsRequest)) },
            )
        }
        ActionButton(
            text = R.string.common_open_details,
            icon = R.drawable.ic_info,
            modifier = if (movie.isTvShow) Modifier.focusRequester(primaryFocusRequester) else Modifier,
            onClick = { onEvent(BaseEvent.OpenMovieDetails(movie.url, request = movie.detailsRequest)) },
        )
        ActionIconButton(
            icon = if (isInWatchlist) R.drawable.ic_bookmark else R.drawable.ic_bookmark_border,
            label = if (isInWatchlist) R.string.common_remove_from_watchlist else R.string.common_add_to_watchlist,
            showTooltip = visible,
            onClick = {
                onEvent(if (isInWatchlist) BaseEvent.RemoveFromWatchlist(movie.url) else BaseEvent.AddToWatchlist(movie))
            },
        )
        ActionIconButton(
            icon = if (isFavorite) R.drawable.ic_favorite else R.drawable.ic_favorite_empty,
            label = if (isFavorite) R.string.common_remove_from_favorites else R.string.common_add_to_favorites,
            showTooltip = visible,
            onClick = {
                onEvent(if (isFavorite) BaseEvent.RemoveFromFavorites(movie.url) else BaseEvent.AddToFavorites(movie))
            },
        )
        ActionIconButton(
            icon = R.drawable.ic_block,
            label = R.string.common_dont_recommend,
            showTooltip = visible,
            onClick = { onEvent(BaseEvent.DontRecommend(movie)) },
        )
    }
}

@Composable
private fun ActionButton(text: Int, @DrawableRes icon: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    TiwiButton(
        modifier = modifier,
        text = stringResource(text),
        iconRes = icon,
        onClick = onClick,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        focusedContainerColor = MaterialTheme.colorScheme.onBackground,
        focusedContentColor = MaterialTheme.colorScheme.surface,
    )
}

@Composable
private fun ActionIconButton(@DrawableRes icon: Int, label: Int, showTooltip: Boolean, onClick: () -> Unit) {
    TiwiIconButton(
        icon = icon,
        contentDescription = label,
        showTooltip = showTooltip,
        animateFocusPulse = showTooltip,
        onClick = onClick,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        focusedContainerColor = MaterialTheme.colorScheme.onBackground,
        focusedContentColor = MaterialTheme.colorScheme.surface,
    )
}

/** Hints at the up and down keys. */
@Composable
private fun FeedArrow(@DrawableRes icon: Int, modifier: Modifier = Modifier) {
    Icon(
        painter = painterResource(icon),
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
        modifier = modifier
            .padding(MaterialTheme.spacing.medium)
            .size(28.dp),
    )
}

@Composable
private fun LoadFailed(onRetry: () -> Unit) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.medium),
    ) {
        Text(
            text = stringResource(R.string.discover_load_failed),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        ActionButton(
            text = R.string.player_retry,
            icon = R.drawable.ic_replay,
            onClick = onRetry,
            modifier = Modifier.focusRequester(focusRequester),
        )
    }
}

private val ACTION_KEYS = setOf(
    Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.DirectionLeft, Key.DirectionRight,
)
private val TITLE_SCRIM = Brush.verticalGradient(
    0.65f to Color.Transparent,
    1f to Color.Black.copy(alpha = 0.6f),
)
private val DETAILS_SCRIM = Brush.linearGradient(
    0f to Color.Black.copy(alpha = 0.9f),
    0.3f to Color.Black.copy(alpha = 0.7f),
    0.65f to Color.Transparent,
    start = Offset(0f, Float.POSITIVE_INFINITY),
    end = Offset(Float.POSITIVE_INFINITY, 0f),
)
private const val SLIDE_MS = 450
private const val FADE_MS = 600

/** How long the details stay over a playing trailer after a key press. */
private const val CHROME_MS = 6_000L
private const val MAX_UNATTENDED = 10
