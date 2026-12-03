package com.pointlessapps.filman.ui.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

@OptIn(UnstableApi::class)
class LoudnessAudioProcessorTest {
    private fun processor(): LoudnessAudioProcessor = LoudnessAudioProcessor().apply {
        configure(AudioProcessor.AudioFormat(1000, 2, C.ENCODING_PCM_16BIT))
        flush(AudioProcessor.StreamMetadata.DEFAULT)
    }

    private fun second(processor: LoudnessAudioProcessor, amplitude: Double): Pair<Double, Int> {
        val input = ByteBuffer.allocateDirect(4000).order(ByteOrder.nativeOrder())
        repeat(1000) { frame ->
            val sample = (32767 * amplitude * sin(2 * PI * frame / 20)).toInt().toShort()
            input.putShort(sample)
            input.putShort(sample)
        }
        input.flip()
        processor.queueInput(input)
        val output = processor.output.order(ByteOrder.nativeOrder())
        var energy = 0.0
        var peak = 0
        var count = 0
        while (output.hasRemaining()) {
            val sample = output.short.toInt()
            energy += sample.toDouble() * sample
            peak = maxOf(peak, kotlin.math.abs(sample))
            count++
        }
        return sqrt(energy / count) / 32768.0 to peak
    }

    @Test
    fun `different source levels converge without changing volume immediately`() {
        val quiet = processor()
        val loud = processor()
        val quietStart = second(quiet, 0.1).first
        val loudStart = second(loud, 0.4).first
        var quietEnd = 0.0
        var loudEnd = 0.0
        repeat(29) {
            quietEnd = second(quiet, 0.1).first
            loudEnd = second(loud, 0.4).first
        }
        assertTrue(loudStart > quietStart * 3.9)
        assertTrue("quiet=$quietEnd loud=$loudEnd", loudEnd / quietEnd < 1.15)
    }

    @Test
    fun `silence does not inflate gain and peaks remain bounded`() {
        val processor = processor()
        repeat(20) { second(processor, 0.0) }
        val initial = second(processor, 0.1).first
        assertTrue(initial < 0.075)
        repeat(20) { second(processor, 0.1) }
        val peak = second(processor, 1.0).second
        assertTrue("peak=$peak", peak <= 32113)
    }

    @Test
    fun `flush clears the previous source estimate`() {
        val processor = processor()
        repeat(25) { second(processor, 0.4) }
        processor.flush(AudioProcessor.StreamMetadata.DEFAULT)
        val afterFlush = second(processor, 0.1).first
        assertTrue("rms=$afterFlush", afterFlush in 0.069..0.072)
    }

    @Test
    fun `source reset request clears the previous estimate before next buffer`() {
        val processor = processor()
        repeat(25) { second(processor, 0.4) }
        processor.requestReset()
        val afterReset = second(processor, 0.1).first
        assertTrue("rms=$afterReset", afterReset in 0.069..0.072)
    }

    @Test
    fun `pcm frames split across buffers retain both channels`() {
        val processor = processor()
        val frame = ByteBuffer.allocate(4).order(ByteOrder.nativeOrder()).putShort(1000)
            .putShort((-2000).toShort()).array()
        val first = ByteBuffer.allocateDirect(3).order(ByteOrder.nativeOrder())
            .apply { put(frame, 0, 3); flip() }
        processor.queueInput(first)
        assertEquals(0, processor.output.remaining())
        val second = ByteBuffer.allocateDirect(1).order(ByteOrder.nativeOrder())
            .apply { put(frame, 3, 1); flip() }
        processor.queueInput(second)
        val output = processor.output.order(ByteOrder.nativeOrder())
        assertEquals(1000, output.short.toInt())
        assertEquals(-2000, output.short.toInt())
    }
}
