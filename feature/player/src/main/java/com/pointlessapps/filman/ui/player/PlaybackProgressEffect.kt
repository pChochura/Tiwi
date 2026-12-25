package com.pointlessapps.filman.ui.player

import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.text.Cue
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.SubtitleView
import com.pointlessapps.filman.player.lektor.model.SubtitleCue
import com.pointlessapps.filman.player.lektor.model.SubtitleTimeline
import kotlinx.coroutines.delay

/** Reports position and duration of [player] and draws [subtitleTimeline] on [subtitleView] in step with it. */
@OptIn(UnstableApi::class)
@Composable
internal fun PlaybackProgressEffect(
    player: Player?,
    videoUrl: String,
    isPlaying: Boolean,
    startPositionMs: Long,
    subtitleView: SubtitleView?,
    subtitleTimeline: SubtitleTimeline?,
    areSubtitlesVisible: Boolean,
    onDurationProvided: (Long) -> Unit,
    onCurrentPositionChanged: (Long) -> Unit,
) {
    val currentOnDurationProvided by rememberUpdatedState(onDurationProvided)
    val currentOnPositionChanged by rememberUpdatedState(onCurrentPositionChanged)
    val currentStartPositionMs by rememberUpdatedState(startPositionMs)

    // videoUrl restarts the loop, so the new source reports its duration again.
    LaunchedEffect(player, isPlaying, subtitleTimeline, areSubtitlesVisible, subtitleView, videoUrl) {
        val currentPlayer = player ?: return@LaunchedEffect
        var lastRenderedCues: List<SubtitleCue>? = null
        var lastPositionReportAt = 0L
        var lastReportedDurationMs = C.TIME_UNSET
        try {
            while (true) {
                val pos = currentPlayer.currentPosition
                val now = SystemClock.elapsedRealtime()
                // Position and duration feed the UI, which does not need frame accuracy.
                if (now - lastPositionReportAt >= POSITION_REPORT_INTERVAL_MS) {
                    lastPositionReportAt = now
                    // The duration rarely changes; reporting it every tick only triggers needless work upstream.
                    val duration = currentPlayer.duration
                    if (duration != C.TIME_UNSET && duration != lastReportedDurationMs) {
                        lastReportedDurationMs = duration
                        currentOnDurationProvided(duration)
                    }
                    if (!(pos == 0L && currentStartPositionMs > 0 && currentPlayer.playbackState == Player.STATE_BUFFERING)) {
                        currentOnPositionChanged(pos)
                    }
                }

                // Direct timeline rendering for external subtitles
                var waitMs = POSITION_REPORT_INTERVAL_MS
                if (subtitleView != null) {
                    if (subtitleTimeline != null && areSubtitlesVisible) {
                        val active = subtitleTimeline.activeCuesAt(pos)
                        if (active != lastRenderedCues) {
                            lastRenderedCues = active
                            subtitleView.setCues(active.map { it.toMediaCue() })
                        }
                        // Sleep until the next cue appears or disappears instead of polling.
                        if (currentPlayer.isPlaying) {
                            subtitleTimeline.nextChangeAfter(pos)?.let { next ->
                                val speed = currentPlayer.playbackParameters.speed.coerceAtLeast(0.25f)
                                waitMs = ((next - pos) / speed).toLong()
                                    .coerceIn(MIN_WAIT_MS, POSITION_REPORT_INTERVAL_MS)
                            }
                        }
                    } else if (lastRenderedCues != null || !areSubtitlesVisible) {
                        lastRenderedCues = null
                        subtitleView.setCues(emptyList())
                    }
                }
                delay(waitMs)
            }
        } finally {
            if (!areSubtitlesVisible || subtitleTimeline == null) {
                subtitleView?.setCues(emptyList())
            }
        }
    }
}

@OptIn(UnstableApi::class)
private fun SubtitleCue.toMediaCue(): Cue {
    val styled: CharSequence = if (text.contains('<')) {
        android.text.Html.fromHtml(text, android.text.Html.FROM_HTML_MODE_LEGACY)
    } else {
        text
    }
    return Cue.Builder().setText(styled).build()
}

/** How often the UI position is refreshed; subtitles are scheduled separately from cue boundaries. */
private const val POSITION_REPORT_INTERVAL_MS = 250L
private const val MIN_WAIT_MS = 16L
