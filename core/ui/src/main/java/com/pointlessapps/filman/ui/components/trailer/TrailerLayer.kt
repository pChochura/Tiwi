package com.pointlessapps.filman.ui.components.trailer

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
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import com.pointlessapps.filman.data.api.createPlaybackOkHttpClient
import kotlinx.coroutines.delay
import com.pointlessapps.filman.data.telemetry.Diag

/**
 * Plays a trailer, muted unless [withSound], scaled to cover the whole area like the backdrop it replaces. The
 * caller keeps the image visible until [onFirstFrame] reports that a frame reached the screen.
 * Nothing is drawn when the stream cannot be played; [onFailed] then gets the position reached,
 * which can be passed as [startPositionMs] of a fresh stream.
 *
 * The video pauses while [playing] is false, while the app is in the background and while
 * another window (a dialog, the screensaver, a menu) has the focus.
 *
 * The network setup matches the "Watch trailer" player (OkHttp over HTTP/1.1 with the app user
 * agent), because YouTube's stream servers reject some clients.
 */
@OptIn(UnstableApi::class)
@Composable
fun TrailerLayer(
    streamUrl: String,
    onFirstFrame: () -> Unit,
    modifier: Modifier = Modifier,
    playing: Boolean = true,
    onEnded: () -> Unit = {},
    withSound: Boolean = false,
    /** Sound of a stream that has none of its own. Ignored when muted. */
    audioUrl: String? = null,
    startPositionMs: Long = 0L,
    onFailed: (positionMs: Long) -> Unit = {},
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentOnFirstFrame by rememberUpdatedState(onFirstFrame)
    val currentOnEnded by rememberUpdatedState(onEnded)
    val currentOnFailed by rememberUpdatedState(onFailed)
    var videoSize by remember(streamUrl) { mutableStateOf(VideoSize.UNKNOWN) }
    var failed by remember(streamUrl) { mutableStateOf(false) }
    var rendered by remember(streamUrl) { mutableStateOf(false) }

    val player = remember(streamUrl) {
        val headers = mapOf("User-Agent" to Util.getUserAgent(context, "Tiwi"))
        val dataSourceFactory = OkHttpDataSource.Factory(createPlaybackOkHttpClient { headers })
            .setUserAgent(null)
        val mediaSourceFactory = DefaultMediaSourceFactory(
            DataSource.Factory { YoutubeChunkedDataSource(dataSourceFactory.createDataSource()) },
        )
        // When muted, no audio track is selected or downloaded.
        val trackSelector = DefaultTrackSelector(context).apply {
            setParameters(
                buildUponParameters()
                    .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, !withSound)
                    .setViewportSizeToPhysicalDisplaySize(context, true),
            )
        }
        ExoPlayer.Builder(context)
            .setMediaSourceFactory(mediaSourceFactory)
            .setTrackSelector(trackSelector)
            .build()
            .apply {
                if (withSound) {
                    setAudioAttributes(MOVIE_AUDIO, /* handleAudioFocus = */ true)
                } else {
                    volume = 0f
                }
                repeatMode = Player.REPEAT_MODE_OFF
                val video = mediaSourceFactory.createMediaSource(MediaItem.fromUri(streamUrl))
                val audio = audioUrl?.takeIf { withSound }
                    ?.let { mediaSourceFactory.createMediaSource(MediaItem.fromUri(it)) }
                setMediaSource(if (audio == null) video else MergingMediaSource(true, video, audio), startPositionMs)
                playWhenReady = false
                prepare()
            }
    }

    val lifecycleState by lifecycleOwner.lifecycle.currentStateAsState()
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    val shouldPlay = playing && windowFocused && lifecycleState.isAtLeast(Lifecycle.State.STARTED)
    LaunchedEffect(player, shouldPlay) {
        player.playWhenReady = shouldPlay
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

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) currentOnEnded()
            }

            override fun onPlayerError(error: PlaybackException) {
                Diag.w(TAG, "Trailer playback failed (${error.errorCodeName})", error)
                failed = true
                val position = player.currentPosition
                player.stop()
                currentOnFailed(position)
            }
        }
        player.addListener(listener)
        onDispose {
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

/**
 * Alpha of a trailer layer that is not shown yet. Never zero: a TextureView that is not drawn
 * gets no surface, so the player would never render the first frame.
 */
const val HIDDEN_TRAILER_ALPHA = 0.01f

/**
 * Fades the content into solid black over its bottom [share], so a video placed above a black
 * section ends without a visible edge.
 */
fun Modifier.fadeToBlackAtBottom(share: Float = 0.35f): Modifier = drawWithCache {
    val brush = Brush.verticalGradient(
        0f to Color.Transparent,
        1f - share to Color.Transparent,
        1f - share / 3f to Color.Black.copy(alpha = 0.7f),
        1f to Color.Black,
    )
    onDrawWithContent {
        drawContent()
        drawRect(brush)
    }
}

private val LETTERBOX_SAMPLE_DELAYS_MS = listOf(1_200L, 2_500L, 4_000L, 7_000L)
private val MOVIE_AUDIO = AudioAttributes.Builder()
    .setUsage(C.USAGE_MEDIA)
    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
    .build()
private const val SAMPLE_WIDTH = 160
private const val SAMPLE_HEIGHT = 90

private const val TAG = "Trailer"
private const val DEFAULT_RATIO = 16f / 9f
