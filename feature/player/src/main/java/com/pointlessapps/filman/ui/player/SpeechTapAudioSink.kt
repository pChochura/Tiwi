package com.pointlessapps.filman.ui.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import com.pointlessapps.filman.player.lektor.alignment.SpeechBandMeter
import java.nio.ByteBuffer

/**
 * Passes the sound on untouched and reports how loud its speech band is, in media time. Encoded sound sent
 * straight to a receiver cannot be measured; [pcmOnly] makes the player decode it first.
 */
@OptIn(UnstableApi::class)
internal class SpeechTapAudioSink(
    sink: AudioSink,
    private val pcmOnly: Boolean,
    private val onLoudness: (mediaMs: Long, loudnessDb: Float) -> Unit,
) : ForwardingAudioSink(sink) {
    private var meter: SpeechBandMeter? = null
    private var streamOffsetUs = 0L

    /** The sink refused the last buffer, so the same one comes again. */
    private var isRetry = false

    override fun supportsFormat(format: Format): Boolean =
        (!pcmOnly || format.sampleMimeType == MimeTypes.AUDIO_RAW) && super.supportsFormat(format)

    override fun getFormatSupport(format: Format): Int =
        if (!pcmOnly || format.sampleMimeType == MimeTypes.AUDIO_RAW) super.getFormatSupport(format)
        else AudioSink.SINK_FORMAT_UNSUPPORTED

    override fun configure(config: AudioSink.AudioSinkConfig) {
        super.configure(config)
        val format = config.format
        val isMeasurable = format.sampleMimeType == MimeTypes.AUDIO_RAW &&
            format.pcmEncoding == C.ENCODING_PCM_16BIT && format.sampleRate > 0 && format.channelCount > 0
        meter = if (isMeasurable) SpeechBandMeter(format.sampleRate, format.channelCount, onLoudness) else null
    }

    override fun setOutputStreamOffsetUs(outputStreamOffsetUs: Long) {
        streamOffsetUs = outputStreamOffsetUs
        super.setOutputStreamOffsetUs(outputStreamOffsetUs)
    }

    override fun handleBuffer(
        buffer: ByteBuffer,
        presentationTimeUs: Long,
        encodedAccessUnitCount: Int,
    ): Boolean {
        if (!isRetry) meter?.measure(buffer.duplicate(), presentationTimeUs - streamOffsetUs)
        val isHandled = super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
        isRetry = !isHandled
        return isHandled
    }

    override fun flush() {
        isRetry = false
        super.flush()
    }

    override fun reset() {
        isRetry = false
        super.reset()
    }
}
