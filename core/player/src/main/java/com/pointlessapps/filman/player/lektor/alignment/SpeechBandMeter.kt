package com.pointlessapps.filman.player.lektor.alignment

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Measures the loudness of the speech band (300-3000 Hz) of 16-bit PCM in steps of 50 ms of media time.
 * Surround sound is measured on the centre channel, which carries the dialogue. The web twin is the `speech`
 * part of web/public/loudness-worklet.js; keep both in lockstep.
 */
class SpeechBandMeter(
    private val sampleRate: Int,
    private val channelCount: Int,
    private val onLoudness: (mediaMs: Long, loudnessDb: Float) -> Unit,
) {
    private val hopFrames = sampleRate * SpeechSync.HOP_MS / 1000
    private val highPass = Biquad(300.0, sampleRate, isHighPass = true)
    private val lowPass = Biquad(3000.0, sampleRate, isHighPass = false)
    private var hopStartUs = 0L
    private var frames = 0
    private var energy = 0.0

    /** Reads all of [buffer], whose first sample plays at [mediaTimeUs]. */
    fun measure(buffer: ByteBuffer, mediaTimeUs: Long) {
        val expectedUs = hopStartUs + frames * 1_000_000L / sampleRate
        if (abs(mediaTimeUs - expectedUs) > MAX_DRIFT_US) {
            frames = 0
            energy = 0.0
        }
        if (frames == 0) hopStartUs = mediaTimeUs
        val samples = buffer.order(ByteOrder.nativeOrder()).asShortBuffer()
        val available = samples.remaining() / channelCount
        for (frame in 0 until available) {
            val at = samples.position() + frame * channelCount
            val value = if (channelCount >= SURROUND_CHANNELS) {
                samples.get(at + CENTRE_CHANNEL) / FULL_SCALE
            } else {
                var sum = 0
                for (channel in 0 until channelCount) sum += samples.get(at + channel)
                sum / (FULL_SCALE * channelCount)
            }
            val filtered = lowPass.process(highPass.process(value))
            energy += filtered * filtered
            if (++frames == hopFrames) {
                val loudness = (10.0 * log10(energy / hopFrames + 1e-7)).toFloat()
                onLoudness(hopStartUs / 1000 + SpeechSync.HOP_MS / 2, loudness)
                hopStartUs = mediaTimeUs + (frame + 1) * 1_000_000L / sampleRate
                frames = 0
                energy = 0.0
            }
        }
    }

    private class Biquad(cutoffHz: Double, sampleRate: Int, isHighPass: Boolean) {
        private val b0: Double
        private val b1: Double
        private val a1: Double
        private val a2: Double
        private var x1 = 0.0
        private var x2 = 0.0
        private var y1 = 0.0
        private var y2 = 0.0

        init {
            val w = 2 * PI * cutoffHz / sampleRate
            val alpha = sin(w) / sqrt(2.0)
            val a0 = 1 + alpha
            b0 = (if (isHighPass) 1 + cos(w) else 1 - cos(w)) / 2 / a0
            b1 = if (isHighPass) -2 * b0 else 2 * b0
            a1 = -2 * cos(w) / a0
            a2 = (1 - alpha) / a0
        }

        fun process(x: Double): Double {
            val y = b0 * (x + x2) + b1 * x1 - a1 * y1 - a2 * y2
            x2 = x1
            x1 = x
            y2 = y1
            y1 = y
            return y
        }
    }

    private companion object {
        const val FULL_SCALE = 32768.0
        const val SURROUND_CHANNELS = 6
        const val CENTRE_CHANNEL = 2

        /** Rounding of buffer times stays below this; a seek does not. */
        const val MAX_DRIFT_US = 20_000L
    }
}
