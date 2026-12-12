package com.pointlessapps.filman.ui.player

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.delay

internal const val LOAD_TIMEOUT_MS = 10_000L
internal const val SLOW_HOST_LOAD_TIMEOUT_MS = 40_000L
internal const val STALL_TIMEOUT_MS = 12_000L
internal const val REBUFFER_WINDOW_MS = 60_000L
internal const val REBUFFER_LIMIT = 3
private const val SEEK_GRACE_MS = 3_000L
private const val POLL_MS = 500L
private const val COOLDOWN_MS = 30_000L

private val SLOW_START_HOSTS = listOf(
    "googleusercontent.com",
    "pixeldrain.",
    "cloudflarestorage.com",
    "r2.dev",
)

/**
 * Direct multi-gigabyte files (4KHDHub, Pixeldrain, R2) need much longer than HLS to reach the first frame,
 * so they get a longer load window. Mirrors `loadTimeoutFor` in web/src/data/api/playbackHealth.js.
 */
internal fun loadTimeoutFor(url: String): Long {
    val lower = url.lowercase()
    val host = runCatching { java.net.URI(lower).host }.getOrNull().orEmpty()
    val slow = SLOW_START_HOSTS.any { host.contains(it) } || lower.substringBefore('?').endsWith(".mkv")
    return if (slow) SLOW_HOST_LOAD_TIMEOUT_MS else LOAD_TIMEOUT_MS
}

internal enum class PlaybackHealthVerdict { OK, LOAD_TIMEOUT, UNHEALTHY }

/**
 * Decides when the active source is too slow to keep. Pure logic, driven by timestamps so it is testable.
 * Seeks are ignored because the buffering they cause is not the source's fault.
 * The load clock restarts at the first BUFFERING state, when the player actually begins loading.
 */
internal class PlaybackHealthTracker(
    private val startedAt: Long,
    private val loadTimeoutMs: Long = LOAD_TIMEOUT_MS,
) {
    private var hasPlayed = false
    private var loadStartedAt: Long? = null
    private var bufferingSince: Long? = null
    private var lastSeekAt = Long.MIN_VALUE / 2
    private val rebuffers = ArrayDeque<Long>()
    private var quietUntil = Long.MIN_VALUE

    fun onSeek(now: Long) {
        lastSeekAt = now
        bufferingSince = null
    }

    fun onState(state: Int, playWhenReady: Boolean, now: Long) {
        when (state) {
            Player.STATE_READY -> {
                hasPlayed = true
                bufferingSince = null
            }

            Player.STATE_BUFFERING -> {
                if (!hasPlayed && loadStartedAt == null) loadStartedAt = now
                if (hasPlayed && playWhenReady && bufferingSince == null &&
                    now - lastSeekAt > SEEK_GRACE_MS
                ) {
                    bufferingSince = now
                    rebuffers.addLast(now)
                }
            }

            else -> bufferingSince = null
        }
    }

    fun evaluate(now: Long): PlaybackHealthVerdict {
        if (now < quietUntil) return PlaybackHealthVerdict.OK
        if (!hasPlayed) {
            return if (now - (loadStartedAt ?: startedAt) > loadTimeoutMs) {
                quietUntil = now + COOLDOWN_MS
                PlaybackHealthVerdict.LOAD_TIMEOUT
            } else {
                PlaybackHealthVerdict.OK
            }
        }
        while (rebuffers.isNotEmpty() && now - rebuffers.first() > REBUFFER_WINDOW_MS) {
            rebuffers.removeFirst()
        }
        val stalled = bufferingSince?.let { now - it > STALL_TIMEOUT_MS } == true
        if (stalled || rebuffers.size >= REBUFFER_LIMIT) {
            rebuffers.clear()
            bufferingSince = null
            quietUntil = now + COOLDOWN_MS
            return PlaybackHealthVerdict.UNHEALTHY
        }
        return PlaybackHealthVerdict.OK
    }
}

@Composable
internal fun PlaybackHealthEffect(
    player: ExoPlayer?,
    videoUrl: String,
    onLoadTimeout: () -> Unit,
    onUnhealthy: () -> Unit,
    // The player is stopped on purpose (screensaver). The check restarts when this turns false.
    paused: Boolean = false,
) {
    val currentOnLoadTimeout by rememberUpdatedState(onLoadTimeout)
    val currentOnUnhealthy by rememberUpdatedState(onUnhealthy)

    LaunchedEffect(player, videoUrl, paused) {
        if (paused) return@LaunchedEffect
        val exo = player ?: return@LaunchedEffect
        val tracker = PlaybackHealthTracker(SystemClock.elapsedRealtime(), loadTimeoutFor(videoUrl))
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                tracker.onState(playbackState, exo.playWhenReady, SystemClock.elapsedRealtime())
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int,
            ) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK ||
                    reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT
                ) {
                    tracker.onSeek(SystemClock.elapsedRealtime())
                }
            }
        }
        exo.addListener(listener)
        try {
            val loadedUri = exo.currentMediaItem?.localConfiguration?.uri?.toString()
            if (loadedUri == videoUrl) {
                tracker.onState(exo.playbackState, exo.playWhenReady, SystemClock.elapsedRealtime())
            }
            while (true) {
                delay(POLL_MS)
                when (tracker.evaluate(SystemClock.elapsedRealtime())) {
                    PlaybackHealthVerdict.LOAD_TIMEOUT -> currentOnLoadTimeout()
                    PlaybackHealthVerdict.UNHEALTHY -> currentOnUnhealthy()
                    PlaybackHealthVerdict.OK -> Unit
                }
            }
        } finally {
            exo.removeListener(listener)
        }
    }
}
