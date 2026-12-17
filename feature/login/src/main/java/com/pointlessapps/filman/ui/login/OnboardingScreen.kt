package com.pointlessapps.filman.ui.login

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import com.pointlessapps.filman.core.ui.R
import com.pointlessapps.filman.ui.components.MediaCard
import com.pointlessapps.filman.ui.components.TiwiButton
import com.pointlessapps.filman.ui.components.TiwiFullscreenLoader
import com.pointlessapps.filman.ui.core.CollectEffect
import com.pointlessapps.filman.ui.theme.spacing
import org.koin.androidx.compose.koinViewModel

private const val COLLAGE_COLUMNS = 6
private const val POSTER_ASPECT = 2f / 3f

@Composable
fun OnboardingScreen(
    onFinished: () -> Unit,
    viewModel: OnboardingViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    CollectEffect(viewModel.finished) { onFinished() }
    // On the intro, Back leaves like Skip so the flag is cleared and the screen is not reopened.
    // The picker handles Back itself (first press moves focus to Done).
    BackHandler(enabled = state.phase == OnboardingPhase.INTRO) { viewModel.onFinish(skipped = true) }

    when (state.phase) {
        OnboardingPhase.INTRO -> OnboardingIntro(
            state = state,
            onStart = viewModel::onStart,
            onSkip = { viewModel.onFinish(skipped = true) },
        )

        OnboardingPhase.PICK -> OnboardingPicker(
            state = state,
            onToggleWatched = viewModel::onToggleWatched,
            onToggleLiked = viewModel::onToggleLiked,
            onSkip = { viewModel.onFinish(skipped = true) },
            onDone = { viewModel.onFinish(skipped = false) },
        )
    }
}

@Composable
private fun OnboardingIntro(
    state: OnboardingState,
    onStart: () -> Unit,
    onSkip: () -> Unit,
) {
    val startFocus = remember { FocusRequester() }
    LaunchedEffect(state.isLoading) {
        if (!state.isLoading) runCatching { startFocus.requestFocus() }
    }

    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        PosterCollage(state.posters, modifier = Modifier.fillMaxSize().alpha(0.55f))
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.radialGradient(
                        listOf(
                            MaterialTheme.colorScheme.background.copy(alpha = 0.4f),
                            MaterialTheme.colorScheme.background,
                        ),
                    ),
                ),
        )
        Column(
            modifier = Modifier.align(Alignment.Center).width(520.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.medium),
        ) {
            Text(
                text = stringResource(R.string.onboarding_title),
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground,
                textAlign = TextAlign.Center,
            )
            Text(
                text = stringResource(R.string.onboarding_subtitle),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.medium)) {
                TiwiButton(
                    modifier = Modifier.focusRequester(startFocus),
                    text = stringResource(R.string.onboarding_start),
                    iconRes = null,
                    onClick = onStart,
                    enabled = !state.isLoading,
                    isLoading = state.isLoading,
                )
                TiwiButton(
                    text = stringResource(R.string.onboarding_skip),
                    iconRes = null,
                    onClick = onSkip,
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    focusedContentColor = MaterialTheme.colorScheme.surface,
                )
            }
        }
    }
}

/** Slowly scrolling poster columns; neighbouring columns move in opposite directions. */
@Composable
private fun PosterCollage(posters: List<String>, modifier: Modifier = Modifier) {
    val columns = remember(posters) {
        List(COLLAGE_COLUMNS) { column -> posters.filterIndexed { i, _ -> i % COLLAGE_COLUMNS == column } }
    }
    val transition = rememberInfiniteTransition(label = "collage")
    val progress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 70_000, easing = LinearEasing), RepeatMode.Restart),
        label = "collageProgress",
    )

    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.small),
    ) {
        columns.forEachIndexed { index, column ->
            var heightPx by remember { mutableIntStateOf(0) }
            // The column holds its posters twice, so shifting by half its height loops seamlessly
            Column(
                modifier = Modifier
                    .weight(1f)
                    .wrapContentHeight(align = Alignment.Top, unbounded = true)
                    .onSizeChanged { heightPx = it.height }
                    .graphicsLayer {
                        val shift = progress * heightPx / 2f
                        translationY = if (index % 2 == 0) -shift else shift - heightPx / 2f
                    },
                verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.small),
            ) {
                (column + column).forEach { poster ->
                    AsyncImage(
                        model = poster,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(POSTER_ASPECT)
                            .clip(MaterialTheme.shapes.medium),
                    )
                }
            }
        }
    }
}

@Composable
private fun OnboardingPicker(
    state: OnboardingState,
    onToggleWatched: (com.pointlessapps.filman.data.model.MovieItem) -> Unit,
    onToggleLiked: (com.pointlessapps.filman.data.model.MovieItem) -> Unit,
    onSkip: () -> Unit,
    onDone: () -> Unit,
) {
    if (state.isLoading) {
        TiwiFullscreenLoader()
        return
    }
    val selected = (state.watchedUrls + state.likedUrls).size
    val doneFocus = remember { FocusRequester() }
    var isDoneFocused by remember { mutableStateOf(false) }
    // First Back jumps to Done, a second Back (already there) leaves like Skip
    BackHandler {
        if (isDoneFocused) onSkip() else runCatching { doneFocus.requestFocus() }
    }
    val likedLabel = stringResource(R.string.onboarding_liked)

    Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(MaterialTheme.spacing.large),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.small),
            ) {
                Text(
                    text = stringResource(R.string.onboarding_pick_title),
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = stringResource(R.string.onboarding_pick_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.medium)) {
                TiwiButton(
                    text = stringResource(R.string.onboarding_skip),
                    iconRes = null,
                    onClick = onSkip,
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                )
                TiwiButton(
                    modifier = Modifier
                        .focusRequester(doneFocus)
                        .onFocusChanged { isDoneFocused = it.isFocused },
                    text = stringResource(R.string.onboarding_done) +
                        if (selected > 0) " ($selected)" else "",
                    iconRes = null,
                    onClick = onDone,
                )
            }
        }
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                start = MaterialTheme.spacing.large,
                end = MaterialTheme.spacing.large,
                bottom = MaterialTheme.spacing.large,
            ),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.large),
        ) {
            items(state.rows, key = { it.id }) { row ->
                Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.small)) {
                    Text(
                        text = stringResource(rowTitle(row.id)),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    // Entering a row from above or below lands on the item the user left from,
                    // or on the first item when the row was not visited yet
                    val firstItemFocus = remember { FocusRequester() }
                    LazyRow(
                        modifier = Modifier.focusRestorer(firstItemFocus),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(
                            horizontal = MaterialTheme.spacing.small,
                            vertical = MaterialTheme.spacing.medium,
                        ),
                        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.medium),
                    ) {
                        itemsIndexed(row.items, key = { _, item -> item.url }) { index, item ->
                            MediaCard(
                                modifier = if (index == 0) {
                                    Modifier.focusRequester(firstItemFocus)
                                } else {
                                    Modifier
                                },
                                title = item.titlePl,
                                posterUrl = item.posterUrl,
                                aspectRatio = POSTER_ASPECT,
                                width = 140.dp,
                                isFinished = item.url in state.watchedUrls,
                                badgeText = if (item.url in state.likedUrls) "♥ $likedLabel" else null,
                                onItemClicked = { onToggleWatched(item) },
                                onItemLongClicked = { onToggleLiked(item) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@StringRes
private fun rowTitle(id: String): Int = when (id) {
    "trending" -> R.string.onboarding_row_trending
    "popular_movies" -> R.string.onboarding_row_popular_movies
    "popular_tv" -> R.string.onboarding_row_popular_tv
    "top_movies" -> R.string.onboarding_row_top_movies
    "top_tv" -> R.string.onboarding_row_top_tv
    "action" -> R.string.onboarding_row_action
    "comedy" -> R.string.onboarding_row_comedy
    "drama" -> R.string.onboarding_row_drama
    "scifi" -> R.string.onboarding_row_scifi
    "horror" -> R.string.onboarding_row_horror
    "crime_tv" -> R.string.onboarding_row_crime_tv
    "animation" -> R.string.onboarding_row_animation
    else -> R.string.onboarding_row_family
}
