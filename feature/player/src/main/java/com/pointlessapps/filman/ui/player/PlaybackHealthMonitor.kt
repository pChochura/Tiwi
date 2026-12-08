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
internal const val STALL_TIMEOUT_MS = 12_000L
internal const val REBUFFER_WINDOW_MS = 60_000L
internal const val REBUFFER_LIMIT = 3
private const val SEEK_GRACE_MS = 3_000L
private const val POLL_MS = 500L
private const val COOLDOWN_MS = 30_000L

internal enum class PlaybackHealthVerdict { OK, LOAD_TIMEOUT, UNHEALTHY }

/**
 * Decides when the active source is too slow to keep. Pure logic, driven by timestamps so it is testable.
 * Seeks are ignored because the buffering they cause is not the source's fault.
 */
internal class PlaybackHealthTracker(private val startedAt: Long) {
    private var hasPlayed = false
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

            Player.STATE_BUFFERING -> if (hasPlayed && playWhenReady && bufferingSince == null &&
                now - lastSeekAt > SEEK_GRACE_MS
            ) {
                bufferingSince = now
                rebuffers.addLast(now)
            }

            else -> bufferingSince = null
        }
    }

    fun evaluate(now: Long): PlaybackHealthVerdict {
        if (now < quietUntil) return PlaybackHealthVerdict.OK
        if (!hasPlayed) {
            return if (now - startedAt > LOAD_TIMEOUT_MS) {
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
) {
    val currentOnLoadTimeout by rememberUpdatedState(onLoadTimeout)
    val currentOnUnhealthy by rememberUpdatedState(onUnhealthy)

    LaunchedEffect(player, videoUrl) {
        val exo = player ?: return@LaunchedEffect
        val tracker = PlaybackHealthTracker(SystemClock.elapsedRealtime())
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
