package com.pointlessapps.filman.ui.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Estimates gated mean PCM energy, not LUFS. Gain follows the estimate slowly so that
 * ordinary scene changes retain their dynamics. A linked peak guard protects all channels.
 */
@OptIn(UnstableApi::class)
internal class LoudnessAudioProcessor : BaseAudioProcessor() {
    private var windowEnergy = 0.0
    private var windowFrames = 0
    private var measuredWindows = 0
    private var meanEnergy = 0.0
    private var targetGain = 1.0
    private var gain = 1.0
    private var peakGain = 1.0
    private var samples = ShortArray(0)
    private var partialFrame = ByteBuffer.allocate(0)
    private var gainStep = 0.0
    private var peakRelease = 0.0
    private var windowSize = 1

    @Volatile
    private var resetRequested = false

    fun requestReset() {
        resetRequested = true
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (resetRequested) {
            resetRequested = false
            resetMeasurement()
        }
        val frameBytes = samples.size * 2
        val output = replaceOutputBuffer(inputBuffer.remaining() + partialFrame.position())
        if (partialFrame.position() > 0) {
            while (inputBuffer.hasRemaining() && partialFrame.hasRemaining()) partialFrame.put(
                inputBuffer.get(),
            )
            if (!partialFrame.hasRemaining()) {
                partialFrame.flip()
                processFrame(partialFrame, output)
                partialFrame.clear()
            }
        }
        while (inputBuffer.remaining() >= frameBytes) processFrame(inputBuffer, output)
        while (inputBuffer.hasRemaining()) partialFrame.put(inputBuffer.get())
        output.flip()
    }

    private fun processFrame(input: ByteBuffer, output: ByteBuffer) {
        // Integer accumulation keeps the per-sample work off the floating point unit, which is slow
        // on the in-order cores of low-end TV SoCs. The result equals the normalized double math.
        var squares = 0L
        var maxAbs = 0
        for (channel in samples.indices) {
            val sample = input.short
            samples[channel] = sample
            val magnitude = if (sample < 0) -sample.toInt() else sample.toInt()
            squares += magnitude.toLong() * magnitude
            if (magnitude > maxAbs) maxAbs = magnitude
        }
        val frameEnergy = squares * INV_FULL_SCALE_SQUARED
        val framePeak = maxAbs * INV_FULL_SCALE
        windowEnergy += frameEnergy / samples.size
        windowFrames++
        if (windowFrames >= windowSize) {
            val energy = windowEnergy / windowFrames
            if (energy >= 0.00001) {
                measuredWindows++
                val weight = 1.0 / min(measuredWindows, 150)
                meanEnergy += (energy - meanEnergy) * weight
                if (measuredWindows >= 8) targetGain = sqrt(0.01 / meanEnergy).coerceIn(0.25, 2.0)
            }
            windowEnergy = 0.0
            windowFrames = 0
        }

        gain += (targetGain - gain) * gainStep
        val peakLimit = if (framePeak > 0.0) min(1.0, 0.98 / (framePeak * gain)) else 1.0
        peakGain = if (peakLimit < peakGain) peakLimit else min(
            peakLimit,
            peakGain + (1.0 - peakGain) * peakRelease,
        )
        val appliedGain = gain * peakGain
        for (sample in samples) {
            output.putShort((sample * appliedGain).toInt().coerceIn(-32768, 32767).toShort())
        }
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        val sampleRate = inputAudioFormat.sampleRate
        samples = ShortArray(inputAudioFormat.channelCount)
        partialFrame = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.nativeOrder())
        gainStep = 1.0 - exp(-1.0 / (sampleRate * 5.0))
        peakRelease = 1.0 - exp(-1.0 / (sampleRate * 0.2))
        windowSize = (sampleRate * 2 / 5).coerceAtLeast(1)
        resetMeasurement()
    }

    private fun resetMeasurement() {
        partialFrame.clear()
        windowEnergy = 0.0
        windowFrames = 0
        measuredWindows = 0
        meanEnergy = 0.0
        targetGain = 1.0
        gain = 1.0
        peakGain = 1.0
    }
}

private const val INV_FULL_SCALE = 1.0 / 32768.0
private const val INV_FULL_SCALE_SQUARED = INV_FULL_SCALE * INV_FULL_SCALE
