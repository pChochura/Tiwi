package com.pointlessapps.filman.ui.screensaver

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.layout.size
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.annotation.DrawableRes
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.rememberViewModelStoreOwner
import androidx.tv.material3.MaterialTheme
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.pointlessapps.filman.Route
import com.pointlessapps.filman.core.ui.R
import com.pointlessapps.filman.data.model.DetailsRequest
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.ui.components.TiwiButton
import com.pointlessapps.filman.ui.components.TiwiIconButton
import com.pointlessapps.filman.ui.components.TiwiToast
import com.pointlessapps.filman.ui.components.trailer.HIDDEN_TRAILER_ALPHA
import com.pointlessapps.filman.ui.components.trailer.ResolvedTrailer
import com.pointlessapps.filman.ui.components.trailer.TrailerLayer
import com.pointlessapps.filman.ui.core.gradientForeground
import com.pointlessapps.filman.ui.theme.spacing
import kotlinx.coroutines.delay
import org.koin.androidx.compose.koinViewModel
import kotlin.random.Random

@Composable
fun ScreensaverScreen(
    onDismiss: () -> Unit,
    slideDuration: Long = 10_000L,
    onNavigateTo: ((Route) -> Unit)? = null,
    // Scoped to this opening, not to the activity: a new one gets new slides, and trailer links
    // that did not expire in the meantime.
    viewModel: ScreensaverViewModel = koinViewModel(viewModelStoreOwner = rememberViewModelStoreOwner()),
) {
    val movies by viewModel.movies.collectAsStateWithLifecycle()
    val watchlist by viewModel.watchlist.collectAsStateWithLifecycle()
    val extras by viewModel.extras.collectAsStateWithLifecycle()
    val hotUrls by viewModel.hotUrls.collectAsStateWithLifecycle()
    val cast by viewModel.cast.collectAsStateWithLifecycle()
    val trailers by viewModel.trailers.collectAsStateWithLifecycle()
    val trailersStopped by viewModel.trailersStopped.collectAsStateWithLifecycle()
    val trailersToggleable = remember { viewModel.canToggleTrailers() }
    var toastMessage by remember { mutableStateOf<String?>(null) }

    BackHandler(onBack = onDismiss)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .zIndex(10f)
                .background(Color.Black),
        ) {
            if (movies.isNotEmpty()) {
                val successMsg = stringResource(R.string.screensaver_toast_added_to_watchlist)
                val removedMsg = stringResource(R.string.screensaver_toast_removed_from_watchlist)
                ScreensaverBackground(
                    movies = movies,
                    watchlist = watchlist,
                    slideDuration = slideDuration,
                    extras = extras,
                    hotUrls = hotUrls,
                    cast = cast,
                    trailers = if (trailersStopped) emptyMap() else trailers,
                    trailersStopped = trailersStopped,
                    onToggleTrailers = if (trailersToggleable) viewModel::toggleTrailers else null,
                    onSlideShown = viewModel::loadExtras,
                    onTrailerFailed = viewModel::onTrailerFailed,
                    onToggleWatchlist = { movie ->
                        toastMessage =
                            if (viewModel.toggleWatchlist(movie)) successMsg else removedMsg
                    },
                    onDetails = onNavigateTo?.let { nav ->
                        { movie ->
                            onDismiss()
                            nav(Route.Details(DetailsRequest.Url(movie.url), autoPlay = false))
                        }
                    },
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
}

/** A slide with the layout it is shown in. */
private data class ScreensaverSlide(val item: MovieItem, val layout: SlideLayout)

/** Remembers the layout of each slide, so going back shows the same one, and the last shown. */
private class LayoutHistory {
    val byUrl = HashMap<String, SlideLayout>()
    var last: SlideLayout? = null
}

@Composable
internal fun ScreensaverBackground(
    movies: List<MovieItem>,
    watchlist: List<MovieItem>,
    slideDuration: Long,
    onToggleWatchlist: (MovieItem) -> Unit,
    onPlay: ((MovieItem) -> Unit)? = null,
    onDetails: ((MovieItem) -> Unit)? = null,
    extras: Map<String, MovieItem> = emptyMap(),
    hotUrls: Set<String> = emptySet(),
    cast: Map<String, SpotlightCast> = emptyMap(),
    trailers: Map<String, ResolvedTrailer> = emptyMap(),
    // Shows the button that stops and resumes the trailers when set.
    trailersStopped: Boolean = false,
    onToggleTrailers: (() -> Unit)? = null,
    onSlideShown: (MovieItem) -> Unit = {},
    onTrailerFailed: (MovieItem) -> Unit = {},
    random: Random = Random.Default,
    forcedLayout: SlideLayout? = null,
) {
    // Not keyed on the list: it only grows while the screensaver is open, and a reset would jump
    // back to the first slide when the second batch of titles arrives.
    var index by remember { mutableStateOf(0) }
    val movie = movies[index.coerceAtMost(movies.lastIndex)]
    val isHot = movie.url in hotUrls
    val trailer = trailers[movie.url]

    val history = remember { LayoutHistory() }
    val layout = forcedLayout ?: history.byUrl.getOrPut(movie.url) {
        SlidePlanner.choose(
            previous = history.last,
            castEligible = cast[movie.url]?.let { CastSpotlight.isTrending(it, cast.values) } == true,
            random = random,
            posterAvailable = movie.posterUrl.isNotBlank(),
        )
    }
    val slide = ScreensaverSlide(movie, layout)
    LaunchedEffect(movie.url) { history.last = layout }

    val watchlistFocusRequester = remember { FocusRequester() }
    val detailsFocusRequester = remember { FocusRequester() }
    val trailersFocusRequester = remember { FocusRequester() }
    val hasTrailersButton = onToggleTrailers != null
    val hasDetailsButton = onDetails != null
    var focusedButtonIndex by remember { mutableStateOf(0) }
    val currentMovie = rememberUpdatedState(movie)
    val currentToggle = rememberUpdatedState(onToggleWatchlist)
    val onClick = remember { { currentToggle.value(currentMovie.value) } }

    // The trailer replaces the backdrop only once it shows frames.
    val trailerStream = trailer?.streamUrl
    var trailerRendered by remember(movie.url, trailerStream) { mutableStateOf(false) }

    // While the trailer plays only the title stays. A key press brings the rest back for a while,
    // and does nothing else.
    var revealedAt by remember(movie.url) { mutableStateOf<Long?>(null) }
    LaunchedEffect(revealedAt) {
        if (revealedAt == null) return@LaunchedEffect
        delay(REVEAL_MS)
        revealedAt = null
    }
    var revealKey by remember { mutableStateOf<Key?>(null) }
    val cinema = trailerRendered && revealedAt == null
    val currentCinema = rememberUpdatedState(cinema)
    val chromeAlpha by animateFloatAsState(
        targetValue = if (cinema) 0f else 1f,
        animationSpec = tween(700),
        label = "Controls alpha",
    )

    // The next slides are loaded ahead, so their cast and trailer are ready in time.
    LaunchedEffect(movie.url) {
        onSlideShown(movie)
        for (ahead in 1..PRELOAD_AHEAD) {
            movies.getOrNull((index + ahead) % movies.size)?.let(onSlideShown)
        }
    }

    LaunchedEffect(watchlistFocusRequester) {
        watchlistFocusRequester.requestFocus()
    }

    val duration = SlideTiming.durationMs(slideDuration, isHot, trailer?.durationMs)
    val shownAt = remember(movie.url) { SystemClock.elapsedRealtime() }
    LaunchedEffect(movie.url, duration) {
        // A trailer that resolves late extends the slide without restarting its time.
        val elapsed = SystemClock.elapsedRealtime() - shownAt
        delay((duration - elapsed).coerceAtLeast(0L))
        index = (index + 1) % movies.size
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onPreviewKeyEvent { event ->
                if (event.key == revealKey) {
                    // The rest of the press that brought the UI back: its repeats and its release.
                    if (event.type == KeyEventType.KeyUp) revealKey = null
                    return@onPreviewKeyEvent true
                }
                if (trailerRendered && event.type == KeyEventType.KeyDown) {
                    val hidden = currentCinema.value
                    revealedAt = SystemClock.elapsedRealtime()
                    // The UI is invisible, so the press only brings it back.
                    if (hidden && event.key in DPAD_KEYS) {
                        revealKey = event.key
                        return@onPreviewKeyEvent true
                    }
                }
                when (event.key) {
                    Key.DirectionLeft -> {
                        if (event.type == KeyEventType.KeyDown) {
                            val target = when (focusedButtonIndex) {
                                1 -> watchlistFocusRequester
                                2 -> if (hasDetailsButton) detailsFocusRequester else watchlistFocusRequester
                                else -> null
                            }
                            target?.requestFocus()
                        }
                        true
                    }

                    Key.DirectionRight -> {
                        if (event.type == KeyEventType.KeyDown) {
                            val target = when (focusedButtonIndex) {
                                0 -> when {
                                    hasDetailsButton -> detailsFocusRequester
                                    hasTrailersButton -> trailersFocusRequester
                                    else -> null
                                }
                                1 -> if (hasTrailersButton) trailersFocusRequester else null
                                else -> null
                            }
                            target?.requestFocus()
                        }
                        true
                    }

                    // Whichever button is focused, up and down switch the slide (while the UI shows).
                    Key.DirectionUp -> {
                        if (event.type == KeyEventType.KeyDown) {
                            index = (index - 1 + movies.size) % movies.size
                        }
                        true
                    }

                    Key.DirectionDown -> {
                        if (event.type == KeyEventType.KeyDown) {
                            index = (index + 1) % movies.size
                        }
                        true
                    }

                    else -> false
                }
            },
    ) {
        AnimatedContent(
            modifier = Modifier.fillMaxSize(),
            targetState = slide,
            transitionSpec = {
                fadeIn(animationSpec = tween(1000)) togetherWith
                        fadeOut(animationSpec = tween(1000))
            },
            label = "Screensaver background",
        ) { shown ->
            val currentScaleAnimatable = remember { Animatable(1f) }
            LaunchedEffect(shown) {
                currentScaleAnimatable.animateTo(
                    targetValue = 1.05f,
                    animationSpec = tween(5000),
                )
            }
            val showcase = shown.layout == SlideLayout.PosterShowcase
            val imageHidden = trailerRendered && shown.item.url == movie.url
            val imageAlpha by animateFloatAsState(
                targetValue = when {
                    imageHidden -> 0f
                    showcase -> 0.35f
                    else -> 0.5f
                },
                animationSpec = tween(800),
                label = "Backdrop alpha",
            )
            AsyncImage(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = currentScaleAnimatable.value
                        scaleY = currentScaleAnimatable.value
                    }
                    .then(if (showcase) Modifier.blur(BLUR_RADIUS) else Modifier)
                    .alpha(imageAlpha)
                    .gradientForeground(),
                model = ImageRequest.Builder(LocalContext.current)
                    .data(shown.item.backgroundUrl?.takeIf { it.isNotBlank() } ?: shown.item.posterUrl)
                    .crossfade(true)
                    .build(),
                contentScale = ContentScale.Crop,
                contentDescription = null,
            )
        }

        if (trailerStream != null) {
            key(trailerStream) {
                val trailerAlpha by animateFloatAsState(
                    targetValue = when {
                        // Never fully transparent: a TextureView that is not drawn gets no
                        // surface, so the player would never render the first frame.
                        !trailerRendered -> HIDDEN_TRAILER_ALPHA
                        cinema -> 1f
                        else -> 0.6f
                    },
                    animationSpec = tween(800),
                    label = "Trailer alpha",
                )
                TrailerLayer(
                    streamUrl = trailerStream,
                    onFirstFrame = { trailerRendered = true },
                    onFailed = { onTrailerFailed(movie) },
                    modifier = Modifier
                        .fillMaxSize()
                        .alpha(trailerAlpha)
                        .bottomScrim(),
                )
            }
        }

        // Leading actors of a cast spotlight slide, on the right. They fade out once the trailer
        // shows frames, so the video is not covered.
        AnimatedContent(
            targetState = slide,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = MaterialTheme.spacing.extraLarge),
            transitionSpec = {
                fadeIn(animationSpec = tween(1000)) togetherWith
                        fadeOut(animationSpec = tween(1000))
            },
            label = "Screensaver cast",
        ) { shown ->
            val shownCast = cast[shown.item.url]
            AnimatedVisibility(
                visible = shown.layout == SlideLayout.CastSpotlight &&
                    shownCast != null &&
                    !(trailerRendered && shown.item.url == movie.url),
                enter = fadeIn(tween(800)) + slideInHorizontally(tween(800)) { it / 2 },
                exit = fadeOut(tween(700)) + slideOutHorizontally(tween(700)) { it / 2 },
            ) {
                shownCast?.let { CastColumn(it) }
            }
        }

        if (movies.size > 1) {
            val bob = rememberInfiniteTransition(label = "Slide arrows")
            val offset by bob.animateFloat(
                initialValue = 0f,
                targetValue = ARROW_BOB_DP,
                animationSpec = infiniteRepeatable(
                    animation = tween(ARROW_BOB_MS, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Reverse,
                ),
                label = "Slide arrows offset",
            )
            SlideArrow(
                iconRes = R.drawable.ic_arrow_up,
                offsetDp = -offset,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = MaterialTheme.spacing.medium)
                    .alpha(chromeAlpha),
            )
            SlideArrow(
                iconRes = R.drawable.ic_arrow_down,
                offsetDp = offset,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = MaterialTheme.spacing.medium)
                    .alpha(chromeAlpha),
            )
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(horizontal = MaterialTheme.spacing.extraLarge)
                .padding(bottom = MaterialTheme.spacing.extraLarge)
                .fillMaxWidth(),
            horizontalAlignment = Alignment.Start,
        ) {
            AnimatedContent(
                targetState = slide,
                transitionSpec = {
                    fadeIn(animationSpec = tween(1000)) togetherWith
                            fadeOut(animationSpec = tween(1000))
                },
                label = "Screensaver details",
            ) { shown ->
                val details = extras[shown.item.url] ?: shown.item
                val titleOnly = cinema && shown.item.url == movie.url
                when (shown.layout) {
                    SlideLayout.Backdrop -> SlideTextBlock(
                        slide = details,
                        titleOnly = titleOnly,
                        modifier = Modifier.fillMaxWidth(0.6f),
                    )

                    SlideLayout.PosterShowcase -> PosterShowcaseContent(
                        slide = details,
                        titleOnly = titleOnly,
                        modifier = Modifier.fillMaxWidth(0.85f),
                    )

                    // The actors are in the column on the right.
                    SlideLayout.CastSpotlight -> SlideTextBlock(
                        slide = details,
                        titleOnly = titleOnly,
                        modifier = Modifier.fillMaxWidth(0.6f),
                    )
                }
            }
            Spacer(modifier = Modifier.height(MaterialTheme.spacing.medium + MaterialTheme.spacing.small))
            Row(
                // Hidden but still focusable, so the remote keeps working during a trailer.
                modifier = Modifier.fillMaxWidth().alpha(chromeAlpha),
                horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.small),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                WatchlistButton(
                    isInWatchlist = watchlist.any { it.url == movie.url },
                    focusRequester = watchlistFocusRequester,
                    onFocused = { focusedButtonIndex = 0 },
                    onClick = onClick,
                )
                if (onDetails != null) {
                    TiwiButton(
                        modifier = Modifier
                            .focusRequester(detailsFocusRequester)
                            .onFocusChanged { if (it.isFocused) focusedButtonIndex = 1 }
                            .focusProperties {
                                up = FocusRequester.Cancel
                                down = FocusRequester.Cancel
                            },
                        text = stringResource(R.string.common_open_details),
                        iconRes = null,
                        onClick = { onDetails(currentMovie.value) },
                        containerColor = MaterialTheme.colorScheme.surface,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        focusedContainerColor = MaterialTheme.colorScheme.onBackground,
                        focusedContentColor = MaterialTheme.colorScheme.surface,
                    )
                }
                if (onToggleTrailers != null) {
                    Spacer(modifier = Modifier.weight(1f))
                    TiwiIconButton(
                        modifier = Modifier
                            .focusRequester(trailersFocusRequester)
                            .onFocusChanged { if (it.isFocused) focusedButtonIndex = 2 }
                            .focusProperties {
                                up = FocusRequester.Cancel
                                down = FocusRequester.Cancel
                            },
                        icon = if (trailersStopped) R.drawable.ic_videocam else R.drawable.ic_videocam_off,
                        contentDescription = if (trailersStopped) {
                            R.string.screensaver_resume_trailers
                        } else {
                            R.string.screensaver_stop_trailers
                        },
                        onClick = {
                            onToggleTrailers()
                        },
                        containerColor = MaterialTheme.colorScheme.surface,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        focusedContainerColor = MaterialTheme.colorScheme.onBackground,
                        focusedContentColor = MaterialTheme.colorScheme.surface,
                    )
                }
            }
        }
    }
}

/** A small arrow that hints at the up and down keys, nudged slightly in its direction. */
@Composable
private fun SlideArrow(@DrawableRes iconRes: Int, offsetDp: Float, modifier: Modifier = Modifier) {
    Icon(
        painter = painterResource(iconRes),
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
        modifier = modifier
            .size(ARROW_SIZE)
            .graphicsLayer { translationY = offsetDp.dp.toPx() },
    )
}

@Composable
private fun WatchlistButton(
    isInWatchlist: Boolean,
    focusRequester: FocusRequester,
    onFocused: () -> Unit,
    onClick: () -> Unit,
) {
    TiwiButton(
        modifier = Modifier
            .focusRequester(focusRequester)
            .onFocusChanged { if (it.isFocused) onFocused() }
            .focusProperties {
                up = FocusRequester.Cancel
                down = FocusRequester.Cancel
            },
        onClick = onClick,
        iconRes = if (isInWatchlist) R.drawable.ic_check else R.drawable.ic_add,
        text = stringResource(if (isInWatchlist) R.string.common_remove_from_watchlist else R.string.common_add_to_watchlist),
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        focusedContainerColor = MaterialTheme.colorScheme.onBackground,
        focusedContentColor = MaterialTheme.colorScheme.surface,
    )
}

private val BLUR_RADIUS = 32.dp
private val ARROW_SIZE = 28.dp
private const val ARROW_BOB_DP = 6f
private const val ARROW_BOB_MS = 900
private const val PRELOAD_AHEAD = 2

/** How long the full slide stays visible after a key press during a trailer. */
private const val REVEAL_MS = 5_000L

private val DPAD_KEYS = setOf(
    Key.DirectionUp,
    Key.DirectionDown,
    Key.DirectionLeft,
    Key.DirectionRight,
    Key.DirectionCenter,
    Key.Enter,
    Key.NumPadEnter,
)

/**
 * Darkens only the bottom of the trailer, so the title stays readable while the rest of the
 * video is shown as is.
 */
private fun Modifier.bottomScrim() = drawWithCache {
    val brush = Brush.verticalGradient(
        0f to Color.Transparent,
        0.55f to Color.Transparent,
        1f to Color.Black.copy(alpha = 0.75f),
    )
    onDrawWithContent {
        drawContent()
        drawRect(brush)
    }
}
