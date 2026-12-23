package com.pointlessapps.filman.ui.player

import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.HttpDataSource
import com.pointlessapps.filman.data.api.redactUrl

internal object PlaybackTelemetry {

    /** Only the transitions worth a breadcrumb; idle is not interesting. */
    fun stateName(playbackState: Int): String? = when (playbackState) {
        Player.STATE_BUFFERING -> "buffering"
        Player.STATE_READY -> "ready"
        Player.STATE_ENDED -> "ended"
        else -> null
    }

    /** Error code name, cause class and HTTP status of a [PlaybackException]. No URLs or headers. */
    fun errorData(error: PlaybackException, videoUrl: String?): Map<String, String?> {
        val cause = generateSequence(error.cause) { it.cause }.firstOrNull()
        val http = generateSequence<Throwable>(error) { it.cause }
            .filterIsInstance<HttpDataSource.InvalidResponseCodeException>()
            .firstOrNull()
        return mapOf(
            "code" to error.errorCodeName,
            "cause" to (cause ?: error)::class.java.simpleName,
            "http_status" to http?.responseCode?.toString(),
            "host" to redactUrl(videoUrl),
        )
    }

    /** More than 1% of a meaningful number of frames was dropped. */
    fun isDroppingFrames(rendered: Int, dropped: Int): Boolean {
        val total = rendered + dropped
        return total >= MIN_FRAMES_TO_JUDGE && dropped * 100L > total
    }

    /** About 40 seconds of film; shorter sessions are dominated by start-up. */
    private const val MIN_FRAMES_TO_JUDGE = 1_000

    fun protocol(url: String?): String = when {
        url == null -> "unknown"
        url.substringBefore('?').endsWith(".m3u8", ignoreCase = true) -> "hls"
        url.substringBefore('?').endsWith(".mpd", ignoreCase = true) -> "dash"
        else -> "progressive"
    }
}
