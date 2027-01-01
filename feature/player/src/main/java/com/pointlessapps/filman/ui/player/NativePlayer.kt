package com.pointlessapps.filman.ui.player

import android.graphics.Color
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.View
import com.pointlessapps.filman.data.api.redactUrl
import com.pointlessapps.filman.data.telemetry.Telemetry
import com.pointlessapps.filman.data.telemetry.runCatchingReporting
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.pointlessapps.filman.ui.components.trailer.YoutubeChunkedDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.session.MediaSession
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import com.pointlessapps.filman.config.DevicePerformanceTier
import com.pointlessapps.filman.ui.core.LocalScreensaverVisible
import com.pointlessapps.filman.data.api.createPlaybackOkHttpClient
import com.pointlessapps.filman.data.api.extractors.Subtitle
import com.pointlessapps.filman.data.api.extractors.ExtractedVideo
import com.pointlessapps.filman.data.model.SubtitleStylePreferences
import com.pointlessapps.filman.ui.core.PlayerConstants
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicReference

@OptIn(UnstableApi::class)
@Composable
internal fun Player(
    videoUrl: String,
    audioUrl: String?,
    headers: Map<String, String>,
    subtitles: List<Subtitle>,
    alternativeSources: List<ExtractedVideo> = emptyList(),
    selectedSubtitleUrl: String?,
    selectedAudioTrackId: String? = null,
    startPositionMs: Long,
    initialPositionMs: Long = startPositionMs,
    volumeNormalizationEnabled: Boolean = true,
    playbackSpeed: Float,
    aspectRatioMode: Int,
    subtitleStylePreferences: SubtitleStylePreferences,
    subtitleTimeline: com.pointlessapps.filman.player.lektor.model.SubtitleTimeline? = null,
    isLektorEnabled: Boolean = false,
    showSubtitles: Boolean = true,
    isPlaying: Boolean,
    hasNextEpisode: Boolean,
    autoPlayNextEpisode: Boolean,
    onNextEpisodeRequested: () -> Unit,
    onPlaybackEnded: () -> Unit = {},
    onIsPlayingChanged: (Boolean) -> Unit,
    onIsBufferingChanged: (Boolean) -> Unit,
    onDurationProvided: (Long) -> Unit,
    onCurrentPositionChanged: (Long) -> Unit,
    onAudioTracksChanged: (List<PlayerAudioTrack>) -> Unit = {},
    onEmbeddedSubtitlesDiscovered: (List<Subtitle>) -> Unit = {},
    /** Loudness of the speech band for every 50 ms of media time; called on the playback thread. */
    onSpeechLoudness: (mediaMs: Long, loudnessDb: Float) -> Unit = { _, _ -> },
    onPlayerProvided: (WeakReference<Player>) -> Unit,
    frameFreezer: PlayerFrameFreezer,
    onPlayerError: (providerFault: Boolean) -> Unit,
    onLoadTimeout: () -> Unit = {},
    onConnectionLost: () -> Unit = {},
    onUnhealthy: () -> Unit = {},
) {
    var player by remember { mutableStateOf<ExoPlayer?>(null) }
    var mediaSession by remember { mutableStateOf<MediaSession?>(null) }
    var playerViewRef by remember { mutableStateOf<PlayerView?>(null) }
    var mySubtitleViewRef by remember { mutableStateOf<SubtitleView?>(null) }
    val loudnessProcessor = remember { LoudnessAudioProcessor() }
    val context = LocalContext.current
    val currentOnConnectionLost by rememberUpdatedState(onConnectionLost)
    val currentOnAudioTracksChanged by rememberUpdatedState(onAudioTracksChanged)
    val currentOnSpeechLoudness by rememberUpdatedState(onSpeechLoudness)
    val currentOnEmbeddedSubtitlesDiscovered by rememberUpdatedState(onEmbeddedSubtitlesDiscovered)
    val currentSubtitleTimelineState = rememberUpdatedState(subtitleTimeline)
    val areSubtitlesVisible = selectedSubtitleUrl != null && showSubtitles
    val currentAreSubtitlesVisibleState = rememberUpdatedState(areSubtitlesVisible)
    val screensaverVisible = LocalScreensaverVisible.current

    LaunchedEffect(videoUrl, audioUrl, selectedAudioTrackId) {
        loudnessProcessor.requestReset()
    }

    LaunchedEffect(playbackSpeed) {
        player?.setPlaybackSpeed(playbackSpeed)
    }

    PlaybackHealthEffect(
        player = player,
        videoUrl = videoUrl,
        onLoadTimeout = onLoadTimeout,
        onUnhealthy = onUnhealthy,
        paused = screensaverVisible,
    )

    // While the screensaver plays its trailers above, the paused player gives back its decoders
    // and stops buffering. stop() keeps the media item and position; prepare() reloads them.
    var suspendedForScreensaver by remember { mutableStateOf(false) }
    LaunchedEffect(player, screensaverVisible) {
        val currentPlayer = player ?: return@LaunchedEffect
        when (
            ScreensaverSuspend.decide(
                screensaverVisible = screensaverVisible,
                suspended = suspendedForScreensaver,
                playbackState = currentPlayer.playbackState,
                playWhenReady = currentPlayer.playWhenReady,
            )
        ) {
            ScreensaverSuspend.Action.STOP -> {
                Log.d(SCREENSAVER_TAG, "Stopped for screensaver at ${currentPlayer.currentPosition} ms")
                suspendedForScreensaver = true
                currentPlayer.stop()
            }

            ScreensaverSuspend.Action.RESUME -> {
                Log.d(SCREENSAVER_TAG, "Resumed after screensaver at ${currentPlayer.currentPosition} ms")
                suspendedForScreensaver = false
                currentPlayer.prepare()
            }

            ScreensaverSuspend.Action.NONE -> Unit
        }
    }

    LaunchedEffect(aspectRatioMode, playerViewRef) {
        val view = playerViewRef ?: return@LaunchedEffect
        view.resizeMode = aspectRatioToResizeMode(aspectRatioMode)
    }

    PlaybackProgressEffect(
        player = player,
        videoUrl = videoUrl,
        isPlaying = isPlaying,
        startPositionMs = startPositionMs,
        subtitleView = mySubtitleViewRef,
        subtitleTimeline = subtitleTimeline,
        areSubtitlesVisible = areSubtitlesVisible,
        onDurationProvided = onDurationProvided,
        onCurrentPositionChanged = onCurrentPositionChanged,
    )

    LaunchedEffect(player, isPlaying) {
        val currentPlayer = player ?: return@LaunchedEffect
        if (!isPlaying) currentPlayer.pause() else currentPlayer.play()
    }

    // Leaving the app (another app opened, Home pressed, screen off) must stop playback.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        player?.pause()
    }

    DisposableEffect(player, selectedSubtitleUrl, selectedAudioTrackId, subtitleTimeline != null) {
        val currentPlayer = player
        val listener = object : Player.Listener {
            override fun onTracksChanged(tracks: Tracks) {
                currentPlayer?.applySelectedTracks(
                    tracks = tracks,
                    context = context,
                    subtitles = subtitles,
                    selectedSubtitleUrl = selectedSubtitleUrl,
                    selectedAudioTrackId = selectedAudioTrackId,
                    isLektorEnabled = isLektorEnabled,
                    hasActiveTimeline = subtitleTimeline != null,
                    onAudioTracksChanged = currentOnAudioTracksChanged,
                    onEmbeddedSubtitlesChanged = currentOnEmbeddedSubtitlesDiscovered,
                )
            }
        }

        currentPlayer?.addListener(listener)
        currentPlayer?.let { listener.onTracksChanged(it.currentTracks) }

        onDispose {
            currentPlayer?.removeListener(listener)
        }
    }

    val defaultUserAgent = remember(context) {
        Util.getUserAgent(context, "Tiwi")
    }
    val playbackHeaders = remember(headers, defaultUserAgent) { resolvePlaybackHeaders(headers, defaultUserAgent) }
    val playbackHeaderRef = remember { AtomicReference(playbackHeaders) }
    SideEffect {
        playbackHeaderRef.set(playbackHeaders)
    }
    var appliedPlaybackHeaders by remember { mutableStateOf<Map<String, String>?>(null) }
    val dataSourceFactory = remember {
        OkHttpDataSource.Factory(createPlaybackOkHttpClient { playbackHeaderRef.get() })
            .setUserAgent(null)
    }
    val mediaDataSourceFactory = remember {
        DataSource.Factory { YoutubeChunkedDataSource(dataSourceFactory.createDataSource()) }
    }
    val prewarmedUrls = remember { java.util.concurrent.ConcurrentHashMap.newKeySet<String>() }

    LaunchedEffect(videoUrl, alternativeSources) {
        val candidates = selectPrefetchCandidates(
            alternatives = alternativeSources,
            currentUrl = videoUrl,
            alreadyWarmed = prewarmedUrls,
        ).onEach { prewarmedUrls.add(it.url) }
        if (candidates.isEmpty()) return@LaunchedEffect

        launch(Dispatchers.IO) {
            candidates.forEach { source ->
                val success = runCatchingReporting("PlayerPrefetch", "Warming an alternative source failed") {
                    val warmHeaders = source.headers.ifEmpty { playbackHeaders }
                    val warmClient = createPlaybackOkHttpClient { warmHeaders }
                    val request = Request.Builder()
                        .url(source.url)
                        .header("Range", "bytes=0-65535")
                        .build()
                    warmClient.newCall(request).execute().use { response ->
                        if (response.isSuccessful || response.code == 206) {
                            response.body.source().use { sourceBody ->
                                val buffer = ByteArray(16_384)
                                sourceBody.read(buffer, 0, buffer.size)
                            }
                            true
                        } else {
                            false
                        }
                    }
                }.getOrDefault(false)
                if (!success) prewarmedUrls.remove(source.url)
            }
        }
    }

    val subtitleTextColor = MaterialTheme.colorScheme.background.toArgb()
    val subtitleShadowColor = MaterialTheme.colorScheme.onBackground.toArgb()

    val fontResolver = LocalFontFamilyResolver.current
    val fontFamily = MaterialTheme.typography.bodyLarge.fontFamily
    val typeface = remember(fontResolver, fontFamily) {
        fontResolver.resolve(
            fontFamily = fontFamily,
            fontWeight = FontWeight.Bold,
        ).value as Typeface
    }

    LaunchedEffect(areSubtitlesVisible, mySubtitleViewRef) {
        val view = mySubtitleViewRef ?: return@LaunchedEffect
        view.visibility = if (areSubtitlesVisible) View.VISIBLE else View.GONE
        if (!areSubtitlesVisible) {
            view.setCues(emptyList())
        }
    }

    LaunchedEffect(subtitleStylePreferences, mySubtitleViewRef) {
        mySubtitleViewRef?.applySubtitleStylePreferences(subtitleStylePreferences, typeface)
    }

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { viewContext ->
            (android.view.LayoutInflater.from(viewContext)
                .inflate(R.layout.tiwi_player_view, null) as PlayerView).apply {
                playerViewRef = this
                frameFreezer.playerView = this
                // Keeps the surface and the Compose layout in step on Android 14.
                setEnableComposeSurfaceSyncWorkaround(true)
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                useController = false
                setKeepContentOnPlayerReset(false)

                subtitleView?.visibility = View.GONE
                subtitleView?.alpha = 0f

                val mySubtitleView = SubtitleView(viewContext).apply {
                    visibility = if (areSubtitlesVisible) View.VISIBLE else View.GONE
                    setApplyEmbeddedStyles(false)
                    setApplyEmbeddedFontSizes(false)
                    setStyle(
                        CaptionStyleCompat(
                            subtitleTextColor,
                            Color.TRANSPARENT,
                            Color.TRANSPARENT,
                            CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW,
                            subtitleShadowColor,
                            typeface,
                        ),
                    )
                    setBottomPaddingFraction(0.05f)
                }
                mySubtitleViewRef = mySubtitleView
                addView(
                    mySubtitleView,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    ),
                )

                dataSourceFactory.setDefaultRequestProperties(playbackHeaders)
                appliedPlaybackHeaders = playbackHeaders
                val mediaSourceFactory = DefaultMediaSourceFactory(mediaDataSourceFactory)
                val audioAttributes = AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build()

                val tier = DevicePerformanceTier.of(viewContext)
                val loadControl = buildLoadControl(tier)
                val trackSelector = DefaultTrackSelector(viewContext).apply {
                    setParameters(
                        buildUponParameters()
                            // Never pick a video track larger than the screen can show.
                            .setViewportSizeToPhysicalDisplaySize(viewContext, true)
                            .apply {
                                if (tier.isLow) setMaxVideoSize(LOW_TIER_MAX_WIDTH, LOW_TIER_MAX_HEIGHT)
                            },
                    )
                }

                val baseRenderersFactory = object : DefaultRenderersFactory(viewContext) {
                    override fun buildAudioSink(
                        context: android.content.Context,
                        enableFloatOutput: Boolean,
                        enableAudioOutputPlaybackParams: Boolean,
                    ): AudioSink? {
                        val sink = if (volumeNormalizationEnabled) {
                            DefaultAudioSink.Builder(context)
                                .setEnableFloatOutput(false)
                                .setEnableAudioOutputPlaybackParameters(enableAudioOutputPlaybackParams)
                                .setAudioProcessors(arrayOf(loudnessProcessor))
                                .build()
                        } else {
                            super.buildAudioSink(context, enableFloatOutput, enableAudioOutputPlaybackParams)
                        }
                        return sink?.let {
                            SpeechTapAudioSink(it, pcmOnly = volumeNormalizationEnabled) { mediaMs, loudnessDb ->
                                currentOnSpeechLoudness(mediaMs, loudnessDb)
                            }
                        }
                    }
                }
                val renderersFactory = baseRenderersFactory.apply {
                    // Try another decoder instead of failing when the preferred one cannot start.
                    setEnableDecoderFallback(true)
                    // Asynchronous codec queueing is only the default on API 31+.
                    if (tier.isLow) forceEnableMediaCodecAsynchronousQueueing()
                }
                val playerCreatedAtMs = SystemClock.elapsedRealtime()
                var hasStartedPlayback = false
                var transientRetries = 0
                val retryHandler = Handler(Looper.getMainLooper())
                val newPlayer = ExoPlayer.Builder(viewContext, renderersFactory)
                    .setMediaSourceFactory(mediaSourceFactory)
                    .setTrackSelector(trackSelector)
                    .setLoadControl(loadControl)
                    .setAudioAttributes(audioAttributes, true)
                    .build()
                    .apply {
                        addAnalyticsListener(PlaybackDiagnosticsListener())
                        addListener(
                            object : Player.Listener {
                                override fun onCues(cueGroup: CueGroup) {
                                    // Only use ExoPlayer's built-in cues if we are not directly rendering a SubtitleTimeline
                                    if (currentSubtitleTimelineState.value == null) {
                                        if (currentAreSubtitlesVisibleState.value) {
                                            mySubtitleView.setCues(cueGroup.toCleanCues())
                                        } else {
                                            mySubtitleView.setCues(emptyList())
                                        }
                                    }
                                }

                                override fun onMediaItemTransition(
                                    mediaItem: androidx.media3.common.MediaItem?,
                                    reason: Int,
                                ) {
                                    // A new source starts from scratch: no leftover retries, and its first
                                    // load failure must fail over instead of being retried in place.
                                    retryHandler.removeCallbacksAndMessages(null)
                                    hasStartedPlayback = false
                                    transientRetries = 0
                                }

                                override fun onPlaybackStateChanged(playbackState: Int) {
                                    PlaybackTelemetry.stateName(playbackState)?.let {
                                        Telemetry.instance.breadcrumb("playback", it)
                                    }
                                    onIsBufferingChanged(playbackState == Player.STATE_BUFFERING)
                                    if (playbackState == Player.STATE_READY) {
                                        hasStartedPlayback = true
                                        transientRetries = 0
                                    }
                                    if (playbackState == Player.STATE_ENDED) {
                                        if (hasNextEpisode && autoPlayNextEpisode) {
                                            onNextEpisodeRequested()
                                        } else {
                                            onPlaybackEnded()
                                        }
                                    }
                                }

                                override fun onPlayWhenReadyChanged(
                                    playWhenReady: Boolean,
                                    reason: Int,
                                ) =
                                    onIsPlayingChanged(playWhenReady)

                                override fun onPlayerError(error: PlaybackException) {
                                    Telemetry.instance.breadcrumb(
                                        "playback",
                                        "player_error",
                                        PlaybackTelemetry.errorData(error, videoUrl),
                                    )
                                    // A dropped connection mid-session is retried in place at the same position.
                                    // Failing over would switch the viewer to another source and blame a healthy one.
                                    if (hasStartedPlayback && isTransientNetworkError(error.errorCode) &&
                                        transientRetries < MAX_TRANSIENT_RETRIES
                                    ) {
                                        val delayMs = transientRetryDelayMs(transientRetries++)
                                        onIsBufferingChanged(true)
                                        retryHandler.postDelayed({
                                            runCatching { this@apply.prepare() }
                                        }, delayMs)
                                        return
                                    }
                                    // Offline: every source would fail the same way. Say so instead of burning
                                    // through all of them and blaming the providers.
                                    if (isStreamFailure(error.errorCode) && !isDeviceOnline(viewContext)) {
                                        currentOnConnectionLost()
                                        return
                                    }
                                    onPlayerError(isStreamFailure(error.errorCode))
                                }

                                override fun onRenderedFirstFrame() {
                                    Telemetry.instance.breadcrumb(
                                        "playback",
                                        "first_frame",
                                        mapOf(
                                            "ms" to (SystemClock.elapsedRealtime() - playerCreatedAtMs).toString(),
                                            "host" to redactUrl(videoUrl),
                                        ),
                                    )
                                }

                                override fun onVideoSizeChanged(videoSize: VideoSize) {
                                    requestLayout()
                                    invalidate()
                                }
                            },
                        )

                        setMediaSource(
                            buildMediaSource(
                                videoUrl = videoUrl,
                                audioUrl = audioUrl,
                                subtitles = subtitles,
                                mediaSourceFactory = mediaSourceFactory,
                            ),
                        )
                        prepare()
                        if (initialPositionMs > 0) seekTo(initialPositionMs)
                        setPlaybackSpeed(playbackSpeed)
                        playWhenReady = isPlaying

                        if (duration != C.TIME_UNSET && duration > 0) {
                            onDurationProvided(duration)
                        }
                        onPlayerProvided(WeakReference<Player>(this))
                    }
                this.player = newPlayer
                player = newPlayer
                // The previous session may still be alive while the player is rebuilt
                mediaSession = MediaSession.Builder(viewContext, newPlayer)
                    .setId("player-${System.nanoTime()}")
                    .build()
            }
        },
        update = { view ->
            view.resizeMode = aspectRatioToResizeMode(aspectRatioMode)

            val currentPlayer = view.player as? ExoPlayer
            val currentUri = currentPlayer?.currentMediaItem?.localConfiguration?.uri?.toString()
            val headersChanged = appliedPlaybackHeaders != playbackHeaders
            dataSourceFactory.setDefaultRequestProperties(playbackHeaders)

            // Subtitles that arrive later (downloaded, prefetched) are drawn from the SubtitleTimeline, so a
            // change of the subtitle list must never rebuild and re-prepare the video.
            if (currentPlayer != null && needsReprepare(currentUri, videoUrl, headersChanged)) {
                val currentPosition =
                    if (currentUri == videoUrl) currentPlayer.currentPosition else startPositionMs
                val playWhenReady = currentPlayer.playWhenReady

                appliedPlaybackHeaders = playbackHeaders
                val mediaSourceFactory = DefaultMediaSourceFactory(mediaDataSourceFactory)

                currentPlayer.setMediaSource(
                    buildMediaSource(
                        videoUrl = videoUrl,
                        audioUrl = audioUrl,
                        subtitles = subtitles,
                        mediaSourceFactory = mediaSourceFactory,
                    ),
                    currentPosition,
                )
                currentPlayer.prepare()
                if (currentPosition > 0) currentPlayer.seekTo(currentPosition)
                currentPlayer.setPlaybackSpeed(playbackSpeed)
                currentPlayer.playWhenReady = playWhenReady
            }
        },
        onRelease = { view ->
            if (frameFreezer.playerView === view) frameFreezer.playerView = null
            mediaSession?.release()
            mediaSession = null
            view.player?.release()
            player = null
        },
    )
}

@OptIn(UnstableApi::class)
private fun aspectRatioToResizeMode(aspectRatioMode: Int): Int = when (aspectRatioMode) {
    PlayerConstants.AspectRatio.FIT -> AspectRatioFrameLayout.RESIZE_MODE_FIT
    PlayerConstants.AspectRatio.CROP -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
    PlayerConstants.AspectRatio.STRETCH -> AspectRatioFrameLayout.RESIZE_MODE_FILL
    else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
}

private const val LOW_TIER_MAX_WIDTH = 1920
private const val LOW_TIER_MAX_HEIGHT = 1080

/**
 * Loads as far ahead as memory allows. The byte budget is the real limit: a high-bitrate source otherwise
 * fills the heap, which is what kills 1 GB TVs. The minimum and maximum durations are equal so the buffer is
 * topped up all the time; a lower minimum would let it drain to that point before loading resumes.
 */
@OptIn(UnstableApi::class)
internal fun buildLoadControl(tier: DevicePerformanceTier): DefaultLoadControl =
    DefaultLoadControl.Builder()
        .setBufferDurationsMs(
            MAX_BUFFER_MS,
            MAX_BUFFER_MS,
            BUFFER_FOR_PLAYBACK_MS,
            BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS,
        )
        .setTargetBufferBytes(targetBufferBytes(tier, Runtime.getRuntime().maxMemory()))
        .setPrioritizeTimeOverSizeThresholds(false)
        .build()

/** The media buffer lives on the heap, so it never takes more than a third of it. */
internal fun targetBufferBytes(tier: DevicePerformanceTier, maxHeapBytes: Long): Int {
    val tierBytes = when (tier) {
        DevicePerformanceTier.LOW -> 24 * MB
        DevicePerformanceTier.MEDIUM -> 96 * MB
        DevicePerformanceTier.HIGH -> 192 * MB
    }
    return minOf(tierBytes.toLong(), maxHeapBytes / 3).toInt()
}

private const val MAX_BUFFER_MS = 10 * 60_000
private const val BUFFER_FOR_PLAYBACK_MS = 2_000

/** Resuming with too little buffered only leads to the next stall. Stays well below [STALL_TIMEOUT_MS]. */
private const val BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS = 5_000
private const val MB = 1024 * 1024
private const val SCREENSAVER_TAG = "PlayerScreensaver"
