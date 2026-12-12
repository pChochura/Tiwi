package com.pointlessapps.filman.ui.screensaver

import android.util.Log
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.requiredSize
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import com.pointlessapps.filman.data.api.createPlaybackOkHttpClient
import kotlinx.coroutines.delay

/**
 * Plays a trailer muted, scaled to cover the whole area like the backdrop it replaces. The
 * caller keeps the image visible until [onFirstFrame] reports that a frame reached the screen.
 * Nothing is drawn, and [onFirstFrame] never fires, when the stream cannot be played.
 *
 * The network setup matches the "Watch trailer" player (OkHttp over HTTP/1.1 with the app user
 * agent), because YouTube's stream servers reject some clients.
 */
@OptIn(UnstableApi::class)
@Composable
internal fun TrailerLayer(
    streamUrl: String,
    onFirstFrame: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentOnFirstFrame by rememberUpdatedState(onFirstFrame)
    var videoSize by remember(streamUrl) { mutableStateOf(VideoSize.UNKNOWN) }
    var failed by remember(streamUrl) { mutableStateOf(false) }
    var rendered by remember(streamUrl) { mutableStateOf(false) }

    val player = remember(streamUrl) {
        val headers = mapOf("User-Agent" to Util.getUserAgent(context, "Tiwi"))
        val dataSourceFactory = OkHttpDataSource.Factory(createPlaybackOkHttpClient { headers })
            .setUserAgent(null)
        // Muted, so no audio track is selected or downloaded.
        val trackSelector = DefaultTrackSelector(context).apply {
            setParameters(
                buildUponParameters()
                    .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                    .setViewportSizeToPhysicalDisplaySize(context, true),
            )
        }
        ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .setTrackSelector(trackSelector)
            .build()
            .apply {
                volume = 0f
                repeatMode = Player.REPEAT_MODE_OFF
                setMediaItem(MediaItem.fromUri(streamUrl))
                playWhenReady = true
                prepare()
            }
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() {
                Log.d(TAG, "First frame rendered")
                rendered = true
                currentOnFirstFrame()
            }

            override fun onVideoSizeChanged(size: VideoSize) {
                videoSize = size
            }

            override fun onPlayerError(error: PlaybackException) {
                Log.w(TAG, "Trailer playback failed (${error.errorCodeName})", error)
                failed = true
                player.stop()
            }
        }
        val lifecycleObserver = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> player.pause()
                Lifecycle.Event.ON_START -> player.play()
                else -> Unit
            }
        }
        player.addListener(listener)
        lifecycleOwner.lifecycle.addObserver(lifecycleObserver)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(lifecycleObserver)
            player.removeListener(listener)
            player.release()
        }
    }

    if (failed) return

    // Trailers often carry black bars inside the frame. A few frames are sampled and the video
    // is zoomed until the bars leave the screen.
    var textureView by remember(streamUrl) { mutableStateOf<TextureView?>(null) }
    var letterbox by remember(streamUrl) { mutableStateOf<Letterbox?>(null) }
    LaunchedEffect(textureView, rendered) {
        val view = textureView ?: return@LaunchedEffect
        if (!rendered) return@LaunchedEffect
        for (delayMs in LETTERBOX_SAMPLE_DELAYS_MS) {
            delay(delayMs)
            val sample = view.sampleLetterbox() ?: continue
            val current = letterbox
            // The smallest bars seen win: a dark scene must not zoom in further.
            letterbox = if (current == null) {
                sample
            } else {
                Letterbox(
                    vertical = minOf(current.vertical, sample.vertical),
                    horizontal = minOf(current.horizontal, sample.horizontal),
                )
            }
            Log.d(TAG, "Letterbox sample $sample, using $letterbox")
        }
    }
    val zoom by animateFloatAsState(
        targetValue = letterbox?.scale ?: 1f,
        animationSpec = tween(600),
        label = "Trailer zoom",
    )

    BoxWithConstraints(
        modifier = modifier.clipToBounds(),
        contentAlignment = Alignment.Center,
    ) {
        val ratio = videoSize.takeIf { it.width > 0 && it.height > 0 }
            ?.let { it.width * it.pixelWidthHeightRatio / it.height }
            ?: DEFAULT_RATIO
        // Cover the area: the side that would leave a gap grows, the overflow is clipped.
        val width = maxOf(maxWidth, maxHeight * ratio)
        val height = maxOf(maxHeight, maxWidth / ratio)
        AndroidView(
            modifier = Modifier
                .requiredSize(width, height)
                .graphicsLayer {
                    scaleX = zoom
                    scaleY = zoom
                },
            factory = { TextureView(it).also { view -> textureView = view } },
            update = { player.setVideoTextureView(it) },
        )
    }
}

/** Reads a small copy of the shown frame and looks for black bars in it. */
private fun TextureView.sampleLetterbox(): Letterbox? {
    if (!isAvailable) return null
    val bitmap = getBitmap(SAMPLE_WIDTH, SAMPLE_HEIGHT) ?: return null
    return try {
        val pixels = IntArray(SAMPLE_WIDTH * SAMPLE_HEIGHT)
        bitmap.getPixels(pixels, 0, SAMPLE_WIDTH, 0, 0, SAMPLE_WIDTH, SAMPLE_HEIGHT)
        LetterboxDetector.detect(pixels, SAMPLE_WIDTH, SAMPLE_HEIGHT)
    } finally {
        bitmap.recycle()
    }
}

private val LETTERBOX_SAMPLE_DELAYS_MS = listOf(1_200L, 2_500L, 4_000L, 7_000L)
private const val SAMPLE_WIDTH = 160
private const val SAMPLE_HEIGHT = 90

private const val TAG = "ScreensaverTrailer"
private const val DEFAULT_RATIO = 16f / 9f
