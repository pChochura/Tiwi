package com.pointlessapps.filman.ui.player

import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DecoderCounters
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.analytics.AnalyticsListener
import com.pointlessapps.filman.data.telemetry.Telemetry
import com.pointlessapps.filman.data.telemetry.TelemetryLevel

/** Records which decoder plays the video and how many frames it dropped (`adb logcat -s PlayerVideo`). */
@OptIn(UnstableApi::class)
internal class PlaybackDiagnosticsListener : AnalyticsListener {
    private var decoder: String? = null
    private var format: Format? = null

    override fun onVideoDecoderInitialized(
        eventTime: AnalyticsListener.EventTime,
        decoderName: String,
        initializedTimestampMs: Long,
        initializationDurationMs: Long,
    ) {
        decoder = decoderName
        report("video_decoder", mapOf("decoder" to decoderName, "init_ms" to initializationDurationMs.toString()))
    }

    override fun onVideoInputFormatChanged(
        eventTime: AnalyticsListener.EventTime,
        format: Format,
        decoderReuseEvaluation: DecoderReuseEvaluation?,
    ) {
        this.format = format
        report("video_format", formatData(format))
    }

    override fun onVideoDisabled(eventTime: AnalyticsListener.EventTime, decoderCounters: DecoderCounters) {
        decoderCounters.ensureUpdated()
        val rendered = decoderCounters.renderedOutputBufferCount
        val dropped = decoderCounters.droppedBufferCount
        val data = format?.let(::formatData).orEmpty() + mapOf(
            "decoder" to decoder,
            "rendered" to rendered.toString(),
            "dropped" to dropped.toString(),
        )
        report("video_frames", data)
        if (PlaybackTelemetry.isDroppingFrames(rendered, dropped)) {
            Telemetry.instance.event("video_frames_dropped", TelemetryLevel.WARNING, extras = data)
        }
    }

    private fun report(message: String, data: Map<String, String?>) {
        Log.i(TAG, "$message $data")
        Telemetry.instance.breadcrumb("playback", message, data)
    }

    private fun formatData(format: Format): Map<String, String?> = mapOf(
        "mime" to format.sampleMimeType,
        "codecs" to format.codecs,
        "size" to "${format.width}x${format.height}",
        "fps" to format.frameRate.takeIf { it > 0 }?.toString(),
        "bitrate" to format.bitrate.takeIf { it > 0 }?.toString(),
    )

    private companion object {
        const val TAG = "PlayerVideo"
    }
}
