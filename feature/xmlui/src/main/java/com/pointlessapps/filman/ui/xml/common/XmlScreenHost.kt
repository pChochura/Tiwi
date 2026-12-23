package com.pointlessapps.filman.ui.xml.common

import android.os.Bundle
import android.view.LayoutInflater
import androidx.annotation.LayoutRes
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.ui.base.BaseEvent
import com.pointlessapps.filman.ui.components.sections.MoviesGridItem
import com.pointlessapps.filman.ui.xml.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds

/** Reference to the screen's list while it is attached, for effects that move focus or scroll. */
internal class ScreenHandle {
    var view: ScreenRecyclerView? = null
}

@Composable
internal fun rememberScreenConfig(paddingValues: PaddingValues): ScreenConfig {
    val context = LocalContext.current
    val density = LocalDensity.current
    return remember(paddingValues, density) {
        with(density) {
            ScreenConfig(
                topPaddingPx = paddingValues.calculateTopPadding().roundToPx(),
                bottomPaddingPx = paddingValues.calculateBottomPadding().roundToPx(),
                screenHeightPx = context.resources.displayMetrics.heightPixels,
            )
        }
    }
}

/** Focus keys to return to (`lastFocusedItemIds` of the Compose screens), kept across recreation. */
@Composable
internal fun rememberFocusStack(): MutableState<List<String>> = rememberSaveable { mutableStateOf(emptyList()) }

internal fun MutableState<List<String>>.push(focusKey: String) {
    value = value + focusKey
}

/**
 * The focus restoration every Compose screen does: after loading and on every resume (coming back
 * from Details), and when its overlay menu closes, focus goes back to the last remembered key.
 * Without a key (a question card's button), it goes back to where it was in the list.
 * [onNothingToRestore] runs on resume when nothing is remembered.
 */
@Composable
internal fun FocusReturnEffects(
    isLoading: Boolean,
    isMenuOpen: Boolean,
    focusStack: MutableState<List<String>>,
    handle: ScreenHandle,
    onNothingToRestore: suspend () -> Unit = {},
) {
    val coroutineScope = rememberCoroutineScope()
    val currentOnNothingToRestore by rememberUpdatedState(onNothingToRestore)

    LifecycleResumeEffect(isLoading) {
        if (!isLoading) {
            coroutineScope.launch {
                delay(100.milliseconds)
                val stack = focusStack.value
                if (stack.isNotEmpty()) {
                    val restored = handle.view?.restoreFocus(stack.last()) == true
                    if (!restored) handle.view?.focusFirst()
                    focusStack.value = stack.dropLast(1)
                } else if (handle.view?.returnToLastSpot() != true) {
                    currentOnNothingToRestore()
                }
            }
        }
        onPauseOrDispose { }
    }

    var wasMenuOpen by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(isMenuOpen) {
        if (isMenuOpen) {
            wasMenuOpen = true
        } else if (wasMenuOpen) {
            wasMenuOpen = false
            delay(100.milliseconds)
            val stack = focusStack.value
            if (stack.isNotEmpty()) {
                handle.view?.restoreFocus(stack.last())
                focusStack.value = stack.dropLast(1)
            }
        }
    }
}

/**
 * The loading placeholder, cross-faded into the screen's [ScreenRecyclerView]. The list keeps its
 * vertical and row scroll positions in [scrollMemory] while the screen is in the back stack.
 */
@Composable
internal fun XmlScreenContent(
    isLoading: Boolean,
    items: List<ScreenItem>,
    callbacks: ScreenCallbacks,
    config: ScreenConfig,
    handle: ScreenHandle,
    contentFocusRequester: FocusRequester,
    scrollMemory: Bundle,
    @LayoutRes loadingLayout: Int = R.layout.item_skeleton,
    /** Called when the list reaches or leaves its top (Compose screens use it for Back handling). */
    onAtTopChanged: ((Boolean) -> Unit)? = null,
) {
    val currentOnAtTopChanged by rememberUpdatedState(onAtTopChanged)
    Crossfade(targetState = isLoading) { loading ->
        if (loading) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { LayoutInflater.from(it).inflate(loadingLayout, null) },
            )
        } else {
            AndroidView(
                modifier = Modifier
                    .fillMaxSize()
                    .focusRequester(contentFocusRequester),
                factory = {
                    ScreenRecyclerView(it, callbacks, config).also { view ->
                        view.restoreState(scrollMemory)
                        handle.view = view
                        view.addOnScrollListener(
                            object : androidx.recyclerview.widget.RecyclerView.OnScrollListener() {
                                private var atTop: Boolean? = null

                                override fun onScrolled(recyclerView: androidx.recyclerview.widget.RecyclerView, dx: Int, dy: Int) {
                                    val now = view.isAtTop()
                                    if (now != atTop) {
                                        atTop = now
                                        currentOnAtTopChanged?.invoke(now)
                                    }
                                }
                            },
                        )
                    }
                },
                update = { it.submit(items) },
                onRelease = {
                    it.saveState(scrollMemory)
                    if (handle.view === it) handle.view = null
                },
            )
        }
    }
}

/** The movie behind a catalog card (featured poster or grid card). */
internal val CardUi.movieItem: MovieItem?
    get() = when (val item = payload) {
        is MovieItem -> item
        is MoviesGridItem -> item.movieItem
        else -> null
    }

/** `BaseEvent.OpenMovieDetails` as the catalog screens send it for a card click. */
internal fun CardUi.openDetailsEvent(): BaseEvent? =
    movieItem?.let { BaseEvent.OpenMovieDetails(url = it.url, request = it.detailsRequest) }

internal fun CardUi.contextMenuEvent(): BaseEvent? = movieItem?.let { BaseEvent.OpenContextMenu(movie = it) }
