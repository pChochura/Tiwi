package com.pointlessapps.filman.ui.player

import android.os.SystemClock
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import com.pointlessapps.filman.data.model.DetailedMedia
import com.pointlessapps.filman.ui.components.TiwiFullscreenLoader
import com.pointlessapps.filman.ui.player.model.IntroSkipUIState
import com.pointlessapps.filman.ui.player.model.NextEpisodeButtonUIState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@Composable
fun PlayerControls(
    detailedMedia: DetailedMedia?,
    isPlayingProvider: () -> Boolean,
    isBufferingProvider: () -> Boolean,
    isLoaderVisibleProvider: () -> Boolean = isBufferingProvider,
    durationProvider: () -> Long,
    currentPositionProvider: () -> Long,
    watchModeProvider: () -> WatchMode,
    hasDubbingProvider: () -> Boolean,
    onSelectWatchMode: (WatchMode) -> Unit,
    onPlayButtonClicked: () -> Unit,
    onSeekCommited: (Long) -> Unit,
    onNextEpisodeRequested: () -> Unit,
    onSettingsClicked: (String?) -> Unit,
    onBackClicked: () -> Unit,
    nextEpisodeButtonUIState: NextEpisodeButtonUIState,
    isOverlayMenuOpen: Boolean,
    onControlsVisibilityChanged: (Boolean) -> Unit,
    onNextEpisodePromptDismissed: () -> Unit,
    onCancelTimerRequested: () -> Unit,
    introSkipUIState: IntroSkipUIState = IntroSkipUIState(),
    onSkipIntroRequested: () -> Unit = {},
    onIntroPromptDismissed: () -> Unit = {},
    isMovieCredits: Boolean = false,
    loadKey: Any? = null,
) {
    val playButtonFocusRequester = remember { FocusRequester() }
    val lastUserKeyAt = remember { LongArray(1) }
    val backButtonFocusRequester = remember { FocusRequester() }
    val nextEpisodeButtonFocusRequester = remember { FocusRequester() }
    val skipIntroButtonFocusRequester = remember { FocusRequester() }
    var controlsVisibilityTimeoutFlag by remember { mutableStateOf(false) }
    var areControlsVisible by remember { mutableStateOf(true) }
    val animatedAlpha by animateFloatAsState(if (areControlsVisible) 1f else 0f)

    val toggleUiVisibility = { visible: Boolean ->
        val wasVisible = areControlsVisible
        areControlsVisible = visible
        if (wasVisible != visible) {
            onControlsVisibilityChanged(visible)
        }
        // Keep focus on the next episode prompt so OK on it is not redirected to the play button
        val isPromptVisible = nextEpisodeButtonUIState.isVisible || introSkipUIState.isVisible
        if (!wasVisible && visible && !isPromptVisible) {
            playButtonFocusRequester.requestFocus()
        } else if (!visible && !isPromptVisible) {
            playButtonFocusRequester.requestFocus()
        }
        if (visible || wasVisible != visible) {
            controlsVisibilityTimeoutFlag = !controlsVisibilityTimeoutFlag
        }
        !wasVisible
    }

    LaunchedEffect(detailedMedia?.baseItem?.url) {
        toggleUiVisibility(true)
    }

    var wasOverlayMenuOpen by remember { mutableStateOf(false) }
    LaunchedEffect(isOverlayMenuOpen) {
        if (wasOverlayMenuOpen && !isOverlayMenuOpen) {
            toggleUiVisibility(true)
            playButtonFocusRequester.requestFocus()
        }
        wasOverlayMenuOpen = isOverlayMenuOpen
    }

    // The loader (buffering or a source/mode switch) can hold focus through its "still waiting" button. When it
    // goes away the focus must return to the play button, also while the controls are hidden. Otherwise the
    // system hands it to the first focusable item, the back button.
    val currentIsOverlayMenuOpen by rememberUpdatedState(isOverlayMenuOpen)
    var wasLoaderVisible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        snapshotFlow { isLoaderVisibleProvider() }.collect { isLoaderVisible ->
            if (wasLoaderVisible && !isLoaderVisible && !currentIsOverlayMenuOpen) {
                playButtonFocusRequester.requestFocus()
            }
            wasLoaderVisible = isLoaderVisible
        }
    }

    var wasNextEpisodeVisible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        snapshotFlow { nextEpisodeButtonUIState.isVisible }.collect { isVisible ->
            if (wasNextEpisodeVisible && !isVisible && !currentIsOverlayMenuOpen) {
                playButtonFocusRequester.requestFocus()
            }
            wasNextEpisodeVisible = isVisible
        }
    }

    var wasIntroSkipVisible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        snapshotFlow { introSkipUIState.isVisible }.collect { isVisible ->
            if (wasIntroSkipVisible && !isVisible && !currentIsOverlayMenuOpen) {
                playButtonFocusRequester.requestFocus()
            }
            wasIntroSkipVisible = isVisible
        }
    }

    // Focus only reaches the back button through the user's own key press. Anything else (a source change,
    // a recomposition, a removed focused item) is redirected to the play button.
    val scope = rememberCoroutineScope()
    val onBackButtonFocused = {
        if (SystemClock.uptimeMillis() - lastUserKeyAt[0] > USER_NAVIGATION_WINDOW_MS && !currentIsOverlayMenuOpen) {
            scope.launch { playButtonFocusRequester.requestFocus() }
        }
        Unit
    }

    // A new source resets the duration to 0, so a known duration without buffering means this source has started.
    val currentDurationProvider by rememberUpdatedState(durationProvider)
    val currentIsBufferingProvider by rememberUpdatedState(isBufferingProvider)
    var hasSourceStarted by remember(loadKey) { mutableStateOf(false) }
    LaunchedEffect(loadKey) {
        snapshotFlow { currentDurationProvider() > 0 && !currentIsBufferingProvider() }.first { it }
        hasSourceStarted = true
    }

    PlayerControlsVisibilityEffect(
        mediaUrl = detailedMedia?.baseItem?.url,
        isPlayingProvider = isPlayingProvider,
        isInitialLoadProvider = { isBufferingProvider() && !hasSourceStarted },
        playButtonFocusRequester = playButtonFocusRequester,
        isOverlayMenuOpen = isOverlayMenuOpen,
        onHideControls = {
            if (!isOverlayMenuOpen) {
                // Never hide while the user is still pressing keys (e.g. holding an arrow on the progress bar);
                // wait for another full timeout instead.
                if (SystemClock.uptimeMillis() - lastUserKeyAt[0] < CONTROLS_IDLE_BEFORE_HIDE_MS) {
                    controlsVisibilityTimeoutFlag = !controlsVisibilityTimeoutFlag
                } else {
                    toggleUiVisibility(false)
                }
            }
        },
        onShowControls = { if (!areControlsVisible) toggleUiVisibility(true) },
        visibilityTimeoutTrigger = controlsVisibilityTimeoutFlag,
    )

    PlayerControlsBackHandler(
        areControlsVisible = areControlsVisible,
        isPlayingProvider = isPlayingProvider,
        toggleUiVisibility = { toggleUiVisibility(it) },
    )

    var quickSeekOffset by remember { mutableLongStateOf(0L) }
    var quickSeekClicks by remember { mutableIntStateOf(0) }
    var quickSeekDirection by remember { mutableIntStateOf(0) }

    PlayerControlsQuickSeekHandler(
        quickSeekOffset = quickSeekOffset,
        durationProvider = durationProvider,
        currentPositionProvider = currentPositionProvider,
        onSeekCommited = onSeekCommited,
        onClearQuickSeek = {
            quickSeekOffset = 0L
            quickSeekClicks = 0
            quickSeekDirection = 0
        },
    )

    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .playerControlsKeyEvent(
                    areControlsVisible = areControlsVisible,
                    onUserKey = { lastUserKeyAt[0] = SystemClock.uptimeMillis() },
                    onToggleUiVisibility = { toggleUiVisibility(true) },
                    onQuickSeek = { direction ->
                        if (quickSeekDirection != 0 && quickSeekDirection != direction) {
                            quickSeekClicks = 0
                        }

                        quickSeekDirection = direction
                        quickSeekClicks++

                        val step =
                            when {
                                quickSeekClicks >= 5 -> 30000L
                                quickSeekClicks >= 3 -> 20000L
                                else -> 10000L
                            }

                        quickSeekOffset += step * direction
                    },
                ),
        contentAlignment = Alignment.Center,
    ) {
        TiwiFullscreenLoader(
            isVisibleProvider = isLoaderVisibleProvider,
            loadKey = loadKey,
            longLoadingContent = {
                // In the middle of playback only the indicator is shown.
                if (!(isBufferingProvider() && hasSourceStarted)) {
                    PlayerControlsBufferingPrompt(
                        onSettingsClicked = onSettingsClicked,
                        requestInitialFocus = !isOverlayMenuOpen,
                    )
                }
            },
        )

        PlayerControlsQuickSeekOverlay(
            quickSeekOffset = quickSeekOffset,
            quickSeekDirection = quickSeekDirection,
            quickSeekClicks = quickSeekClicks,
        )

        PlayerControlsTopBar(
            areControlsVisible = areControlsVisible,
            detailedMedia = detailedMedia,
            playButtonFocusRequester = playButtonFocusRequester,
            backButtonFocusRequester = backButtonFocusRequester,
            onBackClicked = onBackClicked,
            onNextEpisodeRequested = onNextEpisodeRequested,
            onBackButtonFocused = onBackButtonFocused,
        )

        // Hidden controls stay composed to keep the focus targets. Their position freezes, so an
        // invisible seek bar does not redraw the UI over the video several times a second.
        val lastShownPosition = remember { LongArray(1) }
        val shownPositionProvider = {
            if (areControlsVisible) lastShownPosition[0] = currentPositionProvider()
            lastShownPosition[0]
        }

        PlayerControlsBottomBar(
            detailedMedia = detailedMedia,
            isPlayingProvider = isPlayingProvider,
            isBufferingProvider = isBufferingProvider,
            durationProvider = durationProvider,
            currentPositionProvider = shownPositionProvider,
            watchModeProvider = watchModeProvider,
            hasDubbingProvider = hasDubbingProvider,
            onSelectWatchMode = onSelectWatchMode,
            onPlayButtonClicked = onPlayButtonClicked,
            onSeekCommited = onSeekCommited,
            onSettingsClicked = onSettingsClicked,
            playButtonFocusRequester = playButtonFocusRequester,
            backButtonFocusRequester = backButtonFocusRequester,
            nextEpisodeButtonFocusRequester = nextEpisodeButtonFocusRequester,
            skipIntroButtonFocusRequester = skipIntroButtonFocusRequester,
            isNextEpisodeVisible = detailedMedia?.baseItem?.nextEpisodeUrl != null && nextEpisodeButtonUIState.isVisible,
            isSkipIntroVisible = introSkipUIState.isVisible,
            onUserInteraction = { lastUserKeyAt[0] = SystemClock.uptimeMillis() },
            areControlsVisible = areControlsVisible && !isMovieCredits,
            animatedAlpha = if (isMovieCredits) 0f else animatedAlpha,
            nextEpisodeBox = { progressBarFocusRequester ->
                PlayerControlsSkipIntroBox(
                    areControlsVisible = areControlsVisible,
                    playButtonFocusRequester = playButtonFocusRequester,
                    skipIntroButtonFocusRequester = skipIntroButtonFocusRequester,
                    backButtonFocusRequester = backButtonFocusRequester,
                    progressBarFocusRequester = progressBarFocusRequester,
                    uiState = introSkipUIState,
                    onSkipIntroRequested = {
                        onSkipIntroRequested()
                        // The key press that hit the button revealed the controls; skipping must not leave them up.
                        if (areControlsVisible) toggleUiVisibility(false)
                    },
                    onDismissRequested = onIntroPromptDismissed,
                )
                if (detailedMedia?.baseItem?.nextEpisodeUrl != null) {
                    PlayerControlsNextEpisodeBox(
                        areControlsVisible = areControlsVisible,
                        playButtonFocusRequester = playButtonFocusRequester,
                        nextEpisodeButtonFocusRequester = nextEpisodeButtonFocusRequester,
                        backButtonFocusRequester = backButtonFocusRequester,
                        progressBarFocusRequester = progressBarFocusRequester,
                        onNextEpisodeRequested = onNextEpisodeRequested,
                        uiState = nextEpisodeButtonUIState,
                        onDismissRequested = onNextEpisodePromptDismissed,
                        onCancelTimerRequested = onCancelTimerRequested,
                    )
                }
            },
        )
    }
}

/** A focus change this soon after a key press is the user's navigation. */
private const val USER_NAVIGATION_WINDOW_MS = 400L

/** Controls stay up while a key was pressed this recently. */
private const val CONTROLS_IDLE_BEFORE_HIDE_MS = 1_500L
