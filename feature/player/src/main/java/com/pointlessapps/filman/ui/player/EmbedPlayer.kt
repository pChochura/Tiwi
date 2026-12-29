package com.pointlessapps.filman.ui.player

import android.graphics.Typeface
import android.view.View
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.ui.SubtitleView
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.pointlessapps.filman.core.ui.R
import com.pointlessapps.filman.data.model.SubtitleStylePreferences
import com.pointlessapps.filman.data.telemetry.Telemetry
import com.pointlessapps.filman.data.telemetry.runCatchingReporting
import com.pointlessapps.filman.player.lektor.model.SubtitleTimeline
import com.pointlessapps.filman.ui.core.LocalScreensaverVisible
import com.pointlessapps.filman.ui.core.WebViewPointer
import com.pointlessapps.filman.ui.theme.spacing
import java.lang.ref.WeakReference

/**
 * Counterpart of [Player] for sources that are a web page. The page stays covered until the film itself plays,
 * so the viewer only ever sees the native loader and then the film. The one exception is a browser check that
 * asks for a person: [isChallengeVisible] is then set and the page is shown with a pointer to answer it.
 *
 * Must be recreated for another [videoUrl].
 */
@OptIn(UnstableApi::class)
@Composable
internal fun EmbedPlayer(
    videoUrl: String,
    headers: Map<String, String>,
    startPositionMs: Long,
    playbackSpeed: Float,
    aspectRatioMode: Int,
    subtitleStylePreferences: SubtitleStylePreferences,
    subtitleTimeline: SubtitleTimeline?,
    areSubtitlesVisible: Boolean,
    isPlaying: Boolean,
    isChallengeVisible: Boolean,
    onChallengeVisibleChanged: (Boolean) -> Unit,
    onEnded: () -> Unit,
    onIsPlayingChanged: (Boolean) -> Unit,
    onIsBufferingChanged: (Boolean) -> Unit,
    onDurationProvided: (Long) -> Unit,
    onCurrentPositionChanged: (Long) -> Unit,
    onPlayerProvided: (WeakReference<Player>) -> Unit,
    onPlayerError: (providerFault: Boolean) -> Unit,
    onLoadTimeout: () -> Unit,
    onConnectionLost: () -> Unit,
    onUnhealthy: () -> Unit,
) {
    val context = LocalContext.current
    val currentOnChallengeVisibleChanged by rememberUpdatedState(onChallengeVisibleChanged)
    val currentOnEnded by rememberUpdatedState(onEnded)
    val currentOnIsPlayingChanged by rememberUpdatedState(onIsPlayingChanged)
    val currentOnIsBufferingChanged by rememberUpdatedState(onIsBufferingChanged)
    val currentOnPlayerError by rememberUpdatedState(onPlayerError)
    val currentOnConnectionLost by rememberUpdatedState(onConnectionLost)
    var hasStarted by remember { mutableStateOf(false) }

    // The WebView provider can be missing or too old on some TVs.
    val player = remember {
        runCatchingReporting("EmbedPlayer", "Creating the WebView failed") {
            if (!WebVideoPlayer.isSupported()) return@runCatchingReporting null
            WebVideoPlayer(
                context = context,
                pageUrl = videoUrl,
                headers = headers,
                startPositionMs = startPositionMs,
                playWhenReady = isPlaying,
                onChallengeChanged = { currentOnChallengeVisibleChanged(it) },
            )
        }.getOrNull()
    }

    DisposableEffect(player) {
        if (player == null) {
            currentOnPlayerError(false)
            return@DisposableEffect onDispose {}
        }
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                PlaybackTelemetry.stateName(playbackState)?.let { Telemetry.instance.breadcrumb("playback", it) }
                currentOnIsBufferingChanged(playbackState == Player.STATE_BUFFERING)
                if (playbackState == Player.STATE_READY) hasStarted = true
                if (playbackState == Player.STATE_ENDED) currentOnEnded()
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) =
                currentOnIsPlayingChanged(playWhenReady)

            override fun onPlayerError(error: PlaybackException) {
                Telemetry.instance.breadcrumb(
                    "playback",
                    "player_error",
                    PlaybackTelemetry.errorData(error, videoUrl),
                )
                if (isStreamFailure(error.errorCode) && !isDeviceOnline(context)) {
                    currentOnConnectionLost()
                } else {
                    currentOnPlayerError(isStreamFailure(error.errorCode))
                }
            }
        }
        player.addListener(listener)
        val mediaSession = MediaSession.Builder(context, player)
            .setId("player-${System.nanoTime()}")
            .build()
        currentOnIsBufferingChanged(true)
        onPlayerProvided(WeakReference(player))
        onDispose {
            currentOnChallengeVisibleChanged(false)
            mediaSession.release()
            player.removeListener(listener)
            player.release()
        }
    }
    if (player == null) return

    LaunchedEffect(isPlaying) { player.playWhenReady = isPlaying }
    LaunchedEffect(playbackSpeed) { player.setPlaybackSpeed(playbackSpeed) }
    LaunchedEffect(aspectRatioMode) { player.setAspectRatio(aspectRatioMode) }

    // Leaving the app (another app opened, Home pressed, screen off) must stop playback.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        player.pause()
        player.view.onPause()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { player.view.onResume() }

    PlaybackHealthEffect(
        player = player,
        videoUrl = videoUrl,
        // A failed page never becomes ready either, and its error is already handled.
        onLoadTimeout = { if (player.playerError == null) onLoadTimeout() },
        onUnhealthy = onUnhealthy,
        paused = LocalScreensaverVisible.current || isChallengeVisible,
    )

    val subtitleView = remember {
        SubtitleView(context).apply {
            setApplyEmbeddedStyles(false)
            setApplyEmbeddedFontSizes(false)
        }
    }
    val fontResolver = LocalFontFamilyResolver.current
    val fontFamily = MaterialTheme.typography.bodyLarge.fontFamily
    val typeface = remember(fontResolver, fontFamily) {
        fontResolver.resolve(fontFamily = fontFamily, fontWeight = FontWeight.Bold).value as Typeface
    }
    LaunchedEffect(subtitleStylePreferences, typeface) {
        subtitleView.applySubtitleStylePreferences(subtitleStylePreferences, typeface)
    }
    PlaybackProgressEffect(
        player = player,
        videoUrl = videoUrl,
        isPlaying = isPlaying,
        startPositionMs = startPositionMs,
        subtitleView = subtitleView,
        subtitleTimeline = subtitleTimeline,
        areSubtitlesVisible = areSubtitlesVisible,
        onDurationProvided = onDurationProvided,
        onCurrentPositionChanged = onCurrentPositionChanged,
    )

    Box(Modifier.fillMaxSize()) {
        AndroidView(modifier = Modifier.fillMaxSize(), factory = { player.view })

        if (isChallengeVisible) {
            WebViewPointer(player.view)
            Text(
                text = stringResource(R.string.player_embed_challenge),
                style = MaterialTheme.typography.titleMedium,
                color = Color.White,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .background(Color.Black.copy(alpha = 0.72f))
                    .padding(MaterialTheme.spacing.medium),
            )
        } else if (!hasStarted) {
            Box(Modifier.fillMaxSize().background(Color.Black))
        }

        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { subtitleView },
            update = { it.visibility = if (areSubtitlesVisible) View.VISIBLE else View.GONE },
        )
    }
}
