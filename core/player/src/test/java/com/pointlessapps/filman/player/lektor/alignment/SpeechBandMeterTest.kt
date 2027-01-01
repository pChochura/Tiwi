package com.pointlessapps.filman.player.lektor.alignment

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

class SpeechBandMeterTest {
    private val heard = mutableListOf<Pair<Long, Float>>()

    private fun tone(hz: Double, frames: Int, channels: Int = 2, only: Int? = null): ByteBuffer {
        val buffer = ByteBuffer.allocate(frames * channels * 2).order(ByteOrder.nativeOrder())
        for (i in 0 until frames) {
            val sample = (sin(2 * PI * hz * i / 48_000) * 10_000).toInt().toShort()
            for (channel in 0 until channels) buffer.putShort(if (only == null || only == channel) sample else 0)
        }
        buffer.flip()
        return buffer
    }

    private fun meter(channels: Int = 2) = SpeechBandMeter(48_000, channels) { ms, db -> heard += ms to db }

    private fun loudness(hz: Double, channels: Int = 2, only: Int? = null): Float {
        heard.clear()
        meter(channels).measure(tone(hz, 48_000, channels, only), 0)
        return heard.last().second
    }

    @Test
    fun `reports the middle of every 50 ms across buffers and restarts after a seek`() {
        val meter = meter()
        repeat(6) { meter.measure(tone(1_000.0, 1_024), 10_000_000L + it * 1_024 * 1_000_000L / 48_000) }
        assertEquals(2, heard.size)
        assertEquals(10_025.0, heard[0].first.toDouble(), 1.0)
        assertEquals(10_075.0, heard[1].first.toDouble(), 1.0)

        heard.clear()
        meter.measure(tone(1_000.0, 2_400), 60_000_000L)
        assertEquals(listOf(60_025L), heard.map { it.first })
    }

    @Test
    fun `hears speech but neither rumble nor hiss`() {
        val speech = loudness(1_000.0)
        assertEquals(-13.3, speech.toDouble(), 0.5)
        assertTrue(loudness(50.0) < speech - 25)
        assertTrue(loudness(15_000.0) < speech - 25)
    }

    @Test
    fun `listens to the centre of surround sound`() {
        assertTrue(loudness(1_000.0, channels = 6, only = 2) > loudness(1_000.0, channels = 6, only = 0) + 50)
    }
}
