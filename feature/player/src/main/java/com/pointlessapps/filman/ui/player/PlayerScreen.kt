package com.pointlessapps.filman.ui.player

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.background
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.pointlessapps.filman.data.api.isEmbedPage
import com.pointlessapps.filman.data.intro.CreditsStart
import com.pointlessapps.filman.Route
import com.pointlessapps.filman.core.ui.R
import com.pointlessapps.filman.player.lektor.alignment.SpeechSync
import com.pointlessapps.filman.player.lektor.model.SubtitleTimeline
import com.pointlessapps.filman.player.lektor.controller.LektorPlaybackController
import com.pointlessapps.filman.player.lektor.engine.LektorModelManager
import com.pointlessapps.filman.player.lektor.engine.ModelDownloadState
import com.pointlessapps.filman.player.lektor.model.LektorVoice
import com.pointlessapps.filman.ui.base.BaseEvent
import com.pointlessapps.filman.ui.base.TiwiEvent
import com.pointlessapps.filman.ui.components.TiwiButton
import com.pointlessapps.filman.ui.components.TiwiFullscreenLoader
import com.pointlessapps.filman.ui.components.TiwiOverlayMenu
import com.pointlessapps.filman.ui.components.TiwiToast
import com.pointlessapps.filman.ui.core.CollectEffect
import com.pointlessapps.filman.ui.core.LocalIsPlaying
import com.pointlessapps.filman.ui.core.PlayerConstants
import com.pointlessapps.filman.ui.core.TextValue
import com.pointlessapps.filman.ui.theme.spacing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.androidx.compose.koinViewModel
import java.lang.ref.WeakReference
import kotlin.math.abs
import kotlin.time.Duration.Companion.seconds

private const val STILL_WATCHING_INACTIVITY_MS = 2 * 60 * 60 * 1000L
private const val STILL_WATCHING_COUNTDOWN_SECONDS = 30
private const val LEKTOR_READY_POLL_MS = 100L
private val SPEECH_SYNC_INTERVAL = 20.seconds

/** The view model only needs a coarse position; the UI reads the live one from the holder. */
private const val STATE_POSITION_INTERVAL_MS = 1_000L

/** Longer than the screen fade. Only matters when the navigation did not leave the player after all. */
private const val LEAVE_RESET_MS = 1_500L

private fun PlayerState.withoutPosition() = copy(currentPositionMs = 0L)

@Composable
fun PlayerScreen(
    url: String,
    title: String? = null,
    description: String? = null,
    isTrailer: Boolean = false,
    year: Int? = null,
    titleEn: String? = null,
    onNavigateTo: (Route?) -> Unit,
    viewModel: PlayerViewModel = koinViewModel(),
) {
    // The position ticks every second and would recompose the whole screen. It is always 0 here;
    // read it from viewModel.state instead.
    val state by remember(viewModel) {
        viewModel.state.map { it.withoutPosition() }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = remember(viewModel) { viewModel.state.value.withoutPosition() })

    val frameFreezer = remember { PlayerFrameFreezer() }
    val leaveScope = rememberCoroutineScope()
    var isLeaving by remember { mutableStateOf(false) }
    val currentOnNavigateTo by rememberUpdatedState(onNavigateTo)
    // Every way out of the player goes through here, so the video fades with the screen as a still.
    val leaveTo: (Route?) -> Unit = remember {
        { route ->
            if (!isLeaving) {
                isLeaving = true
                leaveScope.launch {
                    frameFreezer.freeze()
                    currentOnNavigateTo(route)
                    delay(LEAVE_RESET_MS)
                    frameFreezer.thaw()
                    isLeaving = false
                }
            }
        }
    }
    // Composed before the content, so the handlers of the controls and prompts take precedence.
    BackHandler { leaveTo(null) }

    LaunchedEffect(url, title, description, isTrailer, year, titleEn) {
        viewModel.onEvent(PlayerEvent.LoadDetails(url, title, description, isTrailer, year, titleEn))
    }

    var toastMessage by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    CollectEffect(viewModel.effect) { effect ->
        when (effect) {
            is PlayerEffect.NavigateToAuth -> {
                leaveTo(Route.Login())
            }

            is PlayerEffect.ShowToast -> {
                toastMessage = effect.message.asString(context)
            }
        }
    }

    val isPlayingLocal = LocalIsPlaying.current
    DisposableEffect(Unit) {
        onDispose {
            isPlayingLocal.value = false
        }
    }

    // After a lost connection, reload by itself as soon as the network is back (the Try again button does the same).
    val appContext = LocalContext.current.applicationContext
    DisposableEffect(state.isConnectionLost) {
        if (!state.isConnectionLost) return@DisposableEffect onDispose {}
        val manager = appContext.getSystemService(android.content.Context.CONNECTIVITY_SERVICE)
            as? android.net.ConnectivityManager
        val callback = object : android.net.ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(
                network: android.net.Network,
                capabilities: android.net.NetworkCapabilities,
            ) {
                if (capabilities.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        viewModel.onEvent(PlayerEvent.RetryAfterConnectionLoss)
                    }
                }
            }
        }
        runCatching { manager?.registerDefaultNetworkCallback(callback) }
        onDispose { runCatching { manager?.unregisterNetworkCallback(callback) } }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AnimatedContent(
            targetState =
                Triple(
                    state.isLoading,
                    state.shared.errorMessage != null,
                    state.shared.errorMessage,
                ),
            contentAlignment = Alignment.Center,
        ) { (isLoading, hasError, errorMessage) ->
            if (isLoading) {
                TiwiFullscreenLoader()
            } else if (hasError && errorMessage != null) {
                PlayerErrorContent(
                    errorMessage = errorMessage,
                    onBackClicked = { leaveTo(null) },
                    onRetry = if (state.isConnectionLost) {
                        { viewModel.onEvent(PlayerEvent.RetryAfterConnectionLoss) }
                    } else {
                        null
                    },
                    onSwitchSource = if (state.alternativeSources.isNotEmpty() || state.isFetchingMoreSources) {
                        {
                            viewModel.onEvent(
                                PlayerEvent.OpenSettingsMenu(
                                    viewModel.state.value.currentPositionMs,
                                    PlayerConstants.MENU_SOURCES_ID,
                                ),
                            )
                        }
                    } else {
                        null
                    },
                )
            } else {
                PlayerContent(
                    state = state,
                    liveState = viewModel.state,
                    frameFreezer = frameFreezer,
                    lektorModelManager = viewModel.lektorModelManager,
                    onToast = { toastMessage = it },
                    onEvent = viewModel::onEvent,
                    onBackClicked = { leaveTo(null) },
                    onMovieRecommendationClicked = { movie ->
                        leaveTo(
                            com.pointlessapps.filman.Route.Details(
                                request = movie.detailsRequest
                                    ?: com.pointlessapps.filman.data.model.DetailsRequest.Url(movie.url),
                            ),
                        )
                    },
                )
            }
        }

        state.overlayMenuData?.let { data ->
            TiwiOverlayMenu(
                title = data.title,
                items = data.items,
                quickActions = data.quickActions,
                initialMenuId = data.initialMenuId,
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

@Composable
private fun PlayerErrorContent(
    errorMessage: TextValue,
    onBackClicked: () -> Unit,
    onSwitchSource: (() -> Unit)?,
    onRetry: (() -> Unit)? = null,
) {
    val initialFocusRequester = remember { FocusRequester() }

    LaunchedEffect(initialFocusRequester, onSwitchSource != null, onRetry != null) {
        initialFocusRequester.requestFocus()
    }

    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement =
            Arrangement.spacedBy(
                space = MaterialTheme.spacing.medium,
                alignment = Alignment.CenterVertically,
            ),
    ) {
        Text(
            text = errorMessage.asString(),
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.titleLarge,
        )

        if (onRetry != null) {
            TiwiButton(
                text = stringResource(R.string.player_retry),
                iconRes = null,
                onClick = onRetry,
                modifier = Modifier.focusRequester(initialFocusRequester),
            )
        }

        if (onSwitchSource != null) {
            TiwiButton(
                text = stringResource(R.string.player_video_source),
                iconRes = null,
                onClick = onSwitchSource,
                modifier = if (onRetry == null) Modifier.focusRequester(initialFocusRequester) else Modifier,
            )
        }

        TiwiButton(
            text = stringResource(R.string.overlay_menu_back),
            iconRes = R.drawable.ic_back,
            onClick = onBackClicked,
            modifier = if (onSwitchSource == null && onRetry == null) {
                Modifier.focusRequester(initialFocusRequester)
            } else {
                Modifier
            },
        )
    }
}

@Composable
private fun PlayerContent(
    state: PlayerState,
    liveState: StateFlow<PlayerState>,
    frameFreezer: PlayerFrameFreezer,
    lektorModelManager: LektorModelManager,
    onToast: (String) -> Unit = {},
    onEvent: (TiwiEvent) -> Unit,
    onBackClicked: () -> Unit,
    onMovieRecommendationClicked: (com.pointlessapps.filman.data.model.MovieItem) -> Unit = {},
) {
    val context = LocalContext.current
    var playerReference by remember { mutableStateOf<WeakReference<androidx.media3.common.Player>?>(null) }
    val duckingVolume = remember { floatArrayOf(1.0f) }
    var isEmbedChallengeVisible by remember { mutableStateOf(false) }
    val currentUrl = state.detailedMedia?.baseItem?.url
    // The live position changes several times a second. It is kept out of PlayerState so that only
    // the readers that really need it (seek bar, credits detection) are invalidated.
    val positionHolder = remember { mutableLongStateOf(liveState.value.currentPositionMs) }
    val lastPositionSentToState = remember { LongArray(1) { positionHolder.longValue } }
    val statePosition = remember(liveState) { liveState.map { it.currentPositionMs }.distinctUntilChanged() }
    LaunchedEffect(statePosition) {
        statePosition.collect { position ->
            // The view model resets the position when it loads another source.
            if (position != lastPositionSentToState[0]) {
                lastPositionSentToState[0] = position
                positionHolder.longValue = position
            }
        }
    }
    fun flushPosition() {
        val position = positionHolder.longValue
        if (position != lastPositionSentToState[0]) {
            lastPositionSentToState[0] = position
            onEvent(PlayerEvent.CurrentPositionChanged(position))
        }
    }
    val currentSubtitleOffsetMs by rememberUpdatedState(state.subtitleOffsetMs)
    val currentSubtitleFpsScale by rememberUpdatedState(state.subtitleFpsScale)
    var stillWatchingOpen by remember { mutableStateOf(false) }
    var stillWatchingSeconds by remember { mutableIntStateOf(STILL_WATCHING_COUNTDOWN_SECONDS) }
    var inactivityActivityTick by remember { mutableIntStateOf(0) }

    LaunchedEffect(currentUrl) {
        stillWatchingOpen = false
        stillWatchingSeconds = STILL_WATCHING_COUNTDOWN_SECONDS
    }

    LaunchedEffect(state.isPlaying, stillWatchingOpen, inactivityActivityTick) {
        if (!state.isPlaying || stillWatchingOpen) return@LaunchedEffect
        delay(STILL_WATCHING_INACTIVITY_MS)
        onEvent(PlayerEvent.IsPlayingChanged(false))
        stillWatchingSeconds = STILL_WATCHING_COUNTDOWN_SECONDS
        stillWatchingOpen = true
    }

    LaunchedEffect(stillWatchingOpen) {
        if (!stillWatchingOpen) return@LaunchedEffect
        while (stillWatchingSeconds > 0) {
            delay(1.seconds)
            stillWatchingSeconds -= 1
        }
        onBackClicked()
    }

    fun toCuePosition(videoPositionMs: Long?): Long? {
        if (videoPositionMs == null) return null
        val scale = currentSubtitleFpsScale.coerceAtLeast(0.001)
        return ((videoPositionMs - currentSubtitleOffsetMs).toDouble() / scale).toLong()
            .coerceAtLeast(0L)
    }

    val lektorController = remember(context, lektorModelManager) {
        LektorPlaybackController(
            context = context,
            modelManager = lektorModelManager,
            onDuckingVolumeChange = { duckedVolume ->
                duckingVolume[0] = duckedVolume
                playerReference?.get()?.volume = duckedVolume
            },
            nativePosition = { toCuePosition(playerReference?.get()?.currentPosition) },
            nativeIsPlaying = { playerReference?.get()?.isPlaying },
        )
    }

    DisposableEffect(lektorController) {
        onDispose {
            lektorController.release()
        }
    }

    DisposableEffect(playerReference, lektorController) {
        val player = playerReference?.get()
        val listener = object : androidx.media3.common.Player.Listener {
            override fun onPositionDiscontinuity(
                oldPosition: androidx.media3.common.Player.PositionInfo,
                newPosition: androidx.media3.common.Player.PositionInfo,
                reason: Int,
            ) {
                if (reason == androidx.media3.common.Player.DISCONTINUITY_REASON_SEEK ||
                    reason == androidx.media3.common.Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT
                ) {
                    toCuePosition(newPosition.positionMs)?.let { lektorController.onNativeSeek(it) }
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (player != null) {
                    val cuePos = toCuePosition(player.currentPosition) ?: 0L
                    lektorController.onNativePlaybackChanged(cuePos, isPlaying)
                }
            }
        }
        player?.addListener(listener)
        if (player != null) {
            val cuePos = toCuePosition(player.currentPosition) ?: 0L
            lektorController.onNativePlaybackChanged(cuePos, player.isPlaying)
        }
        onDispose { player?.removeListener(listener) }
    }

    LaunchedEffect(lektorController) {
        var lastToastPercent = -1
        lektorModelManager.downloadState.collect { downloadState ->
            when (downloadState) {
                is ModelDownloadState.Downloading -> {
                    val percent = (downloadState.progress * 100).toInt()
                    if (percent % 25 == 0 && percent != lastToastPercent) {
                        lastToastPercent = percent
                        onToast(
                            context.getString(
                                R.string.player_lektor_model_downloading,
                                percent,
                            ),
                        )
                    }
                }

                ModelDownloadState.Extracting -> {
                    onToast(context.getString(R.string.player_lektor_model_extracting))
                }

                else -> {}
            }
        }
    }

    LaunchedEffect(state.isLektorEnabled) {
        lektorController.setEnabled(state.isLektorEnabled)
        if (!state.isLektorEnabled) {
            duckingVolume[0] = 1.0f
            playerReference?.get()?.volume = 1.0f
        }
    }

    LaunchedEffect(state.lektorVoiceId) {
        lektorController.setVoice(
            LektorVoice.fromId(state.lektorVoiceId),
            LektorVoice.systemVoiceName(state.lektorVoiceId),
        )
    }

    LaunchedEffect(state.lektorDuckingVolume) {
        lektorController.setDuckingVolume(state.lektorDuckingVolume)
    }

    LaunchedEffect(state.lektorTimingOffsetMs) {
        lektorController.setTimingOffsetMs(state.lektorTimingOffsetMs)
    }

    LaunchedEffect(
        state.lektorEdgeRate,
        state.lektorEdgePitch,
        state.lektorEdgeVolume,
        state.lektorEdgeCalmMode,
    ) {
        lektorController.setEdgeVoiceOptions(
            rate = state.lektorEdgeRate,
            pitch = state.lektorEdgePitch,
            volume = state.lektorEdgeVolume,
            calmMode = state.lektorEdgeCalmMode,
        )
    }

    LaunchedEffect(state.rawSubtitleContent) {
        if (state.rawSubtitleContent != null) {
            lektorController.setSubtitles(state.rawSubtitleContent)
        } else {
            lektorController.clearSubtitles()
        }
    }

    // Declared after the effects above so it restarts (and resets to "not ready") only once the controller has
    // already been told about the new state; otherwise a stale "ready" could release a switch too early.
    LaunchedEffect(lektorController, state.isLektorEnabled, state.rawSubtitleContent, state.lektorVoiceId) {
        onEvent(PlayerEvent.LektorReadyChanged(false))
        if (!state.isLektorEnabled) return@LaunchedEffect
        var reported = false
        while (true) {
            val ready = lektorController.isReadyToSpeak()
            if (ready != reported) {
                reported = ready
                onEvent(PlayerEvent.LektorReadyChanged(ready))
            }
            delay(LEKTOR_READY_POLL_MS)
        }
    }

    LaunchedEffect(
        lektorController,
        statePosition,
        state.isPlaying,
        state.isBuffering,
        state.subtitleOffsetMs,
        state.subtitleFpsScale,
    ) {
        statePosition.collect { position ->
            val cuePos = toCuePosition(position) ?: 0L
            lektorController.updatePlaybackState(cuePos, state.isPlaying, state.isBuffering)
        }
    }

    DisposableEffect(currentUrl) {
        onDispose {
            if (currentUrl != null) {
                onEvent(PlayerEvent.SaveProgress(currentUrl, positionHolder.longValue))
            }
        }
    }


    val isPlayingLocal = LocalIsPlaying.current
    LaunchedEffect(state.isPlaying) {
        isPlayingLocal.value = state.isPlaying
    }

    LaunchedEffect(state.isPlaying, currentUrl) {
        if (currentUrl != null && !state.isPlaying) {
            onEvent(PlayerEvent.SaveProgress(currentUrl, positionHolder.longValue))
        }

        if (!state.isPlaying || currentUrl == null) return@LaunchedEffect
        while (true) {
            delay(30.seconds)
            onEvent(PlayerEvent.SaveProgress(currentUrl, positionHolder.longValue))
        }
    }

    // Parsed once per subtitle text and off the main thread; offset edits only rewrap the cues.
    val parsedCues by produceState<List<com.pointlessapps.filman.player.lektor.model.SubtitleCue>?>(
        initialValue = null,
        key1 = state.rawSubtitleContent,
    ) {
        value = null
        value = state.rawSubtitleContent?.let { content ->
            withContext(Dispatchers.Default) {
                com.pointlessapps.filman.player.lektor.parser.SrtParser.parse(
                    content,
                    normalizePolish = false,
                )
            }
        }
    }
    val timeline = remember(parsedCues, state.subtitleOffsetMs, state.subtitleFpsScale) {
        parsedCues?.let { cues ->
            SubtitleTimeline(
                cues = cues,
                offsetMs = state.subtitleOffsetMs,
                fpsScale = state.subtitleFpsScale,
            )
        }
    }

    val speechSync = remember(currentUrl) { SpeechSync() }
    LaunchedEffect(speechSync, parsedCues, state.selectedSubtitleUrl) {
        val subtitleUrl = state.selectedSubtitleUrl ?: return@LaunchedEffect
        val cues = parsedCues ?: return@LaunchedEffect
        withContext(Dispatchers.Default) {
            val spoken = SubtitleTimeline(cues).let { timeline -> cues.filter(timeline::isDialogueCue) }
            while (true) {
                delay(SPEECH_SYNC_INTERVAL)
                val timing = speechSync.align(spoken, currentSubtitleOffsetMs, currentSubtitleFpsScale) ?: continue
                withContext(Dispatchers.Main) {
                    onEvent(PlayerEvent.SpeechTimingFound(subtitleUrl, timing))
                }
            }
        }
    }

    val allSubtitles = remember(state.subtitles, state.openSubtitles) {
        state.subtitles + state.openSubtitles
    }

    val movieRecommendations = remember(state.detailedMedia) {
        if (state.detailedMedia?.baseItem?.nextEpisodeUrl == null) {
            state.detailedMedia?.recommendations.orEmpty().filter { it.posterUrl.isNotBlank() }
        } else {
            emptyList()
        }
    }

    // A fixed time: asking whether someone speaks right now would toggle the panel at every pause.
    val recommendationsStartMs = remember(timeline, state.duration, state.introSkipUIState.creditsStartMs) {
        CreditsStart.recommendationsStartMs(
            creditsStartMs = state.introSkipUIState.creditsStartMs,
            lastDialogueEndMs = timeline?.lastDialogueEndMs(state.duration),
            durationMs = state.duration,
        )
    }
    // Derived so that the screen recomposes only when the answer flips, not on every position tick.
    val isMovieCredits by remember(
        state.isMovieCreditsDismissed,
        state.duration,
        movieRecommendations,
        recommendationsStartMs,
    ) {
        derivedStateOf {
            !state.isMovieCreditsDismissed &&
                state.duration > 10_000L &&
                movieRecommendations.isNotEmpty() &&
                positionHolder.longValue >= recommendationsStartMs
        }
    }

    BackHandler(isMovieCredits) {
        onEvent(PlayerEvent.DismissMovieCredits)
    }

    val playerHeightFraction by animateFloatAsState(
        targetValue = if (isMovieCredits) 0.52f else 1.0f,
        animationSpec = tween(durationMillis = 400, easing = FastOutSlowInEasing),
        label = "playerHeightFraction",
    )
    val bottomSectionAlpha by animateFloatAsState(
        targetValue = if (isMovieCredits) 1.0f else 0.0f,
        animationSpec = tween(durationMillis = 350, easing = FastOutSlowInEasing),
        label = "bottomSectionAlpha",
    )

    if (stillWatchingOpen) {
        StillWatchingDialog(
            secondsRemaining = stillWatchingSeconds,
            onContinue = {
                stillWatchingOpen = false
                stillWatchingSeconds = STILL_WATCHING_COUNTDOWN_SECONDS
                onEvent(PlayerEvent.IsPlayingChanged(true))
            },
            onStop = onBackClicked,
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .onPreviewKeyEvent {
                if (it.type == KeyEventType.KeyDown) {
                    inactivityActivityTick += 1
                }
                false
            },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(playerHeightFraction),
            contentAlignment = Alignment.Center,
        ) {
            val onIsPlayingChanged: (Boolean) -> Unit = {
                if (!it) flushPosition()
                onEvent(PlayerEvent.IsPlayingChanged(it))
            }
            val onPositionChanged: (Long) -> Unit = { position ->
                positionHolder.longValue = position
                if (abs(position - lastPositionSentToState[0]) >= STATE_POSITION_INTERVAL_MS) {
                    lastPositionSentToState[0] = position
                    onEvent(PlayerEvent.CurrentPositionChanged(position))
                }
            }
            val onPlayerProvided: (WeakReference<androidx.media3.common.Player>) -> Unit = {
                it.get()?.volume = duckingVolume[0]
                playerReference = it
            }
            val onPlayerError: (Boolean) -> Unit = { providerFault ->
                onEvent(if (providerFault) PlayerEvent.PlayerError else PlayerEvent.LocalPlayerError)
            }

            state.videoUrl?.let { url ->
                if (isEmbedPage(url)) {
                    key(url) {
                        EmbedPlayer(
                            videoUrl = url,
                            headers = state.videoHeaders,
                            startPositionMs = state.startPositionMs,
                            playbackSpeed = state.playbackSpeed,
                            aspectRatioMode = state.aspectRatioMode,
                            subtitleStylePreferences = state.subtitleStylePreferences,
                            subtitleTimeline = timeline,
                            areSubtitlesVisible = state.selectedSubtitleUrl != null && state.showSubtitles,
                            isPlaying = state.isPlaying,
                            isChallengeVisible = isEmbedChallengeVisible,
                            onChallengeVisibleChanged = { isEmbedChallengeVisible = it },
                            onEnded = {
                                if (state.detailedMedia?.baseItem?.nextEpisodeUrl != null && state.autoPlayNextEpisode) {
                                    onEvent(PlayerEvent.NextEpisodeRequested)
                                } else {
                                    onBackClicked()
                                }
                            },
                            onIsPlayingChanged = onIsPlayingChanged,
                            onIsBufferingChanged = { onEvent(PlayerEvent.IsBufferingChanged(it)) },
                            onDurationProvided = { onEvent(PlayerEvent.DurationProvided(it)) },
                            onCurrentPositionChanged = onPositionChanged,
                            onPlayerProvided = onPlayerProvided,
                            onPlayerError = onPlayerError,
                            // Nothing will start any more, so without another source the viewer must see an error.
                            onLoadTimeout = { onEvent(PlayerEvent.LocalPlayerError) },
                            onConnectionLost = { onEvent(PlayerEvent.ConnectionLost) },
                            onUnhealthy = { onEvent(PlayerEvent.SourceUnhealthy) },
                        )
                    }
                    return@let
                }

                val initialPosition = remember(state.volumeNormalizationEnabled) {
                    // Rebuilt for another setting: go on where the same video was. Otherwise start the new one.
                    playerReference?.get()
                        ?.takeIf { it.currentMediaItem?.localConfiguration?.uri?.toString() == url }
                        ?.currentPosition
                        ?: state.startPositionMs
                }
                key(state.volumeNormalizationEnabled) {
                    Player(
                        videoUrl = url,
                        audioUrl = state.alternativeSources.find { it.url == url }?.audioUrl,
                        headers = state.videoHeaders,
                        subtitles = allSubtitles,
                        alternativeSources = state.alternativeSources,
                        selectedSubtitleUrl = state.selectedSubtitleUrl,
                        selectedAudioTrackId = state.selectedAudioTrackId,
                        startPositionMs = state.startPositionMs,
                        initialPositionMs = initialPosition,
                        volumeNormalizationEnabled = state.volumeNormalizationEnabled,
                        playbackSpeed = state.playbackSpeed,
                        aspectRatioMode = state.aspectRatioMode,
                        subtitleStylePreferences = state.subtitleStylePreferences,
                        subtitleTimeline = timeline,
                        isLektorEnabled = state.isLektorEnabled,
                        showSubtitles = state.showSubtitles,
                        isPlaying = state.isPlaying,
                        hasNextEpisode = state.detailedMedia?.baseItem?.nextEpisodeUrl != null,
                        autoPlayNextEpisode = state.autoPlayNextEpisode,
                        onNextEpisodeRequested = { onEvent(PlayerEvent.NextEpisodeRequested) },
                        onPlaybackEnded = onBackClicked,
                        onIsPlayingChanged = onIsPlayingChanged,
                        onIsBufferingChanged = { onEvent(PlayerEvent.IsBufferingChanged(it)) },
                        onDurationProvided = { onEvent(PlayerEvent.DurationProvided(it)) },
                        onCurrentPositionChanged = onPositionChanged,
                        onAudioTracksChanged = { onEvent(PlayerEvent.AudioTracksChanged(it)) },
                        onEmbeddedSubtitlesDiscovered = {
                            onEvent(
                                PlayerEvent.AudioTracksChanged(
                                    state.audioTracks,
                                ),
                            )
                        },
                        onSpeechLoudness = speechSync::add,
                        frameFreezer = frameFreezer,
                        onPlayerProvided = onPlayerProvided,
                        onPlayerError = onPlayerError,
                        onLoadTimeout = { onEvent(PlayerEvent.SourceLoadTimeout) },
                        onConnectionLost = { onEvent(PlayerEvent.ConnectionLost) },
                        onUnhealthy = { onEvent(PlayerEvent.SourceUnhealthy) },
                    )
                }
            }

            PlayerWatchModeSwitchOverlay(isVisible = state.isSwitchingWatchMode)

            // The browser check needs the whole screen and the remote; the controls come back after it.
            if (!isEmbedChallengeVisible) PlayerControls(
                detailedMedia = state.detailedMedia,
                isPlayingProvider = { state.isPlaying },
                isBufferingProvider = { state.isBuffering },
                isLoaderVisibleProvider = { state.isBuffering || state.isSwitchingWatchMode },
                loadKey = state.videoUrl to state.currentWatchMode,
                durationProvider = { state.duration },
                currentPositionProvider = { positionHolder.longValue },
                watchModeProvider = { state.currentWatchMode },
                hasDubbingProvider = { state.hasDubbing },
                onSelectWatchMode = { onEvent(PlayerEvent.SelectWatchMode(it)) },
                onPlayButtonClicked = { onEvent(PlayerEvent.IsPlayingChanged(!state.isPlaying)) },
                onSeekCommited = {
                    onEvent(PlayerEvent.SeekCommitted(fromMs = positionHolder.longValue, toMs = it))
                    playerReference?.get()?.seekTo(it)
                },
                onNextEpisodeRequested = { onEvent(PlayerEvent.NextEpisodeRequested) },
                onSettingsClicked = {
                    flushPosition()
                    onEvent(PlayerEvent.OpenSettingsMenu(positionHolder.longValue, it))
                },
                onBackClicked = onBackClicked,
                nextEpisodeButtonUIState = state.nextEpisodeButtonUIState,
                isOverlayMenuOpen = state.overlayMenuData != null,
                onControlsVisibilityChanged = { onEvent(PlayerEvent.ControlsVisibilityChanged(it)) },
                onNextEpisodePromptDismissed = { onEvent(PlayerEvent.NextEpisodePromptDismissed) },
                onCancelTimerRequested = { onEvent(PlayerEvent.CancelNextEpisodeTimer) },
                introSkipUIState = state.introSkipUIState,
                onSkipIntroRequested = {
                    val target = state.introSkipUIState.skipToMs
                    onEvent(PlayerEvent.SkipIntroRequested)
                    val duration = state.duration
                    playerReference?.get()?.seekTo(
                        if (duration > 0) target.coerceIn(0L, (duration - 500).coerceAtLeast(0L)) else target,
                    )
                },
                onIntroPromptDismissed = { onEvent(PlayerEvent.IntroPromptDismissed) },
                isMovieCredits = isMovieCredits,
            )
        }

        if (playerHeightFraction < 0.99f || isMovieCredits) {
            PlayerMovieRecommendationsBottomSection(
                recommendations = movieRecommendations,
                onRecommendationClicked = onMovieRecommendationClicked,
                onDismissRequested = { onEvent(PlayerEvent.DismissMovieCredits) },
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = bottomSectionAlpha },
            )
        }
    }
}

@Composable
private fun StillWatchingDialog(
    secondsRemaining: Int,
    onContinue: () -> Unit,
    onStop: () -> Unit,
) {
    val continueFocusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        runCatching { continueFocusRequester.requestFocus() }
    }

    Dialog(
        onDismissRequest = onContinue,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.72f)),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 480.dp)
                    .border(
                        width = 1.dp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
                        shape = MaterialTheme.shapes.extraLarge,
                    )
                    .background(
                        color = MaterialTheme.colorScheme.surface,
                        shape = MaterialTheme.shapes.extraLarge,
                    )
                    .padding(
                        horizontal = MaterialTheme.spacing.extraLarge,
                        vertical = MaterialTheme.spacing.extraLarge,
                    )
                    .focusGroup(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.medium),
            ) {
                Text(
                    text = stringResource(R.string.player_still_watching_title),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                )

                Text(
                    text = stringResource(
                        R.string.player_still_watching_description,
                        secondsRemaining,
                    ),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.medium),
                ) {
                    TiwiButton(
                        text = stringResource(R.string.player_still_watching_stop),
                        iconRes = null,
                        onClick = onStop,
                        fullWidth = true,
                        modifier = Modifier.weight(1f),
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TiwiButton(
                        text = stringResource(R.string.player_still_watching_continue),
                        iconRes = null,
                        onClick = onContinue,
                        fullWidth = true,
                        modifier = Modifier
                            .weight(1f)
                            .focusRequester(continueFocusRequester),
                    )
                }
            }
        }
    }
}

/** Scrim and label shown over the paused video while a quick mode switch loads; the spinner is the shared buffering loader. */
@Composable
private fun PlayerWatchModeSwitchOverlay(isVisible: Boolean) {
    if (!isVisible) return
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(R.string.player_mode_switching),
            style = MaterialTheme.typography.titleMedium,
            color = Color.White,
            // Above the spinner: the loader's "still waiting" prompt appears below it and must never cover this label.
            modifier = Modifier.offset(y = (-72).dp),
        )
    }
}
